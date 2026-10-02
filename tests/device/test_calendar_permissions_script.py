import importlib.util
from pathlib import Path
import unittest

path=Path(__file__).resolve().parents[2]/'scripts/test-calendar-permissions-device.py'
spec=importlib.util.spec_from_file_location('calendar_permissions_script',path)
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)

class FakeAdb:
    def __init__(self,failure=None,granted=True): self.failure=failure;self.initial=granted;self.calls=[]
    def granted(self): return self.initial
    def permission(self,action,permission):
        self.calls.append((action,permission))
        if self.failure==action: raise module.CheckFailed('injected '+action)
    def phase(self,phase,deleted,deferred,event=None):
        self.calls.append((phase,deleted,deferred,event))
        if self.failure==phase: raise module.CheckFailed('injected phase')
        if phase=='calendar_permissions_seed': return 123
    def cleanup_unseeded(self,deleted,deferred): self.calls.append(('cleanup_unseeded',deleted,deferred))

class CalendarPermissionScriptTest(unittest.TestCase):
    def run_case(self,failure=None):
        adb=FakeAdb(failure);messages=[];result=module.run_check(adb,messages.append);return adb,messages,result
    def test_success_restores_and_cleans(self):
        adb,messages,result=self.run_case()
        self.assertEqual(result,0)
        self.assertEqual(sum(call[0]=='grant' for call in adb.calls),4)
        self.assertEqual(adb.calls[-1][0],'calendar_permissions_cleanup')
    def test_failed_revoke_restores_both_and_cleans(self):
        adb,messages,result=self.run_case('revoke')
        self.assertEqual(result,1)
        self.assertEqual(sum(call[0]=='grant' for call in adb.calls),2)
        self.assertEqual(adb.calls[-1][0],'calendar_permissions_cleanup')
    def test_failed_denied_phase_restores_and_cleans(self):
        adb,messages,result=self.run_case('calendar_permissions_denied')
        self.assertEqual(result,1)
        self.assertEqual(sum(call[0]=='grant' for call in adb.calls),2)
        self.assertEqual(adb.calls[-1][0],'calendar_permissions_cleanup')
    def test_failed_seed_cleans_only_generated_ids(self):
        adb,messages,result=self.run_case('calendar_permissions_seed')
        self.assertEqual(result,1)
        self.assertEqual(adb.calls[-1][0],'cleanup_unseeded')
        self.assertEqual(adb.calls[0][1:3],adb.calls[-1][1:3])
    def test_restore_failure_cannot_pass(self):
        adb,messages,result=self.run_case('grant')
        self.assertEqual(result,1)
        self.assertFalse(any(call[0]=='calendar_permissions_cleanup' for call in adb.calls))
        self.assertTrue(any('未能恢复' in message for message in messages))
    def test_missing_initial_permission_makes_no_mutation(self):
        adb=FakeAdb(granted=False)
        with self.assertRaises(module.CheckFailed): module.run_check(adb,lambda message:None)
        self.assertEqual(adb.calls,[])

if __name__=='__main__': unittest.main()
