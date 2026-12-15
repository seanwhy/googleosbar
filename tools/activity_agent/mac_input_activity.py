#!/usr/bin/env python3
"""Zero-dependency macOS cursor & trackpad activity telemetry daemon (port 19880).

Serves HTTP/1.1 Keep-Alive `GET /api/input/activity` and `GET /health` using
monotonic clock `ageMs` fields so BentoBar avoids any cross-machine clock skew.

Uses CoreGraphics `CGEventTapCreate` (kCGEventTapOptionListenOnly) when macOS
Accessibility / Input Monitoring is granted so trackpad gestures and continuous
two-finger trackpad scrolls are distinguished cleanly from plain mouse movement.
Falls back automatically to permission-free `CGEventSourceSecondsSinceLastEventType`
polling when tap creation is not permitted.
"""

from __future__ import annotations

import argparse
import ctypes
import ctypes.util
import http.server
import json
import math
import os
import signal
import socket
import sys
import threading
import time
from collections import deque

DEFAULT_PORT = 19880
NO_ACTIVITY_MS = 999_999
CURSOR_ACTIVE_WINDOW_SEC = 1.0
TRACKPAD_ACTIVE_WINDOW_SEC = 1.0

# CGEventType constants
K_CG_EVENT_LEFT_MOUSE_DOWN = 1
K_CG_EVENT_RIGHT_MOUSE_DOWN = 3
K_CG_EVENT_MOUSE_MOVED = 5
K_CG_EVENT_LEFT_MOUSE_DRAGGED = 6
K_CG_EVENT_RIGHT_MOUSE_DRAGGED = 7
K_CG_EVENT_SCROLL_WHEEL = 22
K_CG_EVENT_OTHER_MOUSE_DOWN = 25
K_CG_EVENT_OTHER_MOUSE_DRAGGED = 27
K_CG_EVENT_GESTURE = 29
K_CG_EVENT_MAGNIFY = 30
K_CG_EVENT_SWIPE = 31
K_CG_EVENT_TAP_DISABLED_BY_TIMEOUT = 0xFFFFFFFE
K_CG_EVENT_TAP_DISABLED_BY_USER_INPUT = 0xFFFFFFFF

# CGEventField constants
K_CG_SCROLL_WHEEL_EVENT_DELTA_AXIS_1 = 11
K_CG_SCROLL_WHEEL_EVENT_DELTA_AXIS_2 = 12
K_CG_SCROLL_WHEEL_EVENT_IS_CONTINUOUS = 88
K_CG_SCROLL_WHEEL_EVENT_SCROLL_PHASE = 99

# CGEventTap constants
K_CG_SESSION_EVENT_TAP = 1
K_CG_HEAD_INSERT_EVENT_TAP = 0
K_CG_EVENT_TAP_OPTION_LISTEN_ONLY = 1
K_CG_EVENT_SOURCE_STATE_COMBINED_SESSION_STATE = 0
K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE = 1


class CGPoint(ctypes.Structure):
    _fields_ = [("x", ctypes.c_double), ("y", ctypes.c_double)]


