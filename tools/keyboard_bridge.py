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
import queue
import re
import secrets
import socket
import sys
import threading
import time
import urllib.parse
from typing import Any, Callable

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey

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

LIVECLIP_MAX_EVENTS = 32
LIVECLIP_EVENT_TTL_SEC = 600.0
LIVECLIP_MAX_STAGED_BLOBS = 4
LIVECLIP_MAX_STAGED_BLOB_BYTES = 20 * 1024 * 1024
LIVECLIP_MAX_REGISTERED_FILES = 6
LIVECLIP_BLOB_TTL_SEC = 600.0
LIVECLIP_NONCE_TTL_SEC = 300.0
LIVECLIP_CLOCK_SKEW_SEC = 300
LIVECLIP_STREAM_CHUNK = 64 * 1024
LIVECLIP_ALLOWED_FILE_PREFIXES = ("/storage/emulated/", "/mnt/shared/")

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
        self.liveclip = LiveClipBridgeState(clock=self._clock)
        self._self_ts_lock = threading.Lock()
        self._self_ts_ip = ""
        self._self_ts_at = 0.0

    def _detect_self_tailscale_ip(self) -> str:
        now = self._clock()
        with self._self_ts_lock:
            if self._self_ts_at > 0.0 and (now - self._self_ts_at) < 30.0:
                return self._self_ts_ip
        ip_found = ""
        try:
            st = nettransfer_bridge.read_tailscale_status()
            if isinstance(st, dict):
                self_node = st.get("self")
                if isinstance(self_node, dict):
                    cand = str(self_node.get("ip") or "").strip()
                    if cand:
                        ip_found = cand
                if not ip_found:
                    for key in ("selfIp", "tailscaleIp"):
                        cand = str(st.get(key) or "").strip()
                        if cand:
                            ip_found = cand
                            break
        except Exception:
            pass
        if not ip_found:
            try:
                import subprocess
                out = subprocess.check_output(["tailscale", "ip", "-4"], timeout=1.5, text=True)
                for line in out.splitlines():
                    cand = line.strip()
                    try:
                        addr = ipaddress.ip_address(cand)
                        if isinstance(addr, ipaddress.IPv4Address) and addr in nettransfer_bridge._TAILSCALE_CGNAT:
                            ip_found = cand
                            break
                    except ValueError:
                        continue
            except Exception:
                pass
        with self._self_ts_lock:
            self._self_ts_ip = ip_found
            self._self_ts_at = now
        return ip_found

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
            "selfTailscaleIp": self._detect_self_tailscale_ip(),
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


class LiveClipAuthError(RuntimeError):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


class _ReversePullRequest:
    def __init__(self, req_id: str, token: str, idx: int, name: str, size: int, mime_type: str):
        self.req_id = req_id
        self.token = token
        self.idx = idx
        self.name = name
        self.size = size
        self.mime_type = mime_type
        self.queue: queue.Queue[bytes | None] = queue.Queue(maxsize=16)
        self.ready = threading.Event()
        self.content_type = mime_type or "application/octet-stream"
        self.content_length: int | None = size if size > 0 else None
        self.failed = False
        self.error = ""


