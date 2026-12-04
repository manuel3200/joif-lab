package com.joif.lab.probe

import com.joif.lab.model.DiagnosticReport
import com.joif.lab.model.DiagnosticStepResult
import com.joif.lab.model.DiagnosticStepStatus
import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class HttpOverSocksResult(
    val statusCode: Int,
    val statusLine: String,
    val body: String,
    val rttMs: Long
)

object Socks5ProbeClient {

    fun buildGreeting(): ByteArray = byteArrayOf(0x05, 0x01, 0x00)

    fun buildConnectDomainRequest(host: String, port: Int): ByteArray {
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        require(hostBytes.size in 1..255) { "Host SOCKS5 inválido: $host" }
        return ByteArrayOutputStream().apply {
            write(0x05)
            write(0x01) // CONNECT
            write(0x00) // RSV
            write(0x03) // ATYP = DOMAINNAME
            write(hostBytes.size)
            write(hostBytes)
            write((port shr 8) and 0xFF)
            write(port and 0xFF)
        }.toByteArray()
    }

    fun httpGetViaSocks5(
        socksHost: String = "127.0.0.1",
        socksPort: Int = 2080,
        targetUrl: String,
        timeoutMs: Int = 6_000
    ): HttpOverSocksResult {
        val uri = URI(targetUrl.trim())
        val scheme = uri.scheme?.lowercase() ?: "http"
        val host = uri.host ?: throw IllegalArgumentException("URL inválida: $targetUrl")
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        val rawPath = buildString {
            append(uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/")
            if (!uri.rawQuery.isNullOrEmpty()) {
                append("?").append(uri.rawQuery)
            }
        }

        val startNs = System.nanoTime()
        val socket = Socket()
        return try {
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(socksHost, socksPort), timeoutMs)

            val out = socket.getOutputStream()
            val input = socket.getInputStream()

            // 1. SOCKS5 greeting (NO AUTH)
            out.write(buildGreeting())
            out.flush()
            val authResp = readExact(input, 2)
            if (authResp[0] != 0x05.toByte() || authResp[1] != 0x00.toByte()) {
                throw IllegalStateException("SOCKS5 handshake falló: ${authResp.joinToString()}")
            }

            // 2. SOCKS5 CONNECT
            out.write(buildConnectDomainRequest(host, port))
            out.flush()
            val header = readExact(input, 4)
            if (header[1] != 0x00.toByte()) {
                throw IllegalStateException("SOCKS5 CONNECT rechazado (REP=${header[1].toInt() and 0xFF})")
            }
            when (header[3].toInt() and 0xFF) {
                0x01 -> readExact(input, 4 + 2)
                0x03 -> {
                    val len = readExact(input, 1)[0].toInt() and 0xFF
                    readExact(input, len + 2)
                }
                0x04 -> readExact(input, 16 + 2)
                else -> throw IllegalStateException("ATYP SOCKS5 desconocido: ${header[3]}")
            }

            val streamSocket: Socket = if (scheme == "https") {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(socket, host, port, true) as SSLSocket
                val params = ssl.sslParameters
                params.serverNames = listOf(SNIHostName(host))
                ssl.sslParameters = params
                ssl.soTimeout = timeoutMs
                ssl.startHandshake()
                ssl
            } else {
                socket
            }

            val sOut: OutputStream = streamSocket.getOutputStream()
            val sIn: InputStream = streamSocket.getInputStream()
            val httpReq = buildString {
                append("GET ").append(rawPath).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                append("User-Agent: JOIF-Lab/1.0\r\n")
                append("Accept: */*\r\n")
                append("Connection: close\r\n\r\n")
            }
            sOut.write(httpReq.toByteArray(Charsets.UTF_8))
            sOut.flush()

            val rawResponse = readResponseUpTo(sIn, maxBytes = 16_384)
            val rttMs = (System.nanoTime() - startNs) / 1_000_000L
            runCatching { streamSocket.close() }

            val splitIdx = rawResponse.indexOf("\r\n\r\n")
            val head = if (splitIdx >= 0) rawResponse.substring(0, splitIdx) else rawResponse
            val body = if (splitIdx >= 0) rawResponse.substring(splitIdx + 4) else ""
            val statusLine = head.lineSequence().firstOrNull()?.trim().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1

            HttpOverSocksResult(
                statusCode = code,
                statusLine = statusLine,
                body = body.trim(),
                rttMs = rttMs
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read < 0) throw IllegalStateException("EOF inesperado leyendo SOCKS5 ($offset/$count)")
            offset += read
        }
        return buf
    }

