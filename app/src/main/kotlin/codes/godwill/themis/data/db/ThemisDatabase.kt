package codes.godwill.themis.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The one database. Schema changes always come with a [Migration] in [MIGRATIONS] and a new
 * exported schema in app/schemas, tested by DatabaseMigrationTest. An exported schema is never
 * edited once committed: a change is a new version (the test pins version 1's identity hash). There is deliberately no
 * destructive fallback: a missing migration makes Room refuse to open the database, which is
 * recoverable, instead of wiping the owner's labels, which is not.
 */
@Database(
    version = ThemisDatabase.VERSION,
    exportSchema = true,
    entities = [
        MessageRow::class,
        EventRow::class,
        LedgerEntryRow::class,
        LedgerEntryMessageRow::class,
        LedgerEntryAliasRow::class,
        LedgerEntryIdRow::class,
        TransferRow::class,
        GapRow::class,
        UncountedMessageRow::class,
        ReviewItemRow::class,
        ReviewItemEntryRow::class,
        ReviewItemMessageRow::class,
        StaleDecisionRow::class,
        StaleDecisionKeyRow::class,
        CategoryEditRow::class,
        NoteEditRow::class,
        LabelEditRow::class,
        TransferMarkEditRow::class,
        LinkEditRow::class,
        GapReasonEditRow::class,
        ReviewDismissalEditRow::class,
        MerchantAnswerRow::class,
        PersonAnswerRow::class,
        AnswerHistoryRow::class,
        PromptRow::class,
        PromptTokenRow::class,
        OwnCategoryRow::class,
        MetaRow::class,
        ScanStatusRow::class,
        BalanceAnchorRow::class,
        PaymentLocationRow::class,
        PendingLocationRow::class,
    ],
)
abstract class ThemisDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun ledger(): LedgerDao
    abstract fun edits(): EditDao
    abstract fun status(): StatusDao
    abstract fun memory(): MemoryDao
    abstract fun places(): PlaceDao

    companion object {
        const val VERSION = 7
        const val FILE_NAME = "themis.db"

        /**
         * Version 2 (phase 6): the category memory and the prompt record. Adds five tables and their
         * indexes, exactly as Room exports them in schemas/.../2.json; no table of version 1 changes.
         * Every new table starts empty: the owner has answered nothing yet on a version 1 install.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_merchant` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`counterparty` TEXT NOT NULL, `category` TEXT, `made_at_ms` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_merchant_counterparty` ON `memory_merchant` (`counterparty`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_person` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `person` TEXT NOT NULL, " +
                        "`direction` TEXT NOT NULL, `mode` TEXT NOT NULL, `category` TEXT, `made_at_ms` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_person_person_direction` ON `memory_person` (`person`, `direction`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `memory_answer_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`counterparty` TEXT NOT NULL, `category` TEXT NOT NULL, `made_at_ms` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_answer_history_counterparty` ON `memory_answer_history` (`counterparty`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `prompt_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `tx_key` TEXT NOT NULL, " +
                        "`merchant` TEXT, `person` TEXT, `person_direction` TEXT, `posted` INTEGER NOT NULL, `made_at_ms` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_prompt_history_tx_key` ON `prompt_history` (`tx_key`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `prompt_tokens` (`token` TEXT NOT NULL, `tx_key` TEXT NOT NULL, " +
                        "`notification_id` INTEGER NOT NULL, `made_at_ms` INTEGER NOT NULL, PRIMARY KEY(`token`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_prompt_tokens_tx_key` ON `prompt_tokens` (`tx_key`)")
            }
        }

        /**
         * Version 3: the owner's own categories. Adds one table and its index, exactly as Room
         * exports them in schemas/.../3.json; no table of version 2 changes, so every label, answer
         * and prompt is kept as it was. The table starts empty.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `own_category` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`category_id` TEXT NOT NULL, `name` TEXT, `made_at_ms` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_own_category_category_id` ON `own_category` (`category_id`)")
            }
        }

        /**
         * Version 4: the balances the owner gives for accounts whose texts print none (Absa). Adds
         * one table, exactly as Room exports it in schemas/.../4.json; no table of version 3
         * changes. The table starts empty: no balance has been given on an older install.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `balance_anchor` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`account` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `at_ms` INTEGER NOT NULL)",
                )
            }
        }

        /**
         * Version 5: the balance check. Adds one column to the owner's balances, saying whether the
         * owner confirmed a worked-out figure ("Right") rather than typed one, exactly as Room exports
         * it in schemas/.../5.json. Every older row was typed, so it reads 0; nothing else changes.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `balance_anchor` ADD COLUMN `confirmed` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Version 6: where each payment happened (opt-in). Adds two tables, exactly as Room exports
         * them in schemas/.../6.json; no table of version 5 changes. Both start empty: nothing was
         * located on an older install.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `payment_location` (`message_key` TEXT NOT NULL, `latitude` REAL NOT NULL, " +
                        "`longitude` REAL NOT NULL, `accuracy_m` REAL, `provider` TEXT NOT NULL, `fix_at_ms` INTEGER NOT NULL, " +
                        "`sms_at_ms` INTEGER NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`message_key`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `location_pending` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`heard_at_ms` INTEGER NOT NULL, `latitude` REAL, `longitude` REAL, `accuracy_m` REAL, `provider` TEXT, " +
                        "`fix_at_ms` INTEGER, `source` TEXT)",
                )
            }
        }

        /**
         * Version 7: whether a ledger entry's fee was taken out of the printed amount by the engine
         * (a bank charge inside a transfer) rather than printed beside it. Adds one column to the
         * derived ledger, exactly as Room exports it in schemas/.../7.json. Older rows read 0 until
         * the next scan rebuilds the ledger and fills it; no owner data changes.
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `ledger_entries` ADD COLUMN `fee_inferred` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Every migration, oldest first. The migration test runs each one against its exported schema. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

        fun open(context: Context): ThemisDatabase =
            Room.databaseBuilder(context.applicationContext, ThemisDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
