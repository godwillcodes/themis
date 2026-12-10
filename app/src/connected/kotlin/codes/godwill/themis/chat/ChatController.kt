package codes.godwill.themis.chat

import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatWriter
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.ChatStarters
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatUndoOrder
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.chat.StarterSeed
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.DigestText
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestPreferences
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom

/** A conversation in the list: its title and when it was last used. */
data class ChatSummary(val id: String, val title: String, val updatedAtMs: Long, val questions: Int) {
    override fun toString(): String = "ChatSummary(hidden)"
}

/** The question being answered, and the tools the model has called for it so far, in order. */
data class PendingAnswer(val conversationId: String, val question: String, val steps: List<ChatTool>, val actions: List<ChatAction> = emptyList()) {
    override fun toString(): String = "PendingAnswer(steps=${steps.size}, hidden)"
}

/**
 * One payment behind a figure, as the sheet lists it: [amountMinor] is what it adds to the figure
 * (its fee, for a total of fees), or its own amount when the figure is not a sum. [inflow]: money that came in.
 */
data class EntryLine(val key: TransactionKey, val name: String?, val dayMs: Long, val amountMinor: Long, val currency: String, val inflow: Boolean) {
    override fun toString(): String = "EntryLine(hidden)"
}

data class ChatUiState(
    /** False until the keys, the settings and the conversations are read. */
    val ready: Boolean = false,
    val consented: Boolean = false,
    val keys: AiKeyList = AiKeyList.EMPTY,
    val model: DigestModel = DigestModel.DEFAULT,
    val scope: DigestScope = DigestScope.DEFAULT,
    val conversations: List<ChatSummary> = emptyList(),
    /** The conversation on screen; null for a new one. */
    val open: ChatConversation? = null,
    val pending: PendingAnswer? = null,
    val starters: List<StarterSeed> = emptyList(),
    /** A question held while the owner reads what the chat sends; nothing is sent until they agree. */
    val consentFor: String? = null,
    /** A question given back to the composer: the owner stopped it, or it could not be sent. */
    val returnedDraft: String? = null,
    /** Bumped each time [returnedDraft] is set, so the same text can be given back twice. */
    val draftVersion: Int = 0,
    /** The last answer could not be saved on the phone: it is on screen, but will not be there next time. */
    val notKept: Boolean = false,
    /** The last Undo pressed did nothing, and why; cleared by the next Undo or question. */
    val undoNotice: UndoNotice? = null,
) {
    override fun toString(): String = "ChatUiState(hidden)"
}

/** Why an Undo did nothing. */
enum class UndoRefusal {
    /** A newer change, not undone, touched the same thing: that one must be undone first. */
    NEWER_CHANGE,

    /** The change could not be found or put back (its record was not saved, or it was in use). */
    FAILED,
}

/** An Undo of [actionId] that did nothing, and why. */
data class UndoNotice(val actionId: String, val reason: UndoRefusal)

/** What the chat page can ask for. [ChatController] is the real one; screenshot tests pass a stand-in. */
interface ChatActions {
    fun send(question: String)
    fun agree()
    fun decline()
    fun retry()
    fun stop()
    fun draftTaken()
    fun newChat()
    fun openConversation(id: String)
    fun delete(id: String)
    fun deleteAll()
    fun useKey(keyId: String)
    fun setModel(model: DigestModel)
    fun answerOf(conversation: ChatConversation, exchange: ChatExchange): ChatAnswer?
    fun entriesOf(figure: ChatFigure): List<EntryLine>

    /** Puts back one change the chat made ([ChatAction]), through the same repositories. */
    fun undo(conversationId: String, actionId: String) {}
}

/**
 * The chat's state and actions. Nothing leaves the phone except from [send] (and [retry], which
 * sends again a question the owner already sent), and only after the owner has agreed, once, to
 * what the chat sends ([agree]). The data the tools run on is read fresh for each question and
 * never leaves the phone except as the tool results the model asks for.
 */
