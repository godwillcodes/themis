package codes.godwill.themis.ui.preview

import codes.godwill.themis.ui.components.CategorySpend
import codes.godwill.themis.ui.model.UiMoney

/** Made-up figures for the design system's previews and screenshots: round amounts, category families only. */
internal object SampleDesign {
    val spend = listOf(
        CategorySpend("Food", UiMoney.ksh(18_400), "food"),
        CategorySpend("Transport", UiMoney.ksh(9_650), "transport"),
        CategorySpend("Bills", UiMoney.ksh(7_200), "bills"),
        CategorySpend("Shopping", UiMoney.ksh(5_100), "shopping"),
        CategorySpend("People", UiMoney.ksh(4_000), "people"),
        CategorySpend("Other", UiMoney.ksh(3_900), "other"),
    )
    val spent: UiMoney = spend.fold(UiMoney.ZERO) { a, s -> a + s.amount }
    val received: UiMoney = UiMoney.ksh(85_000)
    val fees: UiMoney = UiMoney.ksh(25)
    val pending: UiMoney = UiMoney.ksh(640)
}
