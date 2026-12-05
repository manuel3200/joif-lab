package com.joif.lab.model

enum class LabProtocol(val id: String, val displayName: String) {
    VMESS("vmess", "VMess AEAD"),
    SHADOWSOCKS("shadowsocks", "Shadowsocks"),
    VLESS("vless", "VLESS"),
    TROJAN("trojan", "Trojan"),
    HYSTERIA2("hysteria2", "Hysteria2");

    companion object {
        fun fromId(id: String?): LabProtocol =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: VMESS
    }
}

enum class LabTransport(val id: String, val displayName: String) {
    TCP("tcp", "TCP"),
    WS("ws", "WebSocket (RFC 6455)"),
    HTTPUPGRADE("httpupgrade", "HTTPUpgrade"),
    TLS("tls", "TLS (TCP+TLS)");

    companion object {
        fun fromId(id: String?): LabTransport =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: HTTPUPGRADE
    }
}

enum class MuxProtocol(val id: String, val displayName: String) {
    SMUX("smux", "smux"),
    YAMUX("yamux", "yamux"),
    H2MUX("h2mux", "h2mux");

    companion object {
        fun fromId(id: String?): MuxProtocol =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: SMUX
    }
}

enum class TunEngineMode(val id: String, val displayName: String) {
    LIBBOX("libbox", "libbox Integrado"),
    HEV_SOCKS5("hev_socks5", "hev-socks5-tunnel (MIT → SOCKS5)");

    companion object {
        fun fromId(id: String?): TunEngineMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: LIBBOX
    }
}

enum class TunStack(val id: String, val displayName: String) {
    GVISOR("gvisor", "gVisor"),
    MIXED("mixed", "Mixed"),
    SYSTEM("system", "System");

    companion object {
        fun fromId(id: String?): TunStack =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: GVISOR
    }
}

data class LabProfile(
    val id: String = "default-lab",
    val name: String = "Lab Profile",
    val protocol: LabProtocol = LabProtocol.VMESS,
    val server: String = "lab.example.invalid",
    val serverPort: Int = 80,
    val uuid: String = "00000000-0000-4000-8000-000000000000",
    val password: String = "",
    val ssMethod: String = "2022-blake3-aes-128-gcm",
    val ssUdpOverTcp: Boolean = false,
    val vmessSecurity: String = "auto",
    val vlessFlow: String = "",
    val vlessPacketEncoding: String = "xudp",
    val transport: LabTransport = LabTransport.HTTPUPGRADE,
    val wsPath: String = "/lab",
    val wsHost: String = "",
    val wsMaxEarlyData: Int = 0,
    val wsEarlyDataHeaderName: String = "Sec-WebSocket-Protocol",
    val tlsEnabled: Boolean = false,
    val tlsServerName: String = "",
    val tlsInsecure: Boolean = false,
    val tlsAlpn: String = "",
    val multiplexEnabled: Boolean = true,
    val muxProtocol: MuxProtocol = MuxProtocol.SMUX,
    val muxMaxConnections: Int = 4,
    val muxMinStreams: Int = 4,
    val muxPadding: Boolean = false,
    val hysteriaUpMbps: Int = 0,
    val hysteriaDownMbps: Int = 0,
    val fakeIpEnabled: Boolean = true,
    val tunEngine: TunEngineMode = TunEngineMode.LIBBOX,
    val tunStack: TunStack = TunStack.GVISOR,
    val tunMtu: Int = 1400,
    val directDnsServer: String = "local",
    val remoteDnsServer: String = "1.1.1.1",
    val socksInboundPort: Int = 2080,
    val preDialerEnabled: Boolean = false,
    val customHttpPayload: String = "GET {path} HTTP/1.1{crlf}Host: {host}{crlf}Upgrade: websocket{crlf}Connection: Upgrade{crlf}{crlf}",
    val probe204Url: String = "http://cp.cloudflare.com/generate_204",
    val exitIpUrl: String = "http://api.ipify.org"
) {
    val effectiveTlsEnabled: Boolean
        get() = protocol == LabProtocol.HYSTERIA2 ||
            transport == LabTransport.TLS ||
            tlsEnabled
}

sealed class TunnelState {
    data object Disconnected : TunnelState()
    data class Connecting(val sessionGen: Long) : TunnelState()
    data class Connected(
        val sessionGen: Long,
        val profileName: String,
        val socksPort: Int,
        val startedAtMs: Long,
        val tunEngineLabel: String = "libbox"
    ) : TunnelState()
    data class Stopping(val sessionGen: Long) : TunnelState()
    data class Error(val message: String) : TunnelState()
}

enum class DiagnosticStepStatus {
    IDLE,
    RUNNING,
    PASS,
    FAIL,
    SKIPPED
}

data class DiagnosticStepResult(
    val title: String,
    val status: DiagnosticStepStatus = DiagnosticStepStatus.IDLE,
    val latencyMs: Long? = null,
    val detail: String = ""
)

data class DiagnosticReport(
    val running: Boolean = false,
    val step1Tcp: DiagnosticStepResult = DiagnosticStepResult("1. TCP Connect"),
    val step2Transport: DiagnosticStepResult = DiagnosticStepResult("2. Transport / Upgrade"),
    val step3Tunnel204: DiagnosticStepResult = DiagnosticStepResult("3. Tunnel 204 (SOCKS :2080)"),
    val exitIp: String? = null,
    val summary: String = "Listo para diagnosticar"
)

data class LiveMetrics(
    val rxBps: Long = 0L,
    val txBps: Long = 0L,
    val rxTotalBytes: Long = 0L,
    val txTotalBytes: Long = 0L,
    val pssKb: Int = 0,
    val lastRttMs: Long? = null,
    val activeNetworkLabel: String = "Sin red",
    val uptimeSec: Long = 0L
)
