package cn.edu.ustc.scheduler.fixture;
import android.app.*;
import android.content.*;
import android.os.Bundle;
public class PostReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        if(i.getBooleanExtra("clear",false)){nm.cancelAll();setResultCode(0);return;}
        nm.createNotificationChannel(new NotificationChannel("fixture","自动测试通知",NotificationManager.IMPORTANCE_DEFAULT));
        String text=i.getStringExtra("text");if(text==null)text="明天18:00前提交自动测试实验报告";
        String title=i.getStringExtra("title");if(title==null)title="自动测试 · 课程群";
        Notification.Builder b=new Notification.Builder(c,"fixture").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setWhen(System.currentTimeMillis());
        if(i.getBooleanExtra("mail",false)) b.setCategory(Notification.CATEGORY_EMAIL);
        String mode=i.getStringExtra("mode");
        String second=i.getStringExtra("text2");if(second==null)second="明天19:00前提交第二项自动测试报告";
        if("inbox".equals(mode)){
            b.setStyle(new Notification.InboxStyle().setBigContentTitle(title).addLine(text).addLine(second));
        }else if("messaging".equals(mode)){
            long firstAt=i.getLongExtra("timestamp1",System.currentTimeMillis());
            long secondAt=i.getLongExtra("timestamp2",firstAt);
            b.setStyle(messages(title,text,second,firstAt,secondAt));
        }
        nm.notify(i.getIntExtra("notification_id",100),b.build());setResultCode(0);
    }

    @SuppressWarnings("deprecation")
    private static Notification.MessagingStyle messages(String title,String first,String second,long firstAt,long secondAt){
        Notification.MessagingStyle style=new Notification.MessagingStyle("测试自己").setConversationTitle(title)
                .addMessage(first,firstAt,"合成发送者甲").addMessage(second,secondAt,"合成发送者乙");
        if(android.os.Build.VERSION.SDK_INT>=28)style.setGroupConversation(true);
        return style;
    }
}