class ChatController(
    private val scope: CoroutineScope,
    private val source: suspend (nowMs: Long) -> ChatData?,
    private val keys: AiKeyVault,
    private val client: ChatClient,
    private val store: ChatStore,
    private val preferences: ChatPreferences,
    private val ai: DigestPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Applies and undoes the chat's changes; null where changes are not wired (some tests). */
    private val writer: ChatWriter? = null,
) : ChatActions {
    private val mutable = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = mutable.asStateFlow()

    private var work: Job? = null

    /** Every change to the kept conversations goes through here, one at a time. */
    private val storeLock = Mutex()

    /** Bumped by [deleteAll]: an answer begun before it is not saved after it. */
    @Volatile private var generation = 0

    /** The data the tools last ran on, for the starters and the sheet of entries behind a figure. */
    @Volatile private var data: ChatData? = null

    /** Reads the keys, the settings and the conversations, and works out the starters, all on the phone. */
    fun refresh() {
        scope.launch {
            val loaded = try {
                withContext(io) {
                    val scope = ai.scope
                    Loaded(keys.list(), preferences.consented(scope), ai.model, scope, store.all())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Loaded(AiKeyList.EMPTY, false, DigestModel.DEFAULT, DigestScope.DEFAULT, emptyList())
            }
            mutable.update { s ->
                s.copy(
                    ready = true, consented = loaded.consented, keys = loaded.keys, model = loaded.model, scope = loaded.scope,
                    conversations = loaded.conversations.map(::summaryOf),
                    open = s.open?.let { o -> loaded.conversations.firstOrNull { it.id == o.id } ?: o },
                )
            }
            val fresh = try {
                withContext(io) { source(clock()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (fresh != null) {
                data = fresh
                mutable.update { it.copy(starters = ChatStarters.of(fresh, it.scope)) }
            }
        }
    }

    private class Loaded(val keys: AiKeyList, val consented: Boolean, val model: DigestModel, val scope: DigestScope, val conversations: List<ChatConversation>)

    private fun summaryOf(c: ChatConversation) = ChatSummary(c.id, c.title, c.updatedAtMs, c.exchanges.size)

    /**
     * The owner pressed Send. Before they have agreed to what the chat sends, the question is held
     * and the consent is shown: nothing is sent. Otherwise the question is answered.
     */
    override fun send(question: String) {
        val q = question.trim()
        if (q.isEmpty() || mutable.value.pending != null || work?.isActive == true) return
        if (!mutable.value.consented) {
            mutable.update { it.copy(consentFor = q) }
            return
        }
        answer(q, replacingFailed = false)
    }

    /** The owner agreed to what the chat sends: kept, and the held question is sent. */
    override fun agree() {
        val q = mutable.value.consentFor ?: return
        val full = mutable.value.scope == DigestScope.FULL_DETAIL
        mutable.update { it.copy(consented = true, consentFor = null) }
        scope.launch {
            runCatching {
                withContext(io) {
                    preferences.consented = true
                    if (full) preferences.consentedFull = true
                }
            }
        }
        answer(q, replacingFailed = false)
    }

    /** The owner closed the consent without agreeing: nothing is sent, and the question goes back to the composer. */
    override fun decline() {
        val q = mutable.value.consentFor ?: return
        mutable.update { it.copy(consentFor = null, returnedDraft = q, draftVersion = it.draftVersion + 1) }
    }

    /** Sends again the last question of the open conversation, which got no answer. */
    override fun retry() {
        val last = mutable.value.open?.exchanges?.lastOrNull() ?: return
        if (last.answer != null || mutable.value.pending != null) return
        answer(last.question, replacingFailed = true)
    }

    private fun answer(typed: String, replacingFailed: Boolean) {
        val s = mutable.value
        if (!s.consented) return
        // The question as it is sent: what a pasted message holds of numbers, codes and endings is
        // taken out first. It is kept and shown this way, so the bubble is what went.
        // In totals only, what a pasted message holds of numbers, codes and endings is taken out
        // first; in full detail the owner's words go as typed.
        val q = if (s.scope == DigestScope.TOTALS_ONLY) ChatHistory.sendable(typed) else typed.trim()
        val base = s.open ?: ChatConversation(newId(), clock(), emptyList(), FigureBook())
        val conversation = if (replacingFailed) ChatConversation(base.id, base.createdAtMs, base.exchanges.dropLast(1), base.book) else base
        // Changes a failed attempt already made stay applied: their record (and Undo) moves to the retry.
        val carried = if (replacingFailed) base.exchanges.lastOrNull()?.actions.orEmpty() else emptyList()
        mutable.update { it.copy(open = conversation, pending = PendingAnswer(conversation.id, q, emptyList(), carried), undoNotice = null) }
        val started = generation
        val made = java.util.Collections.synchronizedList(ArrayList<ChatAction>())
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        work = scope.launch {
            val askedAt = clock()
            // Each change is kept on the phone as it is made, so its record and Undo survive the app
            // closing before the answer comes: as an interrupted exchange, replaced by the answer.
            fun keep(action: ChatAction) {
                made += action
                val interrupted = ChatExchange(
                    q, askedAt, problem = ChatProblem.INTERRUPTED.name, modelId = s.model.id, totalsOnly = s.scope == DigestScope.TOTALS_ONLY,
                    actions = carried + synchronized(made) { made.toList() },
                )
                val draft = ChatConversation(conversation.id, conversation.createdAtMs, conversation.exchanges + interrupted, conversation.book)
                scope.launch(NonCancellable) {
                    runCatching {
                        storeLock.withLock {
                            if (!done.get() && started == generation) {
                                withContext(io) { store.save(keepUndone(draft, runCatching { store.all().firstOrNull { it.id == draft.id } }.getOrNull())) }
                            }
                        }
                    }
                }
            }
            val asked = try {
                run(conversation, q, Asked(TurnResult.Failed(ChatProblem.NO_KEY, null, 0), s.model, s.scope), s.keys.activeId) { keep(it) }
            } catch (cancelled: CancellationException) {
                val applied = carried + synchronized(made) { made.toList() }
                if (applied.isEmpty()) {
                    // Stopped before anything changed: nothing is kept, and the question goes back to the composer.
                    done.set(true)
                    mutable.update { it.copy(pending = null, returnedDraft = typed, draftVersion = it.draftVersion + 1) }
                } else {
                    // Stopped after the chat changed things: those stay, so their record and Undo are kept.
                    val stopped = ChatExchange(q, askedAt, problem = ChatProblem.STOPPED.name, modelId = s.model.id, totalsOnly = s.scope == DigestScope.TOTALS_ONLY, actions = applied)
                    withContext(NonCancellable) { finish(ChatConversation(conversation.id, conversation.createdAtMs, conversation.exchanges + stopped, conversation.book), started, done) }
                }
                throw cancelled
            }
            if (asked.needsConsent) {
                done.set(true)
                // Nothing was sent: the consent for this detail is shown, holding the question.
                mutable.update { it.copy(pending = null, consented = false, consentFor = typed, open = base.takeIf { b -> b.exchanges.isNotEmpty() }) }
                return@launch
            }
            val result = asked.result
            val model = asked.model
            val totalsOnly = asked.scope == DigestScope.TOTALS_ONLY
            val exchange = when (result) {
                is TurnResult.Answered -> ChatExchange(q, askedAt, answer = result.text, modelId = model.id, costMicroUsd = result.costMicroUsd, toolCalls = result.toolCalls, totalsOnly = totalsOnly, actions = carried + result.actions)
                is TurnResult.Failed -> ChatExchange(q, askedAt, problem = result.problem.name, modelId = model.id, costMicroUsd = result.costMicroUsd, toolCalls = result.toolCalls, totalsOnly = totalsOnly, actions = carried + result.actions)
            }
            val updated = ChatConversation(conversation.id, conversation.createdAtMs, conversation.exchanges + exchange, conversation.book)
            // The answer has come (and been paid for): it is kept and shown even if Stop is pressed now.
            withContext(NonCancellable) { finish(updated, started, done) }
        }
    }

    /** Saves [updated], the question's last word. [done] stops any change still being kept from overwriting it. */
    private suspend fun finish(updated: ChatConversation, started: Int, done: java.util.concurrent.atomic.AtomicBoolean) {
        if (started != generation) {
            // Everything was deleted while this was being answered: nothing comes back.
            mutable.update { it.copy(pending = null) }
            return
        }
        var updated = updated
        val kept = try {
            storeLock.withLock {
                done.set(true)
                if (started == generation) {
                    withContext(io) {
                        // An Undo pressed while this was being answered is kept: the stored copy says which.
                        updated = keepUndone(updated, runCatching { store.all().firstOrNull { it.id == updated.id } }.getOrNull())
                        store.save(updated)
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        }
        val list = try {
            withContext(io) { store.all() }
        } catch (_: Exception) {
            null
        }
        if (started != generation) {
            mutable.update { it.copy(pending = null) }
            return
        }
        mutable.update { st ->
            st.copy(
                open = if (st.open?.id == updated.id || st.open == null) updated else st.open,
                pending = null,
                conversations = list?.map(::summaryOf) ?: (listOf(summaryOf(updated)) + st.conversations.filter { it.id != updated.id }),
                notKept = !kept,
            )
        }
    }

    /** [updated] with every action that [stored] has marked undone marked undone too. */
    private fun keepUndone(updated: ChatConversation, stored: ChatConversation?): ChatConversation {
        val undone = stored?.exchanges.orEmpty().flatMap { it.actions }.filter { it.undone }.map { it.id }.toSet()
        if (undone.isEmpty()) return updated
        return ChatConversation(
            updated.id, updated.createdAtMs,
            updated.exchanges.map { x -> if (x.actions.none { it.id in undone && !it.undone }) x else x.withActions(x.actions.map { if (it.id in undone) it.undone() else it }) },
            updated.book,
        )
    }

    /** How a question went, and the model and detail it was asked with. */
    private class Asked(val result: TurnResult, val model: DigestModel, val scope: DigestScope, val needsConsent: Boolean = false)

    /**
     * Reads the key and the data, then the model and the detail as they are set now (they can
     * change in Settings after the page was opened), then asks. Every failure is a
     * [TurnResult.Failed] with [before]'s model and detail; only cancellation escapes.
     */
    private suspend fun run(conversation: ChatConversation, q: String, before: Asked, keyId: String?, applied: (ChatAction) -> Unit): Asked {
        fun failed(p: ChatProblem) = Asked(TurnResult.Failed(p, null, 0), before.model, before.scope)
        if (keyId == null) return failed(ChatProblem.NO_KEY)
        val key: ApiKey = try {
            withContext(io) { keys.read(keyId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ApiKeyUnavailable) {
            return failed(ChatProblem.KEY_UNREADABLE)
        } catch (_: ApiKeyBusy) {
            return failed(ChatProblem.KEY_BUSY)
        } catch (_: Exception) {
            return failed(ChatProblem.KEY_BUSY)
        } ?: return failed(ChatProblem.NO_KEY)
        val fresh = try {
            withContext(io) { source(clock()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return failed(ChatProblem.NO_DATA)
        data = fresh
        // Read now, not at refresh: a switch to totals only made since then must hold for this question.
        // If they cannot be read, totals only is the safe choice.
        val (model, detail) = try {
            withContext(io) { ai.model to ai.scope }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            before.model to DigestScope.TOTALS_ONLY
        }
        mutable.update { it.copy(model = model, scope = detail) }
        // Switched to full detail since agreeing in totals only: nothing goes until the owner has
        // seen and agreed to what full detail sends.
        val agreed = try {
            withContext(io) { preferences.consented(detail) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!agreed) return Asked(TurnResult.Failed(ChatProblem.NO_KEY, null, 0), model, detail, needsConsent = true)
        val result = try {
            // A question asked in totals only is scrubbed even if it was typed in full detail.
            val sent = if (detail == DigestScope.TOTALS_ONLY) ChatHistory.sendable(q) else q
            ChatTurn(client, model, detail, key, writer).ask(
                conversation, sent, fresh,
                onTool = { tool -> mutable.update { s -> s.pending?.let { p -> s.copy(pending = p.copy(steps = p.steps + tool)) } ?: s } },
                onAction = { action ->
                    applied(action)
                    mutable.update { s -> s.pending?.let { p -> s.copy(pending = p.copy(actions = p.actions + action)) } ?: s } },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            TurnResult.Failed(ChatProblem.BAD_RESPONSE, null, 0)
        } catch (_: StackOverflowError) {
            TurnResult.Failed(ChatProblem.BAD_RESPONSE, null, 0)
        }
        return Asked(result, model, detail)
    }

    /** Stops the question being answered. A request already on its way may still be billed. */
    override fun stop() {
        work?.cancel()
    }

    override fun draftTaken() = mutable.update { it.copy(returnedDraft = null) }

    override fun newChat() {
        if (mutable.value.pending != null) return
        mutable.update { it.copy(open = null) }
    }

    override fun openConversation(id: String) {
        if (mutable.value.pending != null) return
        scope.launch {
            val found = try {
                withContext(io) { store.all().firstOrNull { it.id == id } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@launch
            mutable.update { it.copy(open = found) }
        }
    }

    /** Deletes a conversation from the phone. */
    override fun delete(id: String) {
        if (mutable.value.pending?.conversationId == id) return
        mutable.update { s -> s.copy(conversations = s.conversations.filter { it.id != id }, open = s.open?.takeIf { it.id != id }) }
        scope.launch { runCatching { storeLock.withLock { withContext(io) { store.remove(id) } } } }
    }

    /** Deletes every conversation from the phone. */
    override fun deleteAll() {
        generation++
        work?.cancel()
        mutable.update { it.copy(conversations = emptyList(), open = null, pending = null) }
        scope.launch { runCatching { storeLock.withLock { withContext(io) { store.clear() } } } }
    }

    /** Makes [keyId] the active key, for the chat and the digest alike. */
    override fun useKey(keyId: String) {
        scope.launch {
            val list = try {
                withContext(io) {
                    keys.setActive(keyId)
                    keys.list()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@launch
            }
            mutable.update { it.copy(keys = list) }
        }
    }

    /** The model for the chat and the digest alike: one choice. */
    override fun setModel(model: DigestModel) {
        mutable.update { it.copy(model = model) }
        scope.launch { runCatching { withContext(io) { ai.model = model } } }
    }

    /**
     * Undoes the change [actionId] of conversation [conversationId]: through the writer, then the
     * action is kept marked undone. The record is read from the phone, or, when the answer could not
     * be saved, from the conversation on screen. An action already undone is left alone. Undo is
     * refused while a newer change, not undone, touched the same thing ([ChatUndoOrder]): undoing the
     * older first would bring back a value neither change left. A refusal or a failure is shown.
     */
    override fun undo(conversationId: String, actionId: String) {
        val w = writer ?: return
        mutable.update { it.copy(undoNotice = null) }
        scope.launch {
            fun refuse(reason: UndoRefusal) = mutable.update { it.copy(undoNotice = UndoNotice(actionId, reason)) }
            storeLock.withLock {
                val stored = try {
                    withContext(io) { store.all() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Without the kept conversations a newer change elsewhere cannot be ruled out: nothing is undone.
                    return@withLock refuse(UndoRefusal.FAILED)
                }
                val onScreen = mutable.value.open?.takeIf { it.id == conversationId }
                val fromStore = stored?.firstOrNull { it.id == conversationId }?.takeIf { c -> c.exchanges.any { x -> x.actions.any { it.id == actionId } } }
                val conversation = fromStore ?: onScreen ?: return@withLock refuse(UndoRefusal.FAILED)
                val action = conversation.exchanges.flatMap { it.actions }.firstOrNull { it.id == actionId }
                    ?: return@withLock refuse(UndoRefusal.FAILED)
                if (action.undone) return@withLock
                val all = stored.filter { it.id != conversation.id } + conversation
                // Keys read as the entries' keys now, so a rescan that re-keyed a payment between two changes hides neither.
                val canonical = try {
                    withContext(io) { w.canonicalKeys() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withLock refuse(UndoRefusal.FAILED)
                }
                if (ChatUndoOrder.newerOverlap(all, conversation.id, action, canonical) != null) return@withLock refuse(UndoRefusal.NEWER_CHANGE)
                val ok = try {
                    withContext(io) { w.undo(action) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (!ok) return@withLock refuse(UndoRefusal.FAILED)
                val updated = markUndone(conversation, actionId)
                runCatching { withContext(io) { store.save(updated) } }
                // Only the undone mark changes on screen: the conversation shown may be newer than the
                // kept copy (an answer still coming, kept so far as an interrupted exchange).
                mutable.update { st -> st.copy(open = st.open?.let { o -> if (o.id == conversationId) markUndone(o, actionId) else o }) }
            }
        }
    }

    private fun markUndone(c: ChatConversation, actionId: String) = ChatConversation(
        c.id, c.createdAtMs,
        c.exchanges.map { x -> if (x.actions.none { it.id == actionId }) x else x.withActions(x.actions.map { if (it.id == actionId) it.undone() else it }) },
        c.book,
    )

    /** The answer of [exchange], checked and filled from the conversation's figures. */
    override fun answerOf(conversation: ChatConversation, exchange: ChatExchange): ChatAnswer? = exchange.answer?.let { ChatAnswer.parse(it, conversation.book, exchange.totalsOnly) }

    /** The payments behind [figure], newest first, from the data the tools last ran on. */
    override fun entriesOf(figure: ChatFigure): List<EntryLine> = linesOf(figure, data)

    private fun newId(): String {
        val bytes = ByteArray(9).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** A typical answer: three requests of about four thousand tokens, and a short reply with its thinking. */
        const val TYPICAL_INPUT_TOKENS = 12_000L
        const val TYPICAL_OUTPUT_TOKENS = 1_500L

        /**
         * In full detail every answer also carries the whole ledger: about forty-five thousand
         * tokens for a year or two of history, written to the prompt cache once and read from it
         * on each of the answer's other requests (about two).
         */
        const val TYPICAL_LEDGER_TOKENS = 45_000L

        /** About what one answer costs with [model] in [scope], for the consent and the model choice. */
        fun typicalAnswerMicroUsd(model: DigestModel, scope: DigestScope = DigestScope.FULL_DETAIL): Long =
            if (scope == DigestScope.FULL_DETAIL) {
                // Three requests, priced one by one: the first writes the ledger to the cache, the others read it.
                val input = TYPICAL_INPUT_TOKENS / 3
                val output = TYPICAL_OUTPUT_TOKENS / 3
                CostEstimate.actual(input, output, TYPICAL_LEDGER_TOKENS, 0, model) + 2 * CostEstimate.actual(input, output, 0, TYPICAL_LEDGER_TOKENS, model)
            } else {
                CostEstimate.actual(TYPICAL_INPUT_TOKENS, TYPICAL_OUTPUT_TOKENS, model)
            }

        fun linesOf(figure: ChatFigure, data: ChatData?): List<EntryLine> {
            val ledger = data?.detail?.ledger ?: return emptyList()
            val byKey = HashMap<TransactionKey, codes.godwill.themis.core.engine.LedgerEntry>()
            for (e in ledger.entries) {
                byKey[e.key] = e
                for (a in e.aliases) byKey.putIfAbsent(a, e)
            }
            val lines = figure.entries.mapIndexedNotNull { i, k -> byKey[k]?.let { it to (figure.parts?.get(i) ?: it.amount) } }
            return lines.distinctBy { it.first.key }.sortedByDescending { it.first.occurredAtMs }.map { (e, part) ->
                EntryLine(
                    key = e.key,
                    name = e.counterpartyName?.let { DigestText.scrub(it, DigestText.NAME_CHARS) },
                    dayMs = e.occurredAtMs,
                    amountMinor = part.minorUnits,
                    currency = part.currency,
                    inflow = e.kind in INFLOWS,
                )
            }
        }

        private val INFLOWS = setOf(EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND, EventKind.EVIDENCE_RECEIVED)
    }
}
