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
 * The window flag that blocks screenshots, screen recording and the recent-apps preview. Which
 * builds set it is checked by verifyReleaseBuildConfig in app/build.gradle.kts, on every build.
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
    fun `the debug build's window allows them`() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        SecureWindow.apply(activity, secure = false)
        assertEquals(0, secureFlag(activity))
    }
}
