"""Host-only checks of forced-idle control and recovery; never talks to ADB."""
from contextlib import redirect_stderr, redirect_stdout
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import uuid


SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "test-doze-device.py"
spec = importlib.util.spec_from_file_location("doze_device_check", SCRIPT)
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)
TASK = str(uuid.uuid4())


def output(phase, success=True):
    suffix = " " + TASK if phase == "seed_reopen" else ""
    code = -1 if success else 0
    return subprocess.CompletedProcess([], 0, f"PASS: {phase}{suffix}\nINSTRUMENTATION_CODE: {code}\n", "")


class FakeAdb:
    def __init__(self, failure=None):
        self.failure = failure
        self.calls = []
        self.forced = failure == "already-forced"
        self.queries = 0

    def idle(self, names=("light", "deep", "force", "screen", "charging", "network")):
        self.calls.append("idle")
        state = {"light": "OVERRIDE" if self.forced else "ACTIVE", "deep": "IDLE" if self.forced else "ACTIVE",
                 "force": self.forced, "screen": self.failure != "screen-off", "charging": True, "network": True}
        if self.failure == "not-idle" and self.forced:
            state["deep"] = "INACTIVE"
        return {name: state[name] for name in names}

    def battery_metadata(self):
        self.calls.append("battery")
        return {"USB powered": "true", "status": "2"}

    def service_metadata(self):
        self.calls.append("services")
        return {"user_id": 0, "accessibility_enabled": "1", "enabled_accessibility_services": "test/.Service"}

    def instrument(self, phase, task_id=None):
        self.calls.append((phase, task_id))
        if self.failure == "seed-timeout" and phase == "seed_reopen":
            raise check.base.AdbTimeout("合成超时")
        return output(phase, success=self.failure != phase)

    def notification_present(self, task_id, timeout):
        self.calls.append(("notification", task_id))
        self.queries += 1
        return self.failure == "stale" or (self.failure == "post-stale" and self.forced) or self.queries >= 3

    def force_idle(self):
        self.calls.append("force")
        self.forced = True
        if self.failure == "force-timeout":
            raise check.base.AdbTimeout("合成超时")

    def unforce(self):
        self.calls.append("unforce")
        if self.failure == "unforce":
            raise check.CheckFailed("合成解除失败")
        self.forced = False


