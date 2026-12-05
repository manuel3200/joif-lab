package com.joif.lab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.joif.lab.logging.LabLogEntry
import com.joif.lab.logging.LogLevel
import com.joif.lab.model.DiagnosticStepResult
import com.joif.lab.model.DiagnosticStepStatus
import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import com.joif.lab.model.MuxProtocol
import com.joif.lab.model.TunEngineMode
import com.joif.lab.model.TunStack
import com.joif.lab.model.TunnelState
import com.joif.lab.ui.theme.LabColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LabScreen(
    state: LabUiState,
    onSelectTab: (LabTab) -> Unit,
    onToggleConnect: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: () -> Unit,
    onDeleteProfile: () -> Unit,
    onUpdateProfile: ((LabProfile) -> LabProfile) -> Unit,
    onToggleMux: (Boolean) -> Unit,
    onToggleSsUdpOverTcp: (Boolean) -> Unit,
    onImportJson: (String) -> Unit,
    onCopyToClipboard: (label: String, text: String) -> Unit,
    onReadClipboard: () -> String,
    onExportSingBoxPreview: () -> String,
    onExportProfileJson: () -> String,
    onRunDiagnostic: () -> Unit,
    onRunRawProbe: () -> Unit,
    onCopySanitizedLogs: () -> Unit,
    onShareSanitizedLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onSnackbarShown: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onSnackbarShown()
    }

    var showImportDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = LabColors.Background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LabHeaderBar(
                profile = state.activeProfile,
                tunnelState = state.tunnelState,
                isValid = state.validation.isValid,
                onToggleConnect = onToggleConnect
            )
        },
        bottomBar = {
            NavigationBar(containerColor = LabColors.Surface) {
                NavigationBarItem(
                    selected = state.selectedTab == LabTab.TUNNEL,
                    onClick = { onSelectTab(LabTab.TUNNEL) },
                    icon = { Icon(Icons.Outlined.Speed, contentDescription = null) },
                    label = { Text(LabTab.TUNNEL.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == LabTab.PROFILE,
                    onClick = { onSelectTab(LabTab.PROFILE) },
                    icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                    label = { Text(LabTab.PROFILE.label) }
                )
                NavigationBarItem(
                    selected = state.selectedTab == LabTab.LOGS,
                    onClick = { onSelectTab(LabTab.LOGS) },
                    icon = { Icon(Icons.Outlined.Terminal, contentDescription = null) },
                    label = { Text(LabTab.LOGS.label) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            when (state.selectedTab) {
                LabTab.TUNNEL -> TunnelAndDiagnosticsTab(
                    state = state,
                    onRunDiagnostic = onRunDiagnostic,
                    onRunRawProbe = onRunRawProbe,
                    onCopyAdbForward = {
                        val p = state.activeProfile.socksInboundPort
                        onCopyToClipboard("adb forward", "adb forward tcp:$p tcp:$p")
                    }
                )
                LabTab.PROFILE -> ProfileEditorTab(
                    state = state,
                    onSelectProfile = onSelectProfile,
                    onCreateProfile = onCreateProfile,
                    onDeleteProfile = onDeleteProfile,
                    onUpdateProfile = onUpdateProfile,
                    onToggleMux = onToggleMux,
                    onToggleSsUdpOverTcp = onToggleSsUdpOverTcp,
                    onOpenImportDialog = { showImportDialog = true },
                    onCopyProfileJson = {
                        onCopyToClipboard("Perfil JSON", onExportProfileJson())
                    },
                    onCopySingBoxJson = {
                        onCopyToClipboard("sing-box JSON", onExportSingBoxPreview())
                    }
                )
                LabTab.LOGS -> LogsAndJsonTab(
                    logs = state.logs,
                    buildJsonPreview = onExportSingBoxPreview,
                    onCopySanitizedLogs = onCopySanitizedLogs,
                    onShareSanitizedLogs = onShareSanitizedLogs,
                    onClearLogs = onClearLogs,
                    onCopyPreview = { json -> onCopyToClipboard("sing-box JSON", json) }
                )
            }
        }
    }

    if (showImportDialog) {
        ImportJsonDialog(
            initialText = onReadClipboard(),
            onDismiss = { showImportDialog = false },
            onConfirm = { raw ->
                showImportDialog = false
                onImportJson(raw)
            }
        )
    }
}

@Composable
private fun LabHeaderBar(
    profile: LabProfile,
    tunnelState: TunnelState,
    isValid: Boolean,
    onToggleConnect: () -> Unit
) {
    val isConnected = tunnelState is TunnelState.Connected
    val isBusy = tunnelState is TunnelState.Connecting || tunnelState is TunnelState.Stopping

    val (statusLabel, statusColor) = when (tunnelState) {
        is TunnelState.Disconnected -> "DESCONECTADO" to LabColors.TextSecondary
        is TunnelState.Connecting -> "CONECTANDO…" to LabColors.Warning
        is TunnelState.Connected -> "ACTIVO · ${tunnelState.tunEngineLabel} · :${tunnelState.socksPort}" to LabColors.Success
        is TunnelState.Stopping -> "DETENIENDO…" to LabColors.Warning
        is TunnelState.Error -> "ERROR" to LabColors.Danger
    }

    Surface(
        color = LabColors.Surface,
        border = BorderStroke(1.dp, LabColors.Border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "JOIF LAB · sing-box v1.14.7",
                        style = MaterialTheme.typography.titleLarge,
                        color = LabColors.TextPrimary
                    )
                    Text(
                        text = "${profile.name} (${profile.tunEngine.id} · ${profile.protocol.displayName} · ${profile.transport.id})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LabColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onToggleConnect,
                    enabled = !isBusy && (isConnected || isValid),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isConnected) LabColors.Danger else LabColors.Accent
                    )
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LabColors.Background
                        )
                    } else {
                        Icon(
                            imageVector = if (isConnected) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            isConnected -> "DETENER"
                            tunnelState is TunnelState.Connecting -> "INICIANDO"
                            tunnelState is TunnelState.Stopping -> "CERRANDO"
                            else -> "CONECTAR"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (tunnelState is TunnelState.Error) {
                    Text(
                        text = tunnelState.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = LabColors.Danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .weight(1f)
                    )
                } else {
                    Text(
                        text = "GPL-3.0 + MIT hev · v0.2.0-lab",
                        style = MaterialTheme.typography.labelSmall,
                        color = LabColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun TunnelAndDiagnosticsTab(
    state: LabUiState,
    onRunDiagnostic: () -> Unit,
    onRunRawProbe: () -> Unit,
    onCopyAdbForward: () -> Unit
) {
    val metrics = state.liveMetrics
    val profile = state.activeProfile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Real-time Metrics Card
        LabCard(title = "Telemetría en Tiempo Real") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricCell("RX (Bajada)", formatRate(metrics.rxBps), "Total ${formatBytes(metrics.rxTotalBytes)}", Modifier.weight(1f))
                MetricCell("TX (Subida)", formatRate(metrics.txBps), "Total ${formatBytes(metrics.txTotalBytes)}", Modifier.weight(1f))
            }
            HorizontalDivider(color = LabColors.Border)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricCell(
                    "RAM (Debug.getPss)",
                    if (metrics.pssKb > 0) String.format(Locale.US, "%.1f MB", metrics.pssKb / 1024.0) else "—",
                    "${metrics.pssKb} KB",
                    Modifier.weight(1f)
                )
                MetricCell(
                    "Red / RTT",
                    metrics.lastRttMs?.let { "$it ms" } ?: "—",
                    metrics.activeNetworkLabel,
                    Modifier.weight(1f)
                )
            }
            HorizontalDivider(color = LabColors.Border)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SOCKS5 Auxiliar Local", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextPrimary)
                    Text(
                        "127.0.0.1:${profile.socksInboundPort} · adb forward tcp:${profile.socksInboundPort} tcp:${profile.socksInboundPort}",
                        style = MaterialTheme.typography.labelSmall,
                        color = LabColors.AccentGlow
                    )
                }
                IconButton(onClick = onCopyAdbForward) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copiar adb forward", tint = LabColors.Accent)
                }
            }
        }

        // 3-Step Tunnel Diagnostic Card
        LabCard(title = "Diagnóstico 3 Pasos") {
            Button(
                onClick = onRunDiagnostic,
                enabled = !state.diagnosticReport.running,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (state.diagnosticReport.running) "Ejecutando diagnóstico…" else "Ejecutar Diagnóstico 3 Pasos")
            }

            DiagnosticStepRow(state.diagnosticReport.step1Tcp)
            DiagnosticStepRow(state.diagnosticReport.step2Transport)
            DiagnosticStepRow(state.diagnosticReport.step3Tunnel204)

            Text(
                text = state.diagnosticReport.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.AccentGlow
            )
        }

        // Raw HTTP Handshake Probe Card
        LabCard(title = "Handshake Crudo / Pre-Dialer") {
            Text(
                text = "Prueba TCP + HTTP/WS/HTTPUpgrade directo contra ${profile.server}:${profile.serverPort} (usa plantilla personalizada si Pre-dialer está activo).",
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary
            )
            OutlinedButton(
                onClick = onRunRawProbe,
                enabled = !state.rawProbeRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.rawProbeRunning) "Enviando probe crudo…" else "Test Payload Crudo")
            }

            state.rawProbeResult?.let { res ->
                val color = if (res.success) LabColors.Success else LabColors.Danger
                Text(
                    text = "${res.statusLine} · TCP ${res.tcpLatencyMs} ms · Total ${res.totalLatencyMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = color
                )
                if (res.error != null) {
                    Text(res.error, style = MaterialTheme.typography.labelSmall, color = LabColors.Danger)
                }
                if (res.responsePreview.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            text = res.responsePreview,
                            style = MaterialTheme.typography.labelSmall,
                            color = LabColors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditorTab(
    state: LabUiState,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: () -> Unit,
    onDeleteProfile: () -> Unit,
    onUpdateProfile: ((LabProfile) -> LabProfile) -> Unit,
    onToggleMux: (Boolean) -> Unit,
    onToggleSsUdpOverTcp: (Boolean) -> Unit,
    onOpenImportDialog: () -> Unit,
    onCopyProfileJson: () -> Unit,
    onCopySingBoxJson: () -> Unit
) {
    val profile = state.activeProfile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Profile switcher + Clipboard JSON
        LabCard(title = "Perfiles y JSON (Portapapeles)") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.profiles.forEach { item ->
                    FilterChip(
                        selected = item.id == profile.id,
                        onClick = { onSelectProfile(item.id) },
                        label = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onCreateProfile) { Text("+ Nuevo") }
                OutlinedButton(onClick = onDeleteProfile) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Eliminar")
                }
                OutlinedButton(onClick = onOpenImportDialog) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Importar JSON")
                }
                OutlinedButton(onClick = onCopyProfileJson) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copiar Perfil")
                }
                OutlinedButton(onClick = onCopySingBoxJson) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copiar sing-box")
                }
            }
        }

        // Validation Banner
        if (!state.validation.isValid || state.validation.warnings.isNotEmpty()) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (!state.validation.isValid) LabColors.Danger.copy(alpha = 0.14f)
                    else LabColors.Warning.copy(alpha = 0.14f)
                ),
                border = BorderStroke(
                    1.dp,
                    if (!state.validation.isValid) LabColors.Danger else LabColors.Warning
                )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.validation.errors.forEach { err ->
                        Text("• $err", style = MaterialTheme.typography.bodyMedium, color = LabColors.Danger)
                    }
                    state.validation.warnings.forEach { warn ->
                        Text("• $warn", style = MaterialTheme.typography.bodyMedium, color = LabColors.Warning)
                    }
                }
            }
        }

        // Core Protocol & Endpoint
        LabCard(title = "Protocolo y Endpoint (sing-box v1.14.7)") {
            LabTextField(
                label = "Nombre del perfil",
                value = profile.name,
                onValueChange = { v -> onUpdateProfile { it.copy(name = v) } }
            )

            Text("Protocolo", style = MaterialTheme.typography.bodyMedium, color = LabColors.TextSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabProtocol.entries.forEach { proto ->
                    FilterChip(
                        selected = profile.protocol == proto,
                        onClick = {
                            onUpdateProfile { p ->
                                val adjusted = p.copy(protocol = proto)
                                if (proto == LabProtocol.HYSTERIA2) {
                                    adjusted.copy(
                                        transport = LabTransport.TCP,
                                        tlsEnabled = true,
                                        multiplexEnabled = false
                                    )
                                } else {
                                    adjusted
                                }
                            }
                        },
                        label = { Text(proto.displayName) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabTextField(
                    label = "Servidor (IP / Host)",
                    value = profile.server,
                    onValueChange = { v -> onUpdateProfile { it.copy(server = v) } },
                    modifier = Modifier.weight(2f)
                )
                LabTextField(
                    label = "Puerto",
                    value = profile.serverPort.toString(),
                    keyboardType = KeyboardType.Number,
                    onValueChange = { v ->
                        val port = v.filter { it.isDigit() }.toIntOrNull() ?: 0
                        onUpdateProfile { it.copy(serverPort = port) }
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            when (profile.protocol) {
                LabProtocol.VMESS -> {
                    LabTextField(
                        label = "UUID (AEAD alter_id=0)",
                        value = profile.uuid,
                        onValueChange = { v -> onUpdateProfile { it.copy(uuid = v) } }
                    )
                    LabTextField(
                        label = "Cipher (auto / aes-128-gcm / chacha20-poly1305)",
                        value = profile.vmessSecurity,
                        onValueChange = { v -> onUpdateProfile { it.copy(vmessSecurity = v) } }
                    )
                }
                LabProtocol.VLESS -> {
                    LabTextField(
                        label = "UUID",
                        value = profile.uuid,
                        onValueChange = { v -> onUpdateProfile { it.copy(uuid = v) } }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LabTextField(
                            label = "Flow (opcional, ej. xtls-rprx-vision)",
                            value = profile.vlessFlow,
                            onValueChange = { v -> onUpdateProfile { it.copy(vlessFlow = v) } },
                            modifier = Modifier.weight(1f)
                        )
                        LabTextField(
                            label = "Packet Encoding (xudp / none)",
                            value = profile.vlessPacketEncoding,
                            onValueChange = { v -> onUpdateProfile { it.copy(vlessPacketEncoding = v) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                LabProtocol.SHADOWSOCKS -> {
                    LabTextField(
                        label = "Método Cipher (ej. 2022-blake3-aes-128-gcm)",
                        value = profile.ssMethod,
                        onValueChange = { v -> onUpdateProfile { it.copy(ssMethod = v) } }
                    )
                    LabTextField(
                        label = "Password / PSK",
                        value = profile.password,
                        onValueChange = { v -> onUpdateProfile { it.copy(password = v) } }
                    )
                    SwitchRow(
                        label = "UDP over TCP (conflicto con multiplex)",
                        checked = profile.ssUdpOverTcp,
                        onCheckedChange = onToggleSsUdpOverTcp
                    )
                }
                LabProtocol.TROJAN -> {
                    LabTextField(
                        label = "Password Trojan",
                        value = profile.password,
                        onValueChange = { v -> onUpdateProfile { it.copy(password = v) } }
                    )
                }
                LabProtocol.HYSTERIA2 -> {
                    LabTextField(
                        label = "Password Hysteria2",
                        value = profile.password,
                        onValueChange = { v -> onUpdateProfile { it.copy(password = v) } }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LabTextField(
                            label = "Up Mbps (0=BBR)",
                            value = profile.hysteriaUpMbps.toString(),
                            keyboardType = KeyboardType.Number,
                            onValueChange = { v ->
                                onUpdateProfile { it.copy(hysteriaUpMbps = v.toIntOrNull() ?: 0) }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        LabTextField(
                            label = "Down Mbps (0=BBR)",
                            value = profile.hysteriaDownMbps.toString(),
                            keyboardType = KeyboardType.Number,
                            onValueChange = { v ->
                                onUpdateProfile { it.copy(hysteriaDownMbps = v.toIntOrNull() ?: 0) }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Transport & TLS
        LabCard(title = "Transporte y TLS") {
            if (profile.protocol != LabProtocol.HYSTERIA2) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabTransport.entries.forEach { t ->
                        FilterChip(
                            selected = profile.transport == t,
                            onClick = {
                                onUpdateProfile { p ->
                                    p.copy(
                                        transport = t,
                                        tlsEnabled = if (t == LabTransport.TLS) true else p.tlsEnabled
                                    )
                                }
                            },
                            label = { Text(t.displayName) }
                        )
                    }
                }
                if (profile.transport == LabTransport.WS || profile.transport == LabTransport.HTTPUPGRADE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LabTextField(
                            label = "Path",
                            value = profile.wsPath,
                            onValueChange = { v -> onUpdateProfile { it.copy(wsPath = v) } },
                            modifier = Modifier.weight(1f)
                        )
                        LabTextField(
                            label = "Host header (opcional)",
                            value = profile.wsHost,
                            onValueChange = { v -> onUpdateProfile { it.copy(wsHost = v) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            SwitchRow(
                label = "TLS habilitado",
                checked = profile.effectiveTlsEnabled,
                enabled = profile.protocol != LabProtocol.HYSTERIA2 && profile.transport != LabTransport.TLS,
                onCheckedChange = { v -> onUpdateProfile { it.copy(tlsEnabled = v) } }
            )
            if (profile.effectiveTlsEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabTextField(
                        label = "SNI (server_name)",
                        value = profile.tlsServerName,
                        onValueChange = { v -> onUpdateProfile { it.copy(tlsServerName = v) } },
                        modifier = Modifier.weight(1f)
                    )
                    LabTextField(
                        label = "ALPN (coma-separado)",
                        value = profile.tlsAlpn,
                        onValueChange = { v -> onUpdateProfile { it.copy(tlsAlpn = v) } },
                        modifier = Modifier.weight(1f)
                    )
                }
                SwitchRow(
                    label = "TLS Insecure (solo certificados self-signed de lab)",
                    checked = profile.tlsInsecure,
                    onCheckedChange = { v -> onUpdateProfile { it.copy(tlsInsecure = v) } }
                )
            }
        }

        // Multiplex (sing-mux)
        LabCard(title = "Multiplex (sing-mux)") {
            SwitchRow(
                label = "Habilitar multiplex",
                checked = profile.multiplexEnabled,
                enabled = profile.protocol != LabProtocol.HYSTERIA2,
                onCheckedChange = onToggleMux
            )
            if (profile.multiplexEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MuxProtocol.entries.forEach { m ->
                        FilterChip(
                            selected = profile.muxProtocol == m,
                            onClick = { onUpdateProfile { it.copy(muxProtocol = m) } },
                            label = { Text(m.displayName) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabTextField(
                        label = "max_connections",
                        value = profile.muxMaxConnections.toString(),
                        keyboardType = KeyboardType.Number,
                        onValueChange = { v ->
                            onUpdateProfile { it.copy(muxMaxConnections = v.toIntOrNull() ?: 4) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    LabTextField(
                        label = "min_streams",
                        value = profile.muxMinStreams.toString(),
                        keyboardType = KeyboardType.Number,
                        onValueChange = { v ->
                            onUpdateProfile { it.copy(muxMinStreams = v.toIntOrNull() ?: 4) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                SwitchRow(
                    label = "Padding (sing-mux)",
                    checked = profile.muxPadding,
                    onCheckedChange = { v -> onUpdateProfile { it.copy(muxPadding = v) } }
                )
            }
        }

        // TUN, DNS & Pre-Dialer Lab Options
        LabCard(title = "TUN, DNS (FakeIP) y Pre-Dialer HTTP") {
            Text(
                text = "Motor TUN",
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TunEngineMode.entries.forEach { mode ->
                    FilterChip(
                        selected = profile.tunEngine == mode,
                        onClick = { onUpdateProfile { it.copy(tunEngine = mode) } },
                        label = { Text(mode.displayName) }
                    )
                }
            }
            if (profile.tunEngine == TunEngineMode.HEV_SOCKS5) {
                Text(
                    text = "Modo aislado: hev-socks5-tunnel (C/lwIP) envía TCP+UDP por SOCKS5 127.0.0.1:${profile.socksInboundPort} hacia libbox (sin tun-in).",
                    style = MaterialTheme.typography.labelSmall,
                    color = LabColors.AccentGlow
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TunStack.entries.forEach { st ->
                        FilterChip(
                            selected = profile.tunStack == st,
                            onClick = { onUpdateProfile { it.copy(tunStack = st) } },
                            label = { Text("Stack: ${st.displayName}") }
                        )
                    }
                }
            }
            SwitchRow(
                label = "FakeIP + cache_file persistente (cache.db)",
                checked = profile.fakeIpEnabled,
                onCheckedChange = { v -> onUpdateProfile { it.copy(fakeIpEnabled = v) } }
            )
            Text(
                text = "DNS Directo (para resolver servidor/VPS)",
                style = MaterialTheme.typography.bodyMedium,
                color = LabColors.TextSecondary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = profile.directDnsServer.equals("local", ignoreCase = true) ||
                        profile.directDnsServer.isBlank(),
                    onClick = { onUpdateProfile { it.copy(directDnsServer = "local") } },
                    label = { Text("Sistema Android (local)") }
                )
                FilterChip(
                    selected = profile.directDnsServer.trim() == "1.1.1.1",
                    onClick = { onUpdateProfile { it.copy(directDnsServer = "1.1.1.1") } },
                    label = { Text("1.1.1.1 (UDP)") }
                )
            }
            LabTextField(
                label = "DNS Directo ('local' o IP UDP)",
                value = profile.directDnsServer,
                onValueChange = { v -> onUpdateProfile { it.copy(directDnsServer = v) } }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabTextField(
                    label = "TUN MTU",
                    value = profile.tunMtu.toString(),
                    keyboardType = KeyboardType.Number,
                    onValueChange = { v -> onUpdateProfile { it.copy(tunMtu = v.toIntOrNull() ?: 1400) } },
                    modifier = Modifier.weight(1f)
                )
                LabTextField(
                    label = "SOCKS5 Local Port",
                    value = profile.socksInboundPort.toString(),
                    keyboardType = KeyboardType.Number,
                    onValueChange = { v -> onUpdateProfile { it.copy(socksInboundPort = v.toIntOrNull() ?: 2080) } },
                    modifier = Modifier.weight(1f)
                )
            }
            LabTextField(
                label = "URL Probe 204",
                value = profile.probe204Url,
                onValueChange = { v -> onUpdateProfile { it.copy(probe204Url = v) } }
            )
            LabTextField(
                label = "URL Exit IP",
                value = profile.exitIpUrl,
                onValueChange = { v -> onUpdateProfile { it.copy(exitIpUrl = v) } }
            )
            SwitchRow(
                label = "Usar payload HTTP personalizado en probes",
                checked = profile.preDialerEnabled,
                onCheckedChange = { v -> onUpdateProfile { it.copy(preDialerEnabled = v) } }
            )
            if (profile.preDialerEnabled) {
                OutlinedTextField(
                    value = profile.customHttpPayload,
                    onValueChange = { v -> onUpdateProfile { it.copy(customHttpPayload = v) } },
                    label = { Text("Plantilla HTTP ({host}, {port}, {path}, {ws_key}, {crlf})") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3
                )
            }
        }
    }
}

@Composable
private fun LogsAndJsonTab(
    logs: List<LabLogEntry>,
    buildJsonPreview: () -> String,
    onCopySanitizedLogs: () -> Unit,
    onShareSanitizedLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onCopyPreview: (String) -> Unit
) {
    var showJson by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onCopySanitizedLogs, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copiar Logs")
            }
            OutlinedButton(onClick = onShareSanitizedLogs, modifier = Modifier.weight(1f)) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Exportar")
            }
            OutlinedButton(onClick = onClearLogs) {
                Text("Limpiar")
            }
        }

        OutlinedButton(
            onClick = { showJson = !showJson },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (showJson) "Ocultar Config sing-box v1.14.7 (Sanitizada)" else "Ver Config sing-box v1.14.7 (Sanitizada)")
        }

        if (showJson) {
            val preview = remember(showJson) { buildJsonPreview() }
            Card(
                colors = CardDefaults.cardColors(containerColor = LabColors.Surface),
                border = BorderStroke(1.dp, LabColors.Border),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { onCopyPreview(preview) }) {
                            Text("Copiar JSON")
                        }
                    }
                    SelectionContainer {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.labelSmall,
                            color = LabColors.AccentGlow,
                            modifier = Modifier.verticalScroll(rememberScrollState())
                        )
                    }
                }
            }
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = LabColors.Surface),
                border = BorderStroke(1.dp, LabColors.Border),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (logs.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Sin eventos todavía", color = LabColors.TextSecondary)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(logs.asReversed()) { item ->
                            val levelColor = when (item.level) {
                                LogLevel.ERROR -> LabColors.Danger
                                LogLevel.WARN -> LabColors.Warning
                                LogLevel.INFO -> LabColors.AccentGlow
                                LogLevel.DEBUG -> LabColors.TextSecondary
                            }
                            Text(
                                text = "[${fmt.format(Date(item.timestampMs))}] [${item.tag}] ${item.message}",
                                style = MaterialTheme.typography.labelSmall,
                                color = levelColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStepRow(step: DiagnosticStepResult) {
    val (color, symbol) = when (step.status) {
        DiagnosticStepStatus.PASS -> LabColors.Success to "OK"
        DiagnosticStepStatus.FAIL -> LabColors.Danger to "FAIL"
        DiagnosticStepStatus.RUNNING -> LabColors.Warning to "..."
        DiagnosticStepStatus.SKIPPED -> LabColors.TextSecondary to "SKIP"
        DiagnosticStepStatus.IDLE -> LabColors.TextSecondary to "IDLE"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(step.title, style = MaterialTheme.typography.bodyMedium, color = LabColors.TextPrimary)
            if (step.detail.isNotBlank()) {
                Text(step.detail, style = MaterialTheme.typography.labelSmall, color = LabColors.TextSecondary)
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (step.status == DiagnosticStepStatus.PASS) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            } else if (step.status == DiagnosticStepStatus.FAIL) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(symbol, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ImportJsonDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialText) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Importar Perfil / Config JSON") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Pega perfil JOIF-lab o config/outbound sing-box") },
                minLines = 6,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }) {
                Text("Importar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}

@Composable
private fun LabCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = LabColors.Surface),
        border = BorderStroke(1.dp, LabColors.Border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = LabColors.AccentGlow
            )
            content()
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    primary: String,
    secondary: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = LabColors.TextSecondary)
        Text(primary, style = MaterialTheme.typography.titleMedium, color = LabColors.TextPrimary)
        Text(secondary, style = MaterialTheme.typography.labelSmall, color = LabColors.TextSecondary)
    }
}

@Composable
private fun LabTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) LabColors.TextPrimary else LabColors.TextSecondary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

private fun formatRate(bps: Long): String = when {
    bps < 1024L -> "$bps B/s"
    bps < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", bps / 1024.0)
    else -> String.format(Locale.US, "%.2f MB/s", bps / (1024.0 * 1024.0))
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}
