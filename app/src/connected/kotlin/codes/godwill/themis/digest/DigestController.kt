package codes.godwill.themis.digest

import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.digest.DigestReply
import codes.godwill.themis.core.digest.DigestReplyResult
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.ReplyRejection
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.key.ApiKeyVault
import codes.godwill.themis.digest.key.KeyClipboard
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.digest.net.MessagesRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** What the digest is built from: the month's phase 7 insights and their headline. */
class DigestInputs(val all: AllInsights, val headline: List<Insight>) {
    override fun toString(): String = "DigestInputs(hidden)"
}

/** One readable line of the payload: a key and its value, both exactly as sent. */
data class PreviewRow(val key: String, val value: String) {
    override fun toString(): String = "PreviewRow(hidden)"
}

data class PreviewSection(val title: PreviewSectionKind, val rows: List<PreviewRow>) {
    override fun toString(): String = "PreviewSection($title, rows=${rows.size})"
}

enum class PreviewSectionKind { ABOUT, FIGURES, HEADLINE, OTHER }

/** Why the last attempt gave no digest. */
sealed interface DigestFailure {
    data class Call(val problem: DigestProblem) : DigestFailure

    /** The reply came back but the checks refused it whole. */
    data class Rejected(val reason: ReplyRejection) : DigestFailure

    /** The key is saved but can never be read again; it was removed and has to be entered again. */
    data object KeyUnreadable : DigestFailure

    /** The key could not be read just now; it is kept and nothing was sent. */
    data object KeyBusy : DigestFailure

    /** The preview was too old, or from another month, by the time Send was tapped; nothing was sent. */
    data object Stale : DigestFailure

    /** The insights could not be worked out. */
    data object NoInsights : DigestFailure

    /** The accepted digest could not be saved; it is still shown until the page closes. */
    data object NotStored : DigestFailure
}

sealed interface DigestStep {
    data object Idle : DigestStep

    /** Working out the payload. */
    data object Preparing : DigestStep

    /** The month has nothing to describe yet. */
    data object NothingToSend : DigestStep

    /**
     * The "what will be sent" screen. [body] is the exact text the Send button sends; [id]
     * names this preview, and a Send that names any other preview sends nothing.
     */
    class Preview(
        val id: Long,
        /** When it was made, by the controller's clock; a Send long after this sends nothing. */
        val createdAtMs: Long,
        val payload: DigestPayload,
        val body: String,
        val sections: List<PreviewSection>,
        val model: DigestModel,
        val estimate: CostEstimate,
        val nameBusinesses: Boolean,
    ) : DigestStep {
        override fun toString(): String = "Preview(id=$id, hidden)"
    }

    /** Waiting for the model; [preview] is what was sent. */
    class Sending(val preview: Preview) : DigestStep {
        override fun toString(): String = "Sending(hidden)"
    }

    data class Failed(val failure: DigestFailure) : DigestStep
}

data class DigestUiState(
    val keySaved: Boolean = false,
    val keyProblem: KeyEntryProblem? = null,
    val model: DigestModel = DigestModel.DEFAULT,
    val last: StoredDigest? = null,
    val step: DigestStep = DigestStep.Idle,
    /** True from a new digest being accepted until the next prepare or the page closing, so the page says so. */
    val justMade: Boolean = false,
    /** The key typed in is being encrypted and written. */
    val keySaving: Boolean = false,
    /** Goes up by one each time a key is saved. */
    val keyVersion: Int = 0,
) {
    override fun toString(): String = "DigestUiState(hidden)"
}

/**
 * The digest's one path: prepare a preview, show it, and send exactly that preview only when
 * the owner taps Send on it. Nothing reaches [client] any other way: no call is made on opening
 * the page, on preparing, on changing the model or the names toggle, or on a Send that names a
 * preview no longer on screen (each change makes a new preview with a new id).
 *
 * The reply goes to [DigestReply.validate] against the same payload; only what it accepts is
 * filled with the app's own exact figures and kept. Lives as long as the process, so a send in
 * progress survives a fold or a rotation.
 */
