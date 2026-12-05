package com.joif.lab.config

import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import com.joif.lab.model.MuxProtocol
import com.joif.lab.model.TunStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SingBoxConfigBuilderTest {

    private val testUuid = "11111111-1111-4111-8111-111111111111"

    @Test
    fun `vmess aead httpupgrade with smux generates valid sing-box 1_14_7 config`() {
        val profile = LabProfile(
            protocol = LabProtocol.VMESS,
            server = "203.0.113.10",
            serverPort = 80,
            uuid = testUuid,
            transport = LabTransport.HTTPUPGRADE,
            wsPath = "/lab",
            wsHost = "cdn.example.invalid",
            multiplexEnabled = true,
            muxProtocol = MuxProtocol.SMUX,
            fakeIpEnabled = true,
            tunStack = TunStack.GVISOR,
            tunMtu = 1400,
            socksInboundPort = 2080
        )

        val root = SingBoxConfigBuilder.build(profile, "/data/user/0/com.joif.lab/files/cache.db")

        val inbounds = root.getJSONArray("inbounds")
        assertEquals(2, inbounds.length())
        val tunIn = inbounds.getJSONObject(0)
        assertEquals("tun", tunIn.getString("type"))
        assertEquals(1400, tunIn.getInt("mtu"))
        assertEquals("172.19.0.1/30", tunIn.getJSONArray("address").getString(0))
        assertEquals("fdfe:dcba:9876::1/126", tunIn.getJSONArray("address").getString(1))

        val socksIn = inbounds.getJSONObject(1)
        assertEquals("socks", socksIn.getString("type"))
        assertEquals("127.0.0.1", socksIn.getString("listen"))
        assertEquals(2080, socksIn.getInt("listen_port"))

        val proxy = root.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vmess", proxy.getString("type"))
        assertEquals(0, proxy.getInt("alter_id"))
        val transport = proxy.getJSONObject("transport")
        assertEquals("httpupgrade", transport.getString("type"))
        assertEquals("/lab", transport.getString("path"))
        assertEquals("cdn.example.invalid", transport.getString("host"))
        val mux = proxy.getJSONObject("multiplex")
        assertTrue(mux.getBoolean("enabled"))
        assertEquals("smux", mux.getString("protocol"))

        val dns = root.getJSONObject("dns")
        val servers = dns.getJSONArray("servers")
        assertEquals(3, servers.length())
        assertEquals("local", servers.getJSONObject(0).getString("type"))
        assertFalse(servers.getJSONObject(0).has("server"))
        assertEquals("fakeip", servers.getJSONObject(2).getString("type"))
        assertTrue(dns.getBoolean("reverse_mapping"))
        assertFalse(dns.has("independent_cache"))

        val cacheFile = root.getJSONObject("experimental").getJSONObject("cache_file")
        assertTrue(cacheFile.getBoolean("enabled"))
        assertTrue(cacheFile.getBoolean("store_fakeip"))
        assertEquals("/data/user/0/com.joif.lab/files/cache.db", cacheFile.getString("path"))

        val route = root.getJSONObject("route")
        assertEquals("dns-direct", route.getString("default_domain_resolver"))
        val rules = route.getJSONArray("rules")
        assertEquals("sniff", rules.getJSONObject(0).getString("action"))
        assertEquals("hijack-dns", rules.getJSONObject(1).getString("action"))
    }

    @Test
    fun `shadowsocks rejects udp_over_tcp combined with multiplex`() {
        val conflicting = LabProfile(
            protocol = LabProtocol.SHADOWSOCKS,
            server = "203.0.113.10",
            serverPort = 8388,
            ssMethod = "2022-blake3-aes-128-gcm",
            password = "base64-secret-value",
            ssUdpOverTcp = true,
            multiplexEnabled = true,
            transport = LabTransport.TCP
        )

        val validation = ProfileValidator.validate(conflicting)
        assertFalse(validation.isValid)
        assertTrue(validation.errors.any { it.contains("udp_over_tcp") && it.contains("multiplex") })

        var threw = false
        try {
            SingBoxConfigBuilder.build(conflicting, "/tmp/cache.db")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `shadowsocks allows udp_over_tcp when multiplex is disabled`() {
        val validSs = LabProfile(
            protocol = LabProtocol.SHADOWSOCKS,
            server = "203.0.113.10",
            serverPort = 8388,
            ssMethod = "2022-blake3-aes-128-gcm",
            password = "base64-secret-value",
            ssUdpOverTcp = true,
            multiplexEnabled = false,
            transport = LabTransport.TCP
        )
        val root = SingBoxConfigBuilder.build(validSs, "/tmp/cache.db")
        val proxy = root.getJSONArray("outbounds").getJSONObject(0)
        assertTrue(proxy.getBoolean("udp_over_tcp"))
        assertNull(proxy.optJSONObject("multiplex"))
    }

    @Test
    fun `vless ws rfc6455 and xudp builds ws transport headers and packet encoding`() {
        val vless = LabProfile(
            protocol = LabProtocol.VLESS,
            server = "203.0.113.10",
            serverPort = 80,
            uuid = testUuid,
            vlessPacketEncoding = "xudp",
            transport = LabTransport.WS,
            wsPath = "/ws-lab",
            wsHost = "edge.example.invalid",
            multiplexEnabled = true,
            muxProtocol = MuxProtocol.YAMUX
        )
        val root = SingBoxConfigBuilder.build(vless, "/tmp/cache.db")
        val proxy = root.getJSONArray("outbounds").getJSONObject(0)
        assertEquals("vless", proxy.getString("type"))
        assertEquals("xudp", proxy.getString("packet_encoding"))
        val transport = proxy.getJSONObject("transport")
        assertEquals("ws", transport.getString("type"))
        assertEquals("edge.example.invalid", transport.getJSONObject("headers").getString("Host"))
        assertEquals("yamux", proxy.getJSONObject("multiplex").getString("protocol"))
    }

    @Test
    fun `trojan tls and hysteria2 configs omit invalid fields and preserve tls`() {
        val trojan = LabProfile(
            protocol = LabProtocol.TROJAN,
            server = "vpn.example.invalid",
            serverPort = 443,
            password = "trojan-lab-password",
            transport = LabTransport.TLS,
            tlsEnabled = true,
            tlsServerName = "vpn.example.invalid",
            multiplexEnabled = true,
            muxProtocol = MuxProtocol.H2MUX
        )
        val trojanOut = SingBoxConfigBuilder.buildProxyOutbound(trojan)
        assertEquals("trojan", trojanOut.getString("type"))
        assertTrue(trojanOut.getJSONObject("tls").getBoolean("enabled"))
        assertEquals("h2mux", trojanOut.getJSONObject("multiplex").getString("protocol"))
        assertNull(trojanOut.optJSONObject("transport"))

        val hy2 = LabProfile(
            protocol = LabProtocol.HYSTERIA2,
            server = "hy2.example.invalid",
            serverPort = 8443,
            password = "hy2-lab-password",
            transport = LabTransport.TCP,
            tlsEnabled = true,
            tlsInsecure = true,
            multiplexEnabled = false,
            hysteriaUpMbps = 50,
            hysteriaDownMbps = 100
        )
        val hy2Out = SingBoxConfigBuilder.buildProxyOutbound(hy2)
        assertEquals("hysteria2", hy2Out.getString("type"))
        assertEquals(50, hy2Out.getInt("up_mbps"))
        assertEquals(100, hy2Out.getInt("down_mbps"))
        assertNotNull(hy2Out.optJSONObject("tls"))
        assertEquals("h3", hy2Out.getJSONObject("tls").getJSONArray("alpn").getString(0))
        assertNull(hy2Out.optJSONObject("transport"))
        assertNull(hy2Out.optJSONObject("multiplex"))
    }

    @Test
    fun `fakeip disabled omits fakeip server and disables store_fakeip`() {
        val profile = LabProfile(
            protocol = LabProtocol.VMESS,
            server = "203.0.113.10",
            serverPort = 80,
            uuid = testUuid,
            fakeIpEnabled = false,
            multiplexEnabled = false
        )
        val root = SingBoxConfigBuilder.build(profile, "/tmp/cache.db")
        val dns = root.getJSONObject("dns")
        assertEquals(2, dns.getJSONArray("servers").length())
        assertEquals(0, dns.getJSONArray("rules").length())
        assertFalse(root.getJSONObject("experimental").getJSONObject("cache_file").getBoolean("store_fakeip"))
    }

    @Test
    fun `explicit udp direct dns and external tun socks-only mode build cleanly`() {
        val profile = LabProfile(
            protocol = LabProtocol.VLESS,
            server = "203.0.113.10",
            serverPort = 443,
            uuid = testUuid,
            transport = LabTransport.TLS,
            tlsEnabled = true,
            multiplexEnabled = false,
            directDnsServer = "1.1.1.1",
            socksInboundPort = 2080
        )

        val root = SingBoxConfigBuilder.build(
            profile = profile,
            cacheDbPath = "/tmp/cache.db",
            includeTunInbound = false
        )

        val inbounds = root.getJSONArray("inbounds")
        assertEquals(1, inbounds.length())
        assertEquals("socks", inbounds.getJSONObject(0).getString("type"))
        assertEquals(2080, inbounds.getJSONObject(0).getInt("listen_port"))

        val dnsDirect = root.getJSONObject("dns").getJSONArray("servers").getJSONObject(0)
        assertEquals("dns-direct", dnsDirect.getString("tag"))
        assertEquals("udp", dnsDirect.getString("type"))
        assertEquals("1.1.1.1", dnsDirect.getString("server"))
    }
}
