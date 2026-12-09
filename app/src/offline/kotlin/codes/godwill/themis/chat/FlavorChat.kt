package codes.godwill.themis.chat

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * The offline build's chat: none. Nothing is shown and nothing can be sent; this build has no
 * network permission at all. Both builds share one application ID, so on the first call this
 * deletes, once, the conversations and the consent a connected build may have left.
 */
object FlavorChat {
    @Volatile internal var cleaned = false

    fun feature(app: Application): ChatFeature {
        if (!cleaned) {
            synchronized(this) {
                if (!cleaned) {
                    cleaned = true
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { OfflineChatCleanup.run(app) }
                }
            }
        }
        return NoChat
    }

    /** The daily coach's notification: there is none in this build. */
    fun openCoach() = Unit

    /** The app lock changed: there is no coach notification in this build to redact. */
    @Suppress("UNUSED_PARAMETER")
    fun redactShown(context: Context, redact: Boolean) = Unit
}

/** Removes the connected build's chat data. Touches only the phone's own storage. */
object OfflineChatCleanup {
    fun run(
        context: Context,
        cancelWork: (String) -> Unit = { name -> androidx.work.WorkManager.getInstance(context.applicationContext).cancelUniqueWork(name) },
    ) {
        val noBackup = context.noBackupFilesDir
        File(noBackup, ChatStorage.CONVERSATIONS_FILE).delete()
        File(noBackup, ChatStorage.CONVERSATIONS_FILE + ChatStorage.TEMP_SUFFIX).delete()
        context.deleteSharedPreferences(ChatStorage.PREFERENCES)
        // The daily coach's worker is not in this build: its runs are cancelled, not left to fail each day.
        for (name in listOf(ChatStorage.COACH_EVENING_WORK, ChatStorage.COACH_MORNING_WORK)) {
            try {
                cancelWork(name)
            } catch (_: Exception) {
                // No WorkManager yet: nothing is scheduled.
            }
        }
        context.getSystemService(android.app.NotificationManager::class.java)?.let { manager ->
            manager.deleteNotificationChannel(ChatStorage.COACH_CHANNEL)
            manager.deleteNotificationChannel(ChatStorage.LEGACY_COACH_CHANNEL)
        }
    }
}
