package codes.godwill.themis.testing

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.AppGraph
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.data.NotifyParts
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.SecretSource
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.data.settings.OwnIdentityStore
import codes.godwill.themis.ingest.TelephonyInbox
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.notify.NotificationSettings
import codes.godwill.themis.notify.PromptScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The application under Robolectric: its graph is whatever the test puts there. */
class TestApp : Application(), GraphOwner {
    var testGraph: AppGraph? = null
    override val graph: AppGraph get() = checkNotNull(testGraph) { "The test did not set a graph." }
}

/** Stands in for the Android Keystore, which Robolectric does not have: AES-GCM with a key held in memory. */
class SoftwareWrapper(private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()) : SecretWrapper {
    override fun wrap(plain: ByteArray): SecretWrapper.Wrapped {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return SecretWrapper.Wrapped(cipher.iv, cipher.doFinal(plain))
    }

    override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped.iv)) }
            .doFinal(wrapped.ciphertext)
}

/** Records every prompt re-check asked for, instead of scheduling WorkManager. */
class RecordingScheduler : PromptScheduler {
    val requests = mutableListOf<Long>()
    override fun checkAt(atMs: Long, nowMs: Long) {
        requests += atMs
    }
}

/** A fixed, settable clock. */
class TestClock(var now: Long = 1_800_000_000_000L) : () -> Long {
    override fun invoke(): Long = now
}

/** Everything a test needs, wired the way the app wires it, with an in-memory database. */
class Harness(
    val context: Context = ApplicationProvider.getApplicationContext(),
    val provider: FakeSmsProvider = Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms"),
    val folder: File = Files.createTempDirectory("themis-test").toFile(),
    val clock: TestClock = TestClock(),
    parsers: List<SenderParser> = Parsers.all(),
    secrets: SecretSource = MessageKeySecretStore(File(folder, "secret"), SoftwareWrapper()),
    val database: ThemisDatabase = inMemoryDatabase(context),
    val identityStore: OwnIdentityStore = identityStore(folder),
    /** Wires the "what was this for?" prompts, with the real poster and a recording scheduler. */
    val notify: Boolean = false,
    /** The owner's "Where you paid" switch, as the graph sees it. */
    placesEnabled: () -> Boolean = { true },
) {
    val scheduler = RecordingScheduler()
    val notificationSettings = NotificationSettings(context.getSharedPreferences("test-notify-${System.nanoTime()}", Context.MODE_PRIVATE))
    val weeklySwitches = mutableListOf<Boolean>()
    val dailySwitches = mutableListOf<Pair<Boolean, Int>>()
    val balanceSwitches = mutableListOf<Boolean>()
    val poster = AndroidPromptPoster(context)

    /** The poster the app is given: [poster], with cancels that can lag (see [LaggingPoster]). */
    val lagging = LaggingPoster(poster)
    val balanceCancels = mutableListOf<codes.godwill.themis.core.Provider>()
    val graph = AppGraph(
        database, TelephonyInbox(context), secrets, identityStore, parsers, clock,
        notify = if (notify) {
            NotifyParts(
                lagging, scheduler, notificationSettings,
                scheduleWeekly = { weeklySwitches += it },
                scheduleDaily = { on, minute -> dailySwitches += on to minute },
                scheduleBalanceCheck = { balanceSwitches += it },
                cancelBalanceCheck = { balanceCancels += it },
            )
        } else {
            null
        },
        placesEnabled = placesEnabled,
    )
    val ingestor get() = graph.ingestor
    val repository get() = graph.repository

    fun withParsers(parsers: List<SenderParser>) =
        Harness(context, provider, folder, clock, parsers, graph.secrets, database, identityStore, notify)

    fun close() {
        // The repository's shared computations first: closing the database under one makes Room's
        // clean-up throw on another thread, into whichever test runs next (RepositoryCloseTest).
        kotlinx.coroutines.runBlocking { graph.repository.close() }
        // Then the database's own threads: work a test did not wait for (a scan WorkManager runs,
        // a receiver's background step) can be opening the database, and Room deadlocks if it is
        // closed at that moment. What is running finishes; what comes later is refused.
        closeDatabase(database)
        folder.deleteRecursively()
    }

    companion object {
        /**
         * Closes a database made by [inMemoryDatabase] once its own threads are done. Room clears
         * a live query's observer on those threads after the reader stops (`first()` on a Flow),
         * and closing first makes that throw into whichever test runs next.
         */
        fun closeDatabase(database: ThemisDatabase) {
            (database.queryExecutor as? java.util.concurrent.ExecutorService)?.let { threads ->
                threads.shutdown()
                check(threads.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS)) { "database work still running" }
            }
            database.close()
        }

        fun inMemoryDatabase(context: Context): ThemisDatabase =
            Room.inMemoryDatabaseBuilder(context, ThemisDatabase::class.java)
                // Its own threads, so that closing can wait for them (see close).
                .setQueryExecutor(java.util.concurrent.Executors.newFixedThreadPool(4) { Thread(it, "test-db").apply { isDaemon = true } })
                .build()

        fun identityStore(folder: File) = OwnIdentityStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + SupervisorJob())) {
                File(folder, "identity-${System.nanoTime()}.preferences_pb")
            },
        )

        fun grantSms(context: Context = ApplicationProvider.getApplicationContext()) =
            shadowOf(context as Application).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)

        fun denySms(context: Context = ApplicationProvider.getApplicationContext()) =
            shadowOf(context as Application).denyPermissions(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)

        fun grantNotifications(context: Context = ApplicationProvider.getApplicationContext()) =
            shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        fun denyNotifications(context: Context = ApplicationProvider.getApplicationContext()) =
            shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * Every row of every table, as text, in a fixed order. Two databases with equal dumps hold the
 * same data. Room's own bookkeeping tables are left out.
 */
fun ThemisDatabase.dump(): Map<String, List<String>> {
    val sqlite = openHelper.readableDatabase
    val tables = sqlite.query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }.filter { it !in setOf("android_metadata", "room_master_table", "sqlite_sequence") }
    return tables.associateWith { table ->
        sqlite.query("SELECT * FROM `$table`").use { c ->
            buildList {
                while (c.moveToNext()) {
                    add((0 until c.columnCount).joinToString("|") { i -> "${c.getColumnName(i)}=${if (c.isNull(i)) "null" else c.getString(i)}" })
                }
            }.sorted()
        }
    }
}


/**
 * The real poster, but with [lag] on a cancel reaches the system only at [flush]: Android's
 * notification service applies posts and cancels asynchronously, so the list of what is on show
 * can trail what the app just did.
 */
class LaggingPoster(private val real: codes.godwill.themis.notify.AndroidPromptPoster) : codes.godwill.themis.notify.PromptPoster by real {
    var lag = false
    private val pending = mutableListOf<Int>()
    val summaryCalls = mutableListOf<Boolean>()

    override fun cancel(ids: Collection<Int>) {
        if (lag) pending += ids else real.cancel(ids)
    }

    fun flush() {
        real.cancel(pending.toList())
        pending.clear()
    }

    override fun postGroupSummary(count: Int) {
        summaryCalls += true
        real.postGroupSummary(count)
    }

    override fun cancelGroupSummary() {
        summaryCalls += false
        real.cancelGroupSummary()
    }
}
