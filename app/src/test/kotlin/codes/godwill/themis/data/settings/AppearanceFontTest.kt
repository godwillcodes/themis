package codes.godwill.themis.data.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.Skin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals

/**
 * The app has one typeface now. A typeface an earlier version saved (GEIST, INTER_TIGHT,
 * GOOGLE_SANS_FLEX, or anything else) is never read and never trips the app.
 */
class AppearanceFontTest {

    @Test fun `a typeface saved by an earlier version is ignored, and the rest of the appearance still reads`() = runBlocking {
        val folder = Files.createTempDirectory("themis-font").toFile()
        val data = AppearanceStore.create { File(folder, "appearance.preferences_pb") }
        for (old in listOf("GEIST", "INTER_TIGHT", "GOOGLE_SANS_FLEX", "NOT_A_FONT", "")) {
            data.edit { it[stringPreferencesKey("appearance.font")] = old }
            val store = AppearanceStore(data)
            assertEquals(Appearance(), store.current(), "an old typeface ($old) changes nothing")
            store.setSkin(Skin.NOIR)
            assertEquals(Skin.NOIR, store.appearance.first().skin, "and the other settings still save and read")
            store.setSkin(Skin.INK)
        }
    }
}
