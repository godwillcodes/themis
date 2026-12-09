package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.testing.CpuTime
import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.TemplateId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Every fixture here is made up: phone numbers 07000000xx, endings XX0000, names like EXAMPLE SHOP. */
class AbsaParserTest {

    private val parser = AbsaParser()
    private val key = MessageKey("fedcbafedcbafedcbafedcbafedcbafe")
    private val receivedAt = 1_800_000_000_000L
    private val sentAt = 1_799_999_990_000L

    private fun message(body: String) = RawMessage("AbsaBank", receivedAt, sentAt, Direction.INBOUND, body)

    private fun parse(body: String): Outcome = parser.parse(message(body), key)

    private fun event(body: String): ParsedEvent {
        val outcome = parse(body)
        if (outcome !is Outcome.Event) fail("Expected an event, got ${outcome::class.simpleName}")
        return outcome.event
    }

    private fun kes(units: Long, cents: Long = 0) = Money(units * 100 + cents, "KES")

    private fun assertCommon(e: ParsedEvent, template: String, kind: EventKind) {
        assertEquals(key, e.messageKey)
        assertEquals(Provider.ABSA, e.provider)
        assertEquals(TemplateId(template), e.template)
        assertEquals(AbsaParser.VERSION, e.parserVersion)
        assertEquals(kind, e.kind)
        assertNull(e.printedTime)
        assertEquals(sentAt, e.sentAtMs)
        assertEquals(receivedAt, e.receivedAtMs)
        assertNull(e.fee)
        assertNull(e.balanceAfter)
    }

    private fun card(descriptor: String, amount: String = "KES1,250.00") =
        "Dear Customer a Debit has been made for $amount in Account ending XX0000 $descriptor. " +
            "please call 0700000001 for any enquiries"

    @Test
    fun `the parser handles the absabank sender only and reports its one version`() {
        assertEquals(setOf("absabank"), parser.senders)
        assertEquals(AbsaParser.VERSION, parser.version)
    }

    // ---------------------------------------------------------------- 1. card debit

    @Test
    fun `card debit with merchant city and country`() {
        val e = event(card("EXAMPLE SHOP Nairobi KE"))
        assertCommon(e, "absa.card_debit", EventKind.CARD_DEBIT)
        assertEquals(EventStatus.COMPLETED, e.status)
        assertEquals(kes(1250), e.amount)
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals("Nairobi", e.location)
        assertEquals("KE", e.countryCode)
        assertEquals("XX0000", e.accountReference)
        assertNull(e.counterpartyNumber)
        assertNull(e.primaryId)
        assertNull(e.secondaryId)
    }

    @Test
    fun `card debit with a ride descriptor`() {
        val e = event(card("UBER *TRIP Amsterdam NL", "KES500.00"))
        assertCommon(e, "absa.card_debit", EventKind.CARD_DEBIT)
        assertEquals(EventStatus.COMPLETED, e.status)
        assertEquals(kes(500), e.amount)
        assertEquals("UBER *TRIP", e.counterpartyName)
        assertEquals("Amsterdam", e.location)
        assertEquals("NL", e.countryCode)
        assertEquals("XX0000", e.accountReference)
    }

    @Test
    fun `card debit that is a pending hold with the country glued to a website`() {
        val e = event(card("UBER * PENDING help.uber.comNL", "KES100.00"))
        assertCommon(e, "absa.card_debit", EventKind.CARD_DEBIT)
        assertEquals(EventStatus.PENDING, e.status)
        assertEquals(kes(100), e.amount)
        assertEquals("UBER * PENDING", e.counterpartyName)
        assertEquals("help.uber.com", e.location)
        assertEquals("NL", e.countryCode)
        assertEquals("XX0000", e.accountReference)
    }

    @Test
    fun `card debit with a phone number before the country`() {
        val e = event(card("EXAMPLE.COM/BILL +0700000000 US", "KES2,000.00"))
        assertCommon(e, "absa.card_debit", EventKind.CARD_DEBIT)
        assertEquals(kes(2000), e.amount)
        assertEquals("EXAMPLE.COM/BILL", e.counterpartyName)
        assertNull(e.location)
        assertEquals("US", e.countryCode)
        assertNull(e.counterpartyNumber)
        assertEquals("XX0000", e.accountReference)
    }

