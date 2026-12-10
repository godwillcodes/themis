package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.LedgerEntry
import java.security.MessageDigest

/*
 * The chat's powers in full detail: what the model may change in the app, how each change is
 * recorded so the owner can see it and undo it, and the extra context (categories, rules, review
 * items, display names) that full detail sends. Pure: the app applies the changes through its
 * repositories ([ChatWriter]); nothing here touches storage.
 */

/** A category the owner can choose: a built-in one or their own. */
data class CategoryChoice(val id: String, val name: String, val group: String, val own: Boolean = false) {
    override fun toString(): String = "CategoryChoice($id)"
}

/** One of the owner's standing answers: every payment with [counterparty] (in [direction], for a person) gets [category]. */
data class ChatRule(val counterparty: String, val name: String?, val direction: String?, val category: String) {
    override fun toString(): String = "ChatRule(hidden)"
}

/** Something the app asks the owner to look at. [id] is what dismiss_review_item takes. */
data class ChatReviewItem(val id: String, val reason: String, val entries: List<TransactionKey>, val dismissed: Boolean) {
    override fun toString(): String = "ChatReviewItem($reason)"
}

/**
 * Who paid for an income entry. [Engine] is the engine's own rule ([IncomeSources.payerOf]: only money
 * paid in has a payer, the name exactly as printed), the one the insights' "Where your money came
 * from" uses, so the chat and the screens name the same payers.
 */
fun interface PayerSource {
    fun payerOf(entry: LedgerEntry): String?

    companion object {
        val ByCounterparty = PayerSource { it.counterpartyName?.trim()?.takeIf { n -> n.isNotEmpty() } }
        val Engine = PayerSource { codes.godwill.themis.core.income.IncomeSources.payerOf(it) }
    }
}

/** What full detail sends besides the ledger itself. Read fresh with each question. */
class ChatExtras(
    val categories: List<CategoryChoice> = BUILT_IN,
    val rules: List<ChatRule> = emptyList(),
    val review: List<ChatReviewItem> = emptyList(),
    /** Display names the owner (or the chat) gave, by counterparty id. The stored data is untouched. */
    val aliases: Map<String, String> = emptyMap(),
    val payers: PayerSource = PayerSource.Engine,
    /** The balance check's answers per account (core BalanceCheck): when last answered, and any "Ask me later". */
    val balanceChecks: List<codes.godwill.themis.core.balances.BalanceCheckRecord> = emptyList(),
    /** Where each payment happened, when the owner turned places on (core PaymentPlaces.byEntry). Empty otherwise. */
    val places: Map<TransactionKey, codes.godwill.themis.core.places.PaymentPlace> = emptyMap(),
) {
    override fun toString(): String = "ChatExtras(hidden)"

    companion object {
        val BUILT_IN: List<CategoryChoice> = (CategoryTree.choices + CategoryTree.headingChoices).map { CategoryChoice(it.id.value, it.name, it.groupName) }
    }
}

/**
 * Short, stable ids for ledger entries ("t3k9x2a"), so the model can name one: a hash of the
 * entry's key (itself a keyed digest or a provider ID, never shown), lengthened where two would
 * collide. The same entry gets the same id in every question while the set of entries is the same.
 */
class EntryIds(entries: List<LedgerEntry>) {
    private val toId = HashMap<TransactionKey, String>()
    private val toKey = HashMap<String, TransactionKey>()

    init {
        val digests = entries.map { it.key }.distinct().sortedBy { it.value }.associateWith { base36(sha(it.value)) }
        var len = MIN_LEN
        while (true) {
            val ids = digests.mapValues { (_, d) -> "t" + d.take(len) }
            if (ids.values.toSet().size == ids.size || len >= MAX_LEN) {
                ids.forEach { (k, id) -> toId[k] = id; toKey.putIfAbsent(id, k) }
                break
            }
            len++
        }
        // Earlier keys an entry was known by find it too.
        for (e in entries) for (a in e.aliases) toId.putIfAbsent(a, toId.getValue(e.key))
    }

