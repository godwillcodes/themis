package codes.godwill.themis.data

import androidx.room.withTransaction
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.AskDecision
import codes.godwill.themis.core.categories.Catalog
import codes.godwill.themis.core.categories.CategoryCatalog
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.data.db.OwnCategoryRow
import codes.godwill.themis.data.db.ownCategorySet
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.PersonKey
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.categories.Prompt
import codes.godwill.themis.core.categories.PromptHistory
import codes.godwill.themis.core.categories.categorise
import codes.godwill.themis.core.categories.firstRunPlan
import codes.godwill.themis.core.categories.seenAtMs
import codes.godwill.themis.core.categories.shouldAsk
import codes.godwill.themis.core.digest.CategoryNaming
import codes.godwill.themis.core.digest.DigestCategoryNames
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.FailedAttempt
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.data.db.AnswerHistoryRow
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.MerchantAnswerRow
import codes.godwill.themis.data.db.MetaRow
import codes.godwill.themis.data.db.NoteEditRow
import codes.godwill.themis.data.db.PersonAnswerRow
import codes.godwill.themis.data.db.PromptRow
import codes.godwill.themis.data.db.PromptTokenRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.categoryMemory
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.toEntry
import codes.godwill.themis.data.db.promptHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.time.YearMonth
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The owner's categories: what each entry means, what was asked, and the insights built on them.
 * Reads the derived ledger and the append-only memory tables; writes only memory and edit rows.
 * The screens reach it through [LedgerRepository], which keeps the names the UI codes against.
 *
 * A category answer never needs a ledger rebuild: categories are not an input to the engine, so
 * every flow here recombines the stored ledger with the memory as soon as a row is added.
 */
