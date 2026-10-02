"""Host-only reboot test regression checks. All device interactions are fakes."""
from contextlib import redirect_stderr, redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import shlex
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch
import uuid


SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "test-reboot-device.py"
spec = importlib.util.spec_from_file_location("reboot_device_check", SCRIPT)
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)
BEFORE = str(uuid.uuid4())
AFTER = str(uuid.uuid4())


def result(phase, details="", success=True):
    code = -1 if success else 0
    return subprocess.CompletedProcess([], 0, f"PASS: {phase}{details}\nINSTRUMENTATION_CODE: {code}\n", "")


class FakeAdb:
    def __init__(self, failure=None):
        self.failure = failure
        self.calls = []
        self.rebooted = False
        self.task_id = None
        self.due = int(time.time() * 1000) + 180000

    def service_metadata(self):
        self.calls.append("metadata")
        return {"user_id": 0, "accessibility_enabled": "1", "enabled_accessibility_services": "fixture/.Service"}

    def boot_id(self):
        self.calls.append("boot_id")
        return AFTER if self.rebooted else BEFORE

    def instrument(self, phase, task_id=None):
        self.calls.append((phase, task_id))
        if phase == "platform_status":
            fields = {"api": "35", "notifications": "true", "exact_alarms": "true", "calendar": "true",
                      "secure_lock": "false", "user_unlocked": "true", "interactive": "true"}
            if self.failure == "secure":
                fields["secure_lock"] = "true"
            if self.failure == "locked":
                fields["user_unlocked"] = "false"
            if self.failure == "old-status":
                del fields["user_unlocked"]
            return result(phase, " " + " ".join(key + "=" + value for key, value in fields.items()))
        return result(phase, success=self.failure != phase)

    def boot_ready(self, old, user_id):
        self.calls.append(("boot_ready", old, user_id))
        if old is None:
            return BEFORE
        return None if self.failure == "unchanged-boot" else AFTER

    def seed(self, task_id, delay):
        self.calls.append(("seed_reboot", task_id, delay))
        self.task_id = task_id
        if self.failure == "seed-timeout":
            raise check.base.AdbTimeout("合成超时")
        returned = str(uuid.uuid4()) if self.failure == "wrong-id" else task_id
        return result("seed_reboot", f" {returned} due_at={self.due} calendar_event_id=77")

    def device_time_ms(self):
        return self.due - (50000 if self.failure == "deadline-short" else 179000)

    def notification_present(self, task_id, timeout):
        self.calls.append(("notification", task_id))
        return self.failure == "stale" or (self.rebooted and self.failure != "missing-reminder")

    def reboot(self):
        self.calls.append("reboot")
        self.rebooted = True
        if self.failure == "reboot-timeout":
            raise check.CheckFailed("合成重启结果不明")