    fun idOf(key: TransactionKey): String? = toId[key]

    fun keyOf(id: String): TransactionKey? = toKey[id.trim().lowercase()]

    override fun toString(): String = "EntryIds(${toKey.size})"

    companion object {
        const val MIN_LEN = 6
        const val MAX_LEN = 14
        val PATTERN = Regex("""t[0-9a-z]{$MIN_LEN,$MAX_LEN}""")

        private fun sha(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

        private fun base36(bytes: ByteArray): String = java.math.BigInteger(1, bytes).toString(36).padStart(50, '0')
    }
}

// ---- Changes ------------------------------------------------------------------------------------

/** A change the model asked for, checked: every entry exists, every category is choosable. */
sealed interface WriteRequest {
    /** How many things it changes, for the cap on one question. */
    val size: Int

    data class SetCategory(val entries: List<TransactionKey>, val category: String, val ride: Boolean = false) : WriteRequest {
        override val size get() = entries.size
        override fun toString(): String = "SetCategory(size=$size, hidden)"
    }

    /** A standing rule: every payment with [counterparty] gets [category]; [includeFuture] false labels only the ones there now. */
    data class SetCategoryForAll(
        val counterparty: String,
        val direction: String?,
        val entries: List<TransactionKey>,
        val category: String,
        val includeFuture: Boolean,
    ) : WriteRequest {
        override val size get() = entries.size + (if (includeFuture) 1 else 0)
        override fun toString(): String = "SetCategoryForAll(size=$size, hidden)"
    }

    data class CreateCategory(val name: String, val parent: String?) : WriteRequest {
        override val size get() = 1
        override fun toString(): String = "CreateCategory(size=$size, hidden)"
    }

    data class AddNote(val entry: TransactionKey, val note: String) : WriteRequest {
        override val size get() = 1
        override fun toString(): String = "AddNote(size=$size, hidden)"
    }

    /** [isTransfer] true: a move between the owner's own accounts; false: not one, whatever the engine thought. */
    data class MarkTransfer(val entries: List<TransactionKey>, val isTransfer: Boolean) : WriteRequest {
        override val size get() = entries.size
        override fun toString(): String = "MarkTransfer(size=$size, hidden)"
    }

    data class SetBalance(val account: Provider, val amount: Money, val atMs: Long) : WriteRequest {
        override val size get() = 1
        override fun toString(): String = "SetBalance(size=$size, hidden)"
    }

    data class RenameCounterparty(val counterparty: String, val alias: String?) : WriteRequest {
        override val size get() = 1
        override fun toString(): String = "RenameCounterparty(size=$size, hidden)"
    }

