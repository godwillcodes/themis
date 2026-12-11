package codes.godwill.themis.ingest

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.UncountedReason
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.toEvent
import codes.godwill.themis.data.keys.SecretSource
import codes.godwill.themis.testing.FakeSmsProvider
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.util.Properties
import kotlin.test.assertEquals

/**
 * The owner's real messages through the whole app path: the inbox query, the classifier, the
 * database, the engine and back out of the database. The counts must equal the ones the core
 * LedgerCorpusTest pinned for the same messages ("ledger.engine" in the private notes file).
 *
 * Runs only where the private settings file exists, and only after the core test has pinned its
 * counts. Prints counts only, and every check goes through PrivateCorpus.check, which strips the
 * detail from any failure.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class PrivateCorpusEndToEndTest {

    @Test
    fun `the corpus through Room gives the core module's pinned counts`() {
        val settings = PrivateCorpus.settings()
        assumeTrue("No private settings on this machine.", settings != null)
        settings!!
        val pinned = PrivateCorpus.notesFile(settings).takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use { load(it) } }.stringPropertyNames().any { it.startsWith("pin.ledger.engine.") }
        } ?: false
        assumeTrue("Run :core:test first, so the core counts are pinned.", pinned)

        Harness.grantSms()
        val context = ApplicationProvider.getApplicationContext<TestApp>()
        val provider = Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
        val database = Harness.inMemoryDatabase(context)
        lateinit var own: OwnIdentity
        lateinit var corpusEvents: Set<String>
        PrivateCorpus.check("loading the corpus into the inbox") {
            val messages = PrivateCorpus.load(settings)
            for (m in messages) {
                provider.add(m.sender, m.body, m.receivedAtMs, m.sentAtMs ?: 0L, if (m.direction == Direction.INBOUND) 1 else 2)
            }
            own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
            // The core path, for comparison: the same messages classified directly.
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            corpusEvents = messages.mapNotNull { (classifier.classify(it)?.outcome as? Outcome.Event)?.event?.messageKey?.value }.toSet()
        }

        val ingestor = Ingestor(
            db = database,
            inbox = TelephonyInbox(context),
            secrets = SecretSource { settings.keySecret },
            identity = { own },
            parsers = Parsers.all(),
            clock = { 1_800_000_000_000L },
            // Holds are aged against the latest message, as the core corpus test does.
            asOf = { null },
        )

        lateinit var stored: Ledger
        PrivateCorpus.check("the app scan stores the corpus") {
            assertEquals(ScanResult.Kind.OK, runBlocking { ingestor.scan(ScanTrigger.FIRST_RUN) }.kind)
            assertEquals(0, runBlocking { ingestor.scan(ScanTrigger.APP_OPEN) }.messagesNew)
            stored = runBlocking { database.ledger().load() }
        }

        PrivateCorpus.check("the app path reads the same events as the core path") {
            val events = runBlocking { database.messages().allEvents() }
            assertEquals(corpusEvents, events.map { it.messageKey }.toSet())
            assertEquals(LedgerEngine().build(events.map { it.toEvent() }, own), stored)
        }

        lateinit var counts: Map<String, Int>
        PrivateCorpus.check("counting from the database") {
            val events = runBlocking { database.messages().allEvents() }
            val template = events.associate { it.messageKey to it.template }
            val c = sortedMapOf<String, Int>()
            c["events"] = events.size
            c["entries"] = stored.entries.size
            for (account in listOf(Provider.AIRTEL_MONEY, Provider.ABSA)) for (t in Treatment.values()) {
                c["treatment.${account.name.lowercase()}.${t.name.lowercase()}"] = stored.entries.count { it.account == account && it.treatment == t }
            }
            for (b in MatchBasis.values()) {
                c["transfers.${b.name.lowercase()}.two_sided"] = stored.transfers.count { it.matchedBy == b && !it.oneSided }
                c["transfers.${b.name.lowercase()}.one_sided"] = stored.transfers.count { it.matchedBy == b && it.oneSided }
            }
            c["gaps"] = stored.gaps.size
            // The same gap counts as the core test's, so the two pins compare one to one.
            c["gaps.negative"] = stored.gaps.count { it.difference.minorUnits < 0 }
            c["gaps.positive"] = stored.gaps.count { it.difference.minorUnits > 0 }
            val entryByKey = stored.entries.associateBy { it.key }
            stored.gaps.groupingBy { g ->
                "gaps.between.${entryByKey.getValue(g.after).kind.name.lowercase()}.${entryByKey.getValue(g.before).kind.name.lowercase()}"
            }.eachCount().forEach { (k, v) -> c[k] = v }
            c["gaps.same_minute"] = stored.gaps.count { g ->
                entryByKey.getValue(g.after).occurredAtMs / 60_000 == entryByKey.getValue(g.before).occurredAtMs / 60_000
            }
            for (r in UncountedReason.values()) c["uncounted.${r.name.lowercase()}"] = stored.orphanEvidence.count { it.reason == r }
            for (r in ReviewReason.values()) c["review.${r.name.lowercase()}"] = stored.review.count { it.reason == r }
            stored.entries.filter { it.messageKeys.size > 1 }
                .groupingBy { e -> "merge." + e.messageKeys.map { template.getValue(it.value) }.sorted().joinToString("__") }
                .eachCount().forEach { (k, v) -> c[k] = v }
            val unknown = runBlocking { database.messages().unknown().first() }.size
            println("app corpus: events=${c["events"]} entries=${c["entries"]} unknownStored=$unknown")
            counts = c
        }
        // Compares with the core test's pinned counts; never records, since they exist (checked above).
        PrivateCorpus.pin(settings, "ledger.engine", counts)
        Harness.closeDatabase(database)
    }
}
