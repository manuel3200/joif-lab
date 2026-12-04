package com.joif.lab.probe

import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabTransport
import java.io.BufferedInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class RawProbeResult(
    val success: Boolean,
    val tcpLatencyMs: Long,
    val totalLatencyMs: Long,
    val statusLine: String,
    val responsePreview: String,
    val renderedRequest: String,
    val error: String? = null
)

object RawHttpPayloadTester {
    private val random = SecureRandom()
    private const val BASE64_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encodeBase64(bytes: ByteArray): String {
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            out.append(BASE64_CHARS[(b0 ushr 2) and 0x3F])
            out.append(BASE64_CHARS[((b0 shl 4) or (b1 ushr 4)) and 0x3F])
            out.append(if (hasB1) BASE64_CHARS[((b1 shl 2) or (b2 ushr 6)) and 0x3F] else '=')
            out.append(if (hasB2) BASE64_CHARS[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun generateWsKey(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return encodeBase64(bytes)
    }

    fun buildDefaultPayload(profile: LabProfile): String {
        val hostHeader = profile.wsHost.trim().ifBlank { profile.server.trim() }
        val path = profile.wsPath.trim().ifBlank { "/" }
        return when (profile.transport) {
            LabTransport.HTTPUPGRADE -> buildString {
                append("GET ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("User-Agent: JOIF-Lab/1.0\r\n\r\n")
            }
            LabTransport.WS -> buildString {
                append("GET ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(generateWsKey()).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n\r\n")
            }
            else -> buildString {
                append("HEAD ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
        }
    }

    fun renderTemplate(template: String, profile: LabProfile): String {
        val host = profile.wsHost.trim().ifBlank { profile.server.trim() }
        val path = profile.wsPath.trim().ifBlank { "/" }
        val wsKey = generateWsKey()
        return template
            .replace("{host}", host)
            .replace("{port}", profile.serverPort.toString())
            .replace("{path}", path)
            .replace("{ws_key}", wsKey)
            .replace("{crlf}", "\r\n")
            .replace("{lf}", "\n")
    }

    fun executeRawProbe(
        profile: LabProfile,
        customPayloadTemplate: String? = null,
        timeoutMs: Int = 5_000,
        socketProtector: ((Socket) -> Boolean)? = null
    ): RawProbeResult {
        val requestText = if (!customPayloadTemplate.isNullOrBlank()) {
            renderTemplate(customPayloadTemplate, profile)
        } else {
            buildDefaultPayload(profile)
        }

        val startNs = System.nanoTime()
        var tcpMs = -1L
        val rawSocket = Socket()
        return try {
            socketProtector?.invoke(rawSocket)
            rawSocket.soTimeout = timeoutMs
            rawSocket.connect(InetSocketAddress(profile.server.trim(), profile.serverPort), timeoutMs)
            tcpMs = (System.nanoTime() - startNs) / 1_000_000L

            val activeSocket: Socket = if (profile.effectiveTlsEnabled) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(
                    rawSocket,
                    profile.tlsServerName.trim().ifBlank { profile.server.trim() },
                    profile.serverPort,
                    true
                ) as SSLSocket
                val sni = profile.tlsServerName.trim().ifBlank { profile.server.trim() }
                if (sni.isNotEmpty() && !sni.all { it.isDigit() || it == '.' || it == ':' }) {
                    val params = ssl.sslParameters
                    params.serverNames = listOf(SNIHostName(sni))
                    ssl.sslParameters = params
                }
                ssl.soTimeout = timeoutMs
                ssl.startHandshake()
                ssl
            } else {
                rawSocket
            }

            activeSocket.getOutputStream().apply {
                write(requestText.toByteArray(Charsets.UTF_8))
                flush()
            }

            val input = BufferedInputStream(activeSocket.getInputStream())
            val buf = ByteArray(2048)
            val bytesRead = input.read(buf)
            val totalMs = (System.nanoTime() - startNs) / 1_000_000L
            val responseText = if (bytesRead > 0) String(buf, 0, bytesRead, Charsets.UTF_8) else ""
            val statusLine = responseText.lineSequence().firstOrNull()?.trim().orEmpty()

            runCatching { activeSocket.close() }

            RawProbeResult(
                success = statusLine.startsWith("HTTP/"),
                tcpLatencyMs = tcpMs,
                totalLatencyMs = totalMs,
                statusLine = statusLine.ifBlank { "(sin cabecera HTTP)" },
                responsePreview = responseText.take(600),
                renderedRequest = requestText
            )
        } catch (t: Throwable) {
            runCatching { rawSocket.close() }
            val totalMs = (System.nanoTime() - startNs) / 1_000_000L
            RawProbeResult(
                success = false,
                tcpLatencyMs = tcpMs,
                totalLatencyMs = totalMs,
                statusLine = "ERROR",
                responsePreview = "",
                renderedRequest = requestText,
                error = "${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }
}
