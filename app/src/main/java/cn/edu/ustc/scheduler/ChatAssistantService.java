package cn.edu.ustc.scheduler;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Visible text only; never clicks, types, scrolls, or sends a message in another app. */
public final class ChatAssistantService extends AccessibilityService implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final String WECHAT = "com.tencent.mm";
    private static final String QQ = "com.tencent.mobileqq";
    private static final String DEBUG_FIXTURE = "cn.edu.ustc.scheduler.fixture";
    private static final int MAX_NODES = 220;
    private static final int MAX_DEPTH = 32;
    private static final long POLL_MS = 1500;
    public static final String STATUS_CHANGED = "cn.edu.ustc.scheduler.CHAT_STATUS_CHANGED";
    public static volatile boolean connected;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService liveExecutor = Executors.newSingleThreadExecutor();
    private final LiveCloudThrottle liveThrottle = new LiveCloudThrottle();
    private SharedPreferences prefs;
    private WindowManager windows;
    private PowerManager power;
    private KeyguardManager keyguard;
    private LinearLayout overlay;
    private WindowManager.LayoutParams params;
    private TextView badge;
    private TextView analysisView;
    private TextView cloudStatus;
    private Button cloudButton;
    private Button copyButton;
    private boolean expanded;
    private boolean destroyed;
    private boolean receiverRegistered;
    private String currentText = "";
    private String currentPackage = "";
    private String cardText = "";
    private String copyText = "";
    private String lastStatus = "";
    private long requestGeneration;
    private Future<?> cloudFuture;
    private ModelClient.Request cloudRequest;
    private long liveGeneration;
    private Future<?> liveFuture;
    private ModelClient.Request liveRequest;
    private String liveResult = "";
    private String liveResultText = "";
    private String liveResultPackage = "";
    private String liveError = "";
    private boolean currentUploadAttempted;

    private final Runnable capture = this::readVisibleChat;
    private final Runnable liveAnalyze = this::startLiveIfReady;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (destroyed || !enabled()) return;
            readVisibleChat();
            handler.postDelayed(this, POLL_MS);
        }
    };
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                clearChat();
                status("屏幕已关闭，聊天辅助已停止读取");
            } else if (enabled()) scheduleCapture(200);
        }
    };

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        destroyed = false;
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(this);
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        power = (PowerManager) getSystemService(POWER_SERVICE);
        keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (BuildConfig.DEBUG) {
            AccessibilityServiceInfo info = getServiceInfo();
            info.packageNames = new String[] {QQ, WECHAT, DEBUG_FIXTURE};
            setServiceInfo(info);
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (!receiverRegistered) {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screenReceiver, filter);
            receiverRegistered = true;
        }
        applySettings();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || !enabled() || destroyed) return;
        CharSequence packageName = event.getPackageName();
        if (packageName == null || !allowed(packageName.toString())) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && !currentPackage.equals(packageName.toString())) clearChat();
        // Debounce UI changes; events from this overlay are excluded by the XML package allowlist.
        scheduleCapture(450);
    }

    @Override public void onInterrupt() {
        clearChat();
        status("聊天辅助已中断，等待聊天页面更新");
    }

    @Override public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        cleanup();
        executor.shutdownNow();
        liveExecutor.shutdownNow();
        super.onDestroy();
    }

    private void cleanup() {
        if (destroyed) return;
        destroyed = true;
        connected = false;
        handler.removeCallbacksAndMessages(null);
        clearChat();
        status("无障碍服务未连接");
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (receiverRegistered) {
            unregisterReceiver(screenReceiver);
            receiverRegistered = false;
        }
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if ("chat_enabled".equals(key)) handler.post(this::applySettings);
        if ("cloud_enabled".equals(key) || "cloud_live_enabled".equals(key) || "model_endpoint".equals(key)
                || "model_name".equals(key) || "model_key".equals(key)) {
            handler.post(() -> {
                cancelCloud();
                cancelLive();
                clearLiveResult();
                liveThrottle.textChanged(SystemClock.elapsedRealtime());
                if (expanded) updateCloudControls("云端设置已变化；已打开卡片的片段保持不变。");
                updateBadge();
                queueLive();
            });
        }
    }

    private boolean enabled() { return prefs != null && prefs.getBoolean("chat_enabled", false); }
    private static boolean allowed(String value) {
        return WECHAT.equals(value) || QQ.equals(value) || (BuildConfig.DEBUG && DEBUG_FIXTURE.equals(value));
    }

    private void applySettings() {
        handler.removeCallbacks(heartbeat);
        handler.removeCallbacks(capture);
        if (enabled()) {
            status("已启用，等待 QQ / 微信的聊天页面（本地规则）");
            handler.post(heartbeat);
        } else {
            clearChat();
            status("聊天辅助已关闭；不会读取聊天文字");
        }
    }

    private void scheduleCapture(long delay) {
        handler.removeCallbacks(capture);
        handler.postDelayed(capture, delay);
    }

    private void readVisibleChat() {
        if (!enabled() || destroyed) return;
        if ((power != null && !power.isInteractive()) || (keyguard != null && keyguard.isKeyguardLocked())) {
            clearChat();
            return;
        }
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root == null) {
                clearChat();
                status("等待可访问的 QQ / 微信聊天页面");
                return;
            }
            String source = root.getPackageName() == null ? "" : root.getPackageName().toString();
            // Only root package metadata is inspected before the allowlist check; no other app text is read.
            if (!allowed(source)) {
                clearChat();
                status("等待 QQ / 微信聊天页面；其他应用不读取");
                return;
            }
            Snapshot snapshot = new Snapshot();
            collect(root, snapshot, 0);
            if (!snapshot.hasComposer) {
                clearChat();
                status("未识别聊天输入框；可在应用中粘贴文本分析");
                return;
            }
            String text = snapshot.text();
            if (text.isEmpty()) {
                clearChat();
                status("聊天页面未提供可见文字；可在应用中粘贴文本分析");
                return;
            }
            boolean changed = !text.equals(currentText) || !source.equals(currentPackage);
            currentText = text;
            currentPackage = source;
            if (changed) {
                cancelLive();
                clearLiveResult();
                currentUploadAttempted = false;
                liveThrottle.textChanged(SystemClock.elapsedRealtime());
            }
            String sourceName = QQ.equals(source) ? "QQ" : WECHAT.equals(source) ? "微信" : "调试测试页面";
            status(sourceName + " · " + cloudModeDescription());
            if (overlay == null) showBadge();
            else updateBadge();
            queueLive();
            // An open card stays frozen, so the upload button always sends the displayed excerpt.
        } catch (RuntimeException unavailable) {
            clearChat();
            status("暂时无法读取聊天页面；可在应用中粘贴文本分析");
        } finally {
            if (root != null) root.recycle();
        }
    }

    private void collect(AccessibilityNodeInfo node, Snapshot result, int depth) {
        if (node == null || depth > MAX_DEPTH || result.visited++ >= MAX_NODES) return;
        if (node.isPassword()) return;
        boolean editable = node.isEditable() || "android.widget.EditText".contentEquals(node.getClassName() == null ? "" : node.getClassName());
        if (node.isVisibleToUser()) {
            String id = node.getViewIdResourceName();
            String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
            String marker = ((id == null ? "" : id) + " " + desc).toLowerCase(Locale.ROOT);
            if (editable && !marker.contains("search") && !marker.contains("搜索")) result.hasComposer = true;
            if (!editable && result.chars < ModelClient.MAX_INPUT_CHARS) {
                CharSequence content = node.getText();
                if (content != null) result.add(content.toString());
            }
        }
        // A custom editor may expose draft text through non-editable descendant nodes.
        if (editable) return;
        int children = Math.min(node.getChildCount(), 50);
        for (int i = 0; i < children && result.visited < MAX_NODES; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { collect(child, result, depth + 1); }
            finally { child.recycle(); }
        }
    }

    private static final class Snapshot {
        final LinkedHashSet<String> lines = new LinkedHashSet<>();
        int visited;
        int chars;
        boolean hasComposer;
        void add(String raw) {
            String line = raw.trim();
            if (line.isEmpty() || lines.contains(line)) return;
            if (line.equals("发送") || line.equals("返回") || line.equals("更多") || line.equals("按住说话")) return;
            int remaining = ModelClient.MAX_INPUT_CHARS - chars - (lines.isEmpty() ? 0 : 1);
            if (remaining <= 0) return;
            if (line.length() > remaining) line = line.substring(0, remaining);
            lines.add(line);
            chars += line.length() + (lines.size() > 1 ? 1 : 0);
        }
        String text() {
            StringBuilder joined = new StringBuilder();
            for (String line : lines) {
                if (joined.length() > 0) joined.append('\n');
                joined.append(line);
            }
            return joined.toString();
        }
    }

    private void showBadge() {
        if (!enabled() || currentText.isEmpty() || destroyed) return;
        removeOverlay();
        expanded = false;
        overlay = new LinearLayout(this);
        overlay.setPadding(dp(14), dp(10), dp(14), dp(10));
        overlay.setBackground(background(Color.rgb(22, 79, 71), 22));
        badge = text("", 13, Color.WHITE);
        updateBadge();
        badge.setContentDescription("蜗壳聊天辅助：点击查看当前片段建议，长按关闭；可拖动");
        overlay.addView(badge);
        overlay.setOnClickListener(view -> showCard());
        overlay.setOnLongClickListener(view -> { prefs.edit().putBoolean("chat_enabled", false).apply(); return true; });
        installDrag(overlay);
        attachOverlay(WindowManager.LayoutParams.WRAP_CONTENT);
        queueLive();
    }

    private void showCard() {
        if (currentText.isEmpty()) return;
        cancelCloud();
        cardText = currentText;
        ChatAnalyzer.Result local = ChatAnalyzer.inspect(cardText);
        boolean cached = hasCurrentCloudResult();
        String cardAnalysis = cached ? liveResult : local.formatted();
        if (!cached && currentUploadAttempted) cardAnalysis = markUploadedProvenance(cardAnalysis);
        copyText = cached ? liveResult : local.reply;
        removeOverlay();
        expanded = true;
        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setPadding(dp(16), dp(12), dp(16), dp(12));
        overlay.setBackground(background(Color.rgb(247, 248, 242), 18));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("蜗壳 · 沟通参考", 17, Color.rgb(22, 64, 57));
        title.setClickable(true);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(46), 1));
        Button close = button("收起");
        close.setOnClickListener(view -> { cancelCloud(); showBadge(); });
        header.addView(close);
        installDrag(title);
        overlay.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        analysisView = text(cardAnalysis, 14, Color.rgb(30, 45, 41));
        analysisView.setTextIsSelectable(false);
        body.addView(analysisView);
        TextView previewTitle = text("\n本次可见片段（下方云分析仅上传这段文字）", 12, Color.rgb(70, 85, 80));
        body.addView(previewTitle);
        TextView preview = text(cardText, 12, Color.rgb(92, 100, 96));
        preview.setPadding(dp(8), dp(8), dp(8), dp(8));
        preview.setBackground(background(Color.rgb(233, 237, 229), 8));
        body.addView(preview);
        body.addView(text("\n片段可能包含页面标签，不能代表完整聊天；你输入框里的草稿不会读取。", 11, Color.rgb(92, 100, 96)));
        scroll.addView(body);
        int availableHeight = getResources().getDisplayMetrics().heightPixels;
        overlay.addView(scroll, new LinearLayout.LayoutParams(-1, Math.max(dp(140), Math.min(dp(330), availableHeight - dp(300)))));

        copyButton = button(cached ? "复制云端分析" : "复制回复参考");
        copyButton.setOnClickListener(view -> copySuggestion());
        overlay.addView(copyButton);
        cloudStatus = text("", 11, Color.rgb(80, 91, 86));
        overlay.addView(cloudStatus);
        cloudButton = button("上传上方片段并用 AI 分析");
        cloudButton.setOnClickListener(view -> startCloud());
        overlay.addView(cloudButton);
        updateCloudControls("");
        attachOverlay(Math.min(dp(355), getResources().getDisplayMetrics().widthPixels - dp(24)));
    }

    private void startCloud() {
        if (!expanded || cardText.isEmpty() || !prefs.getBoolean("cloud_enabled", false)) return;
        cancelCloud();
        // Capture the current automatic request before cancelLive clears it. An older frozen card
        // takes priority temporarily; its cancellation must leave the current excerpt eligible.
        liveThrottle.manualStarted(cardText.equals(currentText), liveFuture != null);
        cancelLive();
        final long generation = requestGeneration;
        final String submittedText = cardText;
        final String submittedPackage = currentPackage;
        if (submittedText.equals(currentText)) currentUploadAttempted = true;
        if (analysisView != null) analysisView.setText(markUploadedProvenance(analysisView.getText().toString()));
        final ModelClient.Request request = new ModelClient.Request(this, submittedText);
        cloudRequest = request;
        cloudButton.setEnabled(false);
        cloudStatus.setText("已开始上传显示的片段；正在等待 AI 建议…");
        cloudFuture = executor.submit(() -> {
            String answer;
            boolean ok;
            try { answer = request.execute(); ok = true; }
            catch (IOException e) { answer = e.getMessage() == null ? "云分析失败，本地结果仍可使用。" : e.getMessage(); ok = false; }
            final String output = answer;
            final boolean success = ok;
            handler.post(() -> {
                if (destroyed || !enabled() || !expanded || generation != requestGeneration) return;
                cloudRequest = null;
                cloudFuture = null;
                if (success) {
                    analysisView.setText(output);
                    copyText = output;
                    copyButton.setText("复制云端分析");
                    if (submittedText.equals(currentText) && submittedPackage.equals(currentPackage)) {
                        cacheCloudResult(submittedText, submittedPackage, output);
                    }
                }
                updateCloudControls(success ? "本次云分析已完成；复制后请自行核对和发送。" : output);
                queueLive();
            });
        });
    }

    private void updateCloudControls(String message) {
        if (cloudStatus == null || cloudButton == null) return;
        boolean enabled = prefs.getBoolean("cloud_enabled", false);
        cloudButton.setEnabled(enabled && cloudFuture == null);
        cloudButton.setText(enabled ? "上传上方片段并用 AI 分析" : "云分析未启用");
        String mode = liveReady() ? "实时 AI 已开启：稳定片段会自动上传，至少间隔 30 秒；可能产生服务费用。"
                : enabled ? "实时 AI 未启用或配置未完成；仅点击按钮上传，可能产生服务费用。"
                : "可在蜗壳设置中配置模型并启用云分析。";
        cloudStatus.setText(message.isEmpty() ? mode : message);
    }

    private boolean liveReady() {
        return prefs != null && ModelClient.liveConfigured(prefs);
    }

    private boolean hasCurrentCloudResult() {
        return !liveResult.isEmpty() && liveResultText.equals(currentText) && liveResultPackage.equals(currentPackage);
    }

    private String cloudModeDescription() {
        if (!liveReady()) return "本地规则运行中；实时 AI 关闭或未配置，云分析仅手动上传";
        if (liveFuture != null) return "实时 AI 正在分析可见片段（自动上传已启用）";
        if (hasCurrentCloudResult()) return "实时 AI 建议已就绪；点击入口查看";
        if (!liveError.isEmpty()) return "实时 AI 未完成，当前仍用本地规则；可手动重试";
        return "实时 AI 已启用；稳定的可见片段会自动上传";
    }

    private void updateBadge() {
        if (badge == null || expanded || currentText.isEmpty()) return;
        if (hasCurrentCloudResult()) badge.setText("AI建议就绪\n" + shortSuggestion(liveResult));
        else if (liveFuture != null) badge.setText("AI分析中 · 本地参考");
        else if (!liveError.isEmpty()) badge.setText("规则 · 云分析未完成");
        else badge.setText(ChatAnalyzer.inspect(currentText).badge());
    }

    private static String shortSuggestion(String result) {
        String body = result;
        int boundary = body.indexOf("\n\n");
        if (boundary >= 0) body = body.substring(boundary + 2);
        String fallback = "点击查看行动建议";
        boolean nextLine = false;
        for (String raw : body.split("\n")) {
            String line = raw.replaceAll("^[\\s#>*\\-\\d.、]+", "").replace("**", "").trim();
            if (line.isEmpty()) continue;
            if (fallback.equals("点击查看行动建议")) fallback = line;
            if (nextLine) return shorten(line);
            if (line.contains("建议") && !line.contains("回复")) {
                int colon = Math.max(line.indexOf('：'), line.indexOf(':'));
                if (colon >= 0 && colon < line.length() - 1) return shorten(line.substring(colon + 1).trim());
                if (line.length() > 12) return shorten(line);
                nextLine = true;
            }
        }
        return shorten(fallback);
    }

    private static String shorten(String value) {
        return value.length() <= 20 ? value : value.substring(0, 20) + "…";
    }

    private void queueLive() {
        handler.removeCallbacks(liveAnalyze);
        if (destroyed || !enabled() || !liveReady() || currentText.isEmpty()
                || cloudFuture != null || liveFuture != null) return;
        long delay = liveThrottle.delayMillis(SystemClock.elapsedRealtime());
        if (delay >= 0) handler.postDelayed(liveAnalyze, delay);
    }

    private void startLiveIfReady() {
        if (destroyed || !enabled() || !liveReady() || cloudFuture != null || liveFuture != null) return;
        // Recheck the actual foreground page after debounce, before creating an upload request.
        readVisibleChat();
        handler.removeCallbacks(liveAnalyze);
        if (destroyed || !enabled() || !liveReady() || currentText.isEmpty()
                || cloudFuture != null || liveFuture != null) return;
        long delay = liveThrottle.delayMillis(SystemClock.elapsedRealtime());
        if (delay < 0) return;
        if (delay > 0) { handler.postDelayed(liveAnalyze, delay); return; }

        final String submittedText = currentText;
        final String submittedPackage = currentPackage;
        final long generation = ++liveGeneration;
        final ModelClient.Request request = new ModelClient.Request(this, submittedText, true);
        liveRequest = request;
        liveThrottle.started(SystemClock.elapsedRealtime());
        liveError = "";
        currentUploadAttempted = true;
        if (expanded && cardText.equals(submittedText) && analysisView != null) {
            analysisView.setText(markUploadedProvenance(analysisView.getText().toString()));
            updateCloudControls("实时 AI 已开始请求此片段；原分析与显示的片段保持不变。");
        }
        liveFuture = liveExecutor.submit(() -> {
            String answer;
            boolean success;
            try { answer = request.execute(); success = true; }
            catch (IOException e) { answer = e.getMessage() == null ? "实时 AI 暂时不可用。" : e.getMessage(); success = false; }
            final String output = answer;
            final boolean ok = success;
            handler.post(() -> {
                if (destroyed || !enabled() || !liveReady() || generation != liveGeneration
                        || !submittedText.equals(currentText) || !submittedPackage.equals(currentPackage)) return;
                liveRequest = null;
                liveFuture = null;
                if (ok) cacheCloudResult(submittedText, submittedPackage, output);
                else liveError = output;
                updateBadge();
                status(cloudModeDescription());
                // Never replace an open card's text or analysis behind the user's back.
                if (expanded && cloudFuture == null) {
                    updateCloudControls(ok ? "实时 AI 建议已就绪；收起后点开入口查看对应片段。本卡片保持原样。" : output);
                }
            });
        });
        updateBadge();
        status(cloudModeDescription());
    }

    private void cacheCloudResult(String text, String source, String result) {
        liveResultText = text;
        liveResultPackage = source;
        liveResult = result;
        liveError = "";
    }

    private static String markUploadedProvenance(String analysis) {
        return analysis.replace("本地规则参考（非 AI，未上传）", "本地规则参考（非 AI；此片段已发起云分析）");
    }

    private void clearLiveResult() {
        liveResult = "";
        liveResultText = "";
        liveResultPackage = "";
        liveError = "";
    }

    private void cancelLive() {
        handler.removeCallbacks(liveAnalyze);
        liveGeneration++;
        if (liveRequest != null) liveRequest.cancel();
        if (liveFuture != null) liveFuture.cancel(true);
        liveRequest = null;
        liveFuture = null;
    }

    private void copySuggestion() {
        if (copyText.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("蜗壳沟通参考", copyText));
            Toast.makeText(this, "已复制，请核对后自行发送", Toast.LENGTH_SHORT).show();
        }
    }

    private void cancelCloud() {
        requestGeneration++;
        if (cloudRequest != null) cloudRequest.cancel();
        if (cloudFuture != null) cloudFuture.cancel(true);
        cloudRequest = null;
        cloudFuture = null;
    }

    private void clearChat() {
        cancelCloud();
        cancelLive();
        clearLiveResult();
        liveThrottle.clear();
        currentUploadAttempted = false;
        removeOverlay();
        currentText = "";
        currentPackage = "";
        cardText = "";
        copyText = "";
        expanded = false;
    }

    private void attachOverlay(int width) {
        params = new WindowManager.LayoutParams(width, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(12);
        params.y = dp(100);
        try { windows.addView(overlay, params); }
        catch (RuntimeException unavailable) {
            removeOverlay();
            status("浮层暂时无法显示，可在应用中粘贴文本分析");
        }
    }

    private void removeOverlay() {
        if (overlay != null && windows != null) {
            try { windows.removeViewImmediate(overlay); }
            catch (IllegalArgumentException alreadyRemoved) { /* Detached by Android. */ }
        }
        overlay = null;
        badge = null;
        analysisView = null;
        cloudStatus = null;
        cloudButton = null;
        copyButton = null;
    }

    private void installDrag(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int originalX, originalY;
            boolean moved;
            boolean tapped;
            final int touchSlop = ViewConfiguration.get(ChatAssistantService.this).getScaledTouchSlop();
            final GestureDetector gestures = new GestureDetector(ChatAssistantService.this,
                    new GestureDetector.SimpleOnGestureListener() {
                        @Override public boolean onDown(MotionEvent event) { return true; }
                        @Override public boolean onSingleTapUp(MotionEvent event) {
                            tapped = !moved;
                            return true;
                        }
                        @Override public void onLongPress(MotionEvent event) {
                            if (!moved && view.isAttachedToWindow()) view.performLongClick();
                        }
                    });
            @Override public boolean onTouch(View target, MotionEvent event) {
                if (params == null || overlay == null) return true;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = event.getRawX(); downY = event.getRawY();
                    originalX = params.x; originalY = params.y; moved = false; tapped = false;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                    if (dx * dx + dy * dy > touchSlop * touchSlop) moved = true;
                    if (moved) {
                        target.cancelLongPress();
                        params.x = Math.max(0, Math.min(getResources().getDisplayMetrics().widthPixels - overlay.getWidth(), originalX - (int) dx));
                        params.y = Math.max(dp(24), Math.min(getResources().getDisplayMetrics().heightPixels - overlay.getHeight() - dp(24), originalY + (int) dy));
                        try { windows.updateViewLayout(overlay, params); } catch (IllegalArgumentException ignored) { }
                    }
                }
                // Own the entire gesture from DOWN: View never starts a second long-press timer.
                gestures.onTouchEvent(event);
                if (action == MotionEvent.ACTION_UP && tapped) {
                    tapped = false;
                    target.performClick();
                }
                return true;
            }
        });
    }

    private void status(String value) {
        if (prefs == null || value.equals(lastStatus)) return;
        lastStatus = value;
        prefs.edit().putString("chat_status", value).apply();
        sendBroadcast(new Intent(STATUS_CHANGED).setPackage(getPackageName()));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView text(String content, int size, int color) {
        TextView result = new TextView(this);
        result.setText(content);
        result.setTextSize(size);
        result.setTextColor(color);
        result.setLineSpacing(dp(3), 1f);
        return result;
    }
    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(12);
        button.setAllCaps(false);
        return button;
    }
    private GradientDrawable background(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
}
