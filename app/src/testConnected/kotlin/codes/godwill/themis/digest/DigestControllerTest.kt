package codes.godwill.themis.digest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.digest.ReplyRejection
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import codes.godwill.themis.digest.key.AndroidKeyClipboard
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.key.KeyClipboard
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.digest.net.MessagesRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.junit.runner.RunWith
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The digest's one path, and its rule: nothing reaches the client except the body of the
 * preview on screen, once, when Send is tapped on that preview.
 */
@RunWith(AndroidJUnit4::class)
class DigestControllerTest {

    private val key = DigestTestData.KEY_A

    /** Records every call. Answers with [reply], or waits on [gate] first when one is set. */
    private class RecordingClient(var reply: DigestCallResult) : DigestClient {
        val bodies = mutableListOf<String>()
        val keys = mutableListOf<ApiKey>()
        var gate: CompletableDeferred<Unit>? = null
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult {
            bodies += body
            keys += key
            gate?.await()
            return reply
        }
    }

    private val folder = Files.createTempDirectory("themis-digest").toFile()
    private val keys = AiKeyRing(folder, SoftwareAead())
    private fun AiKeyRing.hasKey() = list().keys.isNotEmpty()
    private fun AiKeyRing.save(typed: CharArray) = add(null, typed)
    private val store = InMemoryDigestStore()
    private val preferences = InMemoryDigestPreferences()

    private var now = DigestTestData.asOf

