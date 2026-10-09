#!/usr/bin/env python3
"""API 30 app-op diagnostic: change POST_NOTIFICATION, then restore its exact mode.

On the tested P780/API 30, app-op ignore did not change canNotify: this diagnostic
failed before reaching restoration checks. It is NOT a Settings/NMS notification
master-switch test. Keep that failed result; a genuine switch test needs separately
observed UI controls on an unlocked device, not guessed coordinates or binder IDs.

One continuous instrumentation session keeps the same MainActivity instance so
onCreate cannot mask an onResume restoration bug. Unlock the phone first. This
may interrupt notification/accessibility listener connections; check them after
testing. Only a generated UUID task is created or deleted. Notification content
stays on the phone, and raw device output is never printed or saved.
"""
import argparse
import os
from pathlib import Path
import queue
import re
import shlex
import subprocess
import sys
import threading
import time
import uuid

PACKAGE = 'cn.edu.ustc.scheduler'
OP = 'POST_NOTIFICATION'
# Fixed labels from this debug check only. Never copy arbitrary exception text to the report.
SAFE_STEPS = (
    '初始化', '启动并保留同一个主界面实例', '电脑实际禁止通知', '电脑恢复原通知模式',
    '只通过原主界面 onResume 恢复提醒', '等待恢复后的真实 AlarmManager',
)
SAFE_ASSERTIONS = (
    '本检查只验证 API 30 的 POST_NOTIFICATION appop', '本检查只验证 API 30 的通知权限恢复', '初始通知必须已允许；未开始权限变更',
    '短时检查需要精确闹钟权限', '本轮 UUID 尚未使用', '已真正启动主界面',
    '保存任务已生成初始提醒', '本轮初始提醒已移除，不能掩盖恢复重排', '发送前保留原允许状态',
    '失败发送时 canNotify=false', '失败通知不能记为已提醒', '被禁止时没有本轮活动通知',
    '恢复时仍有至少十秒未来截止时间', '回前台之前仍无本轮提醒', '回前台前恢复尚未被消费',
    '原主界面仍在后台且未重建', '没有 onCreate 重建路径掩盖 onResume',
    '尚未到期时仍无已提醒标记', '确实等待到未来截止时刻', '全程保持原主界面实例',
    '仅清理本轮合成任务',
    '等待超时：主界面初始恢复', '等待超时：主界面退到后台',
    '等待超时：canNotify 实际变为 false', '等待超时：被禁止的 Receiver 已记录待恢复状态',
    '等待超时：canNotify 实际恢复为 true', '等待超时：原主界面恢复并重新安排本轮提醒',
    '等待超时：真实到期通知及已提醒标记', '等待超时：清理时原通知允许状态恢复',
)
SAFE_ERROR_TYPES = ('AssertionError', 'SecurityException', 'IllegalArgumentException',
                    'IllegalStateException', 'NullPointerException', 'SQLiteException',
                    'RuntimeException', 'TimeoutException')
SAFE_CHECKPOINTS = ('main_start', 'main_paused', 'wait_denied', 'denied_confirmed', 'task_saved',
                    'initial_alarm_cancelled', 'denied_receiver_finished', 'wait_restored',
                    'allowed_confirmed', 'resume_requested', 'resume_scheduled', 'alarm_received',
                    'cleanup_started', 'cleanup_done')


class CheckFailed(Exception):
    pass


def parse_mode(output):
    matches = re.findall(r'\bPOST_NOTIFICATION:\s*(allow|ignore|deny|default|foreground)\b', output)
    if matches and len(set(matches)) == 1:
        return matches[0]
    if not matches and re.search(r'\bNo operations\.?', output):
        return 'default'
    raise CheckFailed('无法确定本应用原通知 appop 模式，未更改设置')