class ActivityTracker:
    def __init__(self, device_id: str = "") -> None:
        self.device_id = device_id.strip()
        self.start_mono = time.monotonic()
        self._lock = threading.Lock()
        self._last_cursor_move_mono: float | None = None
        self._last_trackpad_mono: float | None = None
        self._last_click_mono: float | None = None
        self._last_scroll_mono: float | None = None
        self._last_x: float | None = None
        self._last_y: float | None = None
        self._pending_px: float = 0.0
        self._pending_since: float = 0.0
        self._delta_window: deque[tuple[float, float]] = deque()
        self._last_gesture_flag_mono: float | None = None
        self.permission_mode = "initializing"

    def _trim_deltas_locked(self, now: float) -> float:
        cutoff = now - 0.35
        while self._delta_window and self._delta_window[0][0] < cutoff:
            self._delta_window.popleft()
        return sum(d for _, d in self._delta_window)

    def record_cursor_xy(self, x: float, y: float, now: float | None = None) -> None:
        t = time.monotonic() if now is None else now
        with self._lock:
            if self._last_x is not None and self._last_y is not None:
                dist = math.hypot(x - self._last_x, y - self._last_y)
                self._last_x = x
                self._last_y = y
                if dist <= 0.0:
                    return
                if t - self._pending_since > 0.35:
                    self._pending_px = 0.0
                    self._pending_since = t
                self._pending_px += dist
                self._delta_window.append((t, dist))
                self._trim_deltas_locked(t)
                if dist >= 2.5 or self._pending_px >= 4.0:
                    self._last_cursor_move_mono = t
                    self._pending_px = 0.0
            else:
                self._last_x = x
                self._last_y = y
                self._pending_since = t

    def record_cursor_age(self, age_sec: float, now: float) -> None:
        if age_sec < 0 or age_sec > 3600:
            return
        ts = max(0.0, now - age_sec)
        with self._lock:
            if self._last_cursor_move_mono is None or ts > self._last_cursor_move_mono:
                self._last_cursor_move_mono = ts

    def record_click(self, now: float | None = None, age_sec: float = 0.0) -> None:
        t = time.monotonic() if now is None else now
        ts = max(0.0, t - max(0.0, age_sec))
        with self._lock:
            if self._last_click_mono is None or ts > self._last_click_mono:
                self._last_click_mono = ts
            if self._last_cursor_move_mono is None or ts > self._last_cursor_move_mono:
                self._last_cursor_move_mono = ts

    def record_scroll(self, is_trackpad: bool, now: float | None = None, age_sec: float = 0.0) -> None:
        t = time.monotonic() if now is None else now
        ts = max(0.0, t - max(0.0, age_sec))
        with self._lock:
            if self._last_scroll_mono is None or ts > self._last_scroll_mono:
                self._last_scroll_mono = ts
            if is_trackpad:
                if self._last_trackpad_mono is None or ts > self._last_trackpad_mono:
                    self._last_trackpad_mono = ts

    def record_trackpad_gesture(self, now: float | None = None) -> None:
        t = time.monotonic() if now is None else now
        with self._lock:
            self._last_trackpad_mono = t
            self._last_gesture_flag_mono = t

    def snapshot(self) -> dict:
        now = time.monotonic()
        with self._lock:
            cursor_age = (
                int(round(max(0.0, now - self._last_cursor_move_mono) * 1000.0))
                if self._last_cursor_move_mono is not None
                else NO_ACTIVITY_MS
            )
            trackpad_age = (
                int(round(max(0.0, now - self._last_trackpad_mono) * 1000.0))
                if self._last_trackpad_mono is not None
                else NO_ACTIVITY_MS
            )
            click_age = (
                int(round(max(0.0, now - self._last_click_mono) * 1000.0))
                if self._last_click_mono is not None
                else NO_ACTIVITY_MS
            )
            scroll_age = (
                int(round(max(0.0, now - self._last_scroll_mono) * 1000.0))
                if self._last_scroll_mono is not None
                else NO_ACTIVITY_MS
            )
            delta_px = int(round(self._trim_deltas_locked(now)))
            gesture_active = (
                self._last_gesture_flag_mono is not None
                and (now - self._last_gesture_flag_mono) <= TRACKPAD_ACTIVE_WINDOW_SEC
            )
            mode = self.permission_mode
            uptime_ms = int(round(max(0.0, now - self.start_mono) * 1000.0))

        return {
            "ok": True,
            "deviceId": self.device_id,
            "platform": "darwin",
            "cursorMoveAgeMs": cursor_age,
            "trackpadAgeMs": trackpad_age,
            "clickAgeMs": click_age,
            "scrollAgeMs": scroll_age,
            "cursorDeltaPx": delta_px,
            "trackpadGesture": gesture_active,
            "cursorMoving": cursor_age <= int(CURSOR_ACTIVE_WINDOW_SEC * 1000),
            "trackpadActive": trackpad_age <= int(TRACKPAD_ACTIVE_WINDOW_SEC * 1000),
            "permissionMode": mode,
            "uptimeMs": uptime_ms,
        }


def _load_mac_frameworks():
    cg_path = ctypes.util.find_library("CoreGraphics") or "/System/Library/Frameworks/CoreGraphics.framework/CoreGraphics"
    cf_path = ctypes.util.find_library("CoreFoundation") or "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation"
    cg = ctypes.CDLL(cg_path)
    cf = ctypes.CDLL(cf_path)

    # CoreGraphics signatures
    cg.CGEventGetLocation.argtypes = [ctypes.c_void_p]
    cg.CGEventGetLocation.restype = CGPoint
    cg.CGEventGetIntegerValueField.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
    cg.CGEventGetIntegerValueField.restype = ctypes.c_int64
    cg.CGEventTapEnable.argtypes = [ctypes.c_void_p, ctypes.c_bool]
    cg.CGEventTapEnable.restype = None
    cg.CGEventSourceSecondsSinceLastEventType.argtypes = [ctypes.c_uint32, ctypes.c_uint32]
    cg.CGEventSourceSecondsSinceLastEventType.restype = ctypes.c_double

    cg.CGEventTapCreate.argtypes = [
        ctypes.c_uint32,
        ctypes.c_uint32,
        ctypes.c_uint32,
        ctypes.c_uint64,
        ctypes.c_void_p,
        ctypes.c_void_p,
    ]
    cg.CGEventTapCreate.restype = ctypes.c_void_p

    # CoreFoundation signatures
    cf.CFMachPortCreateRunLoopSource.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_long]
    cf.CFMachPortCreateRunLoopSource.restype = ctypes.c_void_p
    cf.CFRunLoopGetCurrent.argtypes = []
    cf.CFRunLoopGetCurrent.restype = ctypes.c_void_p
    cf.CFRunLoopAddSource.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_void_p]
    cf.CFRunLoopAddSource.restype = None
    cf.CFRunLoopRun.argtypes = []
    cf.CFRunLoopRun.restype = None
    cf.CFRunLoopStop.argtypes = [ctypes.c_void_p]
    cf.CFRunLoopStop.restype = None
    cf.kCFRunLoopCommonModes = ctypes.c_void_p.in_dll(cf, "kCFRunLoopCommonModes")

    return cg, cf


