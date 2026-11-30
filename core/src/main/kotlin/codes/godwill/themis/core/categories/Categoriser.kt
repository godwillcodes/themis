package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/** Whether the other side of an entry is a merchant (till, paybill, card acceptor) or a person. */
enum class CounterpartyKind { MERCHANT, PERSON }

/**
 * Who an entry was with, as a stable key the owner's answers are stored under.
 *
 * A merchant is "m:" plus its merchant identity ([MerchantNormaliser.identity]). A person is "p:"
 * plus their name in clean words (accents folded as for merchants: "JOSÉ" is "jose") and the last
 * nine digits of their number, either of which may be empty: "p:jane example|700000001". The value
 * holds a name, so [toString] never prints it.
 *
 * Some templates print a person's number and others do not, so one person can come out as both
 * "p:jane example|700000001" and "p:jane example|". [unifiedWith] joins the two when it is safe.
 */
@JvmInline
value class CounterpartyId(val value: String) {
    val kind: CounterpartyKind get() = if (value.startsWith(PERSON)) CounterpartyKind.PERSON else CounterpartyKind.MERCHANT

    override fun toString(): String = "CounterpartyId(${kind.name.lowercase()}, hidden)"

    /** A person's clean name, the part before "|". Empty for a merchant. */
    internal val personName: String get() = if (kind == CounterpartyKind.PERSON) value.removePrefix(PERSON).substringBefore('|') else ""

    /** A person's number digits, the part after "|". Empty for a merchant. */
    internal val personDigits: String get() = if (kind == CounterpartyKind.PERSON) value.substringAfter('|', "") else ""

    /**
     * This person as one of the [known] identities, when that is unambiguous; else itself. A
     * merchant is always itself.
     *
     * An identity in [known] is itself. Otherwise, when this or a known identity has no number,
     * and exactly one known identity (other than this) has the same clean name, it is that one:
     * "jane example|" and "jane example|700000001" are one person when no other Jane Example is
     * known. Two known Jane Examples with different numbers stay apart, and a name-only entry
     * between them is not joined to either. Matching by name alone is used only on the side that
     * printed no number, so two numbers that differ are never joined.
     */
    fun unifiedWith(known: Collection<CounterpartyId>): CounterpartyId {
        if (kind != CounterpartyKind.PERSON || this in known) return this
        val name = personName
        if (name.isEmpty()) return this
        val same = known.filter { it.kind == CounterpartyKind.PERSON && it != this && it.personName == name }.distinct()
        val only = same.singleOrNull() ?: return this
        return if (personDigits.isEmpty() || only.personDigits.isEmpty()) only else this
    }

    companion object {
        private const val MERCHANT = "m:"
        private const val PERSON = "p:"
        private val NAME_SEPARATOR = Regex("[^a-z0-9]+")

        fun merchant(identity: String): CounterpartyId = CounterpartyId(MERCHANT + identity)

        /** Null when there is neither a name nor a number. */
        fun person(name: String?, number: String?): CounterpartyId? {
            val words = MerchantNormaliser.fold(name.orEmpty()).split(NAME_SEPARATOR).filter { it.isNotEmpty() }.joinToString(" ")
            val digits = number.orEmpty().filter { it.isDigit() }.takeLast(9)
            if (words.isEmpty() && digits.isEmpty()) return null
            return CounterpartyId("$PERSON$words|$digits")
        }

        /**
         * Who [entry] was with, or null when the messages name nobody (an Absa digital debit with no
         * evidence, an airtime top-up).
         *
         * A person is the other side of an Airtel Money send or receipt, of a PesaLink transfer (it
         * names a bank), or of a bank movement whose M-PESA evidence names a phone number. Every
         * other named counterparty is a merchant.
         */
        fun of(entry: LedgerEntry): CounterpartyId? {
            if (isPerson(entry)) return person(entry.counterpartyName, entry.counterpartyNumber)
            val identity = MerchantNormaliser.identity(entry.counterpartyName, entry.location) ?: return null
            return merchant(identity)
        }

        private fun isPerson(entry: LedgerEntry): Boolean = when (entry.kind) {
            EventKind.SEND_TO_PERSON, EventKind.RECEIPT -> true
            EventKind.ACCOUNT_DEBIT, EventKind.ACCOUNT_CREDIT ->
                entry.counterpartyInstitution != null || entry.counterpartyNumber.orEmpty().count { it.isDigit() } >= 9
            else -> false
        }
    }
}