def check_result(output):
    if ('PASS: notification_permissions：' not in output or 'FAIL' in output
            or not re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$', output, re.M)):
        raise CheckFailed('设备端通知恢复检查未通过；未输出设备正文')


def safe_diagnostics(output):
    """Return only known labels/enumerated errors and numeric instrumentation codes."""
    messages = []
    for line in output.splitlines():
        code = re.fullmatch(r'INSTRUMENTATION_CODE:\s*(-?\d{1,6})\s*', line)
        if code:
            messages.append('诊断：INSTRUMENTATION_CODE=' + code.group(1))
        status = re.fullmatch(r'INSTRUMENTATION_STATUS: notification_permission_(step|checkpoint)=(\w+)\s*', line)
        if status and status.group(2) in (('deny', 'restore', 'abort') if status.group(1) == 'step' else SAFE_CHECKPOINTS):
            messages.append('诊断：' + status.group(1) + '=' + status.group(2))
        if 'FAIL:' in line:
            for stage in SAFE_STEPS:
                if '[' + stage + ']' in line:
                    messages.append('诊断：失败步骤=' + stage)
            for assertion in SAFE_ASSERTIONS:
                if assertion in line:
                    messages.append('诊断：断言=' + assertion)
            for error in SAFE_ERROR_TYPES:
                if re.search(r'\b' + error + r'\b', line):
                    messages.append('诊断：错误类别=' + error)
            if '通知恢复检查清理失败' in line:
                messages.append('诊断：错误类别=TEST_CLEANUP_FAILED')
        if line.strip() in ('INSTRUMENTATION_RESULT: shortMsg=Process crashed.',
                             'INSTRUMENTATION_RESULT: shortMsg=Process crashed'):
            messages.append('诊断：错误类别=PROCESS_CRASHED')
        if line.startswith('INSTRUMENTATION_FAILED:'):
            messages.append('诊断：错误类别=INSTRUMENTATION_FAILED')
    return list(dict.fromkeys(messages))


class InstrumentSession:
    def __init__(self, command):
        try:
            self.process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                            text=True, encoding='utf-8', errors='replace', bufsize=1)
        except OSError as error:
            raise CheckFailed('无法启动设备检查') from error
        self.lines = queue.Queue()
        self.output = []
        self.total = 0
        self.ended = False
        self.validated = False
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        try:
            for line in self.process.stdout:
                self.lines.put(line)
        finally:
            self.process.stdout.close()
            self.lines.put(None)

    def _next(self, deadline):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise CheckFailed('等待设备检查超时；需检查手机连接与解锁状态')
        try:
            line = self.lines.get(timeout=remaining)
        except queue.Empty as error:
            raise CheckFailed('等待设备检查超时；需检查手机连接与解锁状态') from error
        if line is None:
            self.ended = True
            return None
        self.total += len(line)
        if self.total > 200000:
            raise CheckFailed('设备检查输出异常增多；未保存输出内容')
        self.output.append(line)
        return line.strip()

    def await_step(self, step, timeout=40):
        deadline = time.monotonic() + timeout
        expected = 'INSTRUMENTATION_STATUS: notification_permission_step=' + step
        while not self.ended:
            line = self._next(deadline)
            if line == expected:
                return
            if line == 'INSTRUMENTATION_STATUS: notification_permission_step=abort':
                raise CheckFailed('设备检查失败，立即恢复原通知模式供清理')
        raise CheckFailed('设备未达到通知检查阶段：' + step)

    def finish(self, timeout=90):
        deadline = time.monotonic() + timeout
        while not self.ended:
            self._next(deadline)
        try:
            code = self.process.wait(timeout=5)
        except subprocess.TimeoutExpired as error:
            raise CheckFailed('设备检查进程未正常退出') from error
        if code:
            raise CheckFailed('设备检查连接未正常结束')
        check_result(''.join(self.output))
        self.validated = True


