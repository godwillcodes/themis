package codes.godwill.themis.digest

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.key.AndroidKeyClipboard
import codes.godwill.themis.digest.net.AnthropicDigestClient
import codes.godwill.themis.digest.ui.DigestPage
import codes.godwill.themis.digest.ui.DigestSettingsRows
import codes.godwill.themis.digest.ui.PageFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.YearMonth

/** The connected build's digest: the Anthropic client, the keys, the page and the morning summaries. */
object FlavorDigest {
    val client: DigestClient get() = AnthropicDigestClient()

    private var feature: ConnectedDigestFeature? = null

    /** One per process, so a send in progress outlives the activity (a fold, a rotation). */
    @Synchronized
    fun feature(app: Application): DigestFeature = feature ?: ConnectedDigestFeature(app).also {
        feature = it
        // On every app start: the morning schedule is put back in place if the owner turned it on (KEEP leaves a running one alone).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { MorningWork.schedule(app, SharedDigestPreferences(app).morning, replace = false) } }
    }

    /** A morning summary's notification was tapped: the next page shown opens on the summaries. */
    fun openSummaries() {
        feature?.focus = PageFocus.SUMMARIES
    }
}

/** What the digest is built from, for the page and the morning worker: the ledger, the owner's edits and the insights. */
object DigestSources {
    private const val LOAD_TIMEOUT_MS = 30_000L

    /**
     * The inputs of a digest of [kind] written at [nowMs]: every entry of the span and the one
     * before, each with its category, the owner's note and labels, and the balances the owner
     * gave; for a month, its insights too.
     */
    suspend fun inputs(context: Context, kind: SummaryKind, nowMs: Long): DigestInputs {
        val repository = (context.applicationContext as GraphOwner).graph.repository
        val period = DigestPeriod.of(kind, DigestPeriod.dateOf(nowMs))
        return withTimeoutOrNull(LOAD_TIMEOUT_MS) {
            val ledger = repository.ledger().first()
            val edits = repository.edits().first()
            var m = YearMonth.from(period.comparison.from)
            val categories = HashMap<TransactionKey, String?>()
            while (!m.isAfter(YearMonth.from(period.to))) {
                repository.monthCategories(m).first().forEach { (k, v) -> categories[k] = v?.value }
                m = m.plusMonths(1)
            }
            val window = ledger.entries.filter { it.occurredAtMs >= period.comparison.fromMs && it.occurredAtMs < period.untilMs }
            val notes = HashMap<TransactionKey, String>()
            val labels = HashMap<TransactionKey, Set<String>>()
            for (e in window) {
                val edit = edits.forEntry(e)
                edit.note?.let { notes[e.key] = it }
                if (edit.labels.isNotEmpty()) labels[e.key] = edit.labels
            }
            val detail = DigestDetail(
                ledger, categoryOf = { categories[it.key] }, notes = notes, labels = labels,
                categoryNames = repository.digestCategoryNames(),
                // The balances the owner gave (Absa prints none), so the digest knows Absa's balance as the card does.
                anchors = repository.balanceAnchors().first(),
            )
            val month = when (kind) {
                SummaryKind.MONTH_SO_FAR, SummaryKind.MONTH -> YearMonth.from(period.from)
                SummaryKind.DAY, SummaryKind.WEEK -> null
            }
            val all = month?.let { repository.insights(it).first() }
            val headline = month?.let { repository.headline(it).first() }.orEmpty()
            DigestInputs(all, headline, detail, period, nowMs)
        } ?: throw IllegalStateException("inputs not ready")
    }
}

private class ConnectedDigestFeature(private val app: Application) : DigestFeature {
    override val available: Boolean = true

    /** Which part of the page to open on: the settings row tapped, or a notification. */
    var focus by mutableStateOf(PageFocus.DIGEST)

    val controller: DigestController by lazy {
        DigestController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            source = { kind -> DigestSources.inputs(app, kind, System.currentTimeMillis()) },
            keys = AiKeyRing.forDevice(app),
            client = AnthropicDigestClient(),
            store = FileDigestStore.forDevice(app),
            preferences = SharedDigestPreferences(app),
            clipboard = AndroidKeyClipboard(app),
            onMorning = { choice -> MorningWork.schedule(app, choice, replace = true) },
        )
    }

    @Composable
    override fun SettingsEntry(onOpen: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        DigestSettingsRows(state, onOpen = { at -> focus = at; onOpen() })
    }

    @Composable
    override fun Page(onBack: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        DigestPage(state, controller, focus, onBack = { focus = PageFocus.DIGEST; onBack() })
    }

    @Composable
    override fun KeysPage(onBack: () -> Unit) {
        val state by controller.state.collectAsStateWithLifecycle()
        // Opened on the keys, so their back arrow leaves the page rather than showing the digest.
        DigestPage(state, controller, PageFocus.KEYS, onBack = onBack)
    }
}
