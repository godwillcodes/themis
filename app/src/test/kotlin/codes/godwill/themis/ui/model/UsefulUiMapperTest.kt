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
}
