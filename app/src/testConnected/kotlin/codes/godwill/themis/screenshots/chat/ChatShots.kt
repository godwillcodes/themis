package codes.godwill.themis.screenshots.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.activity.compose.setContent
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.ChatActions
import codes.godwill.themis.chat.ChatController
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatSummary
import codes.godwill.themis.chat.ChatTestData
import codes.godwill.themis.chat.ChatUiState
import codes.godwill.themis.chat.EntryLine
import codes.godwill.themis.chat.PendingAnswer
import codes.godwill.themis.chat.ui.ChatScreen
import codes.godwill.themis.chat.ui.FigureSheet
import codes.godwill.themis.chat.ui.SetupSheet
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatStarters
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.screenshots.Device
import codes.godwill.themis.screenshots.shoot
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The AI chat (connected build) with made-up data, every figure made by the app's own tools:
 * a new chat with starters, a conversation with figures, the thinking state and an error, each on
 * the outer and inner screens, light and dark, at the largest font, and in the Noir skin. Plus the
 * consent, the sheet behind a figure, the model and key choice, no key, and the chats list.
 * Files under chat/. Recorded by `./gradlew :app:recordChatScreenshots`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class ChatShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val data: ChatData = ChatTestData.data()
    private val key = AiKeyInfo("k1", "Personal", AiProvider.ANTHROPIC, "sk-ant-…0000", 0)
    private val keys = AiKeyList(listOf(key), key.id)

    private class Sample(val conversation: ChatConversation, val total: ChatFigure)

    /** Two answered questions, their figures from the real tools over the made-up ledger. */
    private fun sample(): Sample {
        val book = FigureBook()
        val tools = ChatTools(data, DigestScope.FULL_DETAIL, book)
        fun run(name: String, input: String) = Json.parse(tools.run(name, Json.parse(input, 10_000)).content, 200_000) as JsonValue.Obj
        fun ref(v: JsonValue?) = ((v as JsonValue.Obj).fields["ref"] as JsonValue.Str).value
        val nov = run("totals", """{"from":"2026-11-01","to":"2026-11-30","group_by":"who","top":3}""")
        val groups = (nov.fields["groups"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        val cmp = run("compare_periods", """{"from":"2026-11-01","to":"2026-11-20","vs_from":"2026-10-01","vs_to":"2026-10-20"}""")
        val change = ref((cmp.fields["total"] as JsonValue.Obj).fields["change"])
        val first = "You’ve spent {${ref(nov.fields["total"])}} so far in November. Most of it went here:\n\n" +
            "- Naivas Westlands 2: {${ref(groups[0]["total"])}}\n" +
            "- Jane Example: {${ref(groups[1]["total"])}}\n" +
            "- Sunrise Bakery: {${ref(groups[2]["total"])}}\n\n" +
            "That’s {$change} more than the same days in October, mostly one bigger shop at Naivas."
        val cafe = run("list_transactions", """{"from":"2026-11-01","to":"2026-11-30","counterparty":"SUNRISE"}""")
        val row = ((cafe.fields["transactions"] as JsonValue.Arr).items.first() as JsonValue.Obj).fields
        val second = "One payment: {${ref(row["amount"])}} on {${ref(row["when"])}}, with your note “birthday cake”. " +
            "Worth about 3 coffees, and a happy birthday."
        val conversation = ChatConversation(
            "c1", DigestTestData.ms(2026, 11, 20, 9),
            listOf(
                ChatExchange("Where did my money go in November?", DigestTestData.ms(2026, 11, 20, 9), answer = first, modelId = DigestModel.HAIKU.id, costMicroUsd = 2_140, toolCalls = 2),
                ChatExchange("What was the Sunrise Bakery payment?", DigestTestData.ms(2026, 11, 20, 9), answer = second, modelId = DigestModel.HAIKU.id, costMicroUsd = 1_310, toolCalls = 1),
            ),
            book,
        )
        return Sample(conversation, book[ref(nov.fields["total"])]!!)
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

    private val summaries = listOf(
        ChatSummary("c1", "Where did my money go in November?", DigestTestData.ms(2026, 11, 20, 9), 2),
        ChatSummary("c2", "How much did I send Jane in October?", DigestTestData.ms(2026, 11, 2, 9), 3),
        ChatSummary("c3", "What do I pay for every month?", DigestTestData.ms(2026, 10, 14, 9), 1),
    )

    private fun base(open: ChatConversation? = null) = ChatUiState(
        ready = true, consented = true, keys = keys, model = DigestModel.HAIKU, scope = DigestScope.FULL_DETAIL,
        conversations = summaries, open = open, starters = ChatStarters.of(data, DigestScope.FULL_DETAIL),
    )

    @Composable
    private fun Screen(state: ChatUiState, draft: String = "", list: Boolean = false) {
        ChatScreen(state, Actions(data), onBack = {}, onOpenEntry = {}, onOpenKeys = {}, startDraft = draft, startList = list)
    }

    /** One state in every look the brief asks for. */
    private fun ComposeTestRule.everyLook(name: String, content: @Composable () -> Unit) {
        shoot("chat/${name}_outer_light", Device.OUTER, content = content)
        shoot("chat/${name}_outer_dark", Device.OUTER, dark = true, content = content)
        shoot("chat/${name}_inner_light", Device.INNER, content = content)
        shoot("chat/${name}_inner_dark", Device.INNER, dark = true, content = content)
        shoot("chat/${name}_outer_font_2x", Device.OUTER, fontScale = 2f, content = content)
        shoot("chat/${name}_noir_outer_dark", Device.OUTER, dark = true, skin = Skin.NOIR, content = content)
        shoot("chat/${name}_noir_inner_light", Device.INNER, skin = Skin.NOIR, content = content)
    }

    @Test fun empty() = compose.everyLook("empty") { Screen(base()) }

    @Test fun conversation() {
        val s = sample()
        compose.everyLook("conversation") { Screen(base(s.conversation)) }
    }

    @Test fun thinking() {
        val s = sample()
        val open = ChatConversation(s.conversation.id, s.conversation.createdAtMs, s.conversation.exchanges.take(1), s.conversation.book)
        val state = base(open).copy(pending = PendingAnswer("c1", "What was the Sunrise Bakery payment?", listOf(ChatTool.OVERVIEW, ChatTool.TRANSACTIONS)))
        compose.everyLook("thinking") { Screen(state) }
    }

    @Test fun error() {
        val s = sample()
        val failed = ChatExchange("And how does that compare with last year?", DigestTestData.ms(2026, 11, 20, 10), problem = ChatProblem.OVERLOADED.name, modelId = DigestModel.HAIKU.id)
        val open = ChatConversation(s.conversation.id, s.conversation.createdAtMs, s.conversation.exchanges.take(1) + failed, s.conversation.book)
        compose.everyLook("error") { Screen(base(open)) }
    }

    @Test fun extras() {
        val s = sample()
        compose.shoot("chat/consent_outer_light", Device.OUTER) { Screen(base().copy(consented = false, consentFor = "Where did my money go in November?")) }
        compose.shoot("chat/consent_outer_dark_font_2x", Device.OUTER, dark = true, fontScale = 2f) { Screen(base().copy(consented = false, consentFor = "Where did my money go?")) }
        compose.shoot("chat/no_key_outer_light", Device.OUTER) { Screen(base().copy(keys = AiKeyList.EMPTY)) }
        compose.shoot("chat/list_outer_light", Device.OUTER) { Screen(base(s.conversation), list = true) }
        compose.shoot("chat/draft_outer_dark", Device.OUTER, dark = true) { Screen(base(), draft = "How much did I spend on transport last week?") }
        val two = AiKeyList(listOf(key, AiKeyInfo("k2", "Work", AiProvider.ANTHROPIC, "sk-ant-\u20269999", 0)), key.id)
        compose.shoot("chat/setup_outer_light", Device.OUTER) {
            Box(Modifier.fillMaxSize()) { SetupSheet(two, DigestModel.HAIKU, DigestScope.FULL_DETAIL, onModel = {}, onKey = {}, onOpenKeys = {}, onDismiss = {}) }
        }
        val lines = ChatController.linesOf(s.total, data)
        compose.shoot("chat/figure_outer_light", Device.OUTER) { Box(Modifier.fillMaxSize()) { FigureSheet(s.total, lines, onOpenEntry = { _: TransactionKey -> }, onDismiss = {}) } }
        compose.shoot("chat/figure_outer_dark_font_2x", Device.OUTER, dark = true, fontScale = 2f) {
            Box(Modifier.fillMaxSize()) { FigureSheet(s.total, lines, onOpenEntry = { _: TransactionKey -> }, onDismiss = {}) }
        }
    }

    /** The chat as the shell shows it: behind "Ask Themis", in the shell, with the conversation above. */
    private inner class ShellChat(private val state: ChatUiState) : codes.godwill.themis.chat.ChatFeature {
        override val available = true

        @Composable
        override fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit) {
            ChatScreen(state, Actions(data), onBack = onBack, onOpenEntry = onOpenEntry, onOpenKeys = onOpenKeys)
        }
    }

    /** Home with the chat available; with [open], "Ask Themis" tapped. The whole screen is captured. */
    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun shell(name: String, device: Device, open: Boolean, dark: Boolean = false, skin: Skin = Skin.INK) {
        val chat = ShellChat(base(sample().conversation))
        org.robolectric.RuntimeEnvironment.setQualifiers(device.qualifiers + (if (dark) "-night" else "-notnight") + "-xxhdpi")
        val controller = org.robolectric.Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        controller.get().setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                codes.godwill.themis.ui.theme.LocalAppearance provides codes.godwill.themis.ui.theme.Appearance(
                    mode = if (dark) codes.godwill.themis.ui.theme.ThemeMode.DARK else codes.godwill.themis.ui.theme.ThemeMode.LIGHT, skin = skin,
                ),
                codes.godwill.themis.ui.theme.LocalReducedMotion provides true,
                codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture provides true,
                codes.godwill.themis.chat.LocalChat provides chat,
            ) {
                codes.godwill.themis.ui.theme.ThemisTheme {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface) {
                        codes.godwill.themis.ui.ThemisAppContent(
                            codes.godwill.themis.ui.preview.sampleAppState().copy(balances = codes.godwill.themis.ui.model.BalanceFixtures.week),
                            codes.godwill.themis.ui.ThemisActions(),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        if (open) {
            compose.onNodeWithContentDescription("Ask Themis").performClick()
            compose.waitForIdle()
        }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
        controller.pause().stop().destroy()
    }

    @Test fun inTheShell() {
        shell("chat/shell_home_outer_ink_light", Device.OUTER, open = false)
        shell("chat/shell_home_outer_noir_dark", Device.OUTER, open = false, dark = true, skin = Skin.NOIR)
        shell("chat/shell_home_inner_bold_light", Device.INNER, open = false, skin = Skin.BOLD)
        shell("chat/shell_chat_outer_ink_light", Device.OUTER, open = true)
        shell("chat/shell_chat_outer_noir_dark", Device.OUTER, open = true, dark = true, skin = Skin.NOIR)
        shell("chat/shell_chat_inner_ink_light", Device.INNER, open = true)
        shell("chat/shell_chat_inner_noir_dark", Device.INNER, open = true, dark = true, skin = Skin.NOIR)
    }
}
