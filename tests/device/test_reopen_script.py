"""Host-only regression tests; every Android interaction is a fake."""
from contextlib import redirect_stdout
import importlib.util
import io
from pathlib import Path
import shlex
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import uuid


SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "test-reopen-device.py"
spec = importlib.util.spec_from_file_location("reopen_device_check", SCRIPT)
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)
TASK = str(uuid.uuid4())


def instrument_output(phase, task=TASK, code=-1):
    suffix = f" {task}" if phase == "seed_reopen" else ""
    return subprocess.CompletedProcess([], 0, f"INSTRUMENTATION_RESULT: stream=PASS: {phase}{suffix}\nINSTRUMENTATION_CODE: {code}\n", "")


class FakeAdb:
    def __init__(self, fail_stage=None):
        self.calls = []
        self.fail_stage = fail_stage
        self.opened = False

    def instrument(self, phase, task_id=None):
        self.calls.append((phase, task_id))
        return instrument_output(phase, code=0 if self.fail_stage == phase else -1)

    def force_stop(self):
        self.calls.append(("force-stop", None))
        if self.fail_stage == "force-stop":
            raise check.CheckFailed("模拟强停失败")

    def reopen(self):
        self.calls.append(("start", None))
        self.opened = True

    def notification_present(self, task_id, timeout):
        self.calls.append(("query", task_id))
        if self.fail_stage == "stale":
            return True
        return self.opened and self.fail_stage != "timeout"


class ReopenScriptTest(unittest.TestCase):
    def run_fake(self, fake, timeout=0.01):
        with tempfile.TemporaryDirectory() as directory:
            report_path = Path(directory) / "reopen.log"
            output = io.StringIO()
            with redirect_stdout(output):
                report = check.Reporter(report_path)
                result = check.run_check(fake, report, timeout)
            saved = report_path.read_text(encoding="utf-8")
            self.assertEqual(saved, output.getvalue())
            return result, saved

    def test_success_orders_stop_start_poll_and_cleanup(self):
        fake = FakeAdb()
        result, saved = self.run_fake(fake)
        self.assertEqual(0, result)
        self.assertEqual(["seed_reopen", "force-stop", "query", "start", "query", "cleanup"], [item[0] for item in fake.calls])
        self.assertEqual(("cleanup", TASK), fake.calls[-1])
        self.assertIn("PASS: 强停 → 重新打开", saved)

    def test_seed_bad_exit_retains_own_id_for_cleanup(self):
        fake = FakeAdb("seed_reopen")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertEqual([("seed_reopen", None), ("cleanup", TASK)], fake.calls)
        self.assertNotIn("PASS: 强停 → 重新打开", saved)

    def test_force_stop_failure_still_cleans(self):
        fake = FakeAdb("force-stop")
        result, _ = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertEqual(("cleanup", TASK), fake.calls[-1])

    def test_timeout_still_cleans_and_fails(self):
        fake = FakeAdb("timeout")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("未发现本轮", saved)
        self.assertEqual(("cleanup", TASK), fake.calls[-1])

    def test_stale_record_cannot_count_as_recovered_reminder(self):
        fake = FakeAdb("stale")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("无法确认", saved)
        self.assertNotIn("start", [item[0] for item in fake.calls])

    def test_cleanup_failure_prevents_final_pass(self):
        fake = FakeAdb("cleanup")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertNotIn("PASS: 强停 → 重新打开", saved)
        self.assertIn("需定向清理 task_ids=" + TASK, saved)

    def test_only_exact_active_header_can_match(self):
        header = f"    NotificationRecord(0x123: pkg={check.PACKAGE} user=UserHandle{{0}} id=1 tag=task:{TASK} importance=4)"
        self.assertTrue(check.contains_active_task_record("  Notification List:\n" + header, TASK))
        for dump in (
            "  Notification Archive:\n" + header,
            "  Notification List:\n  Snoozed notifications:\n" + header,
            "  Notification List:\n  Enqueued Notification List:\n" + header,
            "  Notification List:\n" + header.replace(check.PACKAGE, check.PACKAGE + ".other"),
            "  Notification List:\n" + header.replace(TASK, TASK + "suffix"),
            "  Notification List:\n      extras PRIVATE_TEXT\n        " + header,
            header,
        ):
            self.assertFalse(check.contains_active_task_record(dump, TASK), dump)

    def test_notification_dump_never_printed(self):
        private = "PRIVATE_OTHER_NOTIFICATION_BODY"
        result = subprocess.CompletedProcess([], 0,
            f"  Notification List:\n    NotificationRecord(0x1: pkg=another.app id=1 tag=other)\n      text={private}\n", "")
        output = io.StringIO()
        with patch.object(check.subprocess, "run", return_value=result), redirect_stdout(output):
            self.assertFalse(check.Adb(None).notification_present(TASK, timeout=1))
        self.assertNotIn(private, output.getvalue())

    def test_adb_errors_cannot_leak_output(self):
        private = "PRIVATE_DEVICE_OUTPUT"
        error = subprocess.TimeoutExpired(["adb"], 1, output=private, stderr=private)
        with patch.object(check.subprocess, "run", side_effect=error):
            with self.assertRaises(check.AdbTimeout) as caught:
                check.Adb(None).notification_present(TASK, timeout=1)
        self.assertNotIn(private, str(caught.exception))

    def test_arguments_quote_remote_shell_and_preserve_serial(self):
        with patch.object(check.subprocess, "run", return_value=instrument_output("cleanup")) as run:
            check.Adb("serial-one").instrument("cleanup", TASK)
        positional, keyword = run.call_args
        self.assertEqual(["adb", "-s", "serial-one", "shell"], positional[0][:-1])
        self.assertEqual(["am", "instrument", "-r", "-w", "-e", "phase", "cleanup", "-e", "task_ids", TASK, check.INSTRUMENTATION], shlex.split(positional[0][-1]))
        self.assertNotIn("shell", keyword)

    def test_invalid_seed_uuid_is_not_used_for_cleanup(self):
        self.assertIsNone(check.seed_id("PASS: seed_reopen not-an-id\nINSTRUMENTATION_CODE: -1"))
        self.assertEqual(TASK, check.seed_id(instrument_output("seed_reopen").stdout))

    def test_poll_limit_is_bounded(self):
        for value in ("46", "0", "-1", "nan", "inf"):
            with self.assertRaises(Exception):
                check.poll_timeout(value)
        self.assertEqual(45.0, check.poll_timeout("45"))


if __name__ == "__main__":
    unittest.main()