    @Test
    fun `card debit with a lower-case word in the merchant`() {
        val e = event(card("MERCHANT aliexpress Luxembourg LU", "KES3,000.00"))
        assertCommon(e, "absa.card_debit", EventKind.CARD_DEBIT)
        assertEquals(kes(3000), e.amount)
        assertEquals("MERCHANT aliexpress", e.counterpartyName)
        assertEquals("Luxembourg", e.location)
        assertEquals("LU", e.countryCode)
        assertEquals("XX0000", e.accountReference)
    }

    @Test
    fun `card debit with a well-known city in capitals`() {
        val e = event(card("EXAMPLE SHOP NAIROBI KE"))
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals("NAIROBI", e.location)
        assertEquals("KE", e.countryCode)
    }

    @Test
    fun `card debit with an unknown capital word keeps it in the merchant rather than guess a city`() {
        val e = event(card("EXAMPLE SHOP EXAMPLETOWN KE"))
        assertEquals("EXAMPLE SHOP EXAMPLETOWN", e.counterpartyName)
        assertNull(e.location)
        assertEquals("KE", e.countryCode)
    }

    @Test
    fun `card debit with no city or country`() {
        val e = event(card("EXAMPLE SHOP"))
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertNull(e.location)
        assertNull(e.countryCode)
        assertEquals("XX9999", event(card("EXAMPLE SHOP").replace("XX0000", "XX9999")).accountReference)
    }

    @Test
    fun `amounts are read with or without a space, comma or decimals`() {
        assertEquals(kes(1250), event(card("EXAMPLE SHOP Nairobi KE", "KES 1,250.00")).amount)
        assertEquals(kes(1250), event(card("EXAMPLE SHOP Nairobi KE", "KES1250")).amount)
        assertEquals(kes(1250, 50), event(card("EXAMPLE SHOP Nairobi KE", "KES1250.50")).amount)
        assertEquals(kes(12345), event(card("EXAMPLE SHOP Nairobi KE", "KES12345")).amount)
    }

    @Test
    fun `extra spaces and line breaks do not matter`() {
        val e = event("Dear Customer  a Debit has been made for KES1,250.00\nin Account ending XX0000 EXAMPLE SHOP Nairobi KE.  please call 0700000001 for any enquiries")
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals("KE", e.countryCode)
    }

    // ---------------------------------------------------------------- 2 and 3. digital or branch movement

    @Test
    fun `digital or branch debit`() {
        val e = event("Dear Customer a Debit has been made for KES1,250.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries")
        assertCommon(e, "absa.account_debit", EventKind.ACCOUNT_DEBIT)
        assertEquals(EventStatus.COMPLETED, e.status)
        assertEquals(kes(1250), e.amount)
        assertEquals("XX0000", e.accountReference)
        assertNull(e.counterpartyName)
        assertNull(e.location)
        assertNull(e.countryCode)
        assertNull(e.primaryId)
        assertNull(e.secondaryId)
    }

    @Test
    fun `digital or branch debit with a bare amount`() {
        val e = event("Dear Customer a Debit has been made for KES12345 on your Account XX9999 VIA Digital/Branch Banking please call 0700000001 for any enquiries")
        assertCommon(e, "absa.account_debit", EventKind.ACCOUNT_DEBIT)
        assertEquals(kes(12345), e.amount)
        assertEquals("XX9999", e.accountReference)
    }

    @Test
    fun `digital or branch credit`() {
        val e = event("Dear Customer a Credit has been made for KES 5,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries")
        assertCommon(e, "absa.account_credit", EventKind.ACCOUNT_CREDIT)
        assertEquals(kes(5000), e.amount)
        assertEquals("XX0000", e.accountReference)
        assertNull(e.counterpartyName)
    }

    // ---------------------------------------------------------------- 4. reversal

    @Test
    fun `reversal`() {
        val e = event("Absa: A reversal of KES500.00 has been made to account ending XX0000 Call 0700000001 for any queries.")
        assertCommon(e, "absa.reversal", EventKind.REVERSAL)
        assertEquals(kes(500), e.amount)
        assertEquals("XX0000", e.accountReference)
        assertNull(e.counterpartyName)
    }

