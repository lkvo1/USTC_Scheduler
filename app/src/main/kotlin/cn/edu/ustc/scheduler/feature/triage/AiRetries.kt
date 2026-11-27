package cn.edu.ustc.scheduler.feature.triage

import android.content.Context
import android.util.Base64
import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import cn.edu.ustc.scheduler.mail.BbSubmissionReceipt
import cn.edu.ustc.scheduler.ReminderReceiver
import cn.edu.ustc.scheduler.Task
import cn.edu.ustc.scheduler.TaskStore
import cn.edu.ustc.scheduler.feature.groups.GroupAllowlistStore
import cn.edu.ustc.scheduler.feature.listen.ListenApps
import cn.edu.ustc.scheduler.feature.listen.ListenerConnection
import cn.edu.ustc.scheduler.feature.mail.MailRepository
import cn.edu.ustc.scheduler.feature.recurring.NotificationSchedules
import cn.edu.ustc.scheduler.feature.recurring.NotificationSchedules.Delivery
import cn.edu.ustc.scheduler.feature.watch.PageChecks
import cn.edu.ustc.scheduler.feature.watch.PageSubscriptions
import cn.edu.ustc.scheduler.triage.TriageMode
import cn.edu.ustc.scheduler.triage.TriageResult
import cn.edu.ustc.scheduler.triage.VisionOcr
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.function.BooleanSupplier

