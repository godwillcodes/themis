package codes.godwill.themis.ui.format

import org.junit.Test
import kotlin.test.assertEquals

class DisplayNameTest {

    private fun check(raw: String, shown: String) = assertEquals(shown, displayName(raw), raw)

    @Test fun `capitals become title case`() {
        check("EXAMPLE SUPERMARKET", "Example Supermarket")
        check("JANE EXAMPLE", "Jane Example")
        check("  EXAMPLE   RIDES  ", "Example Rides")
    }

    @Test fun `brands and initialisms keep their spelling`() {
        check("ABSA BANK", "Absa Bank")
        check("KPLC PREPAID", "KPLC Prepaid")
        check("KFC JUNCTION", "KFC Junction")
        check("EXAMPLE TRADERS LTD", "Example Traders Ltd")
        check("MPESA AGENT", "M-PESA Agent")
    }

    @Test fun `small words stay small except first`() {
        check("THE HOUSE OF EXAMPLE", "The House of Example")
        check("BREAD AND BUTTER", "Bread and Butter")
    }

    @Test fun `hyphens, apostrophes and initials`() {
        check("JANE KIM-EXAMPLE", "Jane Kim-Example")
        check("O'NEIL EXAMPLE", "O'Neil Example")
        check("MAMA'S KITCHEN", "Mama's Kitchen")
        check("J. EXAMPLE", "J. Example")
        check("A.B. EXAMPLE", "A.B. Example")
    }

    @Test fun `mixed case and numbers are kept`() {
        check("McDonald's", "McDonald's")
        check("SHOP2 EXAMPLE", "Shop2 Example")
        check("EXAMPLE 24", "Example 24")
    }

    @Test fun `empty stays empty`() {
        check("", "")
        check("   ", "")
    }
}
