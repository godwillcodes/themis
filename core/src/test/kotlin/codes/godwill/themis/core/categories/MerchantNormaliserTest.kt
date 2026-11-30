package codes.godwill.themis.core.categories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** One test per normaliser rule, each with several made-up or public-brand forms. */
class MerchantNormaliserTest {

    private fun clean(raw: String?) = MerchantNormaliser.clean(raw)
    private fun identity(raw: String?, location: String? = null) = MerchantNormaliser.identity(raw, location)

    @Test
    fun `every printed form of a ride-hailing charge is one identity`() {
        for (raw in listOf("UBER *TRIP", "UBER * PENDING", "UBER*PENDING", "Uber *Trip help.uber.com", "UBER   *TRIP", "uber", "UBER BV", "help.uber.com", "help.uber.comNL", "UBER * PENDING help.uber.com")) {
            assertEquals("uber", identity(raw), raw)
        }
        assertEquals("uber", identity("UBER", "help.uber.com"))
        assertEquals("uber", identity(null, "help.uber.com"))
    }

    @Test
    fun `a sub-brand after the star is kept`() {
        assertEquals("uber eats", identity("UBER *EATS"))
        assertEquals("uber eats", identity("UBER* EATS PENDING"))
        assertEquals("bolt food", identity("BOLT*FOOD"))
        assertEquals("bolt", identity("BOLT.EU/O/2405"))
    }

    @Test
    fun `case accents and punctuation fold away`() {
        assertEquals("example shop", clean("Example Shop"))
        assertEquals("example shop", clean("EXAMPLE-SHOP"))
        assertEquals("example shop", clean("  example,  shop. "))
        assertEquals("example cafe", clean("EXAMPLE CAF\u00c9"))
        assertEquals("example and sons shop", clean("EXAMPLE & SONS SHOP"))
        assertEquals("cjs", clean("CJ'S"))
        assertEquals("cjs", clean("CJ\u2019S"))
    }

    @Test
    fun `branch numbers and areas are dropped`() {
        assertEquals("naivas", identity("NAIVAS WESTLANDS 2"))
        assertEquals("naivas", identity("NAIVAS"))
        assertEquals("naivas", identity("Naivas Supermarket Kilimani"))
        assertEquals("example shop", clean("EXAMPLE SHOP 0042"))
        assertEquals("example shop", clean("EXAMPLE SHOP NO2"))
        assertEquals("example shop", clean("EXAMPLE SHOP #3 NAIROBI"))
        assertEquals("example shop", clean("EXAMPLE SHOP BR12 MOMBASA KE"))
        assertEquals("example shop", clean("EXAMPLE SHOP WESTLANDS BRANCH"))
    }

    @Test
    fun `company forms and country words end nowhere`() {
        assertEquals("java house", identity("Java House Ltd."))
        assertEquals("java house", identity("JAVA HOUSE AFRICA LIMITED"))
        assertEquals("example shop", clean("EXAMPLE SHOP LTD"))
        assertEquals("example shop", clean("EXAMPLE SHOP (K) LTD"))
        assertEquals("example shop", clean("EXAMPLE SHOP KENYA LIMITED"))
        assertEquals("example shop", clean("EXAMPLE SHOP CO. LTD"))
        assertEquals("example shop", clean("EXAMPLE SHOP PLC"))
        assertEquals("example shop", clean("EXAMPLE SHOP EAST AFRICA"))
        assertEquals("example shop", clean("EXAMPLE SHOP US"))
        // One word is never stripped to nothing.
        assertEquals("kenya", clean("KENYA"))
        assertEquals("limited", clean("LIMITED"))
    }

    @Test
    fun `websites become their brand label`() {
        assertEquals("example", MerchantNormaliser.websiteBrand("help.example.com"))
        assertEquals("example", MerchantNormaliser.websiteBrand("https://www.example.co.ke/pay"))
        assertEquals("example", MerchantNormaliser.websiteBrand("example.comnl"))
        assertEquals("netflix", identity("NETFLIX.COM"))
        assertEquals("apple", identity("APPLE.COM/BILL"))
        assertEquals("amazon", identity("AMAZON.COM*AB12CD"))
        assertNull(MerchantNormaliser.websiteBrand("nairobi"))
        assertNull(MerchantNormaliser.websiteBrand("st.john"))
    }

    @Test
    fun `a processor before the star gives way to the merchant`() {
        assertEquals("example shop", clean("PAYPAL *EXAMPLE SHOP"))
        assertEquals("example shop", clean("SQ *EXAMPLE SHOP"))
        assertEquals("example shop", clean("PP*EXAMPLE SHOP"))
        assertEquals("spotify", identity("DLO*SPOTIFY"))
        assertEquals("google", identity("GOOGLE *YouTube"))
        assertEquals("example", clean("EXAMPLE *APPS Example"))
        assertEquals("paypal", clean("PAYPAL *"))
    }

    @Test
    fun `noise words and repeats are dropped`() {
        assertEquals("example shop", clean("POS PURCHASE EXAMPLE SHOP"))
        assertEquals("example shop", clean("EXAMPLE SHOP EXAMPLE"))
        assertEquals("example shop", clean("EXAMPLE EXAMPLE SHOP"))
        assertNull(clean("LIPA NA M-PESA"))
        assertNull(clean("  "))
        assertNull(clean(null))
        assertNull(clean("***"))
    }

    @Test
    fun `a leading word with digits is kept`() {
        assertEquals("7eleven", clean("7ELEVEN WESTLANDS 12"))
        // Dropping the number would leave one word: it is kept.
        assertEquals("7eleven 12", clean("7ELEVEN 12"))
    }

    @Test
    fun `known brands win over the rest of the name`() {
        assertEquals("java house", identity("JAVA HOUSE JUNCTION MALL"))
        assertEquals("quickmart", identity("QUICK MART EXAMPLE ROAD"))
        assertEquals("quickmart", identity("QUICKMART"))
        assertEquals("kplc", identity("KENYA POWER AND LIGHTING CO LTD"))
        assertEquals("kplc", identity("KPLC PREPAID"))
        assertEquals("safaricom home", identity("SAFARICOM HOME FIBRE"))
        assertEquals("safaricom", identity("SAFARICOM POSTPAID"))
        assertEquals("prime video", identity("AMAZON PRIME"))
        // An exact-only alias does not begin a longer name.
        assertEquals("totalenergies", identity("TOTAL"))
        assertEquals("total hardware", identity("TOTAL HARDWARE"))
        assertEquals("totalenergies", identity("TOTALENERGIES EXAMPLE ROAD"))
        assertEquals("java house", identity("JAVA"))
        assertEquals("java junction", identity("JAVA JUNCTION"))
    }

    @Test
    fun `normalising is deterministic and idempotent`() {
        val forms = listOf("UBER *TRIP", "NAIVAS WESTLANDS 2", "EXAMPLE SHOP (K) LTD", "PAYPAL *EXAMPLE SHOP", "help.example.com")
        for (f in forms) {
            val once = clean(f)
            assertEquals(once, clean(f))
            assertEquals(once, clean(once))
        }
    }

    @Test
    fun `very long text is read only in part`() {
        assertEquals("example", clean("EXAMPLE " + "X".repeat(5_000)).orEmpty().substringBefore(' '))
    }
}
