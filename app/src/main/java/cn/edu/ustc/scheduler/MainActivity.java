package cn.edu.ustc.scheduler;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.widget.*;
import cn.edu.ustc.scheduler.feature.home.ChromePalette;
import cn.edu.ustc.scheduler.feature.home.HomeActions;
import cn.edu.ustc.scheduler.feature.home.HomeEmbed;
import cn.edu.ustc.scheduler.feature.inbox.InboxActions;
import cn.edu.ustc.scheduler.feature.inbox.InboxEmbed;
import cn.edu.ustc.scheduler.feature.schedule.ScheduleEmbed;
import cn.edu.ustc.scheduler.feature.settings.SettingsActions;
import cn.edu.ustc.scheduler.feature.settings.SettingsEmbed;
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection;
import cn.edu.ustc.scheduler.feature.update.AppUpdater;
import cn.edu.ustc.scheduler.feature.wellbeing.Overdue;
import cn.edu.ustc.scheduler.feature.wellbeing.RescheduleChoice;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingActivity;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingAlarms;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingNotices;
import cn.edu.ustc.scheduler.feature.wellbeing.WellbeingSettings;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Hosts the four tabs (今天, 日程, 收件箱, 设置) as Compose pages under a View-built bottom bar, and
 * owns the task dialogs, share intents, permission requests and the cloud chat analysis they call.
 */
