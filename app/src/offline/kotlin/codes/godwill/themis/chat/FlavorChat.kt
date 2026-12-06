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
}

/** Removes the connected build's chat data. Touches only the phone's own storage. */
object OfflineChatCleanup {
    fun run(context: Context) {
        val noBackup = context.noBackupFilesDir
        File(noBackup, ChatStorage.CONVERSATIONS_FILE).delete()
        File(noBackup, ChatStorage.CONVERSATIONS_FILE + ChatStorage.TEMP_SUFFIX).delete()
        context.deleteSharedPreferences(ChatStorage.PREFERENCES)
    }
}
