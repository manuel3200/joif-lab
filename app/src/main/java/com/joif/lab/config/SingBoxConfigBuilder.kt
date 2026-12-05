package com.joif.lab.config

import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import org.json.JSONArray
import org.json.JSONObject

object SingBoxConfigBuilder {

    fun build(
        profile: LabProfile,
        cacheDbPath: String,
        includeTunInbound: Boolean = true
    ): JSONObject {
        val validation = ProfileValidator.validate(profile)
        require(validation.isValid) {
            validation.errors.joinToString("; ")
        }

        val root = JSONObject()
        root.put("log", buildLog())
        root.put("dns", buildDns(profile))
        root.put("inbounds", buildInbounds(profile, includeTunInbound))
        root.put("outbounds", buildOutbounds(profile))
        root.put("route", buildRoute())
        root.put("experimental", buildExperimental(profile, cacheDbPath))
        return root
    }

    fun buildFormattedJson(
        profile: LabProfile,
        cacheDbPath: String,
        includeTunInbound: Boolean = true
    ): String = build(profile, cacheDbPath, includeTunInbound).toString(2)

    private fun buildLog(): JSONObject = JSONObject().apply {
        put("disabled", false)
        put("level", "info")
        put("timestamp", true)
    }

    private fun buildDns(profile: LabProfile): JSONObject {
        val directDns = profile.directDnsServer.trim()
        val useLocalDns = directDns.isBlank() ||
            directDns.equals("local", ignoreCase = true) ||
            directDns.equals("system", ignoreCase = true)

        val servers = JSONArray().apply {
            put(JSONObject().apply {
                put("tag", "dns-direct")
                if (useLocalDns) {
                    put("type", "local")
                } else {
                    put("type", "udp")
                    put("server", directDns)
                }
            })
            put(JSONObject().apply {
                put("tag", "dns-remote")
                put("type", "udp")
                put("server", profile.remoteDnsServer.trim().ifBlank { "1.1.1.1" })
                put("detour", "proxy")
            })
            if (profile.fakeIpEnabled) {
                put(JSONObject().apply {
                    put("tag", "dns-fakeip")
                    put("type", "fakeip")
                    put("inet4_range", "198.18.0.0/15")
                    put("inet6_range", "fc00::/18")
                })
            }
        }

        val rules = JSONArray().apply {
            if (profile.fakeIpEnabled) {
                put(JSONObject().apply {
                    put("query_type", JSONArray().apply {
                        put("A")
                        put("AAAA")
                    })
                    put("server", "dns-fakeip")
                })
            }
        }

        return JSONObject().apply {
            put("servers", servers)
            put("rules", rules)
            put("final", "dns-remote")
            put("strategy", "prefer_ipv4")
            if (profile.fakeIpEnabled) {
                put("reverse_mapping", true)
            }
        }
    }

    private fun buildInbounds(profile: LabProfile, includeTunInbound: Boolean): JSONArray {
        return JSONArray().apply {
            if (includeTunInbound) {
                put(JSONObject().apply {
                    put("type", "tun")
                    put("tag", "tun-in")
                    put("address", JSONArray().apply {
                        put("172.19.0.1/30")
                        put("fdfe:dcba:9876::1/126")
                    })
                    put("mtu", profile.tunMtu)
                    put("auto_route", true)
                    put("strict_route", true)
                    put("stack", profile.tunStack.id)
                })
            }
            put(JSONObject().apply {
                put("type", "socks")
                put("tag", "socks-in")
                put("listen", "127.0.0.1")
                put("listen_port", profile.socksInboundPort)
            })
        }
    }

    private fun buildOutbounds(profile: LabProfile): JSONArray {
        return JSONArray().apply {
            put(buildProxyOutbound(profile))
            put(JSONObject().apply {
                put("type", "direct")
                put("tag", "direct")
            })
        }
    }

