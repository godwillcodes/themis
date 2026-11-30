package codes.godwill.themis.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import codes.godwill.themis.core.engine.OwnIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The owner's own accounts, registered during onboarding: the Absa account ending, the Airtel
 * Money number and the names their own money arrives under. Kept only on the phone, in app
 * storage that backup and device transfer exclude. Feeds [OwnIdentity] for transfer matching.
 */
class OwnIdentityStore(private val store: DataStore<Preferences>) {

    val identity: Flow<OwnIdentity> = store.data.map { prefs ->
        OwnIdentity(
            airtelNumber = prefs[AIRTEL]?.takeIf { it.isNotBlank() },
            absaEnding = prefs[ABSA]?.takeIf { it.isNotBlank() },
            names = prefs[NAMES]?.split(NAME_SEPARATOR)?.filter { it.isNotBlank() }.orEmpty(),
        )
    }

    suspend fun current(): OwnIdentity = identity.first()

    /** True once onboarding has asked for the owner's accounts, whether answered or skipped. Asked once only. */
    val asked: Flow<Boolean> = store.data.map { prefs -> prefs[ASKED] == true }

    /** The owner skipped the accounts question. They can still set them later. */
    suspend fun markAsked() {
        store.edit { prefs -> prefs[ASKED] = true }
    }

    /**
     * Replaces the whole identity. The Absa ending keeps digits only; names are trimmed and
     * de-duplicated, keeping their order; blank values are cleared.
     */
    suspend fun set(identity: OwnIdentity) {
        val ending = identity.absaEnding?.filter { it.isDigit() }.orEmpty()
        val airtel = identity.airtelNumber?.trim().orEmpty()
        val names = identity.names.map { it.trim().replace(NAME_SEPARATOR, " ") }.filter { it.isNotEmpty() }.distinct()
        store.edit { prefs ->
            if (airtel.isEmpty()) prefs.remove(AIRTEL) else prefs[AIRTEL] = airtel
            if (ending.isEmpty()) prefs.remove(ABSA) else prefs[ABSA] = ending
            if (names.isEmpty()) prefs.remove(NAMES) else prefs[NAMES] = names.joinToString(NAME_SEPARATOR)
            prefs[ASKED] = true
        }
    }

    companion object {
        const val FILE_NAME = "own-identity"
        private const val NAME_SEPARATOR = "\n"
        private val AIRTEL = stringPreferencesKey("own.airtel.number")
        private val ABSA = stringPreferencesKey("own.absa.ending")
        private val NAMES = stringPreferencesKey("own.names")
        private val ASKED = booleanPreferencesKey("own.asked")

        /** Call once per process: DataStore allows one instance per file. */
        fun forDevice(context: Context): OwnIdentityStore = OwnIdentityStore(
            PreferenceDataStoreFactory.create { context.applicationContext.preferencesDataStoreFile(FILE_NAME) },
        )
    }
}
