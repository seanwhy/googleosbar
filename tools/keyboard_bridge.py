#!/usr/bin/env python3
"""Persistent HTTP/1.1 Keep-Alive Tailscale keyboard bridge for Debian VM (port 19879)."""

from __future__ import annotations

import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import http.server
import ipaddress
import json
import os
import re
import secrets
import socket
import sys
import threading
import time
import urllib.parse
from typing import Any, Callable

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

import nettransfer_bridge

BRIDGE_PORT = 19879
DEFAULT_TARGET_PORT = 19878
DEFAULT_ACTIVITY_PORT = 19878
FALLBACK_ACTIVITY_PORT = 19880
TAILSCALE_CACHE_TTL_SEC = 15.0
CONNECT_TIMEOUT_SEC = 1.0
READ_TIMEOUT_SEC = 1.5
ACTIVITY_CONNECT_TIMEOUT_SEC = 0.25
ACTIVITY_READ_TIMEOUT_SEC = 0.35
ACTIVITY_WAKE_CONNECT_TIMEOUT_SEC = 1.5
ACTIVITY_WAKE_READ_TIMEOUT_SEC = 1.0
ACTIVITY_FALLBACK_CONNECT_TIMEOUT_SEC = 0.4
ACTIVITY_WAKE_MIN_INTERVAL_SEC = 2.0
ACTIVITY_FALLBACK_COOLDOWN_SEC = 60.0
ACTIVITY_PORT_CACHE_TTL_SEC = 30.0
VPS_READ_TIMEOUT_SEC = 6.0
POOL_MAX_IDLE_SEC = 60.0
POOL_MAX_PER_TARGET = 4
CLIENT_IDLE_TIMEOUT_SEC = 60.0
MAX_BODY_BYTES = 1024 * 1024

AGENT_API_VERSION = 1
SIGNATURE_VERSION = "v1"
DEFAULT_IDENTITY_PATHS = (
    "/home/droid/.config/nettransfer/agent.json",
    "/mnt/shared/Codes/.nettransfer/agent.json",
    nettransfer_bridge.AGENT_CONFIG,
)


class VpsIdentityError(RuntimeError):
    pass


class VpsUpstreamError(RuntimeError):
    pass


def load_vm_identity(paths: tuple[str, ...] | list[str] = DEFAULT_IDENTITY_PATHS) -> dict[str, Any] | None:
    for path in paths:
        if not path or not os.path.isfile(path):
            continue
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
        except Exception:
            continue
        if not isinstance(data, dict):
            continue
        if bool(data.get("revoked")):
            continue
        device_id = str(data.get("deviceId") or "").strip()
        private_key = str(data.get("privateKey") or "").strip()
        if not device_id or not private_key:
            continue
        try:
            key_bytes = base64.b64decode(private_key, validate=True)
        except Exception:
            continue
        if len(key_bytes) not in (32, 64):
            continue
        vps_url = str(data.get("vpsUrl") or nettransfer_bridge.DEFAULT_VPS_URL).strip().rstrip("/")
        if not (vps_url.startswith("http://") or vps_url.startswith("https://")):
            vps_url = nettransfer_bridge.DEFAULT_VPS_URL
        display_name = str(data.get("displayName") or "").strip() or "googlebook"
        return {
            "vpsUrl": vps_url,
            "displayName": display_name,
            "deviceId": device_id,
            "privateKey": private_key,
        }
    return None


def sign_digest(
    identity: dict[str, Any],
    method: str,
    digest_base64: str,
    unix_seconds: int,
    nonce: str,
    scope: str | None = None,
) -> str:
    device_id = str(identity.get("deviceId") or "").strip()
    priv_b64 = str(identity.get("privateKey") or "").strip()
    if not device_id or not priv_b64:
        raise VpsIdentityError("NetTransfer identity is missing deviceId or privateKey")
    key_bytes = base64.b64decode(priv_b64)
    if len(key_bytes) not in (32, 64):
        raise ValueError("NetTransfer privateKey must be 32 or 64 bytes")
    priv = Ed25519PrivateKey.from_private_bytes(key_bytes[:32])
    upper_method = str(method or "GET").strip().upper()
    clean_digest = digest_base64.strip()
    msg = f"{SIGNATURE_VERSION}:{device_id}:{int(unix_seconds)}:{nonce}:{upper_method}:{clean_digest}"
    if scope and scope.strip():
        msg = f"{msg}:{scope.strip()}"
    sig = priv.sign(msg.encode("utf-8"))
    return base64.b64encode(sig).decode("ascii")


def build_agent_headers(
    identity: dict[str, Any],
    method: str,
    body_bytes: bytes,
    unix_seconds: int | None = None,
    nonce: str | None = None,
    scope: str | None = None,
) -> dict[str, str]:
    ts = int(time.time()) if unix_seconds is None else int(unix_seconds)
    req_nonce = nonce if nonce is not None else secrets.token_hex(12)
    digest = base64.b64encode(hashlib.sha256(body_bytes).digest()).decode("ascii")
    sig = sign_digest(identity, method, digest, ts, req_nonce, scope)
    return {
        "X-NetTransfer-Device": str(identity["deviceId"]).strip(),
        "X-NetTransfer-Agent-API": str(AGENT_API_VERSION),
        "X-NetTransfer-Timestamp": str(ts),
        "X-NetTransfer-Nonce": req_nonce,
        "X-NetTransfer-Body-Digest": digest,
        "X-NetTransfer-Signature": sig,
        "User-Agent": f"NetTransfer-Agent/{AGENT_API_VERSION}",
    }


def _read_vps_error_detail(body_bytes: bytes, status: int) -> str:
    text = body_bytes.decode("utf-8", "replace").strip() if body_bytes else ""
    if text:
        try:
            obj = json.loads(text)
            if isinstance(obj, dict) and obj.get("error"):
                return f"HTTP {status}: {obj['error']}"
        except Exception:
            pass
        return f"HTTP {status}: {text[:200]}"
    return f"HTTP {status}"