    /** Unconfined, the disk work included, so each step runs to its first suspension before the call returns. */
    private fun controller(
        client: DigestClient,
        vault: AiKeyVault = keys,
        digests: DigestStore = store,
        io: CoroutineDispatcher = Dispatchers.Unconfined,
        clipboard: KeyClipboard = KeyClipboard.None,
        source: suspend (SummaryKind) -> DigestInputs? = { DigestTestData.inputs(it) },
    ) = DigestController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        source = source,
        keys = vault,
        client = client,
        store = digests,
        preferences = preferences,
        clock = { now },
        io = io,
        clipboard = clipboard,
    )

    private fun accepted(vararg observations: String) =
        DigestCallResult.Reply("""{"observations":[${observations.joinToString(",") { "\"$it\"" }}]}""", 1800, 240)

    private fun preview(c: DigestController) = assertIs<DigestStep.Preview>(c.state.value.step)

    @Test fun `opening, preparing, changing scope, span, key and model send nothing`() {
        val client = RecordingClient(accepted("Spending was steady."))
        keys.save(key.toCharArray())
        keys.add("Work", DigestTestData.KEY_B.toCharArray())
        val c = controller(client)
        assertTrue(c.state.value.keySaved)
        c.prepare()
        val first = preview(c)
        assertEquals(DigestScope.FULL_DETAIL, first.scope)
        c.setScope(DigestScope.TOTALS_ONLY)
        val totals = preview(c)
        assertEquals(DigestScope.TOTALS_ONLY, totals.scope)
        assertNotEquals(first.id, totals.id)
        c.setModel(DigestModel.SONNET)
        val sonnet = preview(c)
        assertEquals(DigestModel.SONNET, sonnet.model)
        assertTrue(sonnet.body.contains("\"model\":\"claude-sonnet-5-5\""))
        c.chooseKey(keys.list().keys.first().id)
        assertNotEquals(sonnet.id, preview(c).id)
        c.cancel()
        c.prepare(SummaryKind.DAY)
        assertEquals(SummaryKind.DAY, preview(c).kind)
        c.cancel()
        assertEquals(DigestStep.Idle, c.state.value.step)
        assertTrue(client.bodies.isEmpty(), "nothing is sent without Send")
    }

    @Test fun `what the AI sees is remembered, full detail by default`() {
        val c = controller(RecordingClient(accepted("Fine.")))
        assertEquals(DigestScope.FULL_DETAIL, c.state.value.scope)
        c.setScope(DigestScope.TOTALS_ONLY)
        assertEquals(DigestScope.TOTALS_ONLY, preferences.scope)
        assertEquals(DigestScope.TOTALS_ONLY, controller(RecordingClient(accepted("Fine."))).state.value.scope)
    }

    @Test fun `a Send naming any preview but the one on screen sends nothing`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        val c = controller(client)
        c.prepare()
        val stale = preview(c).id
        c.setScope(DigestScope.TOTALS_ONLY)
        c.send(stale)
        c.send(stale + 100)
        assertTrue(client.bodies.isEmpty())
        assertIs<DigestStep.Preview>(c.state.value.step)
    }

    @Test fun `Send sends exactly the previewed body, once, with the saved key`() {
        val client = RecordingClient(accepted("Spending on {cat.food} was steady."))
        client.gate = CompletableDeferred()
        keys.save(key.toCharArray())
        val c = controller(client)
        c.prepare()
        val shown = preview(c)
        c.send(shown.id)
        assertIs<DigestStep.Sending>(c.state.value.step)
        // A second tap while waiting, or a tap on the old preview, sends nothing more.
        c.send(shown.id)
        client.gate!!.complete(Unit)
        assertEquals(listOf(shown.body), client.bodies)
        assertEquals(listOf(ApiKey(key)), client.keys)
        assertEquals(MessagesRequest.body(shown.payload, shown.model), client.bodies.single())
    }

    @Test fun `no key, no preview and no send`() {
        val client = RecordingClient(accepted("Fine."))
        val c = controller(client)
        assertFalse(c.state.value.keySaved)
        c.prepare()
        assertEquals(DigestStep.Idle, c.state.value.step)
        c.send(1)
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `a key removed while the preview is open sends nothing`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        val c = controller(client)
        c.prepare()
        val id = preview(c).id
        c.removeKey()
        assertEquals(DigestStep.Idle, c.state.value.step, "the preview is closed with the key")
        c.send(id)
        assertTrue(client.bodies.isEmpty())
        assertFalse(c.state.value.keySaved)
        assertFalse(keys.hasKey())
    }

    @Test fun `an accepted reply is kept filled with the app's exact figures, and the reply text is not`() {
        val reply = accepted("Spending this month came to {total.spending}.", "Is that {nope} right?")
        val c = controller(RecordingClient(reply))
        keys.save(key.toCharArray())
        c.prepare()
        val shown = preview(c)
        c.send(shown.id)
        val last = c.state.value.last!!
        assertEquals(DigestStep.Idle, c.state.value.step)
        assertTrue(c.state.value.justMade)
        assertEquals(1, last.observations.size)
        assertEquals(1, last.dropped, "the observation with an unknown placeholder is left out and counted")
        // 2,400 + 1,500 + 655 + 120 shillings this month: exact, to the cent.
        assertEquals("Spending this month came to KSh 4,675.", last.observations.single())
        assertFalse(last.observations.single().contains("{"))
        assertEquals("2026-11", last.month)
        assertEquals("claude-haiku-5-5", last.modelId)
        assertEquals(DigestTestData.asOf, last.madeAtMs)
        assertEquals(CostEstimate.actual(1800, 240, DigestModel.HAIKU), last.costMicroUsd)
        assertEquals(last, store.load())
        c.clearDigest()
        assertNull(store.load())
        assertNull(c.state.value.last)
    }

    @Test fun `a reply with a figure of its own is refused whole and nothing is kept`() {
        val c = controller(RecordingClient(accepted("You spent 4555 shillings.")))
        keys.save(key.toCharArray())
        c.prepare()
        c.send(preview(c).id)
        assertEquals(DigestStep.Failed(DigestFailure.Rejected(ReplyRejection.FIGURE_IN_TEXT)), c.state.value.step)
        assertNull(store.load())
    }

    @Test fun `a failed call says why, keeps the key, and keeps nothing`() {
        val c = controller(RecordingClient(DigestCallResult.Failed(DigestProblem.KEY_REJECTED)))
        keys.save(key.toCharArray())
        c.prepare()
        c.send(preview(c).id)
        assertEquals(DigestStep.Failed(DigestFailure.Call(DigestProblem.KEY_REJECTED)), c.state.value.step)
        assertTrue(keys.hasKey())
        assertNull(store.load())
        c.dismiss()
        assertEquals(DigestStep.Idle, c.state.value.step)
    }

    @Test fun `a month with nothing to describe sends nothing`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        val empty = DigestInputs(
            codes.godwill.themis.core.insights.Insights.compute(
                codes.godwill.themis.core.insights.InsightInput(
                    codes.godwill.themis.core.engine.Ledger(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
                    DigestTestData.asOf,
                ),
            ),
            emptyList(),
        )
        val c = controller(client, source = { _ -> empty })
        c.prepare()
        assertEquals(DigestStep.NothingToSend, c.state.value.step)
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `insights that cannot be worked out are reported, not sent`() {
        keys.save(key.toCharArray())
        val c = controller(RecordingClient(accepted("Fine.")), source = { _ -> throw IllegalStateException("not ready") })
        c.prepare()
        assertEquals(DigestStep.Failed(DigestFailure.NoInsights), c.state.value.step)
    }

    @Test fun `the preview shows every value of the payload, key and value as sent, and a price from the body's length`() {
        keys.save(key.toCharArray())
        val c = controller(RecordingClient(accepted("Fine.")))
        c.prepare()
        val p = preview(c)
        val shownFigures = p.sections.first { it.title == PreviewSectionKind.FIGURES }.rows.associate { it.key to it.value }
        val values = (p.payload.json.fields["values"] as codes.godwill.themis.core.digest.JsonValue.Obj).fields
        assertEquals(values.keys, shownFigures.keys)
        assertEquals(values.mapValues { (it.value as codes.godwill.themis.core.digest.JsonValue.Str).value }, shownFigures)
        assertEquals(p.body.length, p.estimate.characters)
        assertEquals(CostEstimate.of(p.body, DigestModel.HAIKU, MessagesRequest.MAX_TOKENS).maxMicroUsd, p.estimate.maxMicroUsd)
        assertEquals(p.body.toByteArray(Charsets.UTF_8).size + CostEstimate.FRAMING_ALLOWANCE_TOKENS, p.estimate.maxInputTokens)
        // Full detail, the default: the person's name goes, their number never does, nor the account ending or the ID.
        assertTrue(p.body.contains(DigestTestData.PERSON))
        assertFalse(p.body.contains(DigestTestData.PERSON_NUMBER))
        assertFalse(p.body.contains("XX0000"))
        assertFalse(p.body.contains("TEST0000001"))
        assertTrue(p.sections.any { it.title == PreviewSectionKind.ENTRIES && it.rows.size == p.entries }, "every listed entry is shown")
        // Totals only: no name, as in phase 9.
        c.setScope(DigestScope.TOTALS_ONLY)
        assertFalse(preview(c).body.contains(DigestTestData.PERSON, ignoreCase = true))
        assertEquals(0, preview(c).entries)
    }

    @Test fun `the model choice is remembered`() {
        val c = controller(RecordingClient(accepted("Fine.")))
        c.setModel(DigestModel.OPUS)
        assertEquals(DigestModel.OPUS, preferences.model)
        assertEquals(DigestModel.OPUS, controller(RecordingClient(accepted("Fine."))).state.value.model)
    }

    @Test fun `prices are worked out in whole micro-dollars and never shown lower than they are`() {
        val e = CostEstimate.of(6_000, 6_000, DigestModel.HAIKU, 2048)
        assertEquals(2_000, e.inputTokens)
        assertEquals(200 + 250, e.typicalMicroUsd)
        // At most: one token per byte plus the framing allowance, and the whole output cap.
        assertEquals(7_000, e.maxInputTokens)
        assertEquals(700 + 1_024, e.maxMicroUsd)
        // A part of a micro-dollar is a whole one.
        assertEquals(1, CostEstimate.microUsd(1, 100_000))
        assertEquals(0, CostEstimate.microUsd(0, 100_000))
        assertEquals("$0.0005", CostEstimate.formatUsd(450))
        assertEquals("$0.0013", CostEstimate.formatUsd(1_224))
        assertEquals("$0.0001", CostEstimate.formatUsd(1))
        assertEquals("$1.2346", CostEstimate.formatUsd(1_234_567))
        assertNull(CostEstimate.formatUsd(0))
    }

    @Test fun `nothing the digest holds prints its contents`() {
        keys.save(key.toCharArray())
        val c = controller(RecordingClient(accepted("Spending this month came to {total.spending}.")))
        c.prepare()
        val p = preview(c)
        c.send(p.id)
        for (text in listOf(p.toString(), c.state.value.toString(), c.state.value.last.toString(), p.sections.toString(), DigestTestData.inputs().toString())) {
            assertFalse(text.contains("KSh"), text)
            assertFalse(text.contains("Spending"), text)
        }
    }

    /** Holds every task until [runAll], so a test can act while disk work is still waiting. */
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks.addLast(block) }
        fun runAll() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
    }

    /** A vault with one key that answers [read] from [reads] in turn (a thrown exception or a key), recording each call. */
    private open class FakeVault(vararg reads: () -> ApiKey?) : AiKeyVault {
        private val queue = reads.toMutableList()
        var saved = true
        var removed = 0
        var saves = 0
        val threads = mutableListOf<Boolean>() // true when a call ran on the main looper
        private fun record() { threads += Looper.myLooper() == Looper.getMainLooper() }
        private val info = AiKeyInfo("abcdefabcdefabcd", "My key", AiProvider.ANTHROPIC, "sk-ant-\u20260000", 0)
        override fun list(): AiKeyList { record(); return if (saved) AiKeyList(listOf(info), info.id) else AiKeyList.EMPTY }
        override fun add(name: String?, typed: CharArray, provider: AiProvider): KeyEntryProblem? { record(); saves++; typed.fill('\u0000'); saved = true; return null }
        override fun read(id: String): ApiKey? { record(); return (if (queue.size > 1) queue.removeAt(0) else queue.first())() }
        override fun rename(id: String, name: String) = true
        override fun setActive(id: String) = true
        override fun remove(id: String) { record(); removed++; saved = false }
    }

    @Test fun `a second Send while the key is still being read sends nothing more`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        val io = QueuedDispatcher()
        val c = controller(client, io = io)
        io.runAll()
        c.prepare()
        io.runAll()
        val shown = preview(c)
        client.gate = CompletableDeferred()
        c.send(shown.id)
        c.send(shown.id)
        io.runAll()
        assertEquals(listOf(shown.body), client.bodies)
        assertIs<DigestStep.Sending>(c.state.value.step)
        // Stop waiting stops the one send there is: its reply, when it comes, is not kept.
        c.cancel()
        client.gate!!.complete(Unit)
        io.runAll()
        assertEquals(DigestStep.Idle, c.state.value.step)
        assertNull(c.state.value.last, "the stopped send's reply was kept")
    }

    @Test fun `a preview older than ten minutes is refused at Send and nothing is sent`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        val c = controller(client)
        c.prepare()
        val shown = preview(c)
        now += DigestController.PREVIEW_LIFETIME_MS + 1
        c.send(shown.id)
        assertEquals(DigestStep.Failed(DigestFailure.Stale), c.state.value.step)
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `a preview from another Nairobi month, or from a clock that went back, is refused`() {
        val client = RecordingClient(accepted("Fine."))
        keys.save(key.toCharArray())
        // Two minutes before midnight on 30 November in Nairobi; Send two minutes after.
        now = DigestTestData.ms(2026, 11, 30, 23) + 58 * 60_000L
        val c = controller(client)
        c.prepare()
        val late = preview(c)
        now += 4 * 60_000L
        c.send(late.id)
        assertEquals(DigestStep.Failed(DigestFailure.Stale), c.state.value.step)

        now = DigestTestData.asOf
        c.prepare()
        val fresh = preview(c)
        now -= 1
        c.send(fresh.id)
        assertEquals(DigestStep.Failed(DigestFailure.Stale), c.state.value.step)
        assertTrue(client.bodies.isEmpty())

        // Within the ten minutes and the month, it goes.
        now = DigestTestData.asOf
        c.prepare()
        val ok = preview(c)
        now += DigestController.PREVIEW_LIFETIME_MS
        c.send(ok.id)
        assertEquals(listOf(ok.body), client.bodies)
    }

    @Test fun `leaving the page drops the preview and the new-digest banner`() {
        keys.save(key.toCharArray())
        val c = controller(RecordingClient(accepted("Spending this month came to {total.spending}.")))
        c.prepare()
        c.send(preview(c).id)
        assertTrue(c.state.value.justMade)
        c.prepare()
        assertFalse(c.state.value.justMade, "a new prepare ends the banner")
        c.cancel()
        c.prepare()
        c.send(preview(c).id)
        assertTrue(c.state.value.justMade)
        c.pageClosed()
        assertFalse(c.state.value.justMade)
        c.prepare()
        assertIs<DigestStep.Preview>(c.state.value.step)
        c.pageClosed()
        assertEquals(DigestStep.Idle, c.state.value.step)
    }

    @Test fun `a key that cannot be read just now is kept, and the next Send uses it`() {
        val client = RecordingClient(accepted("Fine."))
        val vault = FakeVault({ throw ApiKeyBusy() }, { ApiKey(key) })
        val c = controller(client, vault = vault)
        c.prepare()
        c.send(preview(c).id)
        assertEquals(DigestStep.Failed(DigestFailure.KeyBusy), c.state.value.step)
        assertEquals(0, vault.removed, "a passing keystore failure never deletes the key")
        assertTrue(c.state.value.keySaved)
        assertTrue(client.bodies.isEmpty())
        c.dismiss()
        c.prepare()
        val again = preview(c)
        c.send(again.id)
        assertEquals(listOf(again.body), client.bodies)
        assertEquals(listOf(ApiKey(key)), client.keys)
    }

    @Test fun `a key that can never be read is removed and must be entered again`() {
        val client = RecordingClient(accepted("Fine."))
        val vault = FakeVault({ throw ApiKeyUnavailable() })
        val c = controller(client, vault = vault)
        c.prepare()
        c.send(preview(c).id)
        assertEquals(DigestStep.Failed(DigestFailure.KeyUnreadable), c.state.value.step)
        assertEquals(1, vault.removed)
        assertFalse(c.state.value.keySaved)
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `the keystore and the files are never touched on the main thread`() {
        val vault = FakeVault({ ApiKey(key) })
        val threads = mutableListOf<Boolean>()
        val digests = object : DigestStore {
            var value: StoredDigest? = null
            override fun all(): List<StoredDigest> { threads += Looper.myLooper() == Looper.getMainLooper(); return listOfNotNull(value) }
            override fun save(digest: StoredDigest) { threads += Looper.myLooper() == Looper.getMainLooper(); value = digest }
            override fun remove(id: String) { threads += Looper.myLooper() == Looper.getMainLooper(); value = null }
            override fun clear() { threads += Looper.myLooper() == Looper.getMainLooper(); value = null }
        }
        assertEquals(Looper.getMainLooper(), Looper.myLooper(), "the test runs on the main looper")
        // As the app runs it: the controller on the main thread, its disk work on Dispatchers.IO.
        val c = DigestController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            source = { DigestTestData.inputs(it) },
            keys = vault,
            client = RecordingClient(accepted("Spending this month came to {total.spending}.")),
            store = digests,
            preferences = preferences,
            clock = { now },
            io = Dispatchers.IO,
        )
        fun waitFor(what: String, done: () -> Boolean) {
            val until = System.currentTimeMillis() + 10_000
            while (true) {
                shadowOf(Looper.getMainLooper()).idle()
                if (done()) return
                check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
                Thread.sleep(5)
            }
        }
        waitFor("the first load") { c.state.value.keySaved }
        c.saveKey(key.toCharArray())
        waitFor("the save") { c.state.value.keyVersion == 1 }
        c.prepare()
        waitFor("the preview") { c.state.value.step is DigestStep.Preview }
        c.send(preview(c).id)
        waitFor("the digest") { c.state.value.last != null }
        c.clearDigest()
        c.removeKey()
        waitFor("the removal") { vault.removed == 1 && digests.value == null }
        assertTrue(vault.threads.size >= 5, "every vault call was recorded")
        assertTrue(threads.size >= 3, "every store call was recorded")
        assertFalse(vault.threads.any { it }, "a keystore or key-file call ran on the main thread")
        assertFalse(threads.any { it }, "a digest-file call ran on the main thread")
    }

    @Test fun `while the key is being saved the page says so, and a second Save is ignored`() {
        val io = QueuedDispatcher()
        val vault = FakeVault({ ApiKey(key) }).apply { saved = false }
        val c = controller(RecordingClient(accepted("Fine.")), vault = vault, io = io)
        io.runAll()
        c.saveKey(key.toCharArray())
        assertTrue(c.state.value.keySaving)
        val second = key.toCharArray()
        c.saveKey(second)
        assertTrue(second.all { it == '\u0000' }, "an ignored Save still wipes what was typed")
        io.runAll()
        assertFalse(c.state.value.keySaving)
        assertTrue(c.state.value.keySaved)
        assertEquals(1, c.state.value.keyVersion)
        assertEquals(1, vault.saves, "no second save")
    }

    @Test fun `a saved key still on the clipboard is cleared, and anything else is left`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val manager = context.getSystemService(ClipboardManager::class.java)
        val clipboard = AndroidKeyClipboard(context)
        manager.setPrimaryClip(ClipData.newPlainText("key", " $key\n"))
        controller(RecordingClient(accepted("Fine.")), clipboard = clipboard).saveKey(key.toCharArray())
        assertTrue(keys.hasKey())
        assertFalse(manager.primaryClip?.getItemAt(0)?.text?.contains("TESTKEY") == true, "the key was left on the clipboard")

        manager.setPrimaryClip(ClipData.newPlainText("note", "a shopping list"))
        controller(RecordingClient(accepted("Fine.")), clipboard = clipboard).saveKey(key.toCharArray())
        assertEquals("a shopping list", manager.primaryClip?.getItemAt(0)?.text?.toString())

        // A key refused as the wrong shape is not saved, so the clipboard is left too.
        manager.setPrimaryClip(ClipData.newPlainText("bad", "sk-ant-short"))
        controller(RecordingClient(accepted("Fine.")), clipboard = clipboard).saveKey("sk-ant-short".toCharArray())
        assertEquals("sk-ant-short", manager.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun `a digest that cannot be written is shown but reported as not stored`() {
        val folder = Files.createTempDirectory("themis-digest-store").toFile()
        // A non-empty folder where the file should go: the rename into place fails.
        val target = folder.resolve(FileDigestStore.FILE_NAME).apply { mkdirs(); resolve("x").writeText("x") }
        keys.save(key.toCharArray())
        val c = controller(RecordingClient(accepted("Spending this month came to {total.spending}.")), digests = FileDigestStore(target))
        c.prepare()
        c.send(preview(c).id)
        assertEquals(DigestStep.Failed(DigestFailure.NotStored), c.state.value.step)
        assertEquals("Spending this month came to KSh 4,675.", c.state.value.last?.observations?.single())
    }

    @Test fun `a hostile or malformed reply never escapes the controller`() {
        val hostile = listOf(
            "garbage \u0000\uFFFF not json",
            "[".repeat(200_000) + "]".repeat(200_000),
            "{\"observations\":" + "[".repeat(50_000) + "\"x\"" + "]".repeat(50_000) + "}",
            "{\"observations\":[\"" + "a".repeat(5_000_000) + "\"]}",
            "{\"observations\":[" + List(10_000) { "\"{total.spending}\"" }.joinToString(",") + "]}",
            "",
        )
        for (text in hostile) {
            keys.save(key.toCharArray())
            val c = controller(RecordingClient(DigestCallResult.Reply(text, null, null)))
            keys.list().keys.drop(1).forEach { keys.remove(it.id) }
            c.prepare()
            c.send(preview(c).id)
            val step = c.state.value.step
            assertIs<DigestStep.Failed>(step, "length ${text.length}")
            assertNull(c.state.value.last)
        }
        // Usage figures too large to price: refused calmly, not an arithmetic crash.
        keys.save(key.toCharArray())
        val huge = controller(RecordingClient(DigestCallResult.Reply("""{"observations":["Spending this month came to {total.spending}."]}""", Long.MAX_VALUE, Long.MAX_VALUE)))
        huge.prepare()
        huge.send(preview(huge).id)
        assertEquals(DigestStep.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE)), huge.state.value.step)
        assertNull(huge.state.value.last)
        // A client that throws, of any kind, is a reply that could not be read.
        for (thrown in listOf<() -> Nothing>({ throw IllegalStateException("x") }, { throw StackOverflowError() })) {
            keys.save(key.toCharArray())
            val client = object : DigestClient {
                override val canSend = true
                override suspend fun send(body: String, key: ApiKey): DigestCallResult = thrown()
            }
            val c = controller(client)
            c.prepare()
            c.send(preview(c).id)
            assertEquals(DigestStep.Failed(DigestFailure.Call(DigestProblem.BAD_RESPONSE)), c.state.value.step)
        }
    }

    @Test fun `the most a call can cost is never below what a byte-level tokenizer could bill`() {
        // Every character a multi-byte one: the bound follows the bytes, not the characters.
        val body = "\u00e9".repeat(3_000)
        val e = CostEstimate.of(body, DigestModel.OPUS, MessagesRequest.MAX_TOKENS)
        assertEquals(3_000, e.characters)
        assertEquals(6_000 + CostEstimate.FRAMING_ALLOWANCE_TOKENS, e.maxInputTokens)
        val worst = CostEstimate.actual(6_000 + CostEstimate.FRAMING_ALLOWANCE_TOKENS, MessagesRequest.MAX_TOKENS, DigestModel.OPUS)
        assertEquals(worst, e.maxMicroUsd)
        assertTrue(e.maxMicroUsd > e.typicalMicroUsd)
    }

    @Test fun `after a key, billing or spend-limit failure the other key is offered, never used on its own`() {
        for (problem in DigestPipeline.KEY_PROBLEMS) {
            val folder2 = Files.createTempDirectory("themis-fallback").toFile()
            val ring = AiKeyRing(folder2, SoftwareAead())
            ring.add("Personal", DigestTestData.KEY_A.toCharArray())
            ring.add("Work", DigestTestData.KEY_B.toCharArray())
            val client = RecordingClient(DigestCallResult.Failed(problem))
            val c = controller(client, vault = ring)
            c.prepare()
            val sent = preview(c)
            c.send(sent.id)
            val failed = assertIs<DigestStep.Failed>(c.state.value.step)
            assertEquals("Personal", failed.fallback?.keyName, problem.name)
            assertEquals(listOf(ApiKey(DigestTestData.KEY_B)), client.keys, "sent once, with the active key")
            c.tryWithKey(failed.fallback!!.keyId)
            val again = preview(c)
            assertEquals(sent.body, again.body)
            assertEquals(failed.fallback!!.keyId, again.keyId)
            assertEquals(failed.fallback!!.keyId, ring.list().activeId, "the other key is now the active one")
            assertEquals(1, client.bodies.size, "the offer sends nothing; Send does")
            c.send(again.id)
            assertEquals(listOf(ApiKey(DigestTestData.KEY_B), ApiKey(DigestTestData.KEY_A)), client.keys)
        }
        // Other failures, or a single key: no offer.
        val c = controller(RecordingClient(DigestCallResult.Failed(DigestProblem.OVERLOADED)))
        keys.save(key.toCharArray())
        c.prepare()
        c.send(preview(c).id)
        assertNull(assertIs<DigestStep.Failed>(c.state.value.step).fallback)
    }

    @Test fun `Test key makes one check with that key only when tapped, and says how it went`() {
        class Checking : DigestClient {
            val checks = mutableListOf<Pair<ApiKey, String>>()
            var answer: DigestProblem? = null
            override val canSend = true
            override suspend fun send(body: String, key: ApiKey): DigestCallResult = error("not sent")
            override suspend fun check(key: ApiKey, modelId: String): DigestProblem? { checks += key to modelId; return answer }
        }
        keys.save(key.toCharArray())
        val client = Checking()
        val c = controller(client)
        c.prepare()
        c.cancel()
        assertTrue(client.checks.isEmpty(), "no check without the tap")
        val id = keys.list().activeId!!
        c.testKey(id)
        assertEquals(listOf(ApiKey(key) to DigestModel.HAIKU.id), client.checks)
        assertTrue(c.state.value.keyTests.getValue(id).ok)
        client.answer = DigestProblem.KEY_REJECTED
        c.testKey(id)
        assertEquals(DigestProblem.KEY_REJECTED, c.state.value.keyTests.getValue(id).problem)
        c.pageClosed()
        assertTrue(c.state.value.keyTests.isEmpty())
    }

    @Test fun `keys are added, renamed, switched and removed from the page, and never appear in state text`() {
        val c = controller(RecordingClient(accepted("Fine.")))
        c.saveKey(DigestTestData.KEY_A.toCharArray(), "Personal")
        c.saveKey(DigestTestData.KEY_B.toCharArray(), "Work")
        assertEquals(listOf("Personal", "Work"), c.state.value.keys.keys.map { it.name })
        assertEquals("Work", c.state.value.activeKey?.name)
        val personal = c.state.value.keys.keys.first().id
        c.setActiveKey(personal)
        assertEquals(personal, c.state.value.keys.activeId)
        c.renameKey(personal, "Home")
        assertEquals("Home", c.state.value.activeKey?.name)
        assertFalse(c.state.value.toString().contains("Home") || c.state.value.keys.toString().contains("TESTKEY"))
        c.removeKey(personal)
        assertEquals(listOf("Work"), c.state.value.keys.keys.map { it.name })
        assertEquals("Work", c.state.value.activeKey?.name)
    }
}
