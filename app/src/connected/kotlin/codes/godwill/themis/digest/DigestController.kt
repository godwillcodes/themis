package codes.godwill.themis.digest

import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.ReplyRejection
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyUnavailable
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

/** One readable line of the payload: a key and its value, both exactly as sent. */
data class PreviewRow(val key: String, val value: String) {
    override fun toString(): String = "PreviewRow(hidden)"
}

data class PreviewSection(val title: PreviewSectionKind, val rows: List<PreviewRow>) {
    override fun toString(): String = "PreviewSection($title, rows=${rows.size})"
}

enum class PreviewSectionKind { ABOUT, FIGURES, HEADLINE, ENTRIES, RECURRING, GAPS, BALANCES, OTHER }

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

/** The owner's other key, offered (never used on its own) after a key, billing or spend-limit failure. */
data class KeyFallback(val keyId: String, val keyName: String) {
    override fun toString(): String = "KeyFallback(hidden)"
}

/** "Test key": running, worked, or what went wrong. */
data class KeyTest(val running: Boolean, val problem: DigestProblem? = null) {
    val ok: Boolean get() = !running && problem == null
}

/**
 * The cost of the morning summaries the owner is about to turn on, and one sample payload, for
 * the consent dialog. Worked out on the phone; nothing is sent.
 */
class MorningSample(
    val choice: MorningChoice,
    val sample: DigestStep.Preview?,
    /** For each summary turned on, its usual and its most cost a month, in whole micro-dollars. */
    val typicalMonthMicroUsd: Long,
    val maxMonthMicroUsd: Long,
) {
    override fun toString(): String = "MorningSample(hidden)"
}

sealed interface DigestStep {
    data object Idle : DigestStep

    /** Working out the payload. */
    data object Preparing : DigestStep

    /** The span has nothing to describe yet. */
    data object NothingToSend : DigestStep

    /**
     * The "what will be sent" screen. [body] is the exact text the Send button sends; [id]
     * names this preview, and a Send that names any other preview sends nothing. [keyId] is the
     * key it goes with, which the owner may change here.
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
        val scope: DigestScope,
        val kind: SummaryKind,
        val keyId: String?,
        /** How many entries the payload lists. */
        val entries: Int,
    ) : DigestStep {
        fun withKey(newId: Long, key: String?) = Preview(newId, createdAtMs, payload, body, sections, model, estimate, scope, kind, key, entries)

        override fun toString(): String = "Preview(id=$id, hidden)"
    }

    /** Waiting for the model; [preview] is what was sent. */
    class Sending(val preview: Preview) : DigestStep {
        override fun toString(): String = "Sending(hidden)"
    }

    data class Failed(val failure: DigestFailure, val fallback: KeyFallback? = null) : DigestStep
}

data class DigestUiState(
    val keys: AiKeyList = AiKeyList.EMPTY,
    val keyProblem: KeyEntryProblem? = null,
    val model: DigestModel = DigestModel.DEFAULT,
    val scope: DigestScope = DigestScope.DEFAULT,
    /** The span the next on-demand digest covers. */
    val kind: SummaryKind = SummaryKind.MONTH_SO_FAR,
    /** Every kept digest and morning summary, newest first. */
    val history: List<StoredDigest> = emptyList(),
    val step: DigestStep = DigestStep.Idle,
    /** True from a new digest being accepted until the next prepare or the page closing, so the page says so. */
    val justMade: Boolean = false,
    /** The key typed in is being encrypted and written. */
    val keySaving: Boolean = false,
    /** Goes up by one each time a key is saved or removed. */
    val keyVersion: Int = 0,
    /** "Test key" results, by key id, until the page closes. */
    val keyTests: Map<String, KeyTest> = emptyMap(),
    /** The morning summaries turned on. */
    val morning: MorningChoice = MorningChoice(),
    /** The consent dialog's figures, while it is open. */
    val morningSample: MorningSample? = null,
) {
    val keySaved: Boolean get() = keys.keys.isNotEmpty()
    val activeKey: AiKeyInfo? get() = keys.active
    val last: StoredDigest? get() = history.firstOrNull()

    override fun toString(): String = "DigestUiState(hidden)"
}

