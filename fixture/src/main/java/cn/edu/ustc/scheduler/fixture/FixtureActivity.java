package cn.edu.ustc.scheduler.fixture;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Synthetic content only. Never opens QQ, WeChat, or a real conversation. */
public class FixtureActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setFitsSystemWindows(true);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(24), dp(16), dp(16));
        setContentView(layout);
        TextView title = new TextView(this);
        title.setText("蜗壳 · 测试通知");
        title.setTextSize(22);
        layout.addView(title);
        TextView explanation = new TextView(this);
        explanation.setText("发出一条合成通知，用于验证蜗壳的通知读取。不会读取或发送真实聊天消息。");
        explanation.setTextSize(13);
        explanation.setPadding(0, dp(8), 0, dp(16));
        layout.addView(explanation);
        Button post = new Button(this);
        post.setText("发送合成测试通知");
        post.setOnClickListener(view -> sendBroadcast(new Intent(this, PostReceiver.class)));
        layout.addView(post);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
