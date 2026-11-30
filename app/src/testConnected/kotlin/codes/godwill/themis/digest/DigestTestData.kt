package codes.godwill.themis.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.InsightDefaults
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.key.AeadWrapper
import java.time.LocalDateTime
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A small made-up ledger for the digest tests. Every name, number and amount is synthetic. */
object DigestTestData {
    const val PERSON = "JANE EXAMPLE"
    const val PERSON_NUMBER = "0700000042"

    /** Made-up keys of the right shape (the audit allows TESTKEY and zeros only), told apart by their length. */
    const val KEY_A = "sk-ant-api03-TESTKEY000000000000000000000000000000"
    const val KEY_B = "sk-ant-api03-TESTKEY0000000000000000000000000000000"

    val asOf: Long = ms(2026, 11, 20, 18)

    fun ms(y: Int, mo: Int, d: Int, h: Int = 12): Long = LocalDateTime.of(y, mo, d, h, 0).atZone(NAIROBI).toInstant().toEpochMilli()

    private fun entry(k: String, at: Long, shillings: Long, kind: EventKind, account: Provider, name: String, number: String? = null) = LedgerEntry(
        key = TransactionKey.restore("msg:$k"), aliases = emptySet(), account = account, kind = kind, status = EventStatus.COMPLETED,
        treatment = Treatment.SPENDING, amount = Money(shillings * 100), fee = if (account == Provider.AIRTEL_MONEY) Money(1000) else null,
        occurredAtMs = at, timeIsApproximate = false, counterpartyName = name, counterpartyNumber = number,
        counterpartyInstitution = null, accountReference = "XX0000", location = null, countryCode = null,
        balanceAfter = null, energyWh = null, ids = setOf("TEST0000001"), messageKeys = setOf(MessageKey(k)), refundOf = null,
    )

    fun ledger(): Ledger {
        val entries = listOf(
            entry("sep-shop", ms(2026, 9, 2), 800, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("oct-shop", ms(2026, 10, 5), 1000, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("oct-jane", ms(2026, 10, 6), 1500, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, PERSON, PERSON_NUMBER),
            entry("nov-shop", ms(2026, 11, 3), 2400, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("nov-jane", ms(2026, 11, 4), 1500, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, PERSON, PERSON_NUMBER),
            entry("nov-cafe", ms(2026, 11, 6), 655, EventKind.CARD_DEBIT, Provider.ABSA, "SUNRISE BAKERY"),
            entry("nov-19", ms(2026, 11, 19, 9), 120, EventKind.PAYMENT, Provider.AIRTEL_MONEY, "MATATU EXAMPLE"),
        ).sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
        return Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList())
    }

    /** The inputs of a digest of [kind] written at [now]: full detail available, and a month's insights for a month. */
    fun inputs(kind: SummaryKind = SummaryKind.MONTH_SO_FAR, now: Long = asOf, ledger: Ledger = ledger()): DigestInputs {
        val period = DigestPeriod.of(kind, DigestPeriod.dateOf(now))
        val detail = DigestDetail(ledger, categoryOf = InsightDefaults::categoryOf, notes = mapOf(TransactionKey.restore("msg:nov-cafe") to "birthday cake"))
        if (kind == SummaryKind.DAY || kind == SummaryKind.WEEK) return DigestInputs(null, emptyList(), detail, period, now)
        val asOfMonth = if (kind == SummaryKind.MONTH) period.untilMs - 1 else now
        val all = Insights.compute(InsightInput(ledger, asOfMonth, categoryOf = InsightDefaults::categoryOf))
        return DigestInputs(all, headline(all, all.asOfMs), detail, period, now)
    }

    /** A made-up ledger around [today]: something yesterday, in each of the last two weeks and in each of the last two months. */
    fun around(today: java.time.LocalDate): Ledger {
        fun at(d: java.time.LocalDate, h: Int) = d.atTime(h, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        val entries = listOf(
            entry("y", at(today.minusDays(1), 9), 120, EventKind.PAYMENT, Provider.AIRTEL_MONEY, "MATATU EXAMPLE"),
            entry("w1", at(today.minusDays(4), 13), 900, EventKind.CARD_DEBIT, Provider.ABSA, "SUNRISE BAKERY"),
            entry("w2", at(today.minusDays(11), 13), 700, EventKind.CARD_DEBIT, Provider.ABSA, "SUNRISE BAKERY"),
            entry("m1", at(today.minusMonths(1).withDayOfMonth(15), 10), 2400, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("m2", at(today.minusMonths(2).withDayOfMonth(15), 10), 1500, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, PERSON, PERSON_NUMBER),
            entry("m3", at(today.minusMonths(3).withDayOfMonth(15), 10), 800, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
        ).sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
        return Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList())
    }

    /** The phase 9 inputs: insights only, so only the totals-only payload can be made. */
    fun totalsInputs(): DigestInputs {
        val all = Insights.compute(InsightInput(ledger(), asOf, categoryOf = InsightDefaults::categoryOf))
        return DigestInputs(all, headline(all, all.asOfMs))
    }

    fun payload(scope: DigestScope = DigestScope.FULL_DETAIL): DigestPayload = DigestPipeline.payloadOf(inputs(), scope)!!
}

/** AES-GCM with associated data in software, standing in for the Android Keystore (Robolectric has none). */
class SoftwareAead(private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()) : AeadWrapper {
    override fun seal(plain: ByteArray, aad: ByteArray): SecretWrapper.Wrapped {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(aad) }
        return SecretWrapper.Wrapped(cipher.iv, cipher.doFinal(plain))
    }

    override fun open(wrapped: SecretWrapper.Wrapped, aad: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped.iv)); updateAAD(aad) }
            .doFinal(wrapped.ciphertext)
}
