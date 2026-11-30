package codes.godwill.themis.data

import android.content.Context
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.SecretSource
import codes.godwill.themis.data.settings.OwnIdentityStore
import codes.godwill.themis.ingest.Inbox
import codes.godwill.themis.ingest.Ingestor
import codes.godwill.themis.ingest.TelephonyInbox

/** The Application implements this, so workers and screens reach the one graph of the process. */
interface GraphOwner {
    val graph: AppGraph
}

/**
 * The app's objects, made once per process. Tests build one with an in-memory database, a fake
 * inbox and a software key wrapper; the phone uses [forDevice].
 */
class AppGraph(
    val database: ThemisDatabase,
    val inbox: Inbox,
    val secrets: SecretSource,
    val identityStore: OwnIdentityStore,
    parsers: List<SenderParser> = Parsers.all(),
    clock: () -> Long = System::currentTimeMillis,
) {
    val ingestor = Ingestor(
        db = database,
        inbox = inbox,
        secrets = secrets,
        identity = { identityStore.current() },
        parsers = parsers,
        clock = clock,
    )

    /** What the screens use. */
    val repository = LedgerRepository(database, ingestor, inbox, identityStore, clock)

    companion object {
        fun forDevice(context: Context): AppGraph {
            val app = context.applicationContext
            return AppGraph(
                database = ThemisDatabase.open(app),
                inbox = TelephonyInbox(app),
                secrets = MessageKeySecretStore.forDevice(app),
                identityStore = OwnIdentityStore.forDevice(app),
            )
        }
    }
}
