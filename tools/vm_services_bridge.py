#!/usr/bin/env python3
"""
Local systemd service manager bridge for BentoBar VM daemon.

Exposes strictly localhost/VM-LAN guarded, strictly allowlisted endpoints:
- `GET /vm/services`
- `GET /vm/logs?unit=<unit>&lines=<n>`
- `POST /vm/services/action` (`start`, `stop`, `restart`, `enable`, `disable`)
- `POST /vm/services/allowlist` (`add`, `remove`, `reset`)

Uses only the Python standard library and never executes shell strings.
"""

from __future__ import annotations

import json
import os
import re
import socket
import subprocess
import threading
import time

API_VERSION = 1
SELF_UNIT = "ai-usage-daemon"
DEFAULT_ALLOWLIST = [
    "ssh",
    "tailscaled",
    "docker",
    "ai-usage-daemon",
    "nettransfer-agentd",
]
MAX_ALLOWLIST_UNITS = 32
ALLOWED_ACTIONS = ("start", "stop", "restart", "enable", "disable")
SELF_FORBIDDEN_ACTIONS = ("stop", "disable")
DISALLOWED_UNIT_SUFFIXES = (
    ".mount",
    ".automount",
    ".socket",
    ".target",
    ".device",
    ".swap",
    ".slice",
    ".scope",
    ".path",
    ".timer",
)
ALLOWLIST_PATH = os.environ.get("BENTOBAR_VM_ALLOWLIST_FILE") or os.path.expanduser(
    "~/.config/bentobar/vm_services_allowlist.json"
)

_UNIT_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.@-]{0,63}$")
_SECRET_RE = re.compile(r"(Bearer\s+|ya29\.|ghp_|gho_|sk-[A-Za-z0-9_-]{8,})[A-Za-z0-9_.\-]+")
_UINT64_SENTINEL = 1 << 50

_action_lock = threading.Lock()


def _resolve_allowlist_path(path: str | None = None) -> str:
    return path if path else ALLOWLIST_PATH


def _systemctl_prefix() -> list[str]:
    if hasattr(os, "geteuid") and os.geteuid() == 0:
        return []
    return ["sudo", "-n"]


def _user_systemd_env() -> dict[str, str]:
    env = dict(os.environ)
    if hasattr(os, "getuid"):
        uid = os.getuid()
        runtime_dir = env.get("XDG_RUNTIME_DIR") or f"/run/user/{uid}"
        env["XDG_RUNTIME_DIR"] = runtime_dir
        bus_path = os.path.join(runtime_dir, "bus")
        if "DBUS_SESSION_BUS_ADDRESS" not in env and os.path.exists(bus_path):
            env["DBUS_SESSION_BUS_ADDRESS"] = f"unix:path={bus_path}"
    return env


def _run(cmd: list[str], timeout: float = 10.0, env: dict[str, str] | None = None) -> tuple[int, str, str]:
    try:
        res = subprocess.run(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=timeout,
            check=False,
            env=env,
        )
        return (
            res.returncode,
            res.stdout.decode("utf-8", "replace").strip(),
            res.stderr.decode("utf-8", "replace").strip(),
        )
    except FileNotFoundError:
        return 127, "", f"command not found: {cmd[0]}"
    except subprocess.TimeoutExpired:
        return 124, "", "command timed out"
    except Exception as exc:
        return 1, "", str(exc)


def _resolve_unit_scope(unit: str) -> str:
    """Return 'user' if unit is only loaded in systemd --user, else 'system'."""
    rc_sys, out_sys, _ = _run(
        ["systemctl", "show", "--no-pager", "-p", "LoadState", f"{unit}.service"],
        timeout=4.0,
    )
    sys_state = ""
    if rc_sys == 0 and out_sys:
        for line in out_sys.splitlines():
            if line.startswith("LoadState="):
                sys_state = line.split("=", 1)[1].strip()
                break
    if sys_state not in ("", "not-found", "error"):
        return "system"

    rc_usr, out_usr, _ = _run(
        ["systemctl", "--user", "show", "--no-pager", "-p", "LoadState", f"{unit}.service"],
        timeout=4.0,
        env=_user_systemd_env(),
    )
    usr_state = ""
    if rc_usr == 0 and out_usr:
        for line in out_usr.splitlines():
            if line.startswith("LoadState="):
                usr_state = line.split("=", 1)[1].strip()
                break
    if usr_state not in ("", "not-found", "error"):
        return "user"
    return "system"


