package cn.edu.ustc.scheduler;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.CalendarContract;
import android.service.notification.StatusBarNotification;
import java.util.*;

/** Debug-only instrumentation. Exercises real platform services using synthetic data. */
public class DeviceChecks extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle b){args=b==null?new Bundle():b;start();}
    @Override public void onStart(){
        Bundle result=new Bundle();StringBuilder out=new StringBuilder();List<String> cleanup=new ArrayList<>();int exit=Activity.RESULT_OK;
        Context c=getTargetContext();TaskStore store=new TaskStore(c);
        try{
            String phase=args.getString("phase","core");
            if("notification_permissions".equals(phase)){
                out.append(NotificationPermissionChecks.run(this,store,args));
            }else if(phase.startsWith("calendar_permissions_")){
                out.append(CalendarPermissionChecks.run(c,store,args));
            }else if("verify_requested_calendar".equals(phase)){
                out.append(RequestedCalendarChecks.run(c,store,args));
            }else if("cleanup".equals(phase)||"verify_calendar".equals(phase)){
                String[] ids=args.getString("task_ids","").split(",");
                for(String id:ids){
                    if(id.isEmpty())continue;check(id.matches("[a-fA-F0-9-]{36}"),"合法测试任务ID");
                    Task task=store.get(id);if(task==null){check("cleanup".equals(phase),"被验证的任务存在");continue;}
                    check(task.source.equals("自动测试")||task.source.startsWith("调试通知（模拟消息）")||task.source.startsWith("蜗壳 · 测试通知"),"只操作合成测试来源");
                    if("cleanup".equals(phase))store.delete(id,false);
                    else try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI,Long.toString(task.calendarEventId)),new String[]{"title","dtstart","deleted"},null,null,null)){
                        check(cur!=null&&cur.moveToFirst()&&cur.getLong(1)==task.dueAt&&cur.getInt(2)==0&&cur.getString(0).equals((task.completed?"✓ ":"")+task.title),"通知生成的真实日历事件与截止时间一致");
                    }
                }
                out.append("PASS: ").append(phase).append('\n');
            }else if("seed_reopen".equals(phase)){
                Task task=new Task();task.title="自动测试 · 重新打开后提醒";task.source="自动测试";task.dueAt=System.currentTimeMillis()+25000;
                store.save(task);out.append("PASS: seed_reopen ").append(task.id).append('\n');
            }else if("seed_calendar".equals(phase)){
                // Synthetic deadlines for checking the calendar colors by eye; remove with phase cleanup.
                long now=System.currentTimeMillis();long[] offsets={3600_000L,10*3600_000L,3*86400_000L};String[] names={"一小时后截止","十小时后截止","三天后截止"};
                for(int n=0;n<3;n++){Task task=new Task();task.title="自动测试 · "+names[n];task.source="自动测试";task.dueAt=now+offsets[n];store.save(task);out.append("SEED ").append(task.id).append('\n');}
                out.append("PASS: seed_calendar\n");
            }else if("seed_screens".equals(phase)){
                // Synthetic tasks (and, on a device without a campus login, a synthetic timetable) for design screenshots.
                out.append(ScreenSeedChecks.seed(c,store));
            }else if("unseed_screens".equals(phase)){
                out.append(ScreenSeedChecks.unseed(c));
            }else if("seed_reboot".equals(phase)){
                String id=args.getString("task_ids","");
                check(UUID.fromString(id).toString().equals(id),"仅接受一个规范UUID");
                int delay=Integer.parseInt(args.getString("delay_seconds","180"));
                check(delay>=120&&delay<=600,"重启测试截止延时必须在120至600秒");
                check(store.get(id)==null,"不得覆盖已有任务");
                check(CalendarBridge.hasPermission(c),"重启测试需要原有日历权限");
                Task task=new Task();task.id=id;task.title="自动测试 · 重启后提醒 "+id;
                task.source="自动测试";task.originalText="重启测试 "+id;
                task.dueAt=System.currentTimeMillis()+delay*1000L;
                cleanup.add(id);store.save(task);
                check(task.calendarEventId>0,"合成任务已写入真实日历");
                try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI,Long.toString(task.calendarEventId)),new String[]{"title","dtstart","deleted"},null,null,null)){
                    check(cur!=null&&cur.moveToFirst()&&task.title.equals(cur.getString(0))&&cur.getLong(1)==task.dueAt&&cur.getInt(2)==0,"重启前真实日历内容一致");
                }
                out.append("PASS: seed_reboot ").append(id).append(" due_at=").append(task.dueAt)
                    .append(" calendar_event_id=").append(task.calendarEventId).append('\n');
                cleanup.remove(id);
            }else if("platform_status".equals(phase)){
                android.app.KeyguardManager lock=c.getSystemService(android.app.KeyguardManager.class);
                android.os.PowerManager power=c.getSystemService(android.os.PowerManager.class);
                out.append("PASS: platform_status api=").append(Build.VERSION.SDK_INT)
                    .append(" notifications=").append(ReminderReceiver.canNotify(c))
                    .append(" exact_alarms=").append(ReminderScheduler.hasExactAlarmAccess(c))
                    .append(" calendar=").append(CalendarBridge.hasPermission(c))
                    .append(" secure_lock=").append(lock.isDeviceSecure())
                    .append(" user_unlocked=").append(c.getSystemService(android.os.UserManager.class).isUserUnlocked())
                    .append(" interactive=").append(power.isInteractive()).append('\n');
            }else if("snapshot".equals(phase)){
                for(Task t:store.all())out.append(t.id).append(" | ").append(t.title).append(" | ").append(t.dueAt).append(" | cal=").append(t.calendarEventId).append(" | done=").append(t.completed).append('\n');
            }else if("triage_config".equals(phase)){
                out.append(TriageDebugChecks.configure(c,args));
            }else if("allowlist_allow".equals(phase)){
                out.append(TriageDebugChecks.allowTestGroup(c,args));
            }else if("triage_backup".equals(phase)){
                out.append(TriageDebugChecks.backup(c));
            }else if("triage_restore".equals(phase)){
                out.append(TriageDebugChecks.restore(c));
            }else if("listen_config".equals(phase)){
                out.append(TriageDebugChecks.listenConfig(c,args));
            }else if("allowlist_forget_fixture".equals(phase)){
                out.append(TriageDebugChecks.forgetFixtureGroups(c));
            }else if("allowlist_remove".equals(phase)){
                out.append(TriageDebugChecks.removeTestGroup(c,args));
            }else if("triage_log".equals(phase)){
                out.append(TriageDebugChecks.log(c));
            }else if("campus_probe".equals(phase)){
                out.append(CampusProbeChecks.run(c));
            }else if("tam_sync".equals(phase)){
                out.append(TamSyncChecks.run(c));
            }else if("background_status".equals(phase)){
                out.append(BackgroundChecks.status(c));
            }else if("background_seed_campus".equals(phase)){
                out.append(BackgroundChecks.seedCampus(c));
            }else if("background_unseed_campus".equals(phase)){
                out.append(BackgroundChecks.unseedCampus(c));
            }else if("wellbeing".equals(phase)){
                out.append(WellbeingChecks.run(c));
            }else if("ui".equals(phase)){
                out.append(UiChecks.run(this));
            }else if("daily_clock_restore".equals(phase)){
                out.append(DailyClockChecks.restoreSettings(c));
            }else if("daily_clock".equals(phase)){
                out.append(DailyClockChecks.run(this,store));
            }else if("reminder_lifecycle".equals(phase)){
                out.append(ReminderLifecycleChecks.run(this));
            }else if("reminder_snapshot".equals(phase)){
                out.append(ReminderSnapshotChecks.run(c));
            }else if("import_deletion".equals(phase)){
                out.append(ImportDeletionChecks.run(c));
            }else if("external_sync".equals(phase)){
                out.append(ExternalSyncChecks.run(c));
            }else if("core".equals(phase)){
                String unique="自动测试"+System.currentTimeMillis();
                List<Task> imported=store.importText("明天下午3点前提交"+unique+"实验报告","自动测试");
                check(imported.size()==1,"相对日期解析并保存");Task t=imported.get(0);cleanup.add(t.id);
                check(t.dueAt>System.currentTimeMillis(),"未来截止时间");check(t.calendarEventId>0,"真实系统日历写入");
                check(store.importText("明天下午3点前提交"+unique+"实验报告","自动测试").isEmpty(),"重复导入去重");
                long calendarId;
                try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI,Long.toString(t.calendarEventId)),new String[]{"title","dtstart","calendar_id"},null,null,null)){
                    check(cur!=null&&cur.moveToFirst()&&cur.getLong(1)==t.dueAt&&cur.getString(0).equals(t.title),"日历标题与时间一致");calendarId=cur.getLong(2);
                }
                try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Calendars.CONTENT_URI,Long.toString(calendarId)),new String[]{"account_name","account_type"},null,null,null)){
                    check(cur!=null&&cur.moveToFirst()&&c.getPackageName().equals(cur.getString(0))&&CalendarContract.ACCOUNT_TYPE_LOCAL.equals(cur.getString(1)),"事件属于本应用独立本地日历");
                }
                checkReminders(c,t.calendarEventId,true);
                long originalEvent=t.calendarEventId;t.dueAt+=3600000;store.save(t);check(t.calendarEventId==originalEvent,"改期沿用同一日历事件");
                try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI,Long.toString(t.calendarEventId)),new String[]{"dtstart"},null,null,null)){
                    check(cur!=null&&cur.moveToFirst()&&cur.getLong(0)==t.dueAt,"改期更新实际事件时间");
                }
                store.setCompleted(t.id,true);check(store.get(t.id).completed,"完成状态持久化");
                checkReminders(c,t.calendarEventId,false);
                store.setCompleted(t.id,false);check(!store.get(t.id).completed,"恢复任务");
                checkReminders(c,t.calendarEventId,true);
                long event=t.calendarEventId;store.delete(t.id);cleanup.remove(t.id);check(store.get(t.id)==null,"删除任务");
                try(Cursor cur=c.getContentResolver().query(Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI,Long.toString(event)),new String[]{"deleted"},null,null,null)){
                    check(cur==null||!cur.moveToFirst()||cur.getInt(0)==1,"清理对应日历事件");
                }
                out.append("PASS: 日期提取、持久化、文本去重、独立本地日历归属与标题时间、15分钟提醒、同事件改期、完成取消/恢复提醒、删除同步\n");
            }else if("alarm".equals(phase)){
                Task t=new Task();t.title="自动测试 · 截止提醒";t.source="自动测试";t.dueAt=System.currentTimeMillis()+10000;store.save(t);cleanup.add(t.id);
                NotificationManager nm=c.getSystemService(NotificationManager.class);boolean posted=false;
                for(int n=0;n<70&&!posted;n++){Thread.sleep(500);for(StatusBarNotification s:nm.getActiveNotifications())if(("task:"+t.id).equals(s.getTag()))posted=true;}
                check(posted,"AlarmManager 到期触发真实提醒通知");nm.cancel("task:"+t.id,1);
                out.append("PASS: AlarmManager 到期 → Receiver → 系统提醒通知\n");
            }else if("daily".equals(phase)){
                NotificationManager nm=c.getSystemService(NotificationManager.class);
                nm.cancel("daily:morning",2);nm.cancel("daily:evening",2);Thread.sleep(250);
                c.sendBroadcast(new Intent(c,ReminderReceiver.class).setAction(ReminderScheduler.ACTION_MORNING));
                c.sendBroadcast(new Intent(c,ReminderReceiver.class).setAction(ReminderScheduler.ACTION_EVENING));
                Thread.sleep(1800);boolean morning=false,evening=false;
                for(StatusBarNotification s:nm.getActiveNotifications()){if("daily:morning".equals(s.getTag()))morning=true;if("daily:evening".equals(s.getTag()))evening=true;}
                check(morning&&evening,"早晚计划真实系统通知");nm.cancel("daily:morning",2);nm.cancel("daily:evening",2);out.append("PASS: 早间计划、晚间复盘通知\n");
            }else throw new IllegalArgumentException("Unknown phase");
        }catch(Throwable e){exit=Activity.RESULT_CANCELED;out.append("FAIL: ").append(e.toString()).append('\n');}
        finally{try{for(String id:cleanup)store.delete(id,false);store.close();}catch(Throwable e){exit=Activity.RESULT_CANCELED;out.append("FAIL cleanup: ").append(e.toString()).append('\n');}}
        result.putString("stream",out.toString());finish(exit,result);
    }
    private static void check(boolean value,String name){if(!value)throw new AssertionError(name);}
    private static void checkReminders(Context c,long id,boolean present){
        try(Cursor cur=c.getContentResolver().query(CalendarContract.Reminders.CONTENT_URI,new String[]{"minutes","method"},"event_id=?",new String[]{Long.toString(id)},null)){
            if(present)check(cur!=null&&cur.getCount()==1&&cur.moveToFirst()&&cur.getInt(0)==15&&cur.getInt(1)==CalendarContract.Reminders.METHOD_ALERT,"一条提前15分钟日历提醒");
            else check(cur==null||cur.getCount()==0,"完成后日历提醒已移除");
        }
    }
}
