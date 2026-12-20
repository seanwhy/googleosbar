#!/usr/bin/env python3
import json
import os
import tempfile
import unittest
from unittest import mock

import vm_services_bridge as vb


class VmServicesBridgeTests(unittest.TestCase):
    def test_normalize_unit_name_accepts_valid_and_rejects_unsafe(self):
        self.assertEqual(vb.normalize_unit_name("sshd"), "sshd")
        self.assertEqual(vb.normalize_unit_name("sshd.service"), "sshd")
        self.assertEqual(vb.normalize_unit_name("  tailscaled  "), "tailscaled")
        self.assertEqual(vb.normalize_unit_name("nettransfer-agentd.service"), "nettransfer-agentd")
        self.assertEqual(vb.normalize_unit_name("code-server@droid"), "code-server@droid")

        for bad in (
            "",
            "   ",
            ".service",
            "../etc/passwd",
            "foo;rm -rf /",
            "-leading",
            "foo.mount",
            "foo.socket",
            "foo.target",
            "foo.timer",
            "foo*bar",
            ".hidden",
            "trailing.",
            "a" * 65,
        ):
            self.assertIsNone(vb.normalize_unit_name(bad), bad)

    def test_allowlist_load_save_update_and_explicit_empty(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "allowlist.json")
            self.assertEqual(vb.load_allowlist(path), vb.DEFAULT_ALLOWLIST)

            with mock.patch.object(vb, "_run", return_value=(0, "", "")):
                add_res = vb.update_allowlist("add", "nginx.service", path=path)
                self.assertTrue(add_res["ok"])
                self.assertIn("nginx", add_res["allowlist"])

                dup_res = vb.update_allowlist("add", "nginx", path=path)
                self.assertTrue(dup_res["ok"])
                self.assertEqual(dup_res["allowlist"].count("nginx"), 1)

                bad_res = vb.update_allowlist("add", "bad;unit", path=path)
                self.assertFalse(bad_res["ok"])
                self.assertEqual(bad_res["http_status"], 400)

                rm_res = vb.update_allowlist("remove", "nginx", path=path)
                self.assertTrue(rm_res["ok"])
                self.assertNotIn("nginx", rm_res["allowlist"])

                # Explicitly saving empty list must stay empty instead of falling back to defaults.
                vb.save_allowlist([], path=path)
                self.assertEqual(vb.load_allowlist(path), [])

                # Max cap check.
                many = [f"svc{i}" for i in range(vb.MAX_ALLOWLIST_UNITS)]
                vb.save_allowlist(many, path=path)
                cap_res = vb.update_allowlist("add", "overflow", path=path)
                self.assertFalse(cap_res["ok"])
                self.assertEqual(cap_res["http_status"], 400)

                reset_res = vb.update_allowlist("reset", path=path)
                self.assertTrue(reset_res["ok"])
                self.assertEqual(reset_res["allowlist"], vb.DEFAULT_ALLOWLIST)

            with open(path, "w", encoding="utf-8") as f:
                f.write("{corrupt")
            self.assertEqual(vb.load_allowlist(path), vb.DEFAULT_ALLOWLIST)

    def test_parse_systemctl_show_multi_unit(self):
        sample = "\n\n".join(
            [
                "\n".join(
                    [
                        "Id=sshd.service",
                        "LoadState=loaded",
                        "ActiveState=active",
                        "SubState=running",
                        "UnitFileState=enabled",
                        "MainPID=1234",
                        "MemoryCurrent=10485760",
                        "Description=OpenBSD Secure Shell server",
                    ]
                ),
                "\n".join(
                    [
                        "Id=docker.service",
                        "LoadState=not-found",
                        "ActiveState=inactive",
                        "SubState=dead",
                        "UnitFileState=",
                        "MainPID=0",
                        "MemoryCurrent=18446744073709551615",
                        "Description=",
                    ]
                ),
                "\n".join(
                    [
                        "Id=ai-usage-daemon.service",
                        "LoadState=loaded",
                        "ActiveState=active",
                        "SubState=running",
                        "UnitFileState=enabled",
                        "MainPID=5678",
                        "MemoryCurrent=33554432",
                        "Description=BentoBar AI usage daemon",
                    ]
                ),
            ]
        )
        parsed = vb.parse_systemctl_show(sample, ["sshd", "docker", "ai-usage-daemon"])
        self.assertEqual(len(parsed), 3)

        sshd, docker, self_svc = parsed
        self.assertTrue(sshd["installed"])
        self.assertTrue(sshd["active"])
        self.assertTrue(sshd["enabled"])
        self.assertEqual(sshd["pid"], 1234)
        self.assertEqual(sshd["memory_mb"], 10.0)
        self.assertFalse(sshd["self_daemon"])

        self.assertFalse(docker["installed"])
        self.assertFalse(docker["active"])
        self.assertIsNone(docker["memory_mb"])

        self.assertTrue(self_svc["self_daemon"])
        self.assertEqual(self_svc["memory_mb"], 32.0)

    def test_perform_service_action_guards_and_execution(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "allowlist.json")
            vb.save_allowlist(["sshd", "ai-usage-daemon"], path=path)

            denied = vb.perform_service_action("evil", "start", path=path)
            self.assertFalse(denied["ok"])
            self.assertEqual(denied["http_status"], 403)

            bad_act = vb.perform_service_action("sshd", "mask", path=path)
            self.assertFalse(bad_act["ok"])
            self.assertEqual(bad_act["http_status"], 400)

            for forbidden in ("stop", "disable"):
                res = vb.perform_service_action("ai-usage-daemon", forbidden, path=path)
                self.assertFalse(res["ok"])
                self.assertEqual(res["http_status"], 400)

            with mock.patch.object(vb, "_resolve_unit_scope", return_value="user"):
                with mock.patch.object(vb, "_schedule_self_restart") as mock_sched:
                    self_restart = vb.perform_service_action("ai-usage-daemon", "restart", path=path)
                    self.assertTrue(self_restart["ok"])
                    self.assertTrue(self_restart["restarting_self"])
                    self.assertEqual(self_restart["scope"], "user")
                    mock_sched.assert_called_once_with(scope="user")

            calls = []

            def fake_run(cmd, timeout=10.0, env=None):
                calls.append(cmd)
                return 0, "", ""

            with mock.patch.object(vb, "_resolve_unit_scope", return_value="system"):
                with mock.patch.object(vb, "_run", side_effect=fake_run):
                    ok_res = vb.perform_service_action("sshd.service", "restart", path=path)
                    self.assertTrue(ok_res["ok"])
                    self.assertEqual(ok_res["unit"], "sshd")
                    self.assertTrue(any("restart" in c and "sshd.service" in c for c in calls))

            user_calls = []

            def fake_user_run(cmd, timeout=10.0, env=None):
                user_calls.append(cmd)
                return 0, "", ""

            with mock.patch.object(vb, "_resolve_unit_scope", return_value="user"):
                with mock.patch.object(vb, "_run", side_effect=fake_user_run):
                    user_res = vb.perform_service_action("sshd", "restart", path=path)
                    self.assertTrue(user_res["ok"])
                    self.assertEqual(user_res["scope"], "user")
                    self.assertEqual(user_calls[0][:4], ["systemctl", "--user", "restart", "sshd.service"])

    def test_read_services_snapshot_merges_user_scope_units(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "allowlist.json")
            vb.save_allowlist(["ssh", "ai-usage-daemon"], path=path)

            sys_out = "\n\n".join(
                [
                    "Id=ssh.service\nLoadState=loaded\nActiveState=active\nSubState=running\nUnitFileState=enabled\nMainPID=10\nMemoryCurrent=1048576",
                    "Id=ai-usage-daemon.service\nLoadState=not-found\nActiveState=inactive\nSubState=dead\nUnitFileState=\nMainPID=0\nMemoryCurrent=",
                ]
            )
            usr_out = (
                "Id=ai-usage-daemon.service\nLoadState=loaded\nActiveState=active\nSubState=running\nUnitFileState=enabled\nMainPID=42\nMemoryCurrent=2097152"
            )

            def fake_run(cmd, timeout=10.0, env=None):
                if "--user" in cmd:
                    return 0, usr_out, ""
                return 0, sys_out, ""

            with mock.patch.object(vb, "_run", side_effect=fake_run):
                snap = vb.read_services_snapshot(path=path)
            self.assertEqual(len(snap["services"]), 2)
            ssh_svc, daemon_svc = snap["services"]
            self.assertEqual(ssh_svc["scope"], "system")
            self.assertTrue(ssh_svc["installed"])
            self.assertEqual(daemon_svc["scope"], "user")
            self.assertTrue(daemon_svc["installed"])
            self.assertTrue(daemon_svc["active"])
            self.assertEqual(daemon_svc["pid"], 42)

    def test_read_service_logs_guards_and_redacts(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "allowlist.json")
            vb.save_allowlist(["sshd"], path=path)

            denied = vb.read_service_logs("tailscaled", lines=20, path=path)
            self.assertFalse(denied["ok"])
            self.assertEqual(denied["http_status"], 403)

            seen_cmds = []

            def fake_run(cmd, timeout=10.0, env=None):
                seen_cmds.append(cmd)
                return (
                    0,
                    "2026-12-20T10:00:00+0000 Authorization: Bearer secretToken123\n"
                    "2026-12-20T10:00:01+0000 tok=ya29.abcdef123456\n",
                    "",
                )

            with mock.patch.object(vb, "_resolve_unit_scope", return_value="system"):
                with mock.patch.object(vb, "_run", side_effect=fake_run):
                    res = vb.read_service_logs("sshd", lines=999, path=path)
                    self.assertTrue(res["ok"])
                    self.assertEqual(res["count"], 2)
                    self.assertNotIn("secretToken123", res["lines"][0])
                    self.assertIn("Bearer [REDACTED]", res["lines"][0])
                    self.assertNotIn("abcdef123456", res["lines"][1])
                    self.assertIn("ya29.[REDACTED]", res["lines"][1])
                    # Clamped to 100.
                    self.assertIn("100", seen_cmds[0])

            user_log_cmds = []

            def fake_user_logs(cmd, timeout=10.0, env=None):
                user_log_cmds.append(cmd)
                return 0, "2026-12-20T10:00:00+0000 user unit ok\n", ""

            with mock.patch.object(vb, "_resolve_unit_scope", return_value="user"):
                with mock.patch.object(vb, "_run", side_effect=fake_user_logs):
                    res_u = vb.read_service_logs("sshd", lines=5, path=path)
                    self.assertTrue(res_u["ok"])
                    self.assertEqual(user_log_cmds[0][:3], ["journalctl", "--user", "-u"])


if __name__ == "__main__":
    unittest.main()
