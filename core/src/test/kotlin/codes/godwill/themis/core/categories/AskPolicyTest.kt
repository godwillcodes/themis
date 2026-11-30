package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.categories.Fixtures.MINUTE
import codes.godwill.themis.core.categories.Fixtures.T0
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.categories.Fixtures.id
import codes.godwill.themis.core.categories.Fixtures.key
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The "what was this for?" policy and the first-run pass. Every value is made up. */
class AskPolicyTest {

    private val later = T0 + 30 * MINUTE
    private val jane = CounterpartyId.person("JANE EXAMPLE", "0700000001")!!
    private val janeOut = PersonKey(jane, MoneyDirection.OUT)
    private val unseen: (codes.godwill.themis.core.TransactionKey) -> Long? = { null }

    private fun ask(e: LedgerEntry, memory: CategoryMemory = CategoryMemory.EMPTY, history: PromptHistory = PromptHistory(), now: Long = later) =
        shouldAsk(e, categorise(e, memory), memory, history, now, unseen)

    @Test
    fun `a payment to a new merchant is asked about`() {
        assertEquals(AskDecision.ASK, ask(entry("a", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP")))
        assertEquals(AskDecision.ASK, ask(entry("i", kind = EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE")))
        assertEquals(AskDecision.ASK, ask(entry("n", kind = EventKind.ACCOUNT_DEBIT)), "an entry that names nobody is asked on its own")
    }

    @Test
    fun `transfers, refunds, holds and loans are never asked about`() {
        for (t in Treatment.values().filter { it != Treatment.SPENDING && it != Treatment.INCOME }) {
            assertEquals(AskDecision.NOT_SPENDING_OR_INCOME, ask(entry("t", name = "EXAMPLE SHOP", treatment = t)), t.name)
        }
        assertEquals(AskDecision.NOT_COMPLETED, ask(entry("p", name = "EXAMPLE SHOP", status = EventStatus.PENDING)))
    }

    @Test
    fun `a known merchant is never asked about`() {
        assertEquals(AskDecision.ALREADY_KNOWN, ask(entry("u", name = "UBER *TRIP")))
        val memory = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("example shop") to id("food.groceries")))
        assertEquals(AskDecision.ALREADY_KNOWN, ask(entry("s", name = "EXAMPLE SHOP"), memory))
    }

    @Test
    fun `each merchant is asked about once`() {
        val history = PromptHistory(counterparties = setOf(CounterpartyId.merchant("example shop")))
        assertEquals(AskDecision.ALREADY_ASKED_COUNTERPARTY, ask(entry("s", name = "EXAMPLE SHOP 2"), history = history))
        assertEquals(AskDecision.ALREADY_ASKED_ENTRY, ask(entry("s", name = "EXAMPLE SHOP"), history = PromptHistory(entries = setOf(key("s")))))
        val aliased = entry("s2", name = "EXAMPLE SHOP", aliases = setOf(key("old")))
        assertEquals(AskDecision.ALREADY_ASKED_ENTRY, ask(aliased, history = PromptHistory(entries = setOf(key("old")))))
    }

    @Test
    fun `an ask-each-time person is asked every time, an always-this one never again`() {
        val send = entry("p", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        val asked = PromptHistory(people = setOf(janeOut))
        val each = CategoryMemory(people = mapOf(janeOut to PersonAnswer(null, PersonMode.ASK_EACH_TIME)))
        assertEquals(AskDecision.ASK, ask(send, each, asked))
        val always = CategoryMemory(people = mapOf(janeOut to PersonAnswer(id("home.rent"), PersonMode.ALWAYS_THIS)))
        assertEquals(AskDecision.ALREADY_KNOWN, ask(send, always, asked))
        // Asked before and not yet answered: waits in the unlabelled list.
        assertEquals(AskDecision.ALREADY_ASKED_COUNTERPARTY, ask(send, CategoryMemory.EMPTY, asked))
    }

    @Test
    fun `a new entry waits for any second message`() {
        val e = entry("a", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0)
        assertEquals(AskDecision.WAIT_FOR_SECOND_MESSAGE, ask(e, now = T0 + 2 * MINUTE))
        assertEquals(AskDecision.ASK, ask(e, now = T0 + 10 * MINUTE))
        val plan = prompts(listOf(e), CategoryMemory.EMPTY, PromptHistory(), T0 + 2 * MINUTE, unseen)
        assertTrue(plan.prompts.isEmpty())
        assertEquals(T0 + 10 * MINUTE, plan.nextCheckAtMs)
    }

    @Test
    fun `a two-message till payment merged by the engine gives one prompt naming the merchant`() {
        // The engine merges the generic till message and the named one into one entry with the name.
        val merged = entry("till", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0)
            .copy(messageKeys = setOf(codes.godwill.themis.core.MessageKey("m1"), codes.godwill.themis.core.MessageKey("m2")))
        val plan = prompts(listOf(merged), CategoryMemory.EMPTY, PromptHistory(), T0 + 15 * MINUTE, unseen)
        assertEquals(1, plan.prompts.size)
        assertEquals(CounterpartyId.merchant("example shop"), plan.prompts.single().counterparty)
        assertNull(plan.nextCheckAtMs)
    }

    @Test
    fun `two payments to one new merchant in one rebuild give one prompt, for the earlier`() {
        val first = entry("a", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0)
        val second = entry("b", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP WESTLANDS", at = T0 + MINUTE)
        val plan = prompts(listOf(second, first), CategoryMemory.EMPTY, PromptHistory(), later, unseen)
        assertEquals(listOf(key("a")), plan.prompts.map { it.entry })
        // Recorded, the next rebuild asks nothing more about that merchant.
        val history = PromptHistory(counterparties = plan.prompts.mapNotNull { it.counterparty }.toSet(), entries = setOf(key("a")))
        val third = entry("c", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0 + 20 * MINUTE)
        assertTrue(prompts(listOf(first, second, third), CategoryMemory.EMPTY, history, T0 + 60 * MINUTE, unseen).prompts.isEmpty())
    }

    @Test
    fun `a new person's prompt also asks always-this or ask-each-time`() {
        val send = entry("p", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        assertTrue(prompts(listOf(send), CategoryMemory.EMPTY, PromptHistory(), later, unseen).prompts.single().asksPersonMode)
        val each = CategoryMemory(people = mapOf(janeOut to PersonAnswer(null, PersonMode.ASK_EACH_TIME)))
        assertFalse(prompts(listOf(send), each, PromptHistory(), later, unseen).prompts.single().asksPersonMode)
        val shop = entry("s", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP")
        assertFalse(prompts(listOf(shop), CategoryMemory.EMPTY, PromptHistory(), later, unseen).prompts.single().asksPersonMode)
    }

    // ------------------------------------------------------------ first run

    @Test
    fun `the first-run pass groups uncategorised spending by merchant and person, biggest first`() {
        val entries = listOf(
            entry("u", name = "UBER *TRIP", amount = 500),
            entry("s1", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", amount = 300),
            entry("s2", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP WESTLANDS 2", amount = 300),
            entry("j", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001", amount = 1_000),
            entry("n", kind = EventKind.ACCOUNT_DEBIT, amount = 200),
            entry("t", kind = EventKind.ACCOUNT_DEBIT, treatment = Treatment.TRANSFER, amount = 9_000),
            entry("f", name = "EXAMPLE SHOP", amount = 50, currency = "USD"),
            entry("i", kind = EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE", amount = 700),
        )
        val plan = firstRunPlan(entries, CategoryMemory.EMPTY)
        assertEquals(Money(2_300 * 100), plan.spending)
        assertEquals(Money(500 * 100), plan.categorised)
        assertEquals(listOf(jane, CounterpartyId.merchant("example shop")), plan.groups.map { it.counterparty })
        assertEquals(listOf(key("s1"), key("s2")), plan.groups[1].entries)
        assertEquals(Money(600 * 100), plan.groups[1].total)
        assertEquals(listOf(key("n")), plan.unnamed)
        // Basis points, rounded down: 500, 1500 and 2100 of 2300.
        assertEquals(2173, plan.coverageAfter(0))
        assertEquals(6521, plan.coverageAfter(1))
        assertEquals(9130, plan.coverageAfter(20))
        assertTrue(plan.groups[0].suggestions.size >= 3)
        // Labelling a group in memory takes it out of the pass.
        val labelled = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("example shop") to id("food.groceries")))
        assertEquals(listOf(jane), firstRunPlan(entries, labelled).groups.map { it.counterparty })
        assertEquals(10_000, firstRunPlan(emptyList(), CategoryMemory.EMPTY).coverageAfter(20))
    }
}
