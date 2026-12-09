package codes.godwill.themis.chat

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import codes.godwill.themis.chat.net.AnthropicChatClient
import codes.godwill.themis.chat.ui.ChatPage
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.digest.SharedDigestPreferences
import codes.godwill.themis.digest.key.AiKeyRing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The connected build's chat: the Anthropic client (raw HTTPS, as the digest), the same keys and
 * model choice as the digest, the conversations kept on the phone, and the page.
 */
object FlavorChat {
    private var feature: ConnectedChatFeature? = null

    /** One per process, so an answer in progress outlives the activity (a fold, a rotation). */
    @Synchronized
    fun feature(app: Application): ChatFeature = feature ?: ConnectedChatFeature(app).also {
        feature = it
        // On every app start: the daily coach's runs are put back in place (KEEP leaves a scheduled one alone).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { codes.godwill.themis.coach.CoachWork.schedule(app, codes.godwill.themis.coach.SharedCoachPreferences(app), replace = false) }
        }
    }

    /** The coach's notification was tapped: the chat page opens on the newest reading. */
    @Volatile internal var coachPending = false

    /** Counts the taps, so a page already showing opens the newest reading too. */
    internal val coachTaps = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun openCoach() {
        coachPending = true
        coachTaps.value++
    }

    /** The app lock changed: a coach reading on show loses its figures when the lock is now on. */
    fun redactShown(context: android.content.Context, redact: Boolean) = codes.godwill.themis.coach.CoachNotifier.redactShown(context, redact)
}

private class ConnectedChatFeature(private val app: Application) : ChatFeature {
    override val available: Boolean = true

    val controller: ChatController by lazy {
        ChatController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            source = { now -> ChatSources.load(app, now) },
            keys = AiKeyRing.forDevice(app),
            client = AnthropicChatClient(),
            store = FileChatStore.forDevice(app),
            preferences = SharedChatPreferences(app),
            ai = SharedDigestPreferences(app),
            writer = RepositoryChatWriter(
                (app as codes.godwill.themis.data.GraphOwner).graph.chatEdits,
                categoryName = { id -> (app as codes.godwill.themis.data.GraphOwner).graph.repository.digestCategoryNames().naming(id)?.name },
            ),
        )
    }

    @Composable
    override fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        val taps by FlavorChat.coachTaps.collectAsStateWithLifecycle()
        LaunchedEffect(taps) {
            if (FlavorChat.coachPending) {
                FlavorChat.coachPending = false
                codes.godwill.themis.coach.SharedCoachPreferences(app).latest?.let(controller::openConversation)
            }
        }
        ChatPage(state, controller, onBack = onBack, onOpenEntry = onOpenEntry, onOpenKeys = onOpenKeys)
    }
}
