package codes.godwill.themis.digest

import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.net.MessagesRequest
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * When the morning summaries run, in Nairobi time, whatever zone the phone is set to: made from
 * [GENERATE_AT], shown at [DELIVER_AT], and given up for the day at [GIVE_UP_AT].
 */
object MorningSchedule {
    val GENERATE_AT: LocalTime = LocalTime.of(7, 30)
    val DELIVER_AT: LocalTime = LocalTime.of(8, 0)
    val GIVE_UP_AT: LocalTime = LocalTime.of(11, 0)

    /** Runs of the daily work, the first included, before what is still failing is reported. */
    const val MAX_ATTEMPTS = 5

    /** The first [GENERATE_AT] strictly after [nowMs]. */
    fun nextGenerateAtMs(nowMs: Long): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
        var at = now.toLocalDate().atTime(GENERATE_AT).atZone(NAIROBI)
        if (!at.isAfter(now)) at = at.plusDays(1)
        return at.toInstant().toEpochMilli()
    }

    /** How long after [nowMs] the summaries of that Nairobi day are shown: until [DELIVER_AT], or at once after it. */
    fun deliverDelayMs(nowMs: Long): Long {
        val today = DigestPeriod.dateOf(nowMs)
        val at = today.atTime(DELIVER_AT).atZone(NAIROBI).toInstant().toEpochMilli()
        return maxOf(0L, at - nowMs)
    }

    /** True from [GIVE_UP_AT] on that Nairobi day: no call is made for it any more. */
    fun pastGiveUp(nowMs: Long): Boolean = !Instant.ofEpochMilli(nowMs).atZone(NAIROBI).toLocalTime().isBefore(GIVE_UP_AT)
}

/** Where one morning summary stands on its day. */
enum class MorningStatus(val id: String) {
    /** Made and kept. */
    SENT("sent"),

    /** The span had nothing to describe; no call was made. */
    NOTHING("nothing"),

    /**
     * A request went out and no outcome was recorded (the process ended while it waited). It may
     * have been answered and billed, so it is never sent again that day.
     */
    IN_FLIGHT("in_flight"),

    /** The server said it was busy or limited (it did not answer), or the phone could not read the key or the figures just now: tried again later that morning. */
    RETRY("retry"),

    /** Given up for the day; the owner is told once. */
    FAILED("failed"),
    ;

    companion object {
        fun byId(id: String?): MorningStatus? = entries.firstOrNull { it.id == id }
    }
}

/** Why a morning summary was given up. Carries no text from anywhere. */
enum class MorningProblem(val id: String) {
    NO_KEY("no_key"),
    KEY_UNREADABLE("key_unreadable"),
    KEY_REJECTED("key_rejected"),
    BILLING("billing"),
    SPEND_LIMIT("spend_limit"),
    NO_CONNECTION("no_connection"),
    TIMED_OUT("timed_out"),
    BUSY("busy"),
    REFUSED("refused"),
    MISSED("missed"),

    /** A request went out and its answer was never recorded: it may have been made and billed. */
    INTERRUPTED("interrupted"),
    ;

    companion object {
        fun byId(id: String?): MorningProblem? = entries.firstOrNull { it.id == id }

        fun of(p: DigestProblem): MorningProblem = when (p) {
            DigestProblem.KEY_REJECTED, DigestProblem.NOT_PERMITTED -> KEY_REJECTED
            DigestProblem.BILLING -> BILLING
            DigestProblem.SPEND_LIMIT -> SPEND_LIMIT
            DigestProblem.NO_CONNECTION -> NO_CONNECTION
            DigestProblem.TIMED_OUT -> TIMED_OUT
            DigestProblem.RATE_LIMITED, DigestProblem.OVERLOADED, DigestProblem.SERVER -> BUSY
            else -> REFUSED
        }
    }
}

/** One summary's state on [MorningDay.date]. */
data class MorningEntry(val status: MorningStatus, val problem: MorningProblem? = null, val digestId: String? = null)

/**
 * The morning summaries of one Nairobi day: each due one's state, and whether the owner has been
 * told. [lastFrom] carries over from day to day: for each kind, the first day of the latest span
 * that was sent or went out, so a clock set back never sends a span again.
 */
data class MorningDay(
    val date: LocalDate,
    val entries: Map<SummaryKind, MorningEntry> = emptyMap(),
    val notified: Boolean = false,
    val lastFrom: Map<SummaryKind, LocalDate> = emptyMap(),
) {
    override fun toString(): String = "MorningDay($date, ${entries.size})"
}

/** Keeps [MorningDay]. Tests use [InMemoryMorningState]. Blocking. */
interface MorningStateStore {
    /** The day last saved, or null. Throws when it cannot be read. */
    fun load(): MorningDay?
    fun save(day: MorningDay)
}

class InMemoryMorningState(var day: MorningDay? = null) : MorningStateStore {
    override fun load(): MorningDay? = day
    override fun save(day: MorningDay) { this.day = day }
}

