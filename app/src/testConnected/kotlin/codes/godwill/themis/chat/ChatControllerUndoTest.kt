package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.ChatWriter
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.chat.WriteOutcome
import codes.godwill.themis.core.chat.WriteRequest
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.InMemoryDigestPreferences
import codes.godwill.themis.digest.ApiKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import codes.godwill.themis.core.chat.UndoStep
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatExchange
import java.nio.file.Files
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A change the chat made keeps its record and Undo through Retry, Stop and an Undo pressed mid-answer. */
@RunWith(AndroidJUnit4::class)
class ChatControllerUndoTest {
    private val store = InMemoryChatStore()

    private class Writer : ChatWriter {
        val applied = mutableListOf<WriteRequest>()
        var undos = 0
        override suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome {
            applied += request
            return WriteOutcome.Applied(ChatAction(actionId, ActionKind.LABEL, request.size, "Groceries", 1L, (request as WriteRequest.SetCategory).entries, emptyList()))
        }
        override suspend fun undo(action: ChatAction): Boolean { undos++; return true }
    }

    private val id: String = ChatTestData.data().let { data ->
        ChatTools(data, DigestScope.FULL_DETAIL, FigureBook()).ids.idOf(data.detail.ledger.entries.first { it.counterpartyName == DigestTestData.PERSON }.key)!!
    }
    private val label = ChatTestData.tools(Triple("toolu_1", "set_category", """{"entries":["$id"],"category":"food.groceries"}"""))