/** For a person: whether the first answer applies from then on, or every payment is asked about. */
enum class PersonMode { ALWAYS_THIS, ASK_EACH_TIME }

/** The owner's answer about a person. [category] is null for "ask each time" with no default. */
data class PersonAnswer(val category: CategoryId?, val mode: PersonMode)

/** Which way the money moved on an entry. */
enum class MoneyDirection {
    /** Money left the owner: spending, a send. */
    OUT,

    /** Money came in: a receipt, income. */
    IN,
    ;

    companion object {
        fun of(entry: LedgerEntry): MoneyDirection = if (isMoneyIn(entry) || entry.treatment == Treatment.INCOME) IN else OUT
    }
}

/**
 * A person and a direction: what the owner's answers about people, and the record of who was
 * asked, are keyed by. Paying Jane rent and Jane paying back a loan are different questions, so an
 * "always this" answer for money to Jane never categorises money from her, and being asked about
 * one never stops the app asking about the other. Holds a person, so [toString] hides it.
 */
data class PersonKey(val person: CounterpartyId, val direction: MoneyDirection) {
    init {
        require(person.kind == CounterpartyKind.PERSON) { "A person key holds a person." }
    }

    override fun toString(): String = "PersonKey(${direction.name.lowercase()}, hidden)"

    companion object {
        /** The key for [entry] with [person], or null when [person] is null or a merchant. */
        fun of(entry: LedgerEntry, person: CounterpartyId?): PersonKey? =
            person?.takeIf { it.kind == CounterpartyKind.PERSON }?.let { PersonKey(it, MoneyDirection.of(entry)) }
    }
}

/**
 * What the owner has told the app, kept only on the phone. Every map is keyed so that it survives
 * a rescan: entries by [TransactionKey] (current key or an alias), counterparties by
 * [CounterpartyId].
 */
data class CategoryMemory(
    /** One transaction re-categorised by hand, or answered for an "ask each time" person. Wins over everything. */
    val entries: Map<TransactionKey, CategoryId> = emptyMap(),
    /** The owner's category for a merchant identity, applied to every entry with it, past and future. */
    val merchants: Map<CounterpartyId, CategoryId> = emptyMap(),
    /**
     * The owner's answer for a person in one direction ([PersonKey]). Only [PersonMode.ALWAYS_THIS]
     * is ever applied, and only to entries in that direction.
     */
    val people: Map<PersonKey, PersonAnswer> = emptyMap(),
    /** How often each category was chosen for each counterparty, newest answers included. Drives suggestions. */
    val history: Map<CounterpartyId, Map<CategoryId, Int>> = emptyMap(),
) {
    override fun toString(): String =
        "CategoryMemory(entries=${entries.size}, merchants=${merchants.size}, people=${people.size}, history=${history.size})"

    /** Every person this memory knows, for [CounterpartyId.unifiedWith]. */
    internal val knownPeople: Set<CounterpartyId> by lazy {
        (people.keys.map { it.person } + history.keys.filter { it.kind == CounterpartyKind.PERSON }).toSet()
    }

    companion object {
        val EMPTY = CategoryMemory()
    }
}

/** Which rule decided an entry's category. In priority order. */
enum class CategoryRule {
    /** The owner re-categorised this one transaction. */
    OWNER_ENTRY,

    /** The engine says it is a transfer between the owner's own accounts. */
    STRUCTURAL_TRANSFER,

    /** The engine says it is a loan being repaid or received. */
    STRUCTURAL_DEBT,

    /** The owner's answer for this merchant. */
    OWNER_MERCHANT,

    /** The owner's "always this" answer for this person. */
    OWNER_PERSON,

    /** A well-known brand in the starter map. */
    STARTER_MAP,

    /** A keyword in the merchant's clean name. */
    KEYWORD,

    /** An airtime top-up or a bundle purchase. */
    STRUCTURAL_AIRTIME,

    /** A payment that bought electricity (a token joined it, or it was an electricity bill payment). */
    STRUCTURAL_ELECTRICITY,

    /** A card charge abroad whose descriptor reads as a digital purchase. */
    STRUCTURAL_FOREIGN_DIGITAL,

    /** A card charge abroad at a website that does not read as digital: online shopping. */
    STRUCTURAL_FOREIGN_CARD,