    // ---------------------------------------------------------------- 5. foreign-currency card charge

    @Test
    fun `foreign currency card charge`() {
        val e = event("Dear Customer, transaction of USD 4.99 has been made on your Absa card X0000 at EXAMPLE STORE Your available balance to spend is 1000.00. Call 0700000001 for queries")
        assertCommon(e, "absa.foreign_card_debit", EventKind.CARD_DEBIT)
        assertEquals(EventStatus.COMPLETED, e.status)
        assertEquals(Money(499, "USD"), e.amount)
        assertEquals("EXAMPLE STORE", e.counterpartyName)
        assertEquals("X0000", e.accountReference)
        assertNull(e.location)
        assertNull(e.countryCode)
    }

    @Test
    fun `foreign currency card charge under one dollar printed without a leading zero`() {
        val e = event("Dear Customer, transaction of USD .99 has been made on your Absa card X0000 at EXAMPLE *APPS Example Your available balance to spend is 1000.00. Call 0700000001 for queries")
        assertEquals(Money(99, "USD"), e.amount)
        // A title-case word is not read as a city here: the template's layout is not known well enough.
        assertEquals("EXAMPLE *APPS Example", e.counterpartyName)
        assertNull(e.location)
    }

    // ---------------------------------------------------------------- 6. merchant refund

    @Test
    fun `merchant refund`() {
        val e = event("A Credit was made at EXAMPLE SHOP +0700000000 US of KES500.00 to Account XX0000 Use your Debit card for more offers.")
        assertCommon(e, "absa.merchant_refund", EventKind.MERCHANT_REFUND)
        assertEquals(kes(500), e.amount)
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals("US", e.countryCode)
        assertNull(e.location)
        assertEquals("XX0000", e.accountReference)
    }

    // ---------------------------------------------------------------- 7. M-PESA payment evidence

    @Test
    fun `mpesa payment evidence`() {
        val e = event("MPESA payment accepted. Cust Ref: 123456 Amt KES: 500.00 Trans ID: 1234567 MPESA Ref: TEST0000001 Recipient: 123456-EXAMPLE SHOP")
        assertCommon(e, "absa.mpesa_payment", EventKind.EVIDENCE_SENT)
        assertEquals(kes(500), e.amount)
        assertEquals("1234567", e.primaryId)
        assertEquals("TEST0000001", e.secondaryId)
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals("123456", e.accountReference)
        assertNull(e.counterpartyNumber)
    }

    // ---------------------------------------------------------------- 8. received from M-PESA

    @Test
    fun `money received from mpesa is evidence that keeps the sender as the payer, never the greeting name`() {
        val e = event("Dear JANE, you have received KES1,000.00, MPESA ref: TEST0000001 to your account XX0000 from JOHN EXAMPLE, 0700000002")
        // Absa sends its own account credit alert for the same money, which is the movement.
        assertCommon(e, "absa.mpesa_received", EventKind.EVIDENCE_RECEIVED)
        assertEquals(kes(1000), e.amount)
        assertEquals("TEST0000001", e.secondaryId)
        assertEquals("XX0000", e.accountReference)
        // Before parser version 2 the sender was dropped, so the credit could not say who paid.
        assertEquals("JOHN EXAMPLE", e.counterpartyName)
        assertEquals("0700000002", e.counterpartyNumber)
        assertNull(e.primaryId)
    }

    @Test
    fun `an mpesa sender without a number, or with no letters, is read plainly`() {
        assertEquals("ACME LIMITED", event("Dear JANE, you have received KES1,000.00 MPESA ref: TEST0000001 to your account XX0000 from ACME LIMITED.").counterpartyName)
        // A sender printed as a number only keeps the number, and is no name.
        val digitsOnly = event("Dear JANE, you have received KES1,000.00 MPESA ref: TEST0000001 to your account XX0000 from 0700000002")
        assertNull(digitsOnly.counterpartyName)
        assertEquals("0700000002", digitsOnly.counterpartyNumber)
    }

