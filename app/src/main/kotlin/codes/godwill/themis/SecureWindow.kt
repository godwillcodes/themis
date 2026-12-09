package codes.godwill.themis

import android.app.Activity
import android.os.Build
import android.view.WindowManager

/**
 * Blocks screenshots, screen recording and the recent-apps preview when BuildConfig.SECURE_WINDOW
 * is true (false in both builds at present, so the owner can show the app off; set it in
 * app/build.gradle.kts). Every activity calls [apply] in onCreate before setting its content.
 *
 * The recent-apps preview is a separate matter: it is the last frame drawn before the app left,
 * which is the unlocked screen. So whenever the app lock is on, [followLock] keeps that frame out
 * of Overview, screenshots allowed or not (Android 13 and later; the owner's phone runs 16).
 */
object SecureWindow {
    fun apply(activity: Activity, secure: Boolean = BuildConfig.SECURE_WINDOW) {
        if (!secure) return
        activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
    }

    /** True when Overview must not show the app's last frame. */
    fun recentsHidden(secure: Boolean, lockOn: Boolean): Boolean = secure || lockOn

    /** Called with the lock's current setting, on start and whenever it changes. Returns what it applied. */
    fun followLock(activity: Activity, lockOn: Boolean, secure: Boolean = BuildConfig.SECURE_WINDOW): Boolean {
        val hide = recentsHidden(secure, lockOn)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!hide)
        return hide
    }
}
