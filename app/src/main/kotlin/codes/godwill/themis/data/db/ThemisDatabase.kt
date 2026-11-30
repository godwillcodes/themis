package codes.godwill.themis.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * The one database. Schema changes always come with a [Migration] in [MIGRATIONS] and a new
 * exported schema in app/schemas, tested by DatabaseMigrationTest. There is deliberately no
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
        MetaRow::class,
        ScanStatusRow::class,
    ],
)
abstract class ThemisDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun ledger(): LedgerDao
    abstract fun edits(): EditDao
    abstract fun status(): StatusDao

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "themis.db"

        /** Every migration, oldest first. The migration test runs each one against its exported schema. */
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun open(context: Context): ThemisDatabase =
            Room.databaseBuilder(context.applicationContext, ThemisDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
