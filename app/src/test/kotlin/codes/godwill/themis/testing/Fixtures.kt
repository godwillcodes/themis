package codes.godwill.themis.testing

import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Synthetic messages in real template shapes. Every name, number, ID and amount is made up:
 * phones from 0700000000 to 0700000099, account endings XX0000, IDs from TEST0000001.
 */
object Fixtures {
    private val NAIROBI = ZoneId.of("Africa/Nairobi")

    fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(NAIROBI).toInstant().toEpochMilli()

    /** An Airtel Money send. [n] picks the ID and phone; the printed date is the 1st of February 2026. */
    fun airtelSend(n: Int, amount: Int, balance: Int, day: Int = 1, time: String = "1:00 PM") =
        "TEST00000${n.toString().padStart(2, '0')}. Ksh $amount sent to JANE EXAMPLE 07000000${n.toString().padStart(2, '0')} " +
            "on ${day.toString().padStart(2, '0')}/02/26 at $time. Fee: Ksh 0 Bal: Ksh $balance."

    fun absaCard(amount: String = "KES1,250.00", merchant: String = "EXAMPLE SHOP Nairobi KE") =
        "Dear Customer a Debit has been made for $amount in Account ending XX0000 $merchant. " +
            "please call 0700000001 for any enquiries"

    private fun id(n: Int) = "TEST" + n.toString().padStart(7, '0')

    /** An Airtel Money payment to a named merchant (template airtel.pay_account), on the [day] of February 2026. */
    fun airtelPay(n: Int, name: String, amount: Int, balance: Int, day: Int = 1) =
        "${id(n)}. Ksh $amount paid to $name account 123456 on ${day.toString().padStart(2, '0')}/02/2026 13:05 " +
            "Fee Ksh 0 Bal:Ksh $balance. MPESA ID:${id(n + 500)}"

    /** The generic half of a till payment (airtel.till_generic): it names no merchant. Pairs with [airtelTillNamed] of the same [n]. */
    fun airtelTillGeneric(n: Int, amount: Int, balance: Int) =
        "${id(n)}. Ksh $amount paid to Lipa Na Mpesa via Airtel Money on 01/02/26 at 1:05 PM. Fee: Ksh 0 Bal: Ksh $balance. MPESA ID: ${id(n + 500)}"

    /** The named half of the same till payment. */
    fun airtelTillNamed(n: Int, name: String, amount: Int, balance: Int) = airtelPay(n, name, amount, balance)

    /** A failed Airtel Money transaction notice (airtel.failed): ignored by the ledger, counted as a failed attempt. */
    fun airtelFailed(n: Int) = "Your transaction has failed. Your Airtel Money balance is Ksh 1,000. Please try again later. TID: ${id(n)}"

    /** Recognised by no parser. */
    const val UNKNOWN_ABSA = "Dear Customer, your example statement for XX0000 is now available."
}
