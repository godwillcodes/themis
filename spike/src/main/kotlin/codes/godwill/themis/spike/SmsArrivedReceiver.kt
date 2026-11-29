package codes.godwill.themis.spike

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Records only that an SMS arrived and when. It never reads the message:
 * the real app will query the inbox instead, so each message has one identity.
 */
class SmsArrivedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_COUNT, prefs.getInt(KEY_COUNT, 0) + 1)
            .putLong(KEY_LAST, System.currentTimeMillis())
            .apply()
    }

    companion object {
        const val PREFS = "spike"
        const val KEY_COUNT = "arrivals"
        const val KEY_LAST = "last_arrival"
    }
}
