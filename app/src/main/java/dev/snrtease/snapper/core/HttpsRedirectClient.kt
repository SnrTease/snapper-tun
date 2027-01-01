package dev.snrtease.snapper.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL

internal data class HttpsResponse(
    val code: Int,
    val connection: HttpURLConnection,
    val finalUrl: String,
)

/**
 * Opens an `https://` connection with manual redirect traversal so every redirect hop
 * (e.g. GitHub Releases -> `objects.githubusercontent.com`) is strictly verified to stay on HTTPS.
 */
internal object HttpsRedirectClient {

    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    fun validateHttpsUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            throw IOException("Пустой HTTPS URL")
        }
        if (trimmed.any(Char::isWhitespace)) {
            throw IOException("URL не должен содержать пробелы")
        }
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            throw IOException("Некорректный URL")
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw IOException("Разрешены только HTTPS-ссылки (http:// запрещён)")
        }
        if (uri.host.isNullOrBlank()) {
            throw IOException("В URL отсутствует имя хоста")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            throw IOException("URL не должен содержать логин/пароль")
        }
        return uri.toASCIIString()
    }

    fun resolveRedirect(baseUrl: String, locationHeader: String?): String {
        val location = locationHeader?.trim().orEmpty()
        if (location.isEmpty()) {
            throw IOException("Пустой заголовок Location при редиректе")
        }
        val resolved = try {
            URI(baseUrl).resolve(location).toASCIIString()
        } catch (_: IllegalArgumentException) {
            throw IOException("Некорректный URL редиректа")
        }
        return validateHttpsUrl(resolved)
    }

    fun openGet(
        initialUrl: String,
        maxRedirects: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String> = emptyMap(),
    ): HttpsResponse {
        var currentUrl = validateHttpsUrl(initialUrl)
        var redirects = 0

        while (true) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                useCaches = false
                instanceFollowRedirects = false
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }

            val code = try {
                connection.responseCode
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }

            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (redirects >= maxRedirects) {
                    throw IOException("Слишком много редиректов (>$maxRedirects)")
                }
                currentUrl = resolveRedirect(currentUrl, location)
                redirects++
                continue
            }

            return HttpsResponse(code = code, connection = connection, finalUrl = currentUrl)
        }
    }
}
