package cn.edu.ustc.scheduler.fixture;
import android.app.*;
import android.content.*;
import android.os.*;
import android.widget.*;
public class FixtureActivity extends Activity {
    @Override public void onCreate(Bundle b){super.onCreate(b);LinearLayout l=new LinearLayout(this);l.setFitsSystemWindows(true);l.setOrientation(1);l.setPadding(32,64,32,32);setContentView(l);
        TextView title=new TextView(this);title.setText("测试会话 · 项目协作群");title.setTextSize(24);l.addView(title);
        TextView info=new TextView(this);info.setText("此页面只包含合成文字，用于验证蜗壳聊天辅助。\n\n同学：实验报告明天18:00截止，请大家尽快提交。\n\n组长：现在进度怎么样？今晚8点前必须给我初稿，可以吗？\n\n我：我正在整理最后一部分。\n");info.setTextSize(18);l.addView(info,new LinearLayout.LayoutParams(-1,0,1));
        EditText compose=new EditText(this);compose.setHint("输入消息");compose.setContentDescription("消息输入框");l.addView(compose);
        Button post=new Button(this);post.setText("发送合成测试通知");post.setOnClickListener(v->sendBroadcast(new Intent(this,PostReceiver.class)));l.addView(post);
    }
}
