package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.SenderParser

/** Every sender Themis reads, in one place. */
object Parsers {
    fun all(): List<SenderParser> = listOf(
        AirtelMoneyParser(),
        AbsaParser(),
        PesaLinkParser(),
        KenyaPowerParser(),
    )

    fun classifier(keyMaker: KeyMaker): Classifier = Classifier(all(), keyMaker)
}