/** One small JSON file in no-backup storage. A file that cannot be read is a day with nothing done. */
class FileMorningState(private val file: File) : MorningStateStore {
    @Synchronized
    override fun load(): MorningDay? {
        if (!file.exists()) return null
        return try {
            val f = (Json.parse(file.readText(Charsets.UTF_8)) as JsonValue.Obj).fields
            val entries = (f["entries"] as JsonValue.Obj).fields.mapNotNull { (k, v) ->
                val o = (v as JsonValue.Obj).fields
                val kind = SummaryKind.byId(k) ?: return@mapNotNull null
                val status = MorningStatus.byId((o["status"] as JsonValue.Str).value) ?: return@mapNotNull null
                kind to MorningEntry(status, MorningProblem.byId((o["problem"] as? JsonValue.Str)?.value), (o["digest"] as? JsonValue.Str)?.value)
            }.toMap()
            val lastFrom = (f["last_from"] as? JsonValue.Obj)?.fields.orEmpty().mapNotNull { (k, v) ->
                SummaryKind.byId(k)?.let { it to LocalDate.parse((v as JsonValue.Str).value) }
            }.toMap()
            MorningDay(LocalDate.parse((f["date"] as JsonValue.Str).value), entries, (f["notified"] as JsonValue.Bool).value, lastFrom)
        } catch (_: Exception) {
            // Damaged: the runner treats this as a day on which anything may already have been sent.
            throw IOException("unreadable")
        }
    }

