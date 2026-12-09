package codes.godwill.themis.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.places.PaymentPlace
import codes.godwill.themis.core.places.PlaceSource
import kotlinx.coroutines.flow.Flow

/*
 * Where each payment happened (opt-in, off by default). Two tables of their own, so nothing in
 * the ledger's tables changes: a place is attached to the payment's message key, which never
 * changes, and found for an entry through the entry's messages.
 */

/**
 * A payment's place: the fix taken when its text arrived. One per message. Coordinates are
 * private, so [toString] prints none.
 */
@Entity(tableName = "payment_location")
data class PaymentLocationRow(
    @PrimaryKey @ColumnInfo(name = "message_key") val messageKey: String,
    @ColumnInfo(name = "latitude") val latitude: Double,
    @ColumnInfo(name = "longitude") val longitude: Double,
    /** Metres; null when the phone gave none. */
    @ColumnInfo(name = "accuracy_m") val accuracyM: Float?,
    @ColumnInfo(name = "provider") val provider: String,
    @ColumnInfo(name = "fix_at_ms") val fixAtMs: Long,
    /** The message's own arrival time. */
    @ColumnInfo(name = "sms_at_ms") val smsAtMs: Long,
    /** A [PlaceSource] name. */
    @ColumnInfo(name = "source") val source: String,
) {
    fun toPlace(): PaymentPlace? {
        val s = PlaceSource.entries.firstOrNull { it.name == source } ?: return null
        return PaymentPlace(latitude, longitude, accuracyM, provider, fixAtMs, smsAtMs, s)
    }

    override fun toString(): String = "PaymentLocationRow(hidden)"
}

/**
 * A fix taken when a text from an allowed sender arrived, until it is matched to that text's
 * payment (or dropped). A row with no coordinates is a text heard while the phone did not allow
 * location in the background: it waits a few minutes for the app to be opened, then is dropped.
 */
@Entity(tableName = "location_pending")
data class PendingLocationRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "heard_at_ms") val heardAtMs: Long,
    @ColumnInfo(name = "latitude") val latitude: Double? = null,
    @ColumnInfo(name = "longitude") val longitude: Double? = null,
    @ColumnInfo(name = "accuracy_m") val accuracyM: Float? = null,
    @ColumnInfo(name = "provider") val provider: String? = null,
    @ColumnInfo(name = "fix_at_ms") val fixAtMs: Long? = null,
    @ColumnInfo(name = "source") val source: String? = null,
) {
    val hasFix: Boolean get() = latitude != null && longitude != null && provider != null && fixAtMs != null && source != null

    override fun toString(): String = "PendingLocationRow($id, hidden)"
}

/** A stored message as place matching sees it. */
data class PlaceMessage(
    @ColumnInfo(name = "message_key") val messageKey: String,
    @ColumnInfo(name = "received_at_ms") val receivedAtMs: Long,
    @ColumnInfo(name = "out_kind") val out: Boolean,
    @ColumnInfo(name = "located") val located: Boolean,
    /** When the network says the text was sent; null when the phone gave none. */
    @ColumnInfo(name = "sent_at_ms") val sentAtMs: Long? = null,
    /** The payment's own printed time, when the text prints an exact one. */
    @ColumnInfo(name = "printed_at_ms") val printedAtMs: Long? = null,
) {
    override fun toString(): String = "PlaceMessage(hidden)"
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM payment_location ORDER BY fix_at_ms, message_key")
    fun places(): Flow<List<PaymentLocationRow>>

    @Query("SELECT * FROM payment_location ORDER BY fix_at_ms, message_key")
    suspend fun allPlaces(): List<PaymentLocationRow>

    @Query("SELECT COUNT(*) FROM payment_location")
    fun count(): Flow<Int>

    /** A message keeps the first place it was given. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaces(rows: List<PaymentLocationRow>)

    @Insert
    suspend fun insertPending(row: PendingLocationRow): Long

    @Query("SELECT * FROM location_pending ORDER BY heard_at_ms, id")
    suspend fun pending(): List<PendingLocationRow>

    @Query(
        "UPDATE location_pending SET latitude = :latitude, longitude = :longitude, accuracy_m = :accuracyM, " +
            "provider = :provider, fix_at_ms = :fixAtMs, source = :source WHERE id = :id",
    )
    suspend fun fillPending(id: Long, latitude: Double, longitude: Double, accuracyM: Float?, provider: String, fixAtMs: Long, source: String)

    @Query("DELETE FROM location_pending WHERE id IN (:ids)")
    suspend fun deletePending(ids: List<Long>)

    /**
     * Every stored message that arrived between [fromMs] and [toMs], whatever it became: whether
     * it belongs to an entry of one of [kinds] (money out), and whether it has a place already.
     */
    @Query(
        "SELECT m.message_key, m.received_at_ms, " +
            "(e.kind IS NOT NULL AND e.kind IN (:kinds)) AS out_kind, (pl.message_key IS NOT NULL) AS located, " +
            "m.sent_at_ms, CASE WHEN e.time_is_approximate = 0 THEN e.occurred_at_ms END AS printed_at_ms " +
            "FROM messages m " +
            "LEFT JOIN ledger_entry_messages em ON em.message_key = m.message_key " +
            "LEFT JOIN ledger_entries e ON e.tx_key = em.tx_key " +
            "LEFT JOIN payment_location pl ON pl.message_key = m.message_key " +
            "WHERE m.received_at_ms BETWEEN :fromMs AND :toMs " +
            "ORDER BY m.received_at_ms, m.message_key",
    )
    suspend fun candidates(fromMs: Long, toMs: Long, kinds: List<String>): List<PlaceMessage>

    /** Places whose message is no longer stored (the message-key secret was replaced): unreachable, so deleted. */
    @Query("DELETE FROM payment_location WHERE message_key NOT IN (SELECT message_key FROM messages)")
    suspend fun deleteOrphans()

    @Query("DELETE FROM payment_location")
    suspend fun clearPlaces()

    @Query("DELETE FROM location_pending")
    suspend fun clearPending()

    /** "Forget all locations": every place and every fix still waiting. */
    @Transaction
    suspend fun forgetAll() {
        clearPlaces()
        clearPending()
    }
}

/** Every stored place, by message key; a row whose source this build does not know is left out. */
fun List<PaymentLocationRow>.toPlaces(): Map<MessageKey, PaymentPlace> =
    mapNotNull { row -> row.toPlace()?.let { MessageKey(row.messageKey) to it } }.toMap()