    @Test
    fun `a masked or spaced mpesa number never stays inside the payer's name`() {
        fun from(sender: String) = event("Dear JANE, you have received KES1,000.00 MPESA ref: TEST0000001 to your account XX0000 from $sender")
        val masked = from("JOHN EXAMPLE 07****0000")
        assertEquals("JOHN EXAMPLE", masked.counterpartyName)
        assertNull(masked.counterpartyNumber)
        assertEquals("JOHN EXAMPLE", from("JOHN EXAMPLE, 07XXXX9999").counterpartyName)
        val spaced = from("JOHN EXAMPLE +254 700 000 002")
        assertEquals("JOHN EXAMPLE", spaced.counterpartyName)
        assertEquals("+254700000002", spaced.counterpartyNumber)
        // A name that merely ends in a number-like word is left alone when it is not a phone.
        assertEquals("SUNRISE SOLAR LTD", from("SUNRISE SOLAR LTD").counterpartyName)
    }

    @Test
    fun `money received from mpesa without an account ending`() {
        val e = event("Dear JANE EXAMPLE, you have received KES1,000.00 MPESA ref: TEST0000001 to your account.")
        assertEquals(kes(1000), e.amount)
        assertEquals("TEST0000001", e.secondaryId)
        assertNull(e.accountReference)
        assertNull(e.counterpartyName)
    }

    // ---------------------------------------------------------------- sensitive

    @Test
    fun `one-time PINs, activation and verification codes and passwords are sensitive however worded`() {
        val bodies = listOf(
            "Dear Customer, Your One Time activation PIN for your request, with a PIN of 1234 is valid for 5 minutes.",
            "Dear Customer, the activation code to add Funds transfer beneficiary is 123456 and reference number TEST0000001.",
            "Dear Customer, the activation code to view card details is 123456.",
            "Your OTP is 123456. Do not share it with anyone.",
            "123456 is your Absa one-time password.",
            "Use 1234 as your one time passcode to log in.",
            "Your verification code is 9999.",
            "Absa: your security code for this login is 123456",
            "Your new PIN is 1234.",
            "Your temporary password is TEST0000001",
            "Your authentication code: 123456",
            "Your code is 123456",
            "Absa: OTP 123456 for KES1,250.00 at EXAMPLE SHOP",
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 EXAMPLE SHOP Nairobi KE. Your OTP is 1234. please call 0700000001",
            // A full money shape with a real secret inside it.
            card("EXAMPLE SHOP Nairobi KE. Your OTP is 1234"),
            card("EXAMPLE SHOP. 482193 is your one time passcode"),
            "Dear Customer, transaction of USD 4.99 has been made on your Absa card X0000 at EXAMPLE STORE PIN: 4821 Your available balance to spend is 1000.00. Call 0700000001 for queries",
            "MPESA payment accepted. Cust Ref: 123456 Amt KES: 500.00 Trans ID: 1234567 MPESA Ref: TEST0000001 Recipient: 123456-EXAMPLE SHOP code 4821",
            // A secret word in a template's own text, outside any merchant or name, with no value next to it.
            "A Credit was made at EXAMPLE SHOP of KES500.00 to Account XX0000 Use your PIN to shop.",
        )
        for (body in bodies) {
            val outcome = parse(body)
            assertIs<Outcome.Sensitive>(outcome, "a reworded OTP must be Sensitive")
            assertEquals(TemplateId("absa.sensitive"), outcome.template)
        }
    }

    // ---------------------------------------------------------------- ignored

    @Test
    fun `notices are ignored`() {
        val cases = mapOf(
            "Happy Mashujaa Day from Absa Bank. We celebrate our heroes with you." to "absa.holiday_notice",
            "Your feedback matters. Please complete the Kenya Bankers Association customer survey at example.com" to "absa.survey",
            "Dear Customer, we are experiencing an interruption on our mobile banking service. We apologise for the inconvenience." to "absa.service_notice",
            "Dear Customer, our email service has been restored. Thank you for your patience." to "absa.service_notice",
            "Dear Customer, it's International Fraud Awareness Week. Stay alert." to "absa.fraud_awareness",
            "Fraud Alert! Scammers may pretend to be Absa staff. Hang up and call 0700000001." to "absa.fraud_awareness",
            "Dear Customer, never share your account or card details with anyone." to "absa.fraud_awareness",
            "Fraud Alert! Scammers may ask for your PIN. Never share it with anyone." to "absa.fraud_awareness",
        )
        for ((body, template) in cases) {
            val outcome = parse(body)
            assertIs<Outcome.Ignored>(outcome)
            assertEquals(TemplateId(template), outcome.template)
        }
    }

