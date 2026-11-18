package cn.edu.ustc.scheduler.feature.triage

import android.app.Notification
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.notification.StatusBarNotification
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.core.app.NotificationCompat
import cn.edu.ustc.scheduler.triage.TriageApiException
import cn.edu.ustc.scheduler.triage.VisionOcr
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.function.BiConsumer
import java.util.function.BooleanSupplier

/** Only actual notification pictures are candidates; large icons often contain an avatar. */
class NotificationOcr(private val context: Context) {
    private data class Picture(val at: Long, val jpeg: () -> ByteArray?)
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, ArrayBlockingQueue(6))
    private val reader = VisionOcr()
    // Android often reposts the whole conversation. Keep fingerprints, never the pictures.
    private val processed = LruCache<String, Boolean>(192)

    fun submit(sbn: StatusBarNotification, allowed: BooleanSupplier, onText: BiConsumer<String, Long>): Boolean {
        if (!OcrSettings.enabled(context)) return false
        val pictures = runCatching { pictures(sbn) }.getOrDefault(emptyList())
        if (pictures.isEmpty()) return false
        try {
            worker.execute {
                for (picture in pictures) {
                    if (Thread.currentThread().isInterrupted || !allowed.asBoolean || !OcrSettings.enabled(context)) break
                    try {
                        val config = OcrSettings.load(context)
                        if (!config.enabled || !config.model.ready) break
                        val jpeg = picture.jpeg() ?: throw IllegalArgumentException("unreadable image")
                        val digest = android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(jpeg), android.util.Base64.NO_WRAP)
                        val key = "${sbn.key}/${picture.at}/${config.model.baseUrl}/${config.model.model}/$digest"
                        if (processed.get(key) == true) continue
                        if (!allowed.asBoolean || OcrSettings.load(context) != config) break
                        val text = reader.transcribe(config.model, jpeg)
                        if (!allowed.asBoolean || OcrSettings.load(context) != config) break
                        if (text.isNotEmpty()) onText.accept(text, picture.at)
                        processed.put(key, true)
                        OcrSettings.report(context, if (text.isEmpty()) "上次图片中未读到文字" else "上次图片转录成功")
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    } catch (e: TriageApiException) {
                        OcrSettings.report(context, "图片识别请求失败" + (e.status?.let { "（HTTP $it）" } ?: "") + "，请核对视觉模型配置。")
                    } catch (_: Exception) {
                        OcrSettings.report(context, "图片读取失败或通知附件已失效。")
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            OcrSettings.report(context, "等待识别的图片较多，本条图片未处理。")
            return false
        }
        return true
    }

    fun close() { worker.shutdownNow() }

    @Suppress("DEPRECATION")
    private fun pictures(sbn: StatusBarNotification): List<Picture> {
        val notification = sbn.notification
        val attached = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)?.messages.orEmpty()
            .filter { it.dataMimeType?.startsWith("image/") == true && it.dataUri?.scheme == ContentResolver.SCHEME_CONTENT }
            .map { message -> Picture(message.timestamp.takeIf { it > 0 } ?: sbn.postTime) { readUri(sbn, message.dataUri!!) } }
        if (attached.isNotEmpty()) return attached
        val extras = notification.extras ?: return emptyList()
        val at = notification.`when`.takeIf { it > 0 } ?: sbn.postTime
        val bitmap = extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)
        if (bitmap != null) return listOf(Picture(at) { OcrImages.jpeg(bitmap) })
        if (Build.VERSION.SDK_INT >= 31) {
            val icon = extras.getParcelable<Icon>(Notification.EXTRA_PICTURE_ICON) ?: return emptyList()
            return listOf(Picture(at) {
                when (icon.type) {
                    Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> readUri(sbn, icon.uri)
                    Icon.TYPE_BITMAP, Icon.TYPE_ADAPTIVE_BITMAP -> icon.loadDrawable(context)?.let { drawable ->
                        OcrImages.jpeg(if (drawable is BitmapDrawable) drawable.bitmap else drawable.toBitmap())
                    }
                    else -> null
                }
            })
        }
        return emptyList()
    }

    private fun readUri(sbn: StatusBarNotification, uri: Uri): ByteArray? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        // An arbitrary URI in extras is not authority to read the listener's private providers.
        val authority = uri.authority ?: return null
        val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
        if (owner != sbn.packageName) {
            val uid = if (Build.VERSION.SDK_INT >= 29) sbn.uid else context.packageManager.getApplicationInfo(sbn.packageName, 0).uid
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val access = if (Build.VERSION.SDK_INT >= 35) context.checkContentUriPermissionFull(uri, -1, uid, read)
                else context.checkUriPermission(uri, -1, uid, read)
            if (access != PackageManager.PERMISSION_GRANTED) return null
        }
        return OcrImages.readJpeg(context.contentResolver, uri)
    }
}