class RebootScriptTest(unittest.TestCase):
    def run_fake(self, fake, wait_effect=None):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "reboot.log"
            captured = io.StringIO()
            with redirect_stdout(captured), redirect_stderr(captured):
                report = check.base.Reporter(path)
                state = check.RecoveryFile(path.with_suffix(".json"), "emulator-test", str(uuid.uuid4()))
                if wait_effect is None:
                    code = check.run_check(fake, report, state, boot_timeout=0.001)
                else:
                    with patch.object(check, "wait_for_reminder", side_effect=wait_effect):
                        code = check.run_check(fake, report, state, boot_timeout=0.001)
            return code, captured.getvalue(), json.loads(path.with_suffix(".json").read_text())

    def test_success_notifies_before_any_post_reboot_instrumentation(self):
        fake = FakeAdb()
        code, log, state = self.run_fake(fake)
        self.assertEqual(0, code)
        self.assertEqual(1, fake.calls.count("reboot"))
        reboot = fake.calls.index("reboot")
        verify = fake.calls.index(("verify_calendar", fake.task_id))
        notify = fake.calls.index(("notification", fake.task_id), reboot)
        self.assertLess(notify, verify)
        self.assertEqual(("cleanup", fake.task_id), fake.calls[-1])
        self.assertEqual(AFTER, state["boot_id_after"])
        self.assertTrue(state["reminder_observed"])
        self.assertFalse(state["recovery_required"])
        self.assertIn("未手动启动应用", log)
        self.assertEqual("fixture/.Service", state["services_before"]["enabled_accessibility_services"])

    def test_secure_lock_never_seeds_or_reboots(self):
        fake = FakeAdb("secure")
        code, _, _ = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertNotIn("reboot", fake.calls)
        self.assertIsNone(fake.task_id)

    def test_locked_user_never_reboots(self):
        fake = FakeAdb("locked")
        code, _, _ = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertNotIn("reboot", fake.calls)

    def test_missing_unlock_status_refuses_old_build(self):
        fake = FakeAdb("old-status")
        code, _, _ = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertIsNone(fake.task_id)

    def test_seed_uncertain_outcome_retains_host_id(self):
        fake = FakeAdb("seed-timeout")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertEqual(fake.task_id, state["recovery_cleanup_task_ids"])
        self.assertTrue(state["recovery_required"])
        self.assertNotIn("reboot", fake.calls)
        self.assertNotIn(("cleanup", fake.task_id), fake.calls)

    def test_wrong_seed_id_is_never_adopted(self):
        fake = FakeAdb("wrong-id")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertEqual(fake.task_id, state["task_id"])
        self.assertNotIn("reboot", fake.calls)

    def test_insufficient_deadline_cleans_before_any_reboot(self):
        fake = FakeAdb("deadline-short")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertNotIn("reboot", fake.calls)
        self.assertEqual(("cleanup", fake.task_id), fake.calls[-1])
        self.assertTrue(state["task_cleaned"])

    def test_stale_notification_is_not_accepted(self):
        fake = FakeAdb("stale")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertNotIn("reboot", fake.calls)
        self.assertTrue(state["task_cleaned"])

    def test_reboot_timeout_does_not_retry_or_start_instrumentation(self):
        fake = FakeAdb("reboot-timeout")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertEqual(1, fake.calls.count("reboot"))
        self.assertEqual("reboot", fake.calls[-1])
        self.assertTrue(state["recovery_required"])

    def test_unchanged_boot_id_cannot_pass(self):
        fake = FakeAdb("unchanged-boot")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertNotIn(("verify_calendar", fake.task_id), fake.calls)
        self.assertNotIn(("cleanup", fake.task_id), fake.calls)
        self.assertTrue(state["recovery_required"])

    def test_no_reminder_preserves_observation_without_instrumentation(self):
        fake = FakeAdb()
        code, _, state = self.run_fake(fake, check.CheckFailed("合成未到"))
        self.assertEqual(1, code)
        self.assertNotIn(("verify_calendar", fake.task_id), fake.calls)
        self.assertNotIn(("cleanup", fake.task_id), fake.calls)
        self.assertTrue(state["recovery_required"])

    def test_interruption_after_reboot_does_not_launch_cleanup(self):
        fake = FakeAdb()
        code, _, state = self.run_fake(fake, KeyboardInterrupt())
        self.assertEqual(1, code)
        self.assertNotIn(("cleanup", fake.task_id), fake.calls)
        self.assertTrue(state["recovery_required"])

    def test_calendar_failure_after_notification_still_cleans(self):
        fake = FakeAdb("verify_calendar")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertTrue(state["task_cleaned"])
        self.assertFalse(state["recovery_required"])

    def test_cleanup_failure_keeps_recovery_id(self):
        fake = FakeAdb("cleanup")
        code, _, state = self.run_fake(fake)
        self.assertEqual(1, code)
        self.assertEqual(fake.task_id, state["recovery_cleanup_task_ids"])

    def test_reboot_transport_is_explicit_serial_and_host_command(self):
        with patch.object(check.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, b"", b"")) as run:
            check.Adb("emulator-5580", "/safe/adb").reboot()
        self.assertEqual(["/safe/adb", "-s", "emulator-5580", "reboot"], run.call_args.args[0])
        self.assertNotIn("shell", run.call_args.kwargs)

    def test_seed_sends_host_uuid_and_bounded_delay_as_quoted_shell_args(self):
        task_id = str(uuid.uuid4())
        with patch.object(check.base.subprocess, "run", return_value=result("seed_reboot")) as run:
            check.Adb("emulator-5580").seed(task_id, 180)
        args = shlex.split(run.call_args.args[0][-1])
        self.assertEqual(["am", "instrument", "-r", "-w", "-e", "phase", "seed_reboot", "-e", "task_ids", task_id,
                          "-e", "delay_seconds", "180", check.base.INSTRUMENTATION], args)

    def test_boot_ready_reads_without_unlocking_or_starting_app(self):
        adb = check.Adb("emulator-test")
        calls = []
        def read(args):
            calls.append(args)
            return {"cat": AFTER, "getprop": "1"}.get(args[0], "0" if args[1] == "get-current-user" else "RUNNING_UNLOCKED")
        with patch.object(adb, "read", side_effect=read):
            self.assertEqual(AFTER, adb.boot_ready(BEFORE, 0))
        self.assertIn(["am", "get-started-user-state", "0"], calls)
        self.assertFalse(any("unlock-user" in call or "start" in call or "instrument" in call for call in calls))

    def test_cli_requires_explicit_serial_even_if_env_has_one(self):
        with patch.dict(check.os.environ, {"ADB_SERIAL": "emulator-5580"}), redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as caught:
                check.main([])
        self.assertEqual(2, caught.exception.code)

    def test_delay_bounds(self):
        parse = check.bounded_seconds(120, 600)
        self.assertEqual(180, parse("180"))
        for value in ("119", "601", "nan", "1.5"):
            with self.assertRaises(Exception):
                parse(value)


if __name__ == "__main__":
    unittest.main()
