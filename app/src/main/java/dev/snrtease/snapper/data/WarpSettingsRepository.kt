package dev.snrtease.snapper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.snrtease.snapper.config.DomainNormalizer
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
    val sniAddress: String = DEFAULT_SNI_ADDRESS,
) {
    companion object {
        const val DEFAULT_SNI_ADDRESS = "yandex.ru"
        const val ALT_SNI_CLOUDFLARE = "cloudflare.com"
        val SNI_PRESETS = listOf(DEFAULT_SNI_ADDRESS, ALT_SNI_CLOUDFLARE)
    }
}

/**
 * Minimal private DataStore repository for local `usque` settings (`HTTP/3` vs `HTTP/2`, SNI).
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

    suspend fun setSniAddress(rawDomain: String): String? {
        val normalized = DomainNormalizer.normalize(rawDomain) ?: return null
        dataStore.edit { preferences ->
            val current = decodeSettings(preferences[SETTINGS_KEY])
            val updated = current.copy(sniAddress = normalized)
            preferences[SETTINGS_KEY] = settingsJson.encodeToString(WarpSettings.serializer(), updated)
        }
        return normalized
    }

    companion object {
        private val SETTINGS_KEY = stringPreferencesKey("upstream_settings_json")

        private val settingsJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun decodeSettings(rawJson: String?): WarpSettings {
            if (rawJson.isNullOrBlank()) return WarpSettings()
            val decoded = try {
                settingsJson.decodeFromString(WarpSettings.serializer(), rawJson)
            } catch (_: SerializationException) {
                return WarpSettings()
            } catch (_: IllegalArgumentException) {
                return WarpSettings()
            }
            val safeSni = DomainNormalizer.normalize(decoded.sniAddress)
                ?: WarpSettings.DEFAULT_SNI_ADDRESS
            return decoded.copy(sniAddress = safeSni)
        }

        fun create(context: Context): WarpSettingsRepository =
            WarpSettingsRepository(context.snapperWarpSettingsDataStore)
    }
}
