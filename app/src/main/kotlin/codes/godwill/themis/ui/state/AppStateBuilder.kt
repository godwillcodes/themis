package codes.godwill.themis.ui.state

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.data.MessageInfo
import codes.godwill.themis.data.OwnerEdits
import codes.godwill.themis.data.ScanStatus
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.FailureReason
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.MessagePreviewUi
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ScanHealthUi
import codes.godwill.themis.ui.model.ScanProblem
import codes.godwill.themis.ui.model.StarterCategories
import codes.godwill.themis.ui.model.UnknownMessageRef
import java.time.YearMonth

/** What the data layer holds, as last read from the repository's flows. */
class AppData(
    val ledger: Ledger,
    val edits: OwnerEdits,
    val unknown: List<MessageInfo>,
    val templates: Map<MessageKey, String>,
    val status: ScanStatus,
    val identityAsked: Boolean,
    /** The owner's saved accounts, to prefill "Your accounts" when it is opened again. */
    val identity: OwnIdentity? = null,
) {
    override fun toString(): String = "AppData(hidden)"
}

/** What only the screen knows. */
data class AppUi(
    val month: YearMonth,
    val permission: PermissionState,
    /** The transaction whose "what was this for?" sheet is open. */
    val pickerKey: String? = null,
    val messagePreview: MessagePreviewUi? = null,
    /** "Your accounts" is open again, from the month screen. */
    val editingAccounts: Boolean = false,
) {
    override fun toString(): String = "AppUi($month, $permission, hidden)"
}

/**
 * Builds [ThemisAppState] from the repository's data through [LedgerUiMapper]. Pure, so the app's
 * state can be tested against the engine without a screen. Every figure is the engine's.
 */
object AppStateBuilder {

    /** How the allowed senders appear on the phone. Keyed by the normalised sender name. */
    private val SENDER_NAMES = mapOf(
        "airtelmoney" to "AirtelMoney",
        "absabank" to "AbsaBank",
        "pesalink" to "PesaLink",
        "kenya power" to "Kenya Power",
    )

    fun senderName(normalised: String): String = SENDER_NAMES[normalised] ?: normalised

