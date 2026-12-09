package codes.godwill.themis.testing

import android.app.Activity
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.SecureWindow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * The window flag that blocks screenshots, screen recording and the recent-apps preview
 * (SECURE_WINDOW decides; release is currently false, pinned by verifyReleaseBuildConfig), and the
 * recent-apps preview that follows the app lock.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class SecureWindowTest {

    private fun secureFlag(activity: Activity) = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE

    @Test
    fun `a secure window blocks screenshots`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        SecureWindow.apply(activity, secure = true)
        assertEquals(WindowManager.LayoutParams.FLAG_SECURE, secureFlag(activity))
    }

    @Test
    fun `an insecure window allows screenshots`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        SecureWindow.apply(activity, secure = false)
        assertEquals(0, secureFlag(activity))
    }

    @Test
    fun `the recent-apps preview is hidden whenever the lock is on`() {
        assertEquals(true, SecureWindow.recentsHidden(secure = false, lockOn = true))
        assertEquals(false, SecureWindow.recentsHidden(secure = false, lockOn = false))
        assertEquals(true, SecureWindow.recentsHidden(secure = true, lockOn = false))
    }

    @Test
    @Config(sdk = [34])
    fun `following the lock applies and updates on a phone that supports it`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        assertEquals(true, SecureWindow.followLock(activity, lockOn = true, secure = false))
        assertEquals(false, SecureWindow.followLock(activity, lockOn = false, secure = false))
        assertEquals(true, SecureWindow.followLock(activity, lockOn = true, secure = false))
    }
}
