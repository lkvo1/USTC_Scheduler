package cn.edu.ustc.scheduler;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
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
import cn.edu.ustc.scheduler.feature.settings.SettingsActions;
import cn.edu.ustc.scheduler.feature.settings.SettingsEmbed;
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection;
import cn.edu.ustc.scheduler.feature.shell.ShellEmbed;
import cn.edu.ustc.scheduler.ui.components.Feedback;
import cn.edu.ustc.scheduler.feature.triage.TriageService;
import cn.edu.ustc.scheduler.triage.TriageMode;
import cn.edu.ustc.scheduler.triage.TriageResult;
import cn.edu.ustc.scheduler.feature.update.AppUpdater;
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingCopy;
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
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Hosts the four tabs (今天, 日程, 收件箱, 设置) as Compose pages beside the Material navigation
 * (bottom bar on phones, rail from 600dp), and owns the task dialogs, share intents and permission
 * requests they call. Confirmations go to [Feedback] snackbars.
 */
// ComponentActivity (still an Activity) so the Compose pages can be embedded.
public class MainActivity extends androidx.activity.ComponentActivity {
    private FrameLayout root;
    private TaskStore store;
    // tab: 0 今天, 1 日程, 2 收件箱, 3 设置. scheduleView/filter remember the 日程 page's 清单/月历 and filter.
    private int tab=0, scheduleView=0, filter=0;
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

    // 设置, and the home page's setup card: system settings, permission requests and the old dialogs.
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
        @Override public void chooseHour(boolean evening){MainActivity.this.chooseHour(evening);}
        @Override public void setToggle(String key,boolean value){prefs().edit().putBoolean(key,value).apply();}
        @Override public void demo(){MainActivity.this.demo();}
        @Override public void cleanupDemo(){
            destructive(new AlertDialog.Builder(MainActivity.this).setTitle("清理演示数据？").setMessage("只移除内置示例和调试通知产生的日程。").setNegativeButton("取消",null).setPositiveButton("清理",(d,w)->saveWork(()->{for(Task t:store.all())if("演示示例".equals(t.source)||"自动测试".equals(t.source)||t.source.startsWith("调试通知（模拟消息）"))store.delete(t.id,false);},"演示数据已清理","没能清理演示数据，请重试")).show());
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
        ListenerConnection.ensure(this);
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
        root=new FrameLayout(this);root.setBackgroundColor(chrome.background);
        setContentView(root);
        LinearLayout frame=wide?row():column();
        // Baseline alignment would first measure the weighted page with an unbounded height, which a scrolling Compose page rejects.
        frame.setBaselineAligned(false);
        root.addView(frame,new FrameLayout.LayoutParams(-1,-1));
        applySystemBars(chrome,wide);
        View page;
        if(tab==0)page=HomeEmbed.create(this,store.all(),homeActions,settingsActions);
        else if(tab==1)page=ScheduleEmbed.create(this,store.all(),homeActions,scheduleView,filter,(view,f)->{scheduleView=view;filter=f;});
        else if(tab==2)page=InboxEmbed.create(this,inboxDraft,inboxActions);
        else page=SettingsEmbed.create(this,settingsActions);
        View nav=ShellEmbed.navigation(this,tab,wide,index->{tab=index;render();});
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
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle(evening?"完成复盘与明日计划":"今日任务与优先级")
                .setMessage(DailyPlanner.summary(store.all(),now,evening,WellbeingSettings.gentleOverdue(this))+(evening?WellbeingNotices.eveningLines(this,now):""))
                .setPositiveButton("知道了",null);
        if(evening&&WellbeingNotices.offersCheckIn(this))b.setNeutralButton("记一下今天",(d,w)->startActivity(WellbeingActivity.checkInIntent(this,true)));
        b.show();
    }

