package codes.godwill.themis.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import codes.godwill.themis.core.TransactionKey

/*
 * The AI chat: what the rest of the app knows about it. Only the interface and the offline answer
 * live here. The chat itself (its client, its tools' runner, its store and its screen) is in
 * src/connected and exists in the connected build only; the offline build gets the no-op in
 * src/offline, which also deletes anything a connected build left behind.
 */

/** Where the connected build keeps the chat on the phone. Shared with the offline build, which deletes it. */
object ChatStorage {
    /** Every conversation (questions, the model's answers, the figures behind them), in no-backup storage. */
    const val CONVERSATIONS_FILE = "chat-conversations.v1.json"

    /** The shared preferences file: whether the owner agreed to what the chat sends. */
    const val PREFERENCES = "chat"

    /** The suffix of the temporary file the conversations are written through. */
    const val TEMP_SUFFIX = ".tmp"

    /** The daily coach's WorkManager runs and notification channel (connected build; the offline build cancels and deletes them). */
    const val COACH_EVENING_WORK = "themis.coach-evening"
    const val COACH_MORNING_WORK = "themis.coach-morning"
    const val COACH_CHANNEL = "daily_coach_secret"

    /** The coach's first channel, private on the lock screen; Android keeps a channel's visibility, so it is replaced, not changed. */
    const val LEGACY_COACH_CHANNEL = "daily_coach"

    /** Conversations the daily coach wrote start with this; the store caps them apart from the owner's own. */
    const val COACH_ID_PREFIX = "coach-"
}

/** The intent action of the daily coach's notification (connected build): opens Ask Themis on the newest reading. */
object ChatLinks {
    const val ACTION_COACH = "codes.godwill.themis.action.COACH"
}

/** The chat as the rest of the app sees it: one page. */
interface ChatFeature {
    /** False in the offline build: no entry, no page. */
    val available: Boolean

    /**
     * The chat page, full screen, with its own top bar. [onBack] is null when the chat is a
     * destination of its own (no back arrow). [onOpenEntry] opens one ledger entry (a payment
     * behind a figure). [onOpenKeys] opens the AI key settings, for an owner with no key yet.
     */
    @Composable
    fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit)
}

/** No chat: the offline build, previews and tests. Shows nothing. */
object NoChat : ChatFeature {
    override val available: Boolean = false

    @Composable
    override fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit) = Unit
}

/** The build's chat; [NoChat] unless the activity provides the connected one. */
val LocalChat = staticCompositionLocalOf<ChatFeature> { NoChat }
