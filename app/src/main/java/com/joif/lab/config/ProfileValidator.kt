package com.joif.lab.config

import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport

data class ValidationResult(
    val errors: List<String>,
    val warnings: List<String> = emptyList()
) {
    val isValid: Boolean get() = errors.isEmpty()
}

object ProfileValidator {
    private val uuidRegex = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    fun validate(profile: LabProfile): ValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (profile.server.isBlank()) {
            errors += "El servidor (host/IP) es obligatorio."
        }
        if (profile.serverPort !in 1..65535) {
            errors += "Puerto de servidor inválido (${profile.serverPort}). Debe estar entre 1 y 65535."
        }
        if (profile.socksInboundPort !in 1024..65535) {
            errors += "Puerto SOCKS local inválido (${profile.socksInboundPort}). Usa 1024..65535."
        }
        if (profile.tunMtu !in 1280..9000) {
            errors += "MTU inválido (${profile.tunMtu}). Rango recomendado: 1280..1500."
        }

        when (profile.protocol) {
            LabProtocol.VMESS, LabProtocol.VLESS -> {
                if (profile.uuid.isBlank()) {
                    errors += "UUID obligatorio para ${profile.protocol.displayName}."
                } else if (!uuidRegex.matches(profile.uuid.trim())) {
                    errors += "Formato UUID inválido para ${profile.protocol.displayName}."
                }
            }
            LabProtocol.SHADOWSOCKS -> {
                if (profile.ssMethod.isBlank()) {
                    errors += "Método cipher obligatorio para Shadowsocks."
                }
                if (profile.password.isBlank()) {
                    errors += "Password / PSK obligatorio para Shadowsocks."
                }
                if (profile.ssUdpOverTcp && profile.multiplexEnabled) {
                    errors += "Conflicto en Shadowsocks: udp_over_tcp no es compatible con multiplex (DEC-05)."
                }
            }
            LabProtocol.TROJAN -> {
                if (profile.password.isBlank()) {
                    errors += "Password obligatorio para Trojan."
                }
                if (!profile.effectiveTlsEnabled) {
                    warnings += "Trojan normalmente requiere TLS habilitado."
                }
            }
            LabProtocol.HYSTERIA2 -> {
                if (profile.password.isBlank()) {
                    errors += "Password obligatorio para Hysteria2."
                }
                if (profile.transport == LabTransport.WS || profile.transport == LabTransport.HTTPUPGRADE) {
                    errors += "Hysteria2 usa QUIC y no admite transporte WS/HTTPUpgrade."
                }
                if (profile.multiplexEnabled) {
                    errors += "Hysteria2 maneja streams QUIC nativos y no admite multiplex (sing-mux)."
                }
            }
        }

        if (profile.protocol == LabProtocol.VLESS && profile.vlessFlow.isNotBlank()) {
            if (profile.multiplexEnabled) {
                errors += "VLESS flow (${profile.vlessFlow}) no es compatible con multiplex."
            }
            if (profile.transport == LabTransport.WS || profile.transport == LabTransport.HTTPUPGRADE) {
                errors += "VLESS flow (${profile.vlessFlow}) solo aplica sobre TCP+TLS."
            }
            if (!profile.effectiveTlsEnabled) {
                errors += "VLESS flow (${profile.vlessFlow}) requiere TLS habilitado."
            }
        }

        if (profile.multiplexEnabled) {
            if (profile.muxMaxConnections < 1 || profile.muxMaxConnections > 64) {
                errors += "muxMaxConnections debe estar entre 1 y 64."
            }
            if (profile.muxMinStreams < 1 || profile.muxMinStreams > 64) {
                errors += "muxMinStreams debe estar entre 1 y 64."
            }
        }

        if ((profile.transport == LabTransport.WS || profile.transport == LabTransport.HTTPUPGRADE) &&
            !profile.wsPath.startsWith("/")
        ) {
            warnings += "La ruta de transporte debería comenzar con '/'."
        }

        return ValidationResult(errors = errors, warnings = warnings)
    }
}
