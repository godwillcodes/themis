package codes.godwill.themis.digest

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.digest.key.AndroidKeyClipboard
import codes.godwill.themis.digest.key.ApiKeyStore
import codes.godwill.themis.digest.net.AnthropicDigestClient
import codes.godwill.themis.digest.ui.DigestPage
import codes.godwill.themis.digest.ui.DigestSettingsRow
import codes.godwill.themis.ui.format.TimeFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.YearMonth

/** The connected build's digest: the Anthropic client, the key store, and the page. */
object FlavorDigest {
    val client: DigestClient get() = AnthropicDigestClient()

    private var feature: ConnectedDigestFeature? = null

    /** One per process, so a send in progress outlives the activity (a fold, a rotation). */
    @Synchronized
    fun feature(app: Application): DigestFeature = feature ?: ConnectedDigestFeature(app).also { feature = it }
}

private class ConnectedDigestFeature(private val app: Application) : DigestFeature {
    override val available: Boolean = true

    val controller: DigestController by lazy {
        DigestController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            source = ::thisMonth,
            keys = ApiKeyStore.forDevice(app),
            client = AnthropicDigestClient(),
            store = FileDigestStore.forDevice(app),
            preferences = SharedDigestPreferences(app),
            clipboard = AndroidKeyClipboard(app),
        )
    }

    /** This month's insights and headline, from the same repository the Insights tab reads. */
    private suspend fun thisMonth(): DigestInputs {
        val repository = (app as GraphOwner).graph.repository
        val month = YearMonth.from(TimeFormat.date(System.currentTimeMillis()))
        return withTimeoutOrNull(LOAD_TIMEOUT_MS) {
            DigestInputs(repository.insights(month).first(), repository.headline(month).first())
        } ?: throw IllegalStateException("insights not ready")
    }

    @Composable
    override fun SettingsEntry(onOpen: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        DigestSettingsRow(keySaved = state.keySaved, onOpen = onOpen)
    }

    @Composable
    override fun Page(onBack: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        DigestPage(state, controller, onBack)
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 30_000L
    }
}