    @Synchronized
    override fun save(day: MorningDay) {
        val entries = day.entries.entries.associate { (k, e) ->
            val o = linkedMapOf<String, JsonValue>("status" to Json.str(e.status.id))
            e.problem?.let { o["problem"] = Json.str(it.id) }
            e.digestId?.let { o["digest"] = Json.str(it) }
            k.id to JsonValue.Obj(o)
        }
        val lastFrom = day.lastFrom.entries.associate { (k, d) -> k.id to Json.str(d.toString()) as JsonValue }
        val text = Json.render(
            Json.obj(
                "date" to Json.str(day.date.toString()), "entries" to JsonValue.Obj(entries),
                "notified" to JsonValue.Bool(day.notified), "last_from" to JsonValue.Obj(lastFrom),
            ),
        )
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { s ->
                s.write(text.toByteArray(Charsets.UTF_8))
                s.fd.sync()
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
}

/** What one run of the morning work came to. */
sealed interface MorningResult {
    /** Something may still work later this morning: run again after the backoff. */
    data object Retry : MorningResult

    /** Nothing more to do today; [day] says what to tell the owner. */
    data class Finished(val day: MorningDay) : MorningResult
}

/**
 * The morning summaries' one run: for each summary due today that the owner turned on, the
 * payload in their "What the AI sees" scope, sent with their active key, checked and kept like a
 * digest from the page. Turning a summary on is the owner's standing consent to it; with all off,
 * nothing is read and nothing is sent.
 *
 * Never sends one summary twice in a day: each is marked in flight before its request, and one in
 * flight, sent, given up or with nothing to say is never sent again that day. Only what cannot
 * have been answered (the server said it was busy or limited, after the client's own one retry,
 * or the phone could not read the key or work out the figures) is tried again, until
 * [MorningSchedule.GIVE_UP_AT] or [MorningSchedule.MAX_ATTEMPTS]. A timeout or a lost
 * connection may have been answered and billed: given up, as on the page.
 */
class MorningRunner(
    private val keys: AiKeyVault,
    private val client: DigestClient,
    private val store: DigestStore,
    private val preferences: DigestPreferences,
    private val state: MorningStateStore,
    private val source: suspend (SummaryKind) -> DigestInputs?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** [attempt] counts from 1. */
    suspend fun run(attempt: Int): MorningResult {
        val now = clock()
        val today = DigestPeriod.dateOf(now)
        val choice = preferences.morning
        if (!choice.any) return MorningResult.Finished(MorningDay(today, notified = true))
        val due = DigestPeriod.due(today, choice.daily, choice.weekly, choice.monthly)
        var day = try {
            val saved = state.load()
            when {
                saved == null -> MorningDay(today)
                saved.date == today -> saved
                // A saved day after today: the clock has gone back. Anything may already have gone; send nothing.
                saved.date.isAfter(today) -> return MorningResult.Finished(MorningDay(today, notified = true))
                else -> MorningDay(today, lastFrom = saved.lastFrom)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A state that cannot be read may hide a summary already sent today: fail closed, send nothing more today.
            MorningDay(today, due.associateWith { MorningEntry(MorningStatus.IN_FLIGHT) }, notified = true).also { runCatching { state.save(it) } }
        }
        val giveUp = MorningSchedule.pastGiveUp(now)
        fun set(kind: SummaryKind, entry: MorningEntry) {
            day = day.copy(entries = day.entries + (kind to entry))
            state.save(day)
        }
        for (kind in due) {
            val current = day.entries[kind]?.status
            if (current != null && current != MorningStatus.RETRY) continue
            val from = DigestPeriod.of(kind, today).from
            // A span already sent or sent for (a clock gone forward and back): never again.
            // (Today's own retry of a span the server refused is not a resend: the server did not answer it.)
            if (current != MorningStatus.RETRY && day.lastFrom[kind]?.let { !from.isAfter(it) } == true) {
                set(kind, MorningEntry(MorningStatus.NOTHING))
                continue
            }
            if (giveUp) {
                set(kind, MorningEntry(MorningStatus.FAILED, day.entries[kind]?.problem ?: MorningProblem.MISSED))
                continue
            }
            val active = try {
                keys.list().active
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                set(kind, MorningEntry(MorningStatus.RETRY, MorningProblem.KEY_UNREADABLE))
                continue
            }
            if (active == null) {
                set(kind, MorningEntry(MorningStatus.FAILED, MorningProblem.NO_KEY))
                continue
            }
            val payload = try {
                source(kind)?.let { DigestPipeline.payloadOf(it, preferences.scope) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                set(kind, MorningEntry(MorningStatus.RETRY, MorningProblem.REFUSED))
                continue
            }
            if (payload == null) {
                set(kind, MorningEntry(MorningStatus.NOTHING))
                continue
            }
            val key = try {
                keys.read(active.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiKeyUnavailable) {
                set(kind, MorningEntry(MorningStatus.FAILED, MorningProblem.KEY_UNREADABLE))
                continue
            } catch (_: ApiKeyBusy) {
                set(kind, MorningEntry(MorningStatus.RETRY, MorningProblem.KEY_UNREADABLE))
                continue
            } catch (_: Exception) {
                set(kind, MorningEntry(MorningStatus.RETRY, MorningProblem.KEY_UNREADABLE))
                continue
            }
            if (key == null) {
                set(kind, MorningEntry(MorningStatus.FAILED, MorningProblem.NO_KEY))
                continue
            }
            val model = preferences.model
            // Marked before the request: if the process ends while it waits, it is never sent again.
            day = day.copy(lastFrom = day.lastFrom + (kind to from))
            set(kind, MorningEntry(MorningStatus.IN_FLIGHT))
            val result = try {
                client.send(MessagesRequest.body(payload, model), key)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DigestCallResult.Failed(DigestProblem.BAD_RESPONSE)
            }
            when (val outcome = DigestPipeline.outcome(payload, model, result, clock(), automatic = true)) {
                is DigestPipeline.Outcome.Made -> {
                    try {
                        store.save(outcome.digest)
                        set(kind, MorningEntry(MorningStatus.SENT, digestId = outcome.digest.id))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        set(kind, MorningEntry(MorningStatus.FAILED, MorningProblem.REFUSED))
                    }
                }
                is DigestPipeline.Outcome.Failed -> {
                    val problem = (outcome.failure as? DigestFailure.Call)?.problem
                    val retry = problem == DigestProblem.RATE_LIMITED || problem == DigestProblem.OVERLOADED || problem == DigestProblem.SERVER
                    set(kind, MorningEntry(if (retry) MorningStatus.RETRY else MorningStatus.FAILED, problem?.let(MorningProblem::of) ?: MorningProblem.REFUSED))
                }
            }
        }
        val waiting = day.entries.filterValues { it.status == MorningStatus.RETRY }
        if (waiting.isEmpty()) return MorningResult.Finished(day)
        if (attempt < MorningSchedule.MAX_ATTEMPTS && !MorningSchedule.pastGiveUp(clock())) return MorningResult.Retry
        for ((kind, e) in waiting) set(kind, e.copy(status = MorningStatus.FAILED))
        return MorningResult.Finished(day)
    }

    /** The summaries made today that the owner has not been told about, and the ones given up; marks the day told. */
    fun takeNews(store: DigestStore): Pair<List<StoredDigest>, List<Pair<SummaryKind, MorningProblem>>>? {
        val today = DigestPeriod.dateOf(clock())
        val day = runCatching { state.load() }.getOrNull()?.takeIf { it.date == today && !it.notified } ?: return null
        if (day.entries.values.any { it.status == MorningStatus.RETRY }) return null
        val ids = day.entries.values.mapNotNull { it.digestId }.toSet()
        val made = store.all().filter { it.id in ids }.sortedBy { it.kind.ordinal }
        // A request whose answer was never recorded is told too: it may have been made and billed.
        val failed = day.entries.filterValues { it.status == MorningStatus.FAILED || it.status == MorningStatus.IN_FLIGHT }
            .map { (k, e) -> k to if (e.status == MorningStatus.IN_FLIGHT) MorningProblem.INTERRUPTED else (e.problem ?: MorningProblem.REFUSED) }
        state.save(day.copy(notified = true))
        return made to failed
    }
}
