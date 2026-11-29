package codes.godwill.themis.core

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The stable identity of one message: the same on every read of the inbox,
 * so labels and corrections attached to it survive rescans.
 */
@JvmInline
value class MessageKey(val value: String) {
    /** Short form for reports. Safe to print: it cannot be reversed without the secret. */
    fun short(): String = value.take(8)
    override fun toString(): String = "MessageKey(${short()})"
}

/**
 * The stable identity of one transaction.
 * An Airtel Money transaction is keyed by its transaction ID.
 * Any other transaction is keyed by its account-side message, never by supporting evidence.
 */
@JvmInline
value class TransactionKey private constructor(val value: String) {
    /** Shows which kind of key this is and nothing of the ID inside it. */
    override fun toString(): String = "TransactionKey(${value.substringBefore(':', "?")}:…)"

    companion object {
        private const val AIRTEL = "am:"
        private const val MESSAGE = "msg:"
        private val WHITESPACE = Regex("""\s+""")

        fun ofAirtelId(transactionId: String): TransactionKey {
            val cleaned = transactionId.replace(WHITESPACE, "").uppercase()
            require(cleaned.isNotEmpty()) { "A transaction ID cannot be blank." }
            return TransactionKey(AIRTEL + cleaned)
        }

        fun ofMessage(key: MessageKey): TransactionKey {
            require(key.value.isNotEmpty()) { "A message key cannot be blank." }
            return TransactionKey(MESSAGE + key.value)
        }

        /** Rebuilds a key from its stored form. Refuses anything that is not a stored key. */
        fun restore(stored: String): TransactionKey {
            require(
                (stored.startsWith(AIRTEL) && stored.length > AIRTEL.length) ||
                    (stored.startsWith(MESSAGE) && stored.length > MESSAGE.length)
            ) { "Not a stored transaction key." }
            return TransactionKey(stored)
        }
    }
}

/**
 * Makes message keys with a secret, so a key cannot be turned back into a
 * message by guessing the handful of things a short alert could say.
 *
 * The text is hashed exactly as the phone stores it, with no trimming and no
 * Unicode normalisation. Anything that reads messages for Themis must pass the
 * text through untouched, or keys will change and labels will be orphaned.
 * A missing sent-time and a sent-time of zero are treated as the same thing.
 */
class KeyMaker(secret: ByteArray) {

    init {
        require(secret.size >= 16) { "The key secret must be at least 16 bytes." }
    }

    private val keySpec = SecretKeySpec(secret, ALGORITHM)

    fun messageKey(message: RawMessage): MessageKey {
        val mac = Mac.getInstance(ALGORITHM).apply { init(keySpec) }
        val parts = listOf(
            message.normalisedSender,
            message.receivedAtMs.toString(),
            (message.sentAtMs ?: 0L).toString(),
            message.body,
        )
        // Length-prefix each part so that no two different messages can produce the same input.
        for (part in parts) {
            val bytes = part.toByteArray(Charsets.UTF_8)
            mac.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            mac.update(SEPARATOR)
            mac.update(bytes)
        }
        return MessageKey(mac.doFinal().joinToString("") { "%02x".format(it) }.take(KEY_LENGTH))
    }

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        const val KEY_LENGTH = 32
        val SEPARATOR = byteArrayOf(0)
    }
}
