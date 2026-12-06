package codes.godwill.themis.ui.model

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The useful pieces as the screen gets them. Made-up sends only. */
class UsefulUiMapperTest {
    private fun ms(d: Int, h: Int = 12) = LocalDateTime.of(2026, 12, d, h, 0).atZone(NAIROBI).toInstant().toEpochMilli()

    private fun send(k: String, day: Int, shillings: Long, fee: Long? = null) = LedgerEntry(
        key = TransactionKey.restore("msg:$k"), aliases = emptySet(), account = Provider.AIRTEL_MONEY, kind = EventKind.SEND_TO_PERSON,
        status = EventStatus.COMPLETED, treatment = Treatment.SPENDING, amount = Money(shillings * 100), fee = fee?.let { Money(it * 100) },
        occurredAtMs = ms(day), timeIsApproximate = false, counterpartyName = "JANE EXAMPLE", counterpartyNumber = "0700000070",
        counterpartyInstitution = null, accountReference = null, location = null, countryCode = null, balanceAfter = null, energyWh = null,
        ids = setOf(k), messageKeys = setOf(MessageKey(k)), refundOf = null,
    )

    private fun map(entries: List<LedgerEntry>, asOfDay: Int): UsefulUi {
        val all = Insights.compute(InsightInput(Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList()), ms(asOfDay, 20)))
        return UsefulUiMapper.map(all.useful, LocalDate.of(2026, 12, asOfDay)) { null }
    }

    @Test fun `days before the messages start are unknown, not spent`() {
        val pace = map(listOf(send("a", 20, 100)), 24).pace!!
        val marks = pace.days
        assertTrue((0 until 19).all { marks[it] == DayMark.UNKNOWN })
        assertEquals(1, marks.count { it == DayMark.SPENT })
        assertEquals(3, marks.count { it == DayMark.QUIET })
        assertEquals(DayMark.TODAY, marks[23])
    }

    @Test fun `the pace headline opens to lines that add up to it`() {
        val ui = map((1..3).map { send("x$it", it, 1_000, fee = 13) }, 4)
        val pace = ui.pace!!
        val figure = ui.figures.getValue(pace.outFigureId)
        assertEquals(pace.outSoFar.minor, figure.total.minorUnits)
        assertEquals(6, figure.lines.size) // three sends and their three fees
    }

    @Test fun `every id the cards can open has a figure behind it`() {
        val ui = map((1..3).map { send("x$it", it, 1_000, fee = 13) }, 4)
        val ids = listOfNotNull(ui.pace?.outFigureId) + ui.comingUp.map { it.figureId } +
            ui.feeRoutes?.routes.orEmpty().map { it.figureId } + ui.headsUp?.twice.orEmpty().map { it.figureId }
        assertTrue(ids.isNotEmpty())
        ids.forEach { assertTrue(it, it in ui.figures) }
    }

    private fun at(month: Int, d: Int, h: Int = 12) = LocalDateTime.of(2026, month, d, h, 0).atZone(NAIROBI).toInstant().toEpochMilli()

    @Test fun `every useful figure opens from the insights screen, and its rows add up to it`() {
        // A steady monthly send (so one is coming up), weekly shop payments with fees, all made up.
        val monthly = (8..11).map { m -> send("rent$m", 1, 15_000, fee = 50).copy(occurredAtMs = at(m, 5)) }
        val shop = (1..4).map { d -> send("s$d", d, 300, fee = 7).copy(counterpartyName = "EXAMPLE SHOP", counterpartyNumber = null, kind = EventKind.PAYMENT) }
        // Two identical Absa card charges three minutes apart: a possible double charge.
        val card = { k: String, h: Int, m: Int -> send(k, 3, 640).copy(
            account = Provider.ABSA, kind = EventKind.CARD_DEBIT, counterpartyName = "EXAMPLE CAFE", counterpartyNumber = null,
            occurredAtMs = LocalDateTime.of(2026, 12, 3, h, m).atZone(NAIROBI).toInstant().toEpochMilli(),
        ) }
        val twice = listOf(card("c1", 13, 0), card("c2", 13, 3))
        val entries = (monthly + shop + twice).sortedBy { it.occurredAtMs }
        val ledger = Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList())
        val all = Insights.compute(InsightInput(ledger, ms(4, 20)))
        val byKey = entries.associateBy { it.key }
        val ui = InsightUiMapper.map(all, emptyList(), rowOf = { k -> byKey[k]?.let { LedgerUiMapper.row(it) } }, subjectName = { null })
        val useful = ui.useful
        assertTrue("the pace card has a figure", useful.pace != null)
        assertTrue("a payment is coming up", useful.comingUp.isNotEmpty())
        assertTrue("fees have routes", useful.feeRoutes != null)
        assertTrue("a double charge is worth a look", useful.headsUp?.twice.orEmpty().isNotEmpty())
        // Every amount a card shows, by the figure it opens.
        val shown = buildList {
            useful.pace?.let { add(it.outFigureId to it.outSoFar) }
            useful.comingUp.forEach { add(it.figureId to it.usual) }
            useful.feeRoutes?.routes?.forEach { add(it.figureId to it.fees) }
            useful.headsUp?.twice?.forEach { add(it.figureId to it.amount) }
        }
        var explained = 0
        for ((id, onCard) in shown) {
            val figure = ui.figures[id]
            assertTrue("$id opens", figure != null)
            figure!!
            assertTrue(figure.title is FigureTitle.Useful)
            // The tapped amount is the list's total, or the page names it and says what the total is made of.
            if (onCard != figure.total) {
                assertEquals("$id names the card's amount", onCard, figure.cardFigure)
                explained++
            } else {
                assertEquals("$id needs no note", null, figure.cardFigure)
            }
            val group = figure.groups.single()
            assertEquals("$id has every row", 0, group.missing)
            assertEquals("$id adds up", figure.total.minor, group.lines.sumOf { it.amount.minor })
        }
        assertTrue("the usual payment and the double charge are explained", explained >= 2)
    }
}
