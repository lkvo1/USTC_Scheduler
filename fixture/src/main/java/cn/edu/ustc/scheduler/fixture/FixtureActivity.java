package cn.edu.ustc.scheduler.fixture;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Synthetic content only. Never opens QQ, WeChat, or a real conversation. */
public class FixtureActivity extends Activity {
    public static final String MESSAGE_ALPHA = "FIXTURE_VISIBLE_ALPHA：同学，请尽快确认实验分工，明天18:00前提交合成报告。";
    public static final String MESSAGE_BETA = "FIXTURE_VISIBLE_BETA：组长，请确认合成会议安排，后天下午3点一起讨论分工。";
    public static final String DRAFT_SENTINEL = "FIXTURE_DRAFT_DO_NOT_READ_73B9";
    public static final String PASSWORD_SENTINEL = "FIXTURE_PASSWORD_DO_NOT_READ_6C21";
    public static final String EDITABLE_CHILD_SENTINEL = "FIXTURE_EDITABLE_CHILD_DO_NOT_READ_91C2";
    private TextView message;
    private EditText composer;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        LinearLayout layout = new LinearLayout(this);
        layout.setFitsSystemWindows(true);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(24), dp(16), dp(16));
        setContentView(layout);
        TextView title = new TextView(this);
        title.setText("测试会话 · 项目协作群");
        title.setTextSize(22);
        layout.addView(title);
        TextView explanation = new TextView(this);
        explanation.setText("以下均为合成文字，仅用于验证蜗壳浮层。不会发送真实聊天消息。");
        explanation.setTextSize(13);
        layout.addView(explanation);
        // QQ's visible message bodies can be deeper than 20 accessibility ancestors.
        // Keep these wrappers in the accessibility tree so the device test measures real depth.
        FrameLayout deepRoot = new FrameLayout(this);
        deepRoot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        layout.addView(deepRoot, new LinearLayout.LayoutParams(-1, 0, 1));
        FrameLayout level = deepRoot;
        for (int i = 1; i < 24; i++) {
            FrameLayout next = new FrameLayout(this);
            next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            level.addView(next, new FrameLayout.LayoutParams(-1, -1));
            level = next;
        }
        LinearLayout conversation = new LinearLayout(this);
        conversation.setOrientation(LinearLayout.VERTICAL);
        conversation.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        level.addView(conversation, new FrameLayout.LayoutParams(-1, -1));
        message = new TextView(this);
        message.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        message.setText(MESSAGE_ALPHA);
        message.setTextSize(18);
        message.setPadding(0, dp(18), 0, dp(12));
        conversation.addView(message, new LinearLayout.LayoutParams(-1, 0, 1));
        // Non-editable but password-marked: independently exercises the password gate.
        conversation.addView(new SyntheticPasswordView(this));
        composer = new EditText(this);
        composer.setHint("输入合成草稿（不会发送）");
        composer.setContentDescription("合成消息输入框");
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        composer.setMinLines(1);
        composer.setMaxLines(2);
        conversation.addView(composer);
        conversation.addView(new SyntheticEditableContainer(this));
        Button update = new Button(this);
        update.setText("切换合成消息");
        update.setOnClickListener(view -> showSecondMessage());
        layout.addView(update);
        Button post = new Button(this);
        post.setText("发送合成测试通知");
        post.setOnClickListener(view -> sendBroadcast(new Intent(this, PostReceiver.class)));
        layout.addView(post);
    }

    public void prepareOverlayCheck() {
        message.setText(MESSAGE_ALPHA);
        composer.setText(DRAFT_SENTINEL);
        composer.clearFocus();
    }
    public void showSecondMessage() { message.setText(MESSAGE_BETA); }
    public void clearOverlayCheck() { message.setText(MESSAGE_ALPHA); composer.setText(""); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class SyntheticPasswordView extends TextView {
        SyntheticPasswordView(Context context) {
            super(context);
            setText("合成密码节点：••••••（仅测试）");
            setTextSize(13);
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setEditable(false);
            info.setPassword(true);
            info.setText(PASSWORD_SENTINEL);
        }
    }

    private static final class SyntheticEditableContainer extends LinearLayout {
        SyntheticEditableContainer(Context context) {
            super(context);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            TextView child = new TextView(context);
            child.setText(EDITABLE_CHILD_SENTINEL);
            child.setTextSize(10);
            child.setSingleLine(true);
            child.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            addView(child, new LinearLayout.LayoutParams(-1, -2));
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setEditable(true);
        }
    }
}
