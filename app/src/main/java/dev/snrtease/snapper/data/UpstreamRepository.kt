package dev.snrtease.snapper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private const val UPSTREAM_DATASTORE_NAME = "snapper_upstream"

val Context.snapperUpstreamDataStore: DataStore<Preferences> by preferencesDataStore(
    name = UPSTREAM_DATASTORE_NAME,
)

/**
 * Private local DataStore repository for upstream selection and profile secrets.
 * Never logs links, UUIDs, passwords, or Reality keys.
 */
class UpstreamRepository(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settings: Flow<UpstreamSettings> = dataStore.data.map { preferences ->
        decodeSettings(preferences[UPSTREAM_KEY])
    }

    suspend fun setMode(mode: UpstreamMode) {
        updateSettings { it.copy(mode = mode) }
    }

    suspend fun setUsqueTransport(transport: UsqueTransport) {
        updateSettings { it.copy(usqueTransport = transport) }
    }

    suspend fun saveVless(profile: VlessProfile, selectMode: Boolean = true) {
        updateSettings { current ->
            current.copy(
                mode = if (selectMode) UpstreamMode.VLESS else current.mode,
                vless = profile,
            )
        }
    }

    suspend fun clearVless() {
        updateSettings { it.copy(vless = null) }
    }

    suspend fun saveSocks5(profile: Socks5Profile, selectMode: Boolean = true) {
        updateSettings { current ->
            current.copy(
                mode = if (selectMode) UpstreamMode.SOCKS5 else current.mode,
                socks5 = profile,
            )
        }
    }

    suspend fun clearSocks5() {
        updateSettings { it.copy(socks5 = null) }
    }

    private suspend fun updateSettings(transform: (UpstreamSettings) -> UpstreamSettings) {
        dataStore.edit { preferences ->
            val current = decodeSettings(preferences[UPSTREAM_KEY])
            val updated = transform(current)
            preferences[UPSTREAM_KEY] = json.encodeToString(UpstreamSettings.serializer(), updated)
        }
    }

    private fun decodeSettings(rawJson: String?): UpstreamSettings {
        if (rawJson.isNullOrBlank()) return UpstreamSettings()
        return try {
            json.decodeFromString(UpstreamSettings.serializer(), rawJson)
        } catch (_: SerializationException) {
            UpstreamSettings()
        } catch (_: IllegalArgumentException) {
            UpstreamSettings()
        }
    }

    companion object {
        private val UPSTREAM_KEY = stringPreferencesKey("upstream_settings_json")

        fun create(context: Context): UpstreamRepository =
            UpstreamRepository(context.snapperUpstreamDataStore)
    }
}
