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

    /** Recognised by no parser. */
    const val UNKNOWN_ABSA = "Dear Customer, your example statement for XX0000 is now available."
}