    /** 改到… / 已经交了 / 不做了 for a task past its deadline; "查看详情" opens the usual dialog. */
    private void overdueDialog(Task t){
        final List<RescheduleChoice> choices=Overdue.choices(t.dueAt,System.currentTimeMillis());
        List<String> items=new ArrayList<>();
        for(RescheduleChoice c:choices)items.add("改到"+c.getLabel());
        items.add("改到别的时间…");items.add("已经交了");items.add("不做了");items.add("查看详情");
        final int base=choices.size();
        new AlertDialog.Builder(this).setTitle(t.title+" · "+Overdue.label(t.dueAt,System.currentTimeMillis())).setItems(items.toArray(new String[0]),(d,n)->{
            if(n<base){RescheduleChoice c=choices.get(n);t.dueAt=c.getDueAt();saveWork(()->store.save(t),"已改到"+c.getLabel(),"没能改时间，请重试");}
            else if(n==base)editTask(t);
            else if(n==base+1)saveWork(()->store.setCompleted(t.id,true),"已标成已交","没能更新任务状态，请重试");
            else if(n==base+2)confirmDelete(t);
            else detail(t);
        }).setNegativeButton("取消",null).show();
    }

    private void detail(Task t){
        String text="来源："+t.source+"\n截止："+(t.dueAt==0?"待确认":format(t.dueAt))+"\n日历："+(t.calendarEventId>0?"已同步系统日历":"尚未同步")+
                (t.notes==null||t.notes.isEmpty()?"":"\n\n"+t.notes)+(t.originalText==null||t.originalText.isEmpty()?"":"\n\n原始文字\n"+t.originalText);
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle(t.title).setMessage(text).setPositiveButton("编辑",(d,w)->editTask(t)).setNeutralButton("删除",(d,w)->confirmDelete(t)).setNegativeButton("关闭",null);
        // 先做一小步 (docs/modules/wellbeing.md): a link under the text, so the three buttons the UI checks tap stay as they are.
        final AlertDialog[] shown=new AlertDialog[1];
        if(!t.completed){
            LinearLayout extra=dialogColumn();
            extra.addView(link(WellbeingCopy.FIRST_STEP_LINK,true,v->{if(shown[0]!=null)shown[0].dismiss();startActivity(WellbeingActivity.firstStepIntent(this,t.id));}));
            b.setView(extra);
        }
        shown[0]=b.show();
    }
    private void confirmDelete(Task t){
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("删除这项日程？").setNegativeButton("保留",null).setPositiveButton("删除",(x,y)->saveWork(()->store.delete(t.id),"已删除","没能删除，请重试"));
        // BB is the authority for its tasks: a deleted one returns on the next sync, so offer completing it instead.
        boolean bb="BB".equals(t.source)||(t.source!=null&&t.source.startsWith("BB · "));
        if(bb&&!t.completed)b.setMessage("这是 BB 上的作业，删除后下次同步还会加回来。不想再提醒可以标为完成。").setNeutralButton("标为完成",(x,y)->saveWork(()->store.setCompleted(t.id,true),"已标为完成","没能更新任务状态，请重试"));
        else b.setMessage("同时移除蜗壳创建的日历事件和提醒。");
        destructive(b.show());
    }