    fun buildProxyOutbound(profile: LabProfile): JSONObject {
        val out = JSONObject().apply {
            put("type", profile.protocol.id)
            put("tag", "proxy")
            put("server", profile.server.trim())
            put("server_port", profile.serverPort)
        }

        when (profile.protocol) {
            LabProtocol.VMESS -> {
                out.put("uuid", profile.uuid.trim())
                out.put("security", profile.vmessSecurity.trim().ifBlank { "auto" })
                out.put("alter_id", 0)
            }
            LabProtocol.SHADOWSOCKS -> {
                out.put("method", profile.ssMethod.trim())
                out.put("password", profile.password)
                if (profile.ssUdpOverTcp) {
                    out.put("udp_over_tcp", true)
                }
            }
            LabProtocol.VLESS -> {
                out.put("uuid", profile.uuid.trim())
                if (profile.vlessFlow.isNotBlank()) {
                    out.put("flow", profile.vlessFlow.trim())
                }
                if (profile.vlessPacketEncoding.isNotBlank() &&
                    !profile.vlessPacketEncoding.equals("none", ignoreCase = true)
                ) {
                    out.put("packet_encoding", profile.vlessPacketEncoding.trim())
                }
            }
            LabProtocol.TROJAN -> {
                out.put("password", profile.password)
            }
            LabProtocol.HYSTERIA2 -> {
                out.put("password", profile.password)
                if (profile.hysteriaUpMbps > 0) {
                    out.put("up_mbps", profile.hysteriaUpMbps)
                }
                if (profile.hysteriaDownMbps > 0) {
                    out.put("down_mbps", profile.hysteriaDownMbps)
                }
            }
        }

        if (profile.protocol != LabProtocol.HYSTERIA2) {
            buildTransport(profile)?.let { out.put("transport", it) }
        }

        if (profile.effectiveTlsEnabled) {
            out.put("tls", buildTls(profile))
        }

        if (profile.multiplexEnabled &&
            profile.protocol != LabProtocol.HYSTERIA2 &&
            !(profile.protocol == LabProtocol.SHADOWSOCKS && profile.ssUdpOverTcp)
        ) {
            out.put("multiplex", JSONObject().apply {
                put("enabled", true)
                put("protocol", profile.muxProtocol.id)
                put("max_connections", profile.muxMaxConnections)
                put("min_streams", profile.muxMinStreams)
                put("padding", profile.muxPadding)
            })
        }

        return out
    }

    private fun buildTransport(profile: LabProfile): JSONObject? {
        val path = profile.wsPath.trim().ifBlank { "/" }
        val host = profile.wsHost.trim()
        return when (profile.transport) {
            LabTransport.TCP, LabTransport.TLS -> null
            LabTransport.WS -> JSONObject().apply {
                put("type", "ws")
                put("path", path)
                if (host.isNotEmpty()) {
                    put("headers", JSONObject().apply {
                        put("Host", host)
                    })
                }
                if (profile.wsMaxEarlyData > 0) {
                    put("max_early_data", profile.wsMaxEarlyData)
                    put(
                        "early_data_header_name",
                        profile.wsEarlyDataHeaderName.trim().ifBlank { "Sec-WebSocket-Protocol" }
                    )
                }
            }
            LabTransport.HTTPUPGRADE -> JSONObject().apply {
                put("type", "httpupgrade")
                put("path", path)
                if (host.isNotEmpty()) {
                    put("host", host)
                }
            }
        }
    }

    private fun buildTls(profile: LabProfile): JSONObject {
        val sni = profile.tlsServerName.trim()
            .ifBlank { profile.wsHost.trim() }
            .ifBlank { profile.server.trim() }

        return JSONObject().apply {
            put("enabled", true)
            if (sni.isNotEmpty()) {
                put("server_name", sni)
            }
            if (profile.tlsInsecure) {
                put("insecure", true)
            }
            val alpnList = profile.tlsAlpn
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (alpnList.isNotEmpty()) {
                put("alpn", JSONArray(alpnList))
            } else if (profile.protocol == LabProtocol.HYSTERIA2) {
                put("alpn", JSONArray().apply { put("h3") })
            }
        }
    }

    private fun buildRoute(): JSONObject {
        val rules = JSONArray().apply {
            put(JSONObject().apply { put("action", "sniff") })
            put(JSONObject().apply {
                put("protocol", "dns")
                put("action", "hijack-dns")
            })
            put(JSONObject().apply {
                put("ip_is_private", true)
                put("outbound", "direct")
            })
        }

        return JSONObject().apply {
            put("auto_detect_interface", true)
            put("default_domain_resolver", "dns-direct")
            put("rules", rules)
            put("final", "proxy")
        }
    }

    private fun buildExperimental(profile: LabProfile, cacheDbPath: String): JSONObject {
        return JSONObject().apply {
            put("cache_file", JSONObject().apply {
                put("enabled", true)
                put("path", cacheDbPath)
                put("store_fakeip", profile.fakeIpEnabled)
                put("store_dns", true)
            })
        }
    }
}
