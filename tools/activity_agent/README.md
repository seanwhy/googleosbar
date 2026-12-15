# Input Activity Telemetry Companions (Port 19880)

Lightweight, zero-dependency companion scripts that expose cursor, click, scroll, and trackpad activity over HTTP/1.1 Keep-Alive (`GET /api/input/activity`) so BentoBar's Smart Keyboard Router can determine which machine you are actively operating—including nested Remote Desktop setups where both the host computer and the remote target computer show simultaneous cursor movement.

## macOS (`mac_input_activity.py`)

Requires Python 3 (built-in or Xcode CLT / Homebrew Python, zero pip dependencies):

```bash
python3 mac_input_activity.py --port 19880
```

- Uses Quartz `CGEventTapCreate(kCGEventTapOptionListenOnly)` when **Input Monitoring / Accessibility** is granted to distinguish physical trackpad gestures & continuous two-finger scrolling (`trackpadAgeMs`) from plain mouse movement (`cursorMoveAgeMs`).
- If Input Monitoring / Accessibility is not granted, it automatically falls back to `CGEventSourceSecondsSinceLastEventType` (`permissionMode: "fallback_poll"`).

## Windows (`win_input_activity.ps1` or `win_input_activity.py`)

Works reliably inside RDP and remote desktop sessions and requires **zero administrator privileges**.

Option A — PowerShell (built into Windows 10/11, no Python required):

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\win_input_activity.ps1 -Port 19880
```

Option B — Python 3 (zero third-party packages):

```powershell
python win_input_activity.py --port 19880
```

Make sure Windows Firewall / Tailscale ACL permits inbound TCP `19880` from your LAN or Tailscale subnet.

## Telemetry Protocol (`GET /api/input/activity`)

Both `mac_input_activity.py`, `win_input_activity.*`, and (optionally) future versions of your desktop keyboard agent on port `19878` share this JSON response schema:

```json
{
  "ok": true,
  "deviceId": "",
  "platform": "darwin",
  "cursorMoveAgeMs": 120,
  "trackpadAgeMs": 999999,
  "clickAgeMs": 450,
  "scrollAgeMs": 999999,
  "cursorDeltaPx": 48,
  "trackpadGesture": false,
  "cursorMoving": true,
  "trackpadActive": false,
  "permissionMode": "event_tap",
  "uptimeMs": 123456
}
```

All `*AgeMs` fields are computed using each machine's monotonic clock (`time.monotonic()` / `Stopwatch`), avoiding any cross-machine wall-clock skew. BentoBar automatically tries port `19880` (configurable per device) and falls back to `19878` if `/api/input/activity` is later integrated directly into the desktop receiver.
