package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.components.MonthHeroCard
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.SpendingOverview
import codes.godwill.themis.ui.components.ThemisWordmark
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleDesign
import codes.godwill.themis.ui.theme.Spacing

/** Made-up spending by category for the charts (the debug build's SampleDesign). */
val sampleSpend = SampleDesign.spend
val sampleSpendTotal: UiMoney = SampleDesign.spent

/** The month as the design system draws it: wordmark, hero, where it went, the latest entries. */
@Composable
fun BoardHome(wide: Boolean = false, rows: Int = 5) {
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x2), verticalAlignment = Alignment.CenterVertically) {
            ThemisWordmark(style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            Text("November", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        MonthHeroCard(
            monthName = "November",
            spent = sampleSpendTotal,
            received = UiMoney.ksh(85_000),
            fees = UiMoney.ksh(25),
            pending = UiMoney.ksh(640),
            onOpenSpent = {}, onOpenReceived = {}, onOpenFees = {},
            modifier = Modifier.padding(horizontal = Spacing.x2),
        )
        SectionHeader("Where it went", trailing = "Food took the crown")
        SpendingOverview(sampleSpend.take(4), sampleSpendTotal, Modifier.padding(horizontal = Spacing.x2), wide = wide)
        SectionHeader("Latest")
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            SampleData.rows.take(rows).forEach { TransactionRow(it, onClick = {}) }
        }
        Spacer(Modifier.height(Spacing.x2))
    }
}

/** A transaction list on its own, with a day header. */
@Composable
fun BoardList() {
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        SampleData.overview.days.take(3).forEach { day ->
            SectionHeader(day.date.dayOfMonth.toString() + " " + day.date.month.name.lowercase().replaceFirstChar { it.uppercase() }, trailing = day.spent?.let { codes.godwill.themis.ui.format.MoneyFormat.format(it) })
            day.rows.forEachIndexed { i, r -> TransactionRow(r, onClick = {}, selected = i == 1 && day == SampleData.overview.days.first()) }
        }
    }
}
