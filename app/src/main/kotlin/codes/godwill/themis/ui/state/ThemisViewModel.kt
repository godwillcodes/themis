package codes.godwill.themis.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.data.LedgerRepository
import codes.godwill.themis.data.MessageText
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.MessagePreviewUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewItemUi
import codes.godwill.themis.ui.model.ReviewKind
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.ui.screens.CategoryAnswer
import android.content.ContentResolver
import android.net.Uri
import codes.godwill.themis.data.DeepLink
import codes.godwill.themis.export.ImportResult
import codes.godwill.themis.lock.LockDelay
import codes.godwill.themis.notify.QuietHours
import codes.godwill.themis.ui.AppTab
import codes.godwill.themis.ui.model.BackupProblem
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.BalancesUiMapper
import codes.godwill.themis.ui.model.BalanceCheckAnswer
import codes.godwill.themis.ui.model.NudgeLevelUi
import codes.godwill.themis.ui.model.NudgesUi
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
import codes.godwill.themis.ui.screens.SettingsActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow as KFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * Holds the app's state across configuration changes (folding, unfolding, rotating). The state is
 * built from the repository's flows through [AppStateBuilder]; every action goes to the repository.
 * The permission state comes from the activity, which owns the permission request.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThemisViewModel(
    private val repository: LedgerRepository,
    private val allowedSenders: Set<String>,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Categories, the first-run pass and insights. Null until the data layer provides it. */
    private val meaning: MeaningSource? = null,
    /** Builds the insights screen; kept while its inputs are unchanged. Tests count its calls. */
    insightsMapper: InsightsMapper = InsightsMapper(InsightUiMapper::map),
) : ViewModel() {

    private val ui = MutableStateFlow(
        AppUi(month = YearMonth.from(TimeFormat.date(clock())), permission = PermissionState.NOT_ASKED),
    )

    private val insightsCache = InsightsUiCache(insightsMapper)

    private val data = combine(
        combine(repository.ledger(), repository.edits(), repository.unknownMessages()) { l, e, u -> Triple(l, e, u) },
        combine(repository.templates(), repository.messageStamps()) { t, m -> t to m },
        combine(repository.scanStatus(), repository.balanceAnchors(), repository.balanceChecks()) { s, a, c -> Triple(s, a, c) },
        repository.ownIdentityAsked,
        repository.ownIdentity,
    ) { (ledger, edits, unknown), (templates, stamps), (status, anchors, checks), asked, identity ->
        AppData(ledger, edits, unknown, templates, status, asked, identity, stamps = stamps, anchors = anchors, checks = checks)
    }

    /** Quiet hours and the weekly summary, where notifications are wired. */
    private val settings: KFlow<Pair<QuietHours?, Boolean?>> = repository.notifications?.let { c ->
        combine(c.quietHours, c.weeklySummary) { q, w -> Pair<QuietHours?, Boolean?>(q, w) }.orNull().map { it ?: Pair(null, null) }
    } ?: flowOf(Pair(null, null))

    /** How firmly to ask, the daily update and the balance check, where notifications are wired. */
    private val nudges: KFlow<NudgesUi?> = repository.notifications?.let { c ->
        combine(c.nudgeLevel, c.dailyUpdate, c.balanceCheck, c.notRideKeys) { level, (dailyOn, minute), balance, notRide ->
            NudgesUi(NudgeLevelUi.valueOf(level.name), dailyOn, minute, balance, notRide)
        }.orNull()
    } ?: flowOf(null)

    /** Each source starts as null, so a slow calculation never holds the rest of the app back. */
    private fun <T> KFlow<T>.orNull(): KFlow<T?> = map<T, T?> { it }.onStart { emit(null) }

    private val meaningData: KFlow<MeaningData> = if (meaning == null) {
        flowOf(MeaningData())
    } else {
        val monthly = ui.map { it.month }.distinctUntilChanged().flatMapLatest { month ->
            val insights = meaning.insights(month).orNull()
            val headline = meaning.headline(month).orNull()
            // The entries behind the insights, some outside this month, categorised from the same memory.
            val insightCategories = combine(insights, headline) { i, h -> i?.let { InsightUiMapper.keys(it, h.orEmpty()) }.orEmpty() }
                .distinctUntilChanged()
                .flatMapLatest { keys -> meaning.categoriesFor(keys).orNull() }
            combine(meaning.monthCategories(month).orNull(), insights, headline, insightCategories) { c, i, h, ic ->
                MonthMeaning(c, i, h, ic)
            }
        }
        val picker = ui.map { it.pickerKey }.distinctUntilChanged().flatMapLatest { key ->
            if (key == null) {
                flowOf(null to null)
            } else {
                val tx = TransactionKey.restore(key)
                combine(meaning.categoryFor(tx).orNull(), meaning.personModeFor(tx).orNull()) { r, m -> r to m }
            }
        }
        val choices = combine(meaning.catalog().orNull(), meaning.ownCategories()) { c, o -> c to o }
        combine(monthly, picker, meaning.firstRun().orNull(), meaning.unlabelled().orNull(), choices) { m, (p, mode), f, u, (catalog, own) ->
            MeaningData(
                monthCategories = m.categories, insightCategories = m.insightCategories, picker = p, pickerPersonMode = mode,
                firstRun = f, insights = m.insights, headline = m.headline, unlabelled = u,
                subjectName = meaning::subjectName, groupIdOf = meaning::groupIdOf, available = true,
                catalog = catalog, own = own,
            )
        }
    }

    val state: StateFlow<ThemisAppState> = combine(data.combine(meaningData) { d, m -> d.withMeaning(m) }, settings, nudges, ui) { d, (q, w), n, u ->
        AppStateBuilder.build(d.withSettings(q, w, n), u, allowedSenders, clock(), insightsCache)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ThemisAppState(today = TimeFormat.date(clock())))

    /** The backup passphrase, between the passphrase dialog and the system's "save as" picker. Never in saved state. */
    private var pendingBackup: CharArray? = null

    /** The file chosen to restore from, until its passphrase is entered. */
    private var pendingRestore: Uri? = null

    init {
        // A notification's deep link: the picker for its entry, or the insights. Consumed once shown in the state.
        viewModelScope.launch {
            repository.deepLinks.pending.collect { link ->
                when (link) {
                    null -> return@collect
                    is DeepLink.Label -> ui.update { it.copy(pickerKey = link.key.value) }
                    DeepLink.Insights -> ui.update { it.copy(openTab = AppTab.INSIGHTS, pickerKey = null) }
                    DeepLink.Digest -> ui.update { it.copy(openDigest = true, pickerKey = null) }
                    DeepLink.Unlabelled -> ui.update { it.copy(openUnlabelled = true, pickerKey = null) }
                    DeepLink.Today -> ui.update {
                        it.copy(openTab = AppTab.MONTH, month = YearMonth.from(TimeFormat.date(clock())), pickerKey = null)
                    }
                    is DeepLink.Day -> ui.update {
                        it.copy(openTab = AppTab.MONTH, month = YearMonth.from(link.date), pickerKey = null)
                    }
                    is DeepLink.Balance -> ui.update {
                        it.copy(
                            openBalance = BalancesUiMapper.accountOf(link.account),
                            openTab = AppTab.MONTH,
                            month = YearMonth.from(TimeFormat.date(clock())),
                            pickerKey = null,
                        )
                    }
                    DeepLink.Chat -> ui.update { it.copy(openChat = true, pickerKey = null) }
                }
                repository.deepLinks.consume(link)
            }
        }
    }

    fun setPermission(permission: PermissionState) = ui.update { it.copy(permission = permission) }

    /** Reads again whether prompts would be shown; the activity calls it on resume and after the permission dialog. */
    fun refreshNotifications() {
        val allowed = repository.notifications?.canPost() ?: false
        ui.update { it.copy(notificationsAllowed = allowed) }
    }

    /**
     * The actions the screens call. The permission actions and the system's file pickers belong
     * to the activity: [onAllowNotifications], [onCreateBackupFile] (after the passphrase is
     * chosen) and [onOpenBackupFile]; their results come back through [backupFileChosen] and
     * [restoreFileChosen]. [resolver] opens the chosen documents. The app lock's settings belong to
     * the activity's lock: [onAppLock], [onLockDelay], and [onOpenSecuritySettings] for a phone
     * with no screen lock.
     */
    fun actions(
        onAllowSms: () -> Unit,
        onOpenSettings: () -> Unit,
        onAllowNotifications: () -> Unit = {},
        onCreateBackupFile: () -> Unit = {},
        onOpenBackupFile: () -> Unit = {},
        resolver: () -> ContentResolver? = { null },
        onAppLock: (Boolean) -> Unit = {},
        onLockDelay: (LockDelay) -> Unit = {},
        onOpenSecuritySettings: () -> Unit = {},
        onThemeMode: (codes.godwill.themis.ui.theme.ThemeMode) -> Unit = {},
        onSkin: (codes.godwill.themis.ui.theme.Skin) -> Unit = {},
        onMatchWallpaper: (Boolean) -> Unit = {},
    ) = ThemisActions(
        onAllowSms = onAllowSms,
        onOpenSettings = onOpenSettings,
        onRetry = { launch { repository.scanNow(ScanTrigger.MANUAL) } },
        onPreviousMonth = { ui.update { it.copy(month = it.month.minusMonths(1)) } },
        onNextMonth = {
            val current = YearMonth.from(TimeFormat.date(clock()))
            ui.update { if (it.month < current) it.copy(month = it.month.plusMonths(1)) else it }
        },
        onReviewAction = { item, action ->
            if (action == ReviewAction.SHOW_MESSAGE) showMessages(item.messageKeys) else launch { ReviewAnswers.answer(repository, item, action) }
        },
        onNotTransfer = { keys -> launch { repository.markNotTransfers(keys.map(TransactionKey::restore)) } },
        onUndoNotTransfer = { keys -> launch { repository.markTransfers(keys.map(TransactionKey::restore), null) } },
        onRequestCategory = { key -> ui.update { it.copy(pickerKey = key) } },
        onRide = { key ->
            launch {
                meaning?.answerCategory(
                    TransactionKey.restore(key), codes.godwill.themis.core.categories.RIDE_HAILING,
                    codes.godwill.themis.core.categories.PersonMode.ASK_EACH_TIME, null,
                )
            }
        },
        onCategoryAnswer = { key, answer ->
            ui.update { it.copy(pickerKey = null) }
            launch {
                val tx = TransactionKey.restore(key)
                val id = meaning?.let { chosenId(it, answer) }
                if (meaning != null && answer.newCategory != null && id == null) {
                    // Making the category was refused (a name taken meanwhile, say): the sheet opens
                    // again rather than the answer being lost without a word.
                    ui.update { it.copy(pickerKey = key) }
                } else if (meaning != null && id != null) {
                    // For a person the picker always says which: "always this" or "ask each time".
                    meaning.answerCategory(tx, id, answer.rule?.let(AppStateBuilder::personMode), answer.note.ifBlank { null })
                } else if (answer.newCategory == null) {
                    repository.setCategory(tx, answer.category.id)
                    if (answer.note.isNotBlank()) repository.setNote(tx, answer.note)
                }
            }
        },
        onGroupAnswer = { groupId, answer ->
            if (meaning != null) {
                launch { chosenId(meaning, answer)?.let { id -> meaning.answerGroup(groupId, id, answer.rule?.let(AppStateBuilder::personMode)) } }
            }
        },
        onDismissPicker = { ui.update { it.copy(pickerKey = null) } },
        onShowEntry = { key -> ui.update { it.copy(shownKeys = (it.shownKeys - key + key).takeLast(SHOWN_KEYS)) } },
        onSaveAccounts = { absa, airtel ->
            ui.update { it.copy(editingAccounts = false) }
            launch { AccountAnswers.save(repository, absa, airtel) }
        },
        onSkipAccounts = { launch { repository.skipOwnIdentity() } },
        onEditAccounts = { ui.update { it.copy(editingAccounts = true) } },
        onCancelAccounts = { ui.update { it.copy(editingAccounts = false) } },
        onGapReason = { item, reason -> item.gapId?.let { id -> launch { repository.setGapReason(GapId(id), reason.code) } } },
        onChooseTransfer = { out, into ->
            launch { repository.confirmTransferLink(TransactionKey.restore(out), TransactionKey.restore(into), true) }
        },
        onDismissMessage = { ui.update { it.copy(messagePreview = null) } },
        onTabOpened = { ui.update { it.copy(openTab = null, openDigest = false, openUnlabelled = false, openBalance = null, openChat = false) } },
        onSetBalance = { account, amount ->
            val provider = BalancesUiMapper.providerOf(account)
            if (provider in BALANCE_ACCOUNTS) {
                launch {
                    repository.setBalanceAnchor(provider, Money(amount.minor, amount.currency))
                    repository.notifications?.balanceGiven(provider)
                }
            }
        },
        onBalanceCheck = { check, answer ->
            val provider = BalancesUiMapper.providerOf(check.account)
            if (provider in BALANCE_ACCOUNTS) {
                launch {
                    when (answer) {
                        // Only the figure still being asked about: if a new message moved it since the
                        // card was drawn, "Right" was about the old one, and the new question shows instead.
                        BalanceCheckAnswer.RIGHT -> if (state.value.balanceCheck?.let { it.account == check.account && it.amount == check.amount } == true) {
                            repository.confirmBalance(provider, Money(check.amount.minor, check.amount.currency))
                        }
                        BalanceCheckAnswer.NOT_QUITE -> repository.answerBalanceCheck(provider, later = false)
                        BalanceCheckAnswer.LATER -> repository.answerBalanceCheck(provider, later = true)
                    }
                    // Answered in the app: the same question on the notification shade goes too.
                    repository.notifications?.balanceGiven(provider)
                }
            }
        },
        settings = SettingsActions(
            onAllowNotifications = onAllowNotifications,
            onQuietHours = { q ->
                repository.notifications?.setQuietHours(QuietHours(q.enabled, q.startMinute, q.endMinute))
            },
            onWeeklySummary = { on -> repository.notifications?.setWeeklySummary(on) },
            onNudgeLevel = { level -> repository.notifications?.setNudgeLevel(codes.godwill.themis.notify.NudgeLevel.valueOf(level.name)) },
            onDailyUpdate = { on, minute -> repository.notifications?.setDailyUpdate(on, minute) },
            onBalanceCheck = { on -> repository.notifications?.setBalanceCheck(on) },
            onBackup = { passphrase ->
                clearPending()
                pendingBackup = passphrase
                onCreateBackupFile()
            },
            onChooseRestore = {
                clearPending()
                onOpenBackupFile()
            },
            onRestore = { passphrase -> restore(resolver(), passphrase) },
            onCancelRestore = {
                pendingRestore = null
                ui.update { it.copy(restoreAwaitingPassphrase = false) }
            },
            onDismissStatus = { ui.update { if (it.backup.busy) it else it.copy(backup = BackupStatusUi.Idle) } },
            onAppLock = onAppLock,
            onLockDelay = onLockDelay,
            onOpenSecuritySettings = onOpenSecuritySettings,
            onRenameCategory = { id, name ->
                val category = ownId(id)
                if (meaning != null && category != null) launch { meaning.renameOwnCategory(category, name) }
            },
            onDeleteCategory = { id, moveTo ->
                val category = ownId(id)
                val target = moveTo?.let(::choiceId)
                // A move target that is not a category is never read as "leave unlabelled".
                if (meaning != null && category != null && (moveTo == null || target != null)) {
                    launch { meaning.deleteOwnCategory(category, target) }
                }
            },
            onThemeMode = onThemeMode,
            onSkin = onSkin,
            onMatchWallpaper = onMatchWallpaper,
        ),
    )

    /**
     * The category an answer gives: a new own category, made now (null when refused), or the chosen
     * built-in or own one. The data layer checks again that it is choosable.
     */
    private suspend fun chosenId(meaning: MeaningSource, answer: CategoryAnswer): CategoryId? {
        val made = answer.newCategory ?: return choiceId(answer.category.id)
        val parent = made.parentId?.let { runCatching { CategoryId(it) }.getOrNull() ?: return null }
        return meaning.createOwnCategory(made.name, parent)
    }

    /** The system's "save as" picker came back: [uri] is where the owner chose to save, null when they cancelled. */
    fun backupFileChosen(resolver: ContentResolver, uri: Uri?) {
        val passphrase = pendingBackup
        pendingBackup = null
        if (uri == null || passphrase == null) {
            passphrase?.fill('\u0000')
            // A picker result without a passphrase: the process was restarted in between.
            if (uri != null) ui.update { it.copy(backup = BackupStatusUi.Failed(BackupProblem.NOT_SAVED)) }
            return
        }
        ui.update { it.copy(backup = BackupStatusUi.Saving) }
        launch {
            val status = try {
                val result = repository.exportLabelsTo(resolver, uri, passphrase)
                BackupStatusUi.Saved(result.rows, result.includesKey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BackupStatusUi.Failed(BackupProblem.NOT_SAVED)
            } finally {
                passphrase.fill('\u0000')
            }
            ui.update { it.copy(backup = status) }
        }
    }

    /** The system's file picker came back with a backup to restore ([uri]), or null when cancelled. Asks for its passphrase next. */
    fun restoreFileChosen(uri: Uri?) {
        pendingRestore = uri
        ui.update { it.copy(restoreAwaitingPassphrase = uri != null) }
    }

    private fun restore(resolver: ContentResolver?, passphrase: CharArray) {
        val uri = pendingRestore
        pendingRestore = null
        ui.update { it.copy(restoreAwaitingPassphrase = false) }
        if (uri == null || resolver == null) {
            passphrase.fill('\u0000')
            return
        }
        ui.update { it.copy(backup = BackupStatusUi.Restoring) }
        launch {
            val status = try {
                restoreStatus(repository.importLabelsFrom(resolver, uri, passphrase))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BackupStatusUi.Failed(BackupProblem.NOT_A_LABEL_FILE)
            } finally {
                passphrase.fill('\u0000')
            }
            ui.update { it.copy(backup = status) }
        }
    }

    private fun clearPending() {
        pendingBackup?.fill('\u0000')
        pendingBackup = null
        pendingRestore = null
    }

    override fun onCleared() {
        clearPending()
        super.onCleared()
    }

    private fun showMessages(keys: List<String>) {
        if (keys.isEmpty()) return
        ui.update { it.copy(messagePreview = MessagePreviewUi.Loading) }
        launch {
            val texts = keys.map { repository.readMessageText(MessageKey(it)) }
            val preview = when {
                texts.any { it is MessageText.Found } -> MessagePreviewUi.Found(texts.filterIsInstance<MessageText.Found>().map { it.text })
                texts.any { it == MessageText.NoPermission } -> MessagePreviewUi.NoPermission
                texts.any { it == MessageText.Unavailable } -> MessagePreviewUi.Unavailable
                else -> MessagePreviewUi.Gone
            }
            // Only if the owner has not closed the dialog meanwhile.
            ui.update { if (it.messagePreview == MessagePreviewUi.Loading) it.copy(messagePreview = preview) else it }
        }
    }

    /** A built-in choice (an earlier ID read as its successor) or an own category's ID, else null. */
    private fun choiceId(text: String): CategoryId? = CategoryTree.resolve(text) ?: ownId(text)

    private fun ownId(text: String): CategoryId? = runCatching { CategoryId(text) }.getOrNull()?.takeIf(OwnCategories::valid)

    private fun launch(block: suspend CoroutineScope.() -> Unit) {
        viewModelScope.launch(block = block)
    }

    class Factory(
        private val repository: LedgerRepository,
        private val allowedSenders: Set<String>,
        private val meaning: MeaningSource? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ThemisViewModel(repository, allowedSenders, meaning = meaning) as T
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        /** How many entries opened from the chat keep their details loaded: enough to go back and forth. */
        private const val SHOWN_KEYS = 8

        /** What the settings page says about an import. */
        fun restoreStatus(result: ImportResult): BackupStatusUi = when (result) {
            is ImportResult.Imported -> BackupStatusUi.Restored(result.added, result.alreadyPresent, result.keyRestored)
            ImportResult.NotALabelFile -> BackupStatusUi.Failed(BackupProblem.NOT_A_LABEL_FILE)
            ImportResult.NewerVersion -> BackupStatusUi.Failed(BackupProblem.NEWER_VERSION)
            ImportResult.WrongPassphraseOrDamaged -> BackupStatusUi.Failed(BackupProblem.WRONG_PASSPHRASE)
            ImportResult.DifferentInstall -> BackupStatusUi.Failed(BackupProblem.DIFFERENT_INSTALL)
            ImportResult.NotRestored -> BackupStatusUi.Failed(BackupProblem.NOT_RESTORED)
        }
    }
}

/** What saving "Your accounts" asks of the repository: store them and rebuild the ledger with them. */
object AccountAnswers {
    suspend fun save(repository: LedgerRepository, absaEnding: String, airtelNumber: String) {
        val current = repository.currentOwnIdentity()
        repository.setOwnIdentity(
            current.copy(absaEnding = absaEnding.trim().ifBlank { null }, airtelNumber = airtelNumber.trim().ifBlank { null }),
        )
    }
}

/** What each review answer asks of the repository. Show message, choose and add a reason are handled by the screen first. */
object ReviewAnswers {
    suspend fun answer(repository: LedgerRepository, item: ReviewItemUi, action: ReviewAction) {
        val keys = item.entries.map { TransactionKey.restore(it.key) }
        val outs = item.entries.filter { it.flow == Flow.OUT }.map { TransactionKey.restore(it.key) }
        val ins = item.entries.filter { it.flow == Flow.IN }.map { TransactionKey.restore(it.key) }
        val pairs = outs.flatMap { o -> ins.map { i -> o to i } }
        when (action) {
            ReviewAction.CONFIRM_TRANSFER -> when {
                // A probable pair: both sides become one transfer.
                pairs.size == 1 && item.kind != ReviewKind.ONE_SIDED_TRANSFER -> repository.confirmTransferLinks(pairs, true)
                // A one-sided transfer, or a single entry: a transfer to or from an account the app does not read.
                else -> keys.forEach { repository.markAsTransfer(it, true) }
            }
            ReviewAction.NOT_A_TRANSFER -> when {
                pairs.isNotEmpty() -> repository.confirmTransferLinks(pairs, false)
                else -> keys.forEach { repository.markAsTransfer(it, false) }
            }
            ReviewAction.CONFIRM_LINK, ReviewAction.NOT_LINKED -> {
                // The engine names a refund link as (refund, debit).
                if (keys.size == 2) repository.confirmRefundLink(keys[0], keys[1], action == ReviewAction.CONFIRM_LINK)
            }
            ReviewAction.LEAVE_AS_IS -> repository.dismissReview(item.id)
            ReviewAction.EXPLAIN_GAP, ReviewAction.SHOW_MESSAGE, ReviewAction.CHOOSE_ENTRY -> Unit
        }
    }
}

/** The selected month's flows from a [MeaningSource], as last emitted. */
private class MonthMeaning(
    val categories: Map<TransactionKey, CategoryId?>?,
    val insights: AllInsights?,
    val headline: List<Insight>?,
    val insightCategories: Map<TransactionKey, CategoryId?>?,
)
