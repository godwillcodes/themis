package codes.godwill.themis.ui.state

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.data.MessageInfo
import codes.godwill.themis.data.OwnerEdits
import codes.godwill.themis.data.ScanStatus
import codes.godwill.themis.data.db.MessageStamp
import codes.godwill.themis.ui.model.MessageReading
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
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.CategoryChoicesUi
import codes.godwill.themis.ui.model.OwnCategoriesUi
import codes.godwill.themis.ui.model.FirstRunUiMapper
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.UnlabelledUi
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.ui.model.UnknownMessageRef
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.notify.QuietHours
import codes.godwill.themis.ui.AppTab
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.PersonRule
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.QuietHoursUi
import codes.godwill.themis.ui.model.SettingsUi
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceCheck
import codes.godwill.themis.core.balances.BalanceCheckRecord
import codes.godwill.themis.ui.model.BalanceCheckUi
import codes.godwill.themis.core.balances.Balances
import codes.godwill.themis.ui.model.BalancesUiMapper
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
    /** Categories, the first-run pass and insights, from the data layer's MeaningSource. */
    val meaning: MeaningData = MeaningData(),
    /** Quiet hours and the weekly summary; null where notifications are not wired. */
    val quietHours: QuietHours? = null,
    val weeklySummary: Boolean? = null,
    /** Every stored message's sender, outcome and time, for the message-reading health screen. */
    val stamps: List<MessageStamp> = emptyList(),
    /** Balances the owner gave for accounts whose texts print none (Absa). */
    val anchors: List<BalanceAnchor> = emptyList(),
    /** When the owner last answered each account's balance check, and any "Ask me later". */
    val checks: List<BalanceCheckRecord> = emptyList(),
    /** How firmly to ask, the daily update and the balance check; null where notifications are not wired. */
    val nudges: codes.godwill.themis.ui.model.NudgesUi? = null,
) {
    fun withMeaning(meaning: MeaningData): AppData =
        AppData(ledger, edits, unknown, templates, status, identityAsked, identity, meaning, quietHours, weeklySummary, stamps, anchors, checks, nudges)

    fun withSettings(
        quietHours: QuietHours?,
        weeklySummary: Boolean?,
        nudges: codes.godwill.themis.ui.model.NudgesUi? = this.nudges,
    ): AppData =
        AppData(ledger, edits, unknown, templates, status, identityAsked, identity, meaning, quietHours, weeklySummary, stamps, anchors, checks, nudges)

    fun withAnchors(anchors: List<BalanceAnchor>): AppData =
        AppData(ledger, edits, unknown, templates, status, identityAsked, identity, meaning, quietHours, weeklySummary, stamps, anchors, checks, nudges)

    override fun toString(): String = "AppData(hidden)"
}

