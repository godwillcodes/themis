package codes.godwill.themis.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.components.AppearanceSection
import codes.godwill.themis.ui.components.CategoryBreakdown
import codes.godwill.themis.ui.components.CategoryChip
import codes.godwill.themis.ui.components.CategoryTile
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ErrorState
import codes.godwill.themis.ui.components.MonthHeroCard
import codes.godwill.themis.ui.components.MorphingLoader
import codes.godwill.themis.ui.components.ProviderMonogram
import codes.godwill.themis.ui.components.SpendingOverview
import codes.godwill.themis.ui.components.ThemisWordmark
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.ThemisIcons

/** Previews of the design system's signature components, with made-up data (SampleDesign). */

@ThemisPreviews
@Composable
private fun HeroPreview() = PreviewSurface {
    MonthHeroCard("November", SampleDesign.spent, SampleDesign.received, SampleDesign.fees, pending = SampleDesign.pending, onOpenSpent = {})
}

@ThemisPreviews
@Composable
private fun SpendingPreview() = PreviewSurface {
    SpendingOverview(SampleDesign.spend.take(4), SampleDesign.spent)
    CategoryBreakdown(SampleDesign.spend)
}

@ThemisPreviews
@Composable
private fun CategoryPreview() = PreviewSurface {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryChip("Groceries", selected = true, onClick = {})
        CategoryChip("Fuel", selected = false, onClick = {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CategoryTile("Food", Modifier.weight(1f), SampleDesign.spend[0].amount, onClick = {})
        CategoryTile("Transport", Modifier.weight(1f), SampleDesign.spend[1].amount, onClick = {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { AccountUi.entries.forEach { ProviderMonogram(it, size = 28.dp) } }
}

@ThemisPreviews
@Composable
private fun StatesPreview() = PreviewSurface {
    EmptyState(ThemisIcons.Inbox, "Nothing here yet", "Your first payment will land here.")
    ErrorState("That didn't go through", "Nothing was lost. Give it another go?", "Try again", onAction = {})
    MorphingLoader()
}

@ThemisPreviews
@Composable
private fun BrandPreview() = PreviewSurface {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { ThemisWordmark(animateIn = true) }
}

@ThemisPreviews
@Composable
private fun AppearancePreview() = PreviewSurface { AppearanceSection(Appearance(), {}, {}, {}) }