    data class DismissReview(val reviewId: String) : WriteRequest {
        override val size get() = 1
        override fun toString(): String = "DismissReview(size=$size, hidden)"
    }
}

/**
 * How to put one change back. The app records the state before the change, and what the change
 * set ([applied]); undoing writes the earlier state back through the same repositories (every edit
 * is a new row, so nothing is erased), but only where the value is still what the chat set: what
 * the owner (or a later question) changed since is left as it is.
 */
sealed interface UndoStep {
    data class EntryCategory(val key: TransactionKey, val previous: String?, val applied: String?) : UndoStep {
        override fun toString(): String = "UndoStep.EntryCategory(hidden)"
    }
    data class MerchantRule(val counterparty: String, val previous: String?, val applied: String?) : UndoStep {
        override fun toString(): String = "UndoStep.MerchantRule(hidden)"
    }
    /**
     * [applied] is the category the change set; [appliedMode], when known, the mode it set too (mark_ride
     * sets "ask each time" with no category), so Undo can tell the chat's answer from the owner's.
     */
    data class PersonRule(
        val person: String,
        val direction: String,
        val previousMode: String?,
        val previousCategory: String?,
        val applied: String?,
        val appliedMode: String? = null,
    ) : UndoStep {
        override fun toString(): String = "UndoStep.PersonRule(hidden)"
    }
    data class Note(val key: TransactionKey, val previous: String?, val applied: String?) : UndoStep {
        override fun toString(): String = "UndoStep.Note(hidden)"
    }
    data class TransferMark(val key: TransactionKey, val previous: Boolean?, val applied: Boolean?) : UndoStep {
        override fun toString(): String = "UndoStep.TransferMark(hidden)"
    }
    /**
     * The chat confirmed [out] and [into] as one transfer (the engine's own pairing path). [previous]
     * is the owner's answer on the pair before (true confirmed, false not a transfer, null none):
     * undo puts it back, while the chat's confirmation is still the latest answer.
     */
    data class TransferLink(val out: TransactionKey, val into: TransactionKey, val previous: Boolean? = null, val applied: Boolean = true) : UndoStep {
        override fun toString(): String = "UndoStep.TransferLink(hidden)"
    }
    data class BalanceAnchor(val rowId: Long) : UndoStep {
        override fun toString(): String = "UndoStep.BalanceAnchor(hidden)"
    }
    data class Alias(val counterparty: String, val previous: String?, val applied: String?) : UndoStep {
        override fun toString(): String = "UndoStep.Alias(hidden)"
    }
    data class Review(val reviewId: String, val previouslyDismissed: Boolean) : UndoStep {
        override fun toString(): String = "UndoStep.Review(hidden)"
    }
    data class OwnCategory(val id: String) : UndoStep {
        override fun toString(): String = "UndoStep.OwnCategory(hidden)"
    }
}

/**
 * What one step changed, as keys two steps share when they changed the same thing: an entry's
 * category, a rule, a note, an entry's transfer standing, a display name, a review item, a
 * category the chat made, a balance. Used so an older change is not undone over a newer one.
 */
val UndoStep.targets: Set<String>
    get() = targets { it }

/** [UndoStep.targets] with each entry key read through [canonical] (an earlier key to the entry's key now). */
fun UndoStep.targets(canonical: (TransactionKey) -> TransactionKey): Set<String> =
    when (this) {
        is UndoStep.EntryCategory -> setOf("category:" + canonical(key).value)
        is UndoStep.MerchantRule -> setOf("merchant:$counterparty")
        is UndoStep.PersonRule -> setOf("person:$person:$direction")
        is UndoStep.Note -> setOf("note:" + canonical(key).value)
        is UndoStep.TransferMark -> setOf("transfer:" + canonical(key).value)
        is UndoStep.TransferLink -> setOf("transfer:" + canonical(out).value, "transfer:" + canonical(into).value)
        is UndoStep.BalanceAnchor -> setOf("anchor:$rowId")
        is UndoStep.Alias -> setOf("alias:$counterparty")
        is UndoStep.Review -> setOf("review:$reviewId")
        is UndoStep.OwnCategory -> setOf("own:$id")
    }

/** What one change was, in words the chat shows ("Labelled 12 payments as Ride-hailing"). */
enum class ActionKind { LABEL, RULE, CREATE_CATEGORY, NOTE, TRANSFER, NOT_TRANSFER, RIDE, BALANCE, RENAME, DISMISS }

/**
 * One change the chat made, as the owner sees it and can undo it. [count] is how many entries it
 * touched; [subject] is the category, name or account it was about (shown, never sent).
 */
class ChatAction(
    val id: String,
    val kind: ActionKind,
    val count: Int,
    val subject: String?,
    val atMs: Long,
    val entries: List<TransactionKey>,
    val undo: List<UndoStep>,
    val undone: Boolean = false,
) {
    fun undone() = ChatAction(id, kind, count, subject, atMs, entries, undo, undone = true)

    /** Everything this change touched ([UndoStep.targets]). */
    val targets: Set<String> get() = targets { it }

    /** [targets] with entry keys read through [canonical]. */
    fun targets(canonical: (TransactionKey) -> TransactionKey): Set<String> = undo.flatMapTo(HashSet()) { it.targets(canonical) }

    override fun toString(): String = "ChatAction($kind, count=$count, undone=$undone)"

    companion object {
        fun encode(a: ChatAction): JsonValue = Json.obj(
            "id" to Json.str(a.id),
            "kind" to Json.str(a.kind.name),
            "count" to Json.num(a.count.toLong()),
            "subject" to (a.subject?.let { Json.str(it) } ?: JsonValue.Null),
            "at" to Json.str(a.atMs.toString()),
            "entries" to JsonValue.Arr(a.entries.map { Json.str(it.value) }),
            "undo" to JsonValue.Arr(a.undo.map(::encodeStep)),
            "undone" to JsonValue.Bool(a.undone),
        )

        /** Null when it cannot be read whole: an action that cannot be undone exactly is not offered for undo. */
        fun decode(v: JsonValue?): ChatAction? = try {
            val o = (v as JsonValue.Obj).fields
            fun s(k: String) = (o[k] as? JsonValue.Str)?.value
            ChatAction(
                id = s("id")!!,
                kind = ActionKind.valueOf(s("kind")!!),
                count = (o["count"] as JsonValue.Num).text.toInt(),
                subject = s("subject"),
                atMs = s("at")!!.toLong(),
                entries = (o["entries"] as JsonValue.Arr).items.map { TransactionKey.restore((it as JsonValue.Str).value) },
                undo = (o["undo"] as JsonValue.Arr).items.map(::decodeStep),
                undone = (o["undone"] as? JsonValue.Bool)?.value == true,
            )
        } catch (_: RuntimeException) {
            null
        }

        private fun opt(s: String?): JsonValue = s?.let { Json.str(it) } ?: JsonValue.Null

        private fun encodeStep(u: UndoStep): JsonValue = when (u) {
            is UndoStep.EntryCategory -> Json.obj("t" to Json.str("entry_category"), "key" to Json.str(u.key.value), "prev" to opt(u.previous), "set" to opt(u.applied))
            is UndoStep.MerchantRule -> Json.obj("t" to Json.str("merchant_rule"), "cp" to Json.str(u.counterparty), "prev" to opt(u.previous), "set" to opt(u.applied))
            is UndoStep.PersonRule -> Json.obj(
                "t" to Json.str("person_rule"), "cp" to Json.str(u.person), "dir" to Json.str(u.direction),
                "mode" to opt(u.previousMode), "prev" to opt(u.previousCategory), "set" to opt(u.applied), "set_mode" to opt(u.appliedMode),
            )
            is UndoStep.Note -> Json.obj("t" to Json.str("note"), "key" to Json.str(u.key.value), "prev" to opt(u.previous), "set" to opt(u.applied))
            is UndoStep.TransferMark -> Json.obj("t" to Json.str("transfer"), "key" to Json.str(u.key.value), "prev" to (u.previous?.let { JsonValue.Bool(it) } ?: JsonValue.Null), "set" to (u.applied?.let { JsonValue.Bool(it) } ?: JsonValue.Null))
            is UndoStep.TransferLink -> Json.obj(
                "t" to Json.str("transfer_link"), "out" to Json.str(u.out.value), "into" to Json.str(u.into.value),
                "prev" to (u.previous?.let { JsonValue.Bool(it) } ?: JsonValue.Null), "set" to JsonValue.Bool(u.applied),
            )
            is UndoStep.BalanceAnchor -> Json.obj("t" to Json.str("anchor"), "row" to Json.str(u.rowId.toString()))
            is UndoStep.Alias -> Json.obj("t" to Json.str("alias"), "cp" to Json.str(u.counterparty), "prev" to opt(u.previous), "set" to opt(u.applied))
            is UndoStep.Review -> Json.obj("t" to Json.str("review"), "id" to Json.str(u.reviewId), "prev" to JsonValue.Bool(u.previouslyDismissed))
            is UndoStep.OwnCategory -> Json.obj("t" to Json.str("own_category"), "id" to Json.str(u.id))
        }

        private fun decodeStep(v: JsonValue): UndoStep {
            val o = (v as JsonValue.Obj).fields
            fun s(k: String) = (o[k] as? JsonValue.Str)?.value
            fun key() = TransactionKey.restore(s("key")!!)
            return when (s("t")) {
                "entry_category" -> UndoStep.EntryCategory(key(), s("prev"), s("set"))
                "merchant_rule" -> UndoStep.MerchantRule(s("cp")!!, s("prev"), s("set"))
                "person_rule" -> UndoStep.PersonRule(s("cp")!!, s("dir")!!, s("mode"), s("prev"), s("set"), s("set_mode"))
                "note" -> UndoStep.Note(key(), s("prev"), s("set"))
                "transfer" -> UndoStep.TransferMark(key(), (o["prev"] as? JsonValue.Bool)?.value, (o["set"] as? JsonValue.Bool)?.value)
                "transfer_link" -> UndoStep.TransferLink(TransactionKey.restore(s("out")!!), TransactionKey.restore(s("into")!!), (o["prev"] as? JsonValue.Bool)?.value, (o["set"] as? JsonValue.Bool)?.value ?: true)
                "anchor" -> UndoStep.BalanceAnchor(s("row")!!.toLong())
                "alias" -> UndoStep.Alias(s("cp")!!, s("prev"), s("set"))
                "review" -> UndoStep.Review(s("id")!!, (o["prev"] as JsonValue.Bool).value)
                "own_category" -> UndoStep.OwnCategory(s("id")!!)
                else -> throw IllegalArgumentException("unknown step")
            }
        }
    }
}

/** What applying a change came to. */
sealed interface WriteOutcome {
    class Applied(val action: ChatAction) : WriteOutcome {
        override fun toString(): String = "Applied($action)"
    }

