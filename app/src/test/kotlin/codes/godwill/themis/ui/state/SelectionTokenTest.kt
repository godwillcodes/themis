package codes.godwill.themis.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectionTokenTest {
    private val keys = (1..500).map { "airtel:TEST%07d".format(it) }

    @Test fun `a token is short, carries no part of the key, and resolves back to it`() {
        val key = "airtel:TEST0000001"
        val token = SelectionToken.of(key)
        assertEquals(8, token.length)
        assertFalse("TEST" in token || "0000001" in token)
        assertEquals(key, SelectionToken.resolve(token, keys))
        assertEquals(SelectionToken.of(key), token)
        assertNotEquals(token, SelectionToken.of("airtel:TEST0000002"))
    }

    @Test fun `a token that matches nothing resolves to nothing`() {
        assertNull(SelectionToken.resolve(SelectionToken.of("absa:gone"), keys))
        assertNull(SelectionToken.resolve(null, keys))
    }
}
