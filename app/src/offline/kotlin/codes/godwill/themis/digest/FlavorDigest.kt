package codes.godwill.themis.digest

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.KeyStore

/**
 * The offline build's digest: none. Nothing is shown and nothing can be sent. This build has no
 * HTTP client and no network library; the barrier is the missing INTERNET permission, enforced
 * by the merged-manifest check (verifyOffline<Type>MergedManifest). Its release DEX is also
 * checked to reference no network type and to call no network method from the app's own classes
 * (verifyOfflineReleaseDex).
 *
 * Both builds share one application ID, so a phone can go from connected back to offline. On the
 * first call this deletes, once, everything the connected build may have left: the encrypted API
 * key, its keystore key, the last digest and the model choice ([OfflineDigestCleanup]).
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
}

/** Removes the connected build's digest data. Touches only the phone's own storage and keystore. */
object OfflineDigestCleanup {
    fun run(context: Context, deleteKeystoreEntry: (String) -> Unit = ::deleteKeystoreAlias) {
        val noBackup = context.noBackupFilesDir
        for (name in listOf(DigestStorage.KEY_FILE, DigestStorage.DIGEST_FILE)) {
            File(noBackup, name).delete()
            File(noBackup, name + DigestStorage.TEMP_SUFFIX).delete()
        }
        context.deleteSharedPreferences(DigestStorage.PREFERENCES)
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
