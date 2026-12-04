package com.joif.lab.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import com.joif.lab.MainActivity
import com.joif.lab.R
import com.joif.lab.config.ProfileJsonCodec
import com.joif.lab.config.SingBoxConfigBuilder
import com.joif.lab.logging.LabLogger
import com.joif.lab.model.LiveMetrics
import com.joif.lab.model.TunnelState
import io.nekohasekai.libbox.TunOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetAddress

class LabVpnService : VpnService() {

    companion object {
        private const val TAG = "LabVpnService"
        private const val CHANNEL_ID = "joif_lab_vpn_channel"
        private const val NOTIFICATION_ID = 3001
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val controlDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Volatile
    private var activeEngine: SingBoxEngine? = null

    @Volatile
    private var metricsTickerJob: Job? = null

    @Volatile
    private var connectedAtMs: Long = 0L

    @Volatile
    private var latestRxBps: Long = 0L

    @Volatile
    private var latestTxBps: Long = 0L

    @Volatile
    private var latestRxTotal: Long = 0L

    @Volatile
    private var latestTxTotal: Long = 0L

    @Volatile
    private var latestNetworkLabel: String = "Sin red"

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            LabVpnBridge.ACTION_STOP -> {
                val gen = LabVpnBridge.sessionGen.incrementAndGet()
                LabVpnBridge.updateState(TunnelState.Stopping(gen))
                serviceScope.launch(controlDispatcher) {
                    stopInternal(stopServiceAfter = true)
                }
                return START_NOT_STICKY
            }
            LabVpnBridge.ACTION_START, null -> {
                val profileJson = intent?.getStringExtra(LabVpnBridge.EXTRA_PROFILE_JSON)
                if (profileJson.isNullOrBlank()) {
                    LabLogger.w(TAG, "ACTION_START sin perfil; deteniendo servicio")
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (prepare(this) != null) {
                    LabLogger.e(TAG, "Permiso VpnService no concedido")
                    LabVpnBridge.updateState(TunnelState.Error("Permiso VPN no concedido"))
                    stopSelf()
                    return START_NOT_STICKY
                }

                promoteToForeground()
                val gen = LabVpnBridge.sessionGen.incrementAndGet()
                LabVpnBridge.updateState(TunnelState.Connecting(gen))
                serviceScope.launch(controlDispatcher) {
                    startInternal(gen, profileJson)
                }
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        LabLogger.w(TAG, "Permiso VPN revocado por el sistema")
        val gen = LabVpnBridge.sessionGen.incrementAndGet()
        LabVpnBridge.updateState(TunnelState.Stopping(gen))
        serviceScope.launch(controlDispatcher) {
            stopInternal(stopServiceAfter = true)
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        LabVpnBridge.sessionGen.incrementAndGet()
        LabVpnBridge.socketProtector = null
        metricsTickerJob?.cancel()
        runCatching { activeEngine?.stop() }
        activeEngine = null
        LabVpnBridge.updateState(TunnelState.Disconnected)
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startInternal(gen: Long, profileJson: String) {
        stopInternal(stopServiceAfter = false)
        if (LabVpnBridge.sessionGen.get() != gen) return

        runCatching {
            val profile = ProfileJsonCodec.importFromJson(profileJson)
            val cacheDb = File(filesDir, "cache.db").absolutePath
            val singBoxConfig = SingBoxConfigBuilder.buildFormattedJson(
                profile = profile,
                cacheDbPath = cacheDb,
                includeTunInbound = true
            )

            val engine = SingBoxEngine(
                service = this,
                serviceScope = serviceScope,
                onTrafficStats = { rxBps, txBps, rxTotal, txTotal ->
                    latestRxBps = rxBps
                    latestTxBps = txBps
                    latestRxTotal = rxTotal
                    latestTxTotal = txTotal
                    publishMetrics()
                },
                onNetworkLabelChanged = { label ->
                    latestNetworkLabel = label
                    publishMetrics()
                },
                onServiceStopRequested = {
                    val stopGen = LabVpnBridge.sessionGen.incrementAndGet()
                    LabVpnBridge.updateState(TunnelState.Stopping(stopGen))
                    serviceScope.launch(controlDispatcher) {
                        stopInternal(stopServiceAfter = true)
                    }
                }
            )
            activeEngine = engine
            LabVpnBridge.socketProtector = { sock -> protect(sock) }

            engine.start(singBoxConfig)

            if (LabVpnBridge.sessionGen.get() != gen) {
                engine.stop()
                activeEngine = null
                return
            }

            connectedAtMs = System.currentTimeMillis()
            latestRxBps = 0L
            latestTxBps = 0L
            latestRxTotal = 0L
            latestTxTotal = 0L
            startMetricsTicker()

            LabLogger.i(
                TAG,
                "Túnel activo (gen=$gen, ${profile.protocol.displayName}/${profile.transport.id}, SOCKS 127.0.0.1:${profile.socksInboundPort})"
            )
            LabVpnBridge.updateState(
                TunnelState.Connected(
                    sessionGen = gen,
                    profileName = profile.name,
                    socksPort = profile.socksInboundPort,
                    startedAtMs = connectedAtMs
                )
            )
        }.onFailure { err ->
            LabLogger.e(TAG, "Fallo iniciando túnel: ${err.javaClass.simpleName}: ${err.message}")
            val isCurrentGen = LabVpnBridge.sessionGen.get() == gen
            stopInternal(stopServiceAfter = isCurrentGen)
            if (isCurrentGen) {
                LabVpnBridge.updateState(
                    TunnelState.Error(err.message ?: err.javaClass.simpleName)
                )
            }
        }
    }

    private fun stopInternal(stopServiceAfter: Boolean) {
        metricsTickerJob?.cancel()
        metricsTickerJob = null
        LabVpnBridge.socketProtector = null

        val engine = activeEngine
        activeEngine = null
        if (engine != null) {
            runCatching { engine.stop() }
                .onFailure { LabLogger.w(TAG, "Error deteniendo engine: ${it.message}") }
        }

        connectedAtMs = 0L
        latestRxBps = 0L
        latestTxBps = 0L
        latestRxTotal = 0L
        latestTxTotal = 0L
        publishMetrics()

        if (stopServiceAfter) {
            LabVpnBridge.updateState(TunnelState.Disconnected)
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
        }
    }

    private fun startMetricsTicker() {
        metricsTickerJob?.cancel()
        metricsTickerJob = serviceScope.launch {
            while (isActive) {
                publishMetrics()
                delay(1_500L)
            }
        }
    }

    private fun publishMetrics() {
        val pss = runCatching { Debug.getPss().toInt() }.getOrDefault(0)
        val uptime = if (connectedAtMs > 0L) (System.currentTimeMillis() - connectedAtMs) / 1000L else 0L
        LabVpnBridge.updateMetrics(
            LiveMetrics(
                rxBps = latestRxBps,
                txBps = latestTxBps,
                rxTotalBytes = latestRxTotal,
                txTotalBytes = latestTxTotal,
                pssKb = pss,
                lastRttMs = LabVpnBridge.liveMetrics.value.lastRttMs,
                activeNetworkLabel = latestNetworkLabel,
                uptimeSec = uptime
            )
        )
    }

    fun establishTun(options: TunOptions): ParcelFileDescriptor {
        val builder = Builder()
            .setSession("JOIF Lab Tunnel")
            .setMtu(options.mtu.takeIf { it > 0 } ?: 1400)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        var hasInet4 = false
        val inet4Addr = options.inet4Address
        while (inet4Addr.hasNext()) {
            val prefix = inet4Addr.next()
            builder.addAddress(prefix.address(), prefix.prefix())
            hasInet4 = true
        }

        var hasInet6 = false
        val inet6Addr = options.inet6Address
        while (inet6Addr.hasNext()) {
            val prefix = inet6Addr.next()
            builder.addAddress(prefix.address(), prefix.prefix())
            hasInet6 = true
        }

        if (options.autoRoute) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var added4 = false
                val r4 = options.inet4RouteAddress
                while (r4.hasNext()) {
                    val prefix = r4.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                    added4 = true
                }
                if (!added4 && hasInet4) {
                    builder.addRoute("0.0.0.0", 0)
                }

                var added6 = false
                val r6 = options.inet6RouteAddress
                while (r6.hasNext()) {
                    val prefix = r6.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                    added6 = true
                }
                if (!added6 && hasInet6) {
                    builder.addRoute("::", 0)
                }

                val ex4 = options.inet4RouteExcludeAddress
                while (ex4.hasNext()) {
                    val prefix = ex4.next()
                    runCatching {
                        builder.excludeRoute(
                            IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix())
                        )
                    }
                }
                val ex6 = options.inet6RouteExcludeAddress
                while (ex6.hasNext()) {
                    val prefix = ex6.next()
                    runCatching {
                        builder.excludeRoute(
                            IpPrefix(InetAddress.getByName(prefix.address()), prefix.prefix())
                        )
                    }
                }
            } else {
                var added4 = false
                val range4 = options.inet4RouteRange
                while (range4.hasNext()) {
                    val prefix = range4.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                    added4 = true
                }
                if (!added4 && hasInet4) {
                    builder.addRoute("0.0.0.0", 0)
                }

                var added6 = false
                val range6 = options.inet6RouteRange
                while (range6.hasNext()) {
                    val prefix = range6.next()
                    builder.addRoute(prefix.address(), prefix.prefix())
                    added6 = true
                }
                if (!added6 && hasInet6) {
                    builder.addRoute("::", 0)
                }
            }

            var addedDns = false
            runCatching {
                val dnsIter = options.dnsServerAddress
                while (dnsIter.hasNext()) {
                    val dns = dnsIter.next()
                    if (dns.isNotBlank()) {
                        builder.addDnsServer(dns)
                        addedDns = true
                    }
                }
            }
            if (!addedDns && hasInet4) {
                builder.addDnsServer("172.19.0.2")
            }

            val includePkg = options.includePackage
            while (includePkg.hasNext()) {
                val pkg = includePkg.next()
                runCatching { builder.addAllowedApplication(pkg) }
            }
            val excludePkg = options.excludePackage
            while (excludePkg.hasNext()) {
                val pkg = excludePkg.next()
                runCatching { builder.addDisallowedApplication(pkg) }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && options.isHTTPProxyEnabled) {
            val host = options.httpProxyServer
            val port = options.httpProxyServerPort
            if (host.isNotBlank() && port > 0) {
                builder.setHttpProxy(ProxyInfo.buildDirectProxy(host, port))
            }
        }

        return builder.establish()
            ?: throw IllegalStateException("VpnService.Builder.establish() devolvió null")
    }

    private fun promoteToForeground() {
        ensureNotificationChannel()
        val launchIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(getString(R.string.vpn_notification_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.vpn_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        setShowBadge(false)
                    }
                )
            }
        }
    }
}
