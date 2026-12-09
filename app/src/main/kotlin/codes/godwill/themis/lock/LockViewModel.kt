package codes.godwill.themis.lock

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import codes.godwill.themis.notify.AndroidPromptPoster

/**
 * Keeps the [AppLockController] across a fold, an unfold or a rotation. A new activity after the
 * old one finished, or a new process, gets a new controller, which starts locked (a cold start).
 */
class LockViewModel(val controller: AppLockController) : ViewModel() {

    class Factory(context: Context) : ViewModelProvider.Factory {
        private val app = context.applicationContext

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val keyguard = app.getSystemService(KeyguardManager::class.java)
            // A phone without a keyguard service (none is known) counts as having no screen lock:
            // the app then stays open rather than lock its owner out.
            val controller = AppLockController(
                store = LockSettingsStore.forDevice(app),
                deviceSecure = { keyguard?.isDeviceSecure ?: false },
                now = SystemClock::elapsedRealtime,
            )
            return LockViewModel(controller) as T
        }
    }
}

/** Reads what a notification's intent asks to open. Anything else opens nothing. */
object IntentLinks {
    fun from(intent: Intent?): IncomingLink? = when (intent?.action) {
        AndroidPromptPoster.ACTION_LABEL -> intent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)?.let { token ->
            val id = intent.getIntExtra(AndroidPromptPoster.EXTRA_NOTIFICATION_ID, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
            IncomingLink.Label(token, id)
        }
        AndroidPromptPoster.ACTION_INSIGHTS -> IncomingLink.Insights
        AndroidPromptPoster.ACTION_UNLABELLED -> IncomingLink.Unlabelled
        AndroidPromptPoster.ACTION_TODAY -> IncomingLink.Today
        // Only an account that carries a balance: anything else (the activity is exported) opens nothing.
        AndroidPromptPoster.ACTION_BALANCE -> intent.getStringExtra(AndroidPromptPoster.EXTRA_ACCOUNT)
            ?.takeIf { name -> codes.godwill.themis.core.balances.BALANCE_ACCOUNTS.any { it.name == name } }
            ?.let(IncomingLink::Balance)
        codes.godwill.themis.digest.DigestLinks.ACTION_SUMMARIES -> IncomingLink.Summaries
        codes.godwill.themis.chat.ChatLinks.ACTION_COACH -> IncomingLink.Coach
        else -> null
    }
}

/**
 * The link waiting behind the lock, in the activity's saved state, so a notification tap is not
 * lost when Android kills the process while the app is in the background and locked. A prompt's
 * link is kept as its opaque token (never a transaction key) and its notification id.
 */
object SavedLinks {
    private const val KEY_KIND = "codes.godwill.themis.lock.PENDING_KIND"
    private const val KEY_TOKEN = "codes.godwill.themis.lock.PENDING_TOKEN"
    private const val KEY_NOTIFICATION_ID = "codes.godwill.themis.lock.PENDING_NOTIFICATION_ID"
    private const val KIND_LABEL = "label"
    private const val KIND_INSIGHTS = "insights"
    private const val KIND_SUMMARIES = "summaries"
    private const val KIND_UNLABELLED = "unlabelled"
    private const val KIND_TODAY = "today"
    private const val KIND_BALANCE = "balance"
    private const val KEY_ACCOUNT = "codes.godwill.themis.lock.PENDING_ACCOUNT"
    private const val KIND_COACH = "coach"

    fun save(link: IncomingLink?, out: Bundle) {
        when (link) {
            null -> out.remove(KEY_KIND)
            is IncomingLink.Label -> {
                out.putString(KEY_KIND, KIND_LABEL)
                out.putString(KEY_TOKEN, link.token)
                link.notificationId?.let { out.putInt(KEY_NOTIFICATION_ID, it) } ?: out.remove(KEY_NOTIFICATION_ID)
            }
            IncomingLink.Insights -> out.putString(KEY_KIND, KIND_INSIGHTS)
            IncomingLink.Summaries -> out.putString(KEY_KIND, KIND_SUMMARIES)
            IncomingLink.Unlabelled -> out.putString(KEY_KIND, KIND_UNLABELLED)
            IncomingLink.Today -> out.putString(KEY_KIND, KIND_TODAY)
            is IncomingLink.Balance -> {
                out.putString(KEY_KIND, KIND_BALANCE)
                out.putString(KEY_ACCOUNT, link.account)
            }
            IncomingLink.Coach -> out.putString(KEY_KIND, KIND_COACH)
        }
    }

    fun restore(saved: Bundle?): IncomingLink? = when (saved?.getString(KEY_KIND)) {
        KIND_LABEL -> saved.getString(KEY_TOKEN)?.let { token ->
            IncomingLink.Label(token, if (saved.containsKey(KEY_NOTIFICATION_ID)) saved.getInt(KEY_NOTIFICATION_ID) else null)
        }
        KIND_INSIGHTS -> IncomingLink.Insights
        KIND_SUMMARIES -> IncomingLink.Summaries
        KIND_UNLABELLED -> IncomingLink.Unlabelled
        KIND_TODAY -> IncomingLink.Today
        KIND_BALANCE -> saved.getString(KEY_ACCOUNT)?.let(IncomingLink::Balance)
        KIND_COACH -> IncomingLink.Coach
        else -> null
    }
}