def start_mac_monitor(tracker: ActivityTracker, stop_event: threading.Event) -> None:
    cg, cf = _load_mac_frameworks()
    tap_ready = threading.Event()
    tap_succeeded = [False]

    def run_event_tap() -> None:
        cb_type = ctypes.CFUNCTYPE(
            ctypes.c_void_p,
            ctypes.c_void_p,
            ctypes.c_uint32,
            ctypes.c_void_p,
            ctypes.c_void_p,
        )
        tap_port_holder: list[ctypes.c_void_p] = []

        @cb_type
        def on_event(proxy, etype, event, refcon):  # noqa: ARG001
            try:
                if etype in (K_CG_EVENT_TAP_DISABLED_BY_TIMEOUT, K_CG_EVENT_TAP_DISABLED_BY_USER_INPUT):
                    if tap_port_holder and tap_port_holder[0]:
                        cg.CGEventTapEnable(tap_port_holder[0], True)
                    return event

                now = time.monotonic()
                if etype in (
                    K_CG_EVENT_MOUSE_MOVED,
                    K_CG_EVENT_LEFT_MOUSE_DRAGGED,
                    K_CG_EVENT_RIGHT_MOUSE_DRAGGED,
                    K_CG_EVENT_OTHER_MOUSE_DRAGGED,
                ):
                    pt = cg.CGEventGetLocation(event)
                    tracker.record_cursor_xy(pt.x, pt.y, now)
                elif etype in (
                    K_CG_EVENT_LEFT_MOUSE_DOWN,
                    K_CG_EVENT_RIGHT_MOUSE_DOWN,
                    K_CG_EVENT_OTHER_MOUSE_DOWN,
                ):
                    pt = cg.CGEventGetLocation(event)
                    tracker.record_cursor_xy(pt.x, pt.y, now)
                    tracker.record_click(now)
                elif etype == K_CG_EVENT_SCROLL_WHEEL:
                    continuous = cg.CGEventGetIntegerValueField(event, K_CG_SCROLL_WHEEL_EVENT_IS_CONTINUOUS)
                    phase = cg.CGEventGetIntegerValueField(event, K_CG_SCROLL_WHEEL_EVENT_SCROLL_PHASE)
                    is_trackpad = (continuous != 0) or (phase != 0)
                    tracker.record_scroll(is_trackpad=is_trackpad, now=now)
                elif etype in (K_CG_EVENT_GESTURE, K_CG_EVENT_MAGNIFY, K_CG_EVENT_SWIPE):
                    tracker.record_trackpad_gesture(now)
            except Exception:
                pass
            return event

        mask = (
            (1 << K_CG_EVENT_LEFT_MOUSE_DOWN)
            | (1 << K_CG_EVENT_RIGHT_MOUSE_DOWN)
            | (1 << K_CG_EVENT_MOUSE_MOVED)
            | (1 << K_CG_EVENT_LEFT_MOUSE_DRAGGED)
            | (1 << K_CG_EVENT_RIGHT_MOUSE_DRAGGED)
            | (1 << K_CG_EVENT_SCROLL_WHEEL)
            | (1 << K_CG_EVENT_OTHER_MOUSE_DOWN)
            | (1 << K_CG_EVENT_OTHER_MOUSE_DRAGGED)
            | (1 << K_CG_EVENT_GESTURE)
            | (1 << K_CG_EVENT_MAGNIFY)
            | (1 << K_CG_EVENT_SWIPE)
        )
        cb_ptr = ctypes.cast(on_event, ctypes.c_void_p)
        port = cg.CGEventTapCreate(
            K_CG_SESSION_EVENT_TAP,
            K_CG_HEAD_INSERT_EVENT_TAP,
            K_CG_EVENT_TAP_OPTION_LISTEN_ONLY,
            mask,
            cb_ptr,
            None,
        )
        if not port:
            tap_succeeded[0] = False
            tap_ready.set()
            return

        tap_port_holder.append(port)
        # Keep ctypes callback alive for lifetime of run loop
        _callback_keepalive.append(on_event)
        src = cf.CFMachPortCreateRunLoopSource(None, port, 0)
        rl = cf.CFRunLoopGetCurrent()
        cf.CFRunLoopAddSource(rl, src, cf.kCFRunLoopCommonModes)
        cg.CGEventTapEnable(port, True)
        tracker.permission_mode = "event_tap"
        tap_succeeded[0] = True
        tap_ready.set()
        cf.CFRunLoopRun()

    def run_fallback_poll() -> None:
        tracker.permission_mode = "fallback_poll"
        prev_scroll_age = 9999.0
        while not stop_event.is_set():
            try:
                now = time.monotonic()
                move_age = min(
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE, K_CG_EVENT_MOUSE_MOVED),
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE, K_CG_EVENT_LEFT_MOUSE_DRAGGED),
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_COMBINED_SESSION_STATE, K_CG_EVENT_MOUSE_MOVED),
                )
                if move_age < 2.0:
                    tracker.record_cursor_age(move_age, now)

                click_age = min(
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE, K_CG_EVENT_LEFT_MOUSE_DOWN),
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE, K_CG_EVENT_RIGHT_MOUSE_DOWN),
                )
                if click_age < 2.0:
                    tracker.record_click(now, age_sec=click_age)

                scroll_age = cg.CGEventSourceSecondsSinceLastEventType(
                    K_CG_EVENT_SOURCE_STATE_HID_SYSTEM_STATE,
                    K_CG_EVENT_SCROLL_WHEEL,
                )
                if scroll_age < 2.0 and (scroll_age <= 0.15 or scroll_age < prev_scroll_age):
                    tracker.record_scroll(is_trackpad=False, now=now, age_sec=scroll_age)
                prev_scroll_age = scroll_age

                gesture_age = min(
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_COMBINED_SESSION_STATE, K_CG_EVENT_GESTURE),
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_COMBINED_SESSION_STATE, K_CG_EVENT_MAGNIFY),
                    cg.CGEventSourceSecondsSinceLastEventType(K_CG_EVENT_SOURCE_STATE_COMBINED_SESSION_STATE, K_CG_EVENT_SWIPE),
                )
                if gesture_age < 1.0:
                    tracker.record_trackpad_gesture(max(0.0, now - gesture_age))
            except Exception:
                pass
            stop_event.wait(0.04)

    t = threading.Thread(target=run_event_tap, name="mac-event-tap", daemon=True)
    t.start()
    tap_ready.wait(timeout=1.5)
    if not tap_succeeded[0]:
        print(
            "Warning: Quartz CGEventTap unavailable (grant Input Monitoring / Accessibility for trackpad distinction); using fallback_poll",
            file=sys.stderr,
        )
        poll_t = threading.Thread(target=run_fallback_poll, name="mac-fallback-poll", daemon=True)
        poll_t.start()