object AiRetries {
    private const val WAITING = "已保存，等待 AI 重试"
    private const val SELECTED_PICTURE = "selectedPicture"
    private const val PICTURE_WAITING = "图片已保存，重试成功后会自动添加日程"
    private val working = ConcurrentHashMap.newKeySet<String>()
    private fun input(kind: String, source: String, at: Long, text: String) =
        JSONObject().put("kind", kind).put("source", source).put("at", at).put("text", text)
    private fun id(data: JSONObject, identity: String = data.getString("text")) =
        TaskStore.deliveryKey(data.getString("kind") + "/" + data.optString("account") + "/" + data.optString("pkg") + "/" + data.getString("source"),
            identity, data.getLong("at"))
    private fun photoId(bytes: ByteArray) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes), Base64.NO_WRAP)
    private fun queue(context: Context, key: String, data: JSONObject): Boolean {
        val fresh = RetryStore.get(context).put(key, data)
        RecognitionRetryJob.schedule(context)
        return fresh
    }

    @JvmStatic fun notice(context: Context, store: TaskStore, text: String, source: String, at: Long,
                          pkg: String, group: String, allowed: BooleanSupplier): Delivery {
        if (TriageService.load(context).mode != TriageMode.LLM) return NotificationSchedules.receive(context, store, text, source, at, allowed)
        val data = input("notice", source, at, text).put("pkg", pkg).put("group", group)
        return auto(context, store, data, id(data), allowed)
    }
    fun mail(context: Context, store: TaskStore, text: String, source: String, at: Long, account: String, note: String, allowed: BooleanSupplier): Delivery {
        if (TriageService.load(context).mode != TriageMode.LLM) return NotificationSchedules.receive(context, store, text, source, at, allowed) {
            listOf(it, note).filter(String::isNotBlank).joinToString("；")
        }
        // MailRepository checks the original subject before MailText removes reply/forward prefixes.
        val data = input("mail", source, at, text).put("account", account).put("note", note).put("receiptChecked", true)
        return auto(context, store, data, id(data), allowed)
    }
    fun picture(context: Context, store: TaskStore, bytes: ByteArray, source: String, at: Long, pkg: String, group: String, allowed: BooleanSupplier): Delivery {
        val data = input("picture", source, at, "").put("pkg", pkg).put("group", group)
            .put("requireAi", TriageService.load(context).mode == TriageMode.LLM)
        val key = id(data, photoId(bytes))
        if (store.importedDelivery(key)) return Delivery(0, "图片已识别")
        data.put("photo", Base64.encodeToString(bytes, Base64.NO_WRAP))
        return auto(context, store, data, key, allowed)
    }

    fun selectedPicture(context: Context, store: TaskStore, bytes: ByteArray, at: Long): Delivery {
        val key = "$SELECTED_PICTURE/${photoId(bytes)}"
        if (store.importedDelivery(key)) return Delivery(0, "这张图片已经处理过了")
        val data = input(SELECTED_PICTURE, "图片日程", at, "")
            .put("photo", Base64.encodeToString(bytes, Base64.NO_WRAP))
        TriageService.load(context).firstTeachingMonday?.let { data.put("firstMonday", it.toString()) }
        return auto(context, store, data, key) { true }
    }

    private fun auto(context: Context, store: TaskStore, data: JSONObject, key: String, allowed: BooleanSupplier): Delivery {
        if (!allowed.asBoolean) return Delivery(0, "已停止导入")
        if (!data.has("photo") && store.importedDelivery(TaskStore.deliveryKey(data.getString("source"), data.getString("text"), data.getLong("at"))))
            return Delivery(0, "这条消息已处理")
        val waiting = if (data.getString("kind") == SELECTED_PICTURE) PICTURE_WAITING else WAITING
        if (!queue(context, key, data) || !working.add(key)) return Delivery(0, waiting)
        try {
            return perform(context, store, data, key, retry = false) { allowed.asBoolean && RetryStore.get(context).exists(key) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return Delivery(0, waiting)
        } catch (_: Exception) {
            RetryStore.get(context).later(key)
            if (data.getString("kind") == SELECTED_PICTURE && RetryStore.get(context).exists(key)) {
                TriageService.record(context, data.getString("source"), TriageResult(emptyList(), TriageMode.LLM, false, waiting, error = waiting))
            }
            return Delivery(0, waiting)
        } finally { working.remove(key) }
    }

    @JvmStatic fun draft(context: Context, text: String, source: String, at: Long) {
        val data = input("draft", source, at, text)
        queue(context, id(data), data)
    }
    internal fun webpage(context: Context, key: String, data: JSONObject) {
        queue(context, "page/${data.getLong("revision")}/$key", data.put("kind", "page"))
    }

    private fun permitted(context: Context, d: JSONObject): Boolean = when (d.getString("kind")) {
        "picture", "notice" -> ListenerConnection.accessGranted(context) && context.getSharedPreferences("settings", 0).getBoolean("auto_import", true) &&
            ListenApps.isListened(context, d.getString("pkg")) && GroupAllowlistStore.shouldImport(context, d.getString("pkg"), d.getString("group")) &&
            (d.getString("kind") != "picture" || OcrSettings.enabled(context))
        "mail" -> MailRepository.load(context).let { it.configured && it.address == d.getString("account") }
        "page" -> PageSubscriptions.get(context, d.getInt("watch"))?.let { it.enabled && it.revision == d.getLong("revision") } == true
        else -> true
    }

    private fun perform(context: Context, store: TaskStore, d: JSONObject, key: String, retry: Boolean, allowed: BooleanSupplier): Delivery {
        val db = RetryStore.get(context)
        val kind = d.getString("kind")
        if (!allowed.asBoolean) return Delivery(0, "已停止导入")
        if (kind == SELECTED_PICTURE) return importSelectedPicture(context, store, db, d, key, allowed)
        if (kind == "mail" && !d.optBoolean("receiptChecked")) {
            val text = d.getString("text")
            val sender = d.getString("source").substringAfter(" · ")
            if (BbSubmissionReceipt.matches(sender, "", text.substringBefore('\n'), text.substringAfter('\n', ""))) {
                db.remove(key)
                return Delivery(0, BbSubmissionReceipt.EXPLANATION)
            }
        }
        if (kind == "page") {
            val added = PageChecks.retry(context, store, d) { check(allowed.asBoolean) }
            db.remove(key)
            return Delivery(added, "已重新识别网页")
        }
        if (kind == "notice" && BbSubmissionReceipt.isMailClient(d.optString("pkg")) &&
            BbSubmissionReceipt.preview(d.optString("group"), d.getString("text"))) {
            db.remove(key)
            return Delivery(0, BbSubmissionReceipt.EXPLANATION)
        }
        val mode = TriageService.load(context).mode
        val requireAi = kind in setOf("notice", "mail", "draft") || d.optBoolean("requireAi", mode == TriageMode.LLM)
        if (requireAi && mode != TriageMode.LLM) throw IllegalStateException("等待启用 AI 识别")
        val source = d.getString("source")
        val at = d.getLong("at")
        var text = d.getString("text")
        if (d.has("photo")) {
            val model = OcrSettings.load(context).model
            check(model.ready)
            val transcribed = VisionOcr().transcribe(model, Base64.decode(d.getString("photo"), Base64.NO_WRAP))
            check(allowed.asBoolean)
            text = listOf(text, transcribed).filter(String::isNotBlank).joinToString("\n")
            d.put("text", text).remove("photo")
            db.replace(key, d)
        }
        if (kind == "draft" || kind == "draftPicture") {
            val result = TriageService.judgePasted(context, text, source, at, requireAi)
            check(result.error == null)
            check(allowed.asBoolean)
            d.put("tasks", JSONArray().apply { result.tasks.forEach { t -> put(JSONObject().put("title", t.title).put("due", t.dueAt)
                .put("notes", t.notes).put("priority", t.priority).put("location", t.eventLocation).put("duration", t.eventDurationMillis)) } })
            db.replace(key, d, ready = true)
            return Delivery(0, "识别结果待确认")
        }
        val result = if (text.isBlank()) Delivery(0, "图片中没有可读文字") else NotificationSchedules.receive(context, store, text, source, at, allowed,
            requireAiSuccess = requireAi || mode == TriageMode.LLM, retry = retry) { listOf(it, d.optString("note")).filter(String::isNotBlank).joinToString("；") }
        check(allowed.asBoolean)
        if (kind == "picture") store.finishDelivery(key, emptyList(), "", source)
        db.remove(key)
        return result
    }

    private fun importSelectedPicture(context: Context, store: TaskStore, db: RetryStore, input: JSONObject,
                                      key: String, allowed: BooleanSupplier): Delivery {
        if (store.importedDelivery(key)) {
            db.remove(key)
            return Delivery(0, "这张图片已经处理过了")
        }
        val source = input.getString("source")
        val result = VisionOcr(zone = CAMPUS_ZONE).schedules(
            OcrSettings.load(context).model, Base64.decode(input.getString("photo"), Base64.NO_WRAP),
            source, input.getLong("at"), input.optString("firstMonday").takeIf(String::isNotEmpty)?.let(LocalDate::parse),
        )
        // Clearing the retry queue while a model is answering must also cancel the pending write.
        val added = synchronized(db) {
            if (!allowed.asBoolean) return Delivery(0, "已停止导入")
            store.finishDelivery(key, result.tasks, "", source).also { db.remove(key) }
        }
        val message = when {
            result.tasks.isEmpty() -> "图片中没有识别到日程"
            added == 0 -> "没有新增日程，重复或已移除的事项已跳过"
            added < result.tasks.size -> "已添加 $added 项日程，跳过 ${result.tasks.size - added} 项"
            else -> "已添加 $added 项日程"
        }
        TriageService.record(context, source, result.copy(explanation = message))
        return Delivery(added, message)
    }

    internal fun drain(context: Context, stopped: () -> Boolean) {
        val db = RetryStore.get(context)
        TaskStore(context).use { store ->
            for (key in db.ids(false, System.currentTimeMillis())) {
                if (stopped() || Thread.currentThread().isInterrupted) break
                retryOne(context, store, key, stopped)
            }
        }
    }

    internal fun retryOne(context: Context, store: TaskStore, key: String, stopped: () -> Boolean) {
        if (!working.add(key)) return
        val db = RetryStore.get(context)
        try {
            val data = db.read(key) ?: return
            if (!permitted(context, data)) { db.remove(key); return }
            val result = perform(context, store, data, key, retry = true) { !stopped() && !Thread.currentThread().isInterrupted && db.exists(key) && permitted(context, data) }
            if (result.added > 0) runCatching { ReminderReceiver.notifyImported(context, data.optString("source", "重新识别"), result.added) }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: Exception) {
            db.later(key)
        } finally { working.remove(key) }
    }

    internal data class Review(val key: String, val text: String, val source: String, val tasks: List<Task>)
    internal fun reviews(context: Context): List<Review> {
        val db = RetryStore.get(context)
        return db.ids(true).mapNotNull { key ->
            val d = db.read(key) ?: return@mapNotNull null
            val rows = d.getJSONArray("tasks")
            Review(key, d.getString("text"), d.getString("source"), (0 until rows.length()).map { i ->
                val r = rows.getJSONObject(i)
                Task().apply { id = java.util.UUID.nameUUIDFromBytes("$key/$i".toByteArray()).toString(); title = r.getString("title"); dueAt = r.getLong("due"); notes = r.optString("notes"); priority = r.optInt("priority", 2)
                    source = d.getString("source"); originalText = d.getString("text"); eventLocation = r.optString("location"); eventDurationMillis = r.optLong("duration") }
            })
        }
    }
}
