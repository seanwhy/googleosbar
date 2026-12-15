#!/usr/bin/env python3
"""Zero-dependency Windows cursor & click activity telemetry daemon (port 19880).

Works inside RDP and remote desktop sessions via `user32.GetCursorPos`
and `user32.GetAsyncKeyState`, requiring zero third-party packages and zero admin rights.
Serves HTTP/1.1 Keep-Alive `GET /api/input/activity` and `GET /health`.
"""

from __future__ import annotations

import argparse
import ctypes
import http.server
import json
import math
import os
import signal
import socket
import threading
import time
from collections import deque

DEFAULT_PORT = 19880
NO_ACTIVITY_MS = 999_999
CURSOR_ACTIVE_WINDOW_SEC = 1.0


class POINT(ctypes.Structure):
    _fields_ = [("x", ctypes.c_long), ("y", ctypes.c_long)]


class WinActivityTracker:
    def __init__(self, device_id: str = "") -> None:
        self.device_id = device_id.strip()
        self.start_mono = time.monotonic()
        self._lock = threading.Lock()
        self._last_cursor_move_mono: float | None = None
        self._last_click_mono: float | None = None
        self._last_x: int | None = None
        self._last_y: int | None = None
        self._pending_px: float = 0.0
        self._pending_since: float = 0.0
        self._delta_window: deque[tuple[float, float]] = deque()
        self._prev_buttons_down = False

    def _trim_deltas_locked(self, now: float) -> float:
        cutoff = now - 0.35
        while self._delta_window and self._delta_window[0][0] < cutoff:
            self._delta_window.popleft()
        return sum(d for _, d in self._delta_window)

    def poll_once(self, x: int, y: int, any_button_down: bool) -> None:
        now = time.monotonic()
        with self._lock:
            if self._last_x is not None and self._last_y is not None:
                dx = x - self._last_x
                dy = y - self._last_y
                if dx != 0 or dy != 0:
                    dist = math.hypot(dx, dy)
                    self._last_x = x
                    self._last_y = y
                    if now - self._pending_since > 0.35:
                        self._pending_px = 0.0
                        self._pending_since = now
                    self._pending_px += dist
                    self._delta_window.append((now, dist))
                    self._trim_deltas_locked(now)
                    if dist >= 3.0 or self._pending_px >= 5.0:
                        self._last_cursor_move_mono = now
                        self._pending_px = 0.0
            else:
                self._last_x = x
                self._last_y = y
                self._pending_since = now

            if any_button_down and not self._prev_buttons_down:
                self._last_click_mono = now
                self._last_cursor_move_mono = now
            self._prev_buttons_down = any_button_down

    def snapshot(self) -> dict:
        now = time.monotonic()
        with self._lock:
            cursor_age = (
                int(round(max(0.0, now - self._last_cursor_move_mono) * 1000.0))
                if self._last_cursor_move_mono is not None
                else NO_ACTIVITY_MS
            )
            click_age = (
                int(round(max(0.0, now - self._last_click_mono) * 1000.0))
                if self._last_click_mono is not None
                else NO_ACTIVITY_MS
            )
            delta_px = int(round(self._trim_deltas_locked(now)))
            uptime_ms = int(round(max(0.0, now - self.start_mono) * 1000.0))

        return {
            "ok": True,
            "deviceId": self.device_id,
            "platform": "windows",
            "cursorMoveAgeMs": cursor_age,
            "trackpadAgeMs": NO_ACTIVITY_MS,
            "clickAgeMs": click_age,
            "scrollAgeMs": NO_ACTIVITY_MS,
            "cursorDeltaPx": delta_px,
            "trackpadGesture": False,
            "cursorMoving": cursor_age <= int(CURSOR_ACTIVE_WINDOW_SEC * 1000),
            "trackpadActive": False,
            "permissionMode": "user32_poll",
            "uptimeMs": uptime_ms,
        }


def start_windows_monitor(tracker: WinActivityTracker, stop_event: threading.Event) -> None:
    user32 = ctypes.windll.user32  # type: ignore[attr-defined]
    user32.GetCursorPos.argtypes = [ctypes.POINTER(POINT)]
    user32.GetCursorPos.restype = ctypes.c_bool
    user32.GetAsyncKeyState.argtypes = [ctypes.c_int]
    user32.GetAsyncKeyState.restype = ctypes.c_short

    def loop() -> None:
        pt = POINT()
        while not stop_event.is_set():
            try:
                if user32.GetCursorPos(ctypes.byref(pt)):
                    down = (
                        ((user32.GetAsyncKeyState(0x01) & 0x8000) != 0)
                        or ((user32.GetAsyncKeyState(0x02) & 0x8000) != 0)
                        or ((user32.GetAsyncKeyState(0x04) & 0x8000) != 0)
                    )
                    tracker.poll_once(int(pt.x), int(pt.y), down)
            except Exception:
                pass
            stop_event.wait(0.03)

    t = threading.Thread(target=loop, name="win-cursor-poll", daemon=True)
    t.start()


class ThreadingWinActivityServer(http.server.ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def make_handler(tracker: WinActivityTracker) -> type[http.server.BaseHTTPRequestHandler]:
    class WinActivityHandler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def setup(self) -> None:
            super().setup()
            try:
                self.connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                self.connection.settimeout(60.0)
            except OSError:
                pass

        def _send_json(self, code: int, payload: dict) -> None:
            body = json.dumps(payload, separators=(",", ":")).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            if str(self.headers.get("Connection") or "").lower() == "close":
                self.send_header("Connection", "close")
                self.close_connection = True
            else:
                self.send_header("Connection", "keep-alive")
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self) -> None:
            path = self.path.split("?", 1)[0]
            if path in ("/api/input/activity", "/health"):
                self._send_json(200, tracker.snapshot())
                return
            self._send_json(404, {"ok": False, "error": "not found"})

        def log_message(self, format: str, *args) -> None:
            pass

    return WinActivityHandler


def main() -> int:
    parser = argparse.ArgumentParser(description="Windows cursor activity telemetry daemon")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind IP address (default: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"Listen port (default: {DEFAULT_PORT})")
    parser.add_argument("--device-id", default=os.environ.get("NETTRANSFER_DEVICE_ID", ""), help="Optional deviceId")
    args = parser.parse_args()

    tracker = WinActivityTracker(device_id=args.device_id)
    stop_event = threading.Event()
    start_windows_monitor(tracker, stop_event)

    srv = ThreadingWinActivityServer((args.bind, args.port), make_handler(tracker))
    print(f"Windows input activity daemon listening on {args.bind}:{args.port}")

    def handle_sig(_signum, _frame):
        stop_event.set()
        threading.Thread(target=srv.shutdown, daemon=True).start()

    signal.signal(signal.SIGINT, handle_sig)
    if hasattr(signal, "SIGTERM"):
        signal.signal(signal.SIGTERM, handle_sig)

    try:
        srv.serve_forever()
    finally:
        stop_event.set()
        srv.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
