package com.joif.lab

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.joif.lab.config.ProfileJsonCodec
import com.joif.lab.logging.LabLogger
import com.joif.lab.model.TunnelState
import com.joif.lab.ui.LabScreen
import com.joif.lab.ui.LabViewModel
import com.joif.lab.ui.theme.JoifLabTheme
import com.joif.lab.vpn.LabVpnBridge
import com.joif.lab.vpn.LabVpnService

class MainActivity : ComponentActivity() {
    private val viewModel: LabViewModel by lazy {
        ViewModelProvider(this)[LabViewModel::class.java]
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startTunnelService()
        } else {
            LabLogger.w("VPN", "Permiso VpnService denegado por el usuario")
            viewModel.postMessage("Permiso VPN denegado.")
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Optional on Android 13+; service works either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestOptionalNotificationPermission()

        setContent {
            JoifLabTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                LabScreen(
                    state = state,
                    onSelectTab = viewModel::selectTab,
                    onToggleConnect = { handleToggleTunnel(state.tunnelState) },
                    onSelectProfile = viewModel::selectProfile,
                    onCreateProfile = viewModel::createNewProfile,
                    onDeleteProfile = viewModel::deleteActiveProfile,
                    onUpdateProfile = viewModel::updateActiveProfile,
                    onToggleMux = viewModel::toggleMultiplex,
                    onToggleSsUdpOverTcp = viewModel::toggleShadowsocksUdpOverTcp,
                    onImportJson = viewModel::importProfileJson,
                    onCopyToClipboard = ::copyToClipboard,
                    onReadClipboard = ::readFromClipboard,
                    onExportSingBoxPreview = viewModel::buildSanitizedSingBoxPreview,
                    onExportProfileJson = viewModel::exportActiveProfileJson,
                    onRunDiagnostic = viewModel::runThreeStepDiagnostic,
                    onRunRawProbe = viewModel::runRawHttpProbe,
                    onCopySanitizedLogs = {
                        copyToClipboard("Logs JOIF-lab", viewModel.buildSanitizedLogsText())
                    },
                    onShareSanitizedLogs = ::shareSanitizedLogs,
                    onClearLogs = LabLogger::clear,
                    onSnackbarShown = viewModel::clearMessage
                )
            }
        }
    }

    private fun handleToggleTunnel(current: TunnelState) {
        if (current is TunnelState.Connected || current is TunnelState.Connecting) {
            startService(
                Intent(this, LabVpnService::class.java).apply {
                    action = LabVpnBridge.ACTION_STOP
                }
            )
            return
        }
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            startTunnelService()
        }
    }

    private fun startTunnelService() {
        val active = viewModel.uiState.value.activeProfile
        val profileJson = ProfileJsonCodec.exportProfileJson(active)
        val intent = Intent(this, LabVpnService::class.java).apply {
            action = LabVpnBridge.ACTION_START
            putExtra(LabVpnBridge.EXTRA_PROFILE_JSON, profileJson)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun requestOptionalNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        viewModel.postMessage("$label copiado al portapapeles.")
    }

    private fun readFromClipboard(): String {
        val cm = getSystemService(ClipboardManager::class.java) ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
    }

    private fun shareSanitizedLogs() {
        val file = viewModel.writeSanitizedLogFile()
        if (file == null) {
            viewModel.postMessage("No se pudo escribir el archivo de logs.")
            return
        }
        val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "Exportar logs sanitizados JOIF-lab"))
    }
}
