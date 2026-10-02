import importlib.util
from pathlib import Path
import queue
import shlex
import subprocess
import unittest
from unittest.mock import Mock, patch


path = Path(__file__).resolve().parents[2] / 'scripts/test-notification-permissions-device.py'
spec = importlib.util.spec_from_file_location('notification_permissions_script', path)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class FakeSession:
    def __init__(self, adb):
        self.adb = adb
        self.ended = False
        self.validated = False
        self.output = []

    def await_step(self, step, timeout=40):
        self.adb.calls.append(('await', step))
        if self.adb.failure == step:
            raise module.CheckFailed('injected ' + step)
        if step == 'restore' and self.adb.current != 'ignore':
            raise AssertionError('denial must happen before restore handshake')

    def finish(self, timeout=90):
        self.adb.calls.append(('finish',))
        self.ended = True
        if self.adb.failure in ('finish', 'restore_mode'):
            raise module.CheckFailed('device result failed')
        self.validated = True


class FakeAdb:
    def __init__(self, mode='allow', api='30', failure=None):
        self.original = mode
        self.current = mode
        self.api = api
        self.failure = failure
        self.calls = []

    def api_level(self):
        return self.api

    def mode(self):
        return self.current

    def set_mode(self, mode):
        self.calls.append(('mode', mode))
        if self.failure == 'restore_mode' and mode == self.original:
            raise module.CheckFailed('restore failed')
        self.current = mode
        if self.failure == 'ignore' and mode == 'ignore':
            raise module.CheckFailed('ambiguous denial result')

    def start(self, task_id):
        self.calls.append(('start', task_id))
        return FakeSession(self)

    def cleanup(self, task_id):
        self.calls.append(('cleanup', task_id))
        if self.failure == 'cleanup':
            raise module.CheckFailed('cleanup failed')


