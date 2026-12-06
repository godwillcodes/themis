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
    /** The first connected build's single encrypted API key, in no-backup storage; moved into the key list once. */
    const val KEY_FILE = "anthropic-api-key.v1"

    /** The list of AI keys (names, providers, hints; no key), in no-backup storage. */
    const val KEYS_INDEX = "ai-keys.v1.json"

    /** Each encrypted AI key is a file named this prefix, its id and [KEY_ENTRY_SUFFIX], in no-backup storage. */
    const val KEY_ENTRY_PREFIX = "ai-key-"
    const val KEY_ENTRY_SUFFIX = ".v1"

    /** The first connected build's last accepted digest; moved into [HISTORY_FILE] once. */
    const val DIGEST_FILE = "digest-last.v1.json"

    /** Every kept digest and morning summary (filled observations only), in no-backup storage. */
    const val HISTORY_FILE = "digest-history.v1.json"

    /** The morning summaries' state for the day (what was sent, what failed), in no-backup storage. */
    const val MORNING_STATE_FILE = "morning-state.v1.json"

    /** The unique WorkManager names of the morning summaries: the daily run and the 08:00 delivery. */
    const val MORNING_WORK = "themis.morning-summaries"
    const val MORNING_DELIVERY_WORK = "themis.morning-delivery"

    /** The notification channel of the morning summaries. */
    const val MORNING_CHANNEL = "morning_summaries"

    /** The shared preferences file that holds the model choice. */
    const val PREFERENCES = "digest"

    /** The Android Keystore alias of the AES key that wraps the API key. */
    const val KEY_ALIAS = "themis.api-key-wrap.v1"

    /** The suffix of the temporary file each is written through. */
    const val TEMP_SUFFIX = ".tmp"
}

/** The intent action of a morning summary's notification: opens the AI digest page. */
object DigestLinks {
    const val ACTION_SUMMARIES = "codes.godwill.themis.action.SUMMARIES"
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

    /**
     * The owner tapped "Test key": one minimal request with [key] to [modelId], no retry. Null when
     * the key works; else why not. It is billed, a token or so.
     */
    suspend fun check(key: ApiKey, modelId: String): DigestProblem? = DigestProblem.NOT_AVAILABLE
}

/** The digest as the rest of the app sees it: a row on the settings page and the page it opens. */
interface DigestFeature {
    /** False in the offline build: no row, no page. */
    val available: Boolean

    @Composable
    fun SettingsEntry(onOpen: () -> Unit)

    @Composable
    fun Page(onBack: () -> Unit)

    /** The page opened straight on the AI keys (from the chat, for an owner with no key yet); [onBack] leaves it. */
    @Composable
    fun KeysPage(onBack: () -> Unit)
}

/** No digest: the offline build, previews and tests. Shows nothing. */
object NoDigest : DigestFeature {
    override val available: Boolean = false

    @Composable
    override fun SettingsEntry(onOpen: () -> Unit) = Unit

    @Composable
    override fun Page(onBack: () -> Unit) = Unit

    @Composable
    override fun KeysPage(onBack: () -> Unit) = Unit
}

/** The build's digest; [NoDigest] unless the activity provides the connected one. */
val LocalDigest = staticCompositionLocalOf<DigestFeature> { NoDigest }
