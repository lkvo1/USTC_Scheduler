"""Local-only doubles for the rich-notification device test. Never invokes adb."""
import contextlib
from datetime import datetime
import importlib.util
import io
from pathlib import Path
import unittest
from unittest.mock import patch
import uuid
from zoneinfo import ZoneInfo

SCRIPT = Path(__file__).resolve().parents[2] / "scripts/test-notification-batch-device.py"
SPEC = importlib.util.spec_from_file_location("notification_batch_tested", SCRIPT)
batch = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(batch)


class FakeProbe:
    def __init__(self):
        self.data = {}
        self.owned_ids = set()
        self.count = 0

    def counters(self):
        return {"notification_count": self.count, "imported_count": sum(map(len, self.data.values()))}

    def rows(self, marker):
        rows = self.data.get(marker, [])
        self.owned_ids.update(row[0] for row in rows)
        return list(rows)


class FakeAdb:
    def __init__(self, probe, *, collapse=False, wrong_time=False, duplicate=False,
                 skip_repeat=False, fail_calendar=False):
        self.probe = probe
        self.options = (collapse, wrong_time, duplicate, skip_repeat, fail_calendar)
        self.posts = []
        self.instrumented = []
        self.zone = ZoneInfo("Asia/Shanghai")

    def device_zone(self):
        return self.zone

    def post_batch(self, mode, texts, timestamps, notification_id):
        collapse, wrong_time, duplicate, skip_repeat, _ = self.options
        repeated = any(previous[0] == mode for previous in self.posts)
        self.posts.append((mode, texts, timestamps, notification_id))
        if skip_repeat and repeated:
            return
        self.probe.count += 1
        for index, text in enumerate(texts):
            marker = text.split("测试", 1)[1].rsplit("报告" if mode == "messaging" or index == 0 else "作业", 1)[0]
            if mode == "messaging" and collapse and index == 1:
                continue
            due = batch.relative_deadline(timestamps[0] if wrong_time else timestamps[index], self.zone)
            key = (mode, index)
            existing = getattr(self, "stored", {})
            if key in existing and not (duplicate and repeated):
                continue
            row = (str(uuid.uuid4()), len(existing) + 1 + (100 if repeated else 0), due)
            self.probe.data.setdefault(marker, []).append(row)
            existing[key] = row
            self.stored = existing

    def instrument(self, phase, task_ids):
        self.instrumented.append((phase, set(task_ids)))
        if phase == "verify_calendar" and self.options[4]:
            raise batch.common.CheckFailed("模拟日历核验失败")


class BatchScriptTest(unittest.TestCase):
    def run_checks(self, **options):
        probe = FakeProbe()
        adb = FakeAdb(probe, **options)
        with contextlib.redirect_stdout(io.StringIO()):
            batch.run_checks(adb, probe, ("one", "two", "shared"), adb.zone, 0.01, 0.001)
        return adb, probe

    def test_four_rows_and_calendar_after_all_notifications(self):
        adb, probe = self.run_checks()
        self.assertEqual(len(probe.owned_ids), 4)
        self.assertEqual([p[0] for p in adb.posts], ["inbox", "inbox", "messaging", "messaging"])
        self.assertEqual(adb.instrumented, [("verify_calendar", probe.owned_ids)])
        self.assertEqual(adb.posts[2][1][0], adb.posts[2][1][1])
        self.assertEqual(adb.posts[2][2][1] - adb.posts[2][2][0], 86_400_000)

    def test_repeat_uses_identical_payload_and_id(self):
        adb, _ = self.run_checks()
        self.assertEqual(adb.posts[0], adb.posts[1])
        self.assertEqual(adb.posts[2], adb.posts[3])
        self.assertNotEqual(adb.posts[0][3], adb.posts[2][3])

    def test_collapsing_same_text_from_two_days_fails(self):
        with self.assertRaises(batch.common.CheckFailed):
            self.run_checks(collapse=True)

    def test_using_one_timestamp_for_both_messages_fails(self):
        with self.assertRaisesRegex(batch.common.CheckFailed, "timestamp"):
            self.run_checks(wrong_time=True)

    def test_duplicate_on_update_fails(self):
        with self.assertRaisesRegex(batch.common.CheckFailed, "重复任务"):
            self.run_checks(duplicate=True)

    def test_unprocessed_repeat_cannot_pass(self):
        with self.assertRaises(batch.common.CheckFailed):
            self.run_checks(skip_repeat=True)

    def test_dst_deadlines_use_local_calendar_days(self):
        zone = ZoneInfo("America/New_York")
        before_dst = int(datetime(2026, 3, 6, 12, tzinfo=zone).timestamp() * 1000)
        first = batch.relative_deadline(before_dst, zone)
        second = batch.relative_deadline(before_dst + 86_400_000, zone)
        self.assertEqual(second - first, 23 * 60 * 60 * 1000)
        self.assertEqual(datetime.fromtimestamp(first / 1000, zone).hour, 18)
        self.assertEqual(datetime.fromtimestamp(second / 1000, zone).hour, 18)

    def test_reused_calendar_id_is_rejected(self):
        with self.assertRaises(batch.common.CheckFailed):
            batch.require_rows([("one", 1, 10), ("two", 1, 20)], 2, "test")

    def test_transport_has_two_long_timestamps(self):
        adb = batch.BatchAdb("never-executed", "fake")
        with patch.object(adb, "_run", return_value=b"Broadcast completed: result=0") as run:
            adb.post_batch("messaging", ("same", "same"), (1000, 2000), 7)
        transport, args = run.call_args.args
        self.assertEqual(transport, "shell")
        self.assertIn("timestamp1", args)
        self.assertIn("timestamp2", args)
        self.assertEqual(args.count("--el"), 2)

    def test_main_cleans_only_owned_tasks_when_calendar_fails(self):
        probe = FakeProbe()
        adb = FakeAdb(probe, fail_calendar=True)
        output = io.StringIO()
        with patch.object(batch.shutil, "which", return_value="/fake/adb"), \
                patch.object(batch, "BatchAdb", return_value=adb), \
                patch.object(batch.common, "Probe", return_value=probe), \
                contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            result = batch.main(["--timeout", "0.01", "--poll-interval", "0.001"])
        self.assertEqual(result, 1)
        self.assertEqual(adb.instrumented[-1], ("cleanup", probe.owned_ids))
        self.assertEqual(len(probe.owned_ids), 4)
        self.assertNotIn("batch-inbox", output.getvalue())
        self.assertNotIn("batch-messaging", output.getvalue())


if __name__ == "__main__":
    unittest.main()
