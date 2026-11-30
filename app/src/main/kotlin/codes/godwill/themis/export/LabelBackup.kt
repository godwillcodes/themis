package codes.godwill.themis.export

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.data.CategoryStore
import codes.godwill.themis.data.db.AnswerHistoryRow
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.GapReasonEditRow
import codes.godwill.themis.data.db.LabelEditRow
import codes.godwill.themis.data.db.LinkEditRow
import codes.godwill.themis.data.db.LinkKind
import codes.godwill.themis.data.db.MerchantAnswerRow
import codes.godwill.themis.data.db.NoteEditRow
import codes.godwill.themis.data.db.OwnCategoryRow
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.data.db.PersonAnswerRow
import codes.godwill.themis.data.db.PromptRow
import codes.godwill.themis.data.db.ReviewDismissalEditRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.TransferMarkEditRow
import codes.godwill.themis.ingest.Ingestor
import codes.godwill.themis.ingest.ScanTrigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** How an import ended. Counts only. */
sealed interface ImportResult {
    /**
     * Merged: [added] rows were new; [alreadyPresent] were in the database already, or were older
     * than the owner's answer for the same thing here (which is kept, see [LabelBackup]). The
     * ledger was rebuilt. [keyRestored] is true when the backup's message-key secret became this
     * install's and the inbox was read again with it.
     */
    data class Imported(val added: Int, val alreadyPresent: Int, val keyRestored: Boolean = false) : ImportResult

    /** Not a Themis label file. Nothing was written. */
    data object NotALabelFile : ImportResult

    /** Made by a newer version of the app. Nothing was written. */
    data object NewerVersion : ImportResult

    /** The passphrase is wrong, or the file was changed or damaged (the two cannot be told apart). Nothing was written. */
    data object WrongPassphraseOrDamaged : ImportResult

    /**
     * The backup was made with another message-key secret, and this install already has labels
     * of its own (or messages no longer on the phone) under its own secret. The two are never
     * mixed, so nothing was written: import before labelling anything, or clear the app's data
     * and import again.
     */
    data object DifferentInstall : ImportResult

    /** The backup's secret could not be saved, or the inbox could not be checked. Nothing was written; trying again may work. */
    data object NotRestored : ImportResult
}

/** How an export ended: [rows] rows written, and whether the message-key secret is in the file. */
data class ExportResult(val rows: Int, val includesKey: Boolean)