class VpsConnectionPool:
    """Thread-safe HTTP/HTTPS keep-alive connection pool for VPS relay requests."""

    def __init__(self, timeout_sec: float = VPS_READ_TIMEOUT_SEC, max_idle_sec: float = POOL_MAX_IDLE_SEC):
        self.timeout_sec = timeout_sec
        self.max_idle_sec = max_idle_sec
        self._lock = threading.Lock()
        self._pool: dict[tuple[str, str, int], list[tuple[http.client.HTTPConnection, float]]] = {}

    def _open(self, scheme: str, host: str, port: int) -> http.client.HTTPConnection:
        if scheme == "https":
            conn: http.client.HTTPConnection = http.client.HTTPSConnection(host, port, timeout=self.timeout_sec)
        else:
            conn = http.client.HTTPConnection(host, port, timeout=self.timeout_sec)
        conn.connect()
        if conn.sock is not None:
            try:
                conn.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            except OSError:
                pass
            conn.sock.settimeout(self.timeout_sec)
        return conn

    def request(
        self,
        method: str,
        url: str,
        headers: dict[str, str] | None = None,
        body: bytes | None = None,
    ) -> tuple[int, bytes]:
        parsed = urllib.parse.urlparse(url)
        scheme = (parsed.scheme or "https").lower()
        host = parsed.hostname or ""
        if not host:
            raise ValueError(f"invalid VPS URL: {url}")
        port = parsed.port or (443 if scheme == "https" else 80)
        path = parsed.path or "/"
        if parsed.query:
            path = f"{path}?{parsed.query}"

        key = (scheme, host, port)
        now = time.monotonic()
        conn: http.client.HTTPConnection | None = None
        was_reused = False
        stale: list[http.client.HTTPConnection] = []
        with self._lock:
            bucket = self._pool.get(key)
            while bucket:
                candidate, last_used = bucket.pop()
                if (now - last_used) > self.max_idle_sec or candidate.sock is None:
                    stale.append(candidate)
                    continue
                conn = candidate
                was_reused = True
                break
        for s in stale:
            TargetConnectionPool._close_quietly(s)

        req_headers = {"Connection": "keep-alive"}
        if headers:
            req_headers.update(headers)

        for attempt in (0, 1):
            if conn is None:
                conn = self._open(scheme, host, port)
                was_reused = False
            try:
                conn.request(method, path, body=body, headers=req_headers)
                resp = conn.getresponse()
                resp_body = resp.read()
                conn_hdr = str(resp.getheader("Connection") or "").lower()
                if resp.will_close or "close" in conn_hdr:
                    TargetConnectionPool._close_quietly(conn)
                else:
                    with self._lock:
                        bucket = self._pool.setdefault(key, [])
                        if len(bucket) >= 4:
                            dropped, _ = bucket.pop(0)
                            TargetConnectionPool._close_quietly(dropped)
                        bucket.append((conn, time.monotonic()))
                return resp.status, resp_body
            except (http.client.HTTPException, OSError, EOFError):
                TargetConnectionPool._close_quietly(conn)
                conn = None
                if attempt == 0 and was_reused:
                    continue
                raise

        raise RuntimeError("unreachable VPS connection retry state")

    def close_all(self) -> None:
        with self._lock:
            conns = [c for bucket in self._pool.values() for c, _ in bucket]
            self._pool.clear()
        for c in conns:
            TargetConnectionPool._close_quietly(c)


_SAFE_HOSTNAME_RE = re.compile(r"^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$")


def validate_target_host_port(host: Any, port: Any = DEFAULT_TARGET_PORT) -> tuple[str, int]:
    clean_host = str(host or "").strip()
    if not clean_host or len(clean_host) > 253:
        raise ValueError("missing or invalid target host")
    try:
        ipaddress.ip_address(clean_host)
    except ValueError:
        if not _SAFE_HOSTNAME_RE.fullmatch(clean_host):
            raise ValueError(f"invalid target host: {clean_host}")

    if port is None or port == "":
        clean_port = DEFAULT_TARGET_PORT
    else:
        try:
            clean_port = int(port)
        except (TypeError, ValueError) as exc:
            raise ValueError(f"invalid target port: {port}") from exc
    if not (1 <= clean_port <= 65535):
        raise ValueError(f"target port out of range: {clean_port}")
    return clean_host, clean_port


class TailscalePeerCache:
    """Caches `tailscale status --json` peer metadata to classify Direct vs DERP."""

    def __init__(
        self,
        ttl_sec: float = TAILSCALE_CACHE_TTL_SEC,
        status_fetcher: Callable[[], dict] | None = None,
        clock: Callable[[], float] | None = None,
    ):
        self.ttl_sec = ttl_sec
        self._fetcher = status_fetcher or nettransfer_bridge.read_tailscale_status
        self._clock = clock or time.monotonic
        self._lock = threading.Lock()
        self._loaded_at = 0.0
        self._peers_by_ip: dict[str, dict] = {}
        self._peer_count = 0

    def _refresh_locked(self) -> None:
        try:
            status = self._fetcher()
        except Exception:
            status = {}
        by_ip: dict[str, dict] = {}
        nodes = status.get("nodes") if isinstance(status, dict) else None
        if isinstance(nodes, list):
            for n in nodes:
                if not isinstance(n, dict):
                    continue
                ip = str(n.get("ip") or "").strip()
                if ip:
                    by_ip[ip] = dict(n)
        self._peers_by_ip = by_ip
        self._peer_count = len(by_ip)
        self._loaded_at = self._clock()

    def lookup_ip(self, ip: str) -> dict | None:
        now = self._clock()
        with self._lock:
            if self._loaded_at == 0.0 or (now - self._loaded_at) >= self.ttl_sec:
                self._refresh_locked()
            node = self._peers_by_ip.get(ip)
            return dict(node) if node else None

    def peer_count(self) -> int:
        now = self._clock()
        with self._lock:
            if self._loaded_at == 0.0 or (now - self._loaded_at) >= self.ttl_sec:
                self._refresh_locked()
            return self._peer_count


