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

    private fun insertMessage(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            "INSERT INTO messages (message_key, sender, received_at_ms, sent_at_ms, first_seen_at_ms, parser_version, outcome, " +
                "template, failure_type, inbox_id) VALUES ('abcdefabcdefabcdefabcdefabcdefab', 'absabank', 1, NULL, 1, 1, 'UNKNOWN', NULL, NULL, 7)",
        )
    }
}
