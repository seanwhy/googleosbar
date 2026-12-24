import base64
import hashlib
import http.client
import http.server
import json
import os
import socket
import tempfile
import threading
import time
import unittest

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

import keyboard_bridge


class _CountingHTTPServer(http.server.ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, server_address, RequestHandlerClass):
        self.accept_count = 0
        self.close_after_first = False
        self.requests_seen = []
        super().__init__(server_address, RequestHandlerClass)

    def get_request(self):
        sock, addr = super().get_request()
        self.accept_count += 1
        return sock, addr


def _start_mock_target(close_after_first=False, device_id="dev-mac-1"):
    class MockAgentHandler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def do_GET(self):
            if self.path == "/api/keyboard/ping":
                self.server.requests_seen.append(("GET", self.path, None))
                body = json.dumps({"ok": True, "deviceId": device_id}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                if self.server.close_after_first and len(self.server.requests_seen) == 1:
                    self.send_header("Connection", "close")
                    self.close_connection = True
                else:
                    self.send_header("Connection", "keep-alive")
                self.end_headers()
                self.wfile.write(body)
                return
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()

        def do_POST(self):
            length = int(self.headers.get("Content-Length") or "0")
            raw = self.rfile.read(length) if length > 0 else b""
            payload = json.loads(raw.decode("utf-8")) if raw else {}
            self.server.requests_seen.append(("POST", self.path, payload))
            if self.path == "/api/keyboard/direct":
                events = payload.get("events") if isinstance(payload, dict) else []
                body = json.dumps({"ok": True, "accepted": len(events or []), "lastSeq": 42}).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.send_header("Connection", "keep-alive")
                self.end_headers()
                self.wfile.write(body)
                return
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()

        def log_message(self, format, *args):
            pass

    srv = _CountingHTTPServer(("127.0.0.1", 0), MockAgentHandler)
    srv.close_after_first = close_after_first
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    return srv, t


class TestKeyboardBridge(unittest.TestCase):
    def _post_json(self, port, path, obj):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
        try:
            body = json.dumps(obj).encode("utf-8")
            conn.request("POST", path, body=body, headers={"Content-Type": "application/json"})
            resp = conn.getresponse()
            data = json.loads(resp.read().decode("utf-8"))
            return resp.status, data
        finally:
            conn.close()

    def _get_json(self, port, path):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
        try:
            conn.request("GET", path)
            resp = conn.getresponse()
            data = json.loads(resp.read().decode("utf-8"))
            return resp.status, data
        finally:
            conn.close()

    def test_health_ping_forward_and_keepalive_reuse(self):
        target, _ = _start_mock_target(device_id="mac-mini")
        target_port = target.server_address[1]
        peer_cache = keyboard_bridge.TailscalePeerCache(
            ttl_sec=60.0,
            status_fetcher=lambda: {
                "available": True,
                "nodes": [
                    {"ip": "127.0.0.1", "mode": "direct", "relay": ""},
                    {"ip": "100.64.0.9", "mode": "derp", "relay": "hkg"},
                ],
            },
        )
        svc = keyboard_bridge.KeyboardBridgeService(pool=keyboard_bridge.TargetConnectionPool(), peer_cache=peer_cache)
        bridge, _ = keyboard_bridge.start_keyboard_bridge_thread(port=0, bind_host="127.0.0.1", service=svc)
        self.assertIsNotNone(bridge)
        bridge_port = bridge.server_address[1]
        try:
            st, health = self._get_json(bridge_port, "/health")
            self.assertEqual(st, 200)
            self.assertTrue(health["ok"])
            self.assertEqual(health["tailscalePeers"], 2)

            st, ping_res = self._post_json(bridge_port, "/keyboard/ping", {
                "host": "127.0.0.1",
                "port": target_port,
                "expectedDeviceId": "mac-mini",
            })
            self.assertEqual(st, 200)
            self.assertTrue(ping_res["ok"])
            self.assertEqual(ping_res["deviceId"], "mac-mini")
            self.assertEqual(ping_res["via"], "tailscale")
            self.assertTrue(ping_res["direct"])
            self.assertEqual(ping_res["relay"], "")

            # Forward with dict payload reuses same pooled socket
            st, fwd1 = self._post_json(bridge_port, "/keyboard/forward", {
                "host": "127.0.0.1",
                "port": target_port,
                "payload": {"deviceId": "android-1", "events": [{"type": "text", "text": "a"}]},
            })
            self.assertEqual(st, 200)
            self.assertTrue(fwd1["ok"])
            self.assertEqual(fwd1["accepted"], 1)
            self.assertEqual(fwd1["lastSeq"], 42)

            # Forward with raw JSON string payload also reuses same pooled socket
            raw_payload = json.dumps({"deviceId": "android-1", "events": [{"type": "text", "text": "b"}, {"type": "text", "text": "c"}]})
            st, fwd2 = self._post_json(bridge_port, "/keyboard/forward", {
                "host": "127.0.0.1",
                "port": target_port,
                "payload": raw_payload,
            })
            self.assertEqual(st, 200)
            self.assertTrue(fwd2["ok"])
            self.assertEqual(fwd2["accepted"], 2)
            self.assertEqual(len(target.requests_seen), 3)
            self.assertEqual(target.accept_count, 1)

            # Device ID mismatch test
            st, mismatch = self._post_json(bridge_port, "/keyboard/ping", {
                "host": "127.0.0.1",
                "port": target_port,
                "expectedDeviceId": "other-device",
            })
            self.assertEqual(st, 200)
            self.assertFalse(mismatch["ok"])
            self.assertIn("mismatch", mismatch["error"])
        finally:
            svc.pool.close_all()
            bridge.shutdown()
            bridge.server_close()
            target.shutdown()
            target.server_close()

    def test_derp_relay_classification(self):
        target, _ = _start_mock_target(device_id="win-box")
        target_port = target.server_address[1]
        # Intercept pool target call to inspect cache lookup for DERP peer IP
        peer_cache = keyboard_bridge.TailscalePeerCache(
            status_fetcher=lambda: {
                "available": True,
                "nodes": [{"ip": "100.77.88.99", "mode": "derp", "relay": "tok"}],
            }
        )
        svc = keyboard_bridge.KeyboardBridgeService(peer_cache=peer_cache)
        orig_open = svc.pool._open_connection
        svc.pool._open_connection = lambda _h, _p: orig_open("127.0.0.1", target_port)
        try:
            res = svc.ping_target("100.77.88.99", target_port, "win-box")
            self.assertTrue(res["ok"])
            self.assertFalse(res["direct"])
            self.assertEqual(res["relay"], "tok")
        finally:
            svc.pool.close_all()
            target.shutdown()
            target.server_close()

    def test_broken_pipe_reconnect_retry(self):
        # Accept first persistent socket, then kill it from server side before second request.
        accepts = {"count": 0}
        reqs = []
        listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        listener.bind(("127.0.0.1", 0))
        listener.listen(4)
        port = listener.getsockname()[1]
        stop_flag = threading.Event()

        def serve():
            while not stop_flag.is_set():
                try:
                    listener.settimeout(0.2)
                    conn, _ = listener.accept()
                except socket.timeout:
                    continue
                except OSError:
                    break
                accepts["count"] += 1
                idx = accepts["count"]
                conn.settimeout(2.0)
                if idx == 1:
                    # First request succeeds, then server drops socket silently so pool keeps stale conn
                    _ = conn.recv(4096)
                    reqs.append(1)
                    body = b'{"ok":true,"deviceId":"mac-1"}'
                    conn.sendall(
                        b"HTTP/1.1 200 OK\r\n"
                        b"Content-Type: application/json\r\n"
                        b"Connection: keep-alive\r\n"
                        b"Content-Length: " + str(len(body)).encode() + b"\r\n\r\n" + body
                    )
                    time_to_drop = conn
                    time_to_drop.close()
                else:
                    _ = conn.recv(4096)
                    reqs.append(2)
                    body = b'{"ok":true,"accepted":1,"lastSeq":9}'
                    conn.sendall(
                        b"HTTP/1.1 200 OK\r\n"
                        b"Content-Type: application/json\r\n"
                        b"Connection: keep-alive\r\n"
                        b"Content-Length: " + str(len(body)).encode() + b"\r\n\r\n" + body
                    )
                    conn.close()

        t = threading.Thread(target=serve, daemon=True)
        t.start()
        svc = keyboard_bridge.KeyboardBridgeService()
        try:
            r1 = svc.ping_target("127.0.0.1", port, "mac-1")
            self.assertTrue(r1["ok"])
            r2 = svc.forward_payload("127.0.0.1", port, {"events": [{"type": "text", "text": "hi"}]})
            self.assertTrue(r2["ok"])
            self.assertEqual(r2["accepted"], 1)
            self.assertEqual(accepts["count"], 2)
            self.assertEqual(reqs, [1, 2])
        finally:
            stop_flag.set()
            svc.pool.close_all()
            listener.close()

    def test_rejects_non_local_client_ip(self):
        svc = keyboard_bridge.KeyboardBridgeService()
        srv = keyboard_bridge.ThreadingKeyboardBridgeServer(
            ("127.0.0.1", 0),
            keyboard_bridge.make_handler_class(svc, client_check=lambda _ip: False),
        )
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            st, body = self._get_json(srv.server_address[1], "/health")
            self.assertEqual(st, 403)
            self.assertFalse(body["ok"])
        finally:
            srv.shutdown()
            srv.server_close()


    def test_ed25519_headers_match_go_and_kotlin_vector(self):
        fixture_key = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyB5tVYuj+ZU+UB4sRLoqYunkB+FOuaVvtfg45ELrQSWZA=="
        body_utf8 = '{"apiVersion":1,"text":"你好","hostname":"pc"}'.encode("utf-8")
        headers = keyboard_bridge.build_agent_headers(
            {"deviceId": "device-1", "privateKey": fixture_key},
            "POST",
            body_utf8,
            unix_seconds=1_700_000_000,
            nonce="nonce",
        )
        self.assertEqual(headers["X-NetTransfer-Device"], "device-1")
        self.assertEqual(headers["X-NetTransfer-Agent-API"], "1")
        self.assertEqual(headers["X-NetTransfer-Timestamp"], "1700000000")
        self.assertEqual(headers["X-NetTransfer-Nonce"], "nonce")
        self.assertEqual(headers["X-NetTransfer-Body-Digest"], "4bUku16HrAmGhBc1QJkHKxzZc0+jKKeFPzcnZ3zMQVI=")
        self.assertEqual(
            headers["X-NetTransfer-Signature"],
            "xuDLMCmTv9QpdjU3Du+igpP92Pcrk833EL+APlxAxplcAXA9aqBtVCblV3PJmD911rSgz9sM5YvN7rvYCHziBQ==",
        )

    def test_signed_devices_and_relay_endpoints_without_leaking_key(self):
        import tempfile
        fixture_key = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyB5tVYuj+ZU+UB4sRLoqYunkB+FOuaVvtfg45ELrQSWZA=="
        seen_vps_calls = []

        def fake_vps(method, url, headers, body):
            seen_vps_calls.append((method, url, dict(headers), body))
            if url.endswith("/api/agent/v1/devices"):
                return 200, json.dumps({
                    "devices": [
                        {"id": "win-1", "displayName": "PC", "tailscaleName": "amd9950x3d", "platform": "windows", "online": True, "keyboardSupported": True, "keyboardActive": True}
                    ]
                }).encode("utf-8")
            if url.endswith("/api/agent/v1/keyboard/send"):
                return 200, json.dumps({"accepted": 1, "targetOnline": True, "queued": 1}).encode("utf-8")
            return 404, b'{"error":"not found"}'

        with tempfile.TemporaryDirectory() as td:
            id_file = f"{td}/agent.json"
            with open(id_file, "w", encoding="utf-8") as f:
                json.dump({
                    "vpsUrl": "https://vps.example.com/",
                    "displayName": "googlebook",
                    "deviceId": "vm-book-1",
                    "privateKey": fixture_key,
                }, f)

            svc = keyboard_bridge.KeyboardBridgeService(
                identity_paths=(id_file,),
                peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
                vps_request=fake_vps,
            )
            srv, _ = keyboard_bridge.start_keyboard_bridge_thread(port=0, bind_host="127.0.0.1", service=svc)
            port = srv.server_address[1]
            try:
                st, health = self._get_json(port, "/health")
                self.assertEqual(st, 200)
                self.assertTrue(health["identityReady"])
                self.assertEqual(health["selfDeviceId"], "vm-book-1")
                self.assertEqual(health["selfDisplayName"], "googlebook")
                self.assertNotIn("privateKey", json.dumps(health))

                st, devs = self._get_json(port, "/keyboard/devices")
                self.assertEqual(st, 200)
                self.assertTrue(devs["ok"])
                self.assertEqual(devs["selfDeviceId"], "vm-book-1")
                self.assertEqual(len(devs["devices"]), 1)
                self.assertEqual(devs["devices"][0]["tailscaleName"], "amd9950x3d")
                self.assertEqual(seen_vps_calls[0][2]["X-NetTransfer-Device"], "vm-book-1")

                st, relay = self._post_json(port, "/keyboard/relay", {
                    "targetDeviceId": "win-1",
                    "events": [{"seq": 1, "action": "text", "text": "ok"}],
                })
                self.assertEqual(st, 200)
                self.assertTrue(relay["ok"])
                self.assertEqual(relay["accepted"], 1)
                self.assertTrue(relay["targetOnline"])
                sent_body = json.loads(seen_vps_calls[1][3].decode("utf-8"))
                self.assertEqual(sent_body["sourceDeviceId"], "vm-book-1")
                self.assertEqual(sent_body["sourceName"], "googlebook")
            finally:
                srv.shutdown()
                srv.server_close()
                svc.pool.close_all()
                svc.vps_pool.close_all()

    def test_missing_vm_identity_returns_503(self):
        svc = keyboard_bridge.KeyboardBridgeService(
            identity_paths=("/nonexistent/agent.json",),
            peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
        )
        srv, _ = keyboard_bridge.start_keyboard_bridge_thread(port=0, bind_host="127.0.0.1", service=svc)
        port = srv.server_address[1]
        try:
            st, health = self._get_json(port, "/health")
            self.assertEqual(st, 200)
            self.assertFalse(health["identityReady"])
            st, devs = self._get_json(port, "/keyboard/devices")
            self.assertEqual(st, 503)
            self.assertFalse(devs["ok"])
        finally:
            srv.shutdown()
            srv.server_close()

    def test_activity_batch_parallel_partial_and_fallback_port(self):
        def start_activity_target(payload_obj):
            class ActHandler(http.server.BaseHTTPRequestHandler):
                protocol_version = "HTTP/1.1"

                def do_GET(self):
                    if self.path == "/api/input/activity":
                        body = json.dumps(payload_obj).encode("utf-8")
                        self.send_response(200)
                        self.send_header("Content-Type", "application/json")
                        self.send_header("Content-Length", str(len(body)))
                        self.send_header("Connection", "keep-alive")
                        self.end_headers()
                        self.wfile.write(body)
                        return
                    self.send_response(404)
                    self.send_header("Content-Length", "0")
                    self.end_headers()

                def log_message(self, format, *args):
                    pass

            srv = _CountingHTTPServer(("127.0.0.1", 0), ActHandler)
            t = threading.Thread(target=srv.serve_forever, daemon=True)
            t.start()
            return srv

        # Reserve an unreachable closed port
        closed_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        closed_sock.bind(("127.0.0.1", 0))
        closed_port = closed_sock.getsockname()[1]
        closed_sock.close()

        mac_srv = start_activity_target({
            "ok": True,
            "deviceId": "host-1",
            "platform": "darwin",
            "cursorMoveAgeMs": 95,
            "trackpadAgeMs": 120,
            "clickAgeMs": 999999,
            "scrollAgeMs": 120,
            "cursorDeltaPx": 32,
            "trackpadGesture": True,
            "permissionMode": "event_tap",
        })
        win_srv = start_activity_target({
            "ok": True,
            "deviceId": "child-1",
            "platform": "windows",
            "cursorMoveAgeMs": 140,
            "trackpadAgeMs": 999999,
            "clickAgeMs": 400,
            "scrollAgeMs": 999999,
            "cursorDeltaPx": 64,
            "trackpadGesture": False,
            "permissionMode": "user32_poll",
        })

        svc = keyboard_bridge.KeyboardBridgeService(
            peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
        )
        srv, _ = keyboard_bridge.start_keyboard_bridge_thread(port=0, bind_host="127.0.0.1", service=svc)
        bridge_port = srv.server_address[1]
        try:
            st_bad, bad_res = self._post_json(bridge_port, "/keyboard/activity", {"targets": []})
            self.assertEqual(st_bad, 400)
            self.assertFalse(bad_res["ok"])

            st, res = self._post_json(
                bridge_port,
                "/keyboard/activity",
                {
                    "timeoutMs": 500,
                    "targets": [
                        {
                            "deviceId": "host-1",
                            "host": "127.0.0.1",
                            "port": mac_srv.server_address[1],
                            "fallbackPort": closed_port,
                        },
                        {
                            "deviceId": "child-1",
                            "host": "127.0.0.1",
                            "port": closed_port,
                            "fallbackPort": win_srv.server_address[1],
                        },
                        {
                            "deviceId": "offline-1",
                            "host": "127.0.0.1",
                            "port": closed_port,
                            "fallbackPort": closed_port,
                        },
                    ],
                },
            )
            self.assertEqual(st, 200)
            self.assertTrue(res["ok"])
            by_id = {item["deviceId"]: item for item in res["results"]}
            self.assertTrue(by_id["host-1"]["ok"])
            self.assertEqual(by_id["host-1"]["trackpadAgeMs"], 120)
            self.assertTrue(by_id["host-1"]["trackpadGesture"])
            self.assertTrue(by_id["child-1"]["ok"])
            self.assertEqual(by_id["child-1"]["port"], win_srv.server_address[1])
            self.assertEqual(by_id["child-1"]["cursorMoveAgeMs"], 140)
            self.assertFalse(by_id["offline-1"]["ok"])
        finally:
            srv.shutdown()
            srv.server_close()
            mac_srv.shutdown()
            mac_srv.server_close()
            win_srv.shutdown()
            win_srv.server_close()
            svc.pool.close_all()
            svc.activity_pool.close_all()
            svc._activity_executor.shutdown(wait=True)
            svc._activity_wake_executor.shutdown(wait=True)

    @staticmethod
    def _wait_wake_idle(svc, cache_key, timeout_sec=2.0):
        deadline = time.monotonic() + timeout_sec
        while time.monotonic() < deadline:
            with svc._activity_port_lock:
                st = svc._activity_wake_state.get(cache_key)
                if st is not None and not st.get("in_flight", False):
                    return
            time.sleep(0.01)
        raise AssertionError(f"wake did not finish for {cache_key}")

    def test_activity_cold_wake_slow_target_does_not_abort_or_block_warm_peer(self):
        release_event = threading.Event()
        slow_requests = []

        def start_peer_server(slow: bool, device_id: str):
            class PeerHandler(http.server.BaseHTTPRequestHandler):
                protocol_version = "HTTP/1.1"

                def do_GET(self):
                    if self.path != "/api/input/activity":
                        self.send_response(404)
                        self.send_header("Content-Length", "0")
                        self.end_headers()
                        return
                    if slow:
                        slow_requests.append(time.monotonic())
                        if len(slow_requests) == 1:
                            release_event.wait(timeout=2.0)
                    body = json.dumps({
                        "ok": True,
                        "deviceId": device_id,
                        "platform": "windows" if slow else "darwin",
                        "cursorMoveAgeMs": 55,
                        "trackpadAgeMs": 999999,
                        "clickAgeMs": 200,
                        "scrollAgeMs": 999999,
                        "cursorDeltaPx": 10,
                        "trackpadGesture": False,
                        "permissionMode": "user32_poll" if slow else "event_tap",
                    }).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(body)))
                    self.send_header("Connection", "keep-alive")
                    self.end_headers()
                    self.wfile.write(body)

                def log_message(self, format, *args):
                    pass

            srv = _CountingHTTPServer(("127.0.0.1", 0), PeerHandler)
            t = threading.Thread(target=srv.serve_forever, daemon=True)
            t.start()
            return srv

        warm_srv = start_peer_server(slow=False, device_id="warm-1")
        slow_srv = start_peer_server(slow=True, device_id="slow-1")
        warm_port = warm_srv.server_address[1]
        slow_port = slow_srv.server_address[1]

        svc = keyboard_bridge.KeyboardBridgeService(
            peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
        )
        try:
            targets = [
                {"deviceId": "warm-1", "host": "127.0.0.1", "port": warm_port, "fallbackPort": 0},
                {"deviceId": "slow-1", "host": "127.0.0.1", "port": slow_port, "fallbackPort": 0},
            ]
            # Batch 1: warm succeeds immediately, slow exceeds 120ms deadline and keeps waking in background
            res1 = svc.fetch_activity_batch(targets, timeout_ms=120)
            by1 = {r["deviceId"]: r for r in res1["results"]}
            self.assertTrue(by1["warm-1"]["ok"])
            self.assertFalse(by1["slow-1"]["ok"])
            self.assertEqual(by1["slow-1"]["error"], "connecting")

            # Batch 2: slow wake is still in_flight; returns fast without blocking warm or duplicating wake
            t0 = time.monotonic()
            res2 = svc.fetch_activity_batch(targets, timeout_ms=120)
            elapsed = time.monotonic() - t0
            self.assertLess(elapsed, 0.15)
            by2 = {r["deviceId"]: r for r in res2["results"]}
            self.assertTrue(by2["warm-1"]["ok"])
            self.assertFalse(by2["slow-1"]["ok"])
            self.assertEqual(by2["slow-1"]["error"], "connecting")
            self.assertEqual(len(slow_requests), 1)

            # Release slow target wake; pooled connection is cached & reused on Batch 3
            release_event.set()
            self._wait_wake_idle(svc, f"slow-1|127.0.0.1|{slow_port}")
            res3 = svc.fetch_activity_batch(targets, timeout_ms=120)
            by3 = {r["deviceId"]: r for r in res3["results"]}
            self.assertTrue(by3["warm-1"]["ok"])
            self.assertTrue(by3["slow-1"]["ok"])
            self.assertEqual(slow_srv.accept_count, 1)
        finally:
            release_event.set()
            svc._activity_executor.shutdown(wait=True)
            svc._activity_wake_executor.shutdown(wait=True)
            svc.pool.close_all()
            svc.activity_pool.close_all()
            warm_srv.shutdown()
            warm_srv.server_close()
            slow_srv.shutdown()
            slow_srv.server_close()

    def test_activity_fallback_port_cooldown_and_primary_error_preserved(self):
        fake_clock = [100.0]
        svc = keyboard_bridge.KeyboardBridgeService(
            peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
            clock=lambda: fake_clock[0],
        )
        calls = []
        mode = {"step": "both_timeout"}

        def fake_query(host, port, connect_timeout=None, read_timeout=None):
            calls.append((port, connect_timeout, read_timeout))
            step = mode["step"]
            if step == "both_timeout":
                return None, 250, "timed out", True
            if step == "primary_404_fb_refused":
                if port == 19878:
                    return None, 12, "HTTP 404", False
                return None, 10, "Connection refused", False
            if step == "fb_ok":
                if port == 19878:
                    return None, 12, "HTTP 404", False
                return {
                    "ok": True,
                    "deviceId": "win-1",
                    "cursorMoveAgeMs": 33,
                    "trackpadAgeMs": 999999,
                    "clickAgeMs": 500,
                    "scrollAgeMs": 999999,
                    "cursorDeltaPx": 8,
                    "trackpadGesture": False,
                    "permissionMode": "user32_poll",
                }, 15, "", False
            raise AssertionError(f"unexpected step {step}")

        svc._query_activity_port = fake_query
        cache_key = "win-1|127.0.0.1|19878"
        targets = [{"deviceId": "win-1", "host": "127.0.0.1", "port": 19878, "fallbackPort": 19880}]
        try:
            # 1. Cold start: 19878 times out, 19880 tried with shorter fallback timeout and put on 60s cooldown
            r1 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertFalse(r1["ok"])
            self.assertEqual(r1["error"], "timed out")
            self.assertEqual([c[0] for c in calls], [19878, 19880])
            self.assertEqual(calls[0][1], svc.activity_wake_connect_timeout)
            self.assertEqual(calls[1][1], svc.activity_fallback_connect_timeout)

            # 2. Within 2s wake cooldown: zero network calls
            calls.clear()
            fake_clock[0] += 0.5
            r2 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertFalse(r2["ok"])
            self.assertEqual(r2["error"], "timed out")
            self.assertEqual(calls, [])

            # 3. Past 2s wake cooldown, still inside 60s fallback cooldown: retries 19878 only, skips 19880
            fake_clock[0] += 2.5
            r3 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertFalse(r3["ok"])
            self._wait_wake_idle(svc, cache_key)
            self.assertEqual([c[0] for c in calls], [19878])

            # 4. Past 60s fallback cooldown: primary HTTP 404 is preserved even when 19880 refuses
            calls.clear()
            fake_clock[0] += 65.0
            mode["step"] = "primary_404_fb_refused"
            svc.fetch_activity_batch(targets, timeout_ms=350)
            self._wait_wake_idle(svc, cache_key)
            self.assertEqual([c[0] for c in calls], [19878, 19880])
            r4 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertFalse(r4["ok"])
            self.assertEqual(r4["error"], "HTTP 404")

            # 5. Past 60s fallback cooldown again: 19880 succeeds and gets cached
            calls.clear()
            fake_clock[0] += 65.0
            mode["step"] = "fb_ok"
            svc.fetch_activity_batch(targets, timeout_ms=350)
            self._wait_wake_idle(svc, cache_key)
            r5 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertTrue(r5["ok"])
            self.assertEqual(r5["port"], 19880)
            self.assertEqual(r5["cursorMoveAgeMs"], 33)
        finally:
            svc._activity_executor.shutdown(wait=True)
            svc._activity_wake_executor.shutdown(wait=True)
            svc.pool.close_all()
            svc.activity_pool.close_all()

    def test_activity_warm_timeout_triggers_async_wake_and_recovers(self):
        fake_clock = [200.0]
        svc = keyboard_bridge.KeyboardBridgeService(
            peer_cache=keyboard_bridge.TailscalePeerCache(status_fetcher=lambda: {"nodes": []}),
            clock=lambda: fake_clock[0],
        )
        wake_release = threading.Event()
        warm_should_timeout = {"flag": False}
        ok_payload = {
            "ok": True,
            "deviceId": "win-2",
            "cursorMoveAgeMs": 15,
            "trackpadAgeMs": 999999,
            "clickAgeMs": 999999,
            "scrollAgeMs": 999999,
            "cursorDeltaPx": 20,
            "trackpadGesture": False,
            "permissionMode": "user32_poll",
        }

        def fake_query(host, port, connect_timeout=None, read_timeout=None):
            if connect_timeout is None and warm_should_timeout["flag"]:
                warm_should_timeout["flag"] = False
                return None, 350, "timed out", True
            if connect_timeout == svc.activity_wake_connect_timeout and not wake_release.is_set():
                wake_release.wait(timeout=2.0)
            return ok_payload, 12, "", False

        svc._query_activity_port = fake_query
        cache_key = "win-2|127.0.0.1|19878"
        targets = [{"deviceId": "win-2", "host": "127.0.0.1", "port": 19878, "fallbackPort": 0}]
        try:
            # Initial cold wake succeeds immediately
            wake_release.set()
            r1 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertTrue(r1["ok"])

            # Warm poll times out once -> returns timed out and immediately kicks off async wake without 2s delay
            wake_release.clear()
            warm_should_timeout["flag"] = True
            r2 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertFalse(r2["ok"])
            self.assertEqual(r2["error"], "timed out")
            with svc._activity_port_lock:
                self.assertTrue(svc._activity_wake_state[cache_key]["in_flight"])

            # Release wake -> next batch recovers to ok=True
            wake_release.set()
            self._wait_wake_idle(svc, cache_key)
            r3 = svc.fetch_activity_batch(targets, timeout_ms=350)["results"][0]
            self.assertTrue(r3["ok"])
            self.assertEqual(r3["cursorMoveAgeMs"], 15)
        finally:
            wake_release.set()
            svc._activity_executor.shutdown(wait=True)
            svc._activity_wake_executor.shutdown(wait=True)
            svc.pool.close_all()
            svc.activity_pool.close_all()


