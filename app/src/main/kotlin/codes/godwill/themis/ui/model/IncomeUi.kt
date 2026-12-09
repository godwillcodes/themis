package codes.godwill.themis.ui.model

import codes.godwill.themis.core.income.IncomeSourcesView

/** One payer's line of "Where your money came from": "KSh 184,000 from Acme Limited, 2 payments". */
data class IncomeSourceUi(
    /** The printed name; null on the unnamed line. Shown through displayName. */
    val payer: String?,
    val total: UiMoney,
    val count: Int,
    /** The entries behind the line, so it can open them. */
    val keys: List<String>,
) {
    override fun toString(): String = "IncomeSourceUi(named=${payer != null}, $count)"
}

/**
 * The month's income by payer, from core IncomeSources: named payers largest first, then the income
 * whose texts name nobody. The lines add up to the month's money in.
 */
data class IncomeSourcesUi(val total: UiMoney, val lines: List<IncomeSourceUi>) {
    override fun toString(): String = "IncomeSourcesUi(${lines.size} lines)"

    companion object {
        fun of(v: IncomeSourcesView): IncomeSourcesUi? = if (v.isEmpty) null else IncomeSourcesUi(
            total = UiMoney(v.total.minorUnits, v.total.currency),
            lines = v.lines.map { s -> IncomeSourceUi(s.payer, UiMoney(s.total.minorUnits, s.total.currency), s.count, s.entries.map { it.value }) },
        )
    }
}
