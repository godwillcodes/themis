package codes.godwill.themis.ui.state

import java.security.MessageDigest

/**
 * What the screens save in the saved-state Bundle to remember a selection: a short, one-way
 * token of a transaction key or review id, never the key itself. The Bundle can outlive the
 * process, and a transaction key carries a provider's transaction ID.
 *
 * 32 bits: enough that two of a few thousand keys rarely share one, and too few to tell which
 * transaction ID a token came from. A token that matches no key, or more than one, resolves to
 * nothing and the selection closes.
 */
object SelectionToken {
    fun of(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(("themis.selection:$key").toByteArray(Charsets.UTF_8))
        return digest.take(BYTES).joinToString("") { "%02x".format(it) }
    }

    /** The one candidate whose token is [token], or null when none or several match. */
    fun resolve(token: String?, candidates: Iterable<String>): String? {
        if (token == null) return null
        return candidates.filter { of(it) == token }.distinct().singleOrNull()
    }

    private const val BYTES = 4
}
