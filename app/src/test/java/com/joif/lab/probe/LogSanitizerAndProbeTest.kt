package com.joif.lab.probe

import com.joif.lab.logging.LogSanitizer
import com.joif.lab.model.LabProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerAndProbeTest {

    @Test
    fun `log sanitizer redacts uuids json secrets and bearer headers`() {
        val sample = """
            Dialing {"uuid":"11111111-2222-4333-8444-555555555555","password":"supersecret"}
            Authorization: Bearer my-secret-token-123
        """.trimIndent()

        val sanitized = LogSanitizer.sanitize(sample, listOf("supersecret"))
        assertFalse(sanitized.contains("11111111-2222-4333-8444-555555555555"))
        assertFalse(sanitized.contains("supersecret"))
        assertFalse(sanitized.contains("my-secret-token-123"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Test
    fun `base64 encoder matches RFC 4648 vectors and ws key is 24 chars`() {
        assertEquals("", RawHttpPayloadTester.encodeBase64(byteArrayOf()))
        assertEquals("Zg==", RawHttpPayloadTester.encodeBase64("f".toByteArray()))
        assertEquals("Zm9vYmFy", RawHttpPayloadTester.encodeBase64("foobar".toByteArray()))

        val wsKey = RawHttpPayloadTester.generateWsKey()
        assertEquals(24, wsKey.length)
        assertTrue(wsKey.endsWith("=="))
    }

    @Test
    fun `template renderer substitutes host port path and crlf`() {
        val profile = LabProfile(
            server = "203.0.113.10",
            serverPort = 80,
            wsHost = "edge.example.invalid",
            wsPath = "/lab"
        )
        val rendered = RawHttpPayloadTester.renderTemplate(
            "GET {path} HTTP/1.1{crlf}Host: {host}:{port}{crlf}{crlf}",
            profile
        )
        assertEquals("GET /lab HTTP/1.1\r\nHost: edge.example.invalid:80\r\n\r\n", rendered)
    }

    @Test
    fun `socks5 client builds standard RFC 1928 greeting and connect frames`() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x01, 0x00),
            Socks5ProbeClient.buildGreeting()
        )
        val req = Socks5ProbeClient.buildConnectDomainRequest("cp.cloudflare.com", 80)
        assertEquals(0x05.toByte(), req[0])
        assertEquals(0x01.toByte(), req[1])
        assertEquals(0x00.toByte(), req[2])
        assertEquals(0x03.toByte(), req[3])
        assertEquals("cp.cloudflare.com".length.toByte(), req[4])
        assertEquals(0x00.toByte(), req[req.size - 2])
        assertEquals(80.toByte(), req[req.size - 1])
    }
}
