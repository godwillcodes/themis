package codes.godwill.themis.lock

import android.content.Context
import android.content.SharedPreferences
import codes.godwill.themis.BuildConfig

/**
 * The app lock's settings, in the app's private preferences (excluded from backup like the
 * database): whether it is on, the delay, and whether the "this phone has no screen lock"
 * explanation has been shown. Holds no money and no names.
 *
 * The lock is on by default in the release build ([BuildConfig.APP_LOCK_DEFAULT], checked by
 * the build) and off in the debug build, which holds only made-up data.
 */
class LockSettingsStore(private val prefs: SharedPreferences, private val enabledByDefault: Boolean = BuildConfig.APP_LOCK_DEFAULT) {

    fun policy(): LockPolicy = LockPolicy(
        enabled = prefs.getBoolean(KEY_ENABLED, enabledByDefault),
        delay = LockDelay.of(prefs.getString(KEY_DELAY, null)),
    )

    /** Written at once (commit), so a lock turned on is on even if the process dies straight after. */
    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).commit()
    }

    fun setDelay(delay: LockDelay) {
        prefs.edit().putString(KEY_DELAY, delay.name).commit()
    }

    fun noScreenLockExplained(): Boolean = prefs.getBoolean(KEY_EXPLAINED, false)

    fun markNoScreenLockExplained() {
        prefs.edit().putBoolean(KEY_EXPLAINED, true).apply()
    }

    companion object {
        const val PREFS = "themis_lock"
        private const val KEY_ENABLED = "lock_enabled"
        private const val KEY_DELAY = "lock_delay"
        private const val KEY_EXPLAINED = "no_screen_lock_explained"

        fun forDevice(context: Context) = LockSettingsStore(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
