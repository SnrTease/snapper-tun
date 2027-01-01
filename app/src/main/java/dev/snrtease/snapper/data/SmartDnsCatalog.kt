package dev.snrtease.snapper.data

import dev.snrtease.snapper.config.DomainNormalizer
import dev.snrtease.snapper.config.SmartDnsParser
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

@Serializable
data class SmartDnsCatalogEntry(
    val id: String,
    val name: String,
    val protocol: SmartDnsProtocol,
    val server: String,
    val apps: Set<String> = emptySet(),
    val domains: Set<String> = emptySet(),
    val note: String = "",
    val verifiedAt: String = "",
) {
    /**
     * Converts this catalog entry to a user [SmartDnsProfile] that is **always disabled**
     * by default so third-party DNS servers are never activated automatically.
     */
    fun toDisabledProfile(): SmartDnsProfile = SmartDnsProfile(
        id = id,
        name = name,
        protocol = protocol,
        server = server,
        note = note,
        domains = domains,
        enabled = false,
    )
}

@Serializable
data class SmartDnsCatalog(
    val schemaVersion: Int = SmartDnsCatalogValidator.SUPPORTED_SCHEMA_VERSION,
    val updatedAt: String = "",
    val entries: List<SmartDnsCatalogEntry> = emptyList(),
)

sealed interface CatalogParseResult {
    data class Valid(
        val catalog: SmartDnsCatalog,
        val skippedCount: Int,
    ) : CatalogParseResult

    data class Invalid(val message: String) : CatalogParseResult
}

/**
 * Pure-JVM validator and parser for the external HTTPS Smart DNS JSON catalog.
 * Contains zero hardcoded third-party DNS server addresses.
 */
object SmartDnsCatalogValidator {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val MAX_ENTRIES = 100
    const val DEFAULT_CATALOG_URL =
        "https://raw.githubusercontent.com/SnrTease/snapper-tun/main/catalog/smart-dns.json"

    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun validateCatalogUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.host.isNullOrBlank()) return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        return uri.toASCIIString()
    }

    fun parseAndValidate(rawJson: String): CatalogParseResult {
        if (rawJson.isBlank()) {
            return CatalogParseResult.Invalid("Пустой JSON-каталог")
        }
        val root = try {
            json.parseToJsonElement(rawJson) as? JsonObject
                ?: return CatalogParseResult.Invalid("Ожидался JSON-объект каталога")
        } catch (_: SerializationException) {
            return CatalogParseResult.Invalid("Некорректный JSON-каталог")
        } catch (_: IllegalArgumentException) {
            return CatalogParseResult.Invalid("Некорректный JSON-каталог")
        }

        val schemaVersion = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: SUPPORTED_SCHEMA_VERSION
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return CatalogParseResult.Invalid("Неподдерживаемая версия схемы каталога: $schemaVersion")
        }

        val updatedAt = root["updatedAt"]?.let { element ->
            runCatching { element.jsonPrimitive.content.trim() }.getOrDefault("")
        }.orEmpty()

        val rawEntriesElement = root["entries"]
        if (rawEntriesElement == null) {
            return CatalogParseResult.Valid(
                catalog = SmartDnsCatalog(schemaVersion = schemaVersion, updatedAt = updatedAt, entries = emptyList()),
                skippedCount = 0,
            )
        }
        val rawEntries = rawEntriesElement as? JsonArray
            ?: return CatalogParseResult.Invalid("Поле entries должно быть массивом")

        val validEntries = mutableListOf<SmartDnsCatalogEntry>()
        val seenIds = mutableSetOf<String>()
        var skippedCount = 0

        for (item in rawEntries) {
            val obj = item as? JsonObject
            if (obj == null) {
                skippedCount++
                continue
            }
            val parsedEntry = validateEntry(obj)
            if (parsedEntry == null) {
                skippedCount++
                continue
            }
            if (!seenIds.add(parsedEntry.id) || validEntries.size >= MAX_ENTRIES) {
                skippedCount++
                continue
            }
            validEntries.add(parsedEntry)
        }

        return CatalogParseResult.Valid(
            catalog = SmartDnsCatalog(
                schemaVersion = schemaVersion,
                updatedAt = updatedAt,
                entries = validEntries,
            ),
            skippedCount = skippedCount,
        )
    }

    private fun validateEntry(obj: JsonObject): SmartDnsCatalogEntry? {
        val id = obj.stringOrNull("id")?.trim().orEmpty()
        if (id.isEmpty()) return null

        val name = obj.stringOrNull("name")?.trim().orEmpty()
        if (name.isEmpty()) return null

        val protocolRaw = obj.stringOrNull("protocol")?.trim()?.uppercase(Locale.ROOT) ?: return null
        val protocol = when (protocolRaw) {
            "DOT" -> SmartDnsProtocol.DOT
            "DOH" -> SmartDnsProtocol.DOH
            else -> return null
        }

        val rawServer = obj.stringOrNull("server")?.trim().orEmpty()
        val canonicalServer = when (val parsed = SmartDnsParser.parse(protocol, rawServer)) {
            is SmartDnsParser.ParseResult.Valid -> parsed.endpoint.canonicalServer
            is SmartDnsParser.ParseResult.Invalid -> return null
        }

        val rawDomains = obj["domains"] as? JsonArray ?: return null
        val domains = rawDomains.mapNotNull { element ->
            runCatching { element.jsonPrimitive.content }.getOrNull()
                ?.let { DomainNormalizer.normalize(it) }
        }.toSortedSet()
        if (domains.isEmpty()) return null

        val apps = (obj["apps"] as? JsonArray)?.mapNotNull { element ->
            runCatching { element.jsonPrimitive.content.trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
        }?.toSortedSet().orEmpty()

        val note = obj.stringOrNull("note")?.trim().orEmpty()
        val verifiedAt = obj.stringOrNull("verifiedAt")?.trim().orEmpty()

        return SmartDnsCatalogEntry(
            id = id,
            name = name,
            protocol = protocol,
            server = canonicalServer,
            apps = apps,
            domains = domains,
            note = note,
            verifiedAt = verifiedAt,
        )
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val element = this[key] ?: return null
        return runCatching {
            val primitive = element.jsonPrimitive
            if (primitive.isString) primitive.content else null
        }.getOrNull()
    }
}
