package codes.godwill.themis.digest

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.KeyStore
import androidx.work.WorkManager

/**
 * The offline build's digest: none. Nothing is shown and nothing can be sent. This build has no
 * HTTP client and no network library; the barrier is the missing INTERNET permission, enforced
 * by the merged-manifest check (verifyOffline<Type>MergedManifest). Its release DEX is also
 * checked to reference no network type and to call no network method from the app's own classes
 * (verifyOfflineReleaseDex).
 *
 * Both builds share one application ID, so a phone can go from connected back to offline. On the
 * first call this deletes, once, everything the connected build may have left: the encrypted API
 * keys and their list, the keystore key, the kept digests and summaries, the morning state, the
 * digest settings, the morning schedule and its notification channel ([OfflineDigestCleanup]).
 */
object FlavorDigest {
    val client: DigestClient = OfflineDigestClient

    /** Whether the cleanup has been started in this process. Tests reset it. */
    @Volatile internal var cleaned = false

    fun feature(app: Application): DigestFeature {
        if (!cleaned) {
            synchronized(this) {
                if (!cleaned) {
                    cleaned = true
                    // Off the main thread: a few file deletes and one keystore call.
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { OfflineDigestCleanup.run(app) }
                }
            }
        }
        return NoDigest
    }

    /** No digest page in this build: a stale morning-summary intent opens the app as it is. */
    fun openSummaries() = Unit
}

/** Removes the connected build's digest data. Touches only the phone's own storage and keystore. */
object OfflineDigestCleanup {
    fun run(
        context: Context,
        deleteKeystoreEntry: (String) -> Unit = ::deleteKeystoreAlias,
        cancelWork: (String) -> Unit = { name -> WorkManager.getInstance(context.applicationContext).cancelUniqueWork(name) },
    ) {
        val noBackup = context.noBackupFilesDir
        for (name in listOf(DigestStorage.KEY_FILE, DigestStorage.DIGEST_FILE, DigestStorage.KEYS_INDEX, DigestStorage.HISTORY_FILE, DigestStorage.MORNING_STATE_FILE)) {
            File(noBackup, name).delete()
            File(noBackup, name + DigestStorage.TEMP_SUFFIX).delete()
        }
        // Each encrypted key, and any temporary file one was written through.
        noBackup.listFiles()?.filter { it.name.startsWith(DigestStorage.KEY_ENTRY_PREFIX) }?.forEach { it.delete() }
        context.deleteSharedPreferences(DigestStorage.PREFERENCES)
        // The connected build's workers are not in this build: their schedule is cancelled, not left to fail each morning.
        for (name in listOf(DigestStorage.MORNING_WORK, DigestStorage.MORNING_DELIVERY_WORK)) {
            try {
                cancelWork(name)
            } catch (_: Exception) {
                // No WorkManager yet: nothing is scheduled.
            }
        }
        context.getSystemService(android.app.NotificationManager::class.java)?.deleteNotificationChannel(DigestStorage.MORNING_CHANNEL)
        try {
            deleteKeystoreEntry(DigestStorage.KEY_ALIAS)
        } catch (_: Exception) {
            // No keystore entry, or no keystore at all: nothing is left to protect without the file.
        }
    }

    private fun deleteKeystoreAlias(alias: String) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }
}

/** Answers every call with [DigestProblem.NOT_AVAILABLE], touching nothing. */
object OfflineDigestClient : DigestClient {
    override val canSend: Boolean = false

    override suspend fun send(body: String, key: ApiKey): DigestCallResult = DigestCallResult.Failed(DigestProblem.NOT_AVAILABLE)
}
