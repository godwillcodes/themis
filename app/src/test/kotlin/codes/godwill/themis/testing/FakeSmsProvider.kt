package codes.godwill.themis.testing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.CursorWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri

/**
 * Stands in for the phone's SMS provider (authority "sms") with a real SQLite table, so the
 * app's own selection, arguments and projection run as SQL exactly as on the phone.
 * Holds synthetic messages only.
 */
class FakeSmsProvider : ContentProvider() {

    private lateinit var db: SQLiteDatabase

    /** Every query the app made: projection and selection, never results. */
    val queries = mutableListOf<Pair<List<String>?, String?>>()

    /** Thrown by the next query. */
    var failOnQuery: (() -> RuntimeException)? = null

    /** Thrown by the cursor after this many rows have been read, as a permission revoked mid-read would. */
    var failAfterRows: Pair<Int, () -> RuntimeException>? = null

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL(
            "CREATE TABLE sms (_id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER, address TEXT, " +
                "date INTEGER, date_sent INTEGER, body TEXT, type INTEGER, read INTEGER DEFAULT 0)",
        )
        return true
    }

    fun add(address: String?, body: String?, dateMs: Long, dateSentMs: Long = 0, type: Int = 1): Long =
        db.insert("sms", null, ContentValues().apply {
            put("address", address)
            put("body", body)
            put("date", dateMs)
            put("date_sent", dateSentMs)
            put("type", type)
            put("thread_id", 1)
        })

    fun remove(id: Long) {
        db.delete("sms", "_id = ?", arrayOf(id.toString()))
    }

    fun clear() {
        db.delete("sms", null, null)
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        queries += projection?.toList() to selection
        failOnQuery?.let { failOnQuery = null; throw it() }
        val box = when (uri.pathSegments.firstOrNull()) {
            "inbox" -> "type = 1"
            null -> null
            else -> throw IllegalArgumentException("unsupported uri")
        }
        val where = listOfNotNull(box, selection?.let { "($it)" }).joinToString(" AND ").ifEmpty { null }
        val cursor = db.query("sms", projection, where, selectionArgs, null, null, sortOrder)
        val failure = failAfterRows ?: return cursor
        failAfterRows = null
        return object : CursorWrapper(cursor) {
            var read = 0
            override fun moveToNext(): Boolean {
                if (read++ >= failure.first) throw failure.second()
                return super.moveToNext()
            }
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException()
}
