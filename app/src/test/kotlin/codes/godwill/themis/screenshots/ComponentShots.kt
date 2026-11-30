package codes.godwill.themis.screenshots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.components.AppearanceSection
import codes.godwill.themis.ui.components.CategoryBreakdown
import codes.godwill.themis.ui.components.CategoryChip
import codes.godwill.themis.ui.components.CategoryTile
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ErrorState
import codes.godwill.themis.ui.components.LoadingSkeleton
import codes.godwill.themis.ui.components.MonthHeroCard
import codes.godwill.themis.ui.components.MorphingLoader
import codes.godwill.themis.ui.components.ProviderMonogram
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.SpendingOverview
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.components.ThemisWordmark
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.drawThemisMark
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.BrandColors
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisIcons
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every signature component with made-up data, light and dark (Ink), plus large text. Files under components/ and brand/. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class ComponentShots {
    @get:Rule val compose = createEmptyComposeRule()

    private fun both(name: String, content: @Composable () -> Unit) {
        compose.shoot("components/${name}_light", Device.COMPONENT, content = content)
        compose.shoot("components/${name}_dark", Device.COMPONENT, dark = true, content = content)
    }

    @Composable private fun Pad(content: @Composable () -> Unit) = Box(Modifier.padding(16.dp)) { content() }

    @Test fun hero() {
        for (skin in Skin.entries) for (dark in listOf(false, true)) {
            compose.shoot("components/hero_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", Device.COMPONENT, dark = dark, skin = skin) {
                Pad { MonthHeroCard("November", sampleSpendTotal, UiMoney.ksh(85_000), UiMoney.ksh(25), pending = UiMoney.ksh(640), onOpenSpent = {}) }
            }
        }
        compose.shoot("components/hero_font_2x", Device.COMPONENT, fontScale = 2f) {
            Pad { MonthHeroCard("November", sampleSpendTotal, UiMoney.ksh(85_000), UiMoney.ksh(25)) }
        }
    }

    @Test fun charts() = both("charts") {
        Column(Modifier.padding(16.dp)) {
            SectionHeader("Where it went", trailing = "Food took the crown")
            SpendingOverview(sampleSpend, sampleSpendTotal)
            SectionHeader("By category")
            CategoryBreakdown(sampleSpend)
        }
    }

    @Test fun chartsWide() = compose.shoot("components/charts_wide", Device.INNER) {
        Pad { SpendingOverview(sampleSpend, sampleSpendTotal, wide = true) }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Test fun categories() = both("categories") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CategoryChip("Groceries", selected = true, onClick = {})
                CategoryChip("Ride-hailing", selected = false, onClick = {})
                CategoryChip("Electricity", selected = false, onClick = {})
                CategoryChip("Family", selected = false, onClick = {})
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CategoryTile("Food", Modifier.weight(1f), UiMoney.ksh(18_400), onClick = {})
                CategoryTile("Transport", Modifier.weight(1f), UiMoney.ksh(9_650), onClick = {})
                CategoryTile("Health", Modifier.weight(1f), UiMoney.ksh(2_300), onClick = {})
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AccountUi.entries.forEach { ProviderMonogram(it, size = 32.dp) }
            }
        }
    }

    @Test fun rows() = both("rows") {
        Column { SampleData.rows.take(8).forEachIndexed { i, r -> TransactionRow(r, onClick = {}, selected = i == 2) } }
    }

    @Test fun rowsLargeText() = compose.shoot("components/rows_font_2x", Device.COMPONENT, fontScale = 2f) {
        Column { SampleData.rows.take(3).forEach { TransactionRow(it, onClick = {}) } }
    }

    @Test fun states() = both("states") {
        Column {
            EmptyState(ThemisIcons.Inbox, "Nothing here yet", "Your first payment will land here.")
            ErrorState("That didn't go through", "Nothing was lost. Give it another go?", "Try again", onAction = {})
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                MorphingLoader(size = 48.dp)
                MorphingLoader(size = 32.dp)
            }
        }
    }

    @Test fun loading() = both("loading") { LoadingSkeleton(rows = 4) }

    @Test fun appearance() = both("appearance") {
        Column(Modifier.padding(vertical = 16.dp)) {
            SectionHeader("Look and feel")
            AppearanceSection(Appearance(mode = ThemeMode.SYSTEM, skin = Skin.INK), {}, {}, {})
        }
    }

    @Test fun brand() {
        both("wordmark") {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                ThemisWordmark()
                ThemisWordmark(style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ThemisMark(size = 24.dp); ThemisMark(size = 48.dp); ThemisMark(size = 96.dp)
                }
            }
        }
        // The launcher icon in a circle and a squircle mask, and the themed (monochrome) version.
        compose.shoot("brand/launcher_icon", Device.COMPONENT) {
            Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for (shape in listOf(CircleShape, RoundedCornerShape(36.dp))) {
                    Box(Modifier.size(144.dp).clip(shape)) {
                        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.size(144.dp))
                        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(144.dp))
                    }
                }
                Box(Modifier.size(144.dp).clip(CircleShape).padding(0.dp)) {
                    Box(Modifier.size(144.dp).clip(CircleShape).then(Modifier.padding(0.dp))) {
                        androidx.compose.foundation.Canvas(Modifier.size(144.dp)) { drawCircle(Color(0xFFDCE6F2)) }
                        Image(painterResource(R.drawable.ic_launcher_monochrome), null, Modifier.size(144.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF1B3A5C)))
                    }
                }
            }
        }
        // The splash: its first, middle and last frames (the beam settling), light then dark.
        for (dark in listOf(false, true)) {
            compose.shoot("brand/splash_${if (dark) "dark" else "light"}", Device.COMPONENT, dark = dark) {
                val bg = if (dark) Color(0xFF151110) else Color(BrandColors.RED)
                val mark = if (dark) Color(0xFFFF6A5C) else Color.White
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (tilt in listOf(-14f, 9f, -4f, 0f)) {
                        androidx.compose.foundation.Canvas(Modifier.size(width = 88.dp, height = 160.dp).clip(RoundedCornerShape(16.dp))) {
                            drawRect(bg)
                            val s = 64.dp.toPx()
                            val left = (size.width - s) / 2
                            val top = (size.height - s) / 2
                            inset(left, top, size.width - left - s, size.height - top - s) { drawThemisMark(mark, tilt) }
                        }
                    }
                    // The real splash drawable (res/drawable/splash_mark.xml), level.
                    Box(Modifier.size(width = 88.dp, height = 160.dp).clip(RoundedCornerShape(16.dp)).background(bg), contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.splash_mark), null, Modifier.size(132.dp))
                    }
                }
            }
        }
    }
}

