package com.nexusremote.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityParsingTest {
    @Test
    fun qrParser_acceptsValidPayloadAndRejectsExpired() {
        val raw = """
            {
              "v": 1,
              "hostId": "pc-123",
              "hostName": "StudioPC",
              "ips": ["192.168.1.50"],
              "port": 48778,
              "certFp": "sha256:AABBCC",
              "pairingToken": "tok_xyz",
              "expiresAt": 2000
            }
        """.trimIndent()

        val valid = QrPairingParser.parse(raw, nowUnixSeconds = 1900)
        assertTrue(valid.isSuccess)
        assertEquals("StudioPC", valid.getOrThrow().hostName)

        val expired = QrPairingParser.parse(raw, nowUnixSeconds = 2500)
        assertTrue(expired.isFailure)
    }

    @Test
    fun safeUrlValidator_blocksDangerousSchemes() {
        assertTrue(SafeUrlValidator.validateHttpUrl("https://example.org/video").isSuccess)
        assertTrue(SafeUrlValidator.validateHttpUrl("http://192.168.1.10:8080").isSuccess)
        assertTrue(SafeUrlValidator.validateHttpUrl("javascript:alert(1)").isFailure)
        assertTrue(SafeUrlValidator.validateHttpUrl("file:///etc/passwd").isFailure)
        assertTrue(SafeUrlValidator.validateHttpUrl("data:text/html,hi").isFailure)
    }
}