/**
 * The owner's labels and corrections as one file, protected by a passphrase, so they can be put
 * back after a reinstall.
 *
 * Contents: every owner edit table (categories, notes, labels, transfer marks, links, gap reasons,
 * review dismissals), the category memory (merchant and person answers and answer history), the
 * owner's own categories (their IDs and names, from payload version 3), the prompt history,
 * each row keyed by stable keys (transaction keys, the engine's gap and review
 * ids, counterparty ids) with the time it was made, and the message-key secret. Never message
 * text; it does hold the names, numbers and provider transaction ids that the keys and
 * counterparty ids are made of (a person's id is "p:" with their name and number, a merchant's
 * "m:" with its name, an Airtel Money entry's key carries its transaction id). Never amounts,
 * balances or other parsed message fields, never notification tokens.
 *
 * Why the secret is in the file (decided for phase 6, "exporting labels, reinstalling, rescanning
 * and importing restores every label"): a message's key is a keyed hash of the message under a
 * secret made on the phone, and every transaction built from a message without a provider id
 * (every Absa alert, whose keys start "msg:") is keyed by it. A reinstall makes a new secret, so
 * without the old one those labels would never match again. The secret is only inside the
 * passphrase-protected payload (AES-256-GCM, key from PBKDF2-HMAC-SHA256 at [ITERATIONS] rounds),
 * never in the clear; with it, someone holding the file and the passphrase could tell whether a
 * given message was one of the owner's, which is no more than the labels themselves reveal. It is
 * written only when it is the secret the database was built with.
 *
 * On import, the secret is adopted through [Ingestor.restoreSecret]: on a fresh install (no
 * messages yet, or only messages from the first scan, all still in the inbox, with nothing
 * labelled) the install takes the backup's secret, its messages and ledger are cleared and the
 * inbox is read again with it, so every key matches. An install that already has labels of its
 * own under another secret refuses the file ([ImportResult.DifferentInstall]) and writes
 * nothing: two secrets are never mixed in one database. A file without a secret (payload
 * version 1) is merged as before.
 *
 * File layout (all integers big-endian):
 *
 *   "THEMISLB"  8 bytes, ASCII
 *   version     1 byte  (1)
 *   kdf         1 byte  (1 = PBKDF2WithHmacSHA256)
 *   iterations  4 bytes
 *   salt       16 bytes, random per file
 *   nonce      12 bytes, random per file
 *   ciphertext  AES-256-GCM of the UTF-8 JSON payload, with its 16-byte tag
 *
 * The header (everything before the ciphertext) is the GCM associated data, so changing any byte
 * of the file, header included, fails the tag check. The key is PBKDF2WithHmacSHA256 over the
 * passphrase and salt, 256 bits, at [ITERATIONS] rounds: the OWASP Password Storage Cheat Sheet
 * gives 600,000 for PBKDF2-HMAC-SHA256 (its 210,000 is the figure for PBKDF2-HMAC-SHA512, which
 * this file does not use). A file is read only with [MIN_ITERATIONS] to [MAX_ITERATIONS] rounds:
 * fewer would be weaker than this app ever writes, and more than [MAX_ITERATIONS] would let a
 * crafted header keep the phone busy for minutes before the passphrase is even checked.
 *
 * Import decrypts and checks the whole file before writing anything, then merges append-only in
 * one transaction and rebuilds the ledger, so the decisions among the rows apply. The merge rule,
 * one for every table: a row identical to one already stored is skipped (so importing twice adds
 * nothing), and so is a row older than a row for the same thing already here or added before it
 * (the same entry's category, note or transfer mark, the same label on an entry, the same link,
 * gap or review item, the same merchant, the same person in the same direction, the same own
 * category's name or deletion), by the time each
 * was made. So restoring an older backup never overrides a newer answer: what the owner changed
 * here after the backup was made stays. Rows that only count (the answer history behind the
 * suggestions, the prompt history) have no such "same thing" and are all merged. The screens read
 * the latest row per thing by insertion order, which after this rule is also the latest made.
 */
