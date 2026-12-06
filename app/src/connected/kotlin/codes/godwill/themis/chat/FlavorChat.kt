package codes.godwill.themis.chat

import android.app.Application
import androidx.compose.runtime.Composable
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

/**
 * The connected build's chat: the Anthropic client (raw HTTPS, as the digest), the same keys and
 * model choice as the digest, the conversations kept on the phone, and the page.
 */
object FlavorChat {
    private var feature: ConnectedChatFeature? = null

    /** One per process, so an answer in progress outlives the activity (a fold, a rotation). */
    @Synchronized
    fun feature(app: Application): ChatFeature = feature ?: ConnectedChatFeature(app).also { feature = it }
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
        )
    }

    @Composable
    override fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        ChatPage(state, controller, onBack = onBack, onOpenEntry = onOpenEntry, onOpenKeys = onOpenKeys)
    }
}
