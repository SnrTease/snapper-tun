package dev.snrtease.snapper.core

import dev.snrtease.snapper.core.UsqueConfigValidator.ValidationResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsqueConfigValidatorTest {

    private val validJson = """
        {
          "private_key": "FAKE_PRIVATE_KEY_VALUE",
          "endpoint_v4": "162.159.198.1",
          "endpoint_v6": "2606:4700:103::",
          "endpoint_h2_v4": "162.159.198.2",
          "endpoint_h2_v6": "",
          "endpoint_pub_key": "-----BEGIN PUBLIC KEY-----\nFAKE\n-----END PUBLIC KEY-----\n",
          "id": "00000000-0000-0000-0000-000000000000",
          "access_token": "FAKE_ACCESS_TOKEN_VALUE",
          "ipv4": "172.16.0.2",
          "ipv6": "2606:4700:110::2"
        }
    """.trimIndent()

    @Test
    fun acceptsValidUsqueConfig() {
        val raw = validJson.toByteArray(Charsets.UTF_8)
        val result = UsqueConfigValidator.validate(raw)
        assertTrue(result is ValidationResult.Valid)
        assertArrayEquals(raw, (result as ValidationResult.Valid).normalizedUtf8Bytes)
    }

    @Test
    fun stripsUtf8BomFromValidConfig() {
        val raw = validJson.toByteArray(Charsets.UTF_8)
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + raw
        val result = UsqueConfigValidator.validate(withBom)
        assertTrue(result is ValidationResult.Valid)
        assertArrayEquals(raw, (result as ValidationResult.Valid).normalizedUtf8Bytes)
    }

    @Test
    fun acceptsConfigWithOnlyH2Endpoint() {
        val h2Only = """
            {
              "private_key": "FAKE_PRIVATE_KEY_VALUE",
              "endpoint_h2_v4": "162.159.198.2",
              "endpoint_pub_key": "FAKE_PUB_KEY",
              "id": "00000000-0000-0000-0000-000000000000",
              "access_token": "FAKE_ACCESS_TOKEN_VALUE"
            }
        """.trimIndent()
        val result = UsqueConfigValidator.validate(h2Only.toByteArray(Charsets.UTF_8))
        assertTrue(result is ValidationResult.Valid)
    }

    @Test
    fun rejectsEmptyFile() {
        val result = UsqueConfigValidator.validate(ByteArray(0))
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun rejectsOversizedFile() {
        val huge = ByteArray(UsqueConfigValidator.MAX_CONFIG_BYTES + 1) { 'a'.code.toByte() }
        val result = UsqueConfigValidator.validate(huge)
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun rejectsInvalidUtf8() {
        val binary = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
        val result = UsqueConfigValidator.validate(binary)
        assertTrue(result is ValidationResult.Invalid)
    }

    @Test
    fun rejectsMalformedJsonAndNonObject() {
        assertTrue(UsqueConfigValidator.validate("{broken".toByteArray()) is ValidationResult.Invalid)
        assertTrue(UsqueConfigValidator.validate("[]".toByteArray()) is ValidationResult.Invalid)
    }

    @Test
    fun rejectsMissingRequiredFieldWithoutLeakingSecrets() {
        val missingToken = """
            {
              "private_key": "TOP_SECRET_PRIV_KEY",
              "endpoint_v4": "162.159.198.1",
              "endpoint_pub_key": "FAKE_PUB_KEY",
              "id": "device-123"
            }
        """.trimIndent()
        val result = UsqueConfigValidator.validate(missingToken.toByteArray(Charsets.UTF_8))
        assertTrue(result is ValidationResult.Invalid)
        val message = (result as ValidationResult.Invalid).message
        assertTrue(message.contains("access_token"))
        assertFalse(message.contains("TOP_SECRET_PRIV_KEY"))
        assertFalse(message.contains("FAKE_PUB_KEY"))
    }

    @Test
    fun rejectsMissingEndpoints() {
        val noEndpoints = """
            {
              "private_key": "FAKE_PRIV",
              "endpoint_pub_key": "FAKE_PUB",
              "id": "device-123",
              "access_token": "FAKE_TOKEN"
            }
        """.trimIndent()
        val result = UsqueConfigValidator.validate(noEndpoints.toByteArray(Charsets.UTF_8))
        assertTrue(result is ValidationResult.Invalid)
    }
}
