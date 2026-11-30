package codes.godwill.themis.digest

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/*
 * Phase 9, the optional AI digest: what the rest of the app knows about it. Only interfaces and
 * the offline answers live here. The network client, the key store and the digest's screens are
 * in src/connected and exist in the connected build only. The offline build (the default) gets
 * the no-op in src/offline: it has no HTTP client and no network library; the barrier is the
 * missing INTERNET permission, enforced by the merged-manifest check (verifyOffline<Type>MergedManifest).
 * Its release DEX is also checked to reference no network type and to call no network method
 * from the app's own classes (verifyOfflineReleaseDex).
 */

/**
 * Where the connected build keeps the digest's data on the phone. Shared with the offline build,
 * which deletes all of it once at start, so a phone that goes back from connected to offline keeps
 * no key and no digest.
 */
object DigestStorage {
    /** The encrypted API key, in no-backup storage. */
    const val KEY_FILE = "anthropic-api-key.v1"

    /** The last accepted digest, in no-backup storage. */
    const val DIGEST_FILE = "digest-last.v1.json"

    /** The shared preferences file that holds the model choice. */
    const val PREFERENCES = "digest"

    /** The Android Keystore alias of the AES key that wraps the API key. */
    const val KEY_ALIAS = "themis.api-key-wrap.v1"

    /** The suffix of the temporary file each is written through. */
    const val TEMP_SUFFIX = ".tmp"
}

/** The owner's API key, in memory only while a call is made. Never printed. */
class ApiKey(val value: String) {
    override fun toString(): String = "ApiKey(hidden)"
    override fun equals(other: Any?): Boolean = other is ApiKey && other.value == value
    override fun hashCode(): Int = value.hashCode()
}

/** Why a call to the model gave no usable reply. Carries no text from the request, the reply or the server. */
enum class DigestProblem {
    /** This build cannot send anything: the offline build. */
    NOT_AVAILABLE,

    /** Status 401: the key was not accepted. */
    KEY_REJECTED,

    /** Status 403: the key may not use this. */
    NOT_PERMITTED,

    /** Status 402: a billing problem on the Anthropic account. */
    BILLING,

    /** Status 429 because the account's spend limit is reached. */
    SPEND_LIMIT,

    /** Status 429: too many requests just now. */
    RATE_LIMITED,

    /** Status 529: Anthropic is overloaded. */
    OVERLOADED,

    /** Any other status of 500 and up. */
    SERVER,

    /** Status 404: the model is not available to this account. */
    MODEL_UNAVAILABLE,

    /** Status 400, 413, 422 or any other refusal of the request itself. */
    REQUEST_REFUSED,

    /** No connection could be made. */
    NO_CONNECTION,

    /** The connection was made but the reply did not arrive in time. */
    TIMED_OUT,

    /** The model stopped at the token limit, so its reply is incomplete and is not shown. */
    CUT_SHORT,

    /** The model declined to answer. */
    DECLINED,

    /** The response could not be read. */
    BAD_RESPONSE,
}

/** What one call gave back. */
sealed interface DigestCallResult {
    /** The model's reply text, which [codes.godwill.themis.core.digest.DigestReply.validate] checks before anything is shown. */
    class Reply(val text: String, val inputTokens: Long?, val outputTokens: Long?) : DigestCallResult {
        override fun toString(): String = "Reply(hidden)"
    }

    data class Failed(val problem: DigestProblem) : DigestCallResult
}

/** Sends one finished request body, exactly as the owner saw it, with the owner's key. */
interface DigestClient {
    /** False in the offline build, which can never send anything. */
    val canSend: Boolean

    suspend fun send(body: String, key: ApiKey): DigestCallResult
}

/** The digest as the rest of the app sees it: a row on the settings page and the page it opens. */
interface DigestFeature {
    /** False in the offline build: no row, no page. */
    val available: Boolean

    @Composable
    fun SettingsEntry(onOpen: () -> Unit)

    @Composable
    fun Page(onBack: () -> Unit)
}

/** No digest: the offline build, previews and tests. Shows nothing. */
object NoDigest : DigestFeature {
    override val available: Boolean = false

    @Composable
    override fun SettingsEntry(onOpen: () -> Unit) = Unit

    @Composable
    override fun Page(onBack: () -> Unit) = Unit
}

/** The build's digest; [NoDigest] unless the activity provides the connected one. */
val LocalDigest = staticCompositionLocalOf<DigestFeature> { NoDigest }
