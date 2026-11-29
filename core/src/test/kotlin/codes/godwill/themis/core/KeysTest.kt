package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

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
    fun `airtel transaction keys ignore capitalisation and spacing`() {
        assertEquals(TransactionKey.ofAirtelId("ab1cd2ef3g"), TransactionKey.ofAirtelId(" AB1CD2EF3G "))
    }
}