    fun build(data: AppData, ui: AppUi, allowedSenders: Set<String>, nowMs: Long): ThemisAppState {
        val today = TimeFormat.date(nowMs)
        val onboarding = if (ui.permission == PermissionState.GRANTED) {
            null
        } else {
            OnboardingUi(senders = allowedSenders.sorted().map(::senderName), permission = ui.permission)
        }
        val accounts = when {
            onboarding != null -> null
            ui.editingAccounts -> AccountsPromptUi(
                absaEnding = data.identity?.absaEnding.orEmpty(),
                airtelNumber = data.identity?.airtelNumber.orEmpty(),
                isEdit = true,
            )
            !data.identityAsked -> AccountsPromptUi()
            else -> null
        }

        val ledger = data.ledger
        val categories: Map<TransactionKey, String> = ledger.entries
            .mapNotNull { e -> data.edits.categoryOf(e)?.let { e.key to StarterCategories.display(it) } }
            .toMap()

        val unknownShown = data.unknown.filter { !data.edits.isDismissed(LedgerUiMapper.unknownId(it.key)) }
        val hidden = ledger.review.filter { data.edits.resolves(it) }.map { it.id.value }.toSet()
        val review = LedgerUiMapper.review(
            ledger,
            unknownShown.map { UnknownMessageRef(it.key, it.receivedAtMs, senderName(it.sender)) },
            hidden,
        )

        val overview = LedgerUiMapper.overview(
            ledger, ui.month, nowMs, categories, reviewCount = review.count,
        ).copy(canGoBack = ledger.entries.firstOrNull()?.let { YearMonth.from(TimeFormat.date(it.occurredAtMs)) < ui.month } ?: false)

        // Details for every transaction the screens can open: this month's, those under review,
        // and the other side of each (a transfer partner or a refunded payment), one step away.
        val monthKeys = overview.days.flatMap { d -> d.rows.map { TransactionKey.restore(it.key) } }.toSet()
        val reviewKeys = ledger.review.flatMap { it.entries }.toSet()
        val byKey = ledger.entries.associateBy { it.key }
        val partners = ledger.transfers.flatMap { t ->
            val sides = listOfNotNull(t.out, t.into)
            if (sides.any { it in monthKeys || it in reviewKeys }) sides else emptyList()
        }
        val refunded = (monthKeys + reviewKeys).mapNotNull { byKey[it]?.refundOf }
        val wanted = (monthKeys + reviewKeys + partners + refunded).distinct()
        val details = LedgerUiMapper.details(ledger, wanted, { data.templates[it] }) { e ->
            data.edits.categoryOf(e)?.let(StarterCategories::display)
        }
        // An entry's earlier keys, so a selection made before a rebuild (a settlement that has since
        // merged into its hold, say) still opens it.
        val aliases = ledger.entries
            .filter { it.key.value in details }
            .flatMap { e -> e.aliases.map { it.value to e.key.value } }
            .toMap()

        val picker = ui.pickerKey?.let { key ->
            val detail = details[key] ?: return@let null
            val entry = byKey[TransactionKey.restore(detail.row.key)]
            val used = data.edits.categoryUse().entries.sortedByDescending { it.value }.mapNotNull { StarterCategories.byId(it.key) }
            val suggestions = (used + StarterCategories.groups.flatMap { it.children }).distinct().take(3)
            CategoryPickerUi(
                transaction = detail.row,
                suggestions = suggestions,
                groups = StarterCategories.groups,
                isPerson = entry?.kind == EventKind.SEND_TO_PERSON ||
                    (entry?.kind == EventKind.RECEIPT && entry.counterpartyNumber != null),
                selectedId = entry?.let { data.edits.categoryOf(it) },
            )
        }

        val problem = problemOf(data.status.lastResult)
        val loadState: LoadState<MonthOverviewUi> = when {
            ledger.entries.isNotEmpty() -> LoadState.Ready(overview)
            data.status.running || data.status.lastResult == null -> LoadState.Loading
            data.status.lastResult == ScanResult.Kind.NO_PERMISSION && ui.permission == PermissionState.GRANTED ->
                LoadState.Failed(FailureReason.PERMISSION_MISSING)
            problem == ScanProblem.KEY_UNAVAILABLE -> LoadState.Failed(FailureReason.KEY_UNAVAILABLE)
            problem != null -> LoadState.Failed(FailureReason.READ_FAILED)
            data.status.lastResult in FINISHED -> LoadState.Ready(overview)
            // Any other outcome (a cancelled scan, or one this screen does not know yet) settles
            // nothing: keep waiting for the next scan rather than show an empty month as final.
            else -> LoadState.Loading
        }
        val scan = ScanHealthUi(
            lastSuccessAtMs = data.status.lastSuccessAtMs,
            problem = problem,
            running = data.status.running,
        )
        return ThemisAppState(
            onboarding = onboarding,
            accounts = accounts,
            messagePreview = ui.messagePreview,
            overview = loadState,
            review = review,
            details = details,
            picker = picker,
            today = today,
            scan = scan,
            aliases = aliases,
            accountsEditable = onboarding == null,
        )
    }

    /** Outcomes that are a failure of the scan itself. No permission is handled by onboarding. */
    private val FAILURES = setOf(
        ScanResult.Kind.PROVIDER_ERROR, ScanResult.Kind.KEY_UNAVAILABLE, ScanResult.Kind.STORE_FAILED, ScanResult.Kind.LEDGER_FAILED,
    )

    /** Outcomes after which an empty ledger is a true empty month. */
    private val FINISHED = setOf(ScanResult.Kind.OK, ScanResult.Kind.NO_PERMISSION)

    /** The problem the last scan result shows the owner, if it failed. */
    fun problemOf(result: ScanResult.Kind?): ScanProblem? = when {
        result !in FAILURES -> null
        result == ScanResult.Kind.KEY_UNAVAILABLE -> ScanProblem.KEY_UNAVAILABLE
        else -> ScanProblem.READ_FAILED
    }
}
