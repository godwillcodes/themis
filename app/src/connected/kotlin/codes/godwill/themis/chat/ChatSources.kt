package codes.godwill.themis.chat

import android.content.Context
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.data.GraphOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.YearMonth

/** What the chat's tools run on, read fresh from the phone's ledger for each question. */
object ChatSources {
    private const val LOAD_TIMEOUT_MS = 30_000L

    /**
     * The whole ledger, each entry's category, the owner's notes and labels, the category names,
     * and this month's recurring payments (found over the whole history). Null when it could not
     * be read in time.
     */
    suspend fun load(context: Context, nowMs: Long): ChatData? {
        val repository = (context.applicationContext as GraphOwner).graph.repository
        return withTimeoutOrNull(LOAD_TIMEOUT_MS) {
            val ledger = repository.ledger().first()
            val edits = repository.edits().first()
            val categories = HashMap<TransactionKey, String?>()
            val first = ledger.entries.minOfOrNull { it.occurredAtMs }
            val now = YearMonth.from(DigestPeriod.dateOf(nowMs))
            var m = first?.let { YearMonth.from(DigestPeriod.dateOf(it)) } ?: now
            while (!m.isAfter(now)) {
                repository.monthCategories(m).first().forEach { (k, v) -> categories[k] = v?.value }
                m = m.plusMonths(1)
            }
            val notes = HashMap<TransactionKey, String>()
            val labels = HashMap<TransactionKey, Set<String>>()
            for (e in ledger.entries) {
                val edit = edits.forEntry(e)
                edit.note?.let { notes[e.key] = it }
                if (edit.labels.isNotEmpty()) labels[e.key] = edit.labels
            }
            val detail = DigestDetail(ledger, categoryOf = { categories[it.key] }, notes = notes, labels = labels, categoryNames = repository.digestCategoryNames())
            // Recurring payments come from the insights; a chat without them still answers everything else.
            val recurring = if (ledger.entries.isEmpty()) {
                null
            } else {
                try {
                    repository.insights(now).first().recurring
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            ChatData(detail, nowMs, recurring)
        }
    }
}
