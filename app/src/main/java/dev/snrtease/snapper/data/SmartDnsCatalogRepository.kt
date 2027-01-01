package dev.snrtease.snapper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.snrtease.snapper.core.HttpsRedirectClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException

private const val SMART_DNS_CATALOG_DATASTORE_NAME = "snapper_smart_dns_catalog"

val Context.snapperSmartDnsCatalogDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SMART_DNS_CATALOG_DATASTORE_NAME,
)

@Serializable
data class SmartDnsCatalogCache(
    val catalogUrl: String = SmartDnsCatalogValidator.DEFAULT_CATALOG_URL,
    val catalog: SmartDnsCatalog = SmartDnsCatalog(),
    val lastFetchedAtEpochMs: Long = 0L,
    val lastSkippedCount: Int = 0,
)

sealed interface CatalogRefreshResult {
    data class Success(
        val catalog: SmartDnsCatalog,
        val skippedCount: Int,
        val fetchedAtEpochMs: Long,
    ) : CatalogRefreshResult

    data class Failure(val message: String) : CatalogRefreshResult
}

/**
 * Local DataStore cache and manual HTTPS fetcher for `catalog/smart-dns.json`.
 * Traffic bypasses `tun0` automatically via `addDisallowedApplication(packageName)`.
 */
class SmartDnsCatalogRepository(
    private val dataStore: DataStore<Preferences>,
) {
    val cache: Flow<SmartDnsCatalogCache> = dataStore.data.map { preferences ->
        decodeCache(preferences[CATALOG_CACHE_KEY])
    }

    suspend fun saveCatalogUrl(rawUrl: String): String? {
        val validUrl = SmartDnsCatalogValidator.validateCatalogUrl(rawUrl) ?: return null
        updateCache { it.copy(catalogUrl = validUrl) }
        return validUrl
    }

    suspend fun resetCatalogUrl(): String {
        val defaultUrl = SmartDnsCatalogValidator.DEFAULT_CATALOG_URL
        updateCache { it.copy(catalogUrl = defaultUrl) }
        return defaultUrl
    }

    suspend fun refresh(rawUrl: String): CatalogRefreshResult = withContext(Dispatchers.IO) {
        val validUrl = SmartDnsCatalogValidator.validateCatalogUrl(rawUrl)
            ?: return@withContext CatalogRefreshResult.Failure("Укажите корректный HTTPS URL каталога")

        val rawBody = try {
            fetchCatalogJson(validUrl)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return@withContext CatalogRefreshResult.Failure("Таймаут загрузки каталога (кэш сохранён)")
        } catch (error: IOException) {
            return@withContext CatalogRefreshResult.Failure(
                error.message ?: "Ошибка загрузки каталога (кэш сохранён)",
            )
        }

        when (val parsed = SmartDnsCatalogValidator.parseAndValidate(rawBody)) {
            is CatalogParseResult.Valid -> {
                val now = System.currentTimeMillis()
                updateCache {
                    it.copy(
                        catalogUrl = validUrl,
                        catalog = parsed.catalog,
                        lastFetchedAtEpochMs = now,
                        lastSkippedCount = parsed.skippedCount,
                    )
                }
                CatalogRefreshResult.Success(
                    catalog = parsed.catalog,
                    skippedCount = parsed.skippedCount,
                    fetchedAtEpochMs = now,
                )
            }

            is CatalogParseResult.Invalid -> {
                CatalogRefreshResult.Failure("${parsed.message} (кэш сохранён)")
            }
        }
    }

    private suspend fun fetchCatalogJson(url: String): String {
        val response = HttpsRedirectClient.openGet(
            initialUrl = url,
            maxRedirects = MAX_REDIRECTS,
            connectTimeoutMs = TIMEOUT_MS,
            readTimeoutMs = TIMEOUT_MS,
            headers = mapOf(
                "Accept" to "application/json",
                "User-Agent" to "Snapper-Catalog-Client",
            ),
        )
        return try {
            if (response.code !in 200..299) {
                throw IOException("HTTP ${response.code}")
            }
            response.connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_CATALOG_BYTES) {
                        throw IOException("Каталог превышает лимит 256 КБ")
                    }
                    out.write(buf, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally {
            response.connection.disconnect()
        }
    }

    private suspend fun updateCache(transform: (SmartDnsCatalogCache) -> SmartDnsCatalogCache) {
        dataStore.edit { preferences ->
            val current = decodeCache(preferences[CATALOG_CACHE_KEY])
            val updated = transform(current)
            preferences[CATALOG_CACHE_KEY] = json.encodeToString(
                SmartDnsCatalogCache.serializer(),
                updated,
            )
        }
    }

    companion object {
        const val TIMEOUT_MS = 6_000
        const val MAX_REDIRECTS = 3
        const val MAX_CATALOG_BYTES = 256 * 1024

        private val CATALOG_CACHE_KEY = stringPreferencesKey("smart_dns_catalog_cache_json")

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun decodeCache(rawJson: String?): SmartDnsCatalogCache {
            if (rawJson.isNullOrBlank()) return SmartDnsCatalogCache()
            return try {
                val decoded = json.decodeFromString(SmartDnsCatalogCache.serializer(), rawJson)
                val safeUrl = SmartDnsCatalogValidator.validateCatalogUrl(decoded.catalogUrl)
                    ?: SmartDnsCatalogValidator.DEFAULT_CATALOG_URL
                decoded.copy(catalogUrl = safeUrl)
            } catch (_: SerializationException) {
                SmartDnsCatalogCache()
            } catch (_: IllegalArgumentException) {
                SmartDnsCatalogCache()
            }
        }

        fun create(context: Context): SmartDnsCatalogRepository =
            SmartDnsCatalogRepository(context.snapperSmartDnsCatalogDataStore)
    }
}