class CategoryStore(
    private val db: ThemisDatabase,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
) {
    // ---- Memory and history ----------------------------------------------------------------------

    /**
     * The owner's category memory, rebuilt on every change to its tables, to the entries' aliases
     * or to the owner's own categories (a label with a deleted own category is no label).
     */
    fun memory(): Flow<CategoryMemory> {
        val m = db.memory()
        val rows = combine(db.edits().categories(), m.merchants(), m.people(), m.history()) { c, mer, p, h -> MemoryRows(c, mer, p, h) }
        return combine(rows, db.ledger().aliases(), ownCategories()) { r, a, own ->
            categoryMemory(r.categories, r.merchants, r.people, r.history, a, own)
        }
    }

    private class MemoryRows(
        val categories: List<CategoryEditRow>,
        val merchants: List<MerchantAnswerRow>,
        val people: List<PersonAnswerRow>,
        val history: List<AnswerHistoryRow>,
    ) {
        override fun toString(): String = "MemoryRows(hidden)"
    }

    suspend fun currentMemory(): CategoryMemory = db.withTransaction {
        val m = db.memory()
        categoryMemory(db.edits().allCategories(), m.allMerchants(), m.allPeople(), m.allHistory(), db.ledger().allAliases(), currentOwn())
    }

    // ---- The owner's own categories and what is offered -----------------------------------------------

    /** The owner's own categories, on every change. Also kept for [subjectName]. */
    fun ownCategories(): Flow<OwnCategorySet> = db.memory().ownCategories().map { rows -> ownCategorySet(rows).also { own = it } }

    suspend fun currentOwn(): OwnCategorySet = ownCategorySet(db.memory().allOwnCategories()).also { own = it }

    @Volatile private var own: OwnCategorySet = OwnCategorySet.EMPTY

    /**
     * Category names for the AI digest: the built-in list first, then the owner's own categories,
     * each under its parent group or, standing alone, as its own group. Read once per digest.
     */
    suspend fun digestCategoryNames(): DigestCategoryNames = digestCategoryNames(currentOwn())

    internal fun digestCategoryNames(set: OwnCategorySet): DigestCategoryNames = DigestCategoryNames { id ->
        DigestCategoryNames.BuiltIn.naming(id) ?: run {
            val cid = runCatching { CategoryId(id) }.getOrNull() ?: return@run null
            val mine = set.byId(cid) ?: return@run null
            val parent = mine.parent?.let { CategoryTree.groupOf(it) }
            if (parent != null) CategoryNaming(mine.name, parent.id.value, parent.name)
            else CategoryNaming(mine.name, cid.value, mine.name)
        }
    }

    /**
     * What the picker offers: the categories the ledger gives a reason for, the ones the owner has
     * used, and the owner's own ([CategoryCatalog.inEvidence]). Worked out on the phone on every change.
     */
    fun catalog(): Flow<Catalog> = combine(ledger(), memory(), ownCategories()) { ledger, memory, own ->
        CategoryCatalog.inEvidence(ledger.entries, memory, own)
    }.flowOn(Dispatchers.Default)

    suspend fun currentCatalog(): Catalog {
        val ledger = currentLedger()
        return CategoryCatalog.inEvidence(ledger.entries, currentMemory(), currentOwn())
    }

    /** What making or renaming an own category came to. */
    sealed interface OwnResult {
        data class Done(val id: CategoryId) : OwnResult
        data class Refused(val problem: OwnCategories.NameProblem?) : OwnResult
    }

    /**
     * Makes an own category named [name] (cleaned, see [OwnCategories.clean]) under [parent] (a
     * built-in group with children, see [OwnCategories.parentAllowed]) or on its own. Refused when
     * the name is empty, too long, holds control characters or is taken (any built-in name, or
     * another own category's, ignoring case), or when the parent is not allowed.
     */
    suspend fun createOwn(name: String, parent: CategoryId?): OwnResult = db.withTransaction {
        val current = currentOwn()
        if (parent != null && !OwnCategories.parentAllowed(parent)) return@withTransaction OwnResult.Refused(null)
        OwnCategories.problem(name, OwnCategories.takenNames(current))?.let { return@withTransaction OwnResult.Refused(it) }
        val id = OwnCategories.newId(parent, current.known) { random.nextInt(it) }
        db.memory().insert(OwnCategoryRow(categoryId = id.value, name = OwnCategories.clean(name), madeAtMs = clock()))
        currentOwn()
        OwnResult.Done(id)
    }

    /** Renames the active own category [id]. Its ID, and so every label with it, stays. */
    suspend fun renameOwn(id: CategoryId, name: String): OwnResult = db.withTransaction {
        val current = currentOwn()
        if (id !in current) return@withTransaction OwnResult.Refused(null)
        OwnCategories.problem(name, OwnCategories.takenNames(current, except = id))?.let { return@withTransaction OwnResult.Refused(it) }
        db.memory().insert(OwnCategoryRow(categoryId = id.value, name = OwnCategories.clean(name), madeAtMs = clock()))
        currentOwn()
        OwnResult.Done(id)
    }

    /**
     * Deletes the active own category [id]. Every answer whose latest category is [id] (one entry,
     * a merchant, a person in one direction) gets a new answer: [moveTo], or none (unlabelled). The
     * answers are added, never rewritten, like every owner edit. [moveTo] must be choosable and not
     * [id]. Returns false when nothing was deleted.
     */
    suspend fun deleteOwn(id: CategoryId, moveTo: CategoryId?): Boolean {
        val done = db.withTransaction {
            val current = currentOwn()
            if (id !in current || moveTo == id || (moveTo != null && !current.choosable(moveTo))) return@withTransaction false
            val now = clock()
            val target = moveTo?.value
            val e = db.edits()
            val m = db.memory()
            val aliases = db.ledger().allAliases().groupBy { it.aliasKey }.mapValues { (_, rows) -> rows.minOf { it.txKey } }
            val latestEntry = LinkedHashMap<String, String?>()
            for (row in e.allCategories()) {
                val key = aliases[row.txKey] ?: row.txKey
                latestEntry[key] = row.category
            }
            latestEntry.filterValues { it == id.value }.keys.forEach { e.insert(CategoryEditRow(txKey = it, category = target, madeAtMs = now)) }
            val latestMerchant = LinkedHashMap<String, String?>()
            for (row in m.allMerchants()) latestMerchant[row.counterparty] = row.category
            latestMerchant.filterValues { it == id.value }.keys.forEach { m.insert(MerchantAnswerRow(counterparty = it, category = target, madeAtMs = now)) }
            val latestPerson = LinkedHashMap<Pair<String, String>, PersonAnswerRow>()
            for (row in m.allPeople()) latestPerson[row.person to row.direction] = row
            latestPerson.values.filter { it.category == id.value }.forEach {
                m.insert(PersonAnswerRow(person = it.person, direction = it.direction, mode = it.mode, category = target, madeAtMs = now))
            }
            m.insert(OwnCategoryRow(categoryId = id.value, name = null, madeAtMs = now))
            true
        }
        if (done) currentOwn()
        return done
    }

    fun promptHistoryFlow(): Flow<PromptHistory> = db.memory().prompts().map(::promptHistory)

    suspend fun currentPromptHistory(): PromptHistory = promptHistory(db.memory().allPrompts())

    /** The whole stored ledger, reloaded in one transaction on every change. */
    fun ledger(): Flow<Ledger> = db.ledger().changes().conflate().map { db.withTransaction { db.ledger().load() } }

    suspend fun currentLedger(): Ledger = db.withTransaction { db.ledger().load() }

    /**
     * When the app first saw each entry key, as the core's ask policy reads it: for a current
     * key, the earliest first-seen time over the messages behind it (each message keeps the time
     * of the scan that first stored it). Null for an earlier key (an alias): its messages are
     * behind the current key now, which the policy reads too.
     */
    suspend fun firstSeenLookup(): (TransactionKey) -> Long? = firstSeenOf(db.messages().firstSeenByEntry().associate { it.txKey to it.firstSeenAtMs })

    fun firstSeenFlow(): Flow<(TransactionKey) -> Long?> =
        db.messages().firstSeenByEntryFlow().map { rows -> firstSeenOf(rows.associate { it.txKey to it.firstSeenAtMs }) }

    private fun firstSeenOf(byEntry: Map<String, Long>): (TransactionKey) -> Long? = { key -> byEntry[key.value] }

    /**
     * The moment from which new entries are prompted about, or null while no message is stored.
     * Recorded once, at the first prompt pass that finds a stored message: the time the first
     * message was stored (never later than now). A pass over an empty database records nothing,
     * so a scan before the inbox is filled (an SMS restore on a new phone still running) never
     * makes weeks of history look new. Entries the app first saw on that first scan are history,
     * labelled through the first-run pass instead, unless they happened within
     * [PromptRules.HISTORY_SLACK_MS] of it.
     */
    suspend fun promptBaseline(): Long? {
        db.status().meta(META_PROMPTS_FROM)?.toLongOrNull()?.let { return it }
        val first = db.messages().firstMessageSeenAtMs() ?: return null
        val baseline = minOf(first, clock())
        db.status().putMeta(MetaRow(META_PROMPTS_FROM, baseline.toString()))
        return baseline
    }

    /** The baseline when it has been recorded, else null (no prompt pass has run yet). */
    suspend fun recordedBaseline(): Long? = db.status().meta(META_PROMPTS_FROM)?.toLongOrNull()

    // ---- Categories --------------------------------------------------------------------------------

    fun categoryFor(key: TransactionKey): Flow<CategoryResult> =
        combine(db.ledger().entry(key.value), memory()) { row, memory ->
            row?.let { categorise(it.toEntry(), memory) } ?: NOTHING
        }

    /**
     * The mode the owner chose for the person [key]'s entry was with, in its direction: null when
     * the entry is not with a person, or the owner has not answered for that person yet (the
     * picker then asks "always this?" for the first time).
     */
    fun personModeFor(key: TransactionKey): Flow<PersonMode?> =
        combine(db.ledger().entry(key.value), memory()) { row, memory ->
            val entry = row?.toEntry() ?: return@combine null
            val person = categorise(entry, memory).counterparty?.takeIf { it.kind == CounterpartyKind.PERSON } ?: return@combine null
            memory.people[PersonKey(person, MoneyDirection.of(entry))]?.mode
        }

    fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>> {
        val from = month.atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli()
        val until = month.plusMonths(1).atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli()
        return combine(db.ledger().entriesBetween(from, until), memory()) { rows, memory ->
            rows.associate { row -> row.toEntry().let { it.key to categorise(it, memory).category } }
        }.flowOn(Dispatchers.Default)
    }

    /**
     * Records the owner's answer for [entry]. See [LedgerRepository.answerCategory]. Returns the
     * counterparty the answer was stored under, or null when it was stored for this entry only.
     */
    suspend fun answer(
        entry: LedgerEntry,
        category: CategoryId,
        personMode: PersonMode?,
        note: String?,
        personDefault: PersonMode = PersonMode.ALWAYS_THIS,
    ): CounterpartyId? {
        val now = clock()
        return db.withTransaction {
            require(currentOwn().choosable(category)) { "Not a choosable category." }
            val memory = currentMemory()
            val counterparty = categorise(entry, memory).counterparty
            val hasOverride = entry.key in memory.entries || entry.aliases.any { it in memory.entries }
            note?.trim()?.takeIf { it.isNotEmpty() }?.let { db.edits().insert(NoteEditRow(txKey = entry.key.value, note = it, madeAtMs = now)) }
            when {
                counterparty == null -> overrideEntry(entry.key, category, now)
                counterparty.kind == CounterpartyKind.MERCHANT -> {
                    db.memory().insert(MerchantAnswerRow(counterparty = counterparty.value, category = category.value, madeAtMs = now))
                    // A per-entry category would still win over the merchant answer; this answer replaces it.
                    if (hasOverride) overrideEntry(entry.key, category, now)
                }
                else -> answerPerson(PersonKey(counterparty, MoneyDirection.of(entry)), listOf(entry.key), category, personMode, personDefault, memory, hasOverride, now)
            }
            counterparty?.let { db.memory().insert(AnswerHistoryRow(counterparty = it.value, category = category.value, madeAtMs = now)) }
            counterparty
        }
    }

    private suspend fun answerPerson(
        key: PersonKey,
        entries: List<TransactionKey>,
        category: CategoryId,
        personMode: PersonMode?,
        personDefault: PersonMode,
        memory: CategoryMemory,
        hasOverride: Boolean,
        now: Long,
    ) {
        val stored = memory.people[key]?.mode
        val mode = personMode ?: stored ?: personDefault
        when (mode) {
            PersonMode.ALWAYS_THIS -> {
                db.memory().insert(PersonAnswerRow(person = key.person.value, direction = key.direction.name, mode = mode.name, category = category.value, madeAtMs = now))
                if (hasOverride) entries.forEach { overrideEntry(it, category, now) }
            }
            PersonMode.ASK_EACH_TIME -> {
                if (stored != PersonMode.ASK_EACH_TIME) {
                    db.memory().insert(PersonAnswerRow(person = key.person.value, direction = key.direction.name, mode = mode.name, category = null, madeAtMs = now))
                }
                entries.forEach { overrideEntry(it, category, now) }
            }
        }
    }

    private suspend fun overrideEntry(key: TransactionKey, category: CategoryId, now: Long) =
        db.edits().insert(CategoryEditRow(txKey = key.value, category = category.value, madeAtMs = now))

    // ---- First run -----------------------------------------------------------------------------------

    fun firstRun(): Flow<FirstRunPlan> = combine(ledger(), memory()) { ledger, memory ->
        groupKey()
        rememberNames(ledger)
        firstRunPlan(ledger.entries, memory)
    }.flowOn(Dispatchers.Default)

    /**
     * Labels every entry of the first-run group [groupId] (see [groupIdOf]). Returns the entries
     * labelled, empty when no group has that id any more.
     */
    suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): List<TransactionKey> {
        require(currentOwn().choosable(category)) { "Not a choosable category." }
        val ledger = currentLedger()
        val now = clock()
        val key = groupKey()
        return db.withTransaction {
            val memory = currentMemory()
            val group = firstRunPlan(ledger.entries, memory).groups.firstOrNull { groupIdOf(it.counterparty, key) == groupId }
                ?: return@withTransaction emptyList()
            val counterparty = group.counterparty
            if (counterparty.kind == CounterpartyKind.MERCHANT) {
                db.memory().insert(MerchantAnswerRow(counterparty = counterparty.value, category = category.value, madeAtMs = now))
            } else {
                val byKey = ledger.entries.associateBy { it.key }
                val direction = group.entries.firstNotNullOfOrNull { byKey[it] }?.let(MoneyDirection::of) ?: MoneyDirection.OUT
                answerPerson(PersonKey(counterparty, direction), group.entries, category, personMode, PersonMode.ALWAYS_THIS, memory, hasOverride = false, now = now)
            }
            db.memory().insert(AnswerHistoryRow(counterparty = counterparty.value, category = category.value, madeAtMs = now))
            group.entries
        }
    }

    @Volatile private var groupSecret: ByteArray? = null

    /** The per-install key group ids are made with, kept in the database (never exported). */
    private suspend fun groupKey(): ByteArray {
        groupSecret?.let { return it }
        val stored = db.status().meta(META_GROUP_KEY)
        val bytes = stored?.let(::hexToBytes) ?: ByteArray(32).also { random.nextBytes(it) }.also {
            db.status().putMeta(MetaRow(META_GROUP_KEY, bytesToHex(it)))
        }
        groupSecret = bytes
        return bytes
    }

    /**
     * The opaque, stable id of a first-run group: a keyed hash of its counterparty, so it never
     * carries a name or a number. Available once [firstRun] has emitted; null before.
     */
    fun groupIdOf(counterparty: CounterpartyId): String? = groupSecret?.let { groupIdOf(counterparty, it) }

    private fun groupIdOf(counterparty: CounterpartyId, key: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return "g" + bytesToHex(mac.doFinal(counterparty.value.toByteArray(Charsets.UTF_8))).take(32)
    }

    // ---- Insights -------------------------------------------------------------------------------------

    /** Notes by entry key, the latest per key; only whether an entry has one is read by the insights. */
    private fun notes(): Flow<Map<TransactionKey, String>> = db.edits().notes().map { rows ->
        val latest = LinkedHashMap<String, String?>()
        for (row in rows) latest[row.txKey] = row.note
        latest.mapNotNull { (k, v) -> v?.let { note -> txKeyOrNull(k)?.let { it to note } } }.toMap()
    }

    private fun failedAttempts(): Flow<List<FailedAttempt>> = db.messages().failedAttempts(FAILED_TEMPLATES).map { rows ->
        rows.map { FailedAttempt(MessageKey(it.messageKey), it.receivedAtMs) }
    }

    /** How many times the insights were worked out, for the test that each change is worked out once. */
    internal val insightComputations = AtomicInteger()

    fun insights(month: YearMonth): Flow<AllInsights> =
        combine(ledger(), memory(), notes(), failedAttempts()) { ledger, memory, notes, failed ->
            insightComputations.incrementAndGet()
            rememberNames(ledger)
            val results = HashMap<TransactionKey, CategoryResult>()
            fun result(e: LedgerEntry) = results.getOrPut(e.key) { categorise(e, memory) }
            Insights.compute(
                InsightInput(
                    ledger = ledger,
                    asOfMs = asOfFor(month, clock()),
                    categoryOf = { result(it).category?.value },
                    merchantOf = { result(it).counterparty?.value },
                    isPerson = { result(it).counterparty?.kind == CounterpartyKind.PERSON },
                    notes = notes,
                    failedAttempts = failed,
                ),
            )
        }.flowOn(Dispatchers.Default)

    // ---- Names ------------------------------------------------------------------------------------------

    @Volatile private var names: Map<String, String> = emptyMap()

    /**
     * Who each merchant and person id is, by the name its latest entry printed. Unified people
     * ("jane example|" and "jane example|700000001") are not joined here; each id keeps its own name.
     */
    private fun rememberNames(ledger: Ledger) {
        val out = HashMap<String, String>()
        for (e in ledger.entries.sortedBy { it.occurredAtMs }) {
            val name = e.counterpartyName?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            CounterpartyId.of(e)?.let { out[it.value] = name }
        }
        names = out
    }

    /** The display name of [counterparty], once a ledger has been read by one of the flows here. */
    fun nameOf(counterparty: CounterpartyId): String? = names[counterparty.value]

    fun subjectName(subject: InsightValue.Subject): String? {
        val category = { runCatching { CategoryId(subject.id) }.getOrNull() }
        return when (subject.dimension) {
            // An own category that stands alone is its own top-level line.
            Dimension.TOP_CATEGORY -> category()?.let { CategoryTree.groupOf(it)?.name ?: own.byId(it)?.name }
            Dimension.LEAF_CATEGORY -> category()?.let { id ->
                CategoryTree.byId(id)?.name ?: CategoryTree.groupOf(id)?.takeIf { it.id == id }?.name ?: own.byId(id)?.name
            }
            Dimension.MERCHANT, Dimension.PERSON -> names[subject.id]
        }
    }

    // ---- Unlabelled and prompts --------------------------------------------------------------------------

    /**
     * Entries waiting for a label: every completed spending or income entry the app would prompt
     * about (new since the prompt baseline, past the settle wait, with no category), whether or
     * not a notification went out. Newest first. Answering one, or its merchant, takes it off.
     */
    fun unlabelled(): Flow<List<TransactionKey>> =
        combine(ledger(), memory(), firstSeenFlow(), db.memory().prompts()) { ledger, memory, firstSeen, _ ->
            val baseline = recordedBaseline() ?: return@combine emptyList()
            val now = clock()
            ledger.entries
                .filter { PromptRules.notifiable(it, seenAtMs(it, firstSeen), baseline) }
                .filter { shouldAsk(it, categorise(it, memory), memory, PromptHistory(), now, firstSeen) == AskDecision.ASK }
                .sortedWith(compareByDescending<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
                .map { it.key }
        }.flowOn(Dispatchers.Default)

    /**
     * Records [prompt] as asked and makes its token. [posted] is false when it went to the
     * unlabelled list only. Returns the token and the notification id.
     */
    suspend fun recordPrompt(prompt: Prompt, posted: Boolean): PromptTokenRow {
        val now = clock()
        return db.withTransaction {
            db.memory().insert(
                PromptRow(
                    txKey = prompt.entry.value,
                    merchant = prompt.counterparty?.takeIf { it.kind == CounterpartyKind.MERCHANT }?.value,
                    person = prompt.person?.person?.value,
                    personDirection = prompt.person?.direction?.name,
                    posted = posted,
                    madeAtMs = now,
                ),
            )
            val token = PromptTokenRow(
                token = bytesToHex(ByteArray(TOKEN_BYTES).also { random.nextBytes(it) }),
                txKey = prompt.entry.value,
                notificationId = db.memory().maxNotificationId() + 1,
                madeAtMs = now,
            )
            db.memory().insert(token)
            token
        }
    }

    /** The entry a notification's token stands for, or null for a token this database never made. */
    suspend fun resolveToken(token: String): TransactionKey? =
        token.takeIf { TOKEN_PATTERN.matches(it) }?.let { db.memory().token(it) }?.let { txKeyOrNull(it.txKey) }

    /** The tokens of the notifications [ids]: what each prompt on show stands for. */
    suspend fun tokensForNotifications(ids: Collection<Int>): List<PromptTokenRow> =
        if (ids.isEmpty()) emptyList() else db.memory().tokensForNotifications(ids.toList())

    /** The tokens made for any of [keys]: what the reminders post again. Asked in chunks, well under SQLite's limit on parameters. */
    suspend fun tokensFor(keys: Collection<TransactionKey>): List<PromptTokenRow> =
        keys.map { it.value }.distinct().chunked(500).flatMap { db.memory().tokensFor(it) }

    /** The notification ids made for any of [keys]. */
    suspend fun notificationIdsFor(keys: Collection<TransactionKey>): List<Int> =
        if (keys.isEmpty()) emptyList() else db.memory().tokensFor(keys.map { it.value }).map { it.notificationId }

    companion object {
        const val META_PROMPTS_FROM = "prompts_from_ms"
        const val META_GROUP_KEY = "first_run_group_key"
        private const val TOKEN_BYTES = 16
        private val TOKEN_PATTERN = Regex("[0-9a-f]{32}")

        /** The Airtel Money notices of a failed attempt. Ignored by the ledger, read by "what stands out". */
        val FAILED_TEMPLATES = listOf("airtel.failed", "airtel.wrong_pin")

        private val NOTHING = CategoryResult(null, codes.godwill.themis.core.categories.CategoryRule.NONE, null, emptyList())

        /**
         * "Now" for the insights of [month]: now while the month is running (or for a month not yet
         * begun), and the last millisecond of the month for a month that has ended, because the
         * core reads the month from its "now".
         */
        fun asOfFor(month: YearMonth, nowMs: Long): Long {
            val end = month.plusMonths(1).atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli() - 1
            return if (nowMs > end) end else nowMs
        }

        /** 0-9 or a-f. */
        internal fun isLowerHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f'

        internal fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        internal fun hexToBytes(hex: String): ByteArray? =
            if (hex.length % 2 != 0 || hex.any { !isLowerHex(it) }) null
            else ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}

/** Which entries get a "what was this for?" prompt at all, before the core's ask policy. */
object PromptRules {
    /** An entry from history that happened this close before the first scan is still asked about. */
    const val HISTORY_SLACK_MS = 60 * 60_000L

    /**
     * An entry the app first saw more than this long after it happened is history whenever it
     * was seen: messages restored to the inbox, or read late, never become a burst of prompts.
     */
    const val LATE_MS = 24 * 60 * 60_000L

    /**
     * True when [entry] is new enough to prompt about. Both must hold:
     *  - it was seen at most [LATE_MS] after it happened ([seenAtMs] is when the app first saw it);
     *  - it was first seen after [baselineMs] (a later scan), or seen on the first scan but
     *    happening at most [HISTORY_SLACK_MS] before it.
     * The rest is history and goes through the first-run pass, so no scan ever posts a prompt for
     * every merchant of the past weeks.
     */
    fun notifiable(entry: LedgerEntry, seenAtMs: Long, baselineMs: Long): Boolean =
        entry.occurredAtMs >= seenAtMs - LATE_MS && (seenAtMs > baselineMs || entry.occurredAtMs >= baselineMs - HISTORY_SLACK_MS)
}

private fun txKeyOrNull(value: String): TransactionKey? = runCatching { TransactionKey.restore(value) }.getOrNull()

