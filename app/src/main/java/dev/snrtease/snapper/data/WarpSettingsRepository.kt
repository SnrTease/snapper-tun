package dev.snrtease.snapper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// Keeps the existing DataStore name and key so legacy saved preferences decode safely
// with `ignoreUnknownKeys = true` without crashing or losing the selected transport.
private const val WARP_SETTINGS_DATASTORE_NAME = "snapper_upstream"

val Context.snapperWarpSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = WARP_SETTINGS_DATASTORE_NAME,
)

@Serializable
enum class UsqueTransport {
    HTTP3,
    HTTP2,
}

@Serializable
data class WarpSettings(
    val usqueTransport: UsqueTransport = UsqueTransport.HTTP3,
)

/**
 * Minimal private DataStore repository for local `usque` transport preference (`HTTP/3` vs `HTTP/2`).
 */
class WarpSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) {
    val settings: Flow<WarpSettings> = dataStore.data.map { preferences ->
        decodeSettings(preferences[SETTINGS_KEY])
    }

    suspend fun setUsqueTransport(transport: UsqueTransport) {
        dataStore.edit { preferences ->
            val current = decodeSettings(preferences[SETTINGS_KEY])
            val updated = current.copy(usqueTransport = transport)
            preferences[SETTINGS_KEY] = settingsJson.encodeToString(WarpSettings.serializer(), updated)
        }
    }

    companion object {
        private val SETTINGS_KEY = stringPreferencesKey("upstream_settings_json")

        private val settingsJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun decodeSettings(rawJson: String?): WarpSettings {
            if (rawJson.isNullOrBlank()) return WarpSettings()
            return try {
                settingsJson.decodeFromString(WarpSettings.serializer(), rawJson)
            } catch (_: SerializationException) {
                WarpSettings()
            } catch (_: IllegalArgumentException) {
                WarpSettings()
            }
        }

        fun create(context: Context): WarpSettingsRepository =
            WarpSettingsRepository(context.snapperWarpSettingsDataStore)
    }
}
