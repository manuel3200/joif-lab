package com.joif.lab.config

import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import com.joif.lab.model.MuxProtocol
import com.joif.lab.model.TunEngineMode
import com.joif.lab.model.TunStack
import org.json.JSONObject
import java.util.UUID

object ProfileJsonCodec {
    private const val SCHEMA_V1 = "joif-lab-profile-v1"
    private val supportedTypes = setOf("vmess", "shadowsocks", "vless", "trojan", "hysteria2")

    fun exportProfileJson(profile: LabProfile): String {
        val obj = JSONObject().apply {
            put("schema", SCHEMA_V1)
            put("id", profile.id)
            put("name", profile.name)
            put("protocol", profile.protocol.id)
            put("server", profile.server)
            put("server_port", profile.serverPort)
            put("uuid", profile.uuid)
            put("password", profile.password)
            put("ss_method", profile.ssMethod)
            put("ss_udp_over_tcp", profile.ssUdpOverTcp)
            put("vmess_security", profile.vmessSecurity)
            put("vless_flow", profile.vlessFlow)
            put("vless_packet_encoding", profile.vlessPacketEncoding)
            put("transport", profile.transport.id)
            put("ws_path", profile.wsPath)
            put("ws_host", profile.wsHost)
            put("ws_max_early_data", profile.wsMaxEarlyData)
            put("ws_early_data_header_name", profile.wsEarlyDataHeaderName)
            put("tls_enabled", profile.tlsEnabled)
            put("tls_server_name", profile.tlsServerName)
            put("tls_insecure", profile.tlsInsecure)
            put("tls_alpn", profile.tlsAlpn)
            put("multiplex_enabled", profile.multiplexEnabled)
            put("mux_protocol", profile.muxProtocol.id)
            put("mux_max_connections", profile.muxMaxConnections)
            put("mux_min_streams", profile.muxMinStreams)
            put("mux_padding", profile.muxPadding)
            put("hysteria_up_mbps", profile.hysteriaUpMbps)
            put("hysteria_down_mbps", profile.hysteriaDownMbps)
            put("fake_ip_enabled", profile.fakeIpEnabled)
            put("tun_engine", profile.tunEngine.id)
            put("tun_stack", profile.tunStack.id)
            put("tun_mtu", profile.tunMtu)
            put("direct_dns_server", profile.directDnsServer)
            put("remote_dns_server", profile.remoteDnsServer)
            put("socks_inbound_port", profile.socksInboundPort)
            put("pre_dialer_enabled", profile.preDialerEnabled)
            put("custom_http_payload", profile.customHttpPayload)
            put("probe_204_url", profile.probe204Url)
            put("exit_ip_url", profile.exitIpUrl)
        }
        return obj.toString(2)
    }

    fun importFromJson(rawJson: String): LabProfile {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "El JSON está vacío." }
        val obj = JSONObject(trimmed)

