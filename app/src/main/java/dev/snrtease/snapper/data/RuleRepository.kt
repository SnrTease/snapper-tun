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
import java.util.Locale

private const val DATASTORE_NAME = "snapper_rules"

val Context.snapperRulesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = DATASTORE_NAME,
)

@Serializable
data class RoutingRules(
    val selectedPackages: Set<String> = emptySet(),
    val customDomains: Set<String> = emptySet(),
    val blockIpv6: Boolean = false,
)

class RuleRepository(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val rules: Flow<RoutingRules> = dataStore.data.map { preferences ->
        decodeRules(preferences[RULES_KEY])
    }

    suspend fun addPackage(packageName: String): Boolean {
        val cleaned = packageName.trim()
        if (cleaned.isEmpty()) return false
        updateRules { current ->
            current.copy(selectedPackages = current.selectedPackages + cleaned)
        }
        return true
    }

    suspend fun removePackage(packageName: String) {
        val cleaned = packageName.trim()
        if (cleaned.isEmpty()) return
        updateRules { current ->
            current.copy(selectedPackages = current.selectedPackages - cleaned)
        }
    }

    suspend fun replacePackages(packages: Collection<String>) {
        val cleaned = packages.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        updateRules { current ->
            current.copy(selectedPackages = cleaned)
        }
    }

    suspend fun togglePackage(packageName: String): Boolean {
        val cleaned = packageName.trim()
        if (cleaned.isEmpty()) return false
        updateRules { current ->
            val updated = if (cleaned in current.selectedPackages) {
                current.selectedPackages - cleaned
            } else {
                current.selectedPackages + cleaned
            }
            current.copy(selectedPackages = updated)
        }
        return true
    }

    suspend fun addDomain(rawDomain: String): Boolean {
        val normalized = DomainNormalizer.normalize(rawDomain) ?: return false
        updateRules { current ->
            current.copy(customDomains = current.customDomains + normalized)
        }
        return true
    }

    suspend fun removeDomain(rawDomain: String) {
        val normalized = DomainNormalizer.normalize(rawDomain)
            ?: rawDomain.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return
        updateRules { current ->
            current.copy(customDomains = current.customDomains - normalized)
        }
    }

    suspend fun replaceDomains(domains: Collection<String>): Set<String> {
        val normalized = domains.mapNotNull { DomainNormalizer.normalize(it) }.toSet()
        updateRules { current ->
            current.copy(customDomains = normalized)
        }
        return normalized
    }

    suspend fun toggleDomain(rawDomain: String): Boolean {
        val normalized = DomainNormalizer.normalize(rawDomain) ?: return false
        updateRules { current ->
            val updated = if (normalized in current.customDomains) {
                current.customDomains - normalized
            } else {
                current.customDomains + normalized
            }
            current.copy(customDomains = updated)
        }
        return true
    }

    suspend fun setBlockIpv6(enabled: Boolean) {
        updateRules { current ->
            current.copy(blockIpv6 = enabled)
        }
    }

    suspend fun toggleBlockIpv6(): Boolean {
        var nextValue = false
        updateRules { current ->
            nextValue = !current.blockIpv6
            current.copy(blockIpv6 = nextValue)
        }
        return nextValue
    }

    private suspend fun updateRules(transform: (RoutingRules) -> RoutingRules) {
        dataStore.edit { preferences ->
            val current = decodeRules(preferences[RULES_KEY])
            val updated = transform(current)
            val canonical = updated.copy(
                selectedPackages = updated.selectedPackages.sorted().toSet(),
                customDomains = updated.customDomains.sorted().toSet(),
            )
            preferences[RULES_KEY] = json.encodeToString(RoutingRules.serializer(), canonical)
        }
    }

    private fun decodeRules(rawJson: String?): RoutingRules {
        if (rawJson.isNullOrBlank()) return RoutingRules()
        return try {
            json.decodeFromString(RoutingRules.serializer(), rawJson)
        } catch (_: SerializationException) {
            RoutingRules()
        } catch (_: IllegalArgumentException) {
            RoutingRules()
        }
    }

    companion object {
        private val RULES_KEY = stringPreferencesKey("routing_rules_json")

        fun create(context: Context): RuleRepository =
            RuleRepository(context.snapperRulesDataStore)
    }
}