class TargetConnectionPool:
    """Thread-safe HTTP/1.1 Keep-Alive + TCP_NODELAY connection pool per (host, port)."""

    def __init__(
        self,
        connect_timeout: float = CONNECT_TIMEOUT_SEC,
        read_timeout: float = READ_TIMEOUT_SEC,
        max_idle_sec: float = POOL_MAX_IDLE_SEC,
        max_per_target: int = POOL_MAX_PER_TARGET,
        clock: Callable[[], float] | None = None,
    ):
        self.connect_timeout = connect_timeout
        self.read_timeout = read_timeout
        self.max_idle_sec = max_idle_sec
        self.max_per_target = max(1, int(max_per_target))
        self._clock = clock or time.monotonic
        self._lock = threading.Lock()
        self._pool: dict[tuple[str, int], list[tuple[http.client.HTTPConnection, float]]] = {}

    def _open_connection(
        self,
        host: str,
        port: int,
        connect_timeout: float | None = None,
        read_timeout: float | None = None,
    ) -> http.client.HTTPConnection:
        c_timeout = self.connect_timeout if connect_timeout is None else connect_timeout
        r_timeout = self.read_timeout if read_timeout is None else read_timeout
        conn = http.client.HTTPConnection(host, port, timeout=c_timeout)
        conn.connect()
        if conn.sock is not None:
            try:
                conn.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            except OSError:
                pass
            try:
                conn.sock.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
            except OSError:
                pass
            conn.sock.settimeout(r_timeout)
        return conn

    def has_connection(self, host: str, port: int) -> bool:
        key = (host, port)
        now = self._clock()
        with self._lock:
            bucket = self._pool.get(key)
            if not bucket:
                return False
            return any((now - last_used) <= self.max_idle_sec and conn.sock is not None for conn, last_used in bucket)

    def _checkout(self, key: tuple[str, int]) -> http.client.HTTPConnection | None:
        now = self._clock()
        stale: list[http.client.HTTPConnection] = []
        chosen: http.client.HTTPConnection | None = None
        with self._lock:
            bucket = self._pool.get(key)
            while bucket:
                conn, last_used = bucket.pop()
                if (now - last_used) > self.max_idle_sec or conn.sock is None:
                    stale.append(conn)
                    continue
                chosen = conn
                break
            if bucket is not None and len(bucket) == 0:
                self._pool.pop(key, None)
        for conn in stale:
            self._close_quietly(conn)
        return chosen

    def _checkin(self, key: tuple[str, int], conn: http.client.HTTPConnection) -> None:
        now = self._clock()
        dropped: http.client.HTTPConnection | None = None
        with self._lock:
            bucket = self._pool.setdefault(key, [])
            if len(bucket) >= self.max_per_target:
                dropped, _ = bucket.pop(0)
            bucket.append((conn, now))
        if dropped is not None:
            self._close_quietly(dropped)

    @staticmethod
    def _close_quietly(conn: http.client.HTTPConnection | None) -> None:
        if conn is None:
            return
        try:
            conn.close()
        except Exception:
            pass

    def pool_size(self) -> int:
        with self._lock:
            return sum(len(bucket) for bucket in self._pool.values())

    def close_all(self) -> None:
        with self._lock:
            conns = [conn for bucket in self._pool.values() for conn, _ in bucket]
            self._pool.clear()
        for conn in conns:
            self._close_quietly(conn)

    def request(
        self,
        method: str,
        host: str,
        port: int,
        path: str,
        body: bytes | None = None,
        headers: dict[str, str] | None = None,
        connect_timeout: float | None = None,
        read_timeout: float | None = None,
    ) -> tuple[int, bytes]:
        key = (host, port)
        conn = self._checkout(key)
        was_reused = conn is not None

        req_headers = {"Connection": "keep-alive"}
        if headers:
            req_headers.update(headers)

        for attempt in (0, 1):
            if conn is None:
                if connect_timeout is None and read_timeout is None:
                    conn = self._open_connection(host, port)
                else:
                    conn = self._open_connection(
                        host,
                        port,
                        connect_timeout=connect_timeout,
                        read_timeout=read_timeout,
                    )
                was_reused = False
            elif read_timeout is not None and conn.sock is not None:
                conn.sock.settimeout(read_timeout)
            try:
                conn.request(method, path, body=body, headers=req_headers)
                resp = conn.getresponse()
                resp_body = resp.read()
                conn_hdr = str(resp.getheader("Connection") or "").lower()
                should_close = resp.will_close or ("close" in conn_hdr)
                if should_close:
                    self._close_quietly(conn)
                else:
                    if read_timeout is not None and conn.sock is not None:
                        try:
                            conn.sock.settimeout(self.read_timeout)
                        except OSError:
                            self._close_quietly(conn)
                            return resp.status, resp_body
                    self._checkin(key, conn)
                return resp.status, resp_body
            except (http.client.HTTPException, OSError, EOFError):
                self._close_quietly(conn)
                conn = None
                if attempt == 0 and was_reused:
                    continue
                raise

        raise RuntimeError("unreachable connection retry state")