    /** Nothing applied: the app asks. */
    NONE,
}

/**
 * What [categorise] decided. [suggestions] are likely categories for the picker, best first, each
 * once; they are offered whether or not a category was found. The list is not cut short here: the
 * app first keeps those on offer ([Catalog.offered]), then shows the first few, so a likely
 * category the data shows is never pushed out by defaults it does not.
 */
data class CategoryResult(
    val category: CategoryId?,
    val rule: CategoryRule,
    val counterparty: CounterpartyId?,
    val suggestions: List<CategoryId>,
) {
    override fun toString(): String = "CategoryResult(category=$category, rule=$rule, suggestions=$suggestions)"
}

/**
 * Gives an entry its category. Pure: the same entry and memory always give the same result.
 *
 * Rules, the first that applies deciding:
 *  1. the owner's category for this one transaction;
 *  2. the engine's treatment: a TRANSFER is "transfers", a debt movement "finance.loans". These are
 *     facts about the money, so they come before any name;
 *  3. the owner's answer for this merchant identity, or for this person in this direction when it
 *     is "always this" (an "ask each time" person never gets a remembered category; an answer for
 *     money to a person never applies to money from them, see [PersonKey]);
 *  4. the starter map of well-known brands, by merchant identity (a brand that spans several
 *     categories has none, and goes on to the keywords);
 *  5. keyword rules on the merchant's clean name, unless the name starts with a brand that a
 *     keyword in the rest of the name contradicts ([BrandMatch.contradicted]: then nothing here
 *     applies and the app asks);
 *  6. structure: an airtime or bundle purchase is "bills.airtime_data"; a payment that bought
 *     electricity is "bills.electricity"; a card charge abroad (a country other than Kenya, or a
 *     currency other than shillings) is "subscriptions.digital" when the descriptor reads as
 *     digital, "shopping.online" when the name or the location is a website, and otherwise
 *     nothing (a hotel or shop visited abroad is not online shopping);
 *  7. otherwise null, and the app asks.
 *
 * A person is matched to the people [memory] knows with [CounterpartyId.unifiedWith], and the
 * result's [CategoryResult.counterparty] is that matched identity, so an answer is stored under it.
 *
 * A fee printed on an entry is never part of its category: it always goes to [CategoryTree.FEES].
 * A SPENDING entry whose name is a fee ("EXAMPLE SERVICE CHARGES") also gets [CategoryTree.FEES]
 * from the keywords; the insights add spending in that category to the fees figure.
 */
fun categorise(entry: LedgerEntry, memory: CategoryMemory): CategoryResult {
    val counterparty = CounterpartyId.of(entry)?.unifiedWith(memory.knownPeople)
    val (category, rule) = decide(entry, memory, counterparty)
    return CategoryResult(category, rule, counterparty, suggest(entry, memory, counterparty, category))
}

/** The categorisation as the plain function the insights take. */
fun categoryOf(memory: CategoryMemory): (LedgerEntry) -> CategoryId? = { entry -> categorise(entry, memory).category }

