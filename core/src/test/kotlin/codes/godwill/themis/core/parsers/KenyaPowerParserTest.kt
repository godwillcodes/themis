package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.testing.CpuTime
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.TemplateId
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KenyaPowerParserTest {

    private val parser = KenyaPowerParser()
    private val keyMaker = KeyMaker("an-example-secret-of-enough-length".toByteArray())

    private fun body(
        meter: String = "00000000000",
        token: String = "0000-0000-0000-0000-0000",
        date: String = "20261105 14:30",
        amount: String = "500",
        separator: String = "\n",
    ) = listOf(
        "Mtr:$meter",
        "Token:$token",
        "Date:$date",
        "Units:12.3",
        "Amt:$amount",
        "TknAmt:450.00",
        "OtherCharges:50.00",
        "For Details dial *977#",
    ).joinToString(separator)

    private fun message(body: String) = RawMessage("KENYA POWER", 1_800_000_000_000, null, Direction.INBOUND, body)

    private fun parse(body: String) = message(body).let { parser.parse(it, keyMaker.messageKey(it)) }

    private fun event(body: String): ParsedEvent {
        val outcome = parse(body)
        assertIs<Outcome.Event>(outcome)
        return outcome.event
    }

    private fun assertToken(event: ParsedEvent, body: String, amount: Money, printed: LocalDateTime) {
        assertEquals(keyMaker.messageKey(message(body)), event.messageKey)
        assertEquals(Provider.KENYA_POWER, event.provider)
        assertEquals(TemplateId("kplc.token"), event.template)
        assertEquals(1, event.parserVersion)
        assertEquals(EventKind.ELECTRICITY_TOKEN, event.kind)
        assertEquals(EventStatus.COMPLETED, event.status)
        assertEquals(amount, event.amount)
        assertNull(event.fee)
        assertNull(event.balanceAfter)
        assertNull(event.counterpartyName)
        assertNull(event.counterpartyNumber)
        assertNull(event.accountReference)
        assertNull(event.location)
        assertNull(event.countryCode)
        assertNull(event.primaryId)
        assertNull(event.secondaryId)
        assertEquals(printed, event.printedTime)
        assertEquals(12_300L, event.energyWh)
        assertNull(event.sentAtMs)
        assertEquals(1_800_000_000_000, event.receivedAtMs)
    }

    @Test
    fun `a token message printed one field per line`() {
        val text = body()
        assertToken(event(text), text, Money(50_000), LocalDateTime.of(2026, 11, 5, 14, 30))
    }

    @Test
    fun `a token message with Windows line breaks`() {
        val text = body(separator = "\r\n")
        assertToken(event(text), text, Money(50_000), LocalDateTime.of(2026, 11, 5, 14, 30))
    }

    @Test
    fun `a token message printed on one line`() {
        val text = body(amount = "500.00", separator = " ")
        assertToken(event(text), text, Money(50_000), LocalDateTime.of(2026, 11, 5, 14, 30))
    }

    @Test
    fun `a token message with a grouped amount and a time just before midnight`() {
        val text = body(amount = "1,500", date = "20261231 23:59")
        assertToken(event(text), text, Money(150_000), LocalDateTime.of(2026, 12, 31, 23, 59))
    }

    @Test
    fun `no field of a parsed token message holds the token or the meter number`() {
        // Distinct made-up digits, so that a leak cannot hide behind a run of zeros.
        val meter = "98765432101"
        val token = "1357-2468-9753-8642-1029"
        val parsed = event(body(meter = meter, token = token))
        val forbidden = listOf(meter, token, token.replace("-", "")) + token.split("-")
        assertEquals(keyMaker.messageKey(message(body(meter = meter, token = token))), parsed.messageKey)
        // The message key is a keyed hash, checked above; any digits in it are coincidence.
        val fields = ParsedEvent::class.java.declaredFields.filter { it.name != "messageKey" }
        val values = fields.map { field ->
            field.isAccessible = true
            when (val value = field.get(parsed)) {
                is Money -> value.minorUnits.toString()
                null -> ""
                else -> value.toString()
            }
        }
        assertTrue(values.isNotEmpty())
        for (value in values) {
            for (secret in forbidden) assertFalse(secret in value, "a field holds part of the token or meter")
        }
        assertFalse(forbidden.any { it in parsed.toString() })
    }

    @Test
    fun `near misses are unknown`() {
        val nearMisses = listOf(
            body(date = "05/11/2026 14:30"),
            body(date = "20261105"),
            body(date = "20261305 14:30"),
            body(date = "20261131 14:30"),
            body(date = "20261105 24:30"),
            body(token = "0000-0000-0000-0000"),
            body(token = "0000 0000 0000 0000 0000"),
            body(meter = ""),
            body(amount = ""),
            body(amount = "5,00"),
            body(amount = "-500"),
            body().removeSuffix("For Details dial *977#").trimEnd(),
            body().replace("Units:12.3", "Units:twelve"),
            body().replace("TknAmt", "TokenAmt"),
            "Dear customer, your power will be interrupted tomorrow.",
            "Prefix " + body(),
        )
        for (text in nearMisses) assertIs<Outcome.Unknown>(parse(text))
    }

    @Test
    fun `garbage is unknown and quick`() {
        val inputs = listOf(
            "",
            "\n\n\n",
            "x".repeat(20_000),
            "Mtr:" + "0".repeat(20_000),
            body() + " ".repeat(20_000),
            "Mtr:00000000000\n".repeat(25),
            "Mtr:00000000000 Token:" + "0000-".repeat(70),
            "Мтр:00000000000 Токен:0000-0000-0000-0000-0000",
            body().replace("500", "٥٠٠"),
            "🔌".repeat(5_000),
            "\uDC00",
        )
        parse("warm up")
        for (text in inputs) {
            // CPU time, so a busy machine cannot fail it; catastrophic backtracking would take seconds.
            val (outcome, elapsedMs) = CpuTime.measure { parse(text) }
            assertIs<Outcome.Unknown>(outcome)
            assertTrue(elapsedMs < 100, "took $elapsedMs ms")
        }
    }

    @Test
    fun `the parser claims the kenya power sender`() {
        assertEquals(setOf("kenya power"), parser.senders)
        assertEquals(1, parser.version)
    }

    @Test
    fun `units are converted to whole watt-hours without rounding`() {
        val cases = mapOf("12.3" to 12_300L, "0.05" to 50L, "7" to 7_000L, "123.456" to 123_456L)
        for ((printed, expected) in cases) {
            val result = KenyaPowerParser().parse(
                codes.godwill.themis.core.RawMessage("KENYA POWER", 1_800_000_000_000, null, codes.godwill.themis.core.Direction.INBOUND, body().replace("Units:12.3", "Units:$printed")),
                codes.godwill.themis.core.MessageKey("k"),
            )
            val event = (result as codes.godwill.themis.core.Outcome.Event).event
            assertEquals(expected, event.energyWh, "units case $printed")
        }
    }

    @Test
    fun `a year outside this century is unknown`() {
        assertIs<Outcome.Unknown>(parse(body(date = "00001105 14:30")))
        assertIs<Outcome.Unknown>(parse(body(date = "99991105 14:30")))
        assertIs<Outcome.Unknown>(parse(body(date = "19991105 14:30")))
        assertIs<Outcome.Unknown>(parse(body(date = "21001105 14:30")))
        assertEquals(LocalDateTime.of(2000, 1, 1, 0, 0), event(body(date = "20000101 00:00")).printedTime)
        assertEquals(LocalDateTime.of(2099, 12, 31, 23, 59), event(body(date = "20991231 23:59")).printedTime)
    }

    @Test
    fun `a zero amount is not money`() {
        assertIs<Outcome.Unknown>(parse(body(amount = "0")))
        assertIs<Outcome.Unknown>(parse(body(amount = "0.00")))
    }

    @Test
    fun `an overlong message is refused before it is read`() {
        val outcome = parse(body() + " ".repeat(500))
        assertIs<Outcome.Unknown>(outcome)
        assertEquals("TooLong", outcome.failure?.errorType)
        // Short garbage is unknown for not matching, which is a different reason.
        assertNull((parse("Mtr:1") as Outcome.Unknown).failure)
    }

    @Test
    fun `a few spaces or line breaks around the message are tolerated`() {
        for (padding in listOf("\n", " ", "\r\n", "    ")) {
            val text = padding + body() + padding
            assertToken(event(text), text, Money(50_000), LocalDateTime.of(2026, 11, 5, 14, 30))
        }
        assertIs<Outcome.Unknown>(parse("     " + body()))
    }
}
