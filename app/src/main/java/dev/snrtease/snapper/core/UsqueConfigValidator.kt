package dev.snrtease.snapper.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Minimal pure-JVM validator for `usque v5.0.0` `config.json` imports.
 * Never includes secret field values or raw JSON payloads in error messages.
 */
object UsqueConfigValidator {

    const val MAX_CONFIG_BYTES = 64 * 1024

    private val REQUIRED_FIELDS = listOf(
        "private_key",
        "endpoint_pub_key",
        "id",
        "access_token",
    )

    private val ENDPOINT_FIELDS = listOf(
        "endpoint_v4",
        "endpoint_v6",
        "endpoint_h2_v4",
        "endpoint_h2_v6",
    )

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    sealed interface ValidationResult {
        data class Valid(val normalizedUtf8Bytes: ByteArray) : ValidationResult
        data class Invalid(val message: String) : ValidationResult
    }

    fun validate(rawBytes: ByteArray): ValidationResult {
        if (rawBytes.isEmpty()) {
            return ValidationResult.Invalid("Выбранный файл пустой")
        }
        if (rawBytes.size > MAX_CONFIG_BYTES) {
            return ValidationResult.Invalid("Файл слишком большой (максимум 64 КБ)")
        }

        val bytesWithoutBom = stripUtf8Bom(rawBytes)
        val text = decodeStrictUtf8(bytesWithoutBom)
            ?: return ValidationResult.Invalid("Файл должен быть в кодировке UTF-8")

        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return ValidationResult.Invalid("Файл не является корректным JSON")
        } catch (_: IllegalArgumentException) {
            return ValidationResult.Invalid("Файл не является корректным JSON")
        }

        val obj = root as? JsonObject
            ?: return ValidationResult.Invalid("Корневой элемент JSON должен быть объектом")

        for (field in REQUIRED_FIELDS) {
            if (!hasNonBlankString(obj, field)) {
                return ValidationResult.Invalid("В JSON отсутствует или пусто поле \"$field\"")
            }
        }

        if (ENDPOINT_FIELDS.none { hasNonBlankString(obj, it) }) {
            return ValidationResult.Invalid(
                "В JSON отсутствует адрес endpoint (endpoint_v4 / endpoint_v6 / endpoint_h2_v4 / endpoint_h2_v6)",
            )
        }

        return ValidationResult.Valid(bytesWithoutBom)
    }

    private fun stripUtf8Bom(bytes: ByteArray): ByteArray {
        val hasBom = bytes.size >= UTF8_BOM.size &&
            bytes[0] == UTF8_BOM[0] &&
            bytes[1] == UTF8_BOM[1] &&
            bytes[2] == UTF8_BOM[2]
        return if (hasBom) bytes.copyOfRange(UTF8_BOM.size, bytes.size) else bytes
    }

    private fun decodeStrictUtf8(bytes: ByteArray): String? {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun hasNonBlankString(obj: JsonObject, key: String): Boolean {
        val primitive = obj[key] as? JsonPrimitive ?: return false
        return primitive.isString && primitive.content.isNotBlank()
    }
}
