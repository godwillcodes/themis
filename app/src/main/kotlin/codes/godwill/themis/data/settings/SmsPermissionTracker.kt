package codes.godwill.themis.data.settings

import android.content.SharedPreferences
import android.os.SystemClock

/** Where SMS access stands, as far as the app can tell. */
enum class SmsAccess {
    GRANTED,

    /** Never refused: the dialog has not been answered with a denial yet (a dismissed dialog does not count). */
    NOT_ASKED,

    /** Refused once; Android will still show its dialog. */
    DENIED,

    /**
     * Refused, and Android says no rationale is due. Usually that means "don't ask again", but
     * on Android 11 and later it can also follow a dismissed dialog, so the app keeps offering
     * Allow next to Open settings until [SmsPermissionStatus.permanentConfirmed] is true.
     */
    DENIED_PERMANENTLY,
}

/**
 * @property permanentConfirmed true once a request in the [SmsAccess.DENIED_PERMANENTLY] state
 *   came back refused at once, without Android showing anything. Only settings can grant it then.
 */
data class SmsPermissionStatus(val access: SmsAccess, val permanentConfirmed: Boolean = false)

/**
 * Keeps track of the SMS permission request across launches, so the screens can tell a refusal
 * from a dismissal and a dialog Android will still show from one it will not.
 *
 *  - A result with no entries (the dialog was dismissed, or the request was cut short) changes
 *    nothing. Only a result that contains a denial marks the permission as asked.
 *  - A request answered with a denial sooner than [INSTANT_MS] after it was launched, while no
 *    rationale is due, was answered by Android itself: no dialog appeared. That confirms the
 *    permanent case.
 *  - Being granted clears both, so a permission revoked later in settings starts afresh (Android
 *    clears its own "don't ask again" flag on a revoke too).
 *
 * Only booleans and a timestamp are stored, in the app's private preferences.
 */
class SmsPermissionTracker(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private var launchedAt: Long? = null

    fun status(granted: Boolean, rationaleDue: Boolean): SmsPermissionStatus {
        if (granted) {
            if (prefs.getBoolean(KEY_ASKED, false) || prefs.getBoolean(KEY_CONFIRMED, false)) {
                prefs.edit().remove(KEY_ASKED).remove(KEY_CONFIRMED).apply()
            }
            return SmsPermissionStatus(SmsAccess.GRANTED)
        }
        return when {
            !prefs.getBoolean(KEY_ASKED, false) -> SmsPermissionStatus(SmsAccess.NOT_ASKED)
            rationaleDue -> SmsPermissionStatus(SmsAccess.DENIED)
            else -> SmsPermissionStatus(SmsAccess.DENIED_PERMANENTLY, prefs.getBoolean(KEY_CONFIRMED, false))
        }
    }

    /** Call just before launching the request. */
    fun onLaunch() {
        launchedAt = clock()
    }

    /** Call with the request's result, and whether a rationale is due now that it has come back. */
    fun onResult(results: Map<String, Boolean>, rationaleDue: Boolean) {
        val started = launchedAt
        launchedAt = null
        if (results.isEmpty() || results.values.all { it }) return
        val instant = started != null && clock() - started < INSTANT_MS
        prefs.edit()
            .putBoolean(KEY_ASKED, true)
            .apply { if (instant && !rationaleDue) putBoolean(KEY_CONFIRMED, true) }
            .apply()
    }

    companion object {
        /** Shorter than any person can read and answer the dialog; longer than Android takes to refuse by itself. */
        const val INSTANT_MS = 500L
        const val PREFS = "themis.permission"
        private const val KEY_ASKED = "sms.asked"
        private const val KEY_CONFIRMED = "sms.permanent_confirmed"
    }
}
