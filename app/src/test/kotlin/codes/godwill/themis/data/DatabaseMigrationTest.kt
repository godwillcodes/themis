package codes.godwill.themis.data

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import codes.godwill.themis.data.db.ThemisDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals

/**
 * The harness every schema change must pass. Each exported schema version is created as Room
 * exported it, filled with a row, migrated with the app's own migrations to the current version
 * and validated, so a change without a migration (or with a lossy one) fails here, not on the phone.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ThemisDatabase::class.java)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"

    @Test
    fun `every schema version from 1 to the current one is exported and committed`() {
        val folder = File("schemas/${ThemisDatabase::class.java.name}")
        val versions = folder.listFiles().orEmpty().map { it.name.removeSuffix(".json").toInt() }.toSet()
        assertEquals((1..ThemisDatabase.VERSION).toSet(), versions)
    }

    @Test
    fun `every older version migrates to the current one and keeps its messages`() {
        for (version in 1 until ThemisDatabase.VERSION) {
            context.deleteDatabase(name)
            helper.createDatabase(name, version).use { db -> insertMessage(db) }
            helper.runMigrationsAndValidate(name, ThemisDatabase.VERSION, true, *ThemisDatabase.MIGRATIONS).use { db ->
                db.query("SELECT COUNT(*) FROM messages").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            }
        }
    }

    @Test
    fun `the current exported schema is the one the app opens`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, ThemisDatabase.VERSION).use { db -> insertMessage(db) }
        // Room checks the schema's identity hash on open and refuses a mismatch.
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            assertEquals(1, runBlocking { db.messages().count() })
        } finally {
            db.close()
        }
    }

    @Test
    fun `an exported schema is never edited in place`() {
        // Version 1 as committed in phase 5. A change to its tables is a new version with a migration.
        val v1 = File("schemas/${ThemisDatabase::class.java.name}/1.json").readText()
        val hash = Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(v1)!!.groupValues[1]
        assertEquals("837834cadd38b233ab6bbc879f0ac01c", hash)
    }

    @Test
    fun `version 1 migrates to 2 with every memory and prompt table, empty and writable`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 1).use { db -> insertMessage(db) }
        helper.runMigrationsAndValidate(name, 2, true, ThemisDatabase.MIGRATION_1_2).use { db ->
            for (table in listOf("memory_merchant", "memory_person", "memory_answer_history", "prompt_history", "prompt_tokens")) {
                db.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0), table) }
            }
            db.execSQL("INSERT INTO memory_merchant (counterparty, category, made_at_ms) VALUES ('m:example shop', 'food.groceries', 1)")
            db.execSQL("INSERT INTO prompt_tokens (token, tx_key, notification_id, made_at_ms) VALUES ('${"a".repeat(32)}', 'msg:x', 1, 1)")
            db.query("SELECT COUNT(*) FROM messages").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
        // The app opens the migrated file with its own schema.
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            assertEquals(1, runBlocking { db.memory().allMerchants() }.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 2 migrates to 3 with the own-category table, and every label and answer is kept`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 2).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO edit_category (tx_key, category, made_at_ms) VALUES ('msg:x', 'food.groceries', 1)")
            db.execSQL("INSERT INTO memory_merchant (counterparty, category, made_at_ms) VALUES ('m:example shop', 'home.electricity', 2)")
            db.execSQL("INSERT INTO memory_person (person, direction, mode, category, made_at_ms) VALUES ('p:jane example|700000001', 'OUT', 'ALWAYS_THIS', 'people.family', 3)")
            db.execSQL("INSERT INTO memory_answer_history (counterparty, category, made_at_ms) VALUES ('m:example shop', 'home.electricity', 2)")
        }
        helper.runMigrationsAndValidate(name, 3, true, ThemisDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT COUNT(*) FROM own_category").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
            db.execSQL("INSERT INTO own_category (category_id, name, made_at_ms) VALUES ('own_aaaaaaaaaa', 'Synthetic', 4)")
            for (table in listOf("messages", "edit_category", "memory_merchant", "memory_person", "memory_answer_history")) {
                db.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0), table) }
            }
        }
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            val edits = runBlocking { db.edits().allCategories() }
            assertEquals(listOf("msg:x" to "food.groceries"), edits.map { it.txKey to it.category })
            assertEquals(listOf("home.electricity"), runBlocking { db.memory().allMerchants() }.map { it.category })
            assertEquals(listOf("people.family"), runBlocking { db.memory().allPeople() }.map { it.category })
            assertEquals(listOf("own_aaaaaaaaaa"), runBlocking { db.memory().allOwnCategories() }.map { it.categoryId })
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 3 migrates to 4 with the owner's balances table, and every label and own category is kept`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 3).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO edit_category (tx_key, category, made_at_ms) VALUES ('msg:x', 'food.groceries', 1)")
            db.execSQL("INSERT INTO own_category (category_id, name, made_at_ms) VALUES ('own_aaaaaaaaaa', 'Synthetic', 4)")
        }
        helper.runMigrationsAndValidate(name, 4, true, ThemisDatabase.MIGRATION_3_4).use { db ->
            db.query("SELECT COUNT(*) FROM balance_anchor").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
            db.execSQL("INSERT INTO balance_anchor (account, amount_minor, currency, at_ms) VALUES ('ABSA', -120000, 'KES', 5)")
            for (table in listOf("messages", "edit_category", "own_category")) {
                db.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0), table) }
            }
        }
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            assertEquals(listOf("msg:x" to "food.groceries"), runBlocking { db.edits().allCategories() }.map { it.txKey to it.category })
            assertEquals(listOf("own_aaaaaaaaaa"), runBlocking { db.memory().allOwnCategories() }.map { it.categoryId })
            val anchors = runBlocking { db.edits().allBalanceAnchors() }
            assertEquals(listOf(Triple("ABSA", -120000L, 5L)), anchors.map { Triple(it.account, it.amountMinor, it.atMs) })
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 4 migrates to 5 and every balance the owner typed stays typed`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 4).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO balance_anchor (account, amount_minor, currency, at_ms) VALUES ('ABSA', 1234000, 'KES', 5)")
        }
        helper.runMigrationsAndValidate(name, 5, true, ThemisDatabase.MIGRATION_4_5).use { db ->
            db.query("SELECT confirmed FROM balance_anchor").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
            db.execSQL("INSERT INTO balance_anchor (account, amount_minor, currency, at_ms, confirmed) VALUES ('ABSA', 1300000, 'KES', 9, 1)")
            db.query("SELECT COUNT(*) FROM messages").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            val anchors = runBlocking { db.edits().allBalanceAnchors() }
            assertEquals(listOf(Triple(1234000L, 5L, false), Triple(1300000L, 9L, true)), anchors.map { Triple(it.amountMinor, it.atMs, it.confirmed) })
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 4 migrates to 5 then 6 with the place tables, empty, and every label and balance is kept`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 4).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO edit_category (tx_key, category, made_at_ms) VALUES ('msg:x', 'food.groceries', 1)")
            db.execSQL("INSERT INTO balance_anchor (account, amount_minor, currency, at_ms) VALUES ('ABSA', 120000, 'KES', 5)")
        }
        helper.runMigrationsAndValidate(name, 5, true, ThemisDatabase.MIGRATION_4_5).close()
        helper.runMigrationsAndValidate(name, 6, true, ThemisDatabase.MIGRATION_5_6).use { db -> assertPlacesEmptyAndKept(db) }
        assertOpensAndKeeps()
    }

    @Test
    fun `version 4 migrates straight to 6 in one open`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 4).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO edit_category (tx_key, category, made_at_ms) VALUES ('msg:x', 'food.groceries', 1)")
            db.execSQL("INSERT INTO balance_anchor (account, amount_minor, currency, at_ms) VALUES ('ABSA', 120000, 'KES', 5)")
        }
        helper.runMigrationsAndValidate(name, 6, true, ThemisDatabase.MIGRATION_4_5, ThemisDatabase.MIGRATION_5_6).use { db ->
            assertPlacesEmptyAndKept(db)
            db.query("SELECT confirmed FROM balance_anchor").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        }
        assertOpensAndKeeps()
    }

    @Test
    fun `version 6 migrates to 7, every stored fee reads as printed until the next build, and every label is kept`() {
        context.deleteDatabase(name)
        helper.createDatabase(name, 6).use { db ->
            insertMessage(db)
            db.execSQL("INSERT INTO edit_category (tx_key, category, made_at_ms) VALUES ('msg:x', 'food.groceries', 1)")
            db.execSQL(
                "INSERT INTO ledger_entries (tx_key, position, account, kind, status, treatment, amount_minor, amount_currency, fee_minor, fee_currency, " +
                    "occurred_at_ms, time_is_approximate, refund_link_confirmed) VALUES ('msg:x', 0, 'AIRTEL_MONEY', 'PAYMENT', 'COMPLETED', 'TRANSFER', " +
                    "500000, 'KES', 40000, 'KES', 1, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(name, 7, true, ThemisDatabase.MIGRATION_6_7).use { db ->
            db.query("SELECT fee_inferred FROM ledger_entries").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
            db.query("SELECT COUNT(*) FROM messages").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            assertEquals(listOf("msg:x" to "food.groceries"), runBlocking { db.edits().allCategories() }.map { it.txKey to it.category })
            assertEquals(listOf(false), runBlocking { db.ledger().allEntries() }.map { it.entry.feeInferred })
        } finally {
            db.close()
        }
    }

    private fun assertPlacesEmptyAndKept(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        for (table in listOf("payment_location", "location_pending")) {
            db.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0), table) }
        }
        for (table in listOf("messages", "edit_category", "balance_anchor")) {
            db.query("SELECT COUNT(*) FROM `$table`").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0), table) }
        }
    }

    private fun assertOpensAndKeeps() {
        val db = Room.databaseBuilder(context, ThemisDatabase::class.java, name).addMigrations(*ThemisDatabase.MIGRATIONS).build()
        try {
            assertEquals(listOf("msg:x" to "food.groceries"), runBlocking { db.edits().allCategories() }.map { it.txKey to it.category })
            assertEquals(listOf(false), runBlocking { db.edits().allBalanceAnchors() }.map { it.confirmed })
            // The new tables are the app's own: a place and a waiting fix can be written and read back.
            runBlocking {
                db.places().insertPlaces(
                    listOf(codes.godwill.themis.data.db.PaymentLocationRow("abcdefabcdefabcdefabcdefabcdefab", -1.0, 36.0, 5f, "gps", 2, 1, "FRESH")),
                )
                db.places().insertPending(codes.godwill.themis.data.db.PendingLocationRow(heardAtMs = 3))
            }
            assertEquals(1, runBlocking { db.places().allPlaces() }.size)
            assertEquals(1, runBlocking { db.places().pending() }.size)
        } finally {
            db.close()
        }
    }

    private fun insertMessage(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO messages (message_key, sender, received_at_ms, sent_at_ms, first_seen_at_ms, parser_version, outcome, " +
                "template, failure_type, inbox_id) VALUES ('abcdefabcdefabcdefabcdefabcdefab', 'absabank', 1, NULL, 1, 1, 'UNKNOWN', NULL, NULL, 7)",
        )
    }
}