class LiveClipBridgeState:
    """In-memory Ed25519 peer keyring, inbound event ring, blob/file staging, and reverse-pull pipe."""

    def __init__(self, clock: Callable[[], float] | None = None):
        self._clock = clock or time.monotonic
        self._lock = threading.Lock()
        self._event_cond = threading.Condition(self._lock)
        self._pull_cond = threading.Condition(self._lock)

        self._peers: dict[str, dict[str, Any]] = {}
        self._nonces: dict[str, float] = {}

        self._next_seq = 0
        self._events: list[tuple[float, dict[str, Any]]] = []

        self._staged_blobs: dict[str, dict[str, Any]] = {}
        self._staged_order: list[str] = []

        self._registered_files: dict[str, dict[str, Any]] = {}
        self._registered_order: list[str] = []

        self._pending_pulls: list[_ReversePullRequest] = []
        self._active_pulls: dict[str, _ReversePullRequest] = {}

    def replace_peers(self, peers: Any) -> int:
        if not isinstance(peers, list):
            raise ValueError("peers must be a list")
        next_map: dict[str, dict[str, Any]] = {}
        for item in peers:
            if not isinstance(item, dict):
                continue
            dev_id = str(item.get("deviceId") or "").strip()
            pub_b64 = str(item.get("publicKey") or "").strip()
            enabled = bool(item.get("liveClipEnabled", True))
            if not dev_id or not pub_b64 or not enabled:
                continue
            try:
                pub_bytes = base64.b64decode(pub_b64, validate=True)
                if len(pub_bytes) != 32:
                    continue
                pub_key = Ed25519PublicKey.from_public_bytes(pub_bytes)
            except Exception:
                continue
            next_map[dev_id] = {
                "deviceId": dev_id,
                "displayName": str(item.get("displayName") or "").strip(),
                "publicKey": pub_key,
                "liveClipEnabled": True,
            }
        with self._lock:
            self._peers = next_map
        return len(next_map)

    def peer_count(self) -> int:
        with self._lock:
            return len(self._peers)

    def _record_nonce_locked(self, dev_id: str, nonce: str, now: float) -> bool:
        if len(self._nonces) > 512:
            cutoff = now - LIVECLIP_NONCE_TTL_SEC
            self._nonces = {k: v for k, v in self._nonces.items() if v >= cutoff}
        key = f"{dev_id}\x00{nonce}"
        seen = self._nonces.get(key)
        if seen is not None and (now - seen) < LIVECLIP_NONCE_TTL_SEC:
            return False
        self._nonces[key] = now
        return True

    def verify_peer_request(self, headers: Any, method: str, scope: str, body_bytes: bytes) -> dict[str, Any]:
        dev_id = str(headers.get("X-NetTransfer-Device") or "").strip()
        api_ver = str(headers.get("X-NetTransfer-Agent-API") or "").strip()
        ts_raw = str(headers.get("X-NetTransfer-Timestamp") or "").strip()
        nonce = str(headers.get("X-NetTransfer-Nonce") or "").strip()
        body_digest = str(headers.get("X-NetTransfer-Body-Digest") or "").strip()
        sig_b64 = str(headers.get("X-NetTransfer-Signature") or "").strip()
        if not dev_id or api_ver != str(AGENT_API_VERSION) or not ts_raw or not nonce or not body_digest or not sig_b64:
            raise LiveClipAuthError(401, "missing authentication headers")
        try:
            ts = int(ts_raw)
        except ValueError as exc:
            raise LiveClipAuthError(401, "invalid timestamp") from exc
        if abs(int(time.time()) - ts) > LIVECLIP_CLOCK_SKEW_SEC:
            raise LiveClipAuthError(401, "timestamp skew")

        with self._lock:
            peer = self._peers.get(dev_id)
        if peer is None:
            raise LiveClipAuthError(401, "unknown peer")
        if not peer.get("liveClipEnabled"):
            raise LiveClipAuthError(403, "peer disabled")

        got_digest = base64.b64encode(hashlib.sha256(body_bytes).digest()).decode("ascii")
        if got_digest != body_digest:
            raise LiveClipAuthError(401, "body digest mismatch")

        upper_method = str(method or "GET").strip().upper()
        msg = f"v{AGENT_API_VERSION}:{dev_id}:{ts}:{nonce}:{upper_method}:{body_digest}"
        if scope and scope.strip():
            msg = f"{msg}:{scope.strip()}"
        try:
            sig_bytes = base64.b64decode(sig_b64, validate=True)
            peer["publicKey"].verify(sig_bytes, msg.encode("utf-8"))
        except (ValueError, InvalidSignature) as exc:
            raise LiveClipAuthError(401, "signature verification failed") from exc

        now = self._clock()
        with self._lock:
            if not self._record_nonce_locked(dev_id, nonce, now):
                raise LiveClipAuthError(401, "replay nonce")
        return peer

    def _prune_events_locked(self, now: float) -> None:
        cutoff = now - LIVECLIP_EVENT_TTL_SEC
        self._events = [(t, ev) for t, ev in self._events if t >= cutoff]

    def push_inbound_event(self, event: dict[str, Any], source_peer: dict[str, Any]) -> dict[str, Any]:
        with self._event_cond:
            now = self._clock()
            self._prune_events_locked(now)
            self._next_seq += 1
            ev = dict(event)
            ev["seq"] = self._next_seq
            ev["sourceDeviceId"] = source_peer["deviceId"]
            if source_peer.get("displayName"):
                ev["sourceDeviceName"] = source_peer["displayName"]
            self._events.append((now, ev))
            if len(self._events) > LIVECLIP_MAX_EVENTS:
                self._events = self._events[-LIVECLIP_MAX_EVENTS:]
            self._event_cond.notify_all()
            return ev

    def poll_inbound(self, after_seq: int, wait_sec: float) -> dict[str, Any]:
        wait_sec = max(0.0, min(25.0, float(wait_sec)))
        deadline = self._clock() + wait_sec
        with self._event_cond:
            while True:
                now = self._clock()
                self._prune_events_locked(now)
                if after_seq > self._next_seq:
                    after_seq = 0
                out = [ev for _, ev in self._events if int(ev.get("seq") or 0) > after_seq]
                if out or wait_sec <= 0.0:
                    return {"events": out, "lastSeq": self._next_seq}
                remaining = deadline - self._clock()
                if remaining <= 0.0:
                    return {"events": [], "lastSeq": self._next_seq}
                self._event_cond.wait(timeout=remaining)

    def _prune_staged_locked(self, now: float) -> None:
        cutoff = now - LIVECLIP_BLOB_TTL_SEC
        keep_order = []
        for tok in self._staged_order:
            entry = self._staged_blobs.get(tok)
            if entry is None:
                continue
            if entry["createdAt"] < cutoff:
                self._staged_blobs.pop(tok, None)
                continue
            keep_order.append(tok)
        self._staged_order = keep_order

    def stage_blob(self, token: str, content_type: str, data: bytes) -> dict[str, Any]:
        tok = str(token or "").strip()
        if not tok or "/" in tok:
            raise ValueError("invalid token")
        if len(data) > LIVECLIP_MAX_STAGED_BLOB_BYTES:
            raise ValueError("blob exceeds 20 MiB")
        sha_hex = hashlib.sha256(data).hexdigest()
        with self._lock:
            now = self._clock()
            self._prune_staged_locked(now)
            while len(self._staged_blobs) >= LIVECLIP_MAX_STAGED_BLOBS and self._staged_order:
                old = self._staged_order.pop(0)
                self._staged_blobs.pop(old, None)
            self._staged_blobs[tok] = {
                "data": data,
                "contentType": content_type or "application/octet-stream",
                "sha256": sha_hex,
                "createdAt": now,
            }
            if tok in self._staged_order:
                self._staged_order.remove(tok)
            self._staged_order.append(tok)
        return {"ok": True, "token": tok, "size": len(data), "sha256": sha_hex}

    def get_staged_blob(self, token: str) -> dict[str, Any] | None:
        with self._lock:
            self._prune_staged_locked(self._clock())
            entry = self._staged_blobs.get(token)
            if entry is None:
                return None
            if token in self._staged_order:
                self._staged_order.remove(token)
                self._staged_order.append(token)
            return dict(entry)

    def _prune_registered_locked(self, now: float) -> None:
        cutoff = now - LIVECLIP_BLOB_TTL_SEC
        keep = []
        for tok in self._registered_order:
            entry = self._registered_files.get(tok)
            if entry is None:
                continue
            if entry["createdAt"] < cutoff:
                self._registered_files.pop(tok, None)
                continue
            keep.append(tok)
        self._registered_order = keep

    def register_files(self, token: str, files: Any) -> int:
        tok = str(token or "").strip()
        if not tok or "/" in tok:
            raise ValueError("invalid token")
        if not isinstance(files, list) or len(files) == 0:
            raise ValueError("files must be non-empty list")
        cleaned: dict[int, dict[str, Any]] = {}
        for f in files:
            if not isinstance(f, dict):
                continue
            idx = int(f.get("index", -1))
            if idx < 0:
                continue
            cleaned[idx] = {
                "index": idx,
                "path": str(f.get("path") or "").strip(),
                "name": str(f.get("name") or "").strip(),
                "size": int(f.get("size") or 0),
                "mime": str(f.get("mime") or "application/octet-stream").strip() or "application/octet-stream",
                "requiresPull": bool(f.get("requiresPull", False)),
            }
        if not cleaned:
            raise ValueError("no valid files registered")
        with self._lock:
            now = self._clock()
            self._prune_registered_locked(now)
            while len(self._registered_files) >= LIVECLIP_MAX_REGISTERED_FILES and self._registered_order:
                old = self._registered_order.pop(0)
                self._registered_files.pop(old, None)
            self._registered_files[tok] = {"files": cleaned, "createdAt": now}
            if tok in self._registered_order:
                self._registered_order.remove(tok)
            self._registered_order.append(tok)
        return len(cleaned)

    def get_registered_file(self, token: str, idx: int) -> dict[str, Any] | None:
        with self._lock:
            self._prune_registered_locked(self._clock())
            entry = self._registered_files.get(token)
            if entry is None:
                return None
            rec = entry["files"].get(idx)
            return dict(rec) if rec is not None else None

    def open_reverse_pull(self, token: str, rec: dict[str, Any]) -> _ReversePullRequest:
        req = _ReversePullRequest(
            req_id=secrets.token_hex(12),
            token=token,
            idx=int(rec["index"]),
            name=str(rec.get("name") or ""),
            size=int(rec.get("size") or 0),
            mime_type=str(rec.get("mime") or "application/octet-stream"),
        )
        with self._pull_cond:
            self._active_pulls[req.req_id] = req
            self._pending_pulls.append(req)
            self._pull_cond.notify_all()
        return req

    def next_pull_request(self, wait_sec: float) -> dict[str, Any] | None:
        wait_sec = max(0.0, min(25.0, float(wait_sec)))
        deadline = self._clock() + wait_sec
        with self._pull_cond:
            while True:
                if self._pending_pulls:
                    req = self._pending_pulls.pop(0)
                    return {
                        "reqId": req.req_id,
                        "token": req.token,
                        "index": req.idx,
                        "name": req.name,
                        "size": req.size,
                        "mime": req.mime_type,
                    }
                if wait_sec <= 0.0:
                    return None
                remaining = deadline - self._clock()
                if remaining <= 0.0:
                    return None
                self._pull_cond.wait(timeout=remaining)

    def get_active_pull(self, req_id: str) -> _ReversePullRequest | None:
        with self._lock:
            return self._active_pulls.get(req_id)

    def close_reverse_pull(self, req_id: str) -> None:
        with self._lock:
            req = self._active_pulls.pop(req_id, None)
            if req is not None:
                req.failed = True
                try:
                    req.queue.put_nowait(None)
                except queue.Full:
                    pass
                req.ready.set()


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

        def _forward_auth_headers(self) -> dict[str, str]:
            out: dict[str, str] = {}
            for key in (
                "X-NetTransfer-Device",
                "X-NetTransfer-Agent-API",
                "X-NetTransfer-Timestamp",
                "X-NetTransfer-Nonce",
                "X-NetTransfer-Body-Digest",
                "X-NetTransfer-Signature",
                "User-Agent",
                "Content-Type",
            ):
                val = self.headers.get(key)
                if val:
                    out[key] = val
            return out

        def _send_raw(self, code: int, body: bytes, content_type: str = "application/json; charset=utf-8") -> None:
            self.send_response(code)
            self.send_header("Content-Type", content_type)
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.close_connection = True
            self.end_headers()
            if body:
                self.wfile.write(body)

        def _is_safe_registered_path(self, path_str: str) -> bool:
            if not path_str:
                return False
            try:
                real = os.path.realpath(path_str)
            except OSError:
                return False
            if not os.path.isfile(real):
                return False
            return any(real.startswith(prefix) for prefix in LIVECLIP_ALLOWED_FILE_PREFIXES)

        def _proxy_simple(self, method: str, host: str, port: int, target_path: str, body: bytes | None, timeout: float = 5.0) -> None:
            hdrs = self._forward_auth_headers()
            if body is not None:
                hdrs["Content-Length"] = str(len(body))
            hdrs["Connection"] = "close"
            conn = http.client.HTTPConnection(host, port, timeout=timeout)
            try:
                conn.request(method, target_path, body=body, headers=hdrs)
                resp = conn.getresponse()
                data = resp.read(MAX_BODY_BYTES)
                ct = resp.getheader("Content-Type") or "application/json; charset=utf-8"
                self._send_raw(resp.status, data, ct)
            except Exception as exc:
                self._send_json(502, {"ok": False, "error": str(exc) or exc.__class__.__name__})
            finally:
                TargetConnectionPool._close_quietly(conn)

        def _handle_proxy_blob(self, qs: dict[str, list[str]]) -> None:
            try:
                host, port = validate_target_host_port((qs.get("host") or [""])[0], (qs.get("port") or [DEFAULT_TARGET_PORT])[0])
            except ValueError as exc:
                self._send_json(400, {"ok": False, "error": str(exc)})
                return
            token = (qs.get("token") or [""])[0].strip()
            idx = (qs.get("idx") or ["0"])[0].strip()
            if not token or "/" in token or not idx.isdigit():
                self._send_json(400, {"ok": False, "error": "invalid token or idx"})
                return
            hdrs = self._forward_auth_headers()
            hdrs["Connection"] = "close"
            conn = http.client.HTTPConnection(host, port, timeout=10.0)
            try:
                conn.request("GET", f"/api/clip/blob/{token}/{idx}", headers=hdrs)
                resp = conn.getresponse()
                ct = resp.getheader("Content-Type") or "application/octet-stream"
                cl = resp.getheader("Content-Length")
                sha_hdr = resp.getheader("X-NetTransfer-SHA256")
                self.send_response(resp.status)
                self.send_header("Content-Type", ct)
                self.send_header("Cache-Control", "no-store")
                if cl and cl.isdigit():
                    self.send_header("Content-Length", cl)
                if sha_hdr:
                    self.send_header("X-NetTransfer-SHA256", sha_hdr)
                self.send_header("Connection", "close")
                self.close_connection = True
                self.end_headers()
                if conn.sock is not None:
                    conn.sock.settimeout(None)
                while True:
                    chunk = resp.read(LIVECLIP_STREAM_CHUNK)
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                pass
            except Exception as exc:
                if not getattr(self, "_headers_sent_flag", False):
                    try:
                        self._send_json(502, {"ok": False, "error": str(exc)})
                    except Exception:
                        pass
            finally:
                TargetConnectionPool._close_quietly(conn)

        def _handle_peer_clip_blob(self, token: str, idx_str: str) -> None:
            if not token or "/" in token or not idx_str.isdigit():
                self._send_json(404, {"ok": False, "error": "not found"})
                return
            idx = int(idx_str)
            scope = f"liveclip:blob:{token}/{idx_str}"
            try:
                service.liveclip.verify_peer_request(self.headers, "GET", scope, b"")
            except LiveClipAuthError as exc:
                self._send_json(exc.status, {"ok": False, "error": str(exc)})
                return

            if idx == 0:
                staged = service.liveclip.get_staged_blob(token)
                if staged is not None:
                    data = staged["data"]
                    self.send_response(200)
                    self.send_header("Content-Type", staged["contentType"])
                    self.send_header("Content-Length", str(len(data)))
                    self.send_header("X-NetTransfer-SHA256", staged["sha256"])
                    self.send_header("Cache-Control", "no-store")
                    self.send_header("Connection", "close")
                    self.close_connection = True
                    self.end_headers()
                    self.wfile.write(data)
                    return

            rec = service.liveclip.get_registered_file(token, idx)
            if rec is None:
                self._send_json(404, {"ok": False, "error": "blob not found"})
                return

            if not rec.get("requiresPull") and self._is_safe_registered_path(rec.get("path", "")):
                real = os.path.realpath(rec["path"])
                size = os.path.getsize(real)
                self.send_response(200)
                self.send_header("Content-Type", rec["mime"])
                self.send_header("Content-Length", str(size))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Connection", "close")
                self.close_connection = True
                self.end_headers()
                with open(real, "rb") as f:
                    while True:
                        chunk = f.read(LIVECLIP_STREAM_CHUNK)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
                        self.wfile.flush()
                return

            # Reverse-pull pipe for Android-private content:// URIs.
            pull_req = service.liveclip.open_reverse_pull(token, rec)
            try:
                if not pull_req.ready.wait(timeout=15.0) or pull_req.failed:
                    self._send_json(502, {"ok": False, "error": pull_req.error or "reverse pull timed out"})
                    return
                self.send_response(200)
                self.send_header("Content-Type", pull_req.content_type)
                if pull_req.content_length is not None and pull_req.content_length >= 0:
                    self.send_header("Content-Length", str(pull_req.content_length))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Connection", "close")
                self.close_connection = True
                self.end_headers()
                while True:
                    try:
                        chunk = pull_req.queue.get(timeout=30.0)
                    except queue.Empty:
                        break
                    if chunk is None:
                        break
                    self.wfile.write(chunk)
                    self.wfile.flush()
            finally:
                service.liveclip.close_reverse_pull(pull_req.req_id)

        def do_GET(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            path = parsed.path
            qs = urllib.parse.parse_qs(parsed.query)

            # Peer-facing Ed25519-authenticated blob endpoint (reachable over Tailscale).
            if path.startswith("/api/clip/blob/"):
                parts = path[len("/api/clip/blob/"):].split("/")
                if len(parts) == 2:
                    self._handle_peer_clip_blob(parts[0], parts[1])
                else:
                    self._send_json(404, {"ok": False, "error": "not found"})
                return

            if not self._authorize():
                return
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
            if path == "/clip/proxy/blob":
                self._handle_proxy_blob(qs)
                return
            if path == "/clip/proxy/pull-status":
                try:
                    host, port = validate_target_host_port((qs.get("host") or [""])[0], (qs.get("port") or [DEFAULT_TARGET_PORT])[0])
                except ValueError as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                    return
                job_id = (qs.get("jobId") or [""])[0].strip()
                if not job_id or "/" in job_id:
                    self._send_json(400, {"ok": False, "error": "invalid jobId"})
                    return
                self._proxy_simple("GET", host, port, f"/api/clip/pull-status/{job_id}", None, timeout=3.0)
                return
            if path == "/clip/inbound/poll":
                try:
                    after_seq = int((qs.get("after") or ["0"])[0])
                    wait_sec = float((qs.get("wait") or ["0"])[0])
                except ValueError:
                    self._send_json(400, {"ok": False, "error": "invalid poll params"})
                    return
                self._send_json(200, service.liveclip.poll_inbound(after_seq, wait_sec))
                return
            if path == "/clip/pull-requests":
                try:
                    wait_sec = float((qs.get("wait") or ["0"])[0])
                except ValueError:
                    wait_sec = 0.0
                req = service.liveclip.next_pull_request(wait_sec)
                self._send_json(200, {"ok": True, "request": req})
                return
            self._send_json(404, {"ok": False, "error": "not found"})

        def do_POST(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            path = parsed.path
            qs = urllib.parse.parse_qs(parsed.query)

            # Peer-facing Ed25519-authenticated announce endpoint (reachable over Tailscale).
            if path == "/api/clip/announce":
                try:
                    length = int(self.headers.get("Content-Length") or "0")
                except ValueError:
                    self._send_json(400, {"ok": False, "error": "invalid Content-Length"})
                    return
                if length <= 0 or length > 512 * 1024:
                    self._send_json(400, {"ok": False, "error": "invalid body length"})
                    return
                raw = self.rfile.read(length)
                try:
                    peer = service.liveclip.verify_peer_request(self.headers, "POST", "liveclip:announce", raw)
                except LiveClipAuthError as exc:
                    self._send_json(exc.status, {"ok": False, "error": str(exc)})
                    return
                try:
                    ev = json.loads(raw.decode("utf-8"))
                    if not isinstance(ev, dict):
                        raise ValueError("event must be JSON object")
                except Exception as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                    return
                saved = service.liveclip.push_inbound_event(ev, peer)
                self._send_json(200, {"ok": True, "revId": saved.get("revId", ""), "seq": saved.get("seq", 0)})
                return

            if not self._authorize():
                return

            if path == "/clip/proxy/announce":
                try:
                    host, port = validate_target_host_port((qs.get("host") or [""])[0], (qs.get("port") or [DEFAULT_TARGET_PORT])[0])
                    length = int(self.headers.get("Content-Length") or "0")
                    if length <= 0 or length > 512 * 1024:
                        raise ValueError("invalid body length")
                    raw = self.rfile.read(length)
                except ValueError as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                    return
                self._proxy_simple("POST", host, port, "/api/clip/announce", raw, timeout=2.5)
                return

            if path == "/clip/proxy/materialize":
                try:
                    host, port = validate_target_host_port((qs.get("host") or [""])[0], (qs.get("port") or [DEFAULT_TARGET_PORT])[0])
                    length = int(self.headers.get("Content-Length") or "0")
                    raw = self.rfile.read(length) if 0 < length <= 64 * 1024 else b""
                except ValueError as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                    return
                self._proxy_simple("POST", host, port, "/api/clip/materialize", raw, timeout=4.0)
                return

            if path == "/clip/proxy/pull-cancel":
                try:
                    host, port = validate_target_host_port((qs.get("host") or [""])[0], (qs.get("port") or [DEFAULT_TARGET_PORT])[0])
                    job_id = (qs.get("jobId") or [""])[0].strip()
                    if not job_id or "/" in job_id:
                        raise ValueError("invalid jobId")
                    length = int(self.headers.get("Content-Length") or "0")
                    raw = self.rfile.read(length) if 0 < length <= 16 * 1024 else b""
                except ValueError as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                    return
                self._proxy_simple("POST", host, port, f"/api/clip/pull-cancel/{job_id}", raw, timeout=3.0)
                return

            if path.startswith("/clip/stage-blob/"):
                token = path[len("/clip/stage-blob/"):].strip()
                try:
                    length = int(self.headers.get("Content-Length") or "0")
                except ValueError:
                    self._send_json(400, {"ok": False, "error": "invalid Content-Length"})
                    return
                if length <= 0 or length > LIVECLIP_MAX_STAGED_BLOB_BYTES:
                    self._send_json(413, {"ok": False, "error": "blob size out of range"})
                    return
                chunks: list[bytes] = []
                remaining = length
                while remaining > 0:
                    part = self.rfile.read(min(LIVECLIP_STREAM_CHUNK, remaining))
                    if not part:
                        break
                    chunks.append(part)
                    remaining -= len(part)
                data = b"".join(chunks)
                try:
                    res = service.liveclip.stage_blob(token, self.headers.get("Content-Type") or "application/octet-stream", data)
                    self._send_json(200, res)
                except ValueError as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                return

            if path.startswith("/clip/fulfill/"):
                req_id = path[len("/clip/fulfill/"):].strip()
                pull_req = service.liveclip.get_active_pull(req_id)
                if pull_req is None:
                    self._send_json(404, {"ok": False, "error": "pull request not found"})
                    return
                try:
                    length = int(self.headers.get("Content-Length") or "0")
                except ValueError:
                    pull_req.failed = True
                    pull_req.error = "invalid Content-Length"
                    pull_req.ready.set()
                    self._send_json(400, {"ok": False, "error": "invalid Content-Length"})
                    return
                ct = self.headers.get("Content-Type")
                if ct:
                    pull_req.content_type = ct
                if length >= 0:
                    pull_req.content_length = length
                pull_req.ready.set()
                remaining = length
                while remaining > 0:
                    part = self.rfile.read(min(LIVECLIP_STREAM_CHUNK, remaining))
                    if not part:
                        break
                    remaining -= len(part)
                    try:
                        pull_req.queue.put(part, timeout=30.0)
                    except queue.Full:
                        pull_req.failed = True
                        break
                try:
                    pull_req.queue.put(None, timeout=5.0)
                except queue.Full:
                    pass
                self._send_json(200, {"ok": True})
                return

            if path == "/clip/peers":
                try:
                    length = int(self.headers.get("Content-Length") or "0")
                    if length <= 0 or length > 2 * 1024 * 1024:
                        raise ValueError("invalid body length")
                    raw = self.rfile.read(length)
                    obj = json.loads(raw.decode("utf-8"))
                    peers = obj.get("peers") if isinstance(obj, dict) else obj
                    count = service.liveclip.replace_peers(peers)
                    self._send_json(200, {"ok": True, "count": count})
                except Exception as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                return

            if path == "/clip/register-files":
                try:
                    req = self._read_json_body()
                    count = service.liveclip.register_files(req.get("token"), req.get("files"))
                    self._send_json(200, {"ok": True, "count": count})
                except Exception as exc:
                    self._send_json(400, {"ok": False, "error": str(exc)})
                return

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