class Adb:
    def __init__(self, serial):
        self.prefix = ['adb'] + (['-s', serial] if serial else [])

    def shell(self, args):
        try:
            result = subprocess.run(self.prefix + ['shell', shlex.join(args)], capture_output=True,
                                    text=True, encoding='utf-8', errors='replace', timeout=30)
        except (OSError, subprocess.TimeoutExpired) as error:
            raise CheckFailed('ADB 操作未完成；未输出设备内容') from error
        if result.returncode or re.search(r'SecurityException|Exception occurred|Unknown operation', result.stdout + result.stderr):
            raise CheckFailed('ADB 操作失败；未输出设备内容')
        return result.stdout

    def api_level(self):
        return self.shell(['getprop', 'ro.build.version.sdk']).strip()

    def mode(self):
        return parse_mode(self.shell(['cmd', 'appops', 'get', PACKAGE, OP]))

    def set_mode(self, mode):
        if mode not in ('allow', 'default', 'ignore'):
            raise CheckFailed('拒绝写入不支持的通知模式')
        self.shell(['cmd', 'appops', 'set', PACKAGE, OP, mode])

    def start(self, task_id):
        args = ['am', 'instrument', '-r', '-w', '-e', 'phase', 'notification_permissions',
                '-e', 'task_id', task_id, PACKAGE + '/.DeviceChecks']
        return InstrumentSession(self.prefix + ['shell', shlex.join(args)])

    def cleanup(self, task_id):
        output = self.shell(['am', 'instrument', '-r', '-w', '-e', 'phase', 'cleanup',
                             '-e', 'task_ids', task_id, PACKAGE + '/.DeviceChecks'])
        if ('PASS: cleanup' not in output or 'FAIL' in output
                or not re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$', output, re.M)):
            raise CheckFailed('本轮 UUID 任务清理未通过')


def run_check(adb, emit):
    if adb.api_level() != '30':
        raise CheckFailed('此脚本只验证 Android API 30，未更改通知设置')
    original_mode = adb.mode()
    if original_mode not in ('allow', 'default'):
        raise CheckFailed('初始通知模式不是允许/default，拒绝改变原禁止设置')
    task_id = str(uuid.uuid4())
    session = None
    attempted_change = False
    failure = None
    try:
        session = adb.start(task_id)
        session.await_step('deny')  # Device also checks canNotify=true before permitting this step.
        attempted_change = True
        adb.set_mode('ignore')
        if adb.mode() != 'ignore':
            raise CheckFailed('未确认通知 appop 实际变为 ignore')
        session.await_step('restore')
        emit('PASS: 实际禁止通知，canNotify=false，合成发送失败且没有已提醒标记')
        adb.set_mode(original_mode)
        if adb.mode() != original_mode:
            raise CheckFailed('通知 appop 未恢复到原模式')
        session.finish()
        emit('PASS: 恢复原模式后，同一 MainActivity 仅经 onResume 重排并收到真实 AlarmManager 到期通知')
    except (CheckFailed, KeyboardInterrupt) as error:
        failure = str(error) or '测试被中断'
    finally:
        restored = True
        if attempted_change:
            try:
                adb.set_mode(original_mode)
                if adb.mode() != original_mode:
                    raise CheckFailed('原通知模式核验不一致')
            except CheckFailed:
                restored = False
                failure = '未能恢复原通知 appop 模式，需检查手机连接；原模式=' + original_mode
        if session is not None and not session.validated:
            try:
                session.finish()
            except (CheckFailed, KeyboardInterrupt) as error:
                if failure is None:
                    failure = str(error) or '等待设备清理时被中断'
        if session is not None and session.ended:
            try:
                adb.cleanup(task_id)
            except CheckFailed as error:
                failure = str(error)
        elif session is not None:
            failure = failure or '设备检查尚未结束，不能确认本轮任务和原通知恢复'
        if session is not None:
            for diagnostic in safe_diagnostics(''.join(session.output)):
                emit(diagnostic)
        if restored and session is not None and session.validated:
            emit('PASS: 原通知模式、原有通知及测试设置已恢复，仅清理本轮 UUID 任务')
        if failure:
            emit('FAIL: ' + failure)
            emit('本轮恢复标识：task_id=' + task_id + ' 原通知模式=' + original_mode)
    if failure:
        return 1
    emit('PASS: API 30 真实通知禁止 → 同实例 onResume 恢复 → 真实到期提醒；来源为合成任务')
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('-s', '--serial', default=os.environ.get('ADB_SERIAL'))
    parser.add_argument('--report', default='artifacts/notification-permissions-device.log')
    args = parser.parse_args()
    report = Path(args.report)
    report.parent.mkdir(parents=True, exist_ok=True)
    messages = []

    def emit(message):
        messages.append(message)
        report.write_text('\n'.join(messages) + '\n', encoding='utf-8')
        print(message, flush=True)

    try:
        return run_check(Adb(args.serial), emit)
    except CheckFailed as error:
        emit('FAIL: ' + str(error))
        return 1


if __name__ == '__main__':
    sys.exit(main())
