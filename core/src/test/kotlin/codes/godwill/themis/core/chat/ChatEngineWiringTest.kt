package codes.godwill.themis.core.chat

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceCheckRecord
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.coach.DailyCoach
import codes.godwill.themis.core.daily.UsualDay
import codes.godwill.themis.core.daily.dailyUpdate
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.income.IncomeSources
import codes.godwill.themis.core.insights.Fx
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ask Themis and the daily coach on the engine's own rules: payers from IncomeSources, the balance
 * check's answers in the ledger block, and one usual day shared with the daily update. Synthetic data.
 */
class ChatEngineWiringTest {
    private val asOf = Fx.ms(2026, 12, 20, 21)
    private val incomes = listOf(
        Fx.entry("i1", Fx.ms(2026, 12, 1, 9), 184_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME, name = "ACME LIMITED"),
        Fx.entry("i2", Fx.ms(2026, 12, 5, 9), 1_000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.INCOME, name = "Acme Limited."),
        Fx.entry("i3", Fx.ms(2026, 12, 7, 9), 45_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME, name = "SUNRISE SOLAR LTD"),
        Fx.entry("i4", Fx.ms(2026, 12, 8, 9), 12_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME),
        // A move from Absa into Airtel Money: never income, never a payer.
        Fx.entry("t1", Fx.ms(2026, 12, 9, 9), 20_000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER, name = "ABSA BANK KENYA"),
    )
    private val spends = (1..20).map { d -> Fx.entry("s$d", Fx.ms(2026, 12, d, 13), 100L * d) }
    private val ledger = Fx.ledger(incomes + spends)
    private val anchor = BalanceAnchor(Provider.ABSA, Money(50_000_00), Fx.ms(2026, 12, 10, 9), confirmed = true)
    private val check = BalanceCheckRecord(Provider.ABSA, lastAnsweredAtMs = Fx.ms(2026, 12, 10, 9), snoozedUntilMs = Fx.ms(2026, 12, 22, 9))
    private fun data() = ChatData(DigestDetail(ledger, categoryOf = { null }, anchors = listOf(anchor)), asOf, extras = ChatExtras(balanceChecks = listOf(check)))
    private fun tools() = ChatTools(data(), DigestScope.FULL_DETAIL, FigureBook())

    @Test
    fun `income by payer groups spellings as the engine does, keeps transfers out, and adds up to IncomeSources`() {
        val out = tools().run("income_by_payer", Json.obj("from" to Json.str("2026-12-01"), "to" to Json.str("2026-12-20"))).content
        val engine = IncomeSources.forMonth(ledger, YearMonth.of(2026, 12))
        assertEquals(3, engine.lines.size)
        assertTrue(out.contains("ACME LIMITED"), out)
        assertFalse(out.contains("Acme Limited."), "one payer, however it is spelt")
        assertFalse(out.contains("ABSA BANK"), "a transfer is never a payer")
        // 184,000 + 1,000 from Acme: the engine's figure.
        assertEquals(Money(185_000_00), engine.sources.first().total)
        assertTrue(out.contains("185000") || out.contains("185,000"), out)
    }

    @Test
    fun `the ledger block names every income's payer or says none, and the balance check's answers`() {
        val block = tools().ledgerBlock()
        assertTrue(block.contains("(payer ACME LIMITED)"))
        assertTrue(block.contains("(payer Acme Limited.)"))
        assertTrue(block.contains("(no payer named)"))
        assertTrue(block.contains("The owner confirmed Absa held"))
        assertTrue(block.contains("answered Right to the balance check"))
        assertTrue(block.contains("Balance check, Absa: last answered 2026-12-10; the owner asked to be asked later, not before 2026-12-22"), block)
    }

    @Test
    fun `the coach's usual day is the daily update's usual day`() {
        val plan = DailyCoach.plan(data(), CoachKind.EVENING, budgetMinor = null)
        val today = DigestPeriod.dateOf(asOf)
        assertEquals(dailyUpdate(ledger, asOf).usual?.minorUnits, plan.usualDay)
        assertEquals(UsualDay.of(ledger, today)?.amount?.minorUnits, plan.usualDay)
        // The morning run looks at yesterday: the same rule, one day earlier.
        val morning = DailyCoach.plan(data(), CoachKind.MORNING, budgetMinor = null)
        assertEquals(UsualDay.of(ledger, today.minusDays(1))?.amount?.minorUnits, morning.usualDay)
    }

    @Test
    fun `with under a week of history there is no usual day for either`() {
        val short = Fx.ledger(listOf(Fx.entry("x", Fx.ms(2026, 12, 17, 9), 500)))
        val d = ChatData(DigestDetail(short, categoryOf = { null }), asOf)
        assertNull(DailyCoach.plan(d, CoachKind.EVENING, null).usualDay)
        assertNull(dailyUpdate(short, asOf).usual)
        assertTrue(Json.render(DailyCoach.facts(DailyCoach.plan(d, CoachKind.EVENING, null), FigureBook())).contains("under a week"))
    }

    @Test
    fun `a payment's place is one more column, only when the owner keeps places`() {
        val without = tools().ledgerBlock()
        assertFalse(without.contains("place ("), "no places kept: the block is as before")
        val place = codes.godwill.themis.core.places.PaymentPlace(-1.2921, 36.8219, 7.4f, "gps", Fx.ms(2026, 12, 3, 13), Fx.ms(2026, 12, 3, 13), codes.godwill.themis.core.places.PlaceSource.FRESH)
        val d = ChatData(DigestDetail(ledger, categoryOf = { null }), asOf, extras = ChatExtras(places = mapOf(Fx.key("s3") to place)))
        val block = ChatTools(d, DigestScope.FULL_DETAIL, FigureBook()).ledgerBlock()
        assertTrue(block.contains("|place (latitude,longitude"))
        val line = block.lines().single { it.contains("-1.29210,36.82190") }
        assertTrue(line.endsWith("|-1.29210,36.82190 within 8 m; when the text arrived"), line)
        assertTrue(line.contains("2026-12-03"), line)
    }

    @Test
    fun `each place says how it was taken, never that every one is from when the text arrived`() {
        val sms = Fx.ms(2026, 12, 3, 13)
        fun block(source: codes.godwill.themis.core.places.PlaceSource, fixAt: Long): String {
            val place = codes.godwill.themis.core.places.PaymentPlace(-1.2921, 36.8219, 7.4f, "gps", fixAt, sms, source)
            val d = ChatData(DigestDetail(ledger, categoryOf = { null }), asOf, extras = ChatExtras(places = mapOf(Fx.key("s3") to place)))
            return ChatTools(d, DigestScope.FULL_DETAIL, FigureBook()).ledgerBlock()
        }
        val opened = block(codes.godwill.themis.core.places.PlaceSource.APP_OPEN, sms + 2 * 60_000)
        assertFalse(opened.contains("where the phone was when the payment's text arrived"), "the header says every place is from when the text arrived")
        assertTrue(opened.lines().single { it.contains("-1.29210,36.82190") }.endsWith("; taken when Themis was opened, 2 min after the text arrived"))
        val recent = block(codes.godwill.themis.core.places.PlaceSource.RECENT, sms - 90_000)
        assertTrue(recent.lines().single { it.contains("-1.29210,36.82190") }.endsWith("; the phone's last fix, 1 min before the text arrived"))
    }
}
