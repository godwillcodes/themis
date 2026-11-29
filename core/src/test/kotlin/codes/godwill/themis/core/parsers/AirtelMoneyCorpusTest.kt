package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.NAIROBI
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Runs the Airtel Money parser over the owner's real messages. Skipped wherever the
 * private settings file is absent. Prints template names and counts only.
 */
class AirtelMoneyCorpusTest {

    private val settings = PrivateCorpus.settings()

    private class Result(val message: RawMessage, val outcome: Outcome)

    private fun classified(): List<Result> {
        assumeTrue(settings != null, "No private settings on this machine.")
        val results = mutableListOf<Result>()
        PrivateCorpus.check("the Airtel Money messages classify") {
            val classifier = Classifier(listOf(AirtelMoneyParser()), KeyMaker(settings!!.keySecret))
            for (message in PrivateCorpus.load(settings)) {
                val classified = classifier.classify(message) ?: continue
                results += Result(message, classified.outcome)
            }
        }
        return results
    }

    @Test
    fun `every Airtel Money message is recognised and every event is complete`() {
        val results = classified()
        val events = results.mapNotNull { (it.outcome as? Outcome.Event)?.event }

        lateinit var byTemplate: Map<String, Int>
        lateinit var totals: Map<String, Int>
        PrivateCorpus.check("counting templates") {
            val names = results.mapNotNull {
                when (val o = it.outcome) {
                    is Outcome.Event -> o.event.template.value
                    is Outcome.Ignored -> o.template.value
                    is Outcome.Sensitive -> o.template.value
                    is Outcome.Unknown -> null
                }
            }
            byTemplate = names.groupingBy { it }.eachCount().toSortedMap()
            byTemplate.forEach { (name, count) -> println("$name: $count") }
            totals = sortedMapOf(
                "event" to events.size,
                "ignored" to results.count { it.outcome is Outcome.Ignored },
                "sensitive" to results.count { it.outcome is Outcome.Sensitive },
                "unknown" to results.count { it.outcome is Outcome.Unknown },
                "total" to results.size,
            )
            println("outcome totals: " + totals.entries.joinToString(" ") { "${it.key}=${it.value}" })
        }
        PrivateCorpus.pin(settings!!, "airtel.templates", byTemplate)
        PrivateCorpus.pin(settings, "airtel.outcomes", totals)

        PrivateCorpus.check("no Airtel Money message is unknown") {
            assertEquals(0, results.count { it.outcome is Outcome.Unknown })
        }
        PrivateCorpus.check("every money event has an amount") {
            assertTrue(events.all { it.amount != null })
        }
        PrivateCorpus.check("every money event has a balance, since every money template prints one") {
            assertTrue(events.all { it.balanceAfter != null })
        }
        PrivateCorpus.check("every event from a template that prints a date has a printed time") {
            assertTrue(events.filter { it.template.value != "airtel.airtime" }.all { it.printedTime != null })
        }
        PrivateCorpus.check("every event has a primary ID") {
            assertTrue(events.all { !it.primaryId.isNullOrEmpty() })
        }
        fun of(vararg templates: String) = events.filter { it.template.value in templates }
        PrivateCorpus.check("every template that prints a fee yields one") {
            assertTrue(
                of("airtel.send_to_person", "airtel.till_generic", "airtel.pay_account", "airtel.electricity")
                    .all { it.fee != null }
            )
        }
        PrivateCorpus.check("sends and airtime top-ups carry a number") {
            assertTrue(of("airtel.send_to_person", "airtel.airtime").all { it.counterpartyNumber != null })
        }
        PrivateCorpus.check("named templates carry a counterparty name") {
            assertTrue(
                of("airtel.send_to_person", "airtel.pay_account", "airtel.received", "airtel.electricity", "airtel.bundle")
                    .all { !it.counterpartyName.isNullOrBlank() }
            )
        }
        PrivateCorpus.check("account payments carry an account reference") {
            assertTrue(of("airtel.pay_account").all { !it.accountReference.isNullOrBlank() })
        }
        val secondIds = sortedMapOf<String, Int>()
        var tillPairs = 0
        PrivateCorpus.check("counting second IDs and till pairs") {
            events.groupBy { it.template.value }.toSortedMap().forEach { (name, list) ->
                secondIds[name] = list.count { it.secondaryId != null }
                println("airtel second id: $name ${list.count { it.secondaryId != null }} of ${list.size}")
            }
            val accountIds = of("airtel.pay_account").mapNotNull { it.primaryId }.toSet()
            val generic = of("airtel.till_generic")
            tillPairs = generic.count { it.primaryId in accountIds }
            println("airtel till pairs: $tillPairs of ${generic.size} generic till messages share an ID with an account payment")
        }
        PrivateCorpus.pin(settings, "airtel.second_ids", secondIds)
        PrivateCorpus.pin(settings, "airtel.till_pairs", mapOf("paired" to tillPairs))

        // A 12-hour time misread as 24-hour (or the reverse) would be 12 hours off. Phones store
        // a message within minutes of the time it prints.
        val dated = events.filter { it.printedTime != null }
        var withinSixHours = 0
        PrivateCorpus.check("comparing printed times with received times") {
            withinSixHours = dated.count { event ->
                val printed = event.printedTime!!.atZone(NAIROBI).toInstant().toEpochMilli()
                kotlin.math.abs(printed - event.receivedAtMs) <= 6 * 60 * 60 * 1000L
            }
        }
        println("outcome airtel times: $withinSixHours of ${dated.size} printed times are within 6 hours of the received time")
        PrivateCorpus.check("every printed time is within 6 hours of when the phone stored the message") {
            assertEquals(dated.size, withinSixHours)
        }
        PrivateCorpus.pin(settings, "airtel.times", mapOf("dated" to dated.size, "within_6h" to withinSixHours))
        PrivateCorpus.check("no bonus promotion becomes money received") {
            assertTrue(
                results.none {
                    it.outcome is Outcome.Event && it.message.body.contains("BONUS wallet", ignoreCase = true)
                }
            )
        }
    }

    @Test
    fun `printed dates are day first`() {
        val results = classified()
        val date = Regex("""(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})""")
        var firstAbove12 = 0
        var secondAbove12 = 0
        var dated = 0
        PrivateCorpus.check("counting date fields") {
            for (result in results) {
                val match = date.find(result.message.body) ?: continue
                dated++
                if (match.groupValues[1].toInt() > 12) firstAbove12++
                if (match.groupValues[2].toInt() > 12) secondAbove12++
            }
        }
        println("airtel dates: dated=$dated firstAbove12=$firstAbove12 secondAbove12=$secondAbove12")
        PrivateCorpus.pin(
            settings!!, "airtel.dates",
            mapOf("dated" to dated, "first_above_12" to firstAbove12, "second_above_12" to secondAbove12),
        )
        PrivateCorpus.check("some first numbers are above 12, so the day comes first") {
            assertTrue(firstAbove12 > 0)
        }
        PrivateCorpus.check("no second number is above 12, so the month comes second") {
            assertEquals(0, secondAbove12)
        }
    }
}