    private void editTask(Task existing){
        Task t=existing==null?new Task():existing;
        LinearLayout content=dialogColumn();EditText title=input("要完成什么？",t.title,false);content.addView(title);
        final long[] due={t.dueAt};TextView date=button(due[0]==0?"选择截止日期与时间":format(due[0]),null);gap(content,14);content.addView(date,new LinearLayout.LayoutParams(-1,dp(48)));
        date.setOnClickListener(v->{Calendar cal=Calendar.getInstance();if(due[0]>0)cal.setTimeInMillis(due[0]);else cal.add(Calendar.DAY_OF_MONTH,1);
            new DatePickerDialog(this,(a,y,m,day)->new TimePickerDialog(this,(b,h,min)->{Calendar selected=Calendar.getInstance();selected.set(y,m,day,h,min,0);selected.set(Calendar.MILLISECOND,0);due[0]=selected.getTimeInMillis();date.setText(format(due[0]));},due[0]>0?cal.get(Calendar.HOUR_OF_DAY):18,due[0]>0?cal.get(Calendar.MINUTE):0,true).show(),cal.get(Calendar.YEAR),cal.get(Calendar.MONTH),cal.get(Calendar.DAY_OF_MONTH)).show();});
        TextView clear=link("暂不设置截止时间",false,v->{due[0]=0;date.setText("选择截止日期与时间");});content.addView(clear);gap(content,8);
        content.addView(label("优先级",13,palette().secondaryLabel,false));Spinner priority=new Spinner(this);priority.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"高 · 优先处理","中 · 按时完成","低 · 从容安排"}));priority.setSelection(Math.max(0,Math.min(2,t.priority-1)));content.addView(priority);
        EditText notes=input("补充说明（可选）",t.notes,true);content.addView(notes);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing==null?"记录一件重要的事":"编辑日程").setView(content).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(x->dialog.getButton(-1).setOnClickListener(v->{if(title.getText().toString().trim().isEmpty()){title.setError("请填写任务名称");return;}
            t.title=title.getText().toString().trim();t.notes=notes.getText().toString().trim();t.dueAt=due[0];t.priority=priority.getSelectedItemPosition()+1;if(t.source==null||t.source.isEmpty())t.source="手动记录";
            dialog.dismiss();saveWork(()->store.save(t),"日程已保存","没能保存，请重试");}));dialog.show();
    }

    private void importDialog(String initial,String source){
        LinearLayout c=dialogColumn();c.addView(label("粘贴群通知、作业要求或活动安排。先预览，再保存。",13,palette().secondaryLabel,false));gap(c,10);
        EditText text=input("例如：明天下午3点前提交实验报告",initial,true);text.setMinLines(4);c.addView(text);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("从文字提取日程").setView(c).setNegativeButton("取消",null).setPositiveButton("提取并预览",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String raw=text.getText().toString().trim();if(raw.isEmpty()){text.setError("先输入一段文字");return;}
            // Judged with the saved 任务识别方式 like a notification; an AI call can take seconds, so it gets its own thread and saves are not held up.
            Button extract=d.getButton(-1);extract.setEnabled(false);extract.setText("正在识别…");
            Context app=getApplicationContext();
            judging.execute(()->{TriageResult result;try{result=TriageService.judgePasted(app,raw,source);}catch(Exception e){result=null;}
                TriageResult judged=result;
                runOnUiThread(()->{if(isFinishing()||isDestroyed()||!d.isShowing())return;
                    extract.setEnabled(true);extract.setText("提取并预览");
                    if(judged==null||judged.getTasks().isEmpty()){text.setError(noTaskMessage(judged));return;}
                    List<Task> found=judged.getTasks();
                    StringBuilder preview=new StringBuilder();for(Task t:found){preview.append("• ").append(t.title).append("\n").append(t.dueAt==0?"待确认截止时间":format(t.dueAt)).append("\n");if(t.notes!=null&&!t.notes.isEmpty())preview.append(t.notes).append("\n");preview.append("\n");}
                    new AlertDialog.Builder(this).setTitle("识别到 "+found.size()+" 项日程").setMessage(preview.toString()).setNegativeButton("返回修改",null).setPositiveButton("保存日程",(a,b)->{d.dismiss();saveWork(()->store.importParsedText(found,raw,source),"已保存，重复内容会自动合并","没能保存日程，请重试");}).show();
                });
            });
        }));d.show();
    }
    /** The old hint when the keyword rules found nothing; otherwise the AI or Jev judge's own reason. */
    private static String noTaskMessage(TriageResult r){
        if(r==null)return "识别没有完成，请重试";
        if(r.getDecidedBy()==TriageMode.KEYWORD&&!r.getFallback())return "没有识别到任务，请补充提交、截止或活动安排等信息";
        return "没有识别到任务："+r.getExplanation();
    }
    private void demo(){importDialog("明天18:00前提交高等数学作业。\n后天晚上8点前提交物理实验报告。\n下周一下午3点参加社团筹备会议。","演示示例");}

    private void chooseHour(boolean evening){
        String[] hours=new String[24];for(int h=0;h<24;h++)hours[h]=String.format(Locale.CHINA,"%02d:00",h);
        String key=evening?"evening_hour":"morning_hour";
        new AlertDialog.Builder(this).setTitle(evening?"晚间复盘时间":"早间计划时间").setSingleChoiceItems(hours,prefs().getInt(key,evening?21:8),(d,n)->{prefs().edit().putInt(key,n).apply();ReminderScheduler.scheduleDaily(this);d.dismiss();render();}).setNegativeButton("取消",null).show();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==12)refreshNotificationAccess();if(r==11&&CalendarBridge.hasPermission(this))saveWork(()->store.refreshIntegrations(),"日历已授权并同步");else render();}

    private void saveWork(Runnable action,String success){saveWork(action,success,"操作未完成，请重试");}
    /** [failure] says which step did not happen, e.g. "没能删除，请重试". */
    private void saveWork(Runnable action,String success,String failure){worker.execute(()->{try{action.run();runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){render();toast(success);}});}catch(Exception e){runOnUiThread(()->{if(!isFinishing())toast(failure);});}});}
    private void open(Intent i){try{startActivity(i);}catch(ActivityNotFoundException e){toast("这台手机没有对应的设置页面");}}
    private String format(long time){return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA));}
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView label(String t,int size,int color,boolean bold){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setFontFeatureSettings("kern");v.setLineSpacing(dp(3),1);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    // Dialog content takes the design system's colors, so it follows dark mode like the dialog itself.
    private ChromePalette palette(){return HomeEmbed.palette(this);}
    private LinearLayout dialogColumn(){LinearLayout c=column();c.setPadding(dp(24),dp(8),dp(24),dp(8));return c;}
    /** A gray field-like button with accent text, as CompactButton draws it in Compose. */
    private TextView button(String t,View.OnClickListener listener){ChromePalette p=palette();TextView b=label(t,15,p.accent,false);b.setGravity(Gravity.CENTER);b.setPadding(dp(12),dp(8),dp(12),dp(8));b.setBackground(shape(p.fill,10));b.setMinHeight(dp(48));b.setOnClickListener(listener);return b;}
    /** Accent text action; [chevron] adds the drawn arrow for links that open another page. */
    private TextView link(String text,boolean chevron,View.OnClickListener click){
        int accent=palette().accent;TextView v=label(text,13,accent,true);v.setPadding(0,dp(12),0,dp(12));v.setOnClickListener(click);
        if(chevron){Drawable arrow=getDrawable(cn.edu.ustc.scheduler.designsystem.R.drawable.ustc_ic_chevron_right);
            if(arrow!=null){arrow=arrow.mutate();arrow.setTint(accent);arrow.setBounds(0,0,dp(14),dp(14));v.setCompoundDrawablesRelative(null,null,arrow,null);v.setCompoundDrawablePadding(dp(2));}}
        return v;
    }
    private EditText input(String hint,String value,boolean multi){ChromePalette p=palette();EditText e=new EditText(this);e.setTextSize(15);e.setTextColor(p.label);e.setHintTextColor(p.secondaryLabel);e.setHint(hint);e.setText(value==null?"":value);e.setGravity(Gravity.TOP|Gravity.START);e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(multi?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE:android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));if(!multi)e.setSingleLine(true);return e;}
    /** Paints a shown dialog's confirm button red when it deletes something, as the Compose dialogs do. */
    private void destructive(AlertDialog d){Button confirm=d.getButton(DialogInterface.BUTTON_POSITIVE);if(confirm!=null)confirm.setTextColor(palette().urgent);}
    private void gap(LinearLayout p,int height){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
    private void toast(String text){Feedback.show(text);}
}