    private fun controller(client: ChatClient, w: ChatWriter, store: ChatStore = this.store) = ChatController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), source = { ChatTestData.data(it) }, keys = OneKeyVault(),
        client = client, store = store, preferences = InMemoryChatPreferences(true),
        ai = InMemoryDigestPreferences(scope = DigestScope.FULL_DETAIL), clock = { DigestTestData.asOf }, io = Dispatchers.Unconfined, writer = w,
    ).also { it.refresh() }

    private fun actions() = store.all().single().exchanges.flatMap { it.actions }

    @Test fun `retry after a failed answer keeps the record of changes already applied`() {
        val w = Writer()
        val c = controller(ScriptedClient(label, ChatCallResult.Failed(DigestProblem.OVERLOADED), ChatTestData.text("Done.")), w)
        c.send("Label it")
        assertEquals(1, w.applied.size)
        assertEquals(1, actions().size)
        c.retry()
        assertEquals(1, w.applied.size)
        assertEquals(1, actions().size, "the applied change lost its Undo after Retry")
        assertEquals("Done.", store.all().single().exchanges.single().answer)
    }

    @Test fun `undo during a pending question is not reverted by the answer`() {
        val w = Writer()
        val client = ScriptedClient(label, ChatTestData.text("Done."))
        val c = controller(client, w)
        c.send("Label it")
        val conversation = store.all().single()
        val action = actions().single()
        client.gate = CompletableDeferred()
        c.send("And something else?")
        c.undo(conversation.id, action.id)
        assertEquals(1, w.undos)
        client.gate!!.complete(Unit)
        assertTrue(actions().single { it.id == action.id }.undone, "the answer's save put the undone change back: Undo was offered again")
        assertTrue(c.state.value.open!!.exchanges.flatMap { it.actions }.single { it.id == action.id }.undone)
    }

    @Test fun `stop after a change keeps the change with its undo`() {
        val w = Writer()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val client = object : ChatClient {
            override suspend fun send(body: String, key: ApiKey): ChatCallResult {
                calls++
                if (calls == 1) return label
                gate.await()
                return ChatTestData.text("Done.")
            }
        }
        val c = controller(client, w)
        c.send("Label it")
        assertEquals(1, w.applied.size)
        c.stop()
        val kept = store.all().single().exchanges.single()
        assertEquals(ChatProblem.STOPPED.name, kept.problem)
        assertEquals(1, kept.actions.size, "a change made before Stop lost its record")
        assertEquals(null, c.state.value.pending)
    }

    @Test fun `the coach's readings never push the owner's chats out`() {
        val file = Files.createTempDirectory("chat").toFile().resolve(ChatStorage.CONVERSATIONS_FILE)
        val fileStore = FileChatStore(file)
        val owned = ChatAction("a1", ActionKind.LABEL, 1, "Groceries", 1L, emptyList(), emptyList())
        fileStore.save(ChatConversation("own", 1, listOf(ChatExchange("Label it", 1, answer = "Done.", actions = listOf(owned))), FigureBook()))
        repeat(60) { i ->
            val at = 1_000L + i
            fileStore.save(ChatConversation(ChatStorage.COACH_ID_PREFIX + i, at, listOf(ChatExchange("Evening review", at, answer = "Fine.")), FigureBook()))
        }
        val all = fileStore.all()
        assertTrue(all.any { it.id == "own" }, "a chat with changes in it was deleted by the coach's readings")
        assertEquals(FileChatStore.MAX_COACH_READINGS, all.count { it.id.startsWith(ChatStorage.COACH_ID_PREFIX) })
        file.parentFile!!.deleteRecursively()
    }

    @Test fun `agreeing in totals only does not cover full detail`() {
        val prefs = InMemoryChatPreferences(consented = true, consentedFull = false)
        val client = ScriptedClient(ChatTestData.text("Fine."))
        val c = ChatController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), source = { ChatTestData.data(it) }, keys = OneKeyVault(),
            client = client, store = store, preferences = prefs,
            ai = InMemoryDigestPreferences(scope = DigestScope.FULL_DETAIL), clock = { DigestTestData.asOf }, io = Dispatchers.Unconfined, writer = Writer(),
        ).also { it.refresh() }
        assertEquals(false, c.state.value.consented)
        c.send("Where did it go?")
        assertTrue(client.bodies.isEmpty(), "the whole ledger went under a totals-only agreement")
        assertEquals("Where did it go?", c.state.value.consentFor)
        c.agree()
        assertEquals(1, client.bodies.size)
        assertTrue(prefs.consentedFull)
    }

    @Test fun `a switch to full detail after the page opened still asks first`() {
        val prefs = InMemoryChatPreferences(consented = true, consentedFull = false)
        val ai = InMemoryDigestPreferences(scope = DigestScope.TOTALS_ONLY)
        val client = ScriptedClient(ChatTestData.text("Fine."))
        val c = ChatController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), source = { ChatTestData.data(it) }, keys = OneKeyVault(),
            client = client, store = store, preferences = prefs, ai = ai, clock = { DigestTestData.asOf }, io = Dispatchers.Unconfined, writer = Writer(),
        ).also { it.refresh() }
        assertTrue(c.state.value.consented)
        ai.scope = DigestScope.FULL_DETAIL
        c.send("Where did it go?")
        assertTrue(client.bodies.isEmpty(), "full detail went with only the totals-only agreement")
        assertEquals("Where did it go?", c.state.value.consentFor)
        assertEquals(null, c.state.value.pending)
    }

    /** Labels each entry it is asked to, recording an undo step per entry, so two changes to one entry overlap. */
    private class StepWriter : ChatWriter {
        val undone = mutableListOf<String>()
        override suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome {
            val r = request as WriteRequest.SetCategory
            return WriteOutcome.Applied(ChatAction(actionId, ActionKind.LABEL, r.size, r.category, 1L, r.entries, r.entries.map { UndoStep.EntryCategory(it, null, r.category) }))
        }
        override suspend fun undo(action: ChatAction): Boolean { undone += action.id; return true }
    }

    @Test fun `stop while a change is being written keeps the change with its undo`() {
        val w = object : ChatWriter {
            override suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome {
                delay(1_000)
                return WriteOutcome.Applied(ChatAction(actionId, ActionKind.LABEL, request.size, "Groceries", 1L, (request as WriteRequest.SetCategory).entries, emptyList()))
            }
            override suspend fun undo(action: ChatAction) = true
        }
        val c = controller(ScriptedClient(label, ChatTestData.text("Done.")), w)
        c.send("Label it")
        c.stop()
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until && store.all().singleOrNull()?.exchanges?.singleOrNull() == null) Thread.sleep(20)
        val kept = store.all().singleOrNull()?.exchanges?.singleOrNull()
        assertEquals(ChatProblem.STOPPED.name, kept?.problem, "a change written as Stop was pressed was kept with no record or Undo")
        assertEquals(1, kept!!.actions.size)
    }

    @Test fun `an older change is not undone while a newer one to the same payment stands`() {
        val w = StepWriter()
        val eatingOut = ChatTestData.tools(Triple("toolu_2", "set_category", """{"entries":["$id"],"category":"food.eating_out"}"""))
        val c = controller(ScriptedClient(label, ChatTestData.text("Done."), eatingOut, ChatTestData.text("Changed.")), w)
        c.send("Label it")
        c.send("No, eating out")
        val conversation = store.all().single()
        val (older, newer) = conversation.exchanges.flatMap { it.actions }
        c.undo(conversation.id, older.id)
        assertTrue(w.undone.isEmpty(), "the older change was undone over the newer one, leaving the middle value")
        assertEquals(UndoNotice(older.id, UndoRefusal.NEWER_CHANGE), c.state.value.undoNotice, "the owner was not told to undo the newer change first")
        c.undo(conversation.id, newer.id)
        c.undo(conversation.id, older.id)
        assertEquals(listOf(newer.id, older.id), w.undone)
    }

    @Test fun `Undo still works when the answer could not be saved`() {
        val failing = object : ChatStore {
            override fun all(): List<ChatConversation> = emptyList()
            override fun save(conversation: ChatConversation) = throw java.io.IOException("full")
            override fun remove(id: String) = Unit
            override fun clear() = Unit
        }
        val w = StepWriter()
        val c = controller(ScriptedClient(label, ChatTestData.text("Done.")), w, failing)
        c.send("Label it")
        val open = c.state.value.open!!
        val action = open.exchanges.single().actions.single()
        c.undo(open.id, action.id)
        assertEquals(listOf(action.id), w.undone, "Undo did nothing because the answer was never saved")
        assertTrue(c.state.value.open!!.exchanges.single().actions.single().undone)
    }

    @Test fun `an Undo that finds nothing to put back says so`() {
        val w = StepWriter()
        val c = controller(ScriptedClient(label, ChatTestData.text("Done.")), w)
        c.undo("no-such-conversation", "no-such-action")
        assertTrue(w.undone.isEmpty())
        assertEquals(UndoNotice("no-such-action", UndoRefusal.FAILED), c.state.value.undoNotice)
    }

    @Test fun `a change is kept as it is made, and the answer replaces that copy`() {
        val w = StepWriter()
        val client = ScriptedClient(label, ChatTestData.text("Done."))
        val c = controller(client, w)
        c.send("Label it")
        val first = store.all().single()
        val older = first.exchanges.single().actions.single()
        // The next question writes, then waits on its second request.
        val eatingOut = ChatTestData.tools(Triple("toolu_2", "set_category", """{"entries":["$id"],"category":"food.eating_out"}"""))
        val second = ScriptedClient(eatingOut, ChatTestData.text("Changed."))
        val gated = object : ChatClient {
            var calls = 0
            val gate = CompletableDeferred<Unit>()
            override suspend fun send(body: String, key: ApiKey): ChatCallResult {
                if (++calls == 2) gate.await()
                return second.send(body, key)
            }
        }
        val c2 = controller(gated, w)
        c2.openConversation(first.id)
        c2.send("And eating out?")
        val kept = store.all().single().exchanges
        assertEquals(ChatProblem.INTERRUPTED.name, kept.last().problem, "the change made mid-answer was not kept")
        assertEquals(1, kept.last().actions.size)
        // An Undo while the answer is still coming marks only that line on screen: no interrupted card appears there.
        c2.undo(first.id, older.id)
        assertTrue(c2.state.value.open!!.exchanges.none { it.problem == ChatProblem.INTERRUPTED.name })
        gated.gate.complete(Unit)
        val done = store.all().single().exchanges
        assertEquals("Changed.", done.last().answer)
        assertTrue(done.none { it.problem == ChatProblem.INTERRUPTED.name })
    }

    @Test fun `Undo refuses when the kept conversations cannot be read`() {
        val w = StepWriter()
        val c = controller(ScriptedClient(label, ChatTestData.text("Done.")), w)
        c.send("Label it")
        val open = c.state.value.open!!
        val broken = object : ChatStore {
            override fun all(): List<ChatConversation> = throw java.io.IOException("unreadable")
            override fun save(conversation: ChatConversation) = Unit
            override fun remove(id: String) = Unit
            override fun clear() = Unit
        }
        val c2 = controller(ScriptedClient(ChatTestData.text("x")), w, broken)
        c2.undo(open.id, open.exchanges.single().actions.single().id)
        assertTrue(w.undone.isEmpty())
        assertEquals(UndoRefusal.FAILED, c2.state.value.undoNotice?.reason)
    }

    @Test fun `stop during the first of several changes in one reply applies no more of them`() {
        val applied = java.util.concurrent.atomic.AtomicInteger()
        val w = object : ChatWriter {
            override suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome {
                delay(300)
                applied.incrementAndGet()
                return WriteOutcome.Applied(ChatAction(actionId, ActionKind.LABEL, request.size, "Groceries", 1L, (request as WriteRequest.SetCategory).entries, emptyList()))
            }
            override suspend fun undo(action: ChatAction) = true
        }
        val three = ChatTestData.tools(
            Triple("toolu_1", "set_category", """{"entries":["$id"],"category":"food.groceries"}"""),
            Triple("toolu_2", "set_category", """{"entries":["$id"],"category":"food.eating_out"}"""),
            Triple("toolu_3", "set_category", """{"entries":["$id"],"category":"food.groceries"}"""),
        )
        val c = controller(ScriptedClient(three, ChatTestData.text("Done.")), w)
        c.send("Label it three times")
        Thread.sleep(100)
        c.stop()
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until && store.all().singleOrNull()?.exchanges?.singleOrNull()?.problem != ChatProblem.STOPPED.name) Thread.sleep(20)
        Thread.sleep(1_000)
        assertEquals(1, applied.get(), "changes later in the same reply were applied after Stop")
        assertEquals(1, store.all().single().exchanges.single().actions.size)
    }
}
