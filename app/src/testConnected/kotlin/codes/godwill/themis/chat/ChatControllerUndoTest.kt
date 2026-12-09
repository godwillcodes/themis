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

    private fun controller(client: ChatClient, w: Writer) = ChatController(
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
}
