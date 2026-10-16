"""Host-only tests for the external notification checker. No ADB/device calls."""
from contextlib import closing, redirect_stderr, redirect_stdout
import importlib.util
import io
from pathlib import Path
import shlex
import sqlite3
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import uuid


SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "test-notification-device.py"
spec = importlib.util.spec_from_file_location("notification_device_check", SCRIPT)
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)


class FakeAdb:
    """Mimics notification processing and debug-only instrumentation in memory."""
    def __init__(self, duplicate=False, false_positive=False, counter_stuck=False, negative_counter_stuck=False, verify_fails=False):
        self.rows = []
        self.notification_count = 0
        self.imported_count = 0
        self.duplicate = duplicate
        self.false_positive = false_positive
        self.counter_stuck = counter_stuck
        self.negative_counter_stuck = negative_counter_stuck
        self.verify_fails = verify_fails
        self.phases = []
        self.temporary = tempfile.TemporaryDirectory()
        self.database = Path(self.temporary.name) / "device.db"
        self.unrelated = str(uuid.uuid4())
        self.rows.append((self.unrelated, "PRIVATE_OTHER_TASK", "PRIVATE_OTHER_TEXT", 55, 999))

    def file(self, name):
        if name.endswith("settings.xml"):
            return (f'<map><int name="notification_count" value="{self.notification_count}"/>'
                    f'<int name="imported_count" value="{self.imported_count}"/>'
                    '<string name="private_setting">PRIVATE_SETTING_VALUE</string></map>').encode()
        if self.database.exists():
            self.database.unlink()
        with closing(sqlite3.connect(self.database)) as database:
            database.execute("CREATE TABLE tasks(id TEXT,title TEXT,original_text TEXT,calendar_event_id INTEGER,due_at INTEGER)")
            database.executemany("INSERT INTO tasks VALUES(?,?,?,?,?)", self.rows)
            database.commit()
        return self.database.read_bytes()

    def post(self, message, notification_id):
        if not self.counter_stuck and not (self.negative_counter_stuck and "提交" not in message):
            self.notification_count += 1
        accepted = "提交" in message or self.false_positive
        duplicate = any(row[2] == message for row in self.rows)
        if accepted and (not duplicate or self.duplicate):
            self.rows.append((str(uuid.uuid4()), message, message, 123, 456))
            self.imported_count += 1

    def instrument(self, phase, task_ids):
        self.phases.append((phase, set(task_ids)))
        if self.unrelated in task_ids:
            raise AssertionError("unrelated task passed to instrumentation")
        if phase == "verify_calendar" and self.verify_fails:
            raise check.CheckFailed("模拟 Calendar Provider 核对失败")
        if phase == "cleanup":
            self.rows = [row for row in self.rows if row[0] not in task_ids]

    def close(self):
        self.temporary.cleanup()


class NotificationScriptTest(unittest.TestCase):
    def run_main(self, fake):
        output = io.StringIO()
        with patch.object(check.shutil, "which", return_value="/mock/adb"), \
                patch.object(check, "Adb", return_value=fake), \
                redirect_stdout(output), redirect_stderr(output):
            result = check.main(["-s", "fake-serial", "--timeout", "0.05", "--poll-interval", "0.005"])
        text = output.getvalue()
        self.assertNotIn("PRIVATE_OTHER", text)
        self.assertNotIn("PRIVATE_SETTING_VALUE", text)
        return result, text

    def test_success_checks_provider_then_cleans_only_own_ids(self):
        fake = FakeAdb()
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(0, result, output)
        self.assertEqual(["verify_calendar", "cleanup"], [phase for phase, _ in fake.phases])
        self.assertEqual(fake.phases[0][1], fake.phases[1][1])
        self.assertEqual(1, len(fake.phases[0][1]))
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])
        self.assertIn("synthetic fixture", output)

    def test_duplicate_fails_but_cleans_both_created_tasks(self):
        fake = FakeAdb(duplicate=True)
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(1, result)
        self.assertIn("重复通知去重", output)
        self.assertEqual("cleanup", fake.phases[-1][0])
        self.assertEqual(2, len(fake.phases[-1][1]))
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])

    def test_negative_false_positive_fails_and_cleans(self):
        fake = FakeAdb(false_positive=True)
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(1, result)
        self.assertIn("闲聊反例被错误提取", output)
        self.assertEqual(2, len(fake.phases[-1][1]))
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])

    def test_counter_must_advance_before_passing(self):
        fake = FakeAdb(counter_stuck=True)
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(1, result)
        self.assertIn("等待超时", output)
        self.assertFalse(any(phase == "verify_calendar" for phase, _ in fake.phases))
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])

    def test_remote_shell_is_safely_quoted_and_host_shell_disabled(self):
        message = "明天18:00提交 'quoted' $(secret) `command` 报告"
        completed = subprocess.CompletedProcess([], 0, b"Broadcast completed: result=0\n", b"")
        with patch.object(check.subprocess, "run", return_value=completed) as run:
            check.Adb("/mock/adb", "serial-one").post(message, 100)
        args, kwargs = run.call_args
        self.assertEqual(["/mock/adb", "-s", "serial-one", "shell"], args[0][:-1])
        remote = shlex.split(args[0][-1])
        self.assertIn(message, remote)
        self.assertNotIn("shell", kwargs)

    def test_negative_must_be_processed_before_zero_rows_can_pass(self):
        fake = FakeAdb(negative_counter_stuck=True)
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(1, result)
        self.assertIn("等待超时：闲聊反例确已处理", output)
        self.assertFalse(any(phase == "verify_calendar" for phase, _ in fake.phases))
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])

    def test_provider_failure_still_cleans_but_cannot_report_pipeline_pass(self):
        fake = FakeAdb(verify_fails=True)
        self.addCleanup(fake.close)
        result, output = self.run_main(fake)
        self.assertEqual(1, result)
        self.assertEqual(["verify_calendar", "cleanup"], [phase for phase, _ in fake.phases])
        self.assertNotIn("PASS: synthetic fixture →", output)
        self.assertEqual([fake.unrelated], [row[0] for row in fake.rows])

    def test_instrumentation_requires_explicit_success(self):
        for output in (b"PASS: verify_calendar\nINSTRUMENTATION_CODE: 0\n",
                       b"INSTRUMENTATION_CODE: -1\n",
                       b"FAIL: verify_calendar\nINSTRUMENTATION_CODE: -1\n"):
            completed = subprocess.CompletedProcess([], 0, output, b"")
            with patch.object(check.subprocess, "run", return_value=completed):
                with self.assertRaises(check.CheckFailed):
                    check.Adb("/mock/adb", None).instrument("verify_calendar", {str(uuid.uuid4())})


if __name__ == "__main__":
    unittest.main()
