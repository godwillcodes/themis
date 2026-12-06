package codes.godwill.themis.core.categories

import codes.godwill.themis.core.testing.CpuTime
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.categories.Fixtures.T0
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.categories.Fixtures.id
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The monthly-rhythm rule for the "what was this for?" buttons. Names and numbers are made up. */
class RhythmHintTest {
    private val day = 24 * 60 * 60_000L
    private val later = T0 + 60 * day

    private fun toJane(k: String, atDay: Long, amount: Long = 15_000) =
        entry(k, EventKind.SEND_TO_PERSON, amount = amount, name = "JANE EXAMPLE", number = "0700000070", at = T0 + atDay * day)

    private fun firstSuggestion(new: codes.godwill.themis.core.engine.LedgerEntry, context: List<codes.godwill.themis.core.engine.LedgerEntry>, memory: CategoryMemory = CategoryMemory.EMPTY) =
        prompts(listOf(new), memory, PromptHistory(), later, { null }, context = context).prompts.single().suggestions.first()

    @Test
    fun `a steady amount to one person a month apart leads with rent`() {
        val last = toJane("b", 30, 15_200)
        assertEquals(id("home.rent"), firstSuggestion(last, listOf(toJane("a", 0), last)))
    }

    @Test
    fun `the rhythm needs the past, so without the context the usual order stays`() {
        val last = toJane("b", 30)
        assertEquals(id("people"), firstSuggestion(last, listOf(last)))
    }

    @Test
    fun `a different amount, the wrong gap, money in or a merchant get no hint`() {
        assertEquals(id("people"), firstSuggestion(toJane("b", 30, 9_000), listOf(toJane("a", 0), toJane("b", 30, 9_000))))
        assertEquals(id("people"), firstSuggestion(toJane("b", 14), listOf(toJane("a", 0), toJane("b", 14))))
        val inA = entry("ia", EventKind.RECEIPT, Treatment.INCOME, amount = 15_000, name = "JANE EXAMPLE", number = "0700000070", at = T0)
        val inB = entry("ib", EventKind.RECEIPT, Treatment.INCOME, amount = 15_000, name = "JANE EXAMPLE", number = "0700000070", at = T0 + 30 * day)
        val r = categorise(inB, CategoryMemory.EMPTY)
        assertNull(rhythmHint(inB, r, CategoryMemory.EMPTY, listOf(inA, inB)))
        val shopA = entry("sa", EventKind.PAYMENT, amount = 15_000, name = "EXAMPLE LANDLORD LTD", at = T0)
        val shopB = entry("sb", EventKind.PAYMENT, amount = 15_000, name = "EXAMPLE LANDLORD LTD", at = T0 + 30 * day)
        assertNull(rhythmHint(shopB, categorise(shopB, CategoryMemory.EMPTY), CategoryMemory.EMPTY, listOf(shopA, shopB)))
    }

    @Test
    fun `the owner's own answers for the person lead instead`() {
        val jane = CounterpartyId.person("JANE EXAMPLE", "0700000070")!!
        val memory = CategoryMemory(history = mapOf(jane to mapOf(id("people.family") to 2)))
        val last = toJane("b", 30)
        assertEquals(id("people.family"), firstSuggestion(last, listOf(toJane("a", 0), last), memory))
    }

    @Test
    fun `rent is offered in the picker only when the rhythm is in the data`() {
        assertTrue(id("home.rent") in CategoryCatalog.evidence(listOf(toJane("a", 0), toJane("b", 31)), CategoryMemory.EMPTY))
        assertFalse(id("home.rent") in CategoryCatalog.evidence(listOf(toJane("a", 0), toJane("b", 10)), CategoryMemory.EMPTY))
    }

    @Test
    fun `the rhythm holds at 35 days and not at 36`() {
        val at35 = toJane("b", 35)
        assertEquals(id("home.rent"), firstSuggestion(at35, listOf(toJane("a", 0), at35)))
        val at36 = toJane("b", 36)
        assertEquals(id("people"), firstSuggestion(at36, listOf(toJane("a", 0), at36)))
        val at25 = toJane("b", 25)
        assertEquals(id("home.rent"), firstSuggestion(at25, listOf(toJane("a", 0), at25)))
        val at24 = toJane("b", 24)
        assertEquals(id("people"), firstSuggestion(at24, listOf(toJane("a", 0), at24)))
    }

    @Test
    fun `steady weekly sends are not rent, in the buttons or the picker`() {
        val weekly = (0L..5L).map { toJane("w$it", it * 7, 1_000) }
        assertEquals(id("people"), firstSuggestion(weekly.last(), weekly))
        assertFalse(id("home.rent") in CategoryCatalog.evidence(weekly, CategoryMemory.EMPTY))
    }

    @Test
    fun `a small monthly send is pocket money, not rent`() {
        val last = toJane("b", 30, 500)
        assertEquals(id("people"), firstSuggestion(last, listOf(toJane("a", 0, 500), last)))
        assertFalse(id("home.rent") in CategoryCatalog.evidence(listOf(toJane("a", 0, 500), last), CategoryMemory.EMPTY))
    }

    @Test
    fun `the picker check stays fast on a long history`() {
        // 10,000 sends to one person: the old pairwise check took seconds here; the linear one takes milliseconds.
        val many = (0L until 10_000L).map { toJane("m$it", it, 1_000 + it) }
        val ms = CpuTime.ms { CategoryCatalog.evidence(many, CategoryMemory.EMPTY) }
        assertTrue(ms < 1_500, "linear, not pairwise: $ms ms of CPU time")
    }
}
