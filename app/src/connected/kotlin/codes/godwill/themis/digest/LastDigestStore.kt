package codes.godwill.themis.digest

import android.content.Context
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.SummaryKind
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * A digest the checks accepted, as the owner read it: each observation already filled with the
 * app's own exact figures. The model's raw reply is never kept, nor the payload.
 */
class StoredDigest(
    val observations: List<String>,
    val madeAtMs: Long,
    val modelId: String,
    /** The month it is about, "2026-11"; for a day or a week, the month its last day is in. */
    val month: String,
    /** How many of the model's observations the checks left out. */
    val dropped: Int,
    /** What the call cost, from the reply's own token counts; null when the reply gave none. */
    val costMicroUsd: Long?,
    val kind: SummaryKind = SummaryKind.MONTH_SO_FAR,
    /** The Nairobi dates it covers, "2026-11-30"; null for a month so far made before summaries existed. */
    val from: String? = null,
    val to: String? = null,
    /** True for a morning summary, made by the schedule the owner turned on. */
    val automatic: Boolean = false,
) {
    /** Names it in the history and in a notification's intent. Holds no content. */
    val id: String get() = "${kind.id}:$madeAtMs"

    override fun toString(): String = "StoredDigest(observations=${observations.size}, hidden)"
}

/** Keeps the digests, newest first. Tests use [InMemoryDigestStore]. Blocking: called off the main thread. */
interface DigestStore {
    /** The newest, or null. */
    fun load(): StoredDigest? = all().firstOrNull()

    /** Every one kept, newest first. */
    fun all(): List<StoredDigest>

    /** Adds [digest]. Throws (an IOException) when it could not be kept. */
    fun save(digest: StoredDigest)

    /** Removes the one with this [StoredDigest.id]. */
    fun remove(id: String)

    /** Removes them all. */
    fun clear()
}

class InMemoryDigestStore(value: StoredDigest? = null) : DigestStore {
    private val list = ArrayList<StoredDigest>().also { l -> value?.let { l += it } }
    @Synchronized override fun all(): List<StoredDigest> = list.toList()
    @Synchronized override fun save(digest: StoredDigest) { list.add(0, digest) }
    @Synchronized override fun remove(id: String) { list.removeAll { it.id == id } }
    @Synchronized override fun clear() { list.clear() }
}

/**
 * One JSON file in no-backup storage, written through a temporary file renamed into place, at
 * most [MAX_KEPT] digests. A file that cannot be read is treated as empty and removed. The single
 * digest the first connected build kept ([legacy]) is moved in once.
 */
class FileDigestStore(private val file: File, private val legacy: File? = null) : DigestStore {

    @Synchronized
    override fun all(): List<StoredDigest> {
        migrate()
        return read()
    }

    @Synchronized
    override fun save(digest: StoredDigest) {
        migrate()
        write((listOf(digest) + read()).take(MAX_KEPT))
    }

    @Synchronized
    override fun remove(id: String) {
        val list = read()
        if (list.none { it.id == id }) return
        write(list.filter { it.id != id })
    }

