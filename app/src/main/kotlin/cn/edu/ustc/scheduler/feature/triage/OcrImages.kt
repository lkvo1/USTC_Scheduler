package cn.edu.ustc.scheduler.feature.triage

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import kotlin.math.max

internal object OcrImages {
    private const val EDGE = 1920

    fun readJpeg(resolver: ContentResolver, uri: Uri): ByteArray? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth < 1 || bounds.outHeight < 1) return null
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / options.inSampleSize > EDGE) {
            options.inSampleSize *= 2
        }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return try { jpeg(bitmap) } finally { bitmap.recycle() }
    }

    fun jpeg(bitmap: Bitmap): ByteArray {
        val longest = max(bitmap.width, bitmap.height)
        val scaled = if (longest <= EDGE) bitmap else bitmap.scale(
            max(1, (bitmap.width.toLong() * EDGE / longest).toInt()),
            max(1, (bitmap.height.toLong() * EDGE / longest).toInt()),
        )
        return try {
            ByteArrayOutputStream().use { output ->
                check(scaled.compress(Bitmap.CompressFormat.JPEG, 88, output))
                output.toByteArray()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }
}
