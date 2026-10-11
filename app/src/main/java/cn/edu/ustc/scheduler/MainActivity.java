package cn.edu.ustc.scheduler;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.widget.*;
import cn.edu.ustc.scheduler.feature.campus.CampusAccountActivity;
import cn.edu.ustc.scheduler.feature.campus.CampusCalendarEmbed;
import cn.edu.ustc.scheduler.feature.campus.CampusRepository;
import cn.edu.ustc.scheduler.feature.campus.TodayScheduleEmbed;
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistActivity;
import cn.edu.ustc.scheduler.feature.listen.ListenApps;
import cn.edu.ustc.scheduler.feature.listen.ListenAppsActivity;
import cn.edu.ustc.scheduler.feature.triage.TriageService;
import cn.edu.ustc.scheduler.feature.triage.TriageSettingsActivity;
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** The complete phone UI; offline work never depends on a connected computer. */
// ComponentActivity (still an Activity) so Compose views such as the campus calendar can be embedded.
public class MainActivity extends androidx.activity.ComponentActivity {
    private static final int BG=0xFFF5F6F1, INK=0xFF19372E, MUTED=0xFF718078,
            GREEN=0xFF176B57, LIGHT=0xFFE6EFE5, ORANGE=0xFFAF563B, WHITE=Color.WHITE;
    private LinearLayout root, body, nav;
    private TaskStore store;
    private int tab=0, filter=0;
    private String chatDraft="", analysis="";
    private boolean cloudBusy=false, registered=false;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ExecutorService networkWorker=Executors.newSingleThreadExecutor();
    private ModelClient.Request cloudRequest;
    private long cloudGeneration=0;
    private TextView mainCloudButton;
    private final Handler ticker=new Handler(Looper.getMainLooper());
    private final List<CountdownLabel> countdownLabels=new ArrayList<>();
    private final Runnable updateCountdowns=new Runnable(){public void run(){
        for(CountdownLabel item:countdownLabels){item.view.setText(item.task.completed?"已完成":countdown(item.task.dueAt));item.view.setTextColor(item.task.dueAt>0&&item.task.dueAt<System.currentTimeMillis()?ORANGE:GREEN);}
        ticker.postDelayed(this,30000);
    }};
    private static class CountdownLabel{final TextView view;final Task task;CountdownLabel(TextView v,Task t){view=v;task=t;}}
    private final BroadcastReceiver changes=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){ if(tab!=2) render(); }
    };
    private SharedPreferences prefs(){return getSharedPreferences("settings",MODE_PRIVATE);}

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        store=new TaskStore(this);
        // Reopening after a user force-stop must recreate alarms from persisted tasks.
        worker.execute(()->store.rescheduleReminders());
        if(state!=null){tab=state.getInt("tab");chatDraft=state.getString("chat","");analysis=state.getString("analysis","");}
        ReminderScheduler.scheduleDaily(this);
        render();
        handleShare(getIntent());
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
        if(taskId!=null){i.removeExtra("task_id");Task task=store.get(taskId);if(task!=null){tab=1;render();detail(task);}}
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
        if(tab!=2)render();
        boolean calendarGranted=CalendarBridge.hasPermission(this);
        boolean previouslyGranted=prefs().getBoolean("calendar_access_last_seen",false);
        prefs().edit().putBoolean("calendar_access_last_seen",calendarGranted).apply();
        if(calendarGranted&&!previouslyGranted)worker.execute(()->store.refreshIntegrations());
        refreshNotificationAccess();
        ticker.removeCallbacks(updateCountdowns);ticker.postDelayed(updateCountdowns,30000);
    }
    private void refreshNotificationAccess(){
        boolean allowed=ReminderReceiver.canNotify(this);
        boolean previouslyAllowed=prefs().getBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN,allowed);
        prefs().edit().putBoolean(ReminderReceiver.NOTIFICATION_ACCESS_LAST_SEEN,allowed).apply();
        if(allowed&&!previouslyAllowed)worker.execute(()->store.rescheduleReminders());
    }
    @Override protected void onPause(){super.onPause();ticker.removeCallbacks(updateCountdowns);if(registered){unregisterReceiver(changes);registered=false;}}
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerLegacyChanges(IntentFilter filter){
        // Only called below API 33. A signature permission protects the legacy receiver.
        registerReceiver(changes,filter,getPackageName()+".INTERNAL",null);
    }
    @Override protected void onDestroy(){cancelCloud();networkWorker.shutdownNow();worker.execute(()->store.close());worker.shutdown();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("tab",tab);b.putString("chat",chatDraft);b.putString("analysis",analysis);}

    private void render(){
        countdownLabels.clear();
        root=column();root.setBackgroundColor(BG);root.setFitsSystemWindows(true);
        setContentView(root);
        LinearLayout header=row();header.setPadding(dp(22),dp(18),dp(22),dp(13));
        LinearLayout mark=column();
        TextView brand=label("蜗壳日程",23,INK,true);mark.addView(brand);
        mark.addView(label("USTC SCHEDULER",9,MUTED,true));
        header.addView(mark,new LinearLayout.LayoutParams(0,-2,1));
        TextView mode=label("●  本地优先",11,GREEN,true);mode.setPadding(dp(10),dp(7),dp(10),dp(7));mode.setBackground(shape(LIGHT,20));header.addView(mode);
        root.addView(header);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        body=column();body.setPadding(dp(20),dp(3),dp(20),dp(26));scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        nav=row();nav.setPadding(dp(10),dp(8),dp(10),dp(9));nav.setBackgroundColor(WHITE);
        String[] titles={"今天","日程","沟通","设置"};String[] icons={"◷","▤","◇","☷"};
        for(int n=0;n<4;n++){
            final int index=n;LinearLayout item=column();item.setGravity(Gravity.CENTER);item.setPadding(0,dp(7),0,dp(7));
            item.setBackground(shape(tab==n?LIGHT:WHITE,14));
            TextView icon=label(icons[n],21,tab==n?GREEN:MUTED,true);icon.setGravity(Gravity.CENTER);item.addView(icon);
            TextView caption=label(titles[n],11,tab==n?GREEN:MUTED,tab==n);caption.setGravity(Gravity.CENTER);item.addView(caption);
            item.setContentDescription(titles[n]);item.setOnClickListener(v->{tab=index;render();});
            nav.addView(item,new LinearLayout.LayoutParams(0,dp(60),1));
        }
        root.addView(nav);
        if(tab==0)today();else if(tab==1)tasks();else if(tab==2)chat();else settings();
    }

    private void today(){
        List<Task> all=store.all();long now=System.currentTimeMillis();List<Task> pending=DailyPlanner.sorted(all,now);
        String week=CampusRepository.weekLabel(this);
        body.addView(label(LocalDate.now().format(DateTimeFormatter.ofPattern("M月d日 · EEEE",Locale.CHINA))+(week.isEmpty()?"":" · "+week),12,MUTED,false));gap(body,12);
        LinearLayout hero=card(GREEN);hero.addView(label("把今天，安排明白。",26,WHITE,true));gap(hero,9);
        hero.addView(label("让群里的消息，变成有序的每一天。",12,0xFFD5E8DF,false));gap(hero,22);
        LinearLayout metrics=row();int urgent=0;for(Task t:pending)if(t.dueAt>0&&t.dueAt-now<=86400000L)urgent++;
        metrics.addView(metric(Integer.toString(pending.size()),"待办任务"),new LinearLayout.LayoutParams(0,-2,1));
        metrics.addView(metric(Integer.toString(urgent),"一天内到期 / 已逾期"),new LinearLayout.LayoutParams(0,-2,1));hero.addView(metrics);body.addView(hero);gap(body,14);
        LinearLayout actions=row();actions.addView(button("＋  记录任务",true,v->editTask(null)),new LinearLayout.LayoutParams(0,dp(48),1));space(actions,10);
        actions.addView(button("粘贴通知",false,v->importDialog("","粘贴通知")),new LinearLayout.LayoutParams(0,dp(48),1));body.addView(actions);gap(body,24);
        // Today's classes, second-classroom activities and deadlines (campus sync + tasks).
        body.addView(TodayScheduleEmbed.create(this,all),new LinearLayout.LayoutParams(-1,-2));gap(body,24);
        section("接下来，专注这些",pending.isEmpty()?"从一条通知开始":pending.size()+" 项待办");
        if(pending.isEmpty())empty("还没有待办任务","粘贴群通知，或在设置中开启通知读取。\n蜗壳会帮你记住重要的截止日期。", "体验示例",this::demo);
        else for(int n=0;n<Math.min(3,pending.size());n++)taskCard(pending.get(n));
        gap(body,16);section("你的每日安排",String.format(Locale.CHINA,"每天 %02d:00 / %02d:00",prefs().getInt("morning_hour",8),prefs().getInt("evening_hour",21)));
        LinearLayout plan=card(WHITE);plan.addView(label(LocalTime.now().getHour()>=18?"晚间复盘":"今日计划",17,INK,true));gap(plan,9);
        plan.addView(label(DailyPlanner.summary(all,now,LocalTime.now().getHour()>=18),13,INK,false));gap(plan,12);
        LinearLayout controls=row();controls.addView(link("查看早间计划",v->showPlan(false)),new LinearLayout.LayoutParams(0,-2,1));controls.addView(link("查看晚间复盘",v->showPlan(true)),new LinearLayout.LayoutParams(0,-2,1));plan.addView(controls);body.addView(plan);
    }
    private LinearLayout metric(String number,String text){LinearLayout c=column();c.addView(label(number,34,WHITE,true));c.addView(label(text,11,0xFFD5E8DF,false));return c;}
    private void showPlan(boolean evening){new AlertDialog.Builder(this).setTitle(evening?"完成复盘与明日计划":"今日任务与优先级").setMessage(DailyPlanner.summary(store.all(),System.currentTimeMillis(),evening)).setPositiveButton("知道了",null).show();}

    private void tasks(){
        List<Task> all=store.all();
        body.addView(CampusCalendarEmbed.create(this,all),new LinearLayout.LayoutParams(-1,-2));gap(body,20);
        section("所有日程","把重要的事放在这里");
        LinearLayout filters=row();String[] names={"待完成","已完成","全部"};
        for(int n=0;n<3;n++){final int f=n;TextView chip=button(names[n],filter==n,v->{filter=f;render();});filters.addView(chip,new LinearLayout.LayoutParams(0,dp(42),1));if(n<2)space(filters,7);}body.addView(filters);gap(body,15);
        TextView add=button("＋  新建日程",true,v->editTask(null));body.addView(add,new LinearLayout.LayoutParams(-1,dp(46)));gap(body,16);
        all.sort((a,b)->{if(a.completed!=b.completed)return a.completed?1:-1;return Long.compare(a.dueAt==0?Long.MAX_VALUE:a.dueAt,b.dueAt==0?Long.MAX_VALUE:b.dueAt);});
        int shown=0;for(Task t:all){if(filter==0&&t.completed||filter==1&&!t.completed)continue;taskCard(t);shown++;}
        if(shown==0)empty("这里还是空的",filter==1?"完成一项任务后，它会出现在这里。":"你可以手动添加，也可以从群通知中提取。","粘贴一条通知",()->importDialog("","粘贴通知"));
    }
    private void taskCard(Task t){
        LinearLayout c=card(WHITE);LinearLayout top=row();
        TextView check=label(t.completed?"✓":"○",25,t.completed?GREEN:MUTED,true);check.setGravity(Gravity.CENTER);check.setContentDescription((t.completed?"恢复任务：":"完成任务：")+t.title);
        check.setOnClickListener(v->saveWork(()->store.setCompleted(t.id,!t.completed),t.completed?"已恢复待办":"完成一项，做得不错"));
        top.addView(check,new LinearLayout.LayoutParams(dp(40),dp(44)));
        LinearLayout desc=column();TextView title=label(t.title,16,t.completed?MUTED:INK,true);if(t.completed)title.setPaintFlags(title.getPaintFlags()|android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);desc.addView(title);
        gap(desc,5);desc.addView(label((t.source==null||t.source.isEmpty()?"手动记录":t.source)+"  ·  "+(t.priority==1?"优先处理":t.priority==3?"从容安排":"按时完成"),11,MUTED,false));
        top.addView(desc,new LinearLayout.LayoutParams(0,-2,1));c.addView(top);gap(c,12);
        LinearLayout foot=row();foot.setPadding(dp(6),0,0,0);
        TextView date=label(t.dueAt==0?"待确认截止时间":format(t.dueAt),12,t.dueAt==0?ORANGE:MUTED,false);foot.addView(date,new LinearLayout.LayoutParams(0,-2,1));
        TextView count=label(t.completed?"已完成":countdown(t.dueAt),11,t.dueAt>0&&t.dueAt<System.currentTimeMillis()?ORANGE:GREEN,true);countdownLabels.add(new CountdownLabel(count,t));foot.addView(count);c.addView(foot);
        c.setContentDescription("日程详情："+t.title);c.setOnClickListener(v->detail(t));body.addView(c);gap(body,10);
    }
    private void detail(Task t){
        String text="来源："+t.source+"\n截止："+(t.dueAt==0?"待确认":format(t.dueAt))+"\n日历："+(t.calendarEventId>0?"已同步系统日历":"尚未同步")+
                (t.notes==null||t.notes.isEmpty()?"":"\n\n"+t.notes)+(t.originalText==null||t.originalText.isEmpty()?"":"\n\n原始文字\n"+t.originalText);
        new AlertDialog.Builder(this).setTitle(t.title).setMessage(text).setPositiveButton("编辑",(d,w)->editTask(t)).setNeutralButton("删除",(d,w)->{
            new AlertDialog.Builder(this).setTitle("删除这项日程？").setMessage("同时移除蜗壳创建的日历事件和提醒。").setNegativeButton("保留",null).setPositiveButton("删除",(x,y)->saveWork(()->store.delete(t.id),"已删除")).show();
        }).setNegativeButton("关闭",null).show();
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

    private void chat(){
        section("沟通前，先理清思路","你决定如何回应");
        LinearLayout intro=card(LIGHT);intro.addView(label("多一点从容，少一点应激。",20,GREEN,true));gap(intro,9);intro.addView(label("贴入关键消息，整理可能的意图、紧急程度和下一步。分析仅供参考，不能确定对方的真实想法。",13,INK,false));body.addView(intro);gap(body,16);
        EditText text=input("粘贴对方的消息，补充必要上下文…",chatDraft,true);text.setMinLines(5);text.setBackground(shape(WHITE,16));text.setPadding(dp(16),dp(12),dp(16),dp(12));body.addView(text);
        text.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){if(!chatDraft.equals(s.toString()))cancelCloud();chatDraft=s.toString();}public void afterTextChanged(Editable e){}});gap(body,12);
        LinearLayout actions=row();actions.addView(button("本地分析",true,v->{if(chatDraft.trim().isEmpty()){toast("先输入需要分析的文字");return;}cancelCloud();analysis=ChatAnalyzer.analyze(chatDraft);hideKeyboard();render();}),new LinearLayout.LayoutParams(0,dp(46),1));space(actions,10);
        TextView cloud=button(cloudBusy?"正在分析…":"云模型分析",false,v->cloudAnalyze());mainCloudButton=cloud;cloud.setEnabled(!cloudBusy);actions.addView(cloud,new LinearLayout.LayoutParams(0,dp(46),1));body.addView(actions);gap(body,10);
        body.addView(label("本地分析不联网。云分析会将输入文字发送到你在设置中配置的服务。",11,MUTED,false));
        if(!analysis.isEmpty()){gap(body,19);LinearLayout result=card(WHITE);result.addView(label("沟通参考",18,INK,true));gap(result,10);TextView out=label(analysis,14,INK,false);out.setTextIsSelectable(true);result.addView(out);gap(result,13);result.addView(link("复制分析内容",v->{((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("沟通参考",analysis));toast("已复制");}));body.addView(result);}
        gap(body,20);LinearLayout overlay=card(WHITE);overlay.addView(label("在聊天界面直接使用",16,INK,true));gap(overlay,8);overlay.addView(label("开启聊天辅助后，在 QQ、微信当前界面显示一个小入口。点击即可分析可见内容，回复由你自己决定是否发送。",12,MUTED,false));gap(overlay,8);overlay.addView(link("前往设置开启",v->{tab=3;render();}));body.addView(overlay);
    }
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
    private void cancelCloud(){cloudGeneration++;if(cloudRequest!=null)cloudRequest.cancel();cloudRequest=null;cloudBusy=false;if(mainCloudButton!=null){mainCloudButton.setText("云模型分析");mainCloudButton.setEnabled(true);}}

    private void settings(){
        section("让蜗壳开始工作","权限与偏好");
        LinearLayout campus=card(WHITE);campus.addView(label("校园账号",18,INK,true));gap(campus,6);
        campus.addView(label("用统一身份认证登录后，自动读取课表、教学周和第二课堂活动，显示在日程页的校园日历里。",11,MUTED,false));
        campus.addView(link("统一身份认证  ·  "+(CampusRepository.INSTANCE.load(this).getLoggedIn()?"已登录":"未登录"),v->startActivity(new Intent(this,CampusAccountActivity.class))));
        body.addView(campus);gap(body,14);
        LinearLayout capture=card(WHITE);capture.addView(label("通知与日历",18,INK,true));gap(capture,10);
        boolean listener=notificationAccess()&&MessageListener.connected;
        status(capture,"读取群通知",listener,notificationAccess()&&!listener?"已授权，服务等待连接；可尝试在系统设置中重新开启":"只处理“监听的应用”里选中的应用发出的通知",v->open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        capture.addView(label("收不到群消息时，请检查系统通知总开关、普通消息提醒和群免打扰。QQ 还需在“设置 → 消息通知”开启“系统消息通知”和“通知显示消息预览”；微信也需允许通知显示内容。"+(huaweiFamily()?"本机还要在“设置 → 应用和服务 → 应用启动管理”把蜗壳日程改为手动管理，并允许自启动、关联启动和后台活动，否则应用退到后台后系统会停止通知读取。":""),11,MUTED,false));
        capture.addView(link("监听的应用  ·  "+ListenApps.summary(this),v->startActivity(new Intent(this,ListenAppsActivity.class))));
        capture.addView(link("选择要收集的群  ·  "+GroupAllowlistStore.summary(this),v->startActivity(new Intent(this,GroupAllowlistActivity.class))));
        capture.addView(link("任务识别方式  ·  "+TriageService.summary(this),v->startActivity(new Intent(this,TriageSettingsActivity.class))));
        capture.addView(link("QQ 通知设置",v->open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,"com.tencent.mobileqq"))));
        capture.addView(link("微信通知设置",v->open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,"com.tencent.mm"))));
        status(capture,"系统日历",CalendarBridge.hasPermission(this),"创建独立的「蜗壳日程」日历",v->{
            if(CalendarBridge.hasPermission(this))saveWork(()->store.refreshIntegrations(),"已重新同步日历与提醒");
            else requestPermissions(new String[]{Manifest.permission.READ_CALENDAR,Manifest.permission.WRITE_CALENDAR},11);
        });
        NotificationManager nm=getSystemService(NotificationManager.class);
        status(capture,"日程与每日提醒",nm.areNotificationsEnabled(),"接收截止提醒、早间安排和晚间复盘",v->{
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);
            else open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        });
        if(Build.VERSION.SDK_INT>=31)status(capture,"准时提醒",getSystemService(AlarmManager.class).canScheduleExactAlarms(),"未开启时，提醒时间可能受系统调度影响",v->open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:"+getPackageName()))));
        toggle(capture,"自动提取通知中的任务","auto_import",true,"只保存识别到的任务；可随时关闭。",null);
        long last=prefs().getLong("last_notification_at",0);
        capture.addView(label(last==0?"尚未收到可处理的群通知": "最近接收："+format(last)+"\n累计识别 "+prefs().getInt("imported_count",0)+" 项任务",11,MUTED,false));body.addView(capture);gap(body,14);

        LinearLayout chat=card(WHITE);chat.addView(label("聊天界面辅助",18,INK,true));gap(chat,9);
        toggle(chat,"显示聊天辅助入口","chat_enabled",false,"读取 QQ / 微信当前可见文字；不读取输入框、不自动发消息。",null);
        boolean chatConnected=accessibilityEnabled()&&ChatAssistantService.connected;
        status(chat,"无障碍服务",chatConnected,accessibilityEnabled()&&!chatConnected?"已授权但服务未连接，请在系统设置中关闭后重新开启":"用于读取当前界面并显示浮动入口",v->open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        chat.addView(label("默认在本地处理。主动点击云分析或开启下方实时云建议后，会上传可见片段。",11,MUTED,false));body.addView(chat);gap(body,14);

        LinearLayout daily=card(WHITE);daily.addView(label("每天有个节奏",18,INK,true));gap(daily,10);
        TextView morning=link("早间计划  ·  "+String.format(Locale.CHINA,"%02d:00",prefs().getInt("morning_hour",8)),v->chooseHour(false));daily.addView(morning);
        daily.addView(link("晚间复盘  ·  "+String.format(Locale.CHINA,"%02d:00",prefs().getInt("evening_hour",21)),v->chooseHour(true)));
        daily.addView(label("系统省电策略可能影响后台提醒，可在应用电池设置中允许后台运行。",11,MUTED,false));daily.addView(link("打开应用系统设置",v->open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())))));body.addView(daily);gap(body,14);

        LinearLayout model=card(WHITE);model.addView(label("云模型 · 可选",18,INK,true));gap(model,8);
        model.addView(label("不配置也能记录日程、提取常见日期和使用本地沟通规则。配置后可主动请求更细致的沟通分析。",12,MUTED,false));gap(model,12);
        model.addView(button(prefs().getString("model_endpoint","").isEmpty()?"配置模型服务":"修改模型配置",false,v->modelDialog()),new LinearLayout.LayoutParams(-1,dp(46)));gap(model,10);
        toggle(model,"启用云模型服务","cloud_enabled",false,"允许将待分析的文字发送到配置的 HTTPS 服务，可能产生该服务的费用。",this::cancelCloud);
        toggle(model,"聊天界面实时云建议","cloud_live_enabled",false,"开启后，QQ / 微信当前可见消息变化时会自动上传并分析；需要上方服务开关与完整配置。每 30 秒至多一次，可能产生费用。",null);body.addView(model);gap(body,14);

        LinearLayout about=card(WHITE);about.addView(label("为校园里忙碌的你而做",16,INK,true));gap(about,8);
        about.addView(label("蜗壳日程 "+BuildConfig.VERSION_NAME+"\n任务保存在这台手机，不依赖电脑连接。通知权限不能读取完整聊天历史，未展示的消息也不会自动补齐。",12,MUTED,false));
        about.addView(link("体验提取示例",v->demo()));about.addView(link("清理演示与测试日程",v->new AlertDialog.Builder(this).setTitle("清理演示数据？").setMessage("只移除内置示例和调试通知产生的日程。").setNegativeButton("取消",null).setPositiveButton("清理",(d,w)->saveWork(()->{for(Task t:store.all())if("演示示例".equals(t.source)||"自动测试".equals(t.source)||t.source.startsWith("调试通知（模拟消息）"))store.delete(t.id,false);},"演示数据已清理")).show()));body.addView(about);
    }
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
    private boolean notificationAccess(){String enabled=Settings.Secure.getString(getContentResolver(),"enabled_notification_listeners");return enabled!=null&&enabled.contains(getPackageName()+"/");}
    // HarmonyOS/EMUI block background service binding unless the app is set to manual launch management.
    private static boolean huaweiFamily(){String m=android.os.Build.MANUFACTURER;return "HUAWEI".equalsIgnoreCase(m)||"HONOR".equalsIgnoreCase(m);}
    private boolean accessibilityEnabled(){String enabled=Settings.Secure.getString(getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);return enabled!=null&&enabled.contains(getPackageName()+"/");}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==12)refreshNotificationAccess();if(r==11&&CalendarBridge.hasPermission(this))saveWork(()->store.refreshIntegrations(),"日历已授权并同步");else render();}
    private void status(LinearLayout parent,String title,boolean ok,String desc,View.OnClickListener click){
        LinearLayout line=row();line.setPadding(0,dp(10),0,dp(10));LinearLayout text=column();text.addView(label(title,14,INK,true));gap(text,3);text.addView(label(desc,11,MUTED,false));line.addView(text,new LinearLayout.LayoutParams(0,-2,1));space(line,7);TextView state=label(ok?"已开启  ›":"去开启  ›",12,ok?GREEN:ORANGE,true);line.addView(state);line.setOnClickListener(click);line.setContentDescription(title+(ok?"已开启":"去开启"));parent.addView(line);
    }
    private void toggle(LinearLayout c,String title,String key,boolean value,String desc,Runnable callback){
        Switch sw=new Switch(this);sw.setText(title);sw.setTextSize(14);sw.setTextColor(INK);sw.setPadding(0,dp(10),0,dp(8));sw.setChecked(prefs().getBoolean(key,value));
        sw.setOnCheckedChangeListener((b,enabled)->{prefs().edit().putBoolean(key,enabled).apply();if(callback!=null)callback.run();});c.addView(sw);c.addView(label(desc,11,MUTED,false));gap(c,9);
    }

    private void saveWork(Runnable action,String success){worker.execute(()->{try{action.run();runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()){render();toast(success);}});}catch(Exception e){runOnUiThread(()->{if(!isFinishing())toast("操作未完成，请重试");});}});}
    private void open(Intent i){try{startActivity(i);}catch(ActivityNotFoundException e){toast("这台手机没有对应的设置页面");}}
    private void hideKeyboard(){View v=getCurrentFocus();if(v!=null)((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(),0);}
    private String format(long time){return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm",Locale.CHINA));}
    private String countdown(long due){if(due==0)return "待确认";long delta=due-System.currentTimeMillis();if(delta<0)return "已逾期";long mins=delta/60000;if(mins<60)return "剩余 "+Math.max(1,mins)+" 分钟";if(mins<1440)return "剩余 "+(mins/60)+" 小时";return "剩余 "+(mins/1440)+" 天";}
    private int dp(float v){return Math.round(v*getResources().getDisplayMetrics().density);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView label(String t,int size,int color,boolean bold){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setFontFeatureSettings("kern");v.setLineSpacing(dp(3),1);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout card(int color){LinearLayout c=column();c.setPadding(dp(18),dp(18),dp(18),dp(18));c.setBackground(shape(color,20));return c;}
    private LinearLayout dialogColumn(){LinearLayout c=column();c.setPadding(dp(22),dp(10),dp(22),dp(8));return c;}
    private TextView button(String t,boolean primary,View.OnClickListener listener){TextView b=label(t,14,primary?WHITE:GREEN,true);b.setGravity(Gravity.CENTER);b.setPadding(dp(8),dp(8),dp(8),dp(8));b.setBackground(shape(primary?GREEN:LIGHT,13));b.setMinHeight(dp(44));b.setOnClickListener(listener);return b;}
    private TextView link(String text,View.OnClickListener click){TextView v=label(text,13,GREEN,true);v.setPadding(0,dp(11),0,dp(11));v.setOnClickListener(click);return v;}
    private EditText input(String hint,String value,boolean multi){EditText e=new EditText(this);e.setTextSize(15);e.setTextColor(INK);e.setHintTextColor(MUTED);e.setHint(hint);e.setText(value==null?"":value);e.setGravity(Gravity.TOP|Gravity.START);e.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(multi?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE:android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));if(!multi)e.setSingleLine(true);return e;}
    private void section(String title,String sub){body.addView(label(title,20,INK,true));if(sub!=null&&!sub.isEmpty()){gap(body,3);body.addView(label(sub,11,MUTED,false));}gap(body,14);}
    private void empty(String title,String text,String action,Runnable click){LinearLayout c=card(WHITE);TextView icon=label("◉",37,GREEN,true);icon.setGravity(Gravity.CENTER);c.addView(icon);gap(c,12);TextView h=label(title,17,INK,true);h.setGravity(Gravity.CENTER);c.addView(h);gap(c,8);TextView detail=label(text,12,MUTED,false);detail.setGravity(Gravity.CENTER);c.addView(detail);gap(c,12);TextView a=link(action,v->click.run());a.setGravity(Gravity.CENTER);c.addView(a);body.addView(c);}
    private void gap(LinearLayout p,int height){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(1,dp(height)));}
    private void space(LinearLayout p,int width){View v=new View(this);p.addView(v,new LinearLayout.LayoutParams(dp(width),1));}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
}
