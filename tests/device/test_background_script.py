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


SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "test-background-device.py"
spec = importlib.util.spec_from_file_location("background_device_check", SCRIPT)
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)


def instrument_output(phase, code=-1, extra=""):
    return subprocess.CompletedProcess([], 0, f"INSTRUMENTATION_RESULT: stream=PASS: {phase}{extra}\nINSTRUMENTATION_CODE: {code}\n", "")


def record_xml(finished, listener="RECONNECTED", campus="NEED_LOGIN", mail="NOT_SET_UP"):
    return ("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
            f'    <long name="started_at" value="{finished - 5}" />\n'
            f'    <long name="finished_at" value="{finished}" />\n'
            f'    <string name="listener">{listener}</string>\n'
            f'    <string name="campus">{campus}</string>\n'
            f'    <string name="mail">{mail}</string>\n</map>\n')


COMPONENT = "ComponentInfo{cn.edu.ustc.scheduler/cn.edu.ustc.scheduler.MessageListener}"
BINDING = ("V NotificationManagerService$NotificationListeners: binding: Intent { act=android.service.notification."
           "NotificationListenerService cmp=cn.edu.ustc.scheduler/.MessageListener (has extras) }")
CONNECTED = "V NotificationManagerService$NotificationListeners: 0 notification listener service connected: " + COMPONENT
TOGGLE_LOG = "\n".join([
    "V NotificationManagerService$NotificationListeners: enabling notification listener for 0: " + COMPONENT,
    BINDING, CONNECTED])
SYSTEM_LOG = "\n".join([BINDING, CONNECTED])


class FakeAdb:
    """Instrumentation unbinds the listener; a forced job run binds it again."""

    def __init__(self, fail=None, campus="NEED_LOGIN"):
        self.calls = []
        self.fail = fail
        self.campus = campus
        self.live = True
        self.runs = 0
        self.job = True

    def instrument(self, phase):
        self.calls.append(phase)
        self.live = False
        return instrument_output(phase, code=0 if self.fail == phase else -1)

    def app_running(self):
        return False

    def listener_live(self):
        return self.live

    def job_states(self):
        return {"waiting"} if self.job else {"unknown"}

    def device_time(self):
        return "10-20 17:00:00.000"

    def listener_log(self, since):
        if self.fail == "system":
            return SYSTEM_LOG
        return TOGGLE_LOG

    def cancel_job(self):
        self.calls.append("cancel")
        self.job = False

    def reboot(self, timeout):
        self.calls.append("reboot")
        self.job = self.fail != "boot"

    def force_job(self):
        self.calls.append("job")
        self.runs += 1
        if self.fail != "rebind":
            self.live = True

    def read_record(self):
        if self.runs == 0:
            return {}
        listener = "NOT_CONNECTED" if self.fail == "rebind" else "RECONNECTED"
        return check.parse_record(record_xml(1000 + self.runs, listener=listener, campus=self.campus))