/**
 * The digest's one path from the page: prepare a preview, show it, and send exactly that preview
 * only when the owner taps Send on it. Nothing reaches [client] any other way from here: no call
 * is made on opening the page, on preparing, on changing the model, the scope, the span or the
 * key, or on a Send that names a preview no longer on screen (each change makes a new preview with
 * a new id). The morning summaries are the one other path ([MorningRunner]), and only once the
 * owner has turned one on.
 *
 * The reply goes to the core's checks against the same payload; only what they accept is filled
 * with the app's own exact figures and kept. Lives as long as the process, so a send in progress
 * survives a fold or a rotation.
 */
class DigestController(
    private val scope: CoroutineScope,
    private val source: suspend (SummaryKind) -> DigestInputs?,
    private val keys: AiKeyVault,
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
    /** Schedules or cancels the morning work for the owner's choice. */
    private val onMorning: (MorningChoice) -> Unit = {},
) {
    private val mutable = MutableStateFlow(DigestUiState())
    val state: StateFlow<DigestUiState> = mutable.asStateFlow()

    private var nextId = 1L
    private var inputs: DigestInputs? = null
    private var work: Job? = null
    private var modelChosen = false
    private var scopeChosen = false

    /** The preview last sent, for "Try with my other key". */
    private var lastSent: DigestStep.Preview? = null

    init {
        scope.launch {
            val loaded = try {
                withContext(io) { Loaded(keys.list(), runCatching { store.all() }.getOrDefault(emptyList()), preferences.model, preferences.scope, preferences.morning) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Loaded(AiKeyList.EMPTY, emptyList(), DigestModel.DEFAULT, DigestScope.DEFAULT, MorningChoice())
            }
            mutable.update {
                it.copy(
                    // A save or a removal that finished first is newer than what was read here.
                    keys = if (it.keyVersion == 0 && !it.keySaving) loaded.keys else it.keys,
                    history = if (it.history.isEmpty()) loaded.history else it.history,
                    model = if (modelChosen) it.model else loaded.model,
                    scope = if (scopeChosen) it.scope else loaded.scope,
                    morning = loaded.morning,
                )
            }
        }
    }

    private class Loaded(val keys: AiKeyList, val history: List<StoredDigest>, val model: DigestModel, val scope: DigestScope, val morning: MorningChoice)

    /** The page opened: reads the keys and the history again (a morning summary may have been added). */
    fun refresh() {
        scope.launch {
            val list = keysNow() ?: return@launch
            val history = try {
                withContext(io) { store.all() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            mutable.update { it.copy(keys = list, history = history ?: it.history) }
        }
    }

    fun setKind(kind: SummaryKind) = mutable.update { it.copy(kind = kind) }

    /** Builds the preview of [kind]. Sends nothing. */
    fun prepare(kind: SummaryKind = mutable.value.kind) {
        if (work?.isActive == true) return
        mutable.update { it.copy(justMade = false, kind = kind) }
        work = scope.launch {
            val list = keysNow() ?: AiKeyList.EMPTY
            mutable.update { it.copy(keys = list) }
            if (list.active == null) return@launch
            mutable.update { it.copy(step = DigestStep.Preparing) }
            val found = try {
                source(kind)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.NoInsights)) }
                return@launch
            }
            inputs = found
            showPreview(list.activeId)
        }
    }

    fun setModel(model: DigestModel) {
        modelChosen = true
        mutable.update { it.copy(model = model) }
        scope.launch { runCatching { withContext(io) { preferences.model = model } } }
        (mutable.value.step as? DigestStep.Preview)?.let { showPreview(it.keyId) }
    }

    /** What the AI sees. Makes a new preview when one is open; sends nothing. */
    fun setScope(value: DigestScope) {
        scopeChosen = true
        mutable.update { it.copy(scope = value) }
        scope.launch { runCatching { withContext(io) { preferences.scope = value } } }
        (mutable.value.step as? DigestStep.Preview)?.let { showPreview(it.keyId) }
    }

    private fun showPreview(keyId: String?) {
        val found = inputs
        val payload = found?.let { DigestPipeline.payloadOf(it, mutable.value.scope) }
        if (payload == null) {
            mutable.update { it.copy(step = DigestStep.NothingToSend) }
            return
        }
        mutable.update { it.copy(step = previewOf(payload, keyId)) }
    }

    private fun previewOf(payload: DigestPayload, keyId: String?): DigestStep.Preview {
        val model = mutable.value.model
        val body = MessagesRequest.body(payload, model)
        return DigestStep.Preview(
            id = nextId++,
            createdAtMs = clock(),
            payload = payload,
            body = body,
            sections = sectionsOf(payload.json),
            model = model,
            estimate = CostEstimate.of(body, model, MessagesRequest.MAX_TOKENS),
            scope = payload.scope,
            kind = payload.kind,
            keyId = keyId,
            entries = (payload.json.fields["entries"] as? JsonValue.Arr)?.items?.size ?: 0,
        )
    }

    /**
     * The owner tapped Send on preview [previewId]. Sends its body, unchanged, once, with its key.
     * Does nothing unless that exact preview is the one on screen, and refuses one older than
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
        val keyId = preview.keyId ?: return
        work = scope.launch {
            val key = try {
                withContext(io) { keys.read(keyId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiKeyUnavailable) {
                // Only a key that can never be read is deleted; see AiKeyVault.read.
                runCatching { withContext(io) { keys.remove(keyId) } }
                val list = keysNow() ?: AiKeyList.EMPTY
                mutable.update { it.copy(keys = list, keyVersion = it.keyVersion + 1, step = DigestStep.Failed(DigestFailure.KeyUnreadable)) }
                return@launch
            } catch (_: ApiKeyBusy) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.KeyBusy)) }
                return@launch
            } catch (_: Exception) {
                mutable.update { it.copy(step = DigestStep.Failed(DigestFailure.KeyBusy)) }
                return@launch
            } ?: run {
                val list = keysNow() ?: AiKeyList.EMPTY
                mutable.update { it.copy(keys = list, step = DigestStep.Idle) }
                return@launch
            }
            // The owner may have left the preview while the key was read: then nothing is sent.
            if (mutable.value.step !== preview) return@launch
            mutable.update { it.copy(step = DigestStep.Sending(preview)) }
            lastSent = preview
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

    /** The one place a reply from the page is turned into what the owner sees. */
    private suspend fun finish(preview: DigestStep.Preview, result: DigestCallResult) {
        when (val outcome = DigestPipeline.outcome(preview.payload, preview.model, result, clock(), automatic = false)) {
            is DigestPipeline.Outcome.Failed -> {
                // A key Anthropic refuses is kept, so the owner replaces it knowingly; the page says why.
                val problem = (outcome.failure as? DigestFailure.Call)?.problem
                val other = if (problem in DigestPipeline.KEY_PROBLEMS) mutable.value.keys.keys.lastOrNull { it.id != preview.keyId } else null
                mutable.update { it.copy(step = DigestStep.Failed(outcome.failure, other?.let { k -> KeyFallback(k.id, k.name) })) }
            }
            is DigestPipeline.Outcome.Made -> {
                val digest = outcome.digest
                val stored = try {
                    withContext(io) { store.save(digest) }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                inputs = null
                lastSent = null
                mutable.update {
                    it.copy(
                        history = listOf(digest) + it.history,
                        step = if (stored) DigestStep.Idle else DigestStep.Failed(DigestFailure.NotStored),
                        justMade = true,
                    )
                }
            }
        }
    }

    /**
     * After a key, billing or spend-limit failure: the owner tapped "Try with [keyId]". Makes it
     * the active key and puts the same preview back on screen with it, so Send is still the one
     * tap that sends. A preview gone stale is prepared afresh instead.
     */
    fun tryWithKey(keyId: String) {
        if (mutable.value.step !is DigestStep.Failed) return
        val sent = lastSent
        lastSent = null
        scope.launch {
            val ok = runCatching { withContext(io) { keys.setActive(keyId) } }.getOrDefault(false)
            val list = keysNow() ?: AiKeyList.EMPTY
            mutable.update { it.copy(keys = list) }
            if (!ok) {
                mutable.update { it.copy(step = DigestStep.Idle) }
                return@launch
            }
            if (sent != null && !isStale(sent, clock())) {
                mutable.update { it.copy(step = sent.withKey(nextId++, keyId)) }
            } else {
                mutable.update { it.copy(step = DigestStep.Idle) }
                prepare()
            }
        }
    }

    /** The owner picked another key on the preview: it becomes the active key, and the preview goes with it. Sends nothing. */
    fun chooseKey(keyId: String) {
        scope.launch {
            val ok = runCatching { withContext(io) { keys.setActive(keyId) } }.getOrDefault(false)
            val list = keysNow() ?: return@launch
            mutable.update { it.copy(keys = list) }
            if (!ok) return@launch
            (mutable.value.step as? DigestStep.Preview)?.let { p -> mutable.update { it.copy(step = p.withKey(nextId++, keyId)) } }
        }
    }

    /** The owner tapped "Test key" on [keyId]: one minimal, billed request, only now. */
    fun testKey(keyId: String) {
        if (mutable.value.keyTests[keyId]?.running == true) return
        val model = mutable.value.model
        mutable.update { it.copy(keyTests = it.keyTests + (keyId to KeyTest(running = true))) }
        scope.launch {
            val problem = try {
                val key = withContext(io) { keys.read(keyId) }
                if (key == null) DigestProblem.KEY_REJECTED else client.check(key, model.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiKeyUnavailable) {
                DigestProblem.KEY_REJECTED
            } catch (_: Exception) {
                DigestProblem.BAD_RESPONSE
            }
            mutable.update { it.copy(keyTests = it.keyTests + (keyId to KeyTest(running = false, problem = problem))) }
        }
    }

    private suspend fun keysNow(): AiKeyList? = try {
        withContext(io) { keys.list() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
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
        lastSent = null
        mutable.update { it.copy(justMade = false, keyTests = emptyMap(), morningSample = null) }
    }

    fun dismiss() {
        if (mutable.value.step is DigestStep.Failed || mutable.value.step is DigestStep.NothingToSend) {
            lastSent = null
            mutable.update { it.copy(step = DigestStep.Idle) }
        }
    }

    /**
     * Encrypts and saves [typed] under [name] off the main thread, then wipes it, and makes it the
     * active key. While that runs the page shows "Saving…". If the clipboard still holds the key,
     * it is cleared once the key is saved.
     */
    fun saveKey(typed: CharArray, name: String? = null) {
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
                withContext(io) { keys.add(name, typed) }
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
            val list = keysNow()
            mutable.update {
                it.copy(
                    keySaving = false,
                    keys = list ?: it.keys,
                    keyProblem = problem,
                    keyVersion = if (problem == null) it.keyVersion + 1 else it.keyVersion,
                )
            }
            (mutable.value.step as? DigestStep.Preview)?.let { p -> list?.activeId?.let { id -> mutable.update { it.copy(step = p.withKey(nextId++, id)) } } }
        }
    }

    fun clearKeyProblem() = mutable.update { it.copy(keyProblem = null) }

    fun renameKey(keyId: String, name: String) {
        scope.launch {
            runCatching { withContext(io) { keys.rename(keyId, name) } }
            keysNow()?.let { list -> mutable.update { it.copy(keys = list) } }
        }
    }

    fun setActiveKey(keyId: String) = chooseKey(keyId)

    /** Forgets key [keyId] (the active one by default) at once. A send in progress keeps the copy it was given. */
    fun removeKey(keyId: String? = mutable.value.keys.activeId) {
        val id = keyId ?: return
        val step = mutable.value.step
        if (step is DigestStep.Preview && step.keyId == id) cancel()
        mutable.update {
            it.copy(
                keys = AiKeyList(it.keys.keys.filter { k -> k.id != id }, it.keys.activeId.takeIf { a -> a != id } ?: it.keys.keys.lastOrNull { k -> k.id != id }?.id),
                keyProblem = null,
                keyVersion = it.keyVersion + 1,
                keyTests = it.keyTests - id,
            )
        }
        scope.launch {
            runCatching { withContext(io) { keys.remove(id) } }
            keysNow()?.let { list -> mutable.update { it.copy(keys = list) } }
        }
    }

    /** Removes the kept digest [id] (the newest by default). */
    fun clearDigest(id: String? = mutable.value.last?.id) {
        val target = id ?: return
        mutable.update { it.copy(history = it.history.filter { d -> d.id != target }, justMade = false) }
        scope.launch { runCatching { withContext(io) { store.remove(target) } } }
    }

    fun announced() = mutable.update { it.copy(justMade = false) }

    /**
     * Works out the consent dialog for turning on [choice]: a sample payload of the first summary
     * in it, and what the summaries would cost a month. Sends nothing.
     */
    fun previewMorning(choice: MorningChoice) {
        scope.launch {
            val kinds = buildList {
                if (choice.daily) add(SummaryKind.DAY)
                if (choice.weekly) add(SummaryKind.WEEK)
                if (choice.monthly) add(SummaryKind.MONTH)
            }
            var sample: DigestStep.Preview? = null
            var typical = 0L
            var max = 0L
            for (kind in kinds) {
                val payload = try {
                    source(kind)?.let { DigestPipeline.payloadOf(it, mutable.value.scope) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } ?: continue
                val p = previewOf(payload, mutable.value.keys.activeId)
                if (sample == null) sample = p
                val runs = DigestPipeline.runsPerMonth(kind).toLong()
                typical = Math.addExact(typical, Math.multiplyExact(p.estimate.typicalMicroUsd, runs))
                max = Math.addExact(max, Math.multiplyExact(p.estimate.maxMicroUsd, runs))
            }
            mutable.update { it.copy(morningSample = MorningSample(choice, sample, typical, max)) }
        }
    }

    fun dismissMorningSample() = mutable.update { it.copy(morningSample = null) }

    /**
     * The owner's choice of morning summaries, from the switches. Turning one on is their standing
     * consent to those sends; the page asks for it with [previewMorning] first.
     */
    fun setMorning(choice: MorningChoice) {
        mutable.update { it.copy(morning = choice, morningSample = null) }
        scope.launch {
            runCatching { withContext(io) { preferences.morning = choice } }
            runCatching { onMorning(choice) }
        }
    }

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

        /** The payload's sections for the screen: every key and value, exactly as in the JSON sent, grouped by kind. */
        fun sectionsOf(json: JsonValue.Obj): List<PreviewSection> {
            val about = ArrayList<PreviewRow>()
            val other = ArrayList<PreviewRow>()
            val lists = HashMap<PreviewSectionKind, List<PreviewRow>>()
            for ((key, value) in json.fields) {
                val kind = LIST_SECTIONS[key]
                when {
                    key == "values" && value is JsonValue.Obj -> lists[PreviewSectionKind.FIGURES] = value.fields.map { (k, v) -> PreviewRow(k, text(v)) }
                    kind != null && value is JsonValue.Arr -> lists[kind] = value.items.mapIndexed { i, v -> PreviewRow(refOf(v) ?: "${i + 1}", text(v)) }
                    key in ABOUT_KEYS -> about += PreviewRow(key, text(value))
                    else -> other += PreviewRow(key, text(value))
                }
            }
            val order = listOf(
                PreviewSectionKind.FIGURES, PreviewSectionKind.HEADLINE, PreviewSectionKind.ENTRIES, PreviewSectionKind.RECURRING,
                PreviewSectionKind.GAPS, PreviewSectionKind.BALANCES,
            )
            return (listOf(PreviewSection(PreviewSectionKind.ABOUT, about)) + order.map { PreviewSection(it, lists[it].orEmpty()) } +
                PreviewSection(PreviewSectionKind.OTHER, other)).filter { it.rows.isNotEmpty() }
        }

        private val LIST_SECTIONS = mapOf(
            "headline" to PreviewSectionKind.HEADLINE,
            "entries" to PreviewSectionKind.ENTRIES,
            "recurring" to PreviewSectionKind.RECURRING,
            "balance_gaps" to PreviewSectionKind.GAPS,
            "latest_balances" to PreviewSectionKind.BALANCES,
        )

        private val ABOUT_KEYS = setOf(
            "schema", "detail", "summary", "month", "weekday", "history_days", "currency", "rounding", "amounts", "period", "comparison",
            "written", "accounts", "entries_listed", "entries_left_out",
        )

        private fun refOf(v: JsonValue): String? = ((v as? JsonValue.Obj)?.fields?.get("ref") as? JsonValue.Str)?.value

        /** A value as the owner reads it: a string bare, an object as "key: value" lines (its ref left to the row's key), anything else as its JSON. */
        private fun text(v: JsonValue): String = when (v) {
            is JsonValue.Str -> v.value
            is JsonValue.Obj -> v.fields.entries.filter { it.key != "ref" }.joinToString("\n") { (k, x) -> "$k: ${text(x)}" }
            is JsonValue.Arr -> if (v.items.all { it is JsonValue.Str }) v.items.joinToString(", ") { (it as JsonValue.Str).value } else Json.render(v)
            else -> Json.render(v)
        }
    }
}
