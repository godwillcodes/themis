package codes.godwill.themis

import android.app.Activity
import android.os.Build
import android.view.WindowManager

/**
 * The release build blocks screenshots, screen recording and the recent-apps preview from the
 * first install; the debug build, which holds only made-up data, allows them. Every activity
 * calls [apply] in onCreate before setting its content.
 */
object SecureWindow {
    fun apply(activity: Activity, secure: Boolean = BuildConfig.SECURE_WINDOW) {
        if (!secure) return
        activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // Android 13 and later: also keep the last frame out of the recent-apps screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
    }
}