    // ---------------------------------------------------------------- near misses

    @Test
    fun `a promotion that mentions a debit card is not a card debit`() {
        val bodies = listOf(
            "Dear Customer, get 10% cash back when you pay with your Absa Debit card at EXAMPLE SHOP. T&Cs apply.",
            "Dear Customer a Debit card is waiting for you at your branch. please call 0700000001 for any enquiries",
            "Dear Customer a Debit has been made easy with Absa. Account ending XX0000 now earns rewards.",
        )
        for (body in bodies) {
            val outcome = parse(body)
            assertTrue(outcome !is Outcome.Event, "a promotion must never become money")
        }
        assertIs<Outcome.Unknown>(parse(bodies[0]))
    }

    @Test
    fun `an amount that does not read is unknown, never a guess`() {
        assertIs<Outcome.Unknown>(parse(card("EXAMPLE SHOP Nairobi KE", "KES1,2,3")))
        assertIs<Outcome.Unknown>(parse(card("EXAMPLE SHOP Nairobi KE", "KES")))
    }

    @Test
    fun `garbage is unknown and fast`() {
        val bodies = listOf(
            "",
            "   ",
            "hello",
            "\u0000\u0001‮",
            "Dear Customer a Debit has been made for KES" + "1,".repeat(5000),
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 " + "A ".repeat(700),
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 " + "aaaa.".repeat(150),
            "A Credit was made at " + "EXAMPLE ".repeat(150) + "of KES",
            "MPESA payment accepted. Cust Ref: " + "1 ".repeat(700),
            "Dear " + "J".repeat(500) + ", you have received KES",
            "Dear Customer, transaction of USD " + "9".repeat(1000),
            "x".repeat(100_000),
            (1..400).joinToString(" ") { "KES$it" },
        )
        for (body in bodies) {
            // CPU time, so a busy machine cannot fail it; catastrophic backtracking would take seconds.
            val (outcome, elapsedMs) = CpuTime.measure { parse(body) }
            assertIs<Outcome.Unknown>(outcome)
            assertTrue(elapsedMs < 100, "parsing took ${elapsedMs}ms")
        }
    }