    private fun readResponseUpTo(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(2048)
        while (out.size() < maxBytes) {
            val n = input.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

object TunnelDiagnosticRunner {

    fun runThreeStepDiagnostic(
        profile: LabProfile,
        vpnConnected: Boolean,
        socketProtector: ((Socket) -> Boolean)? = null,
        onProgress: (DiagnosticReport) -> Unit
    ): DiagnosticReport {
        var report = DiagnosticReport(
            running = true,
            step1Tcp = DiagnosticStepResult("1. TCP Connect", DiagnosticStepStatus.RUNNING),
            step2Transport = DiagnosticStepResult("2. Transport / Upgrade", DiagnosticStepStatus.IDLE),
            step3Tunnel204 = DiagnosticStepResult("3. Tunnel 204 (SOCKS :${profile.socksInboundPort})", DiagnosticStepStatus.IDLE),
            summary = "Ejecutando paso 1/3…"
        )
        onProgress(report)

        // Step 1: TCP Connect (or note UDP/QUIC for Hysteria2)
        if (profile.protocol == LabProtocol.HYSTERIA2) {
            report = report.copy(
                step1Tcp = DiagnosticStepResult(
                    title = "1. TCP Connect",
                    status = DiagnosticStepStatus.SKIPPED,
                    detail = "Hysteria2 usa QUIC/UDP :${profile.serverPort}"
                ),
                step2Transport = DiagnosticStepResult(
                    title = "2. Transport / Upgrade",
                    status = DiagnosticStepStatus.SKIPPED,
                    detail = "QUIC TLS integrado en libbox"
                )
            )
        } else {
            val tcpRes = measureTcpConnect(profile, socketProtector)
            report = report.copy(step1Tcp = tcpRes)
            onProgress(report)

            // Step 2: Transport / Upgrade probe
            val step2Running = report.copy(
                step2Transport = DiagnosticStepResult("2. Transport / Upgrade", DiagnosticStepStatus.RUNNING),
                summary = "Ejecutando paso 2/3…"
            )
            onProgress(step2Running)

            val transportRes = measureTransportStep(profile, socketProtector)
            report = report.copy(step2Transport = transportRes)
        }
        onProgress(report)

        // Step 3: Tunnel 204 probe + Exit IP via 127.0.0.1:2080
        if (!vpnConnected) {
            val finalReport = report.copy(
                running = false,
                step3Tunnel204 = DiagnosticStepResult(
                    title = "3. Tunnel 204 (SOCKS :${profile.socksInboundPort})",
                    status = DiagnosticStepStatus.SKIPPED,
                    detail = "Conecta el túnel VPN para probar 127.0.0.1:${profile.socksInboundPort}"
                ),
                summary = "Pasos 1-2 completados (túnel desconectado)"
            )
            onProgress(finalReport)
            return finalReport
        }

        report = report.copy(
            step3Tunnel204 = DiagnosticStepResult(
                title = "3. Tunnel 204 (SOCKS :${profile.socksInboundPort})",
                status = DiagnosticStepStatus.RUNNING
            ),
            summary = "Probando 204 vía SOCKS 127.0.0.1:${profile.socksInboundPort}…"
        )
        onProgress(report)

        var exitIp: String? = null
        val step3Res = runCatching {
            val probe204 = Socks5ProbeClient.httpGetViaSocks5(
                socksPort = profile.socksInboundPort,
                targetUrl = profile.probe204Url
            )
            val ok204 = probe204.statusCode in listOf(204, 200)
            if (ok204 && profile.exitIpUrl.isNotBlank()) {
                exitIp = runCatching {
                    Socks5ProbeClient.httpGetViaSocks5(
                        socksPort = profile.socksInboundPort,
                        targetUrl = profile.exitIpUrl
                    ).body.lineSequence().firstOrNull()?.trim()
                }.getOrNull()
            }
            DiagnosticStepResult(
                title = "3. Tunnel 204 (SOCKS :${profile.socksInboundPort})",
                status = if (ok204) DiagnosticStepStatus.PASS else DiagnosticStepStatus.FAIL,
                latencyMs = probe204.rttMs,
                detail = if (ok204) {
                    "HTTP ${probe204.statusCode} · ${probe204.rttMs} ms" +
                        (exitIp?.let { " · IP salida: $it" } ?: "")
                } else {
                    "HTTP ${probe204.statusCode} (${probe204.statusLine})"
                }
            )
        }.getOrElse { err ->
            DiagnosticStepResult(
                title = "3. Tunnel 204 (SOCKS :${profile.socksInboundPort})",
                status = DiagnosticStepStatus.FAIL,
                detail = "${err.javaClass.simpleName}: ${err.message}"
            )
        }

        val finalSummary = when {
            step3Res.status == DiagnosticStepStatus.PASS ->
                "Túnel OK (${step3Res.latencyMs} ms)" + (exitIp?.let { " · Salida: $it" } ?: "")
            else -> "Fallo en paso 3: ${step3Res.detail}"
        }

        val finalReport = report.copy(
            running = false,
            step3Tunnel204 = step3Res,
            exitIp = exitIp,
            summary = finalSummary
        )
        onProgress(finalReport)
        return finalReport
    }

    private fun measureTcpConnect(
        profile: LabProfile,
        socketProtector: ((Socket) -> Boolean)?
    ): DiagnosticStepResult {
        val socket = Socket()
        val startNs = System.nanoTime()
        return try {
            socketProtector?.invoke(socket)
            socket.connect(InetSocketAddress(profile.server.trim(), profile.serverPort), 4_000)
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            runCatching { socket.close() }
            DiagnosticStepResult(
                title = "1. TCP Connect",
                status = DiagnosticStepStatus.PASS,
                latencyMs = ms,
                detail = "${profile.server}:${profile.serverPort} en ${ms} ms"
            )
        } catch (t: Throwable) {
            runCatching { socket.close() }
            DiagnosticStepResult(
                title = "1. TCP Connect",
                status = DiagnosticStepStatus.FAIL,
                detail = "${t.javaClass.simpleName}: ${t.message}"
            )
        }
    }

    private fun measureTransportStep(
        profile: LabProfile,
        socketProtector: ((Socket) -> Boolean)?
    ): DiagnosticStepResult {
        return when (profile.transport) {
            LabTransport.WS, LabTransport.HTTPUPGRADE -> {
                val payload = if (profile.preDialerEnabled && profile.customHttpPayload.isNotBlank()) {
                    profile.customHttpPayload
                } else {
                    null
                }
                val res = RawHttpPayloadTester.executeRawProbe(
                    profile = profile,
                    customPayloadTemplate = payload,
                    socketProtector = socketProtector
                )
                val isUpgrade = res.statusLine.contains("101") || res.success
                DiagnosticStepResult(
                    title = "2. Transport / Upgrade",
                    status = if (isUpgrade) DiagnosticStepStatus.PASS else DiagnosticStepStatus.FAIL,
                    latencyMs = res.totalLatencyMs,
                    detail = if (res.error != null) res.error else "${res.statusLine} (${res.totalLatencyMs} ms)"
                )
            }
            LabTransport.TLS, LabTransport.TCP -> {
                if (profile.effectiveTlsEnabled) {
                    val socket = Socket()
                    val startNs = System.nanoTime()
                    try {
                        socketProtector?.invoke(socket)
                        socket.soTimeout = 4_000
                        socket.connect(InetSocketAddress(profile.server.trim(), profile.serverPort), 4_000)
                        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                        val sni = profile.tlsServerName.trim().ifBlank { profile.server.trim() }
                        val ssl = factory.createSocket(socket, sni, profile.serverPort, true) as SSLSocket
                        if (sni.isNotEmpty() && !sni.all { it.isDigit() || it == '.' || it == ':' }) {
                            val params = ssl.sslParameters
                            params.serverNames = listOf(SNIHostName(sni))
                            ssl.sslParameters = params
                        }
                        ssl.startHandshake()
                        val cipher = ssl.session.cipherSuite
                        val ms = (System.nanoTime() - startNs) / 1_000_000L
                        runCatching { ssl.close() }
                        DiagnosticStepResult(
                            title = "2. Transport / Upgrade",
                            status = DiagnosticStepStatus.PASS,
                            latencyMs = ms,
                            detail = "TLS OK ($cipher) en ${ms} ms"
                        )
                    } catch (t: Throwable) {
                        runCatching { socket.close() }
                        DiagnosticStepResult(
                            title = "2. Transport / Upgrade",
                            status = DiagnosticStepStatus.FAIL,
                            detail = "${t.javaClass.simpleName}: ${t.message}"
                        )
                    }
                } else {
                    DiagnosticStepResult(
                        title = "2. Transport / Upgrade",
                        status = DiagnosticStepStatus.PASS,
                        detail = "TCP directo (sin capa HTTP Upgrade/TLS)"
                    )
                }
            }
        }
    }
}
