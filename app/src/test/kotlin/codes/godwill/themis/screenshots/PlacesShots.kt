package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.places.PlaceSource
import codes.godwill.themis.places.LocalPlaces
import codes.godwill.themis.places.PaymentPlaceCard
import codes.godwill.themis.places.PaymentPlaceUi
import codes.godwill.themis.places.PlacesActions
import codes.godwill.themis.places.PlacesEntry
import codes.godwill.themis.places.PlacesFeature
import codes.godwill.themis.places.PlacesScreen
import codes.godwill.themis.places.PlacesUi
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.screens.TransactionDetailScreen
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Where you paid": the transaction card, the page and the settings row. Made-up coordinates (a public square in Nairobi). Files under places/. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class PlacesShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val precise = PaymentPlaceUi(-1.286381, 36.817223, 7.2f, "gps", 4_000, PlaceSource.FRESH)
    private val recent = PaymentPlaceUi(-1.286381, 36.817223, 31f, "fused", -40_000, PlaceSource.RECENT)
    private val rough = PaymentPlaceUi(-1.286381, 36.817223, 640f, "network", 150_000, PlaceSource.APP_OPEN)

    private val pages = listOf(
        "off" to PlacesUi(),
        "needs_location" to PlacesUi(enabled = true),
        "needs_all_the_time" to PlacesUi(enabled = true, foreground = true, precise = true, saved = 0),
        "ready" to PlacesUi(enabled = true, foreground = true, precise = true, background = true, saved = 42),
        "approximate_location_off" to PlacesUi(enabled = true, foreground = true, precise = false, background = true, locationOn = false, saved = 3),
    )

    private fun light(dark: Boolean) = if (dark) "dark" else "light"

    /** The detail screen with the card in it, scrolled to the card. */
    @Composable
    private fun Detail(place: PaymentPlaceUi) {
        val feature = object : PlacesFeature {
            @Composable override fun SettingsEntry(onOpen: () -> Unit) = Unit
            @Composable override fun Page(onBack: () -> Unit) = Unit
            @Composable override fun DetailCard(entryKey: String) = PaymentPlaceCard(place, onOpenMaps = {})
        }
        CompositionLocalProvider(LocalPlaces provides feature) {
            val d = SampleData.details.values.first { it.row.category != null }
            TransactionDetailScreen(d, {}, {}, onBack = {}, scrollState = rememberScrollState(1_200))
        }
    }

    @Composable
    private fun Cards() = Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        PaymentPlaceCard(precise, onOpenMaps = {})
        PaymentPlaceCard(recent, onOpenMaps = {})
        PaymentPlaceCard(rough, onOpenMaps = {}, mapsMissing = true)
    }

    @Test fun cards() {
        for (dark in listOf(false, true)) compose.shoot("places/cards_outer_ink_${light(dark)}", dark = dark) { Cards() }
        compose.shoot("places/cards_outer_noir_dark", dark = true, skin = Skin.NOIR) { Cards() }
        compose.shoot("places/cards_outer_bold_light", skin = Skin.BOLD) { Cards() }
        compose.shoot("places/cards_inner_ink_light", Device.INNER) { Cards() }
        compose.shoot("places/cards_outer_ink_light_font2x", fontScale = 2f) { Cards() }
    }

    @Test fun detail() {
        for (dark in listOf(false, true)) compose.shoot("places/detail_outer_ink_${light(dark)}", dark = dark) { Detail(precise) }
        compose.shoot("places/detail_inner_ink_dark", Device.INNER, dark = true) { Detail(precise) }
        compose.shoot("places/detail_outer_ink_light_font2x", fontScale = 2f) { Detail(precise) }
    }

    /** Money in names who paid it ("From …"); with a place card under it the two stay apart. Shot at the top and scrolled down. */
    @Composable
    private fun PayerDetail(place: PaymentPlaceUi, scroll: Int) {
        val feature = object : PlacesFeature {
            @Composable override fun SettingsEntry(onOpen: () -> Unit) = Unit
            @Composable override fun Page(onBack: () -> Unit) = Unit
            @Composable override fun DetailCard(entryKey: String) = PaymentPlaceCard(place, onOpenMaps = {})
        }
        CompositionLocalProvider(LocalPlaces provides feature) {
            val d = SampleData.details.values.first { it.paidIn && it.payer != null }
            TransactionDetailScreen(d, {}, {}, onBack = {}, scrollState = rememberScrollState(scroll))
        }
    }

    @Test fun payerAndPlace() {
        for (dark in listOf(false, true)) {
            compose.shoot("places/detail_payer_place_top_outer_ink_${light(dark)}", dark = dark) { PayerDetail(precise, 0) }
            compose.shoot("places/detail_payer_place_outer_ink_${light(dark)}", dark = dark) { PayerDetail(precise, 900) }
        }
        compose.shoot("places/detail_payer_place_inner_ink_light", Device.INNER) { PayerDetail(precise, 600) }
        compose.shoot("places/detail_payer_place_outer_ink_light_font2x", fontScale = 2f) { PayerDetail(precise, 2_400) }
    }

    @Test fun page() {
        for ((name, ui) in pages) for (dark in listOf(false, true)) {
            compose.shoot("places/page_${name}_outer_ink_${light(dark)}", dark = dark) { PlacesScreen(ui, PlacesActions(), onBack = {}) }
        }
        compose.shoot("places/page_ready_outer_noir_dark", dark = true, skin = Skin.NOIR) { PlacesScreen(pages[3].second, PlacesActions(), onBack = {}) }
        compose.shoot("places/page_needs_all_the_time_inner_ink_light", Device.INNER) { PlacesScreen(pages[2].second, PlacesActions(), onBack = {}) }
        compose.shoot("places/page_ready_inner_ink_dark", Device.INNER, dark = true) { PlacesScreen(pages[3].second, PlacesActions(), onBack = {}) }
        compose.shoot("places/page_needs_all_the_time_outer_ink_light_font2x", fontScale = 2f) { PlacesScreen(pages[2].second, PlacesActions(), onBack = {}) }
    }

    @Test fun entry() {
        for (dark in listOf(false, true)) compose.shoot("places/entry_${light(dark)}", Device.COMPONENT, dark = dark) {
            Box(Modifier.padding(16.dp)) {
                Column { for ((_, ui) in pages) PlacesEntry(ui, onOpen = {}) }
            }
        }
    }
}
