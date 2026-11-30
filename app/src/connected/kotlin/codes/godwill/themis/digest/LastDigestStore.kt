package codes.godwill.themis.digest

import android.content.Context
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The last digest the checks accepted, as the owner read it: each observation already filled
 * with the app's own exact figures. The model's raw reply is never kept, nor the payload.
 */
class StoredDigest(
    val observations: List<String>,
    val madeAtMs: Long,
    val modelId: String,
    /** The month it is about, "2026-11". */
    val month: String,
    /** How many of the model's observations the checks left out. */
    val dropped: Int,
    /** What the call cost, from the reply's own token counts; null when the reply gave none. */
    val costMicroUsd: Long?,
) {
    override fun toString(): String = "StoredDigest(observations=${observations.size}, hidden)"
}

/** Keeps [StoredDigest]. Tests use [InMemoryDigestStore]. Blocking: the controller calls it off the main thread. */
interface DigestStore {
    fun load(): StoredDigest?

    /** Throws (an IOException) when the digest could not be kept. */
    fun save(digest: StoredDigest)
    fun clear()
}

class InMemoryDigestStore(private var value: StoredDigest? = null) : DigestStore {
    override fun load(): StoredDigest? = value
    override fun save(digest: StoredDigest) { value = digest }
    override fun clear() { value = null }
}

/**
 * One small JSON file in no-backup storage, written through a temporary file renamed into place.
 * A file that cannot be read is treated as no digest and removed.
 */
class FileDigestStore(private val file: File) : DigestStore {

    @Synchronized
    override fun load(): StoredDigest? {
        if (!file.exists()) return null
        return try {
            val root = Json.parse(file.readText(Charsets.UTF_8)) as JsonValue.Obj
            val f = root.fields
            fun str(name: String) = (f[name] as JsonValue.Str).value
            fun long(name: String) = (f[name] as? JsonValue.Num)?.text?.toLong()
            require(long("v") == VERSION)
            StoredDigest(
                observations = (f["observations"] as JsonValue.Arr).items.map { (it as JsonValue.Str).value },
                madeAtMs = long("made_at_ms")!!,
                modelId = str("model"),
                month = str("month"),
                dropped = long("dropped")!!.toInt(),
                costMicroUsd = long("cost_micro_usd"),
            )
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    @Synchronized
    override fun save(digest: StoredDigest) {
        val fields = linkedMapOf<String, JsonValue>(
            "v" to Json.num(VERSION),
            "observations" to JsonValue.Arr(digest.observations.map { Json.str(it) }),
            "made_at_ms" to Json.num(digest.madeAtMs),
            "model" to Json.str(digest.modelId),
            "month" to Json.str(digest.month),
            "dropped" to Json.num(digest.dropped.toLong()),
        )
        digest.costMicroUsd?.let { fields["cost_micro_usd"] = Json.num(it) }
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(Json.render(JsonValue.Obj(fields)).toByteArray(Charsets.UTF_8))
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

    @Synchronized
    override fun clear() {
        file.delete()
        File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX).delete()
    }

    companion object {
        const val FILE_NAME = DigestStorage.DIGEST_FILE
        const val VERSION = 1L

        fun forDevice(context: Context) = FileDigestStore(File(context.noBackupFilesDir, FILE_NAME))
    }
}

/** The model the owner chose. Kept in the app's own preferences, which no backup copies. */
interface DigestPreferences {
    var model: DigestModel
}

class InMemoryDigestPreferences(override var model: DigestModel = DigestModel.DEFAULT) : DigestPreferences

class SharedDigestPreferences(context: Context) : DigestPreferences {
    private val prefs = context.getSharedPreferences(DigestStorage.PREFERENCES, Context.MODE_PRIVATE)

    override var model: DigestModel
        get() = DigestModel.byId(prefs.getString(KEY_MODEL, null))
        set(value) { prefs.edit().putString(KEY_MODEL, value.id).apply() }

    private companion object {
        const val KEY_MODEL = "model"
    }
}