private fun decide(entry: LedgerEntry, memory: CategoryMemory, counterparty: CounterpartyId?): Pair<CategoryId?, CategoryRule> {
    (memory.entries[entry.key] ?: entry.aliases.sortedBy { it.value }.firstNotNullOfOrNull { memory.entries[it] })
        ?.let { return it to CategoryRule.OWNER_ENTRY }
    when (entry.treatment) {
        Treatment.TRANSFER -> return CategoryTree.TRANSFERS to CategoryRule.STRUCTURAL_TRANSFER
        Treatment.DEBT_REPAYMENT, Treatment.DEBT_DISBURSEMENT -> return CategoryTree.LOANS to CategoryRule.STRUCTURAL_DEBT
        else -> Unit
    }
    if (counterparty != null) {
        when (counterparty.kind) {
            CounterpartyKind.MERCHANT -> memory.merchants[counterparty]?.let { return it to CategoryRule.OWNER_MERCHANT }
            CounterpartyKind.PERSON -> memory.people[PersonKey(counterparty, MoneyDirection.of(entry))]
                ?.takeIf { it.mode == PersonMode.ALWAYS_THIS }?.category
                ?.let { return it to CategoryRule.OWNER_PERSON }
        }
    }
    if (counterparty?.kind == CounterpartyKind.MERCHANT) {
        val identity = counterparty.value.removePrefix("m:")
        StarterMap.brand(identity)?.let { brand -> brand.category?.let { return it to CategoryRule.STARTER_MAP } }
        val clean = MerchantNormaliser.clean(entry.counterpartyName)
        val contradicted = listOfNotNull(clean, MerchantNormaliser.unstripped(entry.counterpartyName))
            .any { StarterMap.match(it)?.contradicted == true }
        if (!contradicted) clean?.let { StarterMap.keywordCategory(it) }?.let { return it to CategoryRule.KEYWORD }
    }
    if (entry.kind == EventKind.AIRTIME_TOP_UP || entry.kind == EventKind.BUNDLE_PURCHASE) {
        return CategoryTree.AIRTIME_DATA to CategoryRule.STRUCTURAL_AIRTIME
    }
    if (entry.kind == EventKind.PAYMENT && entry.energyWh != null) {
        return CategoryTree.ELECTRICITY to CategoryRule.STRUCTURAL_ELECTRICITY
    }
    if (entry.kind == EventKind.CARD_DEBIT && isAbroad(entry)) {
        val name = MerchantNormaliser.clean(entry.counterpartyName)
        if (StarterMap.looksDigital(name)) return CategoryTree.DIGITAL to CategoryRule.STRUCTURAL_FOREIGN_DIGITAL
        val website = entry.location?.let { MerchantNormaliser.websiteOnly(it) } != null ||
            entry.counterpartyName.orEmpty().split(' ').any { MerchantNormaliser.websiteOnly(it) != null }
        if (website) return CategoryTree.ONLINE_SHOPPING to CategoryRule.STRUCTURAL_FOREIGN_CARD
        // A hotel, shop or restaurant visited abroad: nothing says what it was, so the app asks.
        return null to CategoryRule.NONE
    }
    return null to CategoryRule.NONE
}

/** A card charge printed with a country other than Kenya, or in a currency other than shillings. */
internal fun isAbroad(entry: LedgerEntry): Boolean =
    (entry.countryCode != null && !entry.countryCode.equals("KE", ignoreCase = true)) || entry.amount.currency != "KES"

/** True when money came in on this entry. */
internal fun isMoneyIn(entry: LedgerEntry): Boolean =
    entry.kind == EventKind.RECEIPT || entry.kind == EventKind.ACCOUNT_CREDIT || entry.kind == EventKind.EVIDENCE_RECEIVED

/** Never offered in the picker's buttons: the app works these out itself. */
private val NOT_SUGGESTED = setOf(CategoryTree.TRANSFERS, CategoryTree.FEES)

// "People" first: money to a person shows a person, not a relationship (the app offers only what the data shows).
private val DEFAULTS_PERSON_OUT = listOf("people", "people.family", "people.friends", "people.gift", "home.rent").map(CategoryTree::of)
private val DEFAULTS_IN = listOf("income.from_people", "income.salary", "income.business", "income.other").map(CategoryTree::of)
private val DEFAULTS_MERCHANT = listOf("food.groceries", "food.eating_out", "transport.ride_hailing", "shopping.online").map(CategoryTree::of)
private val DEFAULTS_ABSA_DEBIT = listOf("home.rent", "people.family", "work.school_fees", "finance.savings").map(CategoryTree::of)

/**
 * Suggestions, best first: the categories chosen most often for this counterparty, then the
 * category the rules found, then a default list for the kind of entry. Ties in frequency go to
 * the category ID, so the order is stable.
 */
private fun suggest(entry: LedgerEntry, memory: CategoryMemory, counterparty: CounterpartyId?, found: CategoryId?): List<CategoryId> {
    val out = LinkedHashSet<CategoryId>()
    counterparty?.let { memory.history[it] }.orEmpty().entries
        .sortedWith(compareByDescending<Map.Entry<CategoryId, Int>> { it.value }.thenBy { it.key.value })
        .forEach { out += it.key }
    found?.let { out += it }
    val defaults = when {
        isMoneyIn(entry) -> DEFAULTS_IN
        counterparty?.kind == CounterpartyKind.PERSON -> DEFAULTS_PERSON_OUT
        counterparty == null && entry.account == Provider.ABSA -> DEFAULTS_ABSA_DEBIT
        else -> DEFAULTS_MERCHANT
    }
    out += defaults
    return out.filter { it !in NOT_SUGGESTED }
}