// ComponentActivity (still an Activity) so the Compose pages can be embedded.
public class MainActivity extends androidx.activity.ComponentActivity {
    // Dialog styling only; the pages take their colors from the design system.
    private static final int INK=0xFF19372E, MUTED=0xFF718078, GREEN=0xFF176B57, LIGHT=0xFFE6EFE5, WHITE=Color.WHITE;
    private LinearLayout root, nav;
    private TaskStore store;
    // tab: 0 今天, 1 日程, 2 收件箱, 3 设置. scheduleView/filter remember the 日程 page's 清单/月历 and filter.
    private int tab=0, scheduleView=0, filter=0;
    private String chatDraft="", analysis="";
    private boolean cloudBusy=false, registered=false;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ExecutorService networkWorker=Executors.newSingleThreadExecutor();
    private ModelClient.Request cloudRequest;
    private long cloudGeneration=0;
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        // The inbox is not rebuilt in the background: it would drop the half-typed text's cursor.
        @Override public void onReceive(Context c,Intent i){ if(tab!=2) render(); }
    };
    private SharedPreferences prefs(){return getSharedPreferences("settings",MODE_PRIVATE);}

    // 今天 and 日程 call back here for the task dialogs.
    private final HomeActions homeActions=new HomeActions(){
        @Override public void add(){new AlertDialog.Builder(MainActivity.this).setTitle("添加").setItems(new String[]{"记录任务","粘贴通知"},(d,n)->{if(n==0)editTask(null);else importDialog("","粘贴通知");}).show();}
        @Override public void paste(){importDialog("","粘贴通知");}
        @Override public void openTask(String id){
            Task t=store.get(id);if(t==null)return;
            // A task past its deadline first asks what to do with it (docs/modules/wellbeing.md).
            if(Overdue.isOverdue(t.dueAt,t.completed,System.currentTimeMillis())&&WellbeingSettings.gentleOverdue(MainActivity.this))overdueDialog(t);else detail(t);
        }
        @Override public void toggleTask(String id,boolean done){saveWork(()->store.setCompleted(id,done),done?"完成一项，做得不错":"已恢复待办");}
        @Override public void setTime(String id){Task t=store.get(id);if(t!=null)editTask(t);}
        @Override public void dismiss(String id){Task t=store.get(id);if(t!=null)confirmDelete(t);}
        @Override public void openAllTasks(){tab=1;scheduleView=0;filter=0;render();}
        @Override public void showPlan(boolean evening){MainActivity.this.showPlan(evening);}
        @Override public void demo(){MainActivity.this.demo();}
    };

    // 收件箱: the paste box and chat analysis.
    private final InboxActions inboxActions=new InboxActions(){
        @Override public void draftChanged(String text){if(!chatDraft.equals(text))cancelCloud();chatDraft=text;}
        @Override public void analyzeLocal(String text){
            chatDraft=text;
            if(text.trim().isEmpty()){toast("先输入需要分析的文字");return;}
            cancelCloud();analysis=ChatAnalyzer.analyze(text);hideKeyboard();render();
        }
        @Override public void analyzeCloud(String text){chatDraft=text;cloudAnalyze();}
        @Override public void copyAnalysis(){((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("沟通参考",analysis));toast("已复制");}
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
        @Override public void openAccessibility(){open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
        @Override public void openAppDetails(){open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));}
        @Override public void openAppNotifications(String packageName){open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName));}
        @Override public void chooseHour(boolean evening){MainActivity.this.chooseHour(evening);}
        @Override public void configureModel(){modelDialog();}
        @Override public void setToggle(String key,boolean value){prefs().edit().putBoolean(key,value).apply();if("cloud_enabled".equals(key))cancelCloud();}
        @Override public void demo(){MainActivity.this.demo();}
        @Override public void cleanupDemo(){
            new AlertDialog.Builder(MainActivity.this).setTitle("清理演示数据？").setMessage("只移除内置示例和调试通知产生的日程。").setNegativeButton("取消",null).setPositiveButton("清理",(d,w)->saveWork(()->{for(Task t:store.all())if("演示示例".equals(t.source)||"自动测试".equals(t.source)||t.source.startsWith("调试通知（模拟消息）"))store.delete(t.id,false);},"演示数据已清理")).show();
        }
    };

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        store=new TaskStore(this);
        // Reopening after a user force-stop must recreate alarms from persisted tasks.
        worker.execute(()->store.rescheduleReminders());
        if(state!=null){tab=state.getInt("tab");scheduleView=state.getInt("schedule_view");filter=state.getInt("filter");chatDraft=state.getString("chat","");analysis=state.getString("analysis","");}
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
            final String text=shared.toString();
            new AlertDialog.Builder(this).setTitle("接收分享的文字").setItems(new String[]{"提取日程与截止日期","分析这段沟通"},(d,n)->{
                if(n==0)importDialog(text,"分享文字"); else {chatDraft=text;tab=2;analysis="";render();}
            }).show();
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
            f.addAction(ChatAssistantService.STATUS_CHANGED);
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
    @Override protected void onDestroy(){cancelCloud();networkWorker.shutdownNow();worker.execute(()->store.close());worker.shutdown();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("tab",tab);b.putInt("schedule_view",scheduleView);b.putInt("filter",filter);b.putString("chat",chatDraft);b.putString("analysis",analysis);}

    private void render(){
        ChromePalette chrome=HomeEmbed.palette(this);
        root=column();root.setBackgroundColor(chrome.background);root.setFitsSystemWindows(true);
        setContentView(root);
        applySystemBars(chrome);
        View page;
        if(tab==0)page=HomeEmbed.create(this,store.all(),homeActions,settingsActions);
        else if(tab==1)page=ScheduleEmbed.create(this,store.all(),homeActions,scheduleView,filter,(view,f)->{scheduleView=view;filter=f;});
        else if(tab==2)page=InboxEmbed.create(this,chatDraft,analysis,cloudBusy,inboxActions);
        else page=SettingsEmbed.create(this,settingsActions);
        root.addView(page,new LinearLayout.LayoutParams(-1,0,1));
        View line=new View(this);line.setBackgroundColor(chrome.separator);root.addView(line,new LinearLayout.LayoutParams(-1,Math.max(1,dp(0.5f))));
        nav=row();nav.setPadding(dp(10),dp(6),dp(10),dp(8));nav.setBackgroundColor(chrome.surface);
        // The device UI checks find tabs by these descriptions; keep them when changing the bar.
        String[] titles={"今天","日程","收件箱","设置"};
        int[] icons={R.drawable.ic_tab_today,R.drawable.ic_tab_schedule,R.drawable.ic_tab_inbox,R.drawable.ic_tab_settings};
        for(int n=0;n<4;n++){
            final int index=n;LinearLayout item=column();item.setGravity(Gravity.CENTER);item.setPadding(0,dp(5),0,dp(5));
            int color=tab==n?chrome.accent:chrome.secondaryLabel;
            ImageView icon=new ImageView(this);icon.setImageResource(icons[n]);icon.setImageTintList(ColorStateList.valueOf(color));
            item.addView(icon,new LinearLayout.LayoutParams(dp(24),dp(24)));
            TextView caption=label(titles[n],11,color,tab==n);caption.setGravity(Gravity.CENTER);caption.setPadding(0,dp(2),0,0);item.addView(caption);
            item.setContentDescription(titles[n]);item.setOnClickListener(v->{tab=index;render();});
            nav.addView(item,new LinearLayout.LayoutParams(0,dp(56),1));
        }
        root.addView(nav);
    }
    private void applySystemBars(ChromePalette chrome){
        getWindow().setStatusBarColor(chrome.background);
        getWindow().setNavigationBarColor(chrome.surface);
        WindowInsetsControllerCompat bars=WindowCompat.getInsetsController(getWindow(),root);
        bars.setAppearanceLightStatusBars(!chrome.dark);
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
            if(n<base){RescheduleChoice c=choices.get(n);t.dueAt=c.getDueAt();saveWork(()->store.save(t),"已改到"+c.getLabel());}
            else if(n==base)editTask(t);
            else if(n==base+1)saveWork(()->store.setCompleted(t.id,true),"已标成已交");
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
            extra.addView(link("先做一小步 ›",v->{if(shown[0]!=null)shown[0].dismiss();startActivity(WellbeingActivity.firstStepIntent(this,t.id));}));
            b.setView(extra);
        }
        shown[0]=b.show();
    }
    private void confirmDelete(Task t){
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("删除这项日程？").setNegativeButton("保留",null).setPositiveButton("删除",(x,y)->saveWork(()->store.delete(t.id),"已删除"));
        // BB is the authority for its tasks: a deleted one returns on the next sync, so offer completing it instead.
        boolean bb="BB".equals(t.source)||(t.source!=null&&t.source.startsWith("BB · "));
        if(bb&&!t.completed)b.setMessage("这是 BB 上的作业，删除后下次同步还会加回来。不想再提醒可以标为完成。").setNeutralButton("标为完成",(x,y)->saveWork(()->store.setCompleted(t.id,true),"已标为完成"));
        else b.setMessage("同时移除蜗壳创建的日历事件和提醒。");
        b.show();
    }

    private void editTask(Task existing){
        Task t=existing==null?new Task():existing;
        LinearLayout content=dialogColumn();EditText title=input("要完成什么？",t.title,false);content.addView(title);
        final long[] due={t.dueAt};TextView date=button(due[0]==0?"选择截止日期与时间":format(due[0]),false,null);gap(content,14);content.addView(date,new LinearLayout.LayoutParams(-1,dp(48)));
        date.setOnClickListener(v->{Calendar cal=Calendar.getInstance();if(due[0]>0)cal.setTimeInMillis(due[0]);else cal.add(Calendar.DAY_OF_MONTH,1);
            new DatePickerDialog(this,(a,y,m,day)->new TimePickerDialog(this,(b,h,min)->{Calendar selected=Calendar.getInstance();selected.set(y,m,day,h,min,0);selected.set(Calendar.MILLISECOND,0);due[0]=selected.getTimeInMillis();date.setText(format(due[0]));},due[0]>0?cal.get(Calendar.HOUR_OF_DAY):18,due[0]>0?cal.get(Calendar.MINUTE):0,true).show(),cal.get(Calendar.YEAR),cal.get(Calendar.MONTH),cal.get(Calendar.DAY_OF_MONTH)).show();});
        TextView clear=link("暂不设置截止时间",v->{due[0]=0;date.setText("选择截止日期与时间");});content.addView(clear);gap(content,8);
        content.addView(label("优先级",12,MUTED,false));Spinner priority=new Spinner(this);priority.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"高 · 优先处理","中 · 按时完成","低 · 从容安排"}));priority.setSelection(Math.max(0,Math.min(2,t.priority-1)));content.addView(priority);
        EditText notes=input("补充说明（可选）",t.notes,true);content.addView(notes);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing==null?"记录一件重要的事":"编辑日程").setView(content).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(x->dialog.getButton(-1).setOnClickListener(v->{if(title.getText().toString().trim().isEmpty()){title.setError("请填写任务名称");return;}
            t.title=title.getText().toString().trim();t.notes=notes.getText().toString().trim();t.dueAt=due[0];t.priority=priority.getSelectedItemPosition()+1;if(t.source==null||t.source.isEmpty())t.source="手动记录";
            dialog.dismiss();saveWork(()->store.save(t),"日程已保存");}));dialog.show();
    }

    private void importDialog(String initial,String source){
        LinearLayout c=dialogColumn();c.addView(label("粘贴群通知、作业要求或活动安排。先预览，再保存。",13,MUTED,false));gap(c,10);
        EditText text=input("例如：明天下午3点前提交实验报告",initial,true);text.setMinLines(4);c.addView(text);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("从文字提取日程").setView(c).setNegativeButton("取消",null).setPositiveButton("提取并预览",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String raw=text.getText().toString().trim();if(raw.isEmpty()){text.setError("先输入一段文字");return;}
            List<Task> found=RuleParser.extract(raw,source,System.currentTimeMillis());
            if(found.isEmpty()){text.setError("没有识别到任务，请补充提交、截止或活动安排等信息");return;}
            StringBuilder preview=new StringBuilder();for(Task t:found){preview.append("• ").append(t.title).append("\n").append(t.dueAt==0?"待确认截止时间":format(t.dueAt)).append("\n");if(t.notes!=null&&!t.notes.isEmpty())preview.append(t.notes).append("\n");preview.append("\n");}
            new AlertDialog.Builder(this).setTitle("识别到 "+found.size()+" 项日程").setMessage(preview.toString()).setNegativeButton("返回修改",null).setPositiveButton("保存日程",(a,b)->{d.dismiss();saveWork(()->store.importText(raw,source),"已保存，重复内容会自动合并");}).show();
        }));d.show();
    }
    private void demo(){importDialog("明天18:00前提交高等数学作业。\n后天晚上8点前提交物理实验报告。\n下周一下午3点参加社团筹备会议。","演示示例");}

    private void cloudAnalyze(){
        if(cloudBusy)return;
        if(chatDraft.trim().isEmpty()){toast("先输入需要分析的文字");return;}
        if(!prefs().getBoolean("cloud_enabled",false)){toast("先在设置中配置并开启云模型");return;}
        cloudBusy=true;final String text=chatDraft;final long generation=++cloudGeneration;
        final ModelClient.Request request=new ModelClient.Request(getApplicationContext(),text);cloudRequest=request;
        hideKeyboard();render();networkWorker.execute(()->{
            String result;try{result=request.execute();}catch(Exception e){result="云分析未完成："+e.getMessage()+"\n\n你仍可以使用本地分析。";}
            final String finalResult=result;runOnUiThread(()->{if(isFinishing()||isDestroyed()||generation!=cloudGeneration)return;cloudBusy=false;cloudRequest=null;analysis=finalResult;render();});
        });
    }
    private void cancelCloud(){cloudGeneration++;if(cloudRequest!=null)cloudRequest.cancel();cloudRequest=null;cloudBusy=false;}

    private void chooseHour(boolean evening){
        String[] hours=new String[24];for(int h=0;h<24;h++)hours[h]=String.format(Locale.CHINA,"%02d:00",h);
        String key=evening?"evening_hour":"morning_hour";
        new AlertDialog.Builder(this).setTitle(evening?"晚间复盘时间":"早间计划时间").setSingleChoiceItems(hours,prefs().getInt(key,evening?21:8),(d,n)->{prefs().edit().putInt(key,n).apply();ReminderScheduler.scheduleDaily(this);d.dismiss();render();}).setNegativeButton("取消",null).show();
    }
    private void modelDialog(){
        LinearLayout c=dialogColumn();c.addView(label("兼容 Chat Completions 的 HTTPS 接口。密钥只存放在此应用的私有存储中，不写入日志。",12,MUTED,false));
        EditText endpoint=input("接口地址，例如 https://api.deepseek.com",prefs().getString("model_endpoint",""),false);endpoint.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);c.addView(endpoint);
        EditText name=input("模型名称（按服务商文档填写）",prefs().getString("model_name",""),false);c.addView(name);
        EditText key=input("API 密钥",prefs().getString("model_key",""),false);key.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);key.setTransformationMethod(PasswordTransformationMethod.getInstance());c.addView(key);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("模型服务配置").setView(c).setNegativeButton("取消",null).setNeutralButton("清除配置",(a,b)->{cancelCloud();prefs().edit().remove("model_endpoint").remove("model_name").remove("model_key").putBoolean("cloud_enabled",false).putBoolean("cloud_live_enabled",false).apply();render();}).setPositiveButton("保存",null).create();
        d.setOnShowListener(x->d.getButton(-1).setOnClickListener(v->{String url=endpoint.getText().toString().trim();if(!url.startsWith("https://")||Uri.parse(url).getHost()==null){endpoint.setError("请填写有效的 HTTPS 地址");return;}if(name.getText().toString().trim().isEmpty()){name.setError("请填写模型名称");return;}
            cancelCloud();prefs().edit().putString("model_endpoint",url).putString("model_name",name.getText().toString().trim()).putString("model_key",key.getText().toString().trim()).apply();d.dismiss();render();toast("配置已保存；开启云分析后可主动使用");}));d.show();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==12)refreshNotificationAccess();if(r==11&&CalendarBridge.hasPermission(this))saveWork(()->store.refreshIntegrations(),"日历已授权并同步");else render();}

    private void saveWork(Runnable action,String success){worker.execute(()->{try{action.run();runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){render();toast(success);}});}catch(Exception e){runOnUiThread(()->{if(!isFinishing())toast("操作未完成，请重试");});}});}
    private void open(Intent i){try{startActivity(i);}catch(ActivityNotFoundException e){toast("这台手机没有对应的设置页面");}}
    private void hideKeyboard(){View v=getCurrentFocus();if(v!=null)((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(),0);}
    private String format(long time){return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA));}
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView label(String t,int size,int color,boolean bold){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setFontFeatureSettings("kern");v.setLineSpacing(dp(3),1);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout dialogColumn(){LinearLayout c=column();c.setPadding(dp(22),dp(10),dp(22),dp(8));return c;}
    private TextView button(String t,boolean primary,View.OnClickListener listener){TextView b=label(t,14,primary?WHITE:GREEN,true);b.setGravity(Gravity.CENTER);b.setPadding(dp(8),dp(8),dp(8),dp(8));b.setBackground(shape(primary?GREEN:LIGHT,13));b.setMinHeight(dp(44));b.setOnClickListener(listener);return b;}
    private TextView link(String text,View.OnClickListener click){TextView v=label(text,13,GREEN,true);v.setPadding(0,dp(11),0,dp(11));v.setOnClickListener(click);return v;}
    private EditText input(String hint,String value,boolean multi){EditText e=new EditText(this);e.setTextSize(15);e.setTextColor(INK);e.setHintTextColor(MUTED);e.setHint(hint);e.setText(value==null?"":value);e.setGravity(Gravity.TOP|Gravity.START);e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(multi?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE:android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));if(!multi)e.setSingleLine(true);return e;}
    private void gap(LinearLayout p,int height){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
}
