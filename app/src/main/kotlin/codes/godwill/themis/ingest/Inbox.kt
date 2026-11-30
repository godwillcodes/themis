package codes.godwill.themis.ingest

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.Telephony
import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.RawMessage

/** One row of the phone's SMS inbox, with only the columns Themis reads. */
class InboxRow(val id: Long, val address: String, val dateMs: Long, val dateSentMs: Long, val body: String) {

    /**
     * The message exactly as stored. Nothing is trimmed or normalised: the message key is a hash
     * of the exact text, so any change here would give old messages new keys.
     */
    fun toRawMessage(): RawMessage = RawMessage(
        sender = address,
        receivedAtMs = dateMs,
        sentAtMs = dateSentMs.takeIf { it > 0 },
        direction = Direction.INBOUND,
        body = body,
    )

    override fun toString(): String = "InboxRow(id=$id, hidden)"
}

sealed interface InboxRead {
    class Rows(val rows: List<InboxRow>) : InboxRead
    /** READ_SMS is not granted, or was revoked while reading. */
    data object NoPermission : InboxRead
    /** The provider failed. Carries the error's class name only. */
    data class Failed(val errorType: String) : InboxRead
}

/** The phone's SMS inbox. The one way message text enters the app. */
interface Inbox {
    /** Every inbound message from [senders] (normalised names). Nothing else is loaded. */
    fun readAllowed(senders: Set<String>): InboxRead

    /** One inbound message from [senders] by its row id, for reading its text live. */
    fun readById(senders: Set<String>, id: Long): InboxRead

    /** Inbound messages from [senders] stored at [dateMs], for when a row id has changed. */
    fun readByDate(senders: Set<String>, dateMs: Long): InboxRead
}

/**
 * Reads [Telephony.Sms.Inbox] through the content resolver. The sender filter is applied in the
 * provider's own SQL, so no other conversation is ever loaded into the app, and only five
 * columns are projected. Errors never escape: a revoked permission and a provider failure each
 * come back as a value.
 */
class TelephonyInbox(private val context: Context, private val resolver: ContentResolver = context.contentResolver) : Inbox {

    override fun readAllowed(senders: Set<String>): InboxRead = query(senders, null, emptyList())

    override fun readById(senders: Set<String>, id: Long): InboxRead =
        query(senders, "${Telephony.Sms._ID} = ?", listOf(id.toString()))

    override fun readByDate(senders: Set<String>, dateMs: Long): InboxRead =
        query(senders, "${Telephony.Sms.DATE} = ?", listOf(dateMs.toString()))

    private fun query(senders: Set<String>, extra: String?, extraArgs: List<String>): InboxRead {
        if (senders.isEmpty()) return InboxRead.Rows(emptyList())
        if (context.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return InboxRead.NoPermission
        }
        val sorted = senders.sorted()
        val selection = buildString {
            append("lower(trim(${Telephony.Sms.ADDRESS}, $TRIMMED)) IN (")
            append(sorted.joinToString(",") { "?" })
            append(") AND ${Telephony.Sms.TYPE} = ?")
            if (extra != null) append(" AND ").append(extra)
        }
        val args = (sorted + Telephony.Sms.MESSAGE_TYPE_INBOX.toString() + extraArgs).toTypedArray()
        return try {
            val cursor = resolver.query(Telephony.Sms.Inbox.CONTENT_URI, PROJECTION, selection, args, SORT)
                ?: return InboxRead.Failed("NoCursor")
            cursor.use { InboxRead.Rows(readRows(it)) }
        } catch (_: SecurityException) {
            // The permission was revoked between the check and the end of the read.
            InboxRead.NoPermission
        } catch (error: RuntimeException) {
            // Provider errors (SQLite, a closed cursor, an unavailable provider). The class name
            // only, because an error message can quote a row.
            InboxRead.Failed(error::class.simpleName ?: "RuntimeException")
        }
    }

    private fun readRows(cursor: Cursor): List<InboxRow> {
        val id = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
        val address = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
        val date = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
        val dateSent = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE_SENT)
        val body = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
        val rows = ArrayList<InboxRow>(cursor.count.coerceAtLeast(0))
        while (cursor.moveToNext()) {
            val sender = if (cursor.isNull(address)) continue else cursor.getString(address)
            rows += InboxRow(
                id = cursor.getLong(id),
                address = sender,
                dateMs = cursor.getLong(date),
                dateSentMs = if (cursor.isNull(dateSent)) 0L else cursor.getLong(dateSent),
                body = if (cursor.isNull(body)) "" else cursor.getString(body),
            )
        }
        return rows
    }

    companion object {
        val PROJECTION = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.DATE,
            Telephony.Sms.DATE_SENT,
            Telephony.Sms.BODY,
        )
        private const val SORT = "${Telephony.Sms.DATE} ASC, ${Telephony.Sms._ID} ASC"

        /**
         * The characters SQL trims from an address: exactly those Kotlin's trim() removes (every
         * Char.isWhitespace in the Basic Multilingual Plane: tab, line breaks, the no-break
         * space and the other Unicode spaces), so the SQL filter lets through every row the
         * classifier would accept after normalising its sender. SQLite's own trim() removes plain
         * spaces only, which would silently drop "AirtelMoney" followed by a tab.
         */
        val TRIMMED: String = "char(" + (0..0xFFFF).filter { it.toChar().isWhitespace() }.joinToString(",") + ")"
    }
}
