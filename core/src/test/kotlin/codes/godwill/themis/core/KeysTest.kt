package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KeysTest {

    private val secret = "an-example-secret-of-enough-length".toByteArray()
    private val message = RawMessage(
        sender = "ExampleBank",
        receivedAtMs = 1_800_000_000_000,
        sentAtMs = 1_799_999_999_000,
        direction = Direction.INBOUND,
        body = "A made-up alert about KES 100.",
    )

    @Test
    fun `the same message always gets the same key`() {
        assertEquals(KeyMaker(secret).messageKey(message), KeyMaker(secret).messageKey(message.copy()))
    }

    @Test
    fun `capitalisation of the sender does not change the key`() {
        assertEquals(
            KeyMaker(secret).messageKey(message),
            KeyMaker(secret).messageKey(message.copy(sender = "EXAMPLEBANK")),
        )
    }

    @Test
    fun `identical text at a different time is a different message`() {
        assertNotEquals(
            KeyMaker(secret).messageKey(message),
            KeyMaker(secret).messageKey(message.copy(receivedAtMs = message.receivedAtMs + 60_000)),
        )
    }

    @Test
    fun `different text or a different secret gives a different key`() {
        val maker = KeyMaker(secret)
        assertNotEquals(maker.messageKey(message), maker.messageKey(message.copy(body = "A made-up alert about KES 200.")))
        assertNotEquals(maker.messageKey(message), KeyMaker("another-secret-of-enough-length".toByteArray()).messageKey(message))
    }

    @Test
    fun `a short secret is refused`() {
        assertFailsWith<IllegalArgumentException> { KeyMaker("short".toByteArray()) }
    }

    @Test
    fun `printing a message or a key never shows the text`() {
        val key = KeyMaker(secret).messageKey(message)
        assertFalse(message.toString().contains("made-up alert"))
        assertFalse(key.toString().contains(key.value))
        assertEquals(8, key.short().length)
    }

    @Test
    fun `airtel transaction keys ignore capitalisation and all spacing`() {
        assertEquals(TransactionKey.ofAirtelId("ab1cd2ef3g"), TransactionKey.ofAirtelId(" AB1CD 2EF3G "))
    }

    @Test
    fun `a blank transaction ID is refused, so blank IDs cannot merge into one transaction`() {
        assertFailsWith<IllegalArgumentException> { TransactionKey.ofAirtelId("") }
        assertFailsWith<IllegalArgumentException> { TransactionKey.ofAirtelId("  ") }
    }

    @Test
    fun `a transaction key never prints the ID inside it`() {
        assertFalse(TransactionKey.ofAirtelId("ZZ9QQ8WW7E").toString().contains("ZZ9"))
        assertFailsWith<IllegalArgumentException> { TransactionKey.restore("ZZ9QQ8WW7E") }
        assertFailsWith<IllegalArgumentException> { TransactionKey.restore("am:") }
        assertEquals(TransactionKey.ofAirtelId("ZZ9QQ8WW7E"), TransactionKey.restore("am:ZZ9QQ8WW7E"))
    }

    @Test
    fun `a missing sent-time and a sent-time of zero are the same message`() {
        val maker = KeyMaker(secret)
        assertEquals(maker.messageKey(message.copy(sentAtMs = null)), maker.messageKey(message.copy(sentAtMs = 0)))
    }

    @Test
    fun `the text is hashed exactly as stored, so even a trailing space changes the key`() {
        val maker = KeyMaker(secret)
        assertNotEquals(maker.messageKey(message), maker.messageKey(message.copy(body = message.body + " ")))
    }

    @Test
    fun `a sender that is a phone number is not printed`() {
        assertFalse(message.copy(sender = "+254700000001").toString().contains("700000001"))
    }

    @Test
    fun `a sender that is a phone number written with separators is not printed`() {
        assertFalse(message.copy(sender = "+254 700 000 001").toString().contains("700"))
        assertFalse(message.copy(sender = "0700-000-001").toString().contains("700"))
        assertFalse(message.copy(sender = "(0700) 000 001").toString().contains("700"))
    }

    @Test
    fun `a sender with exactly five digits is hidden and one with four is shown`() {
        assertFalse(message.copy(sender = "12345").toString().contains("12345"))
        assertFalse(message.copy(sender = "1 2 3 4 5").toString().contains("1 2 3"))
        assertTrue(message.copy(sender = "Bank1234").toString().contains("bank1234"))
    }

    @Test
    fun `a stored message key with nothing after the prefix is refused`() {
        assertFailsWith<IllegalArgumentException> { TransactionKey.restore("msg:") }
        assertEquals(TransactionKey.ofMessage(MessageKey("abc")), TransactionKey.restore("msg:abc"))
    }

    @Test
    fun `a blank message key cannot become a transaction key`() {
        assertFailsWith<IllegalArgumentException> { TransactionKey.ofMessage(MessageKey("")) }
    }
}