    @Test
    fun `random input never throws and never becomes money`() {
        val random = java.util.Random(42)
        val alphabet = "Dear Customer a Debit Credit has been made for KES 1,250.00 XX0000 in Account ending VIA . please call MPESA Ref: \n"
        val moneyShape = Regex("has been made for|Amt KES", RegexOption.IGNORE_CASE)
        repeat(2000) {
            val body = buildString { repeat(random.nextInt(300)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            val outcome = parse(body)
            if (outcome is Outcome.Event) {
                assertTrue(outcome.event.amount != null)
                assertTrue(moneyShape.containsMatchIn(AbsaParser.normalise(body) ?: ""), "an event from text without a money shape")
            }
        }
    }

    @Test
    fun `the classifier accepts the parser's events`() {
        val classifier = Classifier(listOf(AbsaParser()), KeyMaker("an-example-secret-of-enough-length".toByteArray()))
        val classified = classifier.classify(message(card("EXAMPLE SHOP Nairobi KE")))
        val outcome = classified?.outcome
        assertIs<Outcome.Event>(outcome)
        assertEquals(EventKind.CARD_DEBIT, outcome.event.kind)
    }

    // ---------------------------------------------------------------- review fixes

    private fun foreign(amount: String, merchant: String = "EXAMPLE STORE") =
        "Dear Customer, transaction of $amount has been made on your Absa card X0000 at $merchant " +
            "Your available balance to spend is 1000.00. Call 0700000001 for queries"

    private fun mpesaPayment(recipient: String, amount: String = "500.00") =
        "MPESA payment accepted. Cust Ref: 123456 Amt KES: $amount Trans ID: 1234567 MPESA Ref: TEST0000001 Recipient: $recipient"

    @Test
    fun `card debits at merchants named with secret words stay money`() {
        val cases = listOf(
            Triple(card("CODE ACADEMY Nairobi KE"), kes(1250), "CODE ACADEMY"),
            Triple(card("KPLC PREPAID TOKEN NAIROBI KE"), kes(1250), "KPLC PREPAID TOKEN"),
            Triple(card("PIN POINT SALON Nairobi KE"), kes(1250), "PIN POINT SALON"),
            Triple(card("ONE TIME FITNESS Nairobi KE"), kes(1250), "ONE TIME FITNESS"),
            Triple(card("ID VERIFICATION SVC US", "KES2,000.00"), kes(2000), "ID VERIFICATION SVC"),
            Triple(card("CODE.ORG US", "KES300.00"), kes(300), "CODE.ORG"),
            Triple(card("PASSWORD MANAGER US", "KES450.00"), kes(450), "PASSWORD MANAGER"),
            Triple(foreign("USD 20.00", "CLAUDE CODE"), Money(2000, "USD"), "CLAUDE CODE"),
            Triple(mpesaPayment("123456-KPLC TOKEN"), kes(500), "KPLC TOKEN"),
        )
        for ((body, amount, merchant) in cases) {
            val outcome = parse(body)
            assertIs<Outcome.Event>(outcome, "a merchant named with a secret word is still money")
            assertEquals(amount, outcome.event.amount)
            assertEquals(merchant, outcome.event.counterpartyName)
        }
    }

    @Test
    fun `a money-shaped message is never ignored`() {
        val bodies = listOf(
            "Dear Customer a Credit has been made for KES200.00 in Account ending XX0000 HAPPY MART Nairobi KE. please call 0700000001 for any enquiries",
            "Dear Customer a Debit has been made for KES1,000.00 on your Account XX0000 VIA ATM MAINTENANCE FEE please call 0700000001",
            "Dear Customer, KES 5,000.00 has been restored to your account XX0000.",
            "Dear Customer a Debit has been made for KES1,250.00 at EXAMPLE SHOP. Rate us at example.com feedback",
            "Dear Customer, Ksh 500 was moved during maintenance.",
            "Dear Customer, a fraud attempt of USD 20.00 was stopped.",
            "Season's Greetings! Enjoy EUR5 off with Absa.",
        )
        for (body in bodies) assertIs<Outcome.Unknown>(parse(body), "a notice word must not hide an amount")
        // The notices themselves stay ignored.
        assertIs<Outcome.Ignored>(parse("Dear Customer, our email service has been restored. Thank you for your patience."))
    }

    @Test
    fun `a descriptor never prints its merchant or place`() {
        val d = AbsaParser.descriptor("EXAMPLE SHOP Nairobi KE")
        assertEquals("EXAMPLE SHOP", d.merchant)
        assertTrue("EXAMPLE" !in d.toString() && "Nairobi" !in d.toString() && "KE" !in d.toString())
    }

    @Test
    fun `a secret handed over inside fraud advice is still sensitive`() {
        val bodies = listOf(
            "Your new PIN is ab12cd. Do not share it with anyone.",
            "Your one-time PIN is 12-34-56. Never share it.",
            "Your temporary password is Xy7-kq. Never share it with anyone.",
            "Your login token is K9-PQ-ZZ. Do not share.",
            "Your code: abcdef. Never share it.",
            // A code-like number inside fraud advice.
            "Do not share your PIN. Reference 482193.",
        )
        for (body in bodies) assertIs<Outcome.Sensitive>(parse(body))
        assertIs<Outcome.Ignored>(parse("Fraud Alert! Scammers may ask for your PIN. Never share it with anyone."))
        assertIs<Outcome.Ignored>(parse("Never share your code or CVV with anyone."))
    }

    @Test
    fun `these secret words are sensitive even inside fraud advice`() {
        for (word in listOf("OTP", "one-time PIN", "onetime code", "activation key", "verification link", "password", "pass word", "passcode", "token")) {
            assertIs<Outcome.Sensitive>(parse("Never share your $word with anyone."), "\"$word\" inside fraud advice")
        }
    }

    @Test
    fun `every secret word on its own is sensitive`() {
        for (word in listOf("OTP", "one time", "one-time", "activation", "verification", "passcode", "password", "pass word", "code", "PIN", "token", "CVV", "CVC")) {
            assertIs<Outcome.Sensitive>(parse("Absa: here is your $word 482193 for today."), "\"$word\"")
        }
        // Inside another word, a secret word does not count.
        assertIs<Outcome.Unknown>(parse("Absa: your spinning class 482193 is booked."))
    }

    @Test
    fun `declined or failed wording is never a completed event`() {
        val bodies = listOf(
            card("EXAMPLE SHOP Nairobi KE DECLINED"),
            card("EXAMPLE SHOP Nairobi KE. Transaction failed"),
            card("EXAMPLE SHOP unsuccessful"),
            card("EXAMPLE SHOP reversed"),
            foreign("USD 4.99", "EXAMPLE STORE DECLINED"),
            mpesaPayment("123456-EXAMPLE SHOP FAILED"),
        )
        for (body in bodies) assertTrue(parse(body) !is Outcome.Event, "a declined charge must never be money")
    }

    @Test
    fun `text after a known footer is not accepted`() {
        val bodies = listOf(
            card("EXAMPLE SHOP Nairobi KE") + ". Reply STOP to opt out",
            "Dear Customer a Debit has been made for KES1,250.00 on your Account XX0000 VIA Digital Banking please call 0700000001 for any enquiries. Win big today",
            "Absa: A reversal of KES500.00 has been made to account ending XX0000 Call 0700000001 for any queries. Extra",
            foreign("USD 4.99") + " Extra",
            "A Credit was made at EXAMPLE SHOP of KES500.00 to Account XX0000 Use your Debit card for more offers. Extra.",
            "Dear JANE, you have received KES1,000.00 MPESA ref: TEST0000001 and more",
        )
        for (body in bodies) assertIs<Outcome.Unknown>(parse(body))
    }

    @Test
    fun `look-alike letters in an ID or currency position are unknown`() {
        // The Kelvin sign folds onto K, and the long s onto s, under case-insensitive matching.
        assertIs<Outcome.Unknown>(parse(card("EXAMPLE SHOP Nairobi KE", "\u212AES1,250.00")))
        assertIs<Outcome.Unknown>(parse(mpesaPayment("123456-EXAMPLE SHOP").replace("TEST0000001", "TE\u017FT0000001")))
        assertIs<Outcome.Unknown>(parse(foreign("U\u017FD 4.99")))
        // A non-ASCII letter in a merchant name is fine.
        assertEquals("CAFÉ EXAMPLE", event(card("CAFÉ EXAMPLE Nairobi KE")).counterpartyName)
    }

    @Test
    fun `only real currencies are read and zero amounts are not money`() {
        assertIs<Outcome.Unknown>(parse(foreign("XYZ 4.99")))
        assertEquals(Money(499, "EUR"), event(foreign("EUR 4.99")).amount)
        assertEquals(Money(1000, "GBP"), event(foreign("gbp 10.00")).amount)
        // A zero card charge is a merchant checking the card: known, and no money.
        assertEquals(TemplateId("absa.card_check"), (parse(foreign("USD 0.00")) as Outcome.Ignored).template)
        assertEquals(TemplateId("absa.card_check"), (parse(foreign("USD .00")) as Outcome.Ignored).template)
        assertEquals(TemplateId("absa.card_check"), (parse(card("EXAMPLE SHOP Nairobi KE", "KES0.00")) as Outcome.Ignored).template)
        // Any other zero amount is unknown.
        assertIs<Outcome.Unknown>(parse("Dear Customer a Credit has been made for KES0.00 on your Account XX0000 VIA Digital Banking please call 0700000001 for any enquiries"))
        assertIs<Outcome.Unknown>(parse("Absa: A reversal of KES 0 has been made to account ending XX0000 Call 0700000001 for any queries."))
        assertIs<Outcome.Unknown>(parse(mpesaPayment("123456-EXAMPLE SHOP", "0.00")))
    }

    @Test
    fun `descriptor words are not guessed into places or holds`() {
        val java = event(card("Java House"))
        assertEquals("Java House", java.counterpartyName)
        assertNull(java.location)
        val no = event(card("EXAMPLE SHOP NO"))
        assertEquals("EXAMPLE SHOP NO", no.counterpartyName)
        assertNull(no.countryCode)
        val stores = event(card("PENDING STORES Nairobi KE"))
        assertEquals(EventStatus.COMPLETED, stores.status)
        assertEquals("PENDING STORES", stores.counterpartyName)
        // A word-like country code is read after a known city, a website or a phone number.
        assertEquals("NO", event(card("EXAMPLE SHOP OSLO NO")).countryCode)
        assertEquals("IT", event(card("EXAMPLE SHOP Milan IT")).countryCode)
        assertEquals("IN", event(card("EXAMPLE.COM/BILL +0700000000 IN")).countryCode)
        assertEquals("NO", event(card("EXAMPLE shop.example.com NO")).countryCode)
        // Two capital letters that are no country are left alone.
        assertNull(event(card("EXAMPLE SHOP XQ")).countryCode)
        assertNull(event(card("EXAMPLE help.example.comXQ")).countryCode)
        // A known city is read in any capitalisation; an unknown title-case word is not.
        assertEquals("Mombasa", event(card("EXAMPLE SHOP Mombasa KE")).location)
        assertEquals("mombasa", event(card("EXAMPLE SHOP mombasa KE")).location)
        assertNull(event(card("EXAMPLE SHOP Exampletown KE")).location)
        // Holds.
        assertEquals(EventStatus.PENDING, event(card("UBER*PENDING help.uber.comNL")).status)
        assertEquals(EventStatus.PENDING, event(card("BOLT PENDING Tallinn EE")).status)
        assertEquals(EventStatus.PENDING, event(card("EXAMPLE * PENDING, help.example.com US")).status)
        assertEquals(EventStatus.COMPLETED, event(card("EXAMPLE PENDINGTON Nairobi KE")).status)
        assertEquals(EventStatus.PENDING, event(foreign("USD 4.99", "EXAMPLE * PENDING")).status)
    }

    @Test
    fun `every account movement channel is read`() {
        for (channel in listOf("Digital", "Branch", "Digital/Branch")) {
            val e = event("Dear Customer a Debit has been made for KES1,250.00 on your Account XX0000 VIA $channel Banking please call 0700000001 for any enquiries")
            assertEquals(kes(1250), e.amount, channel)
        }
    }

    @Test
    fun `a reversal is read with or without the Absa prefix`() {
        for (prefix in listOf("Absa: ", "Absa ", "")) {
            val e = event("${prefix}A reversal of KES500.00 has been made to account ending XX0000 Call 0700000001 for any queries.")
            assertEquals(kes(500), e.amount)
        }
    }

    @Test
    fun `the KES marker may carry a full stop or a colon`() {
        for (marker in listOf("KES", "KES ", "KES.", "KES:", "KES. ")) {
            assertEquals(kes(1250), event(card("EXAMPLE SHOP Nairobi KE", "${marker}1,250.00")).amount, marker)
        }
    }

    @Test
    fun `an overlong message is not read even when its words would match`() {
        val padded = card("EXAMPLE SHOP Nairobi KE").replace(" please", " ".repeat(1700) + "please")
        val outcome = parse(padded)
        assertIs<Outcome.Unknown>(outcome)
        assertEquals("TooLong", outcome.failure?.errorType)
        assertIs<Outcome.Event>(parse(card("EXAMPLE SHOP Nairobi KE").replace(" please", " ".repeat(1400) + "please")))
    }

    @Test
    fun `every notice word is recognised`() {
        val holiday = listOf("Happy Holidays from Absa.", "Merry Christmas from Absa.", "Season's Greetings from Absa.", "Seasons Greetings from Absa.", "Eid Mubarak from Absa.")
        for (body in holiday) assertEquals(TemplateId("absa.holiday_notice"), (parse(body) as Outcome.Ignored).template, body)
        val service = listOf(
            "interruption", "interrupted", "restored", "restoration", "downtime", "maintenance", "unavailable",
            "intermittent", "outage", "disruption", "resumed",
        )
        for (word in service) {
            assertEquals(TemplateId("absa.service_notice"), (parse("Dear Customer, mobile banking $word notice.") as Outcome.Ignored).template, word)
        }
        assertEquals(TemplateId("absa.service_notice"), (parse("We apologize for any inconvenience.") as Outcome.Ignored).template)
        for (body in listOf("Your feedback matters.", "Take our survey.", "Rate us today.", "Rate our app.")) {
            assertEquals(TemplateId("absa.survey"), (parse(body) as Outcome.Ignored).template, body)
        }
    }
}
