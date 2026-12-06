package codes.godwill.themis.data.settings

import codes.godwill.themis.ui.theme.FontChoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals

/** The typeface choice: the default until one is picked, then saved and read back. */
class AppearanceFontTest {

    private fun store(folder: File) = AppearanceStore(AppearanceStore.create { File(folder, "appearance.preferences_pb") })

    @Test fun `the typeface is the default until chosen, then saved and read back`() = runBlocking {
        val store = store(Files.createTempDirectory("themis-font").toFile())
        assertEquals(FontChoice.Default, store.current().font)
        val other = FontChoice.entries.first { it != FontChoice.Default }
        store.setFont(other)
        assertEquals(other, store.current().font)
        assertEquals(other, store.appearance.first().font, "and the flow the theme follows has it too")
    }
}