class DozeScriptTest(unittest.TestCase):
    def run_fake(self, fake, wait_effect=None):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "doze.log"
            captured = io.StringIO()
            with redirect_stdout(captured), redirect_stderr(captured):
                report = check.base.Reporter(path)
                state = check.StateFile(path.with_suffix(".json"), "test-serial")
                if wait_effect is None:
                    result = check.run_check(fake, report, state, timeout=0.05)
                else:
                    with patch.object(check, "wait_for_idle_reminder", side_effect=wait_effect):
                        result = check.run_check(fake, report, state, timeout=0.05)
            return result, captured.getvalue(), json.loads(path.with_suffix(".json").read_text())

    def test_success_enters_idle_then_unforces_before_cleanup(self):
        fake = FakeAdb()
        result, log, state = self.run_fake(fake)
        self.assertEqual(0, result)
        self.assertLess(fake.calls.index("force"), fake.calls.index("unforce"))
        self.assertLess(fake.calls.index("unforce"), fake.calls.index(("cleanup", TASK)))
        self.assertTrue(state["reminder_observed_in_idle"])
        self.assertTrue(state["force_released"])
        self.assertTrue(state["task_cleaned"])
        self.assertFalse(state["recovery_required"])
        self.assertEqual("test/.Service", state["services_before"]["enabled_accessibility_services"])
        self.assertIn("不代表自然长时省电或重启", log)

    def test_preexisting_force_is_untouched(self):
        fake = FakeAdb("already-forced")
        result, _, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertNotIn("force", fake.calls)
        self.assertNotIn("unforce", fake.calls)
        self.assertNotIn(("seed_reopen", None), fake.calls)
        self.assertFalse(state["recovery_required"])

    def test_screen_off_is_refused_without_waking(self):
        fake = FakeAdb("screen-off")
        result, _, _ = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertNotIn("force", fake.calls)
        self.assertNotIn(("seed_reopen", None), fake.calls)

    def test_mutation_timeout_still_unforces(self):
        fake = FakeAdb("force-timeout")
        result, _, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("unforce", fake.calls)
        self.assertTrue(state["force_released"])
        self.assertEqual(("cleanup", TASK), fake.calls[-1])

    def test_idle_not_confirmed_does_not_count_as_pass(self):
        fake = FakeAdb("not-idle")
        result, log, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertEqual("idle_interrupted", state["failure_kind"])
        self.assertIn("状态被打断", log)
        self.assertIn("unforce", fake.calls)

    def test_pre_idle_notification_does_not_count(self):
        fake = FakeAdb("stale")
        result, _, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertNotIn("force", fake.calls)
        self.assertTrue(state["task_cleaned"])

    def test_already_posted_at_transition_is_rejected(self):
        fake = FakeAdb("post-stale")
        result, _, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("unforce", fake.calls)
        self.assertNotIn("reminder_observed_in_idle", state)

    def test_reminder_timeout_is_distinct_and_not_reseeded(self):
        fake = FakeAdb()
        result, _, state = self.run_fake(fake, check.ReminderNotObserved("提醒未到；可能受配额影响"))
        self.assertEqual(1, result)
        self.assertEqual("reminder_not_observed", state["failure_kind"])
        self.assertEqual(1, fake.calls.count(("seed_reopen", None)))
        self.assertEqual(1, fake.calls.count("force"))
        self.assertTrue(state["force_released"])

    def test_keyboard_interrupt_still_releases_force(self):
        fake = FakeAdb()
        result, _, state = self.run_fake(fake, KeyboardInterrupt())
        self.assertEqual(1, result)
        self.assertIn("unforce", fake.calls)
        self.assertTrue(state["task_cleaned"])

    def test_failed_unforce_saves_recovery_command(self):
        result, _, state = self.run_fake(FakeAdb("unforce"))
        self.assertEqual(1, result)
        self.assertTrue(state["recovery_required"])
        self.assertEqual("dumpsys deviceidle unforce", state["recovery_commands"]["unforce"])
        self.assertTrue(state["task_cleaned"])

    def test_failed_cleanup_retains_only_owned_uuid(self):
        result, _, state = self.run_fake(FakeAdb("cleanup"))
        self.assertEqual(1, result)
        self.assertTrue(state["recovery_required"])
        self.assertEqual(TASK, state["recovery_commands"]["cleanup_task_ids"])

    def test_seed_timeout_remains_recoverable_without_unknown_deletion(self):
        fake = FakeAdb("seed-timeout")
        result, _, state = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertTrue(state["seed_outcome_unknown"])
        self.assertTrue(state["recovery_required"])
        self.assertNotIn("force", fake.calls)
        self.assertFalse(any(isinstance(call, tuple) and call[0] == "cleanup" for call in fake.calls))

    def test_device_idle_api_uses_only_force_and_unforce_mutations(self):
        adb = check.Adb("test-serial")
        with patch.object(adb, "read", return_value="Now forced in to deep idle mode") as read:
            adb.force_idle()
            adb.unforce()
        self.assertEqual(["dumpsys", "deviceidle", "force-idle", "deep"], read.call_args_list[0].args[0])
        self.assertEqual(["dumpsys", "deviceidle", "unforce"], read.call_args_list[1].args[0])

    def test_device_errors_never_expose_private_output(self):
        adb = check.Adb("test-serial")
        private = "PRIVATE_NOTIFICATION_TEXT"
        with patch.object(adb, "command", return_value=subprocess.CompletedProcess([], 1, private, private)):
            with self.assertRaises(check.CheckFailed) as error:
                adb.idle()
        self.assertNotIn(private, str(error.exception))

    def test_real_wait_timeout_names_possible_quota(self):
        fake = FakeAdb()
        fake.forced = True
        with patch.object(fake, "notification_present", return_value=False), patch.object(check.time, "sleep"):
            with self.assertRaises(check.ReminderNotObserved) as error:
                check.wait_for_idle_reminder(fake, TASK, 0.001)
        self.assertIn("配额", str(error.exception))
        self.assertIn("不自动重试", str(error.exception))


if __name__ == "__main__":
    unittest.main()
