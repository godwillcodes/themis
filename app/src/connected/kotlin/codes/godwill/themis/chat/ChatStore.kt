package codes.godwill.themis.chat

import android.content.Context
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonError
import codes.godwill.themis.core.digest.JsonValue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Keeps the conversations, newest first. Blocking: called off the main thread. Tests use [InMemoryChatStore]. */
interface ChatStore {
    fun all(): List<ChatConversation>

    /** Adds or replaces [conversation]. Throws (an IOException) when it could not be kept. */
    fun save(conversation: ChatConversation)

    fun remove(id: String)

    fun clear()
}

class InMemoryChatStore(initial: List<ChatConversation> = emptyList()) : ChatStore {
    private val list = ArrayList(initial)
    @Synchronized override fun all(): List<ChatConversation> = list.sortedByDescending { it.updatedAtMs }
    @Synchronized override fun save(conversation: ChatConversation) {
        list.removeAll { it.id == conversation.id }
        list += conversation
    }
    @Synchronized override fun remove(id: String) { list.removeAll { it.id == id } }
    @Synchronized override fun clear() = list.clear()
}

/**
 * One JSON file in no-backup storage ([Context.getNoBackupFilesDir], which backup and device
 * transfer never copy), written through a temporary file renamed into place, like the digests.
 * At most [MAX_CONVERSATIONS] of the owner's conversations and [MAX_COACH_READINGS] coach readings, the oldest dropped first. A file that cannot be read
 * is treated as empty and removed. Holds the questions, the answers as the model wrote them and
 * the figures behind them (amounts and entry keys): never a key, never a request or a reply.
 */
class FileChatStore(private val file: File) : ChatStore {
    @Synchronized
    override fun all(): List<ChatConversation> = read().sortedByDescending { it.updatedAtMs }

    @Synchronized
    override fun save(conversation: ChatConversation) {
        val all = (read(strict = true).filter { it.id != conversation.id } + conversation).sortedByDescending { it.updatedAtMs }
        // The daily coach's readings are capped on their own, so two a day never push the owner's chats out.
        val (coach, own) = all.partition { it.id.startsWith(ChatStorage.COACH_ID_PREFIX) }
        write((own.take(MAX_CONVERSATIONS) + coach.take(MAX_COACH_READINGS)).sortedByDescending { it.updatedAtMs })
    }

    @Synchronized
    override fun remove(id: String) = write(read(strict = true).filter { it.id != id })

    @Synchronized
    override fun clear() {
        file.delete()
        File(file.path + ChatStorage.TEMP_SUFFIX).delete()
    }