/** What only the screen knows. */
data class AppUi(
    val month: YearMonth,
    val permission: PermissionState,
    /** The transaction whose "what was this for?" sheet is open. */
    val pickerKey: String? = null,
    /** Transactions opened from outside this month's screens (the chat), newest last, a few at most. */
    val shownKeys: List<String> = emptyList(),
    val messagePreview: MessagePreviewUi? = null,
    /** "Your accounts" is open again, from the month screen. */
    val editingAccounts: Boolean = false,
    /** A tab a notification asked for, until the screen has shown it. */
    val openTab: AppTab? = null,
    /** A morning summary's notification asked for the AI digest page, until the screen has shown it. */
    val openDigest: Boolean = false,
    /** A notification asked for the unlabelled list (the round-up), until the screen has shown it. */
    val openUnlabelled: Boolean = false,
    /** A balance check's "Not quite" asked for this account's balance, until the screen has shown it. */
    val openBalance: codes.godwill.themis.ui.model.AccountUi? = null,
    /** The daily coach's notification asked for Ask Themis, until the screen has shown it. */
    val openChat: Boolean = false,
    /** Whether a prompt would be shown now, as last checked by the activity. */
    val notificationsAllowed: Boolean = false,
    val backup: BackupStatusUi = BackupStatusUi.Idle,
    /** A file to restore from is chosen and the passphrase is being asked. */
    val restoreAwaitingPassphrase: Boolean = false,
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

    /**
     * [insightsCache] keeps the mapped insights screen while its inputs are unchanged; the view
     * model passes one it holds, so a change the insights do not read does not map them again.
     */
    fun build(data: AppData, ui: AppUi, allowedSenders: Set<String>, nowMs: Long, insightsCache: InsightsUiCache = InsightsUiCache()): ThemisAppState {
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
        val meaning = data.meaning
        // The data layer's category for each entry of the month (rules and answers), or for an
        // entry behind an insight outside it (last month's side of a comparison), from the same
        // memory the insights used; otherwise the owner's own label. Every stored ID goes through the tree.
        val monthCategories = meaning.monthCategories
        val insightCategories = meaning.insightCategories
        val own = meaning.own
        fun categoryName(id: CategoryId): String = Categories.of(id, own)?.name ?: Categories.display(id.value, own)
        val categoryOf: (LedgerEntry) -> String? = { e ->
            when {
                monthCategories != null && e.key in monthCategories -> monthCategories[e.key]?.let(::categoryName)
                insightCategories != null && e.key in insightCategories -> insightCategories[e.key]?.let(::categoryName)
                else -> data.edits.categoryOf(e)?.let { Categories.display(it, own) }
            }
        }
        val categories: Map<TransactionKey, String> = ledger.entries.mapNotNull { e -> categoryOf(e)?.let { e.key to it } }.toMap()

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
        // And every entry behind an insight, and every unlabelled one, so each opens.
        val insightKeys = meaning.insights?.let { InsightUiMapper.keys(it, meaning.headline.orEmpty()) }.orEmpty()
        val unlabelledKeys = meaning.unlabelled.orEmpty()
        // And the entry a notification asked to label, whatever its month.
        val pickerKeys = listOfNotNull(ui.pickerKey?.let { runCatching { TransactionKey.restore(it) }.getOrNull() })
        // And the entries the chat opened, whatever their month.
        val shownKeys = ui.shownKeys.mapNotNull { runCatching { TransactionKey.restore(it) }.getOrNull() }
        val wanted = (monthKeys + reviewKeys + partners + refunded + insightKeys + unlabelledKeys + pickerKeys + shownKeys).distinct()
        val notRide = data.nudges?.notRide.orEmpty()
        val details = LedgerUiMapper.details(ledger, wanted, { data.templates[it] }, notRide = { it.value in notRide }, categoryOf = categoryOf)
        // An entry's earlier keys, so a selection made before a rebuild (a settlement that has since
        // merged into its hold, say) still opens it.
        val aliases = ledger.entries
            .filter { it.key.value in details }
            .flatMap { e -> e.aliases.map { it.value to e.key.value } }
            .toMap()

        // What the pickers offer: the categories the data gives a reason for, and the owner's own. Nothing invented.
        val catalog = meaning.catalog
        val choices = CategoryChoicesUi(
            groups = catalog?.let(Categories::offered).orEmpty(),
            parents = catalog?.let(Categories::parents).orEmpty(),
            takenNames = Categories.takenNames(own),
        )
        val picker = ui.pickerKey?.let { key ->
            val detail = details[key] ?: return@let null
            val entry = byKey[TransactionKey.restore(detail.row.key)]
            val result = meaning.picker
            if (result != null) {
                val isPerson = result.counterparty?.kind == CounterpartyKind.PERSON
                CategoryPickerUi(
                    PickerSubject.Transaction(detail.row),
                    suggestions = catalog?.let { Categories.suggestions(it.offered(result.suggestions), own) }.orEmpty(),
                    groups = choices.groups,
                    parents = choices.parents,
                    takenNames = choices.takenNames,
                    isPerson = isPerson,
                    selectedId = result.category?.value,
                    // The mode chosen before, so a quick tap keeps it; "always this" for a first answer.
                    personRule = if (isPerson) meaning.pickerPersonMode?.let(::personRule) ?: PersonRule.ALWAYS else null,
                    firstAnswerForPerson = isPerson && meaning.pickerPersonMode == null,
                )
            } else {
                // No data layer answer yet: the owner's most used categories, never one the data gives no reason for.
                val used = data.edits.categoryUse().entries.sortedByDescending { it.value }.mapNotNull { Categories.byId(it.key) }
                CategoryPickerUi(
                    transaction = detail.row,
                    suggestions = used.filter { u -> catalog == null || choices.groups.any { g -> g.children.any { it.id == u.id } } }
                        .distinctBy { it.id }.take(Categories.LIMIT),
                    groups = choices.groups,
                    parents = choices.parents,
                    takenNames = choices.takenNames,
                    isPerson = entry?.kind == EventKind.SEND_TO_PERSON ||
                        (entry?.kind == EventKind.RECEIPT && entry.counterpartyNumber != null),
                    selectedId = entry?.let { data.edits.categoryOf(it) }?.let { Categories.byId(it)?.id },
                )
            }
        }

        val firstRun = meaning.firstRun?.let { plan ->
            FirstRunUiMapper.map(plan, idOf = meaning.groupIdOf, offered = { ids -> catalog?.let { Categories.suggestions(it.offered(ids), own) }.orEmpty() }, nameOf = { g ->
                val dimension = if (g.counterparty.kind == CounterpartyKind.PERSON) Dimension.PERSON else Dimension.MERCHANT
                meaning.subjectName(InsightValue.Subject(dimension, g.counterparty.value))
            })
        }
        val insights: LoadState<InsightsUi> = when {
            meaning.insights != null -> LoadState.Ready(
                insightsCache.get(
                    meaning.insights, meaning.headline, ui.month,
                    // The own categories too: a rename changes the names the insights show.
                    rowsFrom = listOf(ledger, data.edits, meaning.monthCategories, meaning.insightCategories, data.templates, meaning.own),
                    rowOf = { k -> details[k.value]?.row },
                    subjectName = meaning.subjectName,
                ),
            )
            meaning.available -> LoadState.Loading
            else -> LoadState.Failed(FailureReason.INSIGHTS_UNAVAILABLE)
        }
        // Newest first; an entry the ledger no longer has is left out.
        val unlabelled = UnlabelledUi(unlabelledKeys.mapNotNull { details[it.value]?.row }.sortedByDescending { it.occurredAtMs })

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
        val balanceOverview = Balances.overview(ledger, ui.month, nowMs, data.anchors)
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
            insights = insights,
            firstRun = firstRun,
            unlabelled = unlabelled,
            openTab = ui.openTab,
            choices = choices,
            openDigest = ui.openDigest,
            openChat = ui.openChat,
            openUnlabelled = ui.openUnlabelled,
            openBalance = ui.openBalance,
            balances = BalancesUiMapper.map(balanceOverview, nowMs),
            // The figure is "now", whatever month is on screen; core BalanceCheck decides when to ask.
            balanceCheck = BalanceCheck.dueAll(ledger, balanceOverview, data.anchors, data.checks, nowMs).firstOrNull()?.let(BalanceCheckUi::of),
            settings = SettingsUi(
                notificationsAllowed = ui.notificationsAllowed,
                quietHours = data.quietHours?.let { QuietHoursUi(it.enabled, it.startMinute, it.endMinute) },
                weeklySummary = data.weeklySummary,
                nudges = data.nudges,
                backup = ui.backup,
                restoreAwaitingPassphrase = ui.restoreAwaitingPassphrase,
                messageReading = MessageReading.map(
                    data.stamps, allowedSenders, nowMs, ::senderName,
                    unknownWaiting = unknownShown.groupingBy { it.sender }.eachCount(),
                ),
                ownCategories = if (meaning.available) {
                    OwnCategoriesUi(
                        categories = own.active.mapNotNull { Categories.of(it.id, own) },
                        moveTargets = choices.groups,
                        takenNames = choices.takenNames,
                    )
                } else {
                    null
                },
            ),
        )
    }

    fun personRule(mode: PersonMode): PersonRule = when (mode) {
        PersonMode.ALWAYS_THIS -> PersonRule.ALWAYS
        PersonMode.ASK_EACH_TIME -> PersonRule.ASK_EACH_TIME
    }

    fun personMode(rule: PersonRule): PersonMode = when (rule) {
        PersonRule.ALWAYS -> PersonMode.ALWAYS_THIS
        PersonRule.ASK_EACH_TIME -> PersonMode.ASK_EACH_TIME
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
