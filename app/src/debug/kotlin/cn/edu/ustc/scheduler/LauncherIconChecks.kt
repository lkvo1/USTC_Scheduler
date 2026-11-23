package cn.edu.ustc.scheduler

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.core.graphics.createBitmap
import java.io.File

/** Exports the actual PackageManager icon, including the system launcher mask, for visual checks. */
internal object LauncherIconChecks {
    @JvmStatic fun run(context: Context): String {
        val icon = context.packageManager.getApplicationIcon(context.packageName)
        check(icon is AdaptiveIconDrawable) { "Expected an adaptive launcher icon" }
        if (Build.VERSION.SDK_INT >= 33) checkNotNull(icon.monochrome) { "Missing themed icon" }
        val bitmap = createBitmap(256, 256)
        icon.setBounds(0, 0, bitmap.width, bitmap.height)
        icon.draw(Canvas(bitmap))
        File(context.cacheDir, "launcher-preview.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        return "PASS: launcher_icon (API ${Build.VERSION.SDK_INT})\n"
    }
}
