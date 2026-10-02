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
        nm.notify(i.getIntExtra("notification_id",100),b.build());setResultCode(0);
    }
}