class DigestController(
    private val scope: CoroutineScope,
    private val source: suspend () -> DigestInputs?,
    private val keys: ApiKeyVault,
    private val client: DigestClient,
    private val store: DigestStore,
    private val preferences: DigestPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Where the keystore, the files and the preferences are touched: never the main thread, and
     * one task at a time, so a Remove and a Save that follow it are done in the order tapped.
     */
    private val io: CoroutineDispatcher = serialIo(),
    /** Cleared after a key is saved, if it still holds that key. */
    private val clipboard: KeyClipboard = KeyClipboard.None,
) {
    private val mutable = MutableStateFlow(DigestUiState())
    val state: StateFlow<DigestUiState> = mutable.asStateFlow()

    private var nextId = 1L
    private var inputs: DigestInputs? = null
    private var work: Job? = null
    private var modelChosen = false

    init {
        scope.launch {
            val loaded = try {
                withContext(io) { Triple(keys.hasKey(), runCatching { store.load() }.getOrNull(), preferences.model) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Triple(false, null, DigestModel.DEFAULT)
            }
            val (hasKey, last, model) = loaded
            mutable.update {
                it.copy(
                    // A save or a removal that finished first is newer than what was read here.
                    keySaved = if (it.keyVersion == 0 && !it.keySaving) hasKey else it.keySaved,
                    last = it.last ?: last,
                    model = if (modelChosen) it.model else model,
                )
            }
        }
    }

    /** Builds the preview from this month's insights. Sends nothing. */
    fun prepare() {
        if (work?.isActive == true) return
        mutable.update { it.copy(justMade = false) }
        work = scope.launch {
            val keySaved = hasKey()
            mutable.update { it.copy(keySaved = keySaved) }
            if (!keySaved) return@launch
            mutable.update { it.copy(step = DigestStep.Preparing) }
            val found = try {
                source()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.NoInsights)) }
                return@launch
            }
            inputs = found
            // No spending and nothing in the headline: a digest would only describe zeros.
            if (found == null || (found.all.whereItGoes.total.total.minorUnits == 0L && found.headline.isEmpty())) {
                mutable.update { it.copy(step = DigestStep.NothingToSend) }
                return@launch
            }
            showPreview(nameBusinesses = false)
        }
    }

    /** Names of well-known businesses on or off. Makes a new preview; sends nothing. */
    fun setNameBusinesses(on: Boolean) {
        if (mutable.value.step is DigestStep.Preview) showPreview(on)
    }

    fun setModel(model: DigestModel) {
        modelChosen = true
        mutable.update { it.copy(model = model) }
        scope.launch { runCatching { withContext(io) { preferences.model = model } } }
        (mutable.value.step as? DigestStep.Preview)?.let { showPreview(it.nameBusinesses) }
    }

    private fun showPreview(nameBusinesses: Boolean) {
        val found = inputs ?: return
        val payload = DigestPayload.build(found.all, found.headline, nameBusinesses = nameBusinesses)
        if (payload.placeholders.isEmpty()) {
            mutable.update { it.copy(step = DigestStep.NothingToSend) }
            return
        }
        val model = mutable.value.model
        val body = MessagesRequest.body(payload, model)
        val preview = DigestStep.Preview(
            id = nextId++,
            createdAtMs = clock(),
            payload = payload,
            body = body,
            sections = sectionsOf(payload.json),
            model = model,
            estimate = CostEstimate.of(body, model, MessagesRequest.MAX_TOKENS),
            nameBusinesses = nameBusinesses,
        )
        mutable.update { it.copy(step = preview) }
    }

    /**
     * The owner tapped Send on preview [previewId]. Sends its body, unchanged, once. Does nothing
     * unless that exact preview is the one on screen, and refuses one older than
     * [PREVIEW_LIFETIME_MS] or made in another month (Nairobi time): its figures may be out of date.
     */
    fun send(previewId: Long) {
        val preview = mutable.value.step as? DigestStep.Preview ?: return
        if (preview.id != previewId || work?.isActive == true) return
        if (isStale(preview, clock())) {
            inputs = null
            mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.Stale)) }
            return
        }
        work = scope.launch {
            val key = try {
                withContext(io) { keys.read() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiKeyUnavailable) {
                // Only a key that can never be read is deleted; see ApiKeyVault.read.
                runCatching { withContext(io) { keys.remove() } }
                mutable.update { it.copy(keySaved = false, step = DigestStep.Failed(DigestFailure.KeyUnreadable)) }
                return@launch
            } catch (_: ApiKeyBusy) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.KeyBusy)) }
                return@launch
            } catch (_: Exception) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.KeyBusy)) }
                return@launch
            } ?: run {
                mutable.update { it.copy(keySaved = false, step = DigestStep.Idle) }
                return@launch
            }
            // The owner may have left the preview while the key was read: then nothing is sent.
            if (mutable.value.step !== preview) return@launch
            mutable.update { it.copy(step = DigestStep.Sending(preview)) }
            val result = try {
                client.send(preview.body, key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
            } catch (_: StackOverflowError) {
                DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
            }
            finish(preview, result)
        }
    }

    /**
     * The one place a reply is turned into what the owner sees. Never throws: a reply that the
     * checks or the filling cannot handle, however malformed or deep, becomes a calm "the reply
     * couldn't be read".
     */
    private suspend fun finish(preview: DigestStep.Preview, result: DigestCallResult) {
        val step: DigestStep? = try {
            outcome(preview, result)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DigestStep.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE))
        } catch (_: StackOverflowError) {
            DigestStep.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE))
        }
        if (step != null) mutable.update { it.copy(step = step) }
    }

    /** The step a call's result leads to, or null when an accepted digest has already been put on screen. */
    private suspend fun outcome(preview: DigestStep.Preview, result: DigestCallResult): DigestStep? {
        val reply = when (result) {
            // A key Anthropic refuses is kept, so the owner replaces it knowingly; the page says why.
            is DigestCallResult.Failed -> return DigestStep.Failed(DigestFailure.Call(result.problem))
            is DigestCallResult.Reply -> result
        }
        return when (val checked = DigestReply.validate(reply.text, preview.payload)) {
            is DigestReplyResult.Rejected -> DigestStep.Failed(DigestFailure.Rejected(checked.reason))
            is DigestReplyResult.Accepted -> {
                val cost = if (reply.inputTokens != null && reply.outputTokens != null) {
                    CostEstimate.actual(reply.inputTokens, reply.outputTokens, preview.model)
                } else {
                    null
                }
                val digest = StoredDigest(
                    observations = checked.observations.map { DigestReply.fill(it, preview.payload) },
                    madeAtMs = clock(),
                    modelId = preview.model.id,
                    month = monthOf(preview.payload.json),
                    dropped = checked.dropped.size,
                    costMicroUsd = cost,
                )
                val stored = try {
                    withContext(io) { store.save(digest) }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                inputs = null
                mutable.update {
                    it.copy(
                        last = digest,
                        step = if (stored) DigestStep.Idle else DigestStep.Failed(DigestFailure.NotStored),
                        justMade = true,
                    )
                }
                null
            }
        }
    }

    private suspend fun hasKey(): Boolean = try {
        withContext(io) { keys.hasKey() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    /**
     * Leaves the preview, or stops waiting for a reply. A request already sent cannot be called
     * back, and Anthropic may still charge for it.
     */
    fun cancel() {
        work?.cancel()
        work = null
        inputs = null
        mutable.update { it.copy(step = DigestStep.Idle) }
    }

    /** The page left the screen (not a rotation): a preview left open is dropped, so it can never be sent later. */
    fun pageClosed() {
        if (mutable.value.step is DigestStep.Preview) cancel()
        mutable.update { it.copy(justMade = false) }
    }

    fun dismiss() {
        if (mutable.value.step is DigestStep.Failed || mutable.value.step is DigestStep.NothingToSend) {
            mutable.update { it.copy(step = DigestStep.Idle) }
        }
    }

    /**
     * Encrypts and saves [typed] off the main thread, then wipes it. While that runs the page
     * shows "Saving…". If the clipboard still holds the key, it is cleared once the key is saved.
     */
    fun saveKey(typed: CharArray) {
        if (mutable.value.keySaving) {
            typed.fill('\u0000')
            return
        }
        val onClipboard = try {
            clipboard.holds(typed)
        } catch (_: Exception) {
            false
        }
        mutable.update { it.copy(keySaving = true, keyProblem = null) }
        scope.launch {
            val problem = try {
                withContext(io) { keys.save(typed) }
            } catch (cancelled: CancellationException) {
                typed.fill('\u0000')
                throw cancelled
            } catch (_: Exception) {
                typed.fill('\u0000')
                KeyEntryProblem.NOT_SAVED
            }
            if (problem == null && onClipboard) {
                try {
                    clipboard.clear()
                } catch (_: Exception) {
                    // The key is saved; a clipboard that cannot be cleared changes nothing here.
                }
            }
            val saved = if (problem == null) true else hasKey()
            mutable.update {
                it.copy(
                    keySaving = false,
                    keySaved = saved,
                    keyProblem = problem,
                    keyVersion = if (problem == null) it.keyVersion + 1 else it.keyVersion,
                )
            }
        }
    }

    fun clearKeyProblem() = mutable.update { it.copy(keyProblem = null) }

    /** Forgets the key at once. A send in progress keeps the copy it was given. */
    fun removeKey() {
        if (mutable.value.step is DigestStep.Preview) cancel()
        mutable.update { it.copy(keySaved = false, keyProblem = null, keyVersion = it.keyVersion + 1) }
        scope.launch { runCatching { withContext(io) { keys.remove() } } }
    }

    fun clearDigest() {
        mutable.update { it.copy(last = null, justMade = false) }
        scope.launch { runCatching { withContext(io) { store.clear() } } }
    }

    fun announced() = mutable.update { it.copy(justMade = false) }

    companion object {
        /** A preview older than this when Send is tapped sends nothing: ten minutes. */
        const val PREVIEW_LIFETIME_MS = 10 * 60 * 1000L

        private val NAIROBI: ZoneId = ZoneId.of("Africa/Nairobi")

        /** True when [preview] is too old to send at [now], from another Nairobi month, or from a clock that has gone back. */
        fun isStale(preview: DigestStep.Preview, now: Long): Boolean {
            val age = now - preview.createdAtMs
            if (age < 0 || age > PREVIEW_LIFETIME_MS) return true
            return monthIn(preview.createdAtMs) != monthIn(now)
        }

        private fun monthIn(ms: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(ms).atZone(NAIROBI))

        @OptIn(ExperimentalCoroutinesApi::class)
        private fun serialIo(): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

        /** The payload's sections for the screen: every key and value, exactly as in the JSON sent. */
        fun sectionsOf(json: JsonValue.Obj): List<PreviewSection> {
            val about = ArrayList<PreviewRow>()
            val other = ArrayList<PreviewRow>()
            var figures = emptyList<PreviewRow>()
            var headline = emptyList<PreviewRow>()
            for ((key, value) in json.fields) {
                when {
                    key == "values" && value is JsonValue.Obj -> figures = value.fields.map { (k, v) -> PreviewRow(k, text(v)) }
                    key == "headline" && value is JsonValue.Arr -> headline = value.items.mapIndexed { i, v -> PreviewRow("${i + 1}", text(v)) }
                    key in ABOUT_KEYS -> about += PreviewRow(key, text(value))
                    else -> other += PreviewRow(key, text(value))
                }
            }
            return listOf(
                PreviewSection(PreviewSectionKind.ABOUT, about),
                PreviewSection(PreviewSectionKind.FIGURES, figures),
                PreviewSection(PreviewSectionKind.HEADLINE, headline),
                PreviewSection(PreviewSectionKind.OTHER, other),
            ).filter { it.rows.isNotEmpty() }
        }

        private val ABOUT_KEYS = setOf("schema", "month", "weekday", "history_days", "currency", "rounding")

        /** A value as the owner reads it: a string bare, an object as "key: value" pairs, anything else as its JSON. */
        private fun text(v: JsonValue): String = when (v) {
            is JsonValue.Str -> v.value
            is JsonValue.Obj -> v.fields.entries.joinToString("\n") { (k, x) -> "$k: ${text(x)}" }
            else -> Json.render(v)
        }

        private fun monthOf(json: JsonValue.Obj): String = (json.fields["month"] as? JsonValue.Str)?.value.orEmpty()
    }
}