def normalize_unit_name(raw: str | None) -> str | None:
    """Validate and canonicalize a systemd service name without `.service`."""
    if not isinstance(raw, str):
        return None
    name = raw.strip()
    if not name:
        return None
    if name.endswith(".service"):
        name = name[: -len(".service")]
    if not name or ".." in name or name.startswith(".") or name.endswith("."):
        return None
    lower = name.lower()
    if any(lower.endswith(sfx) for sfx in DISALLOWED_UNIT_SUFFIXES):
        return None
    if not _UNIT_RE.fullmatch(name):
        return None
    return name


def _dedupe_units(raw_units: list) -> list[str]:
    out: list[str] = []
    seen: set[str] = set()
    for item in raw_units:
        norm = normalize_unit_name(item) if isinstance(item, str) else None
        if norm is None or norm in seen:
            continue
        seen.add(norm)
        out.append(norm)
        if len(out) >= MAX_ALLOWLIST_UNITS:
            break
    return out


def load_allowlist(path: str | None = None) -> list[str]:
    """Load persisted allowlist JSON; fall back to defaults only if missing/corrupt."""
    target = _resolve_allowlist_path(path)
    if not os.path.exists(target):
        return list(DEFAULT_ALLOWLIST)
    try:
        with open(target, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception:
        return list(DEFAULT_ALLOWLIST)
    if not isinstance(data, dict) or not isinstance(data.get("units"), list):
        return list(DEFAULT_ALLOWLIST)
    return _dedupe_units(data["units"])


def save_allowlist(units: list[str], path: str | None = None) -> list[str]:
    """Persist validated allowlist atomically with 0700 parent directory."""
    target = _resolve_allowlist_path(path)
    cleaned = _dedupe_units(units)
    parent = os.path.dirname(target)
    if parent:
        os.makedirs(parent, mode=0o700, exist_ok=True)
        try:
            os.chmod(parent, 0o700)
        except OSError:
            pass
    tmp = f"{target}.tmp.{os.getpid()}"
    payload = json.dumps({"units": cleaned}, indent=2, ensure_ascii=False) + "\n"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(payload)
    try:
        os.chmod(tmp, 0o600)
    except OSError:
        pass
    os.replace(tmp, target)
    return cleaned


def read_vm_metrics() -> dict:
    """Read lightweight Linux host metrics; degrade cleanly on non-Linux systems."""
    hostname = ""
    try:
        hostname = socket.gethostname().strip()
    except Exception:
        hostname = ""

    uptime_sec = 0
    try:
        with open("/proc/uptime", "r", encoding="utf-8") as f:
            uptime_sec = max(0, int(float(f.read().split()[0])))
    except Exception:
        uptime_sec = 0

    load_1m = 0.0
    try:
        with open("/proc/loadavg", "r", encoding="utf-8") as f:
            load_1m = round(float(f.read().split()[0]), 2)
    except Exception:
        load_1m = 0.0

    mem_total_mb = 0
    mem_used_mb = 0
    try:
        total_kb = 0
        avail_kb = -1
        free_kb = 0
        with open("/proc/meminfo", "r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("MemTotal:"):
                    total_kb = int(line.split()[1])
                elif line.startswith("MemAvailable:"):
                    avail_kb = int(line.split()[1])
                elif line.startswith("MemFree:"):
                    free_kb = int(line.split()[1])
        if total_kb > 0:
            usable_kb = avail_kb if avail_kb >= 0 else free_kb
            used_kb = max(0, total_kb - usable_kb)
            mem_total_mb = total_kb // 1024
            mem_used_mb = used_kb // 1024
    except Exception:
        mem_total_mb = 0
        mem_used_mb = 0

    disk_used_pct = 0
    try:
        st = os.statvfs("/")
        if st.f_blocks > 0:
            used_blocks = max(0, st.f_blocks - st.f_bfree)
            disk_used_pct = int(round((used_blocks * 100.0) / st.f_blocks))
            disk_used_pct = max(0, min(100, disk_used_pct))
    except Exception:
        disk_used_pct = 0

    return {
        "hostname": hostname,
        "uptime_sec": uptime_sec,
        "load_1m": load_1m,
        "mem_used_mb": mem_used_mb,
        "mem_total_mb": mem_total_mb,
        "disk_used_pct": disk_used_pct,
    }


def _unknown_service_entry(unit: str, scope: str = "system") -> dict:
    return {
        "unit": unit,
        "installed": False,
        "active": False,
        "enabled": False,
        "state": "unknown",
        "sub_state": "",
        "unit_file_state": "",
        "pid": 0,
        "memory_mb": None,
        "description": "",
        "self_daemon": unit == SELF_UNIT,
        "scope": scope,
    }


def _block_to_entry(unit: str, props: dict[str, str], scope: str = "system") -> dict:
    load_state = props.get("LoadState", "").strip()
    active_state = props.get("ActiveState", "").strip() or "unknown"
    sub_state = props.get("SubState", "").strip()
    unit_file_state = props.get("UnitFileState", "").strip()
    main_pid_raw = props.get("MainPID", "").strip()
    mem_raw = props.get("MemoryCurrent", "").strip()
    desc = props.get("Description", "").strip()

    installed = load_state not in ("", "not-found", "error")
    pid = int(main_pid_raw) if main_pid_raw.isdigit() else 0
    memory_mb: float | None = None
    if mem_raw.isdigit():
        mem_val = int(mem_raw)
        if 0 < mem_val < _UINT64_SENTINEL:
            memory_mb = round(mem_val / (1024.0 * 1024.0), 1)

    return {
        "unit": unit,
        "installed": installed,
        "active": active_state == "active",
        "enabled": unit_file_state == "enabled",
        "state": active_state,
        "sub_state": sub_state,
        "unit_file_state": unit_file_state,
        "pid": pid,
        "memory_mb": memory_mb,
        "description": desc,
        "self_daemon": unit == SELF_UNIT,
        "scope": scope,
    }


def parse_systemctl_show(output: str, requested_units: list[str], scope: str = "system") -> list[dict]:
    """Parse batched `systemctl show` output and preserve requested unit ordering."""
    if not requested_units:
        return []
    raw_blocks = re.split(r"\r?\n\s*\r?\n", (output or "").strip())
    by_id: dict[str, dict[str, str]] = {}
    parsed_blocks: list[dict[str, str]] = []

    for blk in raw_blocks:
        if not blk.strip():
            continue
        props: dict[str, str] = {}
        for line in blk.splitlines():
            if "=" not in line:
                continue
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()
        if not props:
            continue
        parsed_blocks.append(props)
        raw_id = props.get("Id", "")
        norm_id = normalize_unit_name(raw_id) if raw_id else None
        if norm_id:
            by_id[norm_id] = props

    results: list[dict] = []
    for idx, unit in enumerate(requested_units):
        props = by_id.get(unit)
        if props is None and len(parsed_blocks) == len(requested_units):
            props = parsed_blocks[idx]
        if props is None:
            results.append(_unknown_service_entry(unit, scope=scope))
        else:
            results.append(_block_to_entry(unit, props, scope=scope))
    return results


def read_services_snapshot(path: str | None = None) -> dict:
    """Return VM host metrics and live systemd state for all allowlisted units."""
    units = load_allowlist(path)
    services: list[dict]
    if units:
        props = "Id,LoadState,ActiveState,SubState,UnitFileState,MainPID,MemoryCurrent,Description"
        cmd = [
            "systemctl",
            "show",
            "--no-pager",
            "-p",
            props,
            *[f"{u}.service" for u in units],
        ]
        rc, out, _ = _run(cmd, timeout=5.0)
        if out:
            services = parse_systemctl_show(out, units, scope="system")
        elif rc != 0:
            services = [_unknown_service_entry(u, scope="system") for u in units]
        else:
            services = [_unknown_service_entry(u, scope="system") for u in units]

        missing = [svc["unit"] for svc in services if not svc.get("installed")]
        if missing:
            user_cmd = [
                "systemctl",
                "--user",
                "show",
                "--no-pager",
                "-p",
                props,
                *[f"{u}.service" for u in missing],
            ]
            _, user_out, _ = _run(user_cmd, timeout=5.0, env=_user_systemd_env())
            if user_out:
                user_entries = {
                    entry["unit"]: entry
                    for entry in parse_systemctl_show(user_out, missing, scope="user")
                    if entry.get("installed")
                }
                if user_entries:
                    services = [user_entries.get(svc["unit"], svc) for svc in services]
    else:
        services = []

    return {
        "ok": True,
        "api_version": API_VERSION,
        "updated_at": int(time.time()),
        "vm": read_vm_metrics(),
        "allowlist": units,
        "services": services,
    }


def _schedule_self_restart(scope: str = "system") -> None:
    def _do_restart() -> None:
        if scope == "user":
            cmd = ["systemctl", "--user", "--no-block", "restart", f"{SELF_UNIT}.service"]
            env = _user_systemd_env()
        else:
            cmd = [*_systemctl_prefix(), "systemctl", "--no-block", "restart", f"{SELF_UNIT}.service"]
            env = None
        try:
            subprocess.Popen(
                cmd,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
                env=env,
            )
        except Exception:
            pass

    timer = threading.Timer(0.35, _do_restart)
    timer.daemon = True
    timer.start()


def perform_service_action(unit: str, action: str, path: str | None = None) -> dict:
    """Execute an allowlisted systemd lifecycle action (system or user scope)."""
    norm = normalize_unit_name(unit)
    act = (action or "").strip().lower()
    if norm is None:
        return {
            "ok": False,
            "http_status": 403,
            "message": "Invalid service name",
            "unit": str(unit or ""),
            "action": act,
        }

    allowlist = load_allowlist(path)
    if norm not in allowlist:
        return {
            "ok": False,
            "http_status": 403,
            "message": f"Service is not in allowlist: {norm}",
            "unit": norm,
            "action": act,
        }

    if act not in ALLOWED_ACTIONS:
        return {
            "ok": False,
            "http_status": 400,
            "message": f"Unsupported action: {act}",
            "unit": norm,
            "action": act,
        }

    if norm == SELF_UNIT and act in SELF_FORBIDDEN_ACTIONS:
        return {
            "ok": False,
            "http_status": 400,
            "message": "Cannot stop or disable ai-usage-daemon; use restart instead",
            "unit": norm,
            "action": act,
        }

    with _action_lock:
        scope = _resolve_unit_scope(norm)
        if norm == SELF_UNIT and act == "restart":
            _schedule_self_restart(scope=scope)
            return {
                "ok": True,
                "message": "Restarting ai-usage-daemon...",
                "restarting_self": True,
                "unit": norm,
                "action": act,
                "scope": scope,
            }

        if scope == "user":
            cmd = ["systemctl", "--user", act, f"{norm}.service"]
            rc, out, err = _run(cmd, timeout=20.0, env=_user_systemd_env())
        else:
            cmd = [*_systemctl_prefix(), "systemctl", act, f"{norm}.service"]
            rc, out, err = _run(cmd, timeout=20.0)
        snapshot = read_services_snapshot(path)
        if rc != 0:
            detail = err or out or f"exit {rc}"
            return {
                "ok": False,
                "http_status": 400,
                "message": f"{norm} {act} failed: {detail}",
                "unit": norm,
                "action": act,
                "scope": scope,
                "snapshot": snapshot,
            }
        return {
            "ok": True,
            "message": f"{norm} {act} succeeded",
            "unit": norm,
            "action": act,
            "scope": scope,
            "snapshot": snapshot,
        }


def update_allowlist(op: str, unit: str = "", path: str | None = None) -> dict:
    """Add, remove, or reset units in the persisted allowlist."""
    action = (op or "").strip().lower()
    with _action_lock:
        current = load_allowlist(path)
        if action == "reset":
            saved = save_allowlist(list(DEFAULT_ALLOWLIST), path)
            return {
                "ok": True,
                "message": "Allowlist reset to defaults",
                "allowlist": saved,
                "snapshot": read_services_snapshot(path),
            }

        norm = normalize_unit_name(unit)
        if norm is None:
            return {
                "ok": False,
                "http_status": 400,
                "message": "Invalid systemd service name",
                "allowlist": current,
            }

        if action == "add":
            if norm in current:
                return {
                    "ok": True,
                    "message": f"{norm} is already in allowlist",
                    "allowlist": current,
                    "snapshot": read_services_snapshot(path),
                }
            if len(current) >= MAX_ALLOWLIST_UNITS:
                return {
                    "ok": False,
                    "http_status": 400,
                    "message": f"Allowlist limit reached ({MAX_ALLOWLIST_UNITS})",
                    "allowlist": current,
                }
            saved = save_allowlist([*current, norm], path)
            return {
                "ok": True,
                "message": f"Added {norm} to allowlist",
                "allowlist": saved,
                "snapshot": read_services_snapshot(path),
            }

        if action == "remove":
            updated = [u for u in current if u != norm]
            saved = save_allowlist(updated, path)
            return {
                "ok": True,
                "message": f"Removed {norm} from allowlist",
                "allowlist": saved,
                "snapshot": read_services_snapshot(path),
            }

        return {
            "ok": False,
            "http_status": 400,
            "message": f"Unsupported allowlist operation: {action}",
            "allowlist": current,
        }


def sanitize_log_line(line: str) -> str:
    """Redact credential-like tokens from journal log lines."""
    return _SECRET_RE.sub(r"\1[REDACTED]", line)


def read_service_logs(unit: str, lines: int = 30, path: str | None = None) -> dict:
    """Read recent journalctl lines for an allowlisted service."""
    norm = normalize_unit_name(unit)
    if norm is None:
        return {
            "ok": False,
            "http_status": 403,
            "unit": str(unit or ""),
            "lines": [],
            "count": 0,
            "message": "Invalid service name",
        }
    allowlist = load_allowlist(path)
    if norm not in allowlist:
        return {
            "ok": False,
            "http_status": 403,
            "unit": norm,
            "lines": [],
            "count": 0,
            "message": f"Service is not in allowlist: {norm}",
        }

    try:
        limit = int(lines)
    except (TypeError, ValueError):
        limit = 30
    limit = max(1, min(100, limit))

    scope = _resolve_unit_scope(norm)
    if scope == "user":
        cmd = ["journalctl", "--user", "-u", f"{norm}.service", "-n", str(limit), "--no-pager", "--output=short-iso"]
        rc, out, err = _run(cmd, timeout=5.0, env=_user_systemd_env())
    else:
        prefix = _systemctl_prefix()
        base_cmd = ["journalctl", "-u", f"{norm}.service", "-n", str(limit), "--no-pager", "--output=short-iso"]
        rc, out, err = _run([*prefix, *base_cmd], timeout=5.0)
        if rc != 0 and prefix:
            rc2, out2, err2 = _run(base_cmd, timeout=5.0)
            if rc2 == 0 or out2:
                rc, out, err = rc2, out2, err2

    if rc != 0 and not out:
        return {
            "ok": False,
            "http_status": 400,
            "unit": norm,
            "lines": [],
            "count": 0,
            "message": err or f"journalctl exited {rc}",
        }

    cleaned = [sanitize_log_line(line) for line in out.splitlines() if line.strip()]
    return {
        "ok": True,
        "unit": norm,
        "lines": cleaned,
        "count": len(cleaned),
    }
