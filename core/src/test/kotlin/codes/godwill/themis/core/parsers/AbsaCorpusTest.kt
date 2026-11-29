package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.RawMessage
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Runs the Absa parser over the owner's real messages. Skipped wherever the
 * private settings file is absent. Prints template names and counts only.
 */
class AbsaCorpusTest {

    private val settings = PrivateCorpus.settings()

    @Test
    fun `every Absa message in the corpus is recognised`() {
        assumeTrue(settings != null, "No private settings on this machine.")
        lateinit var messages: List<RawMessage>
        PrivateCorpus.check("the export loads") { messages = PrivateCorpus.load(settings!!) }

        val classifier = Classifier(listOf(AbsaParser()), KeyMaker(settings!!.keySecret))
        val outcomes = mutableListOf<Outcome>()
        PrivateCorpus.check("classification runs") {
            for (message in messages) classifier.classify(message)?.let { outcomes += it.outcome }
        }

        val byTemplate = sortedMapOf<String, Int>()
        for (outcome in outcomes) {
            val name = when (outcome) {
                is Outcome.Event -> outcome.event.template.value
                is Outcome.Ignored -> outcome.template.value
                is Outcome.Sensitive -> outcome.template.value
                is Outcome.Unknown -> "unknown"
            }
            byTemplate.merge(name, 1, Int::plus)
        }
        byTemplate.filterKeys { it.startsWith("absa.") }.forEach { (name, count) -> println("$name: $count") }

        val events = outcomes.filterIsInstance<Outcome.Event>().map { it.event }
        val unknown = outcomes.count { it is Outcome.Unknown }
        println(
            "outcome totals: messages=${outcomes.size} event=${events.size} " +
                "ignored=${outcomes.count { it is Outcome.Ignored }} " +
                "sensitive=${outcomes.count { it is Outcome.Sensitive }} unknown=$unknown",
        )

        val cards = events.filter { it.kind == EventKind.CARD_DEBIT }
        val cardStats = sortedMapOf(
            "total" to cards.size,
            "country_code" to cards.count { it.countryCode != null },
            "location" to cards.count { it.location != null },
            "counterparty" to cards.count { it.counterpartyName != null },
            "pending" to cards.count { it.status == codes.godwill.themis.core.EventStatus.PENDING },
            "foreign_currency" to cards.count { it.amount?.currency != "KES" },
            "account_reference" to cards.count { it.accountReference != null },
        )
        println("outcome card debits: " + cardStats.entries.joinToString(" ") { "${it.key}=${it.value}" })

        PrivateCorpus.pin(settings, "absa.templates", byTemplate)
        PrivateCorpus.pin(
            settings, "absa.outcomes",
            mapOf(
                "messages" to outcomes.size, "event" to events.size,
                "ignored" to outcomes.count { it is Outcome.Ignored },
                "sensitive" to outcomes.count { it is Outcome.Sensitive }, "unknown" to unknown,
            ),
        )
        PrivateCorpus.pin(settings, "absa.card_debits", cardStats)

        PrivateCorpus.check("no Absa message is unknown") { assertEquals(0, unknown) }
        PrivateCorpus.check("every money event has an amount") {
            assertTrue(events.all { it.amount != null })
        }
        PrivateCorpus.check("every card debit names a counterparty") {
            cards.forEach { assertNotNull(it.counterpartyName) }
        }
    }
}