class NotificationPermissionScriptTest(unittest.TestCase):
    def run_case(self, mode='allow', failure=None):
        adb = FakeAdb(mode=mode, failure=failure)
        messages = []
        result = module.run_check(adb, messages.append)
        return adb, messages, result

    def test_success_restores_exact_mode_and_cleans_same_uuid(self):
        for original in ('allow', 'default'):
            with self.subTest(original=original):
                adb, messages, result = self.run_case(mode=original)
                self.assertEqual(result, 0)
                self.assertEqual(adb.current, original)
                self.assertEqual(adb.calls[0][1], adb.calls[-1][1])
                self.assertEqual(adb.calls[-1][0], 'cleanup')
                self.assertEqual([c[1] for c in adb.calls if c[0] == 'mode'], ['ignore', original, original])

    def test_rejects_initial_denial_without_mutation(self):
        for mode in ('ignore', 'deny', 'foreground'):
            adb = FakeAdb(mode=mode)
            with self.assertRaises(module.CheckFailed):
                module.run_check(adb, lambda message: None)
            self.assertEqual(adb.calls, [])

    def test_rejects_other_api_without_mutation(self):
        adb = FakeAdb(api='33')
        with self.assertRaises(module.CheckFailed):
            module.run_check(adb, lambda message: None)
        self.assertEqual(adb.calls, [])

    def test_device_preflight_failure_does_not_change_appop(self):
        adb, messages, result = self.run_case(failure='deny')
        self.assertEqual(result, 1)
        self.assertFalse(any(c[0] == 'mode' for c in adb.calls))

    def test_ambiguous_ignore_failure_still_restores(self):
        adb, messages, result = self.run_case(failure='ignore')
        self.assertEqual(result, 1)
        self.assertEqual(adb.current, 'allow')
        self.assertEqual(adb.calls[-1][0], 'cleanup')

    def test_denied_phase_failure_restores_without_false_pass(self):
        adb, messages, result = self.run_case(failure='restore')
        self.assertEqual(result, 1)
        self.assertEqual(adb.current, 'allow')
        self.assertFalse(any('实际禁止通知' in message for message in messages))

    def test_failed_device_result_cannot_pass(self):
        adb, messages, result = self.run_case(failure='finish')
        self.assertEqual(result, 1)
        self.assertEqual(adb.current, 'allow')
        self.assertTrue(any(message.startswith('FAIL:') for message in messages))

    def test_failed_restore_reports_original_mode(self):
        adb, messages, result = self.run_case(mode='default', failure='restore_mode')
        self.assertEqual(result, 1)
        self.assertTrue(any('未能恢复原通知' in message and 'default' in message for message in messages))

    def test_cleanup_failure_cannot_pass(self):
        adb, messages, result = self.run_case(failure='cleanup')
        self.assertEqual(result, 1)
        self.assertTrue(any('FAIL: cleanup failed' == message for message in messages))

    def test_parse_modes_and_unknown_response(self):
        self.assertEqual(module.parse_mode('POST_NOTIFICATION: allow; time=+5s'), 'allow')
        self.assertEqual(module.parse_mode('Uid mode: POST_NOTIFICATION: ignore'), 'ignore')
        self.assertEqual(module.parse_mode('No operations.'), 'default')
        for text in ('unknown output', 'POST_NOTIFICATION: allow\nUid mode: POST_NOTIFICATION: ignore'):
            with self.assertRaises(module.CheckFailed):
                module.parse_mode(text)

    def test_raw_result_requires_pass_and_success_code(self):
        good = 'INSTRUMENTATION_RESULT: stream=PASS: notification_permissions：完成\nINSTRUMENTATION_CODE: -1\n'
        module.check_result(good)
        for output in (good.replace('-1', '0'), good.replace('PASS:', 'FAIL:'), 'PASS: notification_permissions：完成'):
            with self.assertRaises(module.CheckFailed):
                module.check_result(output)

    def test_abort_handshake_requests_immediate_restore(self):
        session = module.InstrumentSession.__new__(module.InstrumentSession)
        session.lines = queue.Queue()
        session.lines.put('INSTRUMENTATION_STATUS: notification_permission_step=abort\n')
        session.output = []
        session.total = 0
        session.ended = False
        with self.assertRaisesRegex(module.CheckFailed, '立即恢复'):
            session.await_step('restore', timeout=1)

    def test_adb_shell_quotes_remote_arguments_and_serial_is_separate(self):
        serial = 'serial with spaces; echo secret'
        args = ['am', 'instrument', '-e', 'value', 'Chinese 中文; $(echo secret)']
        completed = subprocess.CompletedProcess([], 0, stdout='safe', stderr='')
        with patch.object(module.subprocess, 'run', return_value=completed) as execute:
            self.assertEqual(module.Adb(serial).shell(args), 'safe')
        self.assertEqual(execute.call_args.args[0], ['adb', '-s', serial, 'shell', shlex.join(args)])
        self.assertNotIn('shell', execute.call_args.kwargs)

    def test_device_error_does_not_echo_private_output(self):
        completed = subprocess.CompletedProcess([], 1, stdout='private notification text', stderr='private key')
        with patch.object(module.subprocess, 'run', return_value=completed):
            with self.assertRaises(module.CheckFailed) as caught:
                module.Adb(None).shell(['anything'])
        self.assertNotIn('private', str(caught.exception))

    def test_diagnostics_only_emit_fixed_assertions_stages_and_codes(self):
        raw = ('INSTRUMENTATION_STATUS: notification_permission_checkpoint=denied_confirmed\n'
               'INSTRUMENTATION_RESULT: stream=FAIL: java.lang.Exception: 通知恢复检查 [电脑实际禁止通知]：'
               '发送前保留原允许状态 private task text\n'
               'INSTRUMENTATION_CODE: 0\n')
        result = module.safe_diagnostics(raw)
        self.assertIn('诊断：checkpoint=denied_confirmed', result)
        self.assertIn('诊断：失败步骤=电脑实际禁止通知', result)
        self.assertIn('诊断：断言=发送前保留原允许状态', result)
        self.assertIn('诊断：INSTRUMENTATION_CODE=0', result)
        self.assertNotIn('private', '\n'.join(result))

    def test_unknown_diagnostics_and_private_exception_text_are_dropped(self):
        raw = ('INSTRUMENTATION_STATUS: notification_permission_checkpoint=private_text\n'
               'INSTRUMENTATION_RESULT: stream=FAIL: private task and key\n'
               'INSTRUMENTATION_RESULT: shortMsg=private text\n')
        self.assertEqual(module.safe_diagnostics(raw), [])

    def test_process_crash_has_only_safe_error_category(self):
        self.assertEqual(module.safe_diagnostics('INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n'),
                         ['诊断：错误类别=PROCESS_CRASHED'])


if __name__ == '__main__':
    unittest.main()
