package com.joif.lab.ui

import android.app.Application
import android.content.Intent
import android.os.Debug
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.joif.lab.config.ProfileJsonCodec
import com.joif.lab.config.ProfileValidator
import com.joif.lab.config.SingBoxConfigBuilder
import com.joif.lab.config.ValidationResult
import com.joif.lab.logging.LabLogEntry
import com.joif.lab.logging.LabLogger
import com.joif.lab.logging.LogSanitizer
import com.joif.lab.model.DiagnosticReport
import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import com.joif.lab.model.LiveMetrics
import com.joif.lab.model.MuxProtocol
import com.joif.lab.model.TunnelState
import com.joif.lab.probe.RawHttpPayloadTester
import com.joif.lab.probe.RawProbeResult
import com.joif.lab.probe.TunnelDiagnosticRunner
import com.joif.lab.storage.ProfileRepository
import com.joif.lab.vpn.LabVpnBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class LabTab(val label: String) {
    TUNNEL("Túnel & Lab"),
    PROFILE("Perfil"),
    LOGS("Logs & JSON")
}

data class LabUiState(
    val selectedTab: LabTab = LabTab.TUNNEL,
    val profiles: List<LabProfile> = emptyList(),
    val activeProfile: LabProfile = LabProfile(),
    val validation: ValidationResult = ValidationResult(emptyList()),
    val tunnelState: TunnelState = TunnelState.Disconnected,
    val liveMetrics: LiveMetrics = LiveMetrics(),
    val diagnosticReport: DiagnosticReport = DiagnosticReport(),
    val rawProbeRunning: Boolean = false,
    val rawProbeResult: RawProbeResult? = null,
    val logs: List<LabLogEntry> = emptyList(),
    val snackbarMessage: String? = null
)

class LabViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = ProfileRepository(application)

    private val _selectedTab = MutableStateFlow(LabTab.TUNNEL)
    private val _profiles = MutableStateFlow<List<LabProfile>>(emptyList())
    private val _activeId = MutableStateFlow("")
    private val _diagnosticReport = MutableStateFlow(DiagnosticReport())
    private val _rawProbeRunning = MutableStateFlow(false)
    private val _rawProbeResult = MutableStateFlow<RawProbeResult?>(null)
    private val _snackbar = MutableStateFlow<String?>(null)
    private val _localPssKb = MutableStateFlow(0)

    val uiState: StateFlow<LabUiState> = combine(
        listOf(
            _selectedTab,
            _profiles,
            _activeId,
            LabVpnBridge.tunnelState,
            LabVpnBridge.liveMetrics,
            _diagnosticReport,
            _rawProbeRunning,
            _rawProbeResult,
            LabLogger.entries,
            _snackbar,
            _localPssKb
        )
    ) { values: Array<Any?> ->
        val tab = values[0] as LabTab
        @Suppress("UNCHECKED_CAST")
        val list = values[1] as List<LabProfile>
        val activeId = values[2] as String
        val tunnelState = values[3] as TunnelState
        val bridgeMetrics = values[4] as LiveMetrics
        val diag = values[5] as DiagnosticReport
        val rawRunning = values[6] as Boolean
        val rawResult = values[7] as RawProbeResult?
        @Suppress("UNCHECKED_CAST")
        val logs = values[8] as List<LabLogEntry>
        val snack = values[9] as String?
        val pssKb = values[10] as Int

        val active = list.firstOrNull { it.id == activeId } ?: list.firstOrNull() ?: LabProfile()
        val effectiveMetrics = if (bridgeMetrics.pssKb > 0) bridgeMetrics else bridgeMetrics.copy(pssKb = pssKb)
        LabUiState(
            selectedTab = tab,
            profiles = list,
            activeProfile = active,
            validation = ProfileValidator.validate(active),
            tunnelState = tunnelState,
            liveMetrics = effectiveMetrics,
            diagnosticReport = diag,
            rawProbeRunning = rawRunning,
            rawProbeResult = rawResult,
            logs = logs,
            snackbarMessage = snack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LabUiState()
    )

    init {
        val loaded = repo.loadProfiles()
        val savedActive = repo.loadActiveProfileId()
        _profiles.value = loaded
        _activeId.value = loaded.firstOrNull { it.id == savedActive }?.id ?: loaded.first().id

        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                _localPssKb.value = runCatching { Debug.getPss().toInt() }.getOrDefault(0)
                delay(1_500L)
            }
        }
    }

    fun selectTab(tab: LabTab) {
        _selectedTab.value = tab
    }

    fun selectProfile(id: String) {
        _activeId.value = id
        repo.saveActiveProfileId(id)
    }

    fun createNewProfile() {
        val count = _profiles.value.size + 1
        val created = LabProfile(
            id = UUID.randomUUID().toString(),
            name = "Lab #$count"
        )
        val updated = _profiles.value + created
        _profiles.value = updated
        _activeId.value = created.id
        repo.saveProfiles(updated)
        repo.saveActiveProfileId(created.id)
    }

    fun deleteActiveProfile() {
        val current = _profiles.value
        if (current.size <= 1) {
            postMessage("Debe quedar al menos un perfil.")
            return
        }
        val activeId = _activeId.value
        val updated = current.filterNot { it.id == activeId }
        _profiles.value = updated
        _activeId.value = updated.first().id
        repo.saveProfiles(updated)
        repo.saveActiveProfileId(_activeId.value)
    }

    fun updateActiveProfile(transform: (LabProfile) -> LabProfile) {
        val activeId = _activeId.value
        val updated = _profiles.value.map { profile ->
            if (profile.id == activeId) transform(profile) else profile
        }
        _profiles.value = updated
        repo.saveProfiles(updated)
    }

    fun toggleMultiplex(enabled: Boolean) {
        updateActiveProfile { p ->
            if (enabled && p.protocol == LabProtocol.SHADOWSOCKS && p.ssUdpOverTcp) {
                postMessage("Shadowsocks: se desactivó udp_over_tcp para habilitar multiplex (DEC-05).")
                p.copy(multiplexEnabled = true, ssUdpOverTcp = false)
            } else if (enabled && p.protocol == LabProtocol.HYSTERIA2) {
                postMessage("Hysteria2 usa streams QUIC nativos; multiplex no aplica.")
                p
            } else {
                p.copy(multiplexEnabled = enabled)
            }
        }
    }

    fun toggleShadowsocksUdpOverTcp(enabled: Boolean) {
        updateActiveProfile { p ->
            if (enabled && p.multiplexEnabled) {
                postMessage("Shadowsocks: se desactivó multiplex para habilitar udp_over_tcp (DEC-05).")
                p.copy(ssUdpOverTcp = true, multiplexEnabled = false)
            } else {
                p.copy(ssUdpOverTcp = enabled)
            }
        }
    }

    fun importProfileJson(rawJson: String) {
        runCatching {
            val imported = ProfileJsonCodec.importFromJson(rawJson)
            val updated = _profiles.value + imported
            _profiles.value = updated
            _activeId.value = imported.id
            repo.saveProfiles(updated)
            repo.saveActiveProfileId(imported.id)
            LabLogger.i("Profile", "Perfil importado: ${imported.name} (${imported.protocol.displayName})")
            postMessage("Perfil importado: ${imported.name}")
        }.onFailure { err ->
            LabLogger.w("Profile", "Error importando JSON: ${err.message}")
            postMessage("Error JSON: ${err.message}")
        }
    }

    fun exportActiveProfileJson(): String {
        return ProfileJsonCodec.exportProfileJson(uiState.value.activeProfile)
    }

    fun buildSanitizedSingBoxPreview(): String {
        val profile = uiState.value.activeProfile
        val validation = ProfileValidator.validate(profile)
        if (!validation.isValid) {
            return "// Perfil inválido:\n// " + validation.errors.joinToString("\n// ")
        }
        val cachePath = File(getApplication<Application>().filesDir, "cache.db").absolutePath
        val raw = SingBoxConfigBuilder.buildFormattedJson(
            profile = profile,
            cacheDbPath = cachePath,
            includeTunInbound = profile.tunEngine != com.joif.lab.model.TunEngineMode.HEV_SOCKS5
        )
        val secrets = listOf(profile.uuid, profile.password).filter { it.isNotBlank() }
        return LogSanitizer.sanitize(raw, secrets)
    }

    fun buildSanitizedLogsText(): String {
        val profile = uiState.value.activeProfile
        val secrets = listOf(profile.uuid, profile.password).filter { it.isNotBlank() }
        return LabLogger.exportSanitized(secrets)
    }

    fun runThreeStepDiagnostic() {
        if (_diagnosticReport.value.running) return
        val profile = uiState.value.activeProfile
        val validation = ProfileValidator.validate(profile)
        if (!validation.isValid) {
            postMessage(validation.errors.first())
            return
        }
        val vpnConnected = LabVpnBridge.tunnelState.value is TunnelState.Connected
        viewModelScope.launch(Dispatchers.IO) {
            LabLogger.i("Diag", "Iniciando diagnóstico 3 pasos (${profile.server}:${profile.serverPort})")
            val finalReport = TunnelDiagnosticRunner.runThreeStepDiagnostic(
                profile = profile,
                vpnConnected = vpnConnected,
                socketProtector = LabVpnBridge.socketProtector
            ) { progress ->
                _diagnosticReport.value = progress
            }
            val measuredRtt = finalReport.step3Tunnel204.latencyMs ?: finalReport.step1Tcp.latencyMs
            if (measuredRtt != null) {
                LabVpnBridge.updateMetrics(
                    LabVpnBridge.liveMetrics.value.copy(lastRttMs = measuredRtt)
                )
            }
            LabLogger.i("Diag", "Diagnóstico finalizado: ${finalReport.summary}")
        }
    }

    fun runRawHttpProbe() {
        if (_rawProbeRunning.value) return
        val profile = uiState.value.activeProfile
        if (profile.server.isBlank() || profile.serverPort !in 1..65535) {
            postMessage("Configura servidor y puerto válidos primero.")
            return
        }
        _rawProbeRunning.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val payload = if (profile.preDialerEnabled && profile.customHttpPayload.isNotBlank()) {
                profile.customHttpPayload
            } else {
                null
            }
            LabLogger.i("RawProbe", "Probando handshake crudo TCP/HTTP contra ${profile.server}:${profile.serverPort}")
            val res = RawHttpPayloadTester.executeRawProbe(
                profile = profile,
                customPayloadTemplate = payload,
                socketProtector = LabVpnBridge.socketProtector
            )
            _rawProbeResult.value = res
            _rawProbeRunning.value = false
            LabLogger.i(
                "RawProbe",
                if (res.error == null) "Respuesta: ${res.statusLine} (${res.totalLatencyMs} ms)"
                else "Fallo: ${res.error}"
            )
        }
    }

    fun writeSanitizedLogFile(): File? {
        return runCatching {
            val dir = File(getApplication<Application>().cacheDir, "logs").apply { mkdirs() }
            val out = File(dir, "joif-lab-logs.txt")
            out.writeText(buildSanitizedLogsText(), Charsets.UTF_8)
            out
        }.getOrNull()
    }

    fun postMessage(msg: String) {
        _snackbar.value = msg
    }

    fun clearMessage() {
        _snackbar.value = null
    }
}