    @Synchronized
    override fun clear() {
        file.delete()
        File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX).delete()
    }

    private fun read(): List<StoredDigest> {
        if (!file.exists()) return emptyList()
        return try {
            val root = Json.parse(file.readText(Charsets.UTF_8), MAX_FILE_CHARS) as JsonValue.Obj
            require((root.fields["v"] as JsonValue.Num).text.toLong() == VERSION)
            (root.fields["digests"] as JsonValue.Arr).items.map { decode((it as JsonValue.Obj).fields) }
        } catch (_: Exception) {
            file.delete()
            emptyList()
        }
    }

    private fun migrate() {
        val old = legacy ?: return
        if (!old.exists()) return
        val digest = try {
            val f = (Json.parse(old.readText(Charsets.UTF_8)) as JsonValue.Obj).fields
            require((f["v"] as JsonValue.Num).text == "1")
            decode(f)
        } catch (_: Exception) {
            null
        }
        if (digest != null && read().isEmpty()) write(listOf(digest))
        old.delete()
    }

    private fun decode(f: Map<String, JsonValue>): StoredDigest {
        fun str(name: String) = (f[name] as JsonValue.Str).value
        fun opt(name: String) = (f[name] as? JsonValue.Str)?.value
        fun long(name: String) = (f[name] as? JsonValue.Num)?.text?.toLong()
        return StoredDigest(
            observations = (f["observations"] as JsonValue.Arr).items.map { (it as JsonValue.Str).value },
            madeAtMs = long("made_at_ms")!!,
            modelId = str("model"),
            month = str("month"),
            dropped = long("dropped")!!.toInt(),
            costMicroUsd = long("cost_micro_usd"),
            kind = SummaryKind.byId(opt("kind")) ?: SummaryKind.MONTH_SO_FAR,
            from = opt("from"),
            to = opt("to"),
            automatic = (f["automatic"] as? JsonValue.Bool)?.value == true,
        )
    }

    private fun encode(d: StoredDigest): JsonValue {
        val fields = linkedMapOf<String, JsonValue>(
            "observations" to JsonValue.Arr(d.observations.map { Json.str(it) }),
            "made_at_ms" to Json.num(d.madeAtMs),
            "model" to Json.str(d.modelId),
            "month" to Json.str(d.month),
            "dropped" to Json.num(d.dropped.toLong()),
            "kind" to Json.str(d.kind.id),
            "automatic" to JsonValue.Bool(d.automatic),
        )
        d.costMicroUsd?.let { fields["cost_micro_usd"] = Json.num(it) }
        d.from?.let { fields["from"] = Json.str(it) }
        d.to?.let { fields["to"] = Json.str(it) }
        return JsonValue.Obj(fields)
    }

    private fun write(list: List<StoredDigest>) {
        val text = Json.render(Json.obj("v" to Json.num(VERSION), "digests" to JsonValue.Arr(list.map(::encode))))
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(text.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
        } catch (error: IOException) {
            temp.delete()
            throw error
        }
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("rename")
        }
    }

    companion object {
        const val FILE_NAME = DigestStorage.HISTORY_FILE
        const val VERSION = 2L

        /** About two months of daily summaries, plus weeks, months and the owner's own. */
        const val MAX_KEPT = 120

        /** Room for [MAX_KEPT] digests of six long observations each. */
        const val MAX_FILE_CHARS = 2_000_000

        private var device: FileDigestStore? = null

        /** One per process, so the page and the morning worker never write the file at once. */
        @Synchronized
        fun forDevice(context: Context): FileDigestStore = device ?: run {
            val dir = context.applicationContext.noBackupFilesDir
            FileDigestStore(File(dir, FILE_NAME), File(dir, DigestStorage.DIGEST_FILE)).also { device = it }
        }
    }
}

/** The owner's digest settings. Kept in the app's own preferences, which no backup copies. */
interface DigestPreferences {
    var model: DigestModel

    /** What the AI sees. */
    var scope: DigestScope

    /** The morning summaries the owner turned on: each is their standing consent to that send. */
    var morning: MorningChoice
}

/** Which morning summaries are on. */
data class MorningChoice(val daily: Boolean = false, val weekly: Boolean = false, val monthly: Boolean = false) {
    val any: Boolean get() = daily || weekly || monthly
}

class InMemoryDigestPreferences(
    override var model: DigestModel = DigestModel.DEFAULT,
    override var scope: DigestScope = DigestScope.DEFAULT,
    override var morning: MorningChoice = MorningChoice(),
) : DigestPreferences

class SharedDigestPreferences(context: Context) : DigestPreferences {
    private val prefs = context.getSharedPreferences(DigestStorage.PREFERENCES, Context.MODE_PRIVATE)

    override var model: DigestModel
        get() = DigestModel.byId(prefs.getString(KEY_MODEL, null))
        set(value) { prefs.edit().putString(KEY_MODEL, value.id).apply() }

    override var scope: DigestScope
        get() = DigestScope.byId(prefs.getString(KEY_SCOPE, null))
        set(value) { prefs.edit().putString(KEY_SCOPE, value.id).apply() }

    override var morning: MorningChoice
        get() = MorningChoice(prefs.getBoolean(KEY_DAILY, false), prefs.getBoolean(KEY_WEEKLY, false), prefs.getBoolean(KEY_MONTHLY, false))
        // Written at once: the worker reads it in its own time, perhaps in a new process.
        set(value) { prefs.edit().putBoolean(KEY_DAILY, value.daily).putBoolean(KEY_WEEKLY, value.weekly).putBoolean(KEY_MONTHLY, value.monthly).commit() }

    private companion object {
        const val KEY_MODEL = "model"
        const val KEY_SCOPE = "scope"
        const val KEY_DAILY = "morning_daily"
        const val KEY_WEEKLY = "morning_weekly"
        const val KEY_MONTHLY = "morning_monthly"
    }
}