    /**
     * The kept conversations. A file that is not a conversation list is read as empty (and is
     * replaced at the next save). With [strict], a file that could not be read just now (an I/O
     * error, or too long to read) throws instead, so a save never writes over every other chat.
     */
    private fun read(strict: Boolean = false): List<ChatConversation> {
        if (!file.exists()) return emptyList()
        return try {
            val text = file.readText(Charsets.UTF_8)
            if (text.length > MAX_READ_CHARS) throw IOException("too long")
            val root = Json.parse(text, MAX_READ_CHARS) as? JsonValue.Obj ?: throw JsonError("not_object")
            (root.fields["conversations"] as? JsonValue.Arr)?.items.orEmpty().mapNotNull(::decode)
        } catch (_: JsonError) {
            emptyList()
        } catch (e: IOException) {
            if (strict) throw e
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun write(list: List<ChatConversation>) {
        if (list.isEmpty()) {
            clear()
            return
        }
        // The newest conversations that fit in [MAX_FILE_CHARS]; the oldest give way.
        val encoded = list.map { Json.render(encode(it)) }
        val kept = ArrayList<String>()
        var size = 0
        for (c in encoded) {
            if (size + c.length + 1 > MAX_FILE_CHARS) break
            kept += c
            size += c.length + 1
        }
        if (kept.isEmpty()) throw IOException("not kept")
        val text = "{\"schema\":" + Json.render(Json.str(SCHEMA)) + ",\"conversations\":[" + kept.joinToString(",") + "]}"
        val temp = File(file.path + ChatStorage.TEMP_SUFFIX)
        FileOutputStream(temp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("not kept")
        }
    }

    companion object {
        const val SCHEMA = "themis.chat.v1"
        const val MAX_CONVERSATIONS = 50

        /** The daily coach's readings kept, apart from [MAX_CONVERSATIONS]: a week of evenings and mornings. */
        const val MAX_COACH_READINGS = 14

        /** The most exchanges kept in one conversation; the oldest go first. */
        const val MAX_EXCHANGES = 200
        const val MAX_FILE_CHARS = 8 * 1024 * 1024

        /** Reading allows more than writing makes, so a file is never too long to read back. */
        const val MAX_READ_CHARS = 2 * MAX_FILE_CHARS

        /** The most entries kept behind one figure, the newest; a longer list is cut on saving. */
        const val MAX_FIGURE_ENTRIES = 1_000

        private val byPath = HashMap<String, FileChatStore>()

        /**
         * One store per file in the process, so the chat page and the daily coach's worker share
         * its lock and neither save drops the other's conversation.
         */
        @Synchronized
        fun forDevice(context: Context): FileChatStore {
            val f = File(context.noBackupFilesDir, ChatStorage.CONVERSATIONS_FILE)
            return byPath.getOrPut(f.absolutePath) { FileChatStore(f) }
        }

        internal fun encode(c: ChatConversation): JsonValue = Json.obj(
            "id" to Json.str(c.id),
            "created" to Json.str(c.createdAtMs.toString()),
            "exchanges" to JsonValue.Arr(
                c.exchanges.takeLast(MAX_EXCHANGES).map { x ->
                    val f = linkedMapOf<String, JsonValue>("q" to Json.str(x.question), "at" to Json.str(x.askedAtMs.toString()))
                    x.answer?.let { f["a"] = Json.str(it) }
                    x.problem?.let { f["problem"] = Json.str(it) }
                    x.modelId?.let { f["model"] = Json.str(it) }
                    x.costMicroUsd?.let { f["cost"] = Json.str(it.toString()) }
                    f["tools"] = Json.num(x.toolCalls.toLong())
                    if (x.totalsOnly) f["totals"] = JsonValue.Bool(true)
                    if (x.actions.isNotEmpty()) f["actions"] = JsonValue.Arr(x.actions.map(ChatAction::encode))
                    JsonValue.Obj(f)
                },
            ),
            // Only the figures the kept answers use: the rest were seen by the model once and never again.
            "book" to FigureBook.encode(c.book.keeping(usedRefs(c.exchanges.takeLast(MAX_EXCHANGES)), MAX_FIGURE_ENTRIES)),
        )

        private fun usedRefs(exchanges: List<ChatExchange>): Set<String> = exchanges.mapNotNull { it.answer }.flatMap { a ->
            ChatAnswer.REFERENCE.findAll(a).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        }.toSet()

        internal fun decode(v: JsonValue): ChatConversation? {
            val o = (v as? JsonValue.Obj)?.fields ?: return null
            fun s(m: Map<String, JsonValue>, k: String) = (m[k] as? JsonValue.Str)?.value
            val id = s(o, "id") ?: return null
            val exchanges = (o["exchanges"] as? JsonValue.Arr)?.items.orEmpty().mapNotNull { item ->
                val x = (item as? JsonValue.Obj)?.fields ?: return@mapNotNull null
                ChatExchange(
                    question = s(x, "q") ?: return@mapNotNull null,
                    askedAtMs = s(x, "at")?.toLongOrNull() ?: return@mapNotNull null,
                    answer = s(x, "a"),
                    problem = s(x, "problem"),
                    modelId = s(x, "model"),
                    costMicroUsd = s(x, "cost")?.toLongOrNull(),
                    toolCalls = (x["tools"] as? JsonValue.Num)?.text?.toIntOrNull() ?: 0,
                    totalsOnly = (x["totals"] as? JsonValue.Bool)?.value == true,
                    actions = (x["actions"] as? JsonValue.Arr)?.items.orEmpty().mapNotNull(ChatAction::decode),
                )
            }
            if (exchanges.isEmpty()) return null
            return ChatConversation(id, s(o, "created")?.toLongOrNull() ?: 0L, exchanges, FigureBook.decode(o["book"]))
        }
    }
}

/**
 * Whether the owner agreed to what the chat sends. [consented] is the agreement shown in totals
 * only; [consentedFull] the one shown in full detail, which names the whole ledger, the changes the
 * chat can make and the daily coach. Agreeing in totals only does not cover full detail: switching
 * to it asks again. Tests use [InMemoryChatPreferences].
 */
interface ChatPreferences {
    var consented: Boolean
    var consentedFull: Boolean

    fun consented(scope: DigestScope): Boolean = if (scope == DigestScope.FULL_DETAIL) consentedFull else consented
}

class InMemoryChatPreferences(override var consented: Boolean = false, override var consentedFull: Boolean = consented) : ChatPreferences

class SharedChatPreferences(context: Context) : ChatPreferences {
    private val prefs = context.getSharedPreferences(ChatStorage.PREFERENCES, Context.MODE_PRIVATE)

    override var consented: Boolean
        get() = prefs.getBoolean(KEY_CONSENT, false)
        set(value) { prefs.edit().putBoolean(KEY_CONSENT, value).commit() }

    override var consentedFull: Boolean
        get() = prefs.getBoolean(KEY_CONSENT_FULL, false)
        set(value) { prefs.edit().putBoolean(KEY_CONSENT_FULL, value).commit() }

    private companion object {
        const val KEY_CONSENT = "consented.v2"
        // v3: full detail now also sends where each payment happened (when places are kept), so it is asked again.
        const val KEY_CONSENT_FULL = "consented.full.v3"
    }
}