class KeyboardBridgeService:
    """Implements /health, /keyboard/ping, /keyboard/forward, /keyboard/activity, /keyboard/devices, and /keyboard/relay."""

    def __init__(
        self,
        port: int = BRIDGE_PORT,
        pool: TargetConnectionPool | None = None,
        peer_cache: TailscalePeerCache | None = None,
        identity_paths: tuple[str, ...] | list[str] = DEFAULT_IDENTITY_PATHS,
        vps_request: Callable[[str, str, dict[str, str], bytes | None], tuple[int, bytes]] | None = None,
        activity_pool: TargetConnectionPool | None = None,
        clock: Callable[[], float] | None = None,
    ):
        self.port = port
        self._clock = clock or time.monotonic
        self.pool = pool or TargetConnectionPool()
        self.activity_pool = activity_pool or TargetConnectionPool(
            connect_timeout=ACTIVITY_CONNECT_TIMEOUT_SEC,
            read_timeout=ACTIVITY_READ_TIMEOUT_SEC,
            max_per_target=2,
            clock=self._clock,
        )
        self.peer_cache = peer_cache or TailscalePeerCache()
        self.identity_paths = tuple(identity_paths)
        self.vps_pool = VpsConnectionPool()
        self._vps_request = vps_request or self.vps_pool.request
        self._activity_executor = ThreadPoolExecutor(max_workers=8, thread_name_prefix="kb-activity")
        self._activity_wake_executor = ThreadPoolExecutor(max_workers=16, thread_name_prefix="kb-act-wake")
        self._activity_port_lock = threading.Lock()
        self._activity_port_cache: dict[str, tuple[int, float]] = {}
        self._activity_fallback_cooldown: dict[tuple[str, int], float] = {}
        self._activity_wake_state: dict[str, dict[str, Any]] = {}
        self.activity_wake_connect_timeout = ACTIVITY_WAKE_CONNECT_TIMEOUT_SEC
        self.activity_wake_read_timeout = ACTIVITY_WAKE_READ_TIMEOUT_SEC
        self.activity_fallback_connect_timeout = ACTIVITY_FALLBACK_CONNECT_TIMEOUT_SEC
        self.activity_wake_min_interval = ACTIVITY_WAKE_MIN_INTERVAL_SEC
        self.activity_fallback_cooldown_sec = ACTIVITY_FALLBACK_COOLDOWN_SEC

    def _require_identity(self) -> dict[str, Any]:
        ident = load_vm_identity(self.identity_paths)
        if ident is None:
            raise VpsIdentityError("VM NetTransfer identity is not enrolled")
        return ident

    def health(self) -> dict[str, Any]:
        ident = load_vm_identity(self.identity_paths)
        return {
            "ok": True,
            "port": self.port,
            "tailscalePeers": self.peer_cache.peer_count(),
            "poolSize": self.pool.pool_size(),
            "identityReady": ident is not None,
            "selfDeviceId": ident["deviceId"] if ident else "",
            "selfDisplayName": ident["displayName"] if ident else "",
            "vpsUrl": ident["vpsUrl"] if ident else nettransfer_bridge.DEFAULT_VPS_URL,
        }

    def fetch_devices(self) -> dict[str, Any]:
        ident = self._require_identity()
        vps_url = ident["vpsUrl"]
        headers = build_agent_headers(ident, "GET", b"")
        try:
            status, body = self._vps_request("GET", f"{vps_url}/api/agent/v1/devices", headers, None)
            if status in (404, 405):
                headers = build_agent_headers(ident, "GET", b"")
                status, body = self._vps_request("GET", f"{vps_url}/api/devices", headers, None)
        except Exception as exc:
            raise VpsUpstreamError(str(exc) or exc.__class__.__name__) from exc

        if not (200 <= status < 300):
            raise VpsUpstreamError(_read_vps_error_detail(body, status))

        try:
            parsed = json.loads(body.decode("utf-8")) if body else {}
        except Exception as exc:
            raise VpsUpstreamError("invalid devices JSON from VPS") from exc

        if isinstance(parsed, list):
            devices = parsed
        elif isinstance(parsed, dict) and isinstance(parsed.get("devices"), list):
            devices = parsed["devices"]
        else:
            devices = []

        return {
            "ok": True,
            "selfDeviceId": ident["deviceId"],
            "selfDisplayName": ident["displayName"],
            "devices": devices,
        }

    def relay_keyboard(self, req: dict[str, Any]) -> dict[str, Any]:
        if not isinstance(req, dict):
            raise ValueError("relay body must be JSON object")
        ident = self._require_identity()
        target_id = str(req.get("targetDeviceId") or "").strip()
        if not target_id:
            raise ValueError("targetDeviceId is required")
        events = req.get("events")
        if not isinstance(events, list) or len(events) == 0:
            raise ValueError("events list must be non-empty")

        relay_payload = dict(req)
        relay_payload["targetDeviceId"] = target_id
        relay_payload["sourceDeviceId"] = ident["deviceId"]
        relay_payload["sourceName"] = str(req.get("sourceName") or "").strip() or ident["displayName"] or "googlebook"
        body_bytes = json.dumps(relay_payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")

        vps_url = ident["vpsUrl"]
        headers = {
            "Content-Type": "application/json; charset=utf-8",
            "Accept": "application/json",
        }
        headers.update(build_agent_headers(ident, "POST", body_bytes))
        try:
            status, resp_body = self._vps_request("POST", f"{vps_url}/api/agent/v1/keyboard/send", headers, body_bytes)
        except Exception as exc:
            raise VpsUpstreamError(str(exc) or exc.__class__.__name__) from exc

        if not (200 <= status < 300):
            raise VpsUpstreamError(_read_vps_error_detail(resp_body, status))

        try:
            ack = json.loads(resp_body.decode("utf-8")) if resp_body else {}
        except Exception:
            ack = {}
        if not isinstance(ack, dict):
            ack = {}

        return {
            "ok": True,
            "accepted": int(ack.get("accepted") or len(events)),
            "targetOnline": bool(ack.get("targetOnline", True)),
            "queued": int(ack.get("queued") or 0),
        }

    def ping_target(self, host: Any, port: Any = DEFAULT_TARGET_PORT, expected_device_id: Any = "") -> dict[str, Any]:
        clean_host, clean_port = validate_target_host_port(host, port)
        expected_id = str(expected_device_id or "").strip()

        peer = self.peer_cache.lookup_ip(clean_host)
        direct = bool(peer and peer.get("mode") == "direct")
        relay = str(peer.get("relay") or "").strip() if peer else ""

        t0 = time.monotonic()
        try:
            status, body = self.pool.request(
                "GET",
                clean_host,
                clean_port,
                "/api/keyboard/ping",
                headers={"Accept": "application/json"},
            )
            rtt_ms = round((time.monotonic() - t0) * 1000.0, 2)
        except Exception as exc:
            rtt_ms = round((time.monotonic() - t0) * 1000.0, 2)
            return {
                "ok": False,
                "host": clean_host,
                "port": clean_port,
                "deviceId": "",
                "rttMs": rtt_ms,
                "via": "tailscale",
                "direct": direct,
                "relay": relay,
                "error": str(exc) or exc.__class__.__name__,
            }

        try:
            pong = json.loads(body.decode("utf-8", "replace")) if body else {}
        except Exception:
            pong = {}

        if not (200 <= status < 300):
            err_msg = str(pong.get("error") or f"HTTP {status}") if isinstance(pong, dict) else f"HTTP {status}"
            return {
                "ok": False,
                "host": clean_host,
                "port": clean_port,
                "deviceId": "",
                "rttMs": rtt_ms,
                "via": "tailscale",
                "direct": direct,
                "relay": relay,
                "error": err_msg,
            }

        if not isinstance(pong, dict) or not pong.get("ok"):
            return {
                "ok": False,
                "host": clean_host,
                "port": clean_port,
                "deviceId": "",
                "rttMs": rtt_ms,
                "via": "tailscale",
                "direct": direct,
                "relay": relay,
                "error": "invalid ping reply",
            }

        reported_id = str(pong.get("deviceId") or "").strip()
        if expected_id and reported_id and reported_id != expected_id:
            return {
                "ok": False,
                "host": clean_host,
                "port": clean_port,
                "deviceId": reported_id,
                "rttMs": rtt_ms,
                "via": "tailscale",
                "direct": direct,
                "relay": relay,
                "error": f"device mismatch: {reported_id}",
            }

        return {
            "ok": True,
            "host": clean_host,
            "port": clean_port,
            "deviceId": reported_id,
            "rttMs": rtt_ms,
            "via": "tailscale",
            "direct": direct,
            "relay": relay,
            "error": "",
        }

    def forward_payload(self, host: Any, port: Any, payload: Any) -> dict[str, Any]:
        clean_host, clean_port = validate_target_host_port(host, port)
        if isinstance(payload, str):
            clean_str = payload.strip()
            if not clean_str:
                raise ValueError("empty payload string")
            body_bytes = clean_str.encode("utf-8")
        elif isinstance(payload, dict):
            body_bytes = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        else:
            raise ValueError("payload must be JSON object or string")

        t0 = time.monotonic()
        try:
            status, body = self.pool.request(
                "POST",
                clean_host,
                clean_port,
                "/api/keyboard/direct",
                body=body_bytes,
                headers={
                    "Content-Type": "application/json; charset=utf-8",
                    "Accept": "application/json",
                },
            )
            rtt_ms = round((time.monotonic() - t0) * 1000.0, 2)
        except Exception as exc:
            rtt_ms = round((time.monotonic() - t0) * 1000.0, 2)
            return {
                "ok": False,
                "accepted": 0,
                "lastSeq": 0,
                "rttMs": rtt_ms,
                "error": str(exc) or exc.__class__.__name__,
            }

        try:
            ack = json.loads(body.decode("utf-8", "replace")) if body else {}
        except Exception:
            ack = {}
        if not isinstance(ack, dict):
            ack = {}

        if 200 <= status < 300:
            return {
                "ok": True,
                "accepted": int(ack.get("accepted") or 0),
                "lastSeq": int(ack.get("lastSeq") or 0),
                "rttMs": rtt_ms,
                "error": "",
            }

        return {
            "ok": False,
            "accepted": 0,
            "lastSeq": 0,
            "rttMs": rtt_ms,
            "error": str(ack.get("error") or f"HTTP {status}"),
        }

    @staticmethod
    def _make_activity_ok(
        device_id: str,
        host: str,
        port: int,
        rtt_ms: int,
        data: dict[str, Any],
    ) -> dict[str, Any]:
        return {
            "deviceId": device_id or str(data.get("deviceId") or "").strip(),
            "host": host,
            "port": port,
            "ok": True,
            "rttMs": rtt_ms,
            "cursorMoveAgeMs": int(data.get("cursorMoveAgeMs", 999999)),
            "trackpadAgeMs": int(data.get("trackpadAgeMs", 999999)),
            "clickAgeMs": int(data.get("clickAgeMs", 999999)),
            "scrollAgeMs": int(data.get("scrollAgeMs", 999999)),
            "cursorDeltaPx": int(data.get("cursorDeltaPx", 0)),
            "trackpadGesture": bool(data.get("trackpadGesture", False)),
            "permissionMode": str(data.get("permissionMode") or ""),
            "error": "",
        }

    @staticmethod
    def _make_activity_err(
        device_id: str,
        host: str,
        port: int,
        rtt_ms: int,
        error: str,
    ) -> dict[str, Any]:
        return {
            "deviceId": device_id,
            "host": host,
            "port": port,
            "ok": False,
            "rttMs": rtt_ms,
            "cursorMoveAgeMs": 999999,
            "trackpadAgeMs": 999999,
            "clickAgeMs": 999999,
            "scrollAgeMs": 999999,
            "cursorDeltaPx": 0,
            "trackpadGesture": False,
            "permissionMode": "",
            "error": error,
        }

    def _query_activity_port(
        self,
        host: str,
        port: int,
        connect_timeout: float | None = None,
        read_timeout: float | None = None,
    ) -> tuple[dict[str, Any] | None, int, str, bool]:
        t0 = self._clock()
        try:
            status, body = self.activity_pool.request(
                "GET",
                host,
                port,
                "/api/input/activity",
                headers={"Accept": "application/json"},
                connect_timeout=connect_timeout,
                read_timeout=read_timeout,
            )
            rtt_ms = max(1, int(round((self._clock() - t0) * 1000.0)))
        except Exception as exc:
            rtt_ms = max(1, int(round((self._clock() - t0) * 1000.0)))
            is_timeout = isinstance(exc, (TimeoutError, socket.timeout))
            return None, rtt_ms, str(exc) or exc.__class__.__name__, is_timeout

        if not (200 <= status < 300):
            return None, rtt_ms, f"HTTP {status}", False

        try:
            data = json.loads(body.decode("utf-8", "replace")) if body else {}
        except Exception:
            return None, rtt_ms, "invalid activity JSON", False

        if not isinstance(data, dict) or not bool(data.get("ok")):
            err = str(data.get("error") or "activity ok=false") if isinstance(data, dict) else "invalid reply"
            return None, rtt_ms, err, False

        return data, rtt_ms, "", False

    def _run_wake_target(
        self,
        cache_key: str,
        device_id: str,
        host: str,
        primary_port: int,
        fallback_port: int | None,
    ) -> dict[str, Any]:
        last_rtt = 0
        try:
            data, rtt_ms, err, primary_timeout = self._query_activity_port(
                host,
                primary_port,
                connect_timeout=self.activity_wake_connect_timeout,
                read_timeout=self.activity_wake_read_timeout,
            )
            last_rtt = rtt_ms
            if data is not None:
                now = self._clock()
                with self._activity_port_lock:
                    self._activity_port_cache[cache_key] = (primary_port, now)
                    self._activity_wake_state[cache_key] = {
                        "in_flight": False,
                        "failures": 0,
                        "last_error": "",
                        "next_wake_at": 0.0,
                    }
                return self._make_activity_ok(device_id, host, primary_port, rtt_ms, data)

            primary_err = err or "unreachable"

            if fallback_port is not None and fallback_port != primary_port:
                now_fb = self._clock()
                with self._activity_port_lock:
                    cooldown_until = self._activity_fallback_cooldown.get((host, fallback_port), 0.0)
                if now_fb >= cooldown_until:
                    fb_connect = (
                        self.activity_fallback_connect_timeout
                        if primary_timeout
                        else self.activity_wake_connect_timeout
                    )
                    fb_data, fb_rtt, _fb_err, _fb_timeout = self._query_activity_port(
                        host,
                        fallback_port,
                        connect_timeout=fb_connect,
                        read_timeout=self.activity_wake_read_timeout,
                    )
                    if fb_data is not None:
                        now_ok = self._clock()
                        with self._activity_port_lock:
                            self._activity_fallback_cooldown.pop((host, fallback_port), None)
                            self._activity_port_cache[cache_key] = (fallback_port, now_ok)
                            self._activity_wake_state[cache_key] = {
                                "in_flight": False,
                                "failures": 0,
                                "last_error": "",
                                "next_wake_at": 0.0,
                            }
                        return self._make_activity_ok(device_id, host, fallback_port, fb_rtt, fb_data)
                    with self._activity_port_lock:
                        self._activity_fallback_cooldown[(host, fallback_port)] = (
                            self._clock() + self.activity_fallback_cooldown_sec
                        )

            now_fail = self._clock()
            with self._activity_port_lock:
                self._activity_port_cache.pop(cache_key, None)
                prev = self._activity_wake_state.get(cache_key) or {}
                prev_failures = int(prev.get("failures", 0))
                self._activity_wake_state[cache_key] = {
                    "in_flight": False,
                    "failures": prev_failures + 1,
                    "last_error": primary_err,
                    "next_wake_at": now_fail + self.activity_wake_min_interval,
                }
            return self._make_activity_err(device_id, host, primary_port, last_rtt, primary_err)
        except Exception as exc:
            err_msg = str(exc) or exc.__class__.__name__
            now_fail = self._clock()
            with self._activity_port_lock:
                self._activity_port_cache.pop(cache_key, None)
                prev = self._activity_wake_state.get(cache_key) or {}
                prev_failures = int(prev.get("failures", 0))
                self._activity_wake_state[cache_key] = {
                    "in_flight": False,
                    "failures": prev_failures + 1,
                    "last_error": err_msg,
                    "next_wake_at": now_fail + self.activity_wake_min_interval,
                }
            return self._make_activity_err(device_id, host, primary_port, last_rtt, err_msg)

    def _fetch_warm_activity(
        self,
        cache_key: str,
        device_id: str,
        host: str,
        preferred_port: int,
        primary_port: int,
        fallback_port: int | None,
    ) -> dict[str, Any]:
        data, rtt_ms, err, is_timeout = self._query_activity_port(host, preferred_port)
        if data is not None:
            now = self._clock()
            with self._activity_port_lock:
                self._activity_port_cache[cache_key] = (preferred_port, now)
                state = self._activity_wake_state.get(cache_key)
                if state is not None:
                    state["failures"] = 0
                    state["last_error"] = ""
                    state["next_wake_at"] = 0.0
            return self._make_activity_ok(device_id, host, preferred_port, rtt_ms, data)

        first_err = err or "unreachable"
        if preferred_port == primary_port and not is_timeout and fallback_port is not None and fallback_port != primary_port:
            now_fb = self._clock()
            with self._activity_port_lock:
                cooldown_until = self._activity_fallback_cooldown.get((host, fallback_port), 0.0)
            if now_fb >= cooldown_until:
                fb_data, fb_rtt, _fb_err, _fb_timeout = self._query_activity_port(host, fallback_port)
                if fb_data is not None:
                    now_ok = self._clock()
                    with self._activity_port_lock:
                        self._activity_fallback_cooldown.pop((host, fallback_port), None)
                        self._activity_port_cache[cache_key] = (fallback_port, now_ok)
                        state = self._activity_wake_state.get(cache_key)
                        if state is not None:
                            state["failures"] = 0
                            state["last_error"] = ""
                            state["next_wake_at"] = 0.0
                    return self._make_activity_ok(device_id, host, fallback_port, fb_rtt, fb_data)
                with self._activity_port_lock:
                    self._activity_fallback_cooldown[(host, fallback_port)] = (
                        self._clock() + self.activity_fallback_cooldown_sec
                    )

        now_fail = self._clock()
        with self._activity_port_lock:
            self._activity_port_cache.pop(cache_key, None)
            state = self._activity_wake_state.setdefault(
                cache_key,
                {"in_flight": False, "failures": 0, "last_error": "", "next_wake_at": 0.0},
            )
            prev_failures = int(state.get("failures", 0))
            state["failures"] = prev_failures + 1
            state["last_error"] = first_err
            if is_timeout and prev_failures == 0 and not bool(state.get("in_flight", False)):
                state["in_flight"] = True
                self._activity_wake_executor.submit(
                    self._run_wake_target,
                    cache_key,
                    device_id,
                    host,
                    primary_port,
                    fallback_port,
                )
            else:
                state["next_wake_at"] = now_fail + self.activity_wake_min_interval

        return self._make_activity_err(device_id, host, primary_port, rtt_ms, first_err)

    def fetch_activity_batch(self, targets: Any, timeout_ms: Any = 350) -> dict[str, Any]:
        if not isinstance(targets, list) or len(targets) == 0:
            raise ValueError("targets must be a non-empty list")
        if len(targets) > 16:
            raise ValueError("too many targets (max 16)")

        try:
            clean_timeout_ms = max(120, min(2000, int(timeout_ms if timeout_ms is not None else 350)))
        except (TypeError, ValueError) as exc:
            raise ValueError(f"invalid timeoutMs: {timeout_ms}") from exc

        validated: list[tuple[str, str, int, int | None]] = []
        for item in targets:
            if not isinstance(item, dict):
                raise ValueError("each target must be JSON object")
            device_id = str(item.get("deviceId") or "").strip()
            clean_host, primary_port = validate_target_host_port(
                item.get("host"),
                item.get("port", DEFAULT_ACTIVITY_PORT),
            )
            default_fb = FALLBACK_ACTIVITY_PORT if primary_port == DEFAULT_ACTIVITY_PORT else DEFAULT_ACTIVITY_PORT
            raw_fb = item.get("fallbackPort", default_fb)
            fallback_port: int | None = None
            if raw_fb not in (None, "", 0):
                _, fb_clean = validate_target_host_port(clean_host, raw_fb)
                if fb_clean != primary_port:
                    fallback_port = fb_clean
            validated.append((device_id, clean_host, primary_port, fallback_port))

        results: list[dict[str, Any] | None] = [None] * len(validated)
        pending: list[tuple[int, str, str, int, Any, str]] = []
        now = self._clock()

        for idx, (dev_id, host, p_port, fb_port) in enumerate(validated):
            cache_key = f"{dev_id}|{host}|{p_port}"
            has_primary_conn = self.activity_pool.has_connection(host, p_port)
            has_fb_conn = fb_port is not None and self.activity_pool.has_connection(host, fb_port)

            with self._activity_port_lock:
                entry = self._activity_port_cache.get(cache_key)
                cached_port = entry[0] if entry is not None and (now - entry[1]) < ACTIVITY_PORT_CACHE_TTL_SEC else None
                state = self._activity_wake_state.get(cache_key)

                if state is not None and bool(state.get("in_flight", False)):
                    err_msg = str(state.get("last_error") or "") or "connecting"
                    results[idx] = self._make_activity_err(dev_id, host, p_port, 0, err_msg)
                    continue

                if state is not None and int(state.get("failures", 0)) > 0:
                    if now >= float(state.get("next_wake_at", 0.0)):
                        state["in_flight"] = True
                        self._activity_wake_executor.submit(
                            self._run_wake_target,
                            cache_key,
                            dev_id,
                            host,
                            p_port,
                            fb_port,
                        )
                    err_msg = str(state.get("last_error") or "") or "connecting"
                    results[idx] = self._make_activity_err(dev_id, host, p_port, 0, err_msg)
                    continue

                if cached_port is not None or has_primary_conn or has_fb_conn:
                    preferred_port = cached_port if cached_port is not None else (
                        p_port if has_primary_conn or not has_fb_conn else fb_port
                    )
                    fut = self._activity_executor.submit(
                        self._fetch_warm_activity,
                        cache_key,
                        dev_id,
                        host,
                        preferred_port,
                        p_port,
                        fb_port,
                    )
                    pending.append((idx, dev_id, host, p_port, fut, "warm"))
                    continue

                self._activity_wake_state[cache_key] = {
                    "in_flight": True,
                    "failures": 0,
                    "last_error": "",
                    "next_wake_at": 0.0,
                }
                fut = self._activity_wake_executor.submit(
                    self._run_wake_target,
                    cache_key,
                    dev_id,
                    host,
                    p_port,
                    fb_port,
                )
                pending.append((idx, dev_id, host, p_port, fut, "initial_wake"))

        deadline = self._clock() + (clean_timeout_ms / 1000.0) + 0.15
        for idx, dev_id, host, p_port, fut, mode in pending:
            remaining = max(0.01, deadline - self._clock())
            try:
                results[idx] = fut.result(timeout=remaining)
            except Exception as exc:
                err_msg = "connecting" if mode == "initial_wake" else (str(exc) or "activity timeout")
                results[idx] = self._make_activity_err(dev_id, host, p_port, clean_timeout_ms, err_msg)

        return {"ok": True, "results": results}


class ThreadingKeyboardBridgeServer(http.server.ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def make_handler_class(
    service: KeyboardBridgeService,
    client_check: Callable[[str], bool] | None = None,
) -> type[http.server.BaseHTTPRequestHandler]:
    allow_client = client_check or nettransfer_bridge.is_local_management_client

    class KeyboardBridgeHandler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def setup(self) -> None:
            super().setup()
            try:
                self.connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            except OSError:
                pass
            try:
                self.connection.settimeout(CLIENT_IDLE_TIMEOUT_SEC)
            except OSError:
                pass

        def _send_json(self, code: int, payload: dict[str, Any]) -> None:
            body = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Content-Length", str(len(body)))
            if str(self.headers.get("Connection") or "").lower() == "close":
                self.send_header("Connection", "close")
                self.close_connection = True
            else:
                self.send_header("Connection", "keep-alive")
            self.end_headers()
            self.wfile.write(body)

        def _read_json_body(self) -> dict[str, Any]:
            try:
                length = int(self.headers.get("Content-Length") or "0")
            except ValueError as exc:
                raise ValueError("invalid Content-Length") from exc
            if length <= 0 or length > MAX_BODY_BYTES:
                raise ValueError("invalid body length")
            raw = self.rfile.read(length)
            data = json.loads(raw.decode("utf-8"))
            if not isinstance(data, dict):
                raise ValueError("JSON body must be object")
            return data

        def _authorize(self) -> bool:
            if allow_client(self.client_address[0]):
                return True
            self._send_json(403, {"ok": False, "error": "forbidden"})
            return False

        def do_OPTIONS(self) -> None:
            self.send_response(204)
            self.send_header("Access-Control-Allow-Origin", "*")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Content-Length", "0")
            self.send_header("Connection", "keep-alive")
            self.end_headers()

        def do_GET(self) -> None:
            if not self._authorize():
                return
            path = urllib.parse.urlparse(self.path).path
            if path == "/health":
                self._send_json(200, service.health())
                return
            if path == "/keyboard/devices":
                try:
                    self._send_json(200, service.fetch_devices())
                except VpsIdentityError as exc:
                    self._send_json(503, {"ok": False, "error": str(exc)})
                except VpsUpstreamError as exc:
                    self._send_json(502, {"ok": False, "error": str(exc)})
                except Exception as exc:
                    self._send_json(500, {"ok": False, "error": str(exc)})
                return
            self._send_json(404, {"ok": False, "error": "not found"})

        def do_POST(self) -> None:
            if not self._authorize():
                return
            path = urllib.parse.urlparse(self.path).path
            if path not in ("/keyboard/ping", "/keyboard/forward", "/keyboard/relay", "/keyboard/activity"):
                self._send_json(404, {"ok": False, "error": "not found"})
                return
            try:
                req = self._read_json_body()
            except Exception as exc:
                self._send_json(400, {"ok": False, "error": str(exc)})
                return

            try:
                if path == "/keyboard/ping":
                    res = service.ping_target(
                        req.get("host"),
                        req.get("port", DEFAULT_TARGET_PORT),
                        req.get("expectedDeviceId", ""),
                    )
                elif path == "/keyboard/forward":
                    res = service.forward_payload(
                        req.get("host"),
                        req.get("port", DEFAULT_TARGET_PORT),
                        req.get("payload"),
                    )
                elif path == "/keyboard/activity":
                    res = service.fetch_activity_batch(
                        req.get("targets"),
                        req.get("timeoutMs", 350),
                    )
                else:
                    res = service.relay_keyboard(req)
                self._send_json(200, res)
            except ValueError as exc:
                self._send_json(400, {"ok": False, "error": str(exc)})
            except VpsIdentityError as exc:
                self._send_json(503, {"ok": False, "error": str(exc)})
            except VpsUpstreamError as exc:
                self._send_json(502, {"ok": False, "error": str(exc)})
            except Exception as exc:
                self._send_json(500, {"ok": False, "error": str(exc)})

        def log_message(self, format: str, *args: Any) -> None:
            pass

    return KeyboardBridgeHandler


def start_keyboard_bridge_thread(
    port: int = BRIDGE_PORT,
    bind_host: str = "0.0.0.0",
    service: KeyboardBridgeService | None = None,
) -> tuple[ThreadingKeyboardBridgeServer | None, threading.Thread | None]:
    svc = service or KeyboardBridgeService(port=port)
    try:
        httpd = ThreadingKeyboardBridgeServer((bind_host, port), make_handler_class(svc))
        svc.port = httpd.server_address[1]
    except Exception as exc:
        print(f"Warning: could not start keyboard bridge on {bind_host}:{port}: {exc}", file=sys.stderr)
        return None, None

    t = threading.Thread(target=httpd.serve_forever, name="keyboard-bridge", daemon=True)
    t.start()
    return httpd, t


if __name__ == "__main__":
    srv, thread = start_keyboard_bridge_thread(BRIDGE_PORT)
    if srv is None or thread is None:
        sys.exit(1)
    print(f"Keyboard Tailscale bridge listening on port {BRIDGE_PORT}")
    try:
        thread.join()
    except KeyboardInterrupt:
        srv.shutdown()
        srv.server_close()
