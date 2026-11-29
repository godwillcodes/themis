package codes.godwill.themis.core

import java.time.LocalDateTime
import java.time.ZoneId

/** Every printed time is read as Nairobi time, and months begin and end in Nairobi time. */
val NAIROBI: ZoneId = ZoneId.of("Africa/Nairobi")

enum class Provider { AIRTEL_MONEY, ABSA, PESALINK, KENYA_POWER }

enum class EventKind {
    SEND_TO_PERSON,
    PAYMENT,
    RECEIPT,
    BUNDLE_PURCHASE,
    AIRTIME_TOP_UP,
    CARD_DEBIT,
    ACCOUNT_DEBIT,
    ACCOUNT_CREDIT,
    REVERSAL,
    MERCHANT_REFUND,
    /** Describes a movement on another account and never adds a second one. */
    EVIDENCE_SENT,
    EVIDENCE_RECEIVED,
    ELECTRICITY_TOKEN,
}

enum class EventStatus { COMPLETED, PENDING, FAILED, REVERSED }

/** What one message says happened, as structured fields. */
data class ParsedEvent(
    val messageKey: MessageKey,
    val provider: Provider,
    /** Name of the template that matched, so a wrong parse can be traced. */
    val template: String,
    /** Version of the parser that produced this event. A newer parser may re-read the message. */
    val parserVersion: Int,
    val kind: EventKind,
    val status: EventStatus = EventStatus.COMPLETED,
    val amount: Money? = null,
    val fee: Money? = null,
    val balanceAfter: Money? = null,
    val counterpartyName: String? = null,
    val counterpartyNumber: String? = null,
    val accountReference: String? = null,
    /** The provider's own transaction ID, where the message prints one. */
    val primaryId: String? = null,
    /** A second ID, such as the M-PESA reference on a cross-network payment. */
    val secondaryId: String? = null,
    /** The time printed in the message, read as Nairobi time. Null when the message prints none. */
    val printedTime: LocalDateTime? = null,
    val sentAtMs: Long? = null,
    val receivedAtMs: Long,
) {
    /** Parsed values are as private as the message itself, so they are never printed. */
    override fun toString(): String =
        "ParsedEvent(key=${messageKey.short()}, provider=$provider, template=$template, kind=$kind, status=$status)"
}

/** Why a parser could not read a message. Carries no part of the message. */
data class ParserFailure(val template: String?, val errorType: String)

/**
 * The four things that can happen to an inbound message from an allowed sender.
 * Nothing is dropped silently and nothing unrecognised becomes money.
 */
sealed interface Outcome {
    /** The message describes a transaction or supports one. */
    data class Event(val event: ParsedEvent) : Outcome

    /** A known message that carries no money: a promotion, a notice, a failed attempt. */
    data class Ignored(val template: String) : Outcome

    /** A known message that must never be stored: a one-time PIN or activation code. */
    data class Sensitive(val template: String) : Outcome

    /** Not recognised. Flagged for review by key; its text is never stored. */
    data class Unknown(val failure: ParserFailure? = null) : Outcome
}
