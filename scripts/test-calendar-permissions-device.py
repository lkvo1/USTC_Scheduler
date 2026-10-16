#!/usr/bin/env python3
"""Test real calendar permission loss; always restore the initially granted permissions.

Only the scheduler app's two calendar grants are changed. Requires both granted
before starting. Instrumentation can disconnect the notification listener; opening
the app reconnects it, otherwise reconnect it in system settings afterwards.
"""
import argparse
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import uuid

PACKAGE='cn.edu.ustc.scheduler'
PERMISSIONS=('android.permission.READ_CALENDAR','android.permission.WRITE_CALENDAR')

class CheckFailed(Exception):
    pass

class Adb:
    def __init__(self,serial): self.prefix=['adb']+(['-s',serial] if serial else [])
    def shell(self,args):
        try:
            result=subprocess.run(self.prefix+['shell',shlex.join(args)],capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=50)
        except (OSError,subprocess.TimeoutExpired) as error:
            raise CheckFailed('ADB 操作未完成；未输出设备内容') from error
        if result.returncode or 'SecurityException' in result.stdout+result.stderr:
            raise CheckFailed('ADB 操作失败；未输出设备内容')
        return result.stdout
    def granted(self):
        package=self.shell(['dumpsys','package',PACKAGE])
        return all(re.search(re.escape(permission)+r':\s*granted=true\b',package) for permission in PERMISSIONS)
    def permission(self,action,permission): self.shell(['pm',action,PACKAGE,permission])
    def phase(self,phase,deleted,deferred,event=None):
        args=['am','instrument','-r','-w','-e','phase',phase,'-e','delete_id',deleted,'-e','deferred_id',deferred]
        if event is not None: args+=['-e','event_id',str(event)]
        output=self.shell(args+[PACKAGE+'/.DeviceChecks'])
        if ('PASS: '+phase not in output or 'FAIL' in output
                or not re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$',output,re.M)):
            raise CheckFailed(phase+' 未通过')
        if phase=='calendar_permissions_seed':
            match=re.search(r'PASS: calendar_permissions_seed (\d+)',output)
            if not match: raise CheckFailed('未得到本轮事件ID')
            return int(match.group(1))
    def cleanup_unseeded(self,deleted,deferred):
        output=self.shell(['am','instrument','-r','-w','-e','phase','cleanup','-e','task_ids',deleted+','+deferred,PACKAGE+'/.DeviceChecks'])
        if 'PASS: cleanup' not in output or 'FAIL' in output or not re.search(r'^INSTRUMENTATION_CODE:\s*-1\s*$',output,re.M):
            raise CheckFailed('本轮合成任务清理未通过')

def run_check(adb,emit):
    if not adb.granted(): raise CheckFailed('开始前须已有日历读写权限；未更改任何权限')
    deleted,deferred=str(uuid.uuid4()),str(uuid.uuid4())
    event=None
    failure=None
    try:
        event=adb.phase('calendar_permissions_seed',deleted,deferred)
        emit('PASS: 已建立本轮合成日历事件')
        for permission in PERMISSIONS: adb.permission('revoke',permission)
        adb.phase('calendar_permissions_denied',deleted,deferred,event)
        emit('PASS: 实际撤权后本地删除和保存仍可用，日历删除进入补偿队列')
        for permission in PERMISSIONS: adb.permission('grant',permission)
        adb.phase('calendar_permissions_restored',deleted,deferred,event)
        emit('PASS: 恢复权限后清理遗留事件，并补同步撤权期间的新任务')
    except (CheckFailed,KeyboardInterrupt) as error:
        failure=str(error) or '测试中断'
    finally:
        restored=True
        for permission in PERMISSIONS:
            try: adb.permission('grant',permission)
            except CheckFailed:
                restored=False
                failure='未能恢复测试前日历权限，需检查手机连接及应用授权'
        if restored:
            try:
                if not adb.granted(): raise CheckFailed('未确认权限恢复')
                if event is None: adb.cleanup_unseeded(deleted,deferred)
                else: adb.phase('calendar_permissions_cleanup',deleted,deferred,event)
                emit('PASS: 已恢复原有两项权限并清理本轮合成任务')
            except CheckFailed as error: failure=str(error)
        if failure:
            emit('FAIL: '+failure)
            emit('本轮清理标识：delete_id='+deleted+' deferred_id='+deferred+' event_id='+str(event))
    if failure: return 1
    emit('PASS: 真实日历撤权 → 本地功能与补偿 → 恢复同步 → 定向清理')
    return 0

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('-s','--serial',default=os.environ.get('ADB_SERIAL'))
    parser.add_argument('--report',default='artifacts/calendar-permissions-device.log')
    args=parser.parse_args()
    report=Path(args.report); report.parent.mkdir(parents=True,exist_ok=True)
    messages=[]
    def emit(message):
        messages.append(message);report.write_text('\n'.join(messages)+'\n',encoding='utf-8');print(message,flush=True)
    try: return run_check(Adb(args.serial),emit)
    except CheckFailed as error: emit('FAIL: '+str(error));return 1

if __name__=='__main__': sys.exit(main())
