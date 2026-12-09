package codes.godwill.themis.screenshots.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.ChatActions
import codes.godwill.themis.chat.ChatController
import codes.godwill.themis.chat.ChatTestData
import codes.godwill.themis.chat.ChatUiState
import codes.godwill.themis.chat.EntryLine
import codes.godwill.themis.chat.PendingAnswer
import codes.godwill.themis.chat.ui.ChatScreen
import codes.godwill.themis.coach.InMemoryCoachPreferences
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatStarters
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.coach.DailyCoach
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.digest.ui.CoachSectionContent
import codes.godwill.themis.screenshots.Device
import codes.godwill.themis.screenshots.shoot
import codes.godwill.themis.testing.TestApp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Ask Themis with its powers (wave 3), made-up data: the starters that show what it can do, an
 * answer with the changes it made and their Undo, the changes appearing while it works, a daily
 * coach reading, and the coach's settings. Outer and inner, light and dark, and at the largest font.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class AiShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val key = AiKeyInfo("k1", "Personal", AiProvider.ANTHROPIC, "sk-ant-…0000", 0)
    private val keys = AiKeyList(listOf(key), key.id)

    /** The chat's made-up ledger with three Uber rides added, so "Label all my Uber rides" is offered. */
    private val data: ChatData = ChatTestData.data().let { base ->
        fun ride(k: String, d: Int, shillings: Long) = LedgerEntry(
            key = TransactionKey.restore("msg:$k"), aliases = emptySet(), account = Provider.ABSA, kind = EventKind.CARD_DEBIT, status = EventStatus.COMPLETED,
            treatment = Treatment.SPENDING, amount = Money(shillings * 100), fee = null, occurredAtMs = DigestTestData.ms(2026, 11, d, 19),
            timeIsApproximate = false, counterpartyName = "UBER *TRIP", counterpartyNumber = null, counterpartyInstitution = null,
            accountReference = null, location = null, countryCode = null, balanceAfter = null, energyWh = null, ids = setOf(k),
            messageKeys = setOf(MessageKey(k)),
        )
        val l = base.detail.ledger
        val pay = ride("pay-1", 2, 85_000).copy(kind = EventKind.ACCOUNT_CREDIT, treatment = Treatment.INCOME, counterpartyName = "ACME LIMITED")
        val entries = (l.entries + listOf(ride("uber-1", 4, 640), ride("uber-2", 11, 820), ride("uber-3", 17, 575), pay)).sortedBy { it.occurredAtMs }
        // As if the owner had not labelled the rides yet: the starter offers to.
        val categoryOf: (LedgerEntry) -> String? = { e -> if (e.counterpartyName == "UBER *TRIP") null else base.detail.categoryOf(e) }
        ChatData(DigestDetail(l.copy(entries = entries), categoryOf, base.detail.notes, base.detail.labels), base.asOfMs)
    }

    private class Actions(private val data: ChatData) : ChatActions {
        override fun send(question: String) = Unit
        override fun agree() = Unit
        override fun decline() = Unit
        override fun retry() = Unit
        override fun stop() = Unit
        override fun draftTaken() = Unit
        override fun newChat() = Unit
        override fun openConversation(id: String) = Unit
        override fun delete(id: String) = Unit
        override fun deleteAll() = Unit
        override fun useKey(keyId: String) = Unit
        override fun setModel(model: DigestModel) = Unit
        override fun answerOf(conversation: ChatConversation, exchange: ChatExchange): ChatAnswer? = exchange.answer?.let { ChatAnswer.parse(it, conversation.book) }
        override fun entriesOf(figure: ChatFigure): List<EntryLine> = ChatController.linesOf(figure, data)
    }

    private fun base(open: ChatConversation? = null) = ChatUiState(
        ready = true, consented = true, keys = keys, model = DigestModel.HAIKU, scope = DigestScope.FULL_DETAIL,
        conversations = emptyList(), open = open, starters = ChatStarters.of(data, DigestScope.FULL_DETAIL),
    )

    @Composable
    private fun Screen(state: ChatUiState) = ChatScreen(state, Actions(data), onBack = {}, onOpenEntry = {}, onOpenKeys = {})

    private fun ComposeTestRule.everyLook(name: String, content: @Composable () -> Unit) {
        shoot("chat/${name}_outer_light", Device.OUTER, content = content)
        shoot("chat/${name}_outer_dark", Device.OUTER, dark = true, content = content)
        shoot("chat/${name}_inner_light", Device.INNER, content = content)
        shoot("chat/${name}_inner_dark", Device.INNER, dark = true, content = content)
        shoot("chat/${name}_outer_font_2x", Device.OUTER, fontScale = 2f, content = content)
    }

    private val rides get() = data.detail.ledger.entries.filter { it.counterpartyName == "UBER *TRIP" }.map { it.key }

    private fun powers(): ChatConversation {
        val book = FigureBook()
        val tools = ChatTools(data, DigestScope.FULL_DETAIL, book)
        val ids = rides.map { tools.ids.idOf(it)!! }
        val text = tools.resolveEntryRefs(
            "Done. I found three Uber rides in November and marked them all as ride-hailing, so they now count under Transport everywhere in the app.\n\n" +
                "- {${ids[0]}} on {${ids[0]}.when}\n- {${ids[1]}} on {${ids[1]}.when}\n- {${ids[2]}} on {${ids[2]}.when}\n\n" +
                "I also set a rule so future Uber payments are labelled the same way. Tap Undo on either change if that's not what you wanted.",
        )
        val actions = listOf(
            ChatAction("a1", ActionKind.RIDE, 3, "Ride-hailing", 1L, rides, emptyList()),
            ChatAction("a2", ActionKind.RULE, 3, "Ride-hailing", 1L, rides, emptyList()),
            ChatAction("a3", ActionKind.RENAME, 1, "Uber", 1L, emptyList(), emptyList(), undone = true),
        )
        val x = ChatExchange("Label all my Uber rides", DigestTestData.ms(2026, 11, 20, 9), answer = text, modelId = DigestModel.HAIKU.id, costMicroUsd = 7_420, toolCalls = 3, actions = actions)
        return ChatConversation("p1", x.askedAtMs, listOf(x), book)
    }

    private fun coach(): ChatConversation {
        val book = FigureBook()
        val plan = DailyCoach.plan(data, CoachKind.EVENING, budgetMinor = 6_000_000)
        val facts = DailyCoach.facts(plan, book)
        fun ref(name: String) = ((facts.fields[name] as JsonValue.Obj).fields["ref"] as JsonValue.Str).value
        val text = "Aim for {${ref("daily_target_from_next_day")}} a day to finish November on budget.\n\n" +
            "A quiet day at {${ref("spent_that_day")}}, and {${ref("spent_this_month")}} so far this month, against {${ref("last_month_same_days")}} over the same days of October. " +
            "Most of the gap is groceries and rides.\n\n" +
            "- Keep tomorrow's rides to one: walking the short hops saves most of the gap.\n" +
            "- Give the {${ref("unlabelled_this_month")}} payments without a category a label, so next week's picture is sharper."
        val x = ChatExchange("Evening review, Fri 20 Nov 2026", DigestTestData.asOf, answer = text, modelId = DigestModel.HAIKU.id, costMicroUsd = 6_900, toolCalls = 1)
        return ChatConversation("e1", x.askedAtMs, listOf(x), book)
    }

    @Test fun starters() = compose.everyLook("ai_starters") { Screen(base()) }

    @Test fun answerWithChanges() {
        val c = powers()
        compose.everyLook("ai_changes") { Screen(base(c)) }
    }

    /** Undo pressed on an older change while a newer one to the same payments stands: told what to do, under its line. */
    @Test fun undoRefused() {
        val c = powers()
        compose.everyLook("ai_undo_refused") { Screen(base(c).copy(undoNotice = codes.godwill.themis.chat.UndoNotice("a1", codes.godwill.themis.chat.UndoRefusal.NEWER_CHANGE))) }
    }

    @Test fun working() {
        val pending = PendingAnswer(
            "p1", "Label all my Uber rides", listOf(ChatTool.SEARCH, ChatTool.MARK_RIDE),
            listOf(ChatAction("a1", ActionKind.RIDE, 3, "Ride-hailing", 1L, rides, emptyList())),
        )
        compose.everyLook("ai_working") { Screen(base().copy(pending = pending)) }
    }

    @Test fun coachReading() {
        val c = coach()
        compose.everyLook("ai_coach_reading") { Screen(base(c)) }
    }

    @Test fun consent() {
        compose.shoot("chat/ai_consent_outer_light", Device.OUTER) { Screen(base().copy(consented = false, consentFor = "Label all my Uber rides")) }
        compose.shoot("chat/ai_consent_outer_dark_font_2x", Device.OUTER, dark = true, fontScale = 2f) { Screen(base().copy(consented = false, consentFor = "Label all my Uber rides")) }
    }

    @Test fun coachSettings() {
        val content: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                CoachSectionContent(InMemoryCoachPreferences(budgetMinor = 6_000_000), DigestScope.FULL_DETAIL, DigestModel.HAIKU, ready = true, consented = true, onChanged = {})
            }
        }
        compose.everyLook("ai_coach_settings", content)
        compose.shoot("chat/ai_coach_settings_needs_consent_outer_light", Device.OUTER) {
            Box(Modifier.fillMaxSize().padding(16.dp)) {
                CoachSectionContent(InMemoryCoachPreferences(), DigestScope.FULL_DETAIL, DigestModel.HAIKU, ready = false, consented = false, onChanged = {})
            }
        }
    }
}
