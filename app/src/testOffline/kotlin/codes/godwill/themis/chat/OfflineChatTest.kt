package codes.godwill.themis.chat

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The offline build's chat is the no-op, and asking for it removes what a connected build kept. */
@RunWith(AndroidJUnit4::class)
class OfflineChatTest {

    @Test fun `the offline feature shows nothing`() {
        val feature = FlavorChat.feature(ApplicationProvider.getApplicationContext<Application>())
        assertSame(NoChat, feature)
        assertFalse(feature.available)
    }

    @Test fun `the cleanup deletes the conversations and the consent, and nothing else`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val files = listOf(ChatStorage.CONVERSATIONS_FILE, ChatStorage.CONVERSATIONS_FILE + ChatStorage.TEMP_SUFFIX)
            .map { File(app.noBackupFilesDir, it).apply { writeText("made up") } }
        app.getSharedPreferences(ChatStorage.PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean("consented", true).commit()
        val other = File(app.noBackupFilesDir, "message-key.v1").apply { writeText("kept") }

        OfflineChatCleanup.run(app)

        files.forEach { assertFalse(it.exists(), it.name) }
        assertFalse(app.getSharedPreferences(ChatStorage.PREFERENCES, Context.MODE_PRIVATE).contains("consented"))
        assertTrue(other.exists(), "nothing else is touched")
        other.delete()
    }

    @Test fun `the first call runs the cleanup`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val kept = File(app.noBackupFilesDir, ChatStorage.CONVERSATIONS_FILE).apply { writeText("made up") }
        FlavorChat.cleaned = false
        FlavorChat.feature(app)
        // The cleanup runs off the main thread; wait for it, up to a generous bound.
        val until = System.nanoTime() + 10_000_000_000L
        while (kept.exists() && System.nanoTime() < until) Thread.sleep(5)
        assertFalse(kept.exists())
    }

    @Test fun `the cleanup cancels the daily coach's runs, and this build has no coach to send anything`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cancelled = mutableListOf<String>()
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        for (id in listOf(ChatStorage.COACH_CHANNEL, ChatStorage.LEGACY_COACH_CHANNEL)) {
            manager.createNotificationChannel(android.app.NotificationChannel(id, "Daily coach", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        }
        OfflineChatCleanup.run(app) { cancelled += it }
        assertTrue(ChatStorage.COACH_EVENING_WORK in cancelled && ChatStorage.COACH_MORNING_WORK in cancelled)
        assertTrue(manager.getNotificationChannel(ChatStorage.COACH_CHANNEL) == null && manager.getNotificationChannel(ChatStorage.LEGACY_COACH_CHANNEL) == null, "both coach channels are deleted")
        FlavorChat.openCoach()
        FlavorChat.redactShown(app, true)
        for (name in listOf("codes.godwill.themis.coach.CoachWork", "codes.godwill.themis.coach.DailyCoachRunner", "codes.godwill.themis.chat.net.AnthropicChatClient")) {
            assertTrue(runCatching { Class.forName(name) }.isFailure, "$name is not in the offline build")
        }
    }
}
