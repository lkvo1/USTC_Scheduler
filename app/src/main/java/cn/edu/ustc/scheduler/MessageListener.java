package cn.edu.ustc.scheduler;

import android.app.Notification;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Build;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore;
import cn.edu.ustc.scheduler.feature.listen.ListenApps;
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection;
import cn.edu.ustc.scheduler.feature.triage.NotificationOcr;
import cn.edu.ustc.scheduler.feature.triage.OcrSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.function.BooleanSupplier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import cn.edu.ustc.scheduler.mail.BbSubmissionReceipt;

/** Reads only delivered QQ/WeChat notifications; never opens a chat database or logs message text. */
public final class MessageListener extends NotificationListenerService {
    public static volatile boolean connected;
    private final ExecutorService work = Executors.newSingleThreadExecutor();

    private NotificationOcr ocr;

    @Override public void onCreate() {
        super.onCreate();
        ocr = new NotificationOcr(getApplicationContext());
    }

    @Override public void onListenerConnected() {
        connected=true;
        getSharedPreferences("settings", 0).edit().putBoolean("listener_connected", true).apply();
        sendBroadcast(new android.content.Intent(TaskStore.ACTION_CHANGED).setPackage(getPackageName()));
    }

    @Override public void onListenerDisconnected() {
        connected=false;
        getSharedPreferences("settings", 0).edit().putBoolean("listener_connected", false).apply();
        // Access is still granted; ask to be bound again rather than wait for the user to toggle it.
        ListenerConnection.requestRebind(new android.content.ComponentName(this, MessageListener.class));
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        // Only apps the user picked under "监听的应用" (QQ and WeChat by default).
        if (sbn == null || !ListenApps.isListened(this, sbn.getPackageName())) return;
        if (!getSharedPreferences("settings", 0).getBoolean("auto_import", true)) return;
        Notification notification = sbn.getNotification();
        if (notification == null || (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
        Bundle extras = notification.extras;
        if (extras == null) return;
        String title = chars(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        if (title.isEmpty()) title = chars(extras.getCharSequence(Notification.EXTRA_TITLE));
        title = title.replaceFirst("^\\s*\\[\\d+条(?:新消息)?\\]\\s*", "")
                .replaceFirst("[（(]\\d+条新消息[)）]$", "").trim();
        // Remember the chat (name and time only) so the user can tick it, then honor the allowlist.
        GroupAllowlistStore.recordSeen(this, sbn.getPackageName(), bounded(title, 120), sbn.getPostTime());
        if (!GroupAllowlistStore.shouldImport(this, sbn.getPackageName(), bounded(title, 120))) return;
        String source = label(sbn.getPackageName()) + (title.isEmpty() ? "" : " · " + bounded(title, 120));
        List<DeliveredText> texts;
        try { texts = notificationTexts(notification, sbn.getPostTime()); }
        catch (RuntimeException malformedExtras) { return; }
        String pkg = sbn.getPackageName();
        String conversation = bounded(title, 120);
        BooleanSupplier allowed = () -> getSharedPreferences("settings", 0).getBoolean("auto_import", true)
                && ListenApps.isListened(this, pkg) && GroupAllowlistStore.shouldImport(this, pkg, conversation);
        BooleanSupplier allowImages = () -> OcrSettings.enabled(this) && allowed.getAsBoolean();
        boolean mailPreview = Notification.CATEGORY_EMAIL.equals(notification.category)
                || BbSubmissionReceipt.isMailClient(pkg);
        List<DeliveredText> candidates = new java.util.ArrayList<>(texts);
        boolean receipt = mailPreview && candidates.removeIf(t ->
                BbSubmissionReceipt.preview(conversation, t.text));
        boolean hasPictures = !receipt && ocr.submit(sbn, source, conversation, allowImages);
        if (!candidates.isEmpty() || hasPictures)
            work.execute(() -> importTexts(candidates, source, pkg, conversation, allowed, true));
    }

    private void importTexts(List<DeliveredText> texts, String source, String pkg, String group, BooleanSupplier allowed, boolean countNotification) {
        if (!allowed.getAsBoolean()) return;
        int imported = 0;
        try (TaskStore store = new TaskStore(this)) {
            for (DeliveredText text : texts) {
                try {
                    if (!allowed.getAsBoolean()) break;
                    imported += cn.edu.ustc.scheduler.feature.triage.AiRetries.notice(this, store, text.text, source, text.when, pkg, group, allowed).getAdded();
                } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }
        SharedPreferences preferences = getSharedPreferences("settings", 0);
        preferences.edit()
                .putLong("last_notification_at", System.currentTimeMillis())
                .putInt("notification_count", preferences.getInt("notification_count", 0) + (countNotification ? 1 : 0))
                .putInt("imported_count", preferences.getInt("imported_count", 0) + imported)
                .apply();
        if (imported > 0) {
            try { ReminderReceiver.notifyImported(this, source, imported); }
            catch (RuntimeException ignored) { }
        }
    }

    private String label(String packageName) {
        return ListenApps.label(this, packageName);
    }

    private static List<DeliveredText> notificationTexts(Notification notification, long postedAt) {
        Bundle extras = notification.extras;
        Map<String, DeliveredText> result = new LinkedHashMap<>();
        Parcelable[] messages = Build.VERSION.SDK_INT >= 33
                ? extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class)
                : legacyMessages(extras);
        if (messages != null && Build.VERSION.SDK_INT >= 30) {
            for (Notification.MessagingStyle.Message message : Notification.MessagingStyle.Message.getMessagesFromBundleArray(messages)) {
                long when = message.getTimestamp() > 0 ? message.getTimestamp() : postedAt;
                add(result, chars(message.getText()), when);
            }
        }
        // A bundled notification can contain multiple genuine message lines. Generic counts are ignored.
        if (result.isEmpty()) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) for (CharSequence line : lines) add(result, chars(line), postedAt);
        }
        if (result.isEmpty()) {
            String text = chars(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
            if (text.isEmpty()) text = chars(extras.getCharSequence(Notification.EXTRA_TEXT));
            add(result, text, postedAt);
        }
        return new ArrayList<>(result.values());
    }

    private static void add(Map<String, DeliveredText> result, String text, long when) {
        text = text.trim();
        if (text.isEmpty() || result.size() >= 100) return;
        if (text.matches("(?s)^(?:你有|收到)?\\s*\\[?\\d+\\s*条\\]?\\s*(?:新)?消息[。.!！]?$")) return;
        if (text.equals("新消息") || text.equals("你收到了一条消息") || text.equals("[图片]")
                || text.equals("[语音]") || text.equals("[视频]") || text.equals("[文件]")) return;
        String bounded = bounded(text, 16000);
        long messageTime = when > 0 ? when : System.currentTimeMillis();
        // Identical wording on different days can resolve to different deadlines.
        result.putIfAbsent(bounded + "\u0000" + messageTime, new DeliveredText(bounded, messageTime));
    }

    private static String chars(CharSequence value) { return value == null ? "" : value.toString(); }
    private static String bounded(String text, int length) { return text.length() > length ? text.substring(0, length) : text; }

    @SuppressWarnings("deprecation")
    private static Parcelable[] legacyMessages(Bundle extras) {
        return extras.getParcelableArray(Notification.EXTRA_MESSAGES);
    }

    @Override public void onDestroy() {
        connected=false;
        getSharedPreferences("settings", 0).edit().putBoolean("listener_connected", false).apply();
        ocr.close();
        work.shutdown();
        super.onDestroy();
    }

    private static final class DeliveredText {
        final String text;
        final long when;
        DeliveredText(String text, long when) { this.text = text; this.when = when; }
    }
}
