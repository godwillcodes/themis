package codes.godwill.themis.data.settings

import android.app.UiModeManager
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import kotlinx.coroutines.flow.catch
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.FontChoice
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * How the app looks: light or dark ("Follow my phone" by default), the skin, "Match my
 * wallpaper" and the typeface (FontChoice.Default until the owner picks another). Holds
 * nothing private. Kept in app storage, which backup and device transfer already exclude
 * (data_extraction_rules.xml excludes every domain), like every other setting.
 *
 * An unknown stored value (a setting from a newer version, say), a damaged file or an
 * unreadable one reads as the default rather than failing.
 */
class AppearanceStore(private val store: DataStore<Preferences>) {

    val appearance: Flow<Appearance> = store.data.catch { e ->
        // A file that cannot be read at all (not merely damaged) shows the defaults.
        if (e is java.io.IOException) emit(emptyPreferences()) else throw e
    }.map { prefs ->
        Appearance(
            mode = prefs[MODE]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: ThemeMode.SYSTEM,
            skin = prefs[SKIN]?.let { v -> Skin.entries.firstOrNull { it.name == v } } ?: Skin.INK,
            matchWallpaper = prefs[WALLPAPER] ?: false,
            font = prefs[FONT]?.let { v -> FontChoice.entries.firstOrNull { it.name == v } } ?: FontChoice.Default,
        )
    }

    suspend fun current(): Appearance = appearance.first()

    suspend fun setMode(mode: ThemeMode) { store.edit { it[MODE] = mode.name } }

    suspend fun setSkin(skin: Skin) { store.edit { it[SKIN] = skin.name } }

    suspend fun setMatchWallpaper(on: Boolean) { store.edit { it[WALLPAPER] = on } }

    suspend fun setFont(font: FontChoice) { store.edit { it[FONT] = font.name } }

    companion object {
        const val FILE_NAME = "appearance"
        private val MODE = stringPreferencesKey("appearance.mode")
        private val SKIN = stringPreferencesKey("appearance.skin")
        private val WALLPAPER = booleanPreferencesKey("appearance.wallpaper")
        private val FONT = stringPreferencesKey("appearance.font")

        @Volatile private var instance: AppearanceStore? = null

        /**
         * A damaged file is replaced with the defaults rather than failing: the app reads this
         * before its first frame, and a crash there could only be cured by clearing its data.
         */
        fun create(file: () -> java.io.File): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = file,
        )

        /** The one store of the process: DataStore allows one instance per file. */
        fun forDevice(context: Context): AppearanceStore = instance ?: synchronized(this) {
            instance ?: AppearanceStore(create { context.applicationContext.preferencesDataStoreFile(FILE_NAME) }).also { instance = it }
        }
    }
}

/**
 * Tells the system the app's light or dark choice (UiModeManager.setApplicationNightMode,
 * Android 12 and later), which persists it for this app so the splash screen, the system bars and
 * the recent-apps preview match. A seam, so tests can check the mapping without the system service.
 */
fun interface NightModeSink {
    fun apply(mode: ThemeMode)

    companion object {
        fun of(context: Context): NightModeSink = NightModeSink { mode ->
            val manager = context.getSystemService(UiModeManager::class.java) ?: return@NightModeSink
            // A configuration change follows; MainActivity handles uiMode itself, so it is not recreated.
            runCatching { manager.setApplicationNightMode(mode.uiModeNight) }
        }
    }
}
