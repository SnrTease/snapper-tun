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
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale

private const val SMART_DNS_DATASTORE_NAME = "snapper_smart_dns"

val Context.snapperSmartDnsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SMART_DNS_DATASTORE_NAME,
)

/**
 * Private local DataStore repository for user-configured Smart DNS profiles (`DoT` / `DoH`).
 * Contains zero hardcoded third-party DNS addresses.
 */
class SmartDnsRepository(
    private val dataStore: DataStore<Preferences>,
) {
    val profiles: Flow<List<SmartDnsProfile>> = dataStore.data.map { preferences ->
        decodeProfiles(preferences[PROFILES_KEY])
    }

    suspend fun saveProfile(profile: SmartDnsProfile) {
        val canonical = canonicalize(profile)
        updateProfiles { list ->
            val index = list.indexOfFirst { it.id == canonical.id }
            if (index >= 0) {
                list.toMutableList().apply { set(index, canonical) }
            } else {
                list + canonical
            }
        }
    }

    suspend fun deleteProfile(id: String) {
        updateProfiles { list -> list.filterNot { it.id == id } }
    }

    suspend fun toggleEnabled(id: String) {
        updateProfiles { list ->
            list.map { profile ->
                if (profile.id == id) profile.copy(enabled = !profile.enabled) else profile
            }
        }
    }

    suspend fun addDomain(id: String, rawDomain: String): Boolean {
        val normalized = DomainNormalizer.normalize(rawDomain) ?: return false
        updateProfiles { list ->
            list.map { profile ->
                if (profile.id == id) {
                    profile.copy(domains = (profile.domains + normalized).sorted().toSet())
                } else {
                    profile
                }
            }
        }
        return true
    }

    suspend fun removeDomain(id: String, rawDomain: String) {
        val normalized = DomainNormalizer.normalize(rawDomain)
            ?: rawDomain.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return
        updateProfiles { list ->
            list.map { profile ->
                if (profile.id == id) {
                    profile.copy(domains = (profile.domains - normalized).sorted().toSet())
                } else {
                    profile
                }
            }
        }
    }

    private suspend fun updateProfiles(transform: (List<SmartDnsProfile>) -> List<SmartDnsProfile>) {
        dataStore.edit { preferences ->
            val current = decodeProfiles(preferences[PROFILES_KEY])
            val updated = transform(current).map(::canonicalize)
            preferences[PROFILES_KEY] = profilesJson.encodeToString(
                ListSerializer(SmartDnsProfile.serializer()),
                updated,
            )
        }
    }

    private fun canonicalize(profile: SmartDnsProfile): SmartDnsProfile =
        profile.copy(
            name = profile.name.trim(),
            server = profile.server.trim(),
            note = profile.note.trim(),
            domains = profile.domains.mapNotNull { DomainNormalizer.normalize(it) }.sorted().toSet(),
        )

    companion object {
        private val PROFILES_KEY = stringPreferencesKey("smart_dns_profiles_json")

        private val profilesJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun decodeProfiles(rawJson: String?): List<SmartDnsProfile> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                profilesJson.decodeFromString(
                    ListSerializer(SmartDnsProfile.serializer()),
                    rawJson,
                )
            } catch (_: SerializationException) {
                emptyList()
            } catch (_: IllegalArgumentException) {
                emptyList()
            }
        }

        fun create(context: Context): SmartDnsRepository =
            SmartDnsRepository(context.snapperSmartDnsDataStore)
    }
}
