package codes.godwill.themis.core.categories

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/**
 * The "was this a ride?" rule. Money sent to a person the owner has never dealt with before is,
 * by the owner's own count, usually a ride-hailing driver paid by phone, so the prompt for it asks
 * "Was this a ride?" first. It only changes the question: nothing is categorised from it.
 *
 * [entry] is a new recipient when all hold:
 *  - it is spending sent to a person ([CounterpartyKind.PERSON]) who is not a bank account
 *    (a PesaLink transfer names a bank and is never a ride);
 *  - no earlier entry, in either direction, was with the same number (the last nine digits) or the
 *    same clean name. Someone who paid the owner before is someone the owner knows.
 *
 * Transfers between the owner's own accounts (confirmed or probable) are never a new recipient and
 * never count as an earlier dealing: the owner's own number is not a driver, and moving money to
 * it says nothing about a stranger. "Earlier" is by time, then by key, so two entries at the same
 * minute have a fixed order. Linear in [ledger].
 */
fun isNewRecipient(entry: LedgerEntry, ledger: List<LedgerEntry>): Boolean {
    if (entry.treatment != Treatment.SPENDING || MoneyDirection.of(entry) != MoneyDirection.OUT) return false
    if (entry.counterpartyInstitution != null) return false
    val who = CounterpartyId.of(entry)?.takeIf { it.kind == CounterpartyKind.PERSON } ?: return false
    val name = who.personName
    val digits = who.personDigits
    return ledger.none { other ->
        other.key != entry.key && earlier(other, entry) && !isTransfer(other) && sameRecipient(other, name, digits)
    }
}

/** Ride-hailing: what "Yes, a ride" labels a payment as. */
val RIDE_HAILING: CategoryId = CategoryTree.of("transport.ride_hailing")

private fun isTransfer(e: LedgerEntry): Boolean = e.treatment == Treatment.TRANSFER || e.treatment == Treatment.PROBABLE_TRANSFER

private fun earlier(a: LedgerEntry, b: LedgerEntry): Boolean =
    a.occurredAtMs < b.occurredAtMs || (a.occurredAtMs == b.occurredAtMs && a.key.value < b.key.value)

/** True when [other] names the same number or the same clean name. An empty part never matches. */
private fun sameRecipient(other: LedgerEntry, name: String, digits: String): Boolean {
    val them = CounterpartyId.person(other.counterpartyName, other.counterpartyNumber) ?: return false
    return (digits.isNotEmpty() && them.personDigits == digits) || (name.isNotEmpty() && them.personName == name)
}

/**
 * Every entry of [entries] that [isNewRecipient] holds for, in one pass: linear after sorting, for
 * screens that ask about a whole month at once.
 */
fun newRecipients(entries: List<LedgerEntry>): Set<TransactionKey> {
    val names = HashSet<String>()
    val numbers = HashSet<String>()
    val out = HashSet<TransactionKey>()
    for (e in entries.sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })) {
        if (isTransfer(e)) continue
        val them = CounterpartyId.person(e.counterpartyName, e.counterpartyNumber)
        val name = them?.personName.orEmpty()
        val digits = them?.personDigits.orEmpty()
        val person = CounterpartyId.of(e)?.takeIf { it.kind == CounterpartyKind.PERSON }
        if (person != null && e.treatment == Treatment.SPENDING && MoneyDirection.of(e) == MoneyDirection.OUT && e.counterpartyInstitution == null) {
            val seen = (person.personName.isNotEmpty() && person.personName in names) || (person.personDigits.isNotEmpty() && person.personDigits in numbers)
            if (!seen) out += e.key
        }
        if (name.isNotEmpty()) names += name
        if (digits.isNotEmpty()) numbers += digits
    }
    return out
}