_callback_keepalive: list[object] = []


class ThreadingActivityServer(http.server.ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True


def make_handler(tracker: ActivityTracker) -> type[http.server.BaseHTTPRequestHandler]:
    class ActivityHandler(http.server.BaseHTTPRequestHandler):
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

    return ActivityHandler


def main() -> int:
    parser = argparse.ArgumentParser(description="macOS cursor/trackpad activity telemetry daemon")
    parser.add_argument("--bind", default="0.0.0.0", help="Bind IP address (default: 0.0.0.0)")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"Listen port (default: {DEFAULT_PORT})")
    parser.add_argument("--device-id", default=os.environ.get("NETTRANSFER_DEVICE_ID", ""), help="Optional deviceId")
    args = parser.parse_args()

    tracker = ActivityTracker(device_id=args.device_id)
    stop_event = threading.Event()
    start_mac_monitor(tracker, stop_event)

    srv = ThreadingActivityServer((args.bind, args.port), make_handler(tracker))
    print(f"macOS input activity daemon listening on {args.bind}:{args.port} (mode={tracker.permission_mode})")

    def handle_sig(_signum, _frame):
        stop_event.set()
        threading.Thread(target=srv.shutdown, daemon=True).start()

    signal.signal(signal.SIGINT, handle_sig)
    signal.signal(signal.SIGTERM, handle_sig)

    try:
        srv.serve_forever()
    finally:
        stop_event.set()
        srv.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
