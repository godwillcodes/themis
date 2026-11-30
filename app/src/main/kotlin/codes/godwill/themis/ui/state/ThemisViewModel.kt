package codes.godwill.themis.ui.state

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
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
import kotlinx.coroutines.CoroutineScope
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
class ThemisViewModel(
    private val repository: LedgerRepository,
    private val allowedSenders: Set<String>,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val ui = MutableStateFlow(
        AppUi(month = YearMonth.from(TimeFormat.date(clock())), permission = PermissionState.NOT_ASKED),
    )

    private val data = combine(
        combine(repository.ledger(), repository.edits(), repository.unknownMessages()) { l, e, u -> Triple(l, e, u) },
        repository.templates(),
        repository.scanStatus(),
        repository.ownIdentityAsked,
        repository.ownIdentity,
    ) { (ledger, edits, unknown), templates, status, asked, identity ->
        AppData(ledger, edits, unknown, templates, status, asked, identity)
    }

    val state: StateFlow<ThemisAppState> = combine(data, ui) { d, u -> AppStateBuilder.build(d, u, allowedSenders, clock()) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ThemisAppState(today = TimeFormat.date(clock())))

    fun setPermission(permission: PermissionState) = ui.update { it.copy(permission = permission) }

    /** The actions the screens call. The two permission actions belong to the activity. */
    fun actions(onAllowSms: () -> Unit, onOpenSettings: () -> Unit) = ThemisActions(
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
        onRequestCategory = { key -> ui.update { it.copy(pickerKey = key) } },
        onCategoryAnswer = { key, answer ->
            ui.update { it.copy(pickerKey = null) }
            launch {
                val tx = TransactionKey.restore(key)
                repository.setCategory(tx, answer.category.id)
                if (answer.note.isNotBlank()) repository.setNote(tx, answer.note)
            }
        },
        onDismissPicker = { ui.update { it.copy(pickerKey = null) } },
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
    )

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

    private fun launch(block: suspend CoroutineScope.() -> Unit) {
        viewModelScope.launch(block = block)
    }

    class Factory(
        private val repository: LedgerRepository,
        private val allowedSenders: Set<String>,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ThemisViewModel(repository, allowedSenders) as T
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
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
