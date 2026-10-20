package cn.edu.ustc.scheduler;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import cn.edu.ustc.scheduler.feature.home.ChromePalette;
import cn.edu.ustc.scheduler.feature.home.HomeActions;
import cn.edu.ustc.scheduler.feature.home.HomeEmbed;
import cn.edu.ustc.scheduler.feature.inbox.InboxActions;
import cn.edu.ustc.scheduler.feature.inbox.InboxEmbed;
import cn.edu.ustc.scheduler.feature.schedule.ScheduleEmbed;
import cn.edu.ustc.scheduler.feature.settings.LegacySettings;
import cn.edu.ustc.scheduler.feature.settings.BatteryOptimization;
import cn.edu.ustc.scheduler.feature.settings.SettingsActions;
import cn.edu.ustc.scheduler.feature.settings.SettingsEmbed;
import cn.edu.ustc.scheduler.feature.background.BackgroundSync;
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection;
import cn.edu.ustc.scheduler.feature.recurring.RecurringRule;
import cn.edu.ustc.scheduler.feature.recurring.RecurringTasks;
import cn.edu.ustc.scheduler.feature.shell.ShellEmbed;
import cn.edu.ustc.scheduler.feature.task.DetailActions;
import cn.edu.ustc.scheduler.feature.task.ExtractOutcome;
import cn.edu.ustc.scheduler.feature.task.OverdueActions;
import cn.edu.ustc.scheduler.feature.task.TaskDialogs;
import cn.edu.ustc.scheduler.ui.components.Feedback;
import cn.edu.ustc.scheduler.feature.triage.TriageService;
import cn.edu.ustc.scheduler.triage.TriageMode;
import cn.edu.ustc.scheduler.triage.TriageResult;
import cn.edu.ustc.scheduler.feature.update.AppUpdater;
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue;
import cn.edu.ustc.scheduler.feature.wellbeing.RescheduleChoice;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingAlarms;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingNotices;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.util.*;
import java.util.concurrent.*;

/**
 * Hosts the four tabs (今天, 日程, 收件箱, 设置) as Compose pages beside the Material navigation
 * (bottom bar on phones, rail from 600dp), and owns the task dialogs ([TaskDialogs]), share intents
 * and permission requests they call. Confirmations go to [Feedback] snackbars.
 */
