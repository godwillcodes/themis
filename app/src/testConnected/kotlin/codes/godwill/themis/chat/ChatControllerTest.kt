package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.InMemoryDigestPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat's one rule above all: nothing is sent before the owner agrees, and then only on Send. */
@RunWith(AndroidJUnit4::class)
class ChatControllerTest {
    private val preferences = InMemoryChatPreferences()
    private val ai = InMemoryDigestPreferences()
    private val store = InMemoryChatStore()

    private fun controller(client: ScriptedClient, vault: OneKeyVault = OneKeyVault(), source: suspend (Long) -> codes.godwill.themis.core.chat.ChatData? = { ChatTestData.data(it) }) =
        ChatController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            source = source,
            keys = vault,
            client = client,
            store = store,
            preferences = preferences,
            ai = ai,
            clock = { DigestTestData.asOf },
            io = Dispatchers.Unconfined,
        ).also { it.refresh() }

    private fun answering() = ScriptedClient(
        ChatTestData.tools(Triple("toolu_1", "totals", ChatTestData.NOVEMBER)),
        ChatTestData.text("You spent {${ChatTestData.totalRef(ChatTestData.NOVEMBER)}}."),
    )

    @Test fun `opening, starters, switching model and key, and the first Send send nothing before consent`() {
        val client = answering()
        val c = controller(client)
        assertTrue(c.state.value.ready)
        assertTrue(c.state.value.starters.isNotEmpty(), "starters are worked out on the phone")
        c.setModel(DigestModel.SONNET)
        assertEquals(DigestModel.SONNET, ai.model, "one model choice, shared with the digest")
        c.useKey("abcdefabcdefabcd")
        c.send("Where did my money go?")
        assertEquals("Where did my money go?", c.state.value.consentFor)
        assertTrue(client.bodies.isEmpty(), "nothing is sent before the owner agrees")
        assertFalse(preferences.consented)
    }

    @Test fun `declining sends nothing and gives the question back`() {
        val client = answering()
        val c = controller(client)
        c.send("Where did my money go?")
        val version = c.state.value.draftVersion
        c.decline()
        assertNull(c.state.value.consentFor)
        assertEquals("Where did my money go?", c.state.value.returnedDraft)
        assertEquals(version + 1, c.state.value.draftVersion)
        assertTrue(client.bodies.isEmpty())
        c.agree()
        assertTrue(client.bodies.isEmpty(), "agreeing with nothing held sends nothing")
    }

    @Test fun `agreeing sends the held question once, keeps the consent and keeps the answer`() {
        val client = answering()
        val c = controller(client)
        c.send("How much in November?")
        c.agree()
        assertTrue(preferences.consented)
        assertEquals(2, client.bodies.size)
        val open = assertNotNull(c.state.value.open)
        val exchange = open.exchanges.single()
        assertNotNull(exchange.answer)
        assertNull(c.state.value.pending)
        val answer = assertNotNull(c.answerOf(open, exchange))
        val figure = answer.figures.single()
        assertTrue(figure.value is ChatValue.Amount)
        val lines = c.entriesOf(figure)
        assertEquals((figure.value as ChatValue.Amount).money.minorUnits, lines.sumOf { it.amountMinor }, "the sheet adds up to the figure")
        assertEquals(1, store.all().size)
        // A second question needs no second consent. The script now answers straight away: one more request.
        c.send("And October?")
        assertEquals(3, client.bodies.size)
        assertEquals(2, c.state.value.open!!.exchanges.size)
    }

    @Test fun `with no key nothing is sent, and the owner is told`() {
        val client = answering()
        preferences.consented = true
        preferences.consentedFull = true
        val c = controller(client, vault = OneKeyVault(has = false))
        c.send("Anything?")
        assertTrue(client.bodies.isEmpty())
        assertEquals(ChatProblem.NO_KEY.name, c.state.value.open!!.exchanges.single().problem)
    }

    @Test fun `a ledger that does not load sends nothing`() {
        val client = answering()
        preferences.consented = true
        preferences.consentedFull = true
        val c = controller(client, source = { null })
        c.send("Anything?")
        assertTrue(client.bodies.isEmpty())
        assertEquals(ChatProblem.NO_DATA.name, c.state.value.open!!.exchanges.single().problem)
    }

    @Test fun `a failure is kept warmly, and asking again replaces it`() {
        val client = ScriptedClient(ChatCallResult.Failed(DigestProblem.OVERLOADED))
        preferences.consented = true
        preferences.consentedFull = true
        val c = controller(client)
        c.send("How much?")
        assertEquals(ChatProblem.OVERLOADED.name, c.state.value.open!!.exchanges.single().problem)
        val fresh = answering()
        val c2 = ChatController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { ChatTestData.data(it) }, OneKeyVault(), fresh, store, preferences, ai,
            { DigestTestData.asOf }, Dispatchers.Unconfined,
        )
        c2.refresh()
        c2.openConversation(c.state.value.open!!.id)
        c2.retry()
        val exchanges = c2.state.value.open!!.exchanges
        assertEquals(1, exchanges.size, "the failed exchange is replaced, not repeated")
        assertNotNull(exchanges.single().answer)
    }

    @Test fun `stopping keeps nothing and gives the question back`() {
        val client = answering().also { it.gate = CompletableDeferred() }
        preferences.consented = true
        preferences.consentedFull = true
        val c = controller(client)
        c.send("How much?")
        assertNotNull(c.state.value.pending)
        c.stop()
        assertNull(c.state.value.pending)
        assertEquals("How much?", c.state.value.returnedDraft)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `delete and delete all remove conversations from the phone`() {
        val book = FigureBook()
        store.save(ChatConversation("a", 1, listOf(ChatExchange("One?", 1, answer = "Yes.")), book))
        store.save(ChatConversation("b", 2, listOf(ChatExchange("Two?", 2, answer = "Yes.")), book))
        val c = controller(answering())
        assertEquals(2, c.state.value.conversations.size)
        c.delete("a")
        assertEquals(listOf("b"), store.all().map { it.id })
        c.deleteAll()
        assertTrue(store.all().isEmpty())
        assertTrue(c.state.value.conversations.isEmpty())
    }

    @Test fun `the file store keeps conversations and their figures, and reads a damaged file as empty`() {
        val dir = Files.createTempDirectory("themis-chat").toFile()
        val file = File(dir, ChatStorage.CONVERSATIONS_FILE)
        val book = FigureBook()
        preferences.consented = true
        preferences.consentedFull = true
        val c = controller(answering(), source = { ChatTestData.data(it) })
        c.send("How much in November?")
        val made = c.state.value.open!!
        val fileStore = FileChatStore(file)
        fileStore.save(made)
        val back = fileStore.all().single()
        assertEquals(made.id, back.id)
        assertEquals(made.exchanges.map { it.question to it.answer }, back.exchanges.map { it.question to it.answer })
        // The figures the answer uses come back whole; the others are not kept.
        val used = back.book.all()
        assertTrue(used.isNotEmpty())
        for (f in used) {
            val original = made.book[f.ref]!!
            assertEquals(original.display, f.display)
            assertEquals(original.entries, f.entries)
            assertEquals(original.parts, f.parts)
        }
        assertFalse(File(dir, ChatStorage.CONVERSATIONS_FILE + ChatStorage.TEMP_SUFFIX).exists())
        assertEquals(0, book.size)
        file.writeText("{not json")
        assertTrue(fileStore.all().isEmpty())
        fileStore.clear()
        assertFalse(file.exists())
        // The phone keeps each figure's entry keys (to open them later), never a number, an account ending, a code or the key.
        val kept = Json.render(FileChatStore.encode(made))
        assertTrue((ChatTestData.FORBIDDEN - "msg:").none { kept.contains(it) })
    }

    @Test fun `switching to totals only never sends a full-detail answer again`() {
        preferences.consented = true
        preferences.consentedFull = true
        val client = ScriptedClient(ChatTestData.text("You sent the most to JANE EXAMPLE."))
        val c = controller(client)
        c.send("Who did I send the most to? My number is 0700000001.")
        // Full detail: the question goes and is kept as typed (the owner's choice).
        assertTrue(client.bodies.single().contains("0700000001"))
        assertEquals("Who did I send the most to? My number is 0700000001.", c.state.value.open!!.exchanges.single().question, "kept and shown as sent")
        ai.scope = codes.godwill.themis.core.digest.DigestScope.TOTALS_ONLY
        c.refresh()
        c.send("And last month?")
        val last = client.bodies.last()
        assertFalse(last.contains("JANE EXAMPLE"), "a full-detail answer was replayed in totals only")
        assertFalse(last.contains("0700000001"), "a full-detail question was named in totals only")
        assertTrue(c.state.value.open!!.exchanges.last().totalsOnly)
        // Back in full detail, both are sent again.
        ai.scope = codes.godwill.themis.core.digest.DigestScope.FULL_DETAIL
        c.refresh()
        c.send("And the month before?")
        assertTrue(client.bodies.last().contains("JANE EXAMPLE"))
    }

    @Test fun `a switch to totals only made after the page opened holds for the next question`() {
        preferences.consented = true
        preferences.consentedFull = true
        val client = ScriptedClient(ChatTestData.text("All done."))
        val c = controller(client)
        assertEquals(codes.godwill.themis.core.digest.DigestScope.FULL_DETAIL, c.state.value.scope)
        // Changed in Settings with the chat already open: no refresh.
        ai.scope = codes.godwill.themis.core.digest.DigestScope.TOTALS_ONLY
        c.send("Where did my money go?")
        val body = client.bodies.single()
        assertTrue(body.contains("The owner chose totals only"), "the totals-only system text is sent")
        assertFalse(body.contains("\"list_transactions\""), "a full-detail tool was offered")
        assertTrue(c.state.value.open!!.exchanges.single().totalsOnly)
    }

    @Test fun `Stop pressed while the answer is being saved still shows it, and the page is not stuck`() {
        preferences.consented = true
        preferences.consentedFull = true
        lateinit var c: ChatController
        var stops = 0
        val stopping = object : ChatStore by store {
            override fun save(conversation: ChatConversation) {
                if (stops++ == 0) c.stop()
                store.save(conversation)
            }
        }
        val client = answering()
        c = ChatController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { ChatTestData.data(it) }, OneKeyVault(), client, stopping, preferences, ai,
            { DigestTestData.asOf }, Dispatchers.Unconfined,
        ).also { it.refresh() }
        c.send("How much?")
        assertNull(c.state.value.pending)
        assertNotNull(c.state.value.open!!.exchanges.single().answer)
        assertNull(c.state.value.returnedDraft)
        c.send("And October?")
        assertEquals(3, client.bodies.size, "a second Send is answered")
    }

    @Test fun `delete all while an answer is being saved leaves nothing behind`() {
        preferences.consented = true
        preferences.consentedFull = true
        lateinit var c: ChatController
        val deleting = object : ChatStore by store {
            override fun save(conversation: ChatConversation) {
                c.deleteAll()
                store.save(conversation)
            }
        }
        c = ChatController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { ChatTestData.data(it) }, OneKeyVault(), answering(), deleting, preferences, ai,
            { DigestTestData.asOf }, Dispatchers.Unconfined,
        ).also { it.refresh() }
        c.send("How much?")
        assertTrue(store.all().isEmpty(), "a conversation came back after delete all")
        assertNull(c.state.value.open)
        assertNull(c.state.value.pending)
    }

    @Test fun `the file keeps only the figures answers use, at most a thousand entries each, and never reuses a reference`() {
        val dir = Files.createTempDirectory("themis-chat").toFile()
        val fileStore = FileChatStore(File(dir, ChatStorage.CONVERSATIONS_FILE))
        val book = FigureBook()
        val keys = (1..3000).map { codes.godwill.themis.core.TransactionKey.restore("msg:k$it") }
        val parts = keys.map { codes.godwill.themis.core.Money(100) }
        val big = book.add(ChatValue.Amount(codes.godwill.themis.core.Money(300_000)), keys, "money out", parts = parts)
        repeat(40) { book.add(ChatValue.Amount(codes.godwill.themis.core.Money(100)), keys.take(500), "unused", parts = parts.take(500)) }
        fileStore.save(ChatConversation("big", 1, listOf(ChatExchange("All of it?", 1, answer = "In all, {$big}.")), book))
        val back = fileStore.all().single()
        assertEquals(listOf(big), back.book.all().map { it.ref })
        assertEquals(FileChatStore.MAX_FIGURE_ENTRIES, back.book[big]!!.entries.size)
        assertEquals(keys.takeLast(FileChatStore.MAX_FIGURE_ENTRIES), back.book[big]!!.entries)
        assertEquals("f${book.size + 1}", back.book.add(ChatValue.Count(1), emptyList(), "x"), "a pruned reference is never given again")
        // A file that cannot be read just now is not written over.
        val unreadable = File(dir, "unreadable.json").also { it.mkdirs() }
        assertTrue(runCatching { FileChatStore(unreadable).save(ChatConversation("x", 1, listOf(ChatExchange("Q?", 1, answer = "A.")), FigureBook())) }.isFailure)
    }
}