class BackgroundScriptTest(unittest.TestCase):
    def run_fake(self, fake, seed=True, boot=False):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "background.log"
            output = io.StringIO()
            with redirect_stdout(output), patch.object(check.time, "sleep"), patch.object(check, "BOOT_JOB_WAIT", 0.01),                     patch.object(check, "CLEANUP_LISTENER_WAIT", 0.01):
                result = check.run_check(fake, check.Reporter(path), seed, boot, timeout=0.01)
            saved = path.read_text(encoding="utf-8")
            self.assertEqual(saved, output.getvalue())
            return result, saved

    def test_success_seeds_checks_rebinds_and_cleans_up(self):
        fake = FakeAdb()
        result, saved = self.run_fake(fake)
        self.assertEqual(0, result, saved)
        self.assertEqual(["background_seed_campus", "background_status", "job", "background_unseed_campus", "job"], fake.calls)
        self.assertIn("listener=RECONNECTED campus=NEED_LOGIN", saved)
        self.assertIn("由组件切换触发", saved)
        self.assertIn("清理后通知监听已连上", saved)
        self.assertTrue(saved.rstrip().endswith("→ 清理"))

    def test_without_seed_never_touches_the_campus_credential(self):
        fake = FakeAdb(campus="NOT_SET_UP")
        result, _ = self.run_fake(fake, seed=False)
        self.assertEqual(0, result)
        self.assertNotIn("background_seed_campus", fake.calls)
        self.assertNotIn("background_unseed_campus", fake.calls)

    def test_seeded_run_without_a_campus_sync_fails(self):
        fake = FakeAdb(campus="FRESH")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("没有发起校园同步", saved)
        self.assertIn("background_unseed_campus", fake.calls)

    def test_missing_rebind_fails_and_still_cleans_up(self):
        fake = FakeAdb("rebind")
        result, saved = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("没有把通知监听重新连上", saved)
        self.assertIn("background_unseed_campus", fake.calls)

    def test_listener_still_bound_cannot_count_as_rebind(self):
        fake = FakeAdb()
        fake.instrument = lambda phase: (fake.calls.append(phase), instrument_output(phase))[1]
        result, saved = self.run_fake(fake, seed=False)
        self.assertEqual(1, result)
        self.assertIn("没能看到后台任务的重连", saved)
        self.assertNotIn("job", fake.calls)

    def test_a_rebind_by_the_system_itself_is_retried_and_never_counted(self):
        fake = FakeAdb("system")
        result, saved = self.run_fake(fake, seed=False)
        self.assertEqual(1, result)
        self.assertEqual(2, saved.count("系统自己的延时重绑抢在了后台任务前面"))
        self.assertIn("每次都是系统自己先重绑", saved)
        self.assertNotIn("后台任务重新连上了通知监听", saved)

    def test_rebind_source_reads_the_order_of_the_service_log(self):
        self.assertEqual("toggle", check.rebind_source(TOGGLE_LOG))
        self.assertEqual("system", check.rebind_source(SYSTEM_LOG))
        self.assertEqual("unknown", check.rebind_source(CONNECTED))
        other = TOGGLE_LOG.replace("cn.edu.ustc.scheduler", "other.app")
        self.assertEqual("unknown", check.rebind_source(other))

    def test_failed_seed_still_runs_unseed(self):
        fake = FakeAdb("background_seed_campus")
        result, _ = self.run_fake(fake)
        self.assertEqual(1, result)
        self.assertIn("background_unseed_campus", fake.calls)
        self.assertNotIn("background_status", fake.calls)

    def test_boot_check_cancels_reboots_and_finds_the_job_again(self):
        fake = FakeAdb()
        result, saved = self.run_fake(fake, seed=False, boot=True)
        self.assertEqual(0, result, saved)
        self.assertEqual(["background_status", "job", "cancel", "reboot"], fake.calls)
        fake = FakeAdb("boot")
        result, saved = self.run_fake(fake, seed=False, boot=True)
        self.assertEqual(1, result)
        self.assertIn("没有被 BootReceiver 重新排上", saved)

    def test_listener_parser_reads_only_the_live_section(self):
        line = f"      ComponentInfo{{{check.LISTENER}}} (user 0): android.service.notification.INotificationListener$Stub$Proxy@5227dc6"
        live = "    Live notification listeners (2):\n" + line + "\n    Live notification assistants (1):\n"
        self.assertTrue(check.listener_live(live))
        self.assertFalse(check.listener_live("    Allowed notification listeners:\n" + line))
        self.assertFalse(check.listener_live("    Live notification listeners (1):\n    Snoozed listeners:\n" + line))
        self.assertFalse(check.listener_live(live.replace("MessageListener", "MessageListenerOther")))

    def test_record_parser_keeps_only_known_fields(self):
        record = check.parse_record(record_xml(1234).replace("</map>", '<string name="address">a@b</string></map>'))
        self.assertEqual({"started_at": "1229", "finished_at": "1234", "listener": "RECONNECTED", "campus": "NEED_LOGIN", "mail": "NOT_SET_UP"}, record)
        self.assertEqual({}, check.parse_record("run-as: package not debuggable"))
        self.assertEqual(0, check.finished_at({}))
        # Anything but an outcome name is dropped, so free text can never reach the report.
        self.assertNotIn("campus", check.parse_record(record_xml(1).replace("NEED_LOGIN", "secret text")))

    def test_job_state_words(self):
        self.assertEqual({"waiting"}, check.job_states("waiting\n"))
        self.assertEqual({"unknown"}, check.job_states("unknown"))
        self.assertEqual({"pending", "ready"}, check.job_states("pending ready"))

    def test_arguments_quote_remote_shell_and_preserve_serial(self):
        with patch.object(check.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "Running job [FORCED]\n", "")) as run:
            check.Adb("serial-one").force_job()
        positional, _ = run.call_args
        self.assertEqual(["adb", "-s", "serial-one", "shell"], positional[0][:-1])
        self.assertEqual(["cmd", "jobscheduler", "run", "-f", check.PACKAGE, str(check.JOB_ID)], shlex.split(positional[0][-1]))

    def test_adb_errors_cannot_leak_output(self):
        private = "PRIVATE_DEVICE_OUTPUT"
        error = subprocess.TimeoutExpired(["adb"], 1, output=private, stderr=private)
        with patch.object(check.subprocess, "run", side_effect=error):
            with self.assertRaises(check.AdbTimeout) as caught:
                check.Adb(None).listener_live()
        self.assertNotIn(private, str(caught.exception))

    def test_timeout_is_bounded(self):
        for value in ("541", "0", "-1", "nan", "x"):
            with self.assertRaises(Exception):
                check.run_timeout(value)
        self.assertEqual(180.0, check.run_timeout("180"))


if __name__ == "__main__":
    unittest.main()
