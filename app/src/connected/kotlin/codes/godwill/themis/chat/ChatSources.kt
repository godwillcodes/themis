package codes.godwill.themis.chat

import android.content.Context
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.CategoryChoice
import codes.godwill.themis.core.chat.ChatExtras
import codes.godwill.themis.core.chat.ChatReviewItem
import codes.godwill.themis.core.chat.ChatRule
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.data.ReviewEntry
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
    /**
     * What full detail adds: the owner's categories (built in and their own), their standing
     * rules, the review items and the display names, read from the same repositories as the screens.
     */
    private suspend fun extras(context: Context, ledger: codes.godwill.themis.core.engine.Ledger): ChatExtras {
        val graph = (context.applicationContext as GraphOwner).graph
        val store = graph.repository.categories
        val own = store.currentOwn()
        val categories = ChatExtras.BUILT_IN + own.active.map { o ->
            val group = o.parent?.let { CategoryTree.groupOf(it)?.name } ?: o.name
            CategoryChoice(o.id.value, o.name, group, own = true)
        }
        val names = HashMap<String, String>()
        for (e in ledger.entries) {
            val id = CounterpartyId.of(e) ?: continue
            e.counterpartyName?.let { names[id.value] = it }
        }
        val memory = store.currentMemory()
        val rules = memory.merchants.map { (cp, cat) -> ChatRule(cp.value, names[cp.value], null, cat.value) } +
            memory.people.filter { it.value.mode == PersonMode.ALWAYS_THIS && it.value.category != null }
                .map { (k, a) -> ChatRule(k.person.value, names[k.person.value], k.direction.name, a.category!!.value) }
        val review = graph.repository.reviewItems().first().filterIsInstance<ReviewEntry.Ledger>().map { r ->
            ChatReviewItem(r.item.id.value, r.item.reason.name, r.item.entries, r.resolvedByOwner)
        }
        return ChatExtras(categories = categories, rules = rules, review = review, aliases = graph.chatEdits.currentAliases(), payers = codes.godwill.themis.core.chat.PayerSource.Engine,
            balanceChecks = graph.repository.balanceChecks().first(),
            // Only what the owner chose to keep: with places off nothing is stored, so nothing is sent.
            places = codes.godwill.themis.core.places.PaymentPlaces.byEntry(ledger, graph.places.places().first()),
        )
    }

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
            val detail = DigestDetail(ledger, categoryOf = { categories[it.key] }, notes = notes, labels = labels, categoryNames = repository.digestCategoryNames(),
                // The balances the owner typed or confirmed, so the chat's balances are the cards' balances.
                anchors = repository.balanceAnchors().first(),
            )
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
            ChatData(detail, nowMs, recurring, extras = extras(context, ledger))
        }
    }
}