class LabelBackup(
    private val db: ThemisDatabase,
    private val ingestor: Ingestor,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    private val iterations: Int = ITERATIONS,
    /** Takes away every prompt on show, when the inbox is read again under the backup's secret. Must not throw. */
    private val cancelAllPrompts: () -> Unit = {},
) {
    suspend fun export(out: OutputStream, passphrase: CharArray): ExportResult {
        var secret: ByteArray? = null
        var plain: ByteArray? = null
        try {
            secret = ingestor.secretForBackup()
            val rows = db.withTransaction { rows() }
            plain = rows.toJson(clock(), secret).toString().toByteArray(Charsets.UTF_8)
            val bytes = withContext(Dispatchers.Default) { seal(plain, passphrase, iterations, random) }
            withContext(Dispatchers.IO) { out.write(bytes); out.flush() }
            return ExportResult(rows.size, includesKey = secret != null)
        } finally {
            Arrays.fill(passphrase, '\u0000')
            secret?.let { Arrays.fill(it, 0) }
            plain?.let { Arrays.fill(it, 0) }
        }
    }

    suspend fun import(input: InputStream, passphrase: CharArray): ImportResult {
        val opened = try {
            val bytes = withContext(Dispatchers.IO) { input.readBounded(MAX_FILE_BYTES) } ?: return ImportResult.NotALabelFile
            withContext(Dispatchers.Default) { open(bytes, passphrase) }
        } finally {
            Arrays.fill(passphrase, '\u0000')
        }
        val payload = when (opened) {
            is Opened.Failed -> return opened.result
            is Opened.Payload -> opened.text
        }
        val parsed = try {
            Rows.parse(JSONObject(payload))
        } catch (_: JSONException) {
            return ImportResult.NotALabelFile
        } catch (_: IllegalArgumentException) {
            return ImportResult.NotALabelFile
        } ?: return ImportResult.NewerVersion
        val rows = parsed.rows
        val secret = parsed.secret
        if (secret == null) {
            val (added, present) = db.withTransaction { merge(rows) }
            ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
            return ImportResult.Imported(added, present)
        }
        var counts = 0 to 0
        val restore = try {
            ingestor.restoreSecret(secret, hasOwnerData = ::hasOwnerData) { cleared ->
                // New messages under the restored secret are history, not news: the next prompt pass records a new baseline.
                if (cleared) db.status().deleteMeta(CategoryStore.META_PROMPTS_FROM)
                if (cleared) {
                    // Every key may change, so no notification token stands for an entry any more.
                    db.memory().clearTokens()
                    cancelAllPrompts()
                }
                counts = merge(rows)
            }
        } finally {
            Arrays.fill(secret, 0)
        }
        return when (restore) {
            Ingestor.SecretRestore.SAME -> ImportResult.Imported(counts.first, counts.second)
            Ingestor.SecretRestore.ADOPTED -> ImportResult.Imported(counts.first, counts.second, keyRestored = true)
            Ingestor.SecretRestore.REFUSED -> ImportResult.DifferentInstall
            Ingestor.SecretRestore.FAILED -> ImportResult.NotRestored
        }
    }

    /** True when the owner has made anything in this install: an edit, or a category answer. Prompts the app raised do not count. */
    private suspend fun hasOwnerData(): Boolean {
        val e = db.edits()
        val m = db.memory()
        return e.allCategories().isNotEmpty() || e.allNotes().isNotEmpty() || e.allLabels().isNotEmpty() ||
            e.allTransferMarks().isNotEmpty() || e.allLinks().isNotEmpty() || e.allGapReasons().isNotEmpty() ||
            e.allDismissals().isNotEmpty() || m.allMerchants().isNotEmpty() || m.allPeople().isNotEmpty() || m.allHistory().isNotEmpty() ||
            m.allOwnCategories().isNotEmpty()
    }

    /** As [export], to a document the owner chose with ACTION_CREATE_DOCUMENT. */
    suspend fun exportTo(resolver: ContentResolver, uri: Uri, passphrase: CharArray): ExportResult {
        val stream = try {
            withContext(Dispatchers.IO) { resolver.openOutputStream(uri, "wt") } ?: throw java.io.IOException("No stream")
        } catch (error: Exception) {
            Arrays.fill(passphrase, '\u0000')
            throw error
        }
        return stream.use { export(it, passphrase) }
    }

    /** As [import], from a document the owner chose with ACTION_OPEN_DOCUMENT. */
    suspend fun importFrom(resolver: ContentResolver, uri: Uri, passphrase: CharArray): ImportResult {
        val stream = try {
            withContext(Dispatchers.IO) { resolver.openInputStream(uri) }
        } catch (error: Exception) {
            Arrays.fill(passphrase, '\u0000')
            throw error
        }
        if (stream == null) {
            Arrays.fill(passphrase, '\u0000')
            return ImportResult.NotALabelFile
        }
        return stream.use { import(it, passphrase) }
    }

    // ---- Payload -------------------------------------------------------------------------------------

    private suspend fun rows(): Rows {
        val e = db.edits()
        val m = db.memory()
        return Rows(
            categories = e.allCategories(), notes = e.allNotes(), labels = e.allLabels(), marks = e.allTransferMarks(),
            links = e.allLinks(), gapReasons = e.allGapReasons(), dismissals = e.allDismissals(),
            merchants = m.allMerchants(), people = m.allPeople(), history = m.allHistory(), prompts = m.allPrompts(),
            own = m.allOwnCategories(),
        )
    }

    /**
     * Inserts each row not already stored and not older than the answer here for the same thing,
     * in file order (see the merge rule above). Returns (added, already present or older).
     */
    private suspend fun merge(rows: Rows): Pair<Int, Int> {
        val e = db.edits()
        val m = db.memory()
        // An edit made under an earlier key of an entry (an alias) is about that entry.
        val current: Map<String, String> = db.ledger().allAliases().groupBy { it.aliasKey }.mapValues { (_, r) -> r.minOf { it.txKey } }
        fun tx(key: String) = current[key] ?: key
        var added = 0
        var present = 0
        suspend fun <T> mergeTable(
            incoming: List<T>,
            existing: List<T>,
            signature: (T) -> List<Any?>,
            /** What the row is an answer for; null for rows that only count. */
            thing: (T) -> List<Any?>?,
            madeAt: (T) -> Long,
            insert: suspend (T) -> Unit,
        ) {
            val seen = existing.mapTo(HashSet(), signature)
            val latest = HashMap<List<Any?>, Long>()
            fun note(row: T) {
                val t = thing(row) ?: return
                latest[t] = maxOf(latest[t] ?: Long.MIN_VALUE, madeAt(row))
            }
            existing.forEach(::note)
            for (row in incoming) {
                val newer = thing(row)?.let { latest[it] }?.let { it > madeAt(row) } == true
                if (!newer && seen.add(signature(row))) {
                    insert(row)
                    note(row)
                    added++
                } else {
                    present++
                }
            }
        }
        mergeTable(rows.categories, e.allCategories(), { listOf(it.txKey, it.category, it.madeAtMs) }, { listOf(tx(it.txKey)) }, { it.madeAtMs }) { e.insert(it.copy(id = 0)) }
        mergeTable(rows.notes, e.allNotes(), { listOf(it.txKey, it.note, it.madeAtMs) }, { listOf(tx(it.txKey)) }, { it.madeAtMs }) { e.insert(it.copy(id = 0)) }
        mergeTable(rows.labels, e.allLabels(), { listOf(it.txKey, it.label, it.present, it.madeAtMs) }, { listOf(tx(it.txKey), it.label) }, { it.madeAtMs }) {
            e.insert(it.copy(id = 0))
        }
        mergeTable(rows.marks, e.allTransferMarks(), { listOf(it.txKey, it.isTransfer, it.madeAtMs) }, { listOf(tx(it.txKey)) }, { it.madeAtMs }) { e.insert(it.copy(id = 0)) }
        mergeTable(
            rows.links, e.allLinks(), { listOf(it.kind, it.fromKey, it.toKey, it.confirmed, it.madeAtMs) },
            { listOf(it.kind, tx(it.fromKey), tx(it.toKey)) }, { it.madeAtMs },
        ) { e.insert(it.copy(id = 0)) }
        mergeTable(rows.gapReasons, e.allGapReasons(), { listOf(it.gapId, it.reasonCode, it.madeAtMs) }, { listOf(it.gapId) }, { it.madeAtMs }) { e.insert(it.copy(id = 0)) }
        mergeTable(rows.dismissals, e.allDismissals(), { listOf(it.reviewId, it.dismissed, it.madeAtMs) }, { listOf(it.reviewId) }, { it.madeAtMs }) { e.insert(it.copy(id = 0)) }
        mergeTable(rows.merchants, m.allMerchants(), { listOf(it.counterparty, it.category, it.madeAtMs) }, { listOf(it.counterparty) }, { it.madeAtMs }) { m.insert(it.copy(id = 0)) }
        mergeTable(
            rows.people, m.allPeople(), { listOf(it.person, it.direction, it.mode, it.category, it.madeAtMs) },
            { listOf(it.person, it.direction) }, { it.madeAtMs },
        ) { m.insert(it.copy(id = 0)) }
        mergeTable(rows.history, m.allHistory(), { listOf(it.counterparty, it.category, it.madeAtMs) }, { null }, { it.madeAtMs }) { m.insert(it.copy(id = 0)) }
        mergeTable(
            rows.own, m.allOwnCategories(), { listOf(it.categoryId, it.name, it.madeAtMs) }, { listOf(it.categoryId) }, { it.madeAtMs },
        ) { m.insert(it.copy(id = 0)) }
        mergeTable(
            rows.prompts, m.allPrompts(), { listOf(it.txKey, it.merchant, it.person, it.personDirection, it.posted, it.madeAtMs) },
            { null }, { it.madeAtMs },
        ) { m.insert(it.copy(id = 0)) }
        return added to present
    }

    /** Every exported table, in insertion order. */
    internal class Rows(
        val categories: List<CategoryEditRow>,
        val notes: List<NoteEditRow>,
        val labels: List<LabelEditRow>,
        val marks: List<TransferMarkEditRow>,
        val links: List<LinkEditRow>,
        val gapReasons: List<GapReasonEditRow>,
        val dismissals: List<ReviewDismissalEditRow>,
        val merchants: List<MerchantAnswerRow>,
        val people: List<PersonAnswerRow>,
        val history: List<AnswerHistoryRow>,
        val prompts: List<PromptRow>,
        /** The owner's own categories, as their append-only edits. Empty in a payload before version 3. */
        val own: List<OwnCategoryRow> = emptyList(),
    ) {
        override fun toString(): String = "LabelBackup.Rows(hidden)"

        val size: Int
            get() = categories.size + notes.size + labels.size + marks.size + links.size + gapReasons.size + dismissals.size +
                merchants.size + people.size + history.size + prompts.size + own.size

        /** The payload; [secret] is the message-key secret, written as hex when known. */
        fun toJson(exportedAtMs: Long, secret: ByteArray? = null): JSONObject = JSONObject()
            .put("format", FORMAT)
            .put("version", PAYLOAD_VERSION)
            .put("exported_at_ms", exportedAtMs)
            .putOpt(SECRET_FIELD, secret?.let(::hex))
            .put("edit_category", array(categories) { o, r -> o.put("tx_key", r.txKey).putOpt("category", r.category).put("at", r.madeAtMs) })
            .put("edit_note", array(notes) { o, r -> o.put("tx_key", r.txKey).putOpt("note", r.note).put("at", r.madeAtMs) })
            .put("edit_label", array(labels) { o, r -> o.put("tx_key", r.txKey).put("label", r.label).put("present", r.present).put("at", r.madeAtMs) })
            .put("edit_transfer_mark", array(marks) { o, r -> o.put("tx_key", r.txKey).putOpt("is_transfer", r.isTransfer).put("at", r.madeAtMs) })
            .put("edit_link", array(links) { o, r ->
                o.put("kind", r.kind).put("from_key", r.fromKey).put("to_key", r.toKey).put("confirmed", r.confirmed).put("at", r.madeAtMs)
            })
            .put("edit_gap_reason", array(gapReasons) { o, r -> o.put("gap_id", r.gapId).putOpt("reason_code", r.reasonCode).put("at", r.madeAtMs) })
            .put("edit_review_dismissal", array(dismissals) { o, r -> o.put("review_id", r.reviewId).put("dismissed", r.dismissed).put("at", r.madeAtMs) })
            .put("memory_merchant", array(merchants) { o, r -> o.put("counterparty", r.counterparty).putOpt("category", r.category).put("at", r.madeAtMs) })
            .put("memory_person", array(people) { o, r ->
                o.put("person", r.person).put("direction", r.direction).put("mode", r.mode).putOpt("category", r.category).put("at", r.madeAtMs)
            })
            .put("memory_answer_history", array(history) { o, r -> o.put("counterparty", r.counterparty).put("category", r.category).put("at", r.madeAtMs) })
            .put("prompt_history", array(prompts) { o, r ->
                o.put("tx_key", r.txKey).putOpt("merchant", r.merchant).putOpt("person", r.person)
                    .putOpt("person_direction", r.personDirection).put("posted", r.posted).put("at", r.madeAtMs)
            })
            .put(OWN_FIELD, array(own) { o, r -> o.put("category_id", r.categoryId).putOpt("name", r.name).put("at", r.madeAtMs) })

        /** A parsed payload: its rows, and the message-key secret when the file holds one. */
        class Parsed(val rows: Rows, val secret: ByteArray?) {
            override fun toString(): String = "LabelBackup.Parsed(hidden)"
        }

        companion object {
            const val FORMAT = "themis-labels"

            /**
             * 2 adds the message-key secret; 3 adds the owner's own categories. Version 1 and 2
             * files (no own categories) are still read.
             */
            const val PAYLOAD_VERSION = 3
            const val OWN_FIELD = "own_category"
            const val SECRET_FIELD = "message_key_secret"
            private const val SECRET_HEX = 64

            private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

            private fun <T> array(rows: List<T>, write: (JSONObject, T) -> JSONObject): JSONArray =
                JSONArray().also { a -> rows.forEach { a.put(write(JSONObject(), it)) } }

            /**
             * The rows of a payload, each checked: keys must be stored keys of the right kind and
             * enum values must be known. Null for a newer payload version. Throws for anything else
             * malformed, so a damaged payload never writes part of itself.
             */
            fun parse(json: JSONObject): Parsed? {
                require(json.getString("format") == FORMAT)
                val version = json.getInt("version")
                if (version > PAYLOAD_VERSION) return null
                require(version >= 1)
                val secret = if (version >= 2 && !json.isNull(SECRET_FIELD)) {
                    val text = json.getString(SECRET_FIELD)
                    require(text.length == SECRET_HEX && text.all(CategoryStore::isLowerHex))
                    ByteArray(SECRET_HEX / 2) { i -> text.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
                } else {
                    null
                }
                return Parsed(rows(json), secret)
            }

            private fun rows(json: JSONObject): Rows {
                fun each(name: String): List<JSONObject> = json.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
                fun JSONObject.str(name: String): String = getString(name).also { require(it.isNotEmpty()) }
                fun JSONObject.strOrNull(name: String): String? = if (isNull(name)) null else getString(name)
                fun JSONObject.boolOrNull(name: String): Boolean? = if (isNull(name)) null else getBoolean(name)
                fun tx(value: String): String = value.also { TransactionKey.restore(it) }
                fun counterparty(value: String, prefixes: List<String>): String =
                    value.also { v -> require(prefixes.any { v.startsWith(it) && v.length > it.length }) }
                fun direction(value: String) = value.also { require(it == "OUT" || it == "IN") }
                fun mode(value: String) = value.also { require(it == "ALWAYS_THIS" || it == "ASK_EACH_TIME") }
                return Rows(
                    categories = each("edit_category").map { CategoryEditRow(txKey = tx(it.str("tx_key")), category = it.strOrNull("category"), madeAtMs = it.getLong("at")) },
                    notes = each("edit_note").map { NoteEditRow(txKey = tx(it.str("tx_key")), note = it.strOrNull("note"), madeAtMs = it.getLong("at")) },
                    labels = each("edit_label").map {
                        LabelEditRow(txKey = tx(it.str("tx_key")), label = it.str("label"), present = it.getBoolean("present"), madeAtMs = it.getLong("at"))
                    },
                    marks = each("edit_transfer_mark").map {
                        TransferMarkEditRow(txKey = tx(it.str("tx_key")), isTransfer = it.boolOrNull("is_transfer"), madeAtMs = it.getLong("at"))
                    },
                    links = each("edit_link").map {
                        LinkEditRow(
                            kind = it.str("kind").also { k -> require(LinkKind.entries.any { e -> e.name == k }) },
                            fromKey = tx(it.str("from_key")), toKey = tx(it.str("to_key")), confirmed = it.getBoolean("confirmed"), madeAtMs = it.getLong("at"),
                        )
                    },
                    gapReasons = each("edit_gap_reason").map { GapReasonEditRow(gapId = it.str("gap_id"), reasonCode = it.strOrNull("reason_code"), madeAtMs = it.getLong("at")) },
                    dismissals = each("edit_review_dismissal").map {
                        ReviewDismissalEditRow(reviewId = it.str("review_id"), dismissed = it.getBoolean("dismissed"), madeAtMs = it.getLong("at"))
                    },
                    merchants = each("memory_merchant").map {
                        MerchantAnswerRow(counterparty = counterparty(it.str("counterparty"), listOf("m:")), category = it.strOrNull("category"), madeAtMs = it.getLong("at"))
                    },
                    people = each("memory_person").map {
                        PersonAnswerRow(
                            person = counterparty(it.str("person"), listOf("p:")), direction = direction(it.str("direction")),
                            mode = mode(it.str("mode")), category = it.strOrNull("category"), madeAtMs = it.getLong("at"),
                        )
                    },
                    history = each("memory_answer_history").map {
                        AnswerHistoryRow(counterparty = counterparty(it.str("counterparty"), listOf("m:", "p:")), category = it.str("category"), madeAtMs = it.getLong("at"))
                    },
                    prompts = each("prompt_history").map {
                        PromptRow(
                            txKey = tx(it.str("tx_key")),
                            merchant = it.strOrNull("merchant")?.let { v -> counterparty(v, listOf("m:")) },
                            person = it.strOrNull("person")?.let { v -> counterparty(v, listOf("p:")) },
                            personDirection = it.strOrNull("person_direction")?.let(::direction),
                            posted = it.getBoolean("posted"), madeAtMs = it.getLong("at"),
                        )
                    },
                    own = each(OWN_FIELD).map {
                        val id = CategoryId(it.str("category_id")).also { id -> require(OwnCategories.valid(id)) }
                        val name = it.strOrNull("name")?.also { n -> require(OwnCategories.problem(n) == null) }
                        OwnCategoryRow(categoryId = id.value, name = name, madeAtMs = it.getLong("at"))
                    },
                )
            }
        }
    }

    // ---- Encryption ----------------------------------------------------------------------------------

    internal sealed interface Opened {
        class Payload(val text: String) : Opened {
            override fun toString(): String = "Opened.Payload(hidden)"
        }

        class Failed(val result: ImportResult) : Opened
    }

    companion object {
        /** OWASP Password Storage Cheat Sheet: 600,000 rounds for PBKDF2-HMAC-SHA256 (210,000 is its SHA-512 figure). */
        const val ITERATIONS = 600_000

        /** The fewest rounds a file is read with: what this app writes, never less. */
        const val MIN_ITERATIONS = 600_000

        /** The most rounds a file is read with, so a crafted header cannot keep the phone busy for minutes. */
        const val MAX_ITERATIONS = 2_000_000
        private val MAGIC = "THEMISLB".toByteArray(Charsets.US_ASCII)
        private const val VERSION: Byte = 1
        private const val KDF_PBKDF2_SHA256: Byte = 1
        private const val SALT_BYTES = 16
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_BITS = 256
        private val HEADER_BYTES = MAGIC.size + 1 + 1 + 4 + SALT_BYTES + NONCE_BYTES

        /** Far more than any owner's labels; a bigger file is not one of ours. */
        private const val MAX_FILE_BYTES = 64 * 1024 * 1024

        private fun key(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
            val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
            try {
                val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                try {
                    return SecretKeySpec(bytes, "AES")
                } finally {
                    Arrays.fill(bytes, 0)
                }
            } finally {
                spec.clearPassword()
            }
        }

        internal fun seal(plain: ByteArray, passphrase: CharArray, iterations: Int, random: SecureRandom): ByteArray {
            require(passphrase.isNotEmpty()) { "A passphrase is needed." }
            require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val header = ByteBuffer.allocate(HEADER_BYTES).put(MAGIC).put(VERSION).put(KDF_PBKDF2_SHA256).putInt(iterations)
                .put(salt).put(nonce).array()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            return header + cipher.doFinal(plain)
        }

        internal fun open(bytes: ByteArray, passphrase: CharArray): Opened {
            if (bytes.size < HEADER_BYTES + TAG_BITS / 8 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
                return Opened.Failed(ImportResult.NotALabelFile)
            }
            val buffer = ByteBuffer.wrap(bytes, MAGIC.size, HEADER_BYTES - MAGIC.size)
            val version = buffer.get()
            val kdf = buffer.get()
            val iterations = buffer.getInt()
            if (version > VERSION) return Opened.Failed(ImportResult.NewerVersion)
            if (version != VERSION || kdf != KDF_PBKDF2_SHA256 || iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                return Opened.Failed(ImportResult.NotALabelFile)
            }
            if (passphrase.isEmpty()) return Opened.Failed(ImportResult.WrongPassphraseOrDamaged)
            val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
            val nonce = ByteArray(NONCE_BYTES).also { buffer.get(it) }
            return try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(TAG_BITS, nonce))
                cipher.updateAAD(bytes, 0, HEADER_BYTES)
                val plain = cipher.doFinal(bytes, HEADER_BYTES, bytes.size - HEADER_BYTES)
                Opened.Payload(String(plain, Charsets.UTF_8))
            } catch (_: GeneralSecurityException) {
                Opened.Failed(ImportResult.WrongPassphraseOrDamaged)
            }
        }

        /** The stream's bytes, or null when it holds more than [limit]. */
        private fun InputStream.readBounded(limit: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = read(chunk)
                if (n < 0) break
                out.write(chunk, 0, n)
                if (out.size() > limit) return null
            }
            return out.toByteArray()
        }
    }
}