class TestLiveClipBridge(unittest.TestCase):
    def _make_peer(self, dev_id="peer-win", name="9950"):
        priv = Ed25519PrivateKey.generate()
        pub_raw = priv.public_key().public_bytes(Encoding.Raw, PublicFormat.Raw)
        pub_b64 = base64.b64encode(pub_raw).decode("ascii")
        priv_raw = priv.private_bytes_raw()
        ident = {
            "deviceId": dev_id,
            "privateKey": base64.b64encode(priv_raw).decode("ascii"),
        }
        peer = {
            "deviceId": dev_id,
            "displayName": name,
            "publicKey": pub_b64,
            "liveClipEnabled": True,
        }
        return ident, peer

    def _start_bridge(self):
        svc = keyboard_bridge.KeyboardBridgeService(port=0, identity_paths=())
        srv = keyboard_bridge.ThreadingKeyboardBridgeServer(
            ("127.0.0.1", 0),
            keyboard_bridge.make_handler_class(svc, client_check=lambda ip: True),
        )
        port = srv.server_address[1]
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        return svc, srv, port

    def test_auth_announce_wakes_inbound_poll_and_rejects_replay_and_bad_scope(self):
        svc, srv, port = self._start_bridge()
        try:
            ident, peer = self._make_peer()
            # Register trusted peer.
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c.request("POST", "/clip/peers", body=json.dumps({"peers": [peer]}).encode(), headers={"Content-Type": "application/json"})
            r = c.getresponse()
            self.assertEqual(r.status, 200)
            r.read()
            c.close()

            # Start long-poll subscriber.
            poll_res = {}
            def _poll():
                pc = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
                pc.request("GET", "/clip/inbound/poll?after=0&wait=3")
                pr = pc.getresponse()
                poll_res["status"] = pr.status
                poll_res["data"] = json.loads(pr.read().decode("utf-8"))
                pc.close()
            pt = threading.Thread(target=_poll, daemon=True)
            pt.start()
            time.sleep(0.08)

            # Valid signed announce wakes poll.
            ev_bytes = json.dumps({"revId": "r1", "kind": "text", "contentHash": "h1", "text": "hello-gb"}).encode("utf-8")
            hdrs = keyboard_bridge.build_agent_headers(ident, "POST", ev_bytes, scope="liveclip:announce")
            hdrs["Content-Type"] = "application/json"
            c2 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c2.request("POST", "/api/clip/announce", body=ev_bytes, headers=hdrs)
            r2 = c2.getresponse()
            self.assertEqual(r2.status, 200)
            r2.read()
            c2.close()

            pt.join(timeout=3)
            self.assertEqual(poll_res.get("status"), 200)
            self.assertEqual(poll_res["data"]["events"][0]["text"], "hello-gb")

            # Replayed nonce rejected (401).
            c3 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c3.request("POST", "/api/clip/announce", body=ev_bytes, headers=hdrs)
            r3 = c3.getresponse()
            self.assertEqual(r3.status, 401)
            r3.read()
            c3.close()

            # Wrong scope rejected (401).
            bad_hdrs = keyboard_bridge.build_agent_headers(ident, "POST", ev_bytes, scope="liveclip:blob:x/0")
            c4 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c4.request("POST", "/api/clip/announce", body=ev_bytes, headers=bad_hdrs)
            r4 = c4.getresponse()
            self.assertEqual(r4.status, 401)
            r4.read()
            c4.close()

            # Unknown peer rejected (401).
            rogue_ident, _ = self._make_peer(dev_id="rogue")
            r_hdrs = keyboard_bridge.build_agent_headers(rogue_ident, "POST", ev_bytes, scope="liveclip:announce")
            c5 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c5.request("POST", "/api/clip/announce", body=ev_bytes, headers=r_hdrs)
            r5 = c5.getresponse()
            self.assertEqual(r5.status, 401)
            r5.read()
            c5.close()
        finally:
            srv.shutdown()
            srv.server_close()

    def test_proxy_blob_streams_payload_over_1mb(self):
        big = b"Z" * (2 * 1024 * 1024 + 123)
        seen_device = {}

        class BlobTargetHandler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            def do_GET(self):
                seen_device["dev"] = self.headers.get("X-NetTransfer-Device")
                seen_device["path"] = self.path
                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Content-Length", str(len(big)))
                self.send_header("Connection", "close")
                self.end_headers()
                self.wfile.write(big)
            def log_message(self, fmt, *args):
                pass

        tsrv = keyboard_bridge.ThreadingKeyboardBridgeServer(("127.0.0.1", 0), BlobTargetHandler)
        tport = tsrv.server_address[1]
        threading.Thread(target=tsrv.serve_forever, daemon=True).start()

        _, srv, port = self._start_bridge()
        try:
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
            c.request(
                "GET",
                f"/clip/proxy/blob?host=127.0.0.1&port={tport}&token=tok1&idx=0",
                headers={"X-NetTransfer-Device": "dev-gb"},
            )
            r = c.getresponse()
            self.assertEqual(r.status, 200)
            got = r.read()
            c.close()
            self.assertEqual(len(got), len(big))
            self.assertEqual(hashlib.sha256(got).digest(), hashlib.sha256(big).digest())
            self.assertEqual(seen_device["dev"], "dev-gb")
            self.assertEqual(seen_device["path"], "/api/clip/blob/tok1/0")
        finally:
            srv.shutdown()
            srv.server_close()
            tsrv.shutdown()
            tsrv.server_close()

    def test_stage_blob_lru_and_reverse_pull_pipe(self):
        svc, srv, port = self._start_bridge()
        try:
            ident, peer = self._make_peer()
            svc.liveclip.replace_peers([peer])

            # Stage 5 blobs -> oldest (tok0) evicted by 4-entry LRU.
            for i in range(5):
                c = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
                payload = f"img-{i}".encode("utf-8")
                c.request("POST", f"/clip/stage-blob/tok{i}", body=payload, headers={"Content-Type": "image/png"})
                r = c.getresponse()
                self.assertEqual(r.status, 200)
                r.read()
                c.close()

            # tok0 -> 404
            h0 = keyboard_bridge.build_agent_headers(ident, "GET", b"", scope="liveclip:blob:tok0/0")
            c0 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c0.request("GET", "/api/clip/blob/tok0/0", headers=h0)
            r0 = c0.getresponse()
            self.assertEqual(r0.status, 404)
            r0.read()
            c0.close()

            # tok4 -> 200 img-4
            h4 = keyboard_bridge.build_agent_headers(ident, "GET", b"", scope="liveclip:blob:tok4/0")
            c4 = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c4.request("GET", "/api/clip/blob/tok4/0", headers=h4)
            r4 = c4.getresponse()
            self.assertEqual(r4.status, 200)
            self.assertEqual(r4.read(), b"img-4")
            c4.close()

            # Register a private Android URI requiring reverse-pull.
            svc.liveclip.register_files("ftok", [{"index": 0, "path": "content://x/y", "name": "doc.pdf", "size": 11, "mime": "application/pdf", "requiresPull": True}])

            peer_got = {}
            def _peer_fetch():
                hf = keyboard_bridge.build_agent_headers(ident, "GET", b"", scope="liveclip:blob:ftok/0")
                cf = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
                cf.request("GET", "/api/clip/blob/ftok/0", headers=hf)
                rf = cf.getresponse()
                peer_got["status"] = rf.status
                peer_got["data"] = rf.read()
                cf.close()

            ft = threading.Thread(target=_peer_fetch, daemon=True)
            ft.start()

            # BentoBar polls /clip/pull-requests and fulfills via /clip/fulfill/{reqId}.
            cp = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
            cp.request("GET", "/clip/pull-requests?wait=3")
            rp = cp.getresponse()
            self.assertEqual(rp.status, 200)
            pr_obj = json.loads(rp.read().decode("utf-8"))
            cp.close()
            req_info = pr_obj["request"]
            self.assertIsNotNone(req_info)
            self.assertEqual(req_info["name"], "doc.pdf")

            cf2 = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
            cf2.request("POST", f"/clip/fulfill/{req_info['reqId']}", body=b"hello-world", headers={"Content-Type": "application/pdf"})
            rf2 = cf2.getresponse()
            self.assertEqual(rf2.status, 200)
            rf2.read()
            cf2.close()

            ft.join(timeout=5)
            self.assertEqual(peer_got.get("status"), 200)
            self.assertEqual(peer_got.get("data"), b"hello-world")
        finally:
            srv.shutdown()
            srv.server_close()

    def test_health_includes_self_tailscale_ip_key(self):
        _, srv, port = self._start_bridge()
        try:
            c = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
            c.request("GET", "/health")
            r = c.getresponse()
            self.assertEqual(r.status, 200)
            data = json.loads(r.read().decode("utf-8"))
            c.close()
            self.assertIn("selfTailscaleIp", data)
            self.assertIsInstance(data["selfTailscaleIp"], str)
        finally:
            srv.shutdown()
            srv.server_close()


if __name__ == "__main__":
    unittest.main()