// ComponentActivity (still an Activity) so the Compose pages can be embedded.
public class MainActivity extends androidx.activity.ComponentActivity {
    // shell is the content view for the activity's lifetime: it holds the page (root), rebuilt by
    // render(), and the dialog host, which is never rebuilt so an open form keeps its state.
    private FrameLayout shell, root;
    private final TaskDialogs dialogs=new TaskDialogs();
    private TaskStore store;
    // tab: 0 今天, 1 日程, 2 收件箱, 3 设置. scheduleView/filter remember the 日程 page's 清单/月历 and filter.
    private int tab=0, scheduleView=0, filter=0;
    // The settings page is rebuilt on resume; coming back from a system dialog keeps its place.
    private int settingsScroll=0;
    // The 收件箱 paste box's text, kept across the page rebuilds.
    private String inboxDraft="";
    private boolean registered=false;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    // Paste extraction may wait on an AI API; kept off the save thread.
    private final ExecutorService judging=Executors.newSingleThreadExecutor();
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        // The inbox is not rebuilt in the background: it would drop the half-typed text's cursor.
        @Override public void onReceive(Context c,Intent i){ if(tab!=2) render(); }
    };
    private SharedPreferences prefs(){return getSharedPreferences("settings",MODE_PRIVATE);}

    // 今天 and 日程 call back here for the task dialogs.
    private final HomeActions homeActions=new HomeActions(){
        @Override public void record(){editTask(null);}
        @Override public void recordRepeating(){repeating("");}
        @Override public void paste(){importDialog("","粘贴通知");}
        @Override public void openTask(String id){
            Task t=store.get(id);if(t==null)return;
            // A task past its deadline first asks what to do with it (docs/modules/wellbeing.md).
            if(Overdue.isOverdue(t.dueAt,t.completed,System.currentTimeMillis())&&WellbeingSettings.gentleOverdue(MainActivity.this))overdueDialog(t);else detail(t);
        }
        @Override public void toggleTask(String id,boolean done){saveWork(()->store.setCompleted(id,done),done?"完成一项，做得不错":"已恢复待办","没能更新任务状态，请重试");}
        @Override public void setTime(String id){Task t=store.get(id);if(t!=null)editTask(t);}
        @Override public void dismiss(String id){Task t=store.get(id);if(t!=null)confirmDelete(t);}
        @Override public void openAllTasks(){tab=1;scheduleView=0;filter=0;render();}
        @Override public void showPlan(boolean evening){MainActivity.this.showPlan(evening);}
        @Override public void demo(){MainActivity.this.demo();}
    };

    // 收件箱: the paste box.
    private final InboxActions inboxActions=new InboxActions(){
        @Override public void draftChanged(String text){inboxDraft=text;}
        @Override public void extract(String text){importDialog(text,"粘贴通知");}
    };

    // 设置, and the home page's setup card: system settings, permission requests and their dialogs.
    private final SettingsActions settingsActions=new SettingsActions(){
        @Override public void openNotificationAccess(){open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));}
        @Override public void fixCalendar(){
            if(CalendarBridge.hasPermission(MainActivity.this))saveWork(()->store.refreshIntegrations(),"已重新同步日历与提醒");
            else requestPermissions(new String[]{Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR},11);
        }
        @Override public void fixNotifications(){
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);
            else open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        }
        @Override public void openExactAlarm(){if(Build.VERSION.SDK_INT>=31)open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName())));}
        @Override public void openAppDetails(){open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
        @Override public void openAppNotifications(String packageName){open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName));}
        @Override public void requestBatteryUnrestricted(){open(BatteryOptimization.intent(MainActivity.this));}
        @Override public void chooseHour(boolean evening){MainActivity.this.chooseHour(evening);}
        @Override public void setToggle(String key,boolean value){prefs().edit().putBoolean(key,value).apply();}
        @Override public void demo(){MainActivity.this.demo();}
        @Override public void cleanupDemo(){
            dialogs.confirm("清理演示数据？","只移除内置示例和调试通知产生的日程。","清理",()->saveWork(()->{for(Task t:store.all())if("演示示例".equals(t.source)||"自动测试".equals(t.source)||t.source.startsWith("调试通知（模拟消息）"))store.delete(t.id,false);},"演示数据已清理","没能清理演示数据，请重试"));
        }
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        store=new TaskStore(this);
        // Reopening after a user force-stop must recreate alarms from persisted tasks.
        worker.execute(()->store.rescheduleReminders());
        if(state!=null){tab=state.getInt("tab");scheduleView=state.getInt("schedule_view");filter=state.getInt("filter");inboxDraft=state.getString("inbox_draft","");}
        LegacySettings.clear(this);
        ReminderScheduler.scheduleDaily(this);
        WellbeingAlarms.schedule(this);
        BackgroundSync.schedule(this);
        ListenerConnection.ensure(this);
        shell=new FrameLayout(this);
        setContentView(shell);
        // Zero-size: the dialogs and sheets it composes open their own windows.
        dialogs.setSaveRule(this::saveRule);
        shell.addView(TaskDialogs.host(this,dialogs),new FrameLayout.LayoutParams(-2,-2));
        render();
        handleShare(getIntent());
        // Each fresh launch checks for a new version; the dialog is a separate window that render() leaves alone.
        AppUpdater.attach(this,state==null);
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);handleShare(i);}
    private void handleShare(Intent i){
        if(i==null)return;
        CharSequence shared=Intent.ACTION_PROCESS_TEXT.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) :
                Intent.ACTION_SEND.equals(i.getAction()) ? i.getCharSequenceExtra(Intent.EXTRA_TEXT) : null;
        if(shared!=null&&!shared.toString().trim().isEmpty()){
            importDialog(shared.toString(),"分享文字");
            i.removeExtra(Intent.EXTRA_TEXT);i.removeExtra(Intent.EXTRA_PROCESS_TEXT);
        }
        String taskId=i.getStringExtra("task_id");
        if(taskId!=null){i.removeExtra("task_id");Task task=store.get(taskId);if(task!=null){tab=1;scheduleView=0;render();detail(task);}}
        String planKind=i.getStringExtra(ReminderReceiver.EXTRA_PLAN_KIND);
        if(planKind!=null){i.removeExtra(ReminderReceiver.EXTRA_PLAN_KIND);if("morning".equals(planKind)||"evening".equals(planKind)){tab=0;render();showPlan("evening".equals(planKind));}}
    }
    @Override protected void onResume(){
        super.onResume();
        if(!registered){
            IntentFilter f=new IntentFilter("cn.edu.ustc.scheduler.TASKS_CHANGED");
            if(Build.VERSION.SDK_INT>=33)registerReceiver(changes,f,Context.RECEIVER_NOT_EXPORTED);else registerLegacyChanges(f);
            registered=true;
        }
        // Phones often leave the notification listener unbound after killing the process; ask for a rebind
        // before rendering, so the home page shows "connecting" instead of the reconnect step.
        ListenerConnection.ensure(this);
        // Pages read permission and listener status when built, so coming back from system settings refreshes them.
        if(tab!=2)render();
        // This week's repeating tasks; the broadcast re-renders the page if any were added.
        worker.execute(()->{try{RecurringTasks.sync(this,store);}catch(RuntimeException ignored){}});
        boolean calendarGranted=CalendarBridge.hasPermission(this);
        boolean previouslyGranted=prefs().getBoolean("calendar_access_last_seen",false);
        prefs().edit().putBoolean("calendar_access_last_seen",calendarGranted).apply();
        if(calendarGranted&&!previouslyGranted)worker.execute(()->store.refreshIntegrations());
        refreshNotificationAccess();
    }
    private void refreshNotificationAccess(){
        boolean allowed=ReminderReceiver.canNotify(this);
        boolean previouslyAllowed=prefs().getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN,allowed);
        prefs().edit().putBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN,allowed).apply();
        if(allowed&&!previouslyAllowed)worker.execute(()->store.rescheduleReminders());
    }
    @Override protected void onPause(){super.onPause();if(registered){unregisterReceiver(changes);registered=false;}}
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerLegacyChanges(IntentFilter filter){
        // Only called below API 33. A signature permission protects the legacy receiver.
        registerReceiver(changes,filter,getPackageName()+".INTERNAL",null);
    }
    @Override protected void onDestroy(){judging.shutdownNow();worker.execute(()->store.close());worker.shutdown();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("tab",tab);b.putInt("schedule_view",scheduleView);b.putInt("filter",filter);b.putString("inbox_draft",inboxDraft);}

    private void render(){
        ChromePalette chrome=HomeEmbed.palette(this);
        boolean wide=getResources().getConfiguration().screenWidthDp>=ShellEmbed.RAIL_WIDTH_DP;
        if(root!=null)shell.removeView(root);
        root=new FrameLayout(this);root.setBackgroundColor(chrome.background);
        shell.addView(root,0,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout frame=wide?row():column();
        // Baseline alignment would first measure the weighted page with an unbounded height, which a scrolling Compose page rejects.
        frame.setBaselineAligned(false);
        root.addView(frame,new FrameLayout.LayoutParams(-1,-1));
        applySystemBars(chrome,wide);
        View page;
        if(tab==0)page=HomeEmbed.create(this,store.all(),homeActions,settingsActions);
        else if(tab==1)page=ScheduleEmbed.create(this,store.all(),homeActions,scheduleView,filter,(view,f)->{scheduleView=view;filter=f;});
        else if(tab==2)page=InboxEmbed.create(this,inboxDraft,inboxActions);
        else page=SettingsEmbed.create(this,settingsActions,settingsScroll,y->settingsScroll=y);
        View nav=ShellEmbed.navigation(this,tab,wide,index->{if(index!=tab)settingsScroll=0;tab=index;render();});
        if(wide){
            frame.addView(nav,new LinearLayout.LayoutParams(-2,-1));
            frame.addView(page,new LinearLayout.LayoutParams(0,-1,1));
        }else{
            frame.addView(page,new LinearLayout.LayoutParams(-1,0,1));
            frame.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        }
        // Snackbars float above the bottom bar and, on 今天 and 日程, above the add button.
        boolean fab=tab==0||tab==1;
        View feedback=ShellEmbed.feedback(this,(wide?8:88)+(fab?72:0));
        root.addView(feedback,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        // The window is edge to edge (forced from Android 15), so status and navigation bar colors are
        // drawn here: moss behind the status bar, the bar's own color behind the system navigation.
        View statusScrim=new View(this);statusScrim.setBackgroundColor(chrome.shell);
        View navScrim=new View(this);navScrim.setBackgroundColor(wide?chrome.background:chrome.surface);
        root.addView(statusScrim,new FrameLayout.LayoutParams(-1,0,Gravity.TOP));
        root.addView(navScrim,new FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM));
        ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.displayCutout());
            Insets ime=insets.getInsets(WindowInsetsCompat.Type.ime());
            FrameLayout.LayoutParams content=(FrameLayout.LayoutParams)frame.getLayoutParams();
            content.setMargins(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));frame.setLayoutParams(content);
            FrameLayout.LayoutParams top=(FrameLayout.LayoutParams)statusScrim.getLayoutParams();top.height=bars.top;statusScrim.setLayoutParams(top);
            FrameLayout.LayoutParams bottom=(FrameLayout.LayoutParams)navScrim.getLayoutParams();bottom.height=bars.bottom;navScrim.setLayoutParams(bottom);
            FrameLayout.LayoutParams note=(FrameLayout.LayoutParams)feedback.getLayoutParams();note.bottomMargin=Math.max(bars.bottom,ime.bottom);feedback.setLayoutParams(note);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(root);
    }
    private void applySystemBars(ChromePalette chrome,boolean wide){
        // Draw behind the bars on every version; render() paints the moss and bar colors itself.
        WindowCompat.setDecorFitsSystemWindows(getWindow(),false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if(Build.VERSION.SDK_INT>=29)getWindow().setNavigationBarContrastEnforced(false);
        WindowInsetsControllerCompat bars=WindowCompat.getInsetsController(getWindow(),root);
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(!chrome.dark);
    }

    private void showPlan(boolean evening){
        long now=System.currentTimeMillis();
        String summary=DailyPlanner.summary(store.all(),now,evening,WellbeingSettings.gentleOverdue(this))+(evening?WellbeingNotices.eveningLines(this,now):"");
        Runnable checkIn=evening&&WellbeingNotices.offersCheckIn(this)?()->startActivity(WellbeingActivity.checkInIntent(this,true)):null;
        dialogs.plan(evening?"完成复盘与明日计划":"今日任务与优先级",summary,checkIn);
    }

    /** 改到… / 已经交了 / 不做了 for a task past its deadline; "查看详情" opens the usual details. */
    private void overdueDialog(Task t){
        dialogs.overdue(t,new OverdueActions(){
            @Override public void reschedule(RescheduleChoice c){t.dueAt=c.getDueAt();saveWork(()->store.save(t),"已改到"+c.getLabel(),"没能改时间，请重试");}
            @Override public void pickTime(){editTask(t);}
            @Override public void submitted(){saveWork(()->store.setCompleted(t.id,true),"已标成已交","没能更新任务状态，请重试");}
            @Override public void drop(){confirmDelete(t);}
            @Override public void details(){detail(t);}
        });
    }

    private void detail(Task t){
        dialogs.detail(t,new DetailActions(){
            @Override public void edit(){editTask(t);}
            @Override public void delete(){confirmDelete(t);}
            // 先做一小步 (docs/modules/wellbeing.md).
            @Override public void firstStep(){startActivity(WellbeingActivity.firstStepIntent(MainActivity.this,t.id));}
        });
    }
    private void confirmDelete(Task t){
        // BB is the authority for its tasks: a deleted one returns on the next sync, so offer completing it instead.
        boolean bb="BB".equals(t.source)||(t.source!=null&&t.source.startsWith("BB · "));
        dialogs.confirmDelete(bb&&!t.completed,RecurringTasks.SOURCE.equals(t.source),()->saveWork(()->store.delete(t.id),"已删除","没能删除，请重试"),
                ()->saveWork(()->store.setCompleted(t.id,true),"已标为完成","没能更新任务状态，请重试"));
    }

    private void editTask(Task existing){
        Task t=existing==null?new Task():existing;
        dialogs.edit(existing,edit->{
            t.title=edit.title;t.notes=edit.notes;t.dueAt=edit.dueAt;t.priority=edit.priority;if(t.source==null||t.source.isEmpty())t.source="手动记录";
            saveWork(()->store.save(t),"日程已保存","没能保存，请重试");
        });
    }

    /** "记录重复任务", also offered when pasted or shared text repeats; [initial] is the sentence. */
    private void repeating(String initial){dialogs.recurring(initial,RecurringTasks.term(this));}
    private void saveRule(RecurringRule rule){
        saveReporting(()->{java.time.LocalDateTime next=RecurringTasks.add(this,store,rule);
            return next==null?"已记录，但结束日期前没有要做的了":"已记录重复任务，下一次是 "+next.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 EEE HH:mm",Locale.CHINA));},"没能记录重复任务，请重试");
    }

    private void importDialog(String initial,String source){
        Context app=getApplicationContext();
        dialogs.extract(initial,(raw,done)->{
            // Judged with the saved 任务识别方式 like a notification; an AI call can take seconds, so it gets its own thread and saves are not held up.
            judging.execute(()->{TriageResult result;try{result=TriageService.judgePasted(app,raw,source);}catch(Exception e){result=null;}
                TriageResult judged=result;
                // Marked in the preview: the schedule already has the same task at the same time.
                List<Boolean> existing=new ArrayList<>();
                if(judged!=null)for(Task t:judged.getTasks())existing.add(store.findDuplicate(t)!=null);
                runOnUiThread(()->{if(isFinishing()||isDestroyed())return;
                    done.accept(judged==null||judged.getTasks().isEmpty()?ExtractOutcome.none(noTaskMessage(judged)):ExtractOutcome.found(judged.getTasks(),existing));});
            });
        },(raw,found)->saveReporting(()->{int saved=store.importParsedText(found,raw,source).size(),skipped=found.size()-saved;
            return skipped==0?"已保存 "+saved+" 项日程":saved==0?"日程里都已经有了，没有重复保存":"已保存 "+saved+" 项，跳过 "+skipped+" 项重复的";},"没能保存日程，请重试"));
    }
    /** The old hint when the keyword rules found nothing; otherwise the AI or Jev judge's own reason. */
    private static String noTaskMessage(TriageResult r){
        if(r==null)return "识别没有完成，请重试";
        if(r.getDecidedBy()==TriageMode.KEYWORD&&!r.getFallback())return "没有识别到任务，请补充提交、截止或活动安排等信息";
        return "没有识别到任务："+r.getExplanation();
    }
    private void demo(){importDialog("明天18:00前提交高等数学作业。\n后天晚上8点前提交物理实验报告。\n下周一下午3点参加社团筹备会议。","演示示例");}

    private void chooseHour(boolean evening){
        String key=evening?"evening_hour":"morning_hour";
        dialogs.chooseHour(evening,prefs().getInt(key,evening?21:8),hour->{prefs().edit().putInt(key,hour).apply();ReminderScheduler.scheduleDaily(this);render();});
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==12)refreshNotificationAccess();if(r==11&&CalendarBridge.hasPermission(this))saveWork(()->store.refreshIntegrations(),"日历已授权并同步");else render();}

    private void saveWork(Runnable action,String success){saveWork(action,success,"操作未完成，请重试");}
    /** [failure] says which step did not happen, e.g. "没能删除，请重试". */
    private void saveWork(Runnable action,String success,String failure){saveReporting(()->{action.run();return success;},failure);}
    /** Like saveWork, but [action] returns the confirmation, e.g. how many tasks it saved. */
    private void saveReporting(java.util.function.Supplier<String> action,String failure){worker.execute(()->{try{String success=action.get();runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){render();toast(success);}});}catch(Exception e){runOnUiThread(()->{if(!isFinishing())toast(failure);});}});}
    private void open(Intent i){try{startActivity(i);}catch(ActivityNotFoundException e){toast("这台手机没有对应的设置页面");}}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void toast(String text){Feedback.show(text);}
}