    /**
     * Not applied; [reason] goes back to the model as the tool's error. [noTransfer]: entries the
     * question may no longer mark as transfers (a pair refused as one move), so the refusal cannot
     * be undone one entry at a time.
     */
    class Refused(val reason: String, val noTransfer: List<TransactionKey> = emptyList()) : WriteOutcome {
        override fun toString(): String = "Refused"
    }
}

/**
 * Applies the chat's changes through the app's repositories, the same ones the screens use, so
 * every change shows everywhere at once. There is no way here to delete an entry, touch the API
 * key, send data off the phone or change the lock: those are not changes the chat can ask for.
 */
interface ChatWriter {
    suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome

    /** Puts [action] back. False when it could not be undone (nothing changed then). */
    suspend fun undo(action: ChatAction): Boolean

    /** Reads any key an entry has been known by as the entry's key now (a rescan may re-key it). */
    suspend fun canonicalKeys(): (TransactionKey) -> TransactionKey = { it }
}

/** The order changes are undone in. */
object ChatUndoOrder {
    /**
     * A change made after [action] (in [conversationId]), not undone, that touched something [action]
     * touched; null when there is none. Undoing [action] first would put back a value the newer
     * change replaced and leave the owner with neither. In one conversation later means later in
     * it; across conversations, a later time.
     */
    fun newerOverlap(
        conversations: List<ChatConversation>,
        conversationId: String,
        action: ChatAction,
        canonical: (TransactionKey) -> TransactionKey = { it },
    ): ChatAction? {
        val mine = action.targets(canonical)
        if (mine.isEmpty()) return null
        for (c in conversations) {
            val list = c.exchanges.flatMap { it.actions }
            val later = if (c.id == conversationId) {
                val at = list.indexOfFirst { it.id == action.id }
                if (at < 0) list.filter { it.atMs > action.atMs } else list.drop(at + 1)
            } else {
                list.filter { it.atMs > action.atMs }
            }
            later.firstOrNull { !it.undone && it.id != action.id && it.targets(canonical).any { t -> t in mine } }?.let { return it }
        }
        return null
    }
}
