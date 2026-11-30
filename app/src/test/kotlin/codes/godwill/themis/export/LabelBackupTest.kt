package codes.godwill.themis.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.data.db.load
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.testing.dump
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The passphrase-protected label file: round trip (with the same message-key secret, and after a
 * reinstall made a new one), refusal without partial writes, and what it never holds.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class LabelBackupTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)
    private val passphrase = "correct horse battery staple"

    private val bodies = listOf(
        airtelPay(11, "EXAMPLE SHOP", 450, 2000, day = 1),
        airtelPay(12, "EXAMPLE TRADERS", 300, 1700, day = 2),
        airtelSend(3, 500, 1200, day = 3),
        absaCard(merchant = "EXAMPLE CAFE Nairobi KE"),
    )

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        bodies.forEachIndexed { i, body -> h.provider.add(if (body.startsWith("Dear")) "AbsaBank" else "AirtelMoney", body, t0 + i * 86_400_000L) }
        scan(h)
    }

    @After
    fun tearDown() = h.close()

    private fun scan(on: Harness) = runBlocking { on.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }
    private fun key(on: Harness, name: String?): TransactionKey =
        runBlocking { on.database.ledger().load() }.entries.first { it.counterpartyName == name }.key

    /** Labels of every kind: a merchant answer, a person answer, an entry category, a note, a label, a transfer mark. */
    private fun label() = runBlocking {
        val r = h.repository
        r.answerCategory(key(h, "EXAMPLE SHOP"), CategoryTree.of("food.groceries"), null, "for the week")
        r.answerCategory(key(h, "JANE EXAMPLE"), CategoryTree.of("home.rent"), PersonMode.ALWAYS_THIS, null)
        r.setCategory(key(h, "EXAMPLE TRADERS"), "shopping.clothes")
        r.addLabel(key(h, "EXAMPLE TRADERS"), "work")
        // An Absa alert carries no provider id, so its key is made from the message-key secret ("msg:").
        val card = absaKey(h)
        r.setNote(card, "card at the cafe")
        r.markAsTransfer(card, true)
    }

    private fun absaKey(on: Harness): TransactionKey =
        runBlocking { on.database.ledger().load() }.entries.first { it.account == codes.godwill.themis.core.Provider.ABSA }.key

    /** A fresh install of the app: an empty database and a new message-key secret, over the same inbox. */
    private fun reinstallWithNewSecret(): Harness = Harness(context = h.context, provider = h.provider, clock = h.clock)

    private fun export(on: Harness = h, pass: String = passphrase): ByteArray =
        ByteArrayOutputStream().also { runBlocking { on.repository.exportLabels(it, pass.toCharArray()) } }.toByteArray()

    private fun import(on: Harness, bytes: ByteArray, pass: String = passphrase): ImportResult =
        runBlocking { on.repository.importLabels(ByteArrayInputStream(bytes), pass.toCharArray()) }

    private fun state(on: Harness): Pair<Map<TransactionKey, CategoryId?>, List<String>> = runBlocking {
        val categories = on.repository.monthCategories(february).first()
        val edits = on.repository.entriesForMonth(february).first().map { "${it.entry.key.value}|${it.edits.note}|${it.edits.labels}|${it.edits.markedAsTransfer}|${it.entry.treatment}" }
        categories to edits.sorted()
    }

    /** A fresh install with the same message-key secret: an empty database, the same inbox, the same keys. */
    private fun reinstall(): Harness = Harness(context = h.context, provider = h.provider, clock = h.clock, secrets = h.graph.secrets)

    @Test
    fun `export, reinstall, rescan and import restores every label`() {
        label()
        val before = state(h)
        val file = export()
        val fresh = reinstall()
        try {
            scan(fresh)
            assertTrue(state(fresh) != before, "a fresh install starts without labels")
            val result = assertIs<ImportResult.Imported>(import(fresh, file))
            assertTrue(result.added > 0)
            assertEquals(before, state(fresh))
            assertEquals(runBlocking { h.graph.categories.currentMemory() }, runBlocking { fresh.graph.categories.currentMemory() })
            // Importing again adds nothing.
            assertEquals(ImportResult.Imported(0, result.added), import(fresh, file))
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `a wrong passphrase fails and writes nothing`() {
        label()
        val file = export()
        val fresh = reinstall()
        try {
            scan(fresh)
            val before = fresh.database.dump().filterKeys { it != "scan_status" }
            assertEquals(ImportResult.WrongPassphraseOrDamaged, import(fresh, file, "not the passphrase"))
            assertEquals(before, fresh.database.dump().filterKeys { it != "scan_status" })
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `a changed byte anywhere fails and writes nothing`() {
        label()
        val file = export()
        val fresh = reinstall()
        try {
            scan(fresh)
            val before = fresh.database.dump()
            // In the ciphertext, in the tag, in the salt and in the iteration count.
            for (at in listOf(file.size / 2, file.size - 1, 20, 13)) {
                val tampered = file.copyOf().also { it[at] = (it[at].toInt() xor 0x01).toByte() }
                assertEquals(ImportResult.WrongPassphraseOrDamaged, import(fresh, tampered), "byte $at")
            }
            assertEquals(ImportResult.NotALabelFile, import(fresh, "hello".toByteArray()))
            assertEquals(ImportResult.WrongPassphraseOrDamaged, import(fresh, file.copyOf(file.size - 3)))
            assertEquals(before, fresh.database.dump())
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `the file holds no message text, and the key secret only inside the encryption`() {
        label()
        val file = export()
        val opened = assertIs<LabelBackup.Opened.Payload>(LabelBackup.open(file, passphrase.toCharArray()))
        val text = opened.text
        val secret = h.graph.secrets.secret()
        val hex = secret.joinToString("") { "%02x".format(it) }
        val secretForms = listOf(
            hex,
            hex.uppercase(),
            Base64.getEncoder().encodeToString(secret),
            Base64.getUrlEncoder().withoutPadding().encodeToString(secret),
        )
        // In the encrypted payload, so a reinstall can take it back; never readable in the file.
        assertTrue(text.contains("\"${LabelBackup.Rows.SECRET_FIELD}\":\"$hex\""), "the secret is in the payload")
        val raw = String(file, Charsets.ISO_8859_1)
        for (form in secretForms) assertTrue(!raw.contains(form), "no key secret readable in the file")
        assertTrue(!java.util.Collections.indexOfSubList(file.toList(), secret.toList()).let { it >= 0 }, "no raw secret bytes in the file")
        for (body in bodies) {
            assertTrue(!text.contains(body), "no message text")
            // Nor recognisable pieces of it: amounts, balances, the account ending, provider IDs.
            listOf("Ksh", "KES", "XX0000", "Bal", "MPESA", "0700000001").forEach { assertTrue(!text.contains(it), it) }
        }
        assertTrue(text.contains("\"edit_category\"") && text.contains("\"memory_merchant\"") && text.contains("\"memory_person\""))
        // The note the owner wrote is a label, and is kept.
        assertTrue(text.contains("for the week"))
        // Nothing readable outside the encryption.
        assertTrue(!raw.contains("edit_category"))
    }

    @Test
    fun `a reinstall with a new secret, a first scan and an import restores every label, msg keys included`() {
        label()
        val before = state(h)
        val beforeKeys = before.first.keys.map { it.value }
        assertTrue(beforeKeys.any { it.startsWith("msg:") }, "the Absa entry is keyed by its message")
        val file = export()
        val fresh = reinstallWithNewSecret()
        try {
            scan(fresh)
            assertTrue(absaKey(fresh) != absaKey(h), "a new secret gives the Absa alert a new key")
            val result = assertIs<ImportResult.Imported>(import(fresh, file))
            assertTrue(result.keyRestored)
            assertTrue(fresh.graph.secrets.secret().contentEquals(h.graph.secrets.secret()), "the backup's secret is this install's now")
            assertEquals(before, state(fresh))
            assertEquals(absaKey(h), absaKey(fresh))
            assertEquals(runBlocking { h.graph.categories.currentMemory() }, runBlocking { fresh.graph.categories.currentMemory() })
            // Every message was read again under the restored secret, once each.
            assertEquals(runBlocking { h.database.messages().allKeys() }.toSet(), runBlocking { fresh.database.messages().allKeys() }.toSet())
            // A later scan agrees with the restored secret and adds nothing.
            assertEquals(0, scan(fresh).messagesNew)
            // Importing again adds nothing.
            assertEquals(ImportResult.Imported(0, result.added), import(fresh, file))
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `an import before the first scan takes the secret, and the first scan then matches every label`() {
        label()
        val before = state(h)
        val file = export()
        val fresh = reinstallWithNewSecret()
        try {
            assertTrue(assertIs<ImportResult.Imported>(import(fresh, file)).keyRestored)
            scan(fresh)
            assertEquals(before, state(fresh))
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `an install with labels of its own under another secret refuses the file and writes nothing`() {
        label()
        val file = export()
        val fresh = reinstallWithNewSecret()
        try {
            scan(fresh)
            runBlocking { fresh.repository.setCategory(key(fresh, "EXAMPLE TRADERS"), "food.groceries") }
            val before = fresh.database.dump()
            val secret = fresh.graph.secrets.secret()
            assertEquals(ImportResult.DifferentInstall, import(fresh, file))
            assertEquals(before, fresh.database.dump())
            assertTrue(fresh.graph.secrets.secret().contentEquals(secret), "the install keeps its own secret")
            // Its own scans still work.
            scan(fresh)
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `an install whose stored messages are no longer all on the phone refuses the file`() {
        label()
        val file = export()
        val fresh = reinstallWithNewSecret()
        try {
            scan(fresh)
            // A message the first scan stored has since been deleted from the phone: clearing would lose it.
            h.provider.clear()
            val before = fresh.database.dump()
            assertEquals(ImportResult.DifferentInstall, import(fresh, file))
            assertEquals(before, fresh.database.dump())
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `the key is stretched with 600,000 PBKDF2 rounds and a fresh salt each time`() {
        val a = export()
        val b = export()
        val rounds = java.nio.ByteBuffer.wrap(a, 10, 4).int
        assertEquals(600_000, rounds)
        assertTrue(!a.copyOfRange(14, 30).contentEquals(b.copyOfRange(14, 30)), "salt differs")
        assertEquals("THEMISLB", String(a, 0, 8, Charsets.US_ASCII))
    }

    // ---- Review findings ----------------------------------------------------------------------------

    private val minute = 60_000L

    @Test
    fun `restoring an older backup keeps the answers made here since`() {
        val shop = key(h, "EXAMPLE SHOP")
        runBlocking { h.repository.answerCategory(shop, CategoryTree.of("food.groceries"), null, null) }
        val b1 = export()
        h.clock.now += 60 * minute
        runBlocking { h.repository.answerCategory(shop, CategoryTree.OTHER, null, null) }
        val b2 = export()
        // A new install restores b1, labels the shop afresh later, then restores b2 from the old phone.
        val fresh = reinstallWithNewSecret()
        try {
            assertTrue(assertIs<ImportResult.Imported>(import(fresh, b1)).keyRestored)
            scan(fresh)
            h.clock.now += 60 * minute
            runBlocking { fresh.repository.answerCategory(key(fresh, "EXAMPLE SHOP"), CategoryTree.of("shopping.clothes"), null, null) }
            val result = assertIs<ImportResult.Imported>(import(fresh, b2))
            assertTrue(result.alreadyPresent > 0, "b2's older answer for the shop is not taken")
            assertEquals(CategoryTree.of("shopping.clothes"), runBlocking { fresh.repository.categoryFor(key(fresh, "EXAMPLE SHOP")).first() }.category)
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `restoring into the same install never overrides a newer edit of any kind`() {
        val traders = key(h, "EXAMPLE TRADERS")
        val person = key(h, "JANE EXAMPLE")
        runBlocking {
            h.repository.setCategory(traders, "shopping.clothes")
            h.repository.setNote(traders, "old note")
            h.repository.answerCategory(person, CategoryTree.of("home.rent"), PersonMode.ALWAYS_THIS, null)
        }
        val file = export()
        h.clock.now += 60 * minute
        runBlocking {
            h.repository.setCategory(traders, "food.groceries")
            h.repository.setNote(traders, "new note")
            h.repository.answerCategory(person, CategoryTree.of("people.family"), PersonMode.ALWAYS_THIS, null)
        }
        val before = state(h)
        assertIs<ImportResult.Imported>(import(h, file))
        assertEquals(before, state(h))
        assertEquals("new note", runBlocking { h.repository.entry(traders).first() }!!.edits.note)
        assertEquals(CategoryTree.of("people.family"), runBlocking { h.repository.categoryFor(person).first() }.category)
    }

    @Test
    fun `the payload holds the person ids the keys are made of, never amounts`() {
        label()
        val text = assertIs<LabelBackup.Opened.Payload>(LabelBackup.open(export(), passphrase.toCharArray())).text
        // The person's id is their name and number: the backup holds it, as its KDoc says.
        assertTrue(text.contains("\"p:"), "person ids")
        assertTrue(text.contains("\"m:"), "merchant ids")
        assertTrue(!text.contains("\"amount") && !text.contains("balance"))
    }

    /** A file sealed by this app's own code around [json], with [rounds] in its header. */
    private fun sealed(json: String, rounds: Int = LabelBackup.ITERATIONS): ByteArray =
        LabelBackup.seal(json.toByteArray(), passphrase.toCharArray(), rounds, java.security.SecureRandom())

    @Test
    fun `a header asking for more than 2,000,000 rounds is not read`() {
        val file = export()
        java.nio.ByteBuffer.wrap(file, 10, 4).putInt(3_000_000)
        assertEquals(ImportResult.NotALabelFile, import(h, file))
        java.nio.ByteBuffer.wrap(file, 10, 4).putInt(LabelBackup.MIN_ITERATIONS - 1)
        assertEquals(ImportResult.NotALabelFile, import(h, file))
        assertEquals(600_000, LabelBackup.MIN_ITERATIONS)
        assertEquals(2_000_000, LabelBackup.MAX_ITERATIONS)
    }

    @Test
    fun `a payload from a newer version is refused as newer, and a malformed one as not a label file`() {
        assertEquals(ImportResult.NewerVersion, import(h, sealed("""{"format":"themis-labels","version":${LabelBackup.Rows.PAYLOAD_VERSION + 1}}""")))
        val person = """{"person":"p:jane example|","direction":"SIDEWAYS","mode":"ALWAYS_THIS","category":"home.rent","at":1}"""
        val before = h.database.dump()
        assertEquals(ImportResult.NotALabelFile, import(h, sealed("""{"format":"themis-labels","version":1,"memory_person":[$person]}""")))
        assertEquals(before, h.database.dump())
        val good = person.replace("SIDEWAYS", "IN")
        assertIs<ImportResult.Imported>(import(h, sealed("""{"format":"themis-labels","version":1,"memory_person":[$good]}""")))
    }

    @Test
    fun `a merchant answer alone is the owner's own data, so another secret is refused`() {
        val fresh = reinstallWithNewSecret()
        try {
            scan(fresh)
            val file = export()
            // Only a merchant answer (and its history row): no entry edit at all.
            runBlocking { fresh.repository.answerCategory(key(fresh, "EXAMPLE SHOP"), CategoryTree.of("food.groceries"), null, null) }
            assertTrue(runBlocking { fresh.database.edits().allCategories() }.isEmpty())
            assertEquals(ImportResult.DifferentInstall, import(fresh, file))
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `after adopting a backup's secret the messages read again are history, not prompts`() {
        Harness.grantNotifications()
        val file = export()
        // One payment at 13:05 on 10 February; the fresh install first scans two hours later.
        h.provider.clear()
        h.provider.add("AirtelMoney", airtelPay(31, "EXAMPLE KIOSK", 120, 900, day = 10), t0)
        h.clock.now = Fixtures.at(2026, 2, 10, 15, 5)
        val fresh = Harness(context = h.context, provider = h.provider, clock = h.clock, notify = true)
        try {
            scan(fresh)
            assertEquals(0, runBlocking { fresh.graph.prompts!!.check() }.posted, "older than the hour of slack: history")
            // Two hours later the backup is restored: the payment is stored again, under the backup's secret.
            h.clock.now += 2 * 60 * minute
            assertTrue(assertIs<ImportResult.Imported>(import(fresh, file)).keyRestored)
            h.clock.now += 11 * minute
            assertEquals(0, runBlocking { fresh.graph.prompts!!.check() }.posted, "read again is not news")
            assertEquals(Fixtures.at(2026, 2, 10, 17, 5), runBlocking { fresh.graph.categories.recordedBaseline() }, "a new baseline")
        } finally {
            fresh.close()
        }
    }
}