        return when {
            obj.optString("schema") == SCHEMA_V1 || obj.has("protocol") -> parseLabProfile(obj)
            obj.has("outbounds") -> parseSingBoxFullConfig(obj)
            obj.has("type") -> parseSingBoxOutbound(obj, suggestedName = obj.optString("tag"))
            else -> throw IllegalArgumentException(
                "Formato JSON no reconocido. Usa perfil JOIF-lab o config/outbound sing-box."
            )
        }
    }

    private fun parseLabProfile(obj: JSONObject): LabProfile {
        return LabProfile(
            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = obj.optString("name", "Perfil Importado"),
            protocol = LabProtocol.fromId(obj.optString("protocol")),
            server = obj.optString("server", ""),
            serverPort = obj.optInt("server_port", 80),
            uuid = obj.optString("uuid", ""),
            password = obj.optString("password", ""),
            ssMethod = obj.optString("ss_method", "2022-blake3-aes-128-gcm"),
            ssUdpOverTcp = obj.optBoolean("ss_udp_over_tcp", false),
            vmessSecurity = obj.optString("vmess_security", "auto"),
            vlessFlow = obj.optString("vless_flow", ""),
            vlessPacketEncoding = obj.optString("vless_packet_encoding", "xudp"),
            transport = LabTransport.fromId(obj.optString("transport")),
            wsPath = obj.optString("ws_path", "/lab"),
            wsHost = obj.optString("ws_host", ""),
            wsMaxEarlyData = obj.optInt("ws_max_early_data", 0),
            wsEarlyDataHeaderName = obj.optString("ws_early_data_header_name", "Sec-WebSocket-Protocol"),
            tlsEnabled = obj.optBoolean("tls_enabled", false),
            tlsServerName = obj.optString("tls_server_name", ""),
            tlsInsecure = obj.optBoolean("tls_insecure", false),
            tlsAlpn = obj.optString("tls_alpn", ""),
            multiplexEnabled = obj.optBoolean("multiplex_enabled", false),
            muxProtocol = MuxProtocol.fromId(obj.optString("mux_protocol")),
            muxMaxConnections = obj.optInt("mux_max_connections", 4),
            muxMinStreams = obj.optInt("mux_min_streams", 4),
            muxPadding = obj.optBoolean("mux_padding", false),
            hysteriaUpMbps = obj.optInt("hysteria_up_mbps", 0),
            hysteriaDownMbps = obj.optInt("hysteria_down_mbps", 0),
            fakeIpEnabled = obj.optBoolean("fake_ip_enabled", true),
            tunEngine = TunEngineMode.fromId(obj.optString("tun_engine")),
            tunStack = TunStack.fromId(obj.optString("tun_stack")),
            tunMtu = obj.optInt("tun_mtu", 1400),
            directDnsServer = obj.optString("direct_dns_server", "local"),
            remoteDnsServer = obj.optString("remote_dns_server", "1.1.1.1"),
            socksInboundPort = obj.optInt("socks_inbound_port", 2080),
            preDialerEnabled = obj.optBoolean("pre_dialer_enabled", false),
            customHttpPayload = obj.optString(
                "custom_http_payload",
                LabProfile().customHttpPayload
            ),
            probe204Url = obj.optString("probe_204_url", LabProfile().probe204Url),
            exitIpUrl = obj.optString("exit_ip_url", LabProfile().exitIpUrl)
        )
    }

    private fun parseSingBoxFullConfig(root: JSONObject): LabProfile {
        val outbounds = root.optJSONArray("outbounds")
            ?: throw IllegalArgumentException("Falta el arreglo 'outbounds' en la config sing-box.")
        var selectedOutbound: JSONObject? = null
        for (i in 0 until outbounds.length()) {
            val item = outbounds.optJSONObject(i) ?: continue
            val type = item.optString("type").lowercase()
            if (type in supportedTypes) {
                selectedOutbound = item
                break
            }
        }
        requireNotNull(selectedOutbound) {
            "No se encontró un outbound soportado (${supportedTypes.joinToString()}) en 'outbounds'."
        }

        var tunMtu = 1400
        var tunEngine = TunEngineMode.LIBBOX
        var tunStack = TunStack.GVISOR
        var socksPort = 2080
        var hasTunInbound = false
        val inbounds = root.optJSONArray("inbounds")
        if (inbounds != null) {
            for (i in 0 until inbounds.length()) {
                val inbound = inbounds.optJSONObject(i) ?: continue
                when (inbound.optString("type").lowercase()) {
                    "tun" -> {
                        hasTunInbound = true
                        tunMtu = inbound.optInt("mtu", 1400)
                        tunStack = TunStack.fromId(inbound.optString("stack"))
                    }
                    "socks" -> {
                        socksPort = inbound.optInt("listen_port", 2080)
                    }
                }
            }
            if (!hasTunInbound && socksPort in 1024..65535 && inbounds.length() > 0) {
                val isOnlySocks = (0 until inbounds.length()).all { idx ->
                    inbounds.optJSONObject(idx)?.optString("type")?.equals("socks", ignoreCase = true) == true
                }
                if (isOnlySocks && root.has("dns")) {
                    tunEngine = TunEngineMode.HEV_SOCKS5
                }
            }
        }

        var fakeIpEnabled = true
        var directDns = "local"
        val dnsServers = root.optJSONObject("dns")?.optJSONArray("servers")
        if (dnsServers != null) {
            fakeIpEnabled = (0 until dnsServers.length()).any { idx ->
                dnsServers.optJSONObject(idx)?.optString("type") == "fakeip"
            }
            for (idx in 0 until dnsServers.length()) {
                val srv = dnsServers.optJSONObject(idx) ?: continue
                if (srv.optString("tag") == "dns-direct") {
                    directDns = if (srv.optString("type") == "local") {
                        "local"
                    } else {
                        srv.optString("server", "local").ifBlank { "local" }
                    }
                    break
                }
            }
        }

        val base = parseSingBoxOutbound(selectedOutbound, suggestedName = selectedOutbound.optString("tag"))
        return base.copy(
            tunEngine = tunEngine,
            tunMtu = tunMtu,
            tunStack = tunStack,
            socksInboundPort = socksPort,
            directDnsServer = directDns,
            fakeIpEnabled = fakeIpEnabled
        )
    }

    private fun parseSingBoxOutbound(outbound: JSONObject, suggestedName: String?): LabProfile {
        val type = outbound.optString("type").lowercase()
        require(type in supportedTypes) {
            "Tipo de outbound no soportado: '$type'."
        }
        val protocol = LabProtocol.fromId(type)
        val server = outbound.optString("server", "")
        val port = outbound.optInt("server_port", 80)

        val tlsObj = outbound.optJSONObject("tls")
        val tlsEnabled = tlsObj?.optBoolean("enabled", false) == true
        val tlsSni = tlsObj?.optString("server_name", "") ?: ""
        val tlsInsecure = tlsObj?.optBoolean("insecure", false) == true
        val tlsAlpnArr = tlsObj?.optJSONArray("alpn")
        val tlsAlpn = buildString {
            if (tlsAlpnArr != null) {
                for (i in 0 until tlsAlpnArr.length()) {
                    if (i > 0) append(",")
                    append(tlsAlpnArr.optString(i))
                }
            }
        }

        val transportObj = outbound.optJSONObject("transport")
        val transportType = transportObj?.optString("type")?.lowercase()
        val transport = when (transportType) {
            "ws" -> LabTransport.WS
            "httpupgrade" -> LabTransport.HTTPUPGRADE
            else -> if (tlsEnabled && protocol != LabProtocol.HYSTERIA2) LabTransport.TLS else LabTransport.TCP
        }

        val wsPath = transportObj?.optString("path", "/") ?: "/"
        val wsHost = when (transport) {
            LabTransport.WS -> transportObj?.optJSONObject("headers")?.optString("Host", "") ?: ""
            LabTransport.HTTPUPGRADE -> transportObj?.optString("host", "") ?: ""
            else -> ""
        }
        val wsMaxEarlyData = transportObj?.optInt("max_early_data", 0) ?: 0
        val wsEarlyDataHeaderName = transportObj?.optString(
            "early_data_header_name",
            "Sec-WebSocket-Protocol"
        ) ?: "Sec-WebSocket-Protocol"

        val muxObj = outbound.optJSONObject("multiplex")
        val muxEnabled = muxObj?.optBoolean("enabled", false) == true
        val muxProto = MuxProtocol.fromId(muxObj?.optString("protocol"))
        val muxMaxConn = muxObj?.optInt("max_connections", 4) ?: 4
        val muxMinStreams = muxObj?.optInt("min_streams", 4) ?: 4
        val muxPadding = muxObj?.optBoolean("padding", false) ?: false

        val label = suggestedName?.takeIf { it.isNotBlank() && it != "proxy" }
            ?: "${protocol.displayName} @ $server:$port"

        return LabProfile(
            id = UUID.randomUUID().toString(),
            name = label,
            protocol = protocol,
            server = server,
            serverPort = port,
            uuid = outbound.optString("uuid", ""),
            password = outbound.optString("password", ""),
            ssMethod = outbound.optString("method", "2022-blake3-aes-128-gcm"),
            ssUdpOverTcp = outbound.optBoolean("udp_over_tcp", false),
            vmessSecurity = outbound.optString("security", "auto"),
            vlessFlow = outbound.optString("flow", ""),
            vlessPacketEncoding = outbound.optString("packet_encoding", "xudp"),
            transport = transport,
            wsPath = wsPath,
            wsHost = wsHost,
            wsMaxEarlyData = wsMaxEarlyData,
            wsEarlyDataHeaderName = wsEarlyDataHeaderName,
            tlsEnabled = tlsEnabled,
            tlsServerName = tlsSni,
            tlsInsecure = tlsInsecure,
            tlsAlpn = tlsAlpn,
            multiplexEnabled = muxEnabled,
            muxProtocol = muxProto,
            muxMaxConnections = muxMaxConn,
            muxMinStreams = muxMinStreams,
            muxPadding = muxPadding,
            hysteriaUpMbps = outbound.optInt("up_mbps", 0),
            hysteriaDownMbps = outbound.optInt("down_mbps", 0)
        )
    }
}
