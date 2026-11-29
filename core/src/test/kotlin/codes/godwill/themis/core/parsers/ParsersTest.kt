package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.KeyMaker
import kotlin.test.Test
import kotlin.test.assertEquals

class ParsersTest {

    @Test
    fun `the classifier reads exactly the four senders`() {
        assertEquals(
            setOf("airtelmoney", "absabank", "pesalink", "kenya power"),
            Parsers.classifier(KeyMaker(ByteArray(16) { 1 })).allowedSenders,
        )
    }
}
