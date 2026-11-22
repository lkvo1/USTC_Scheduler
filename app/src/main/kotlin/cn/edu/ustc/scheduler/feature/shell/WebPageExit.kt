package cn.edu.ustc.scheduler.feature.shell

import android.app.Activity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast

/** A dead renderer cannot be reused. Return the student to the screen that opened the page. */
internal fun Activity.closeCrashedWebPage(view: WebView, message: String): Boolean {
    (view.parent as? ViewGroup)?.removeView(view)
    view.destroy()
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    finish()
    return true
}
