package com.joif.lab.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import com.joif.lab.BuildConfig
import com.joif.lab.logging.LabLogger
import com.joif.lab.logging.LogLevel
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.ExchangeContext
import io.nekohasekai.libbox.Func
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Wraps sing-box v1.14.7 CommandServer/PlatformInterface lifecycle per LIBBOX_CONTRACT.md.
 * PlatformInterface and CommandServerHandler callbacks NEVER acquire start/stop locks.
 */
class SingBoxEngine(
    private val service: LabVpnService,
    private val serviceScope: CoroutineScope,
    private val onTrafficStats: (rxBps: Long, txBps: Long, rxTotal: Long, txTotal: Long) -> Unit,
    private val onNetworkLabelChanged: (String) -> Unit,
    private val onServiceStopRequested: () -> Unit
) {
    companion object {
        private const val TAG = "SingBoxEngine"
        private const val SHUTDOWN_WATCHDOG_MS = 3_000L
        private const val GO_FLAG_UP = 1 shl 0
        private const val GO_FLAG_BROADCAST = 1 shl 1
        private const val GO_FLAG_LOOPBACK = 1 shl 2
        private const val GO_FLAG_POINTOPOINT = 1 shl 3
        private const val GO_FLAG_MULTICAST = 1 shl 4
        private const val GO_FLAG_RUNNING = 1 shl 5

        private val setupMutex = Mutex()
        @Volatile
        private var setupCompleted = false

        suspend fun ensureSetup(context: Context) {
            if (setupCompleted) return
            setupMutex.withLock {
                if (setupCompleted) return
                runCatching { Libbox.setLocale(Locale.getDefault().toLanguageTag()) }
                val baseDir = File(context.filesDir, "libbox").apply { mkdirs() }
                val workingDir = File(context.filesDir, "sing-box").apply { mkdirs() }
                val tempDir = File(context.cacheDir, "libbox").apply { mkdirs() }
                val options = SetupOptions().apply {
                    basePath = baseDir.absolutePath
                    workingPath = workingDir.absolutePath
                    tempPath = tempDir.absolutePath
                    fixAndroidStack = true
                    commandServerListenPort = 0
                    logMaxLines = 300L
                    debug = BuildConfig.DEBUG
                }
                Libbox.setup(options)
                setupCompleted = true
                LabLogger.i(TAG, "Libbox initialized (${Libbox.version()} / ${Libbox.goVersion()})")
            }
        }
    }

    private val connectivityManager =
        service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var commandClient: CommandClient? = null

    @Volatile
    private var tunPfd: ParcelFileDescriptor? = null

    @Volatile
    private var interfaceListener: InterfaceUpdateListener? = null

    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var currentActiveNetwork: Network? = null

    private val platformBridge = AndroidPlatformBridge()
    private val serverHandler = AndroidCommandServerHandler()
    private val clientHandler = AndroidCommandClientHandler()

    suspend fun start(configJson: String) {
        ensureSetup(service)
        Libbox.checkConfig(configJson)

        val server = Libbox.newCommandServer(serverHandler, platformBridge)
        commandServer = server
        server.start()

        // OverrideOptions MUST NOT be null in libbox 1.14.7
        server.startOrReloadService(configJson, OverrideOptions())

        // Subscribe to status (1s in nanoseconds) and logs
        runCatching {
            val clientOpts = CommandClientOptions().apply {
                addCommand(Libbox.CommandLog)
                addCommand(Libbox.CommandStatus)
                statusInterval = 1_000_000_000L
            }
            val client = Libbox.newCommandClient(clientHandler, clientOpts)
            commandClient = client
            client.connect()
        }.onFailure { err ->
            LabLogger.w(TAG, "CommandClient stats subscription unavailable: ${err.message}")
        }
    }

    fun stop() {
        unregisterNetworkMonitor()

        val client = commandClient
        commandClient = null
        if (client != null) {
            runCatching { client.disconnect() }
        }

        // Close retained tunPfd BEFORE closeService() (LIBBOX_CONTRACT §5 & §6)
        val pfd = tunPfd
        tunPfd = null
        if (pfd != null) {
            runCatching { pfd.close() }
                .onFailure { LabLogger.w(TAG, "Error closing tunPfd: ${it.message}") }
        }

        val server = commandServer
        commandServer = null
        if (server != null) {
            val done = CompletableDeferred<Unit>()
            val watchdog = serviceScope.launch(Dispatchers.IO) {
                delay(SHUTDOWN_WATCHDOG_MS)
                if (!done.isCompleted) {
                    LabLogger.w(TAG, "CommandServer.closeService() watchdog exceeded ${SHUTDOWN_WATCHDOG_MS}ms")
                }
            }
            runCatching { server.closeService() }
                .onFailure { LabLogger.w(TAG, "closeService warning: ${it.message}") }
            done.complete(Unit)
            watchdog.cancel()
            runCatching { server.close() }
                .onFailure { LabLogger.w(TAG, "server.close warning: ${it.message}") }
        }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback
        networkCallback = null
        interfaceListener = null
        currentActiveNetwork = null
        if (cb != null) {
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
    }

    private fun dispatchDefaultInterfaceUpdate(network: Network?) {
        val listener = interfaceListener ?: return
        if (network == null) {
            onNetworkLabelChanged("Sin red")
            runCatching { listener.updateDefaultInterface("", -1, false, false) }
            return
        }
        val caps = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull()
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return
        }
        val lp = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
        val ifName = lp?.interfaceName ?: return
        val ifIndex = runCatching {
            java.net.NetworkInterface.getByName(ifName)?.index ?: 0
        }.getOrDefault(0)
        val isExpensive = caps?.let {
            !it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } ?: false
        val label = when {
            caps == null -> ifName
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi ($ifName)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Celular ($ifName)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet ($ifName)"
            else -> ifName
        }
        onNetworkLabelChanged(label)
        runCatching { listener.updateDefaultInterface(ifName, ifIndex, isExpensive, false) }
    }

    private fun findBestNonVpnNetwork(): Network? {
        val active = connectivityManager.activeNetwork
        if (active != null) {
            val activeCaps = runCatching { connectivityManager.getNetworkCapabilities(active) }.getOrNull()
            if (activeCaps != null &&
                !activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                return active
            }
        }
        @Suppress("DEPRECATION")
        val candidates = connectivityManager.allNetworks.mapNotNull { net ->
            val caps = runCatching { connectivityManager.getNetworkCapabilities(net) }.getOrNull() ?: return@mapNotNull null
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                return@mapNotNull null
            }
            val score = (if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 100 else 0) +
                when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> 30
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> 20
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> 10
                    else -> 0
                }
            net to score
        }
        return candidates.maxByOrNull { it.second }?.first
    }

    private inner class AndroidPlatformBridge : PlatformInterface {

        override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

        override fun autoDetectInterfaceControl(fd: Int) {
            val protected = service.protect(fd)
            if (!protected) {
                LabLogger.e(TAG, "protect($fd) failed")
                throw IllegalStateException("VpnService.protect($fd) returned false")
            }
        }

        override fun openTun(options: TunOptions): Int {
            val previous = tunPfd
            tunPfd = null
            if (previous != null) {
                runCatching { previous.close() }
            }
            val pfd = service.establishTun(options)
            tunPfd = pfd
            // NEVER call detachFd(): Go calls syscall.Dup(pfd.fd)
            return pfd.fd
        }

        override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
            unregisterNetworkMonitor()
            interfaceListener = listener

            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()

            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull()
                    if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
                    val best = findBestNonVpnNetwork() ?: network
                    currentActiveNetwork = best
                    dispatchDefaultInterfaceUpdate(best)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return
                    val best = findBestNonVpnNetwork() ?: network
                    currentActiveNetwork = best
                    dispatchDefaultInterfaceUpdate(best)
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    if (network == currentActiveNetwork) {
                        dispatchDefaultInterfaceUpdate(network)
                    }
                }

                override fun onLost(network: Network) {
                    val best = findBestNonVpnNetwork()
                    currentActiveNetwork = best
                    dispatchDefaultInterfaceUpdate(best)
                }
            }

            networkCallback = cb
            connectivityManager.registerNetworkCallback(request, cb)
            val initial = findBestNonVpnNetwork()
            currentActiveNetwork = initial
            dispatchDefaultInterfaceUpdate(initial)
        }

        override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
            unregisterNetworkMonitor()
        }

        override fun getInterfaces(): NetworkInterfaceIterator {
            val seenNames = HashSet<String>()
            val items = mutableListOf<NetworkInterface>()
            @Suppress("DEPRECATION")
            val networks = connectivityManager.allNetworks
            for (net in networks) {
                val caps = runCatching { connectivityManager.getNetworkCapabilities(net) }.getOrNull() ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val lp = runCatching { connectivityManager.getLinkProperties(net) }.getOrNull() ?: continue
                val ifName = lp.interfaceName ?: continue
                if (!seenNames.add(ifName)) continue

                val javaIf = runCatching { java.net.NetworkInterface.getByName(ifName) }.getOrNull()
                val addresses = lp.linkAddresses.mapNotNull { la ->
                    val host = la.address?.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                    "$host/${la.prefixLength}"
                }
                val dnsList = lp.dnsServers.mapNotNull { it.hostAddress?.substringBefore('%') }
                val gateways = lp.routes.mapNotNull { route ->
                    val gw = route.gateway ?: return@mapNotNull null
                    if (gw.isAnyLocalAddress) null else gw.hostAddress?.substringBefore('%')
                }

                var flags = GO_FLAG_UP or GO_FLAG_RUNNING
                if (javaIf?.isLoopback == true) flags = flags or GO_FLAG_LOOPBACK
                if (javaIf?.isPointToPoint == true) flags = flags or GO_FLAG_POINTOPOINT
                else flags = flags or GO_FLAG_BROADCAST
                if (javaIf?.supportsMulticast() == true) flags = flags or GO_FLAG_MULTICAST

                val ifType = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }

                items += NetworkInterface().apply {
                    index = javaIf?.index ?: 0
                    mtu = lp.mtu.takeIf { it > 0 } ?: (javaIf?.mtu ?: 1500)
                    name = ifName
                    setAddresses(ListStringIterator(addresses))
                    setFlags(flags)
                    type = ifType
                    setDNSServer(ListStringIterator(dnsList))
                    setGateway(ListStringIterator(gateways))
                    metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                }
            }

            return object : NetworkInterfaceIterator {
                private var idx = 0
                override fun hasNext(): Boolean = idx < items.size
                override fun next(): NetworkInterface = items[idx++]
            }
        }

        override fun localDNSTransport(): LocalDNSTransport? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            return AndroidLocalDnsTransport { currentActiveNetwork ?: findBestNonVpnNetwork() }
        }

        override fun underNetworkExtension(): Boolean = false
        override fun includeAllNetworks(): Boolean = false
        override fun usePlatformBridge(): Boolean = false
        override fun usePlatformShell(): Boolean = false
        override fun clearDNSCache() {}
        override fun registerMyInterface(name: String?) {}
        override fun readWIFIState(): WIFIState? = null
        override fun tailscaleHostname(): String = ""

        override fun findConnectionOwner(
            ipProtocol: Int,
            sourceAddress: String?,
            sourcePort: Int,
            destinationAddress: String?,
            destinationPort: Int
        ): ConnectionOwner {
            throw UnsupportedOperationException("findConnectionOwner not enabled in lab")
        }

        override fun sendNotification(notification: Notification?) {}
        override fun cancelNotification(identifier: String?, typeId: Int) {}
        override fun startNeighborMonitor(listener: NeighborUpdateListener?) {}
        override fun closeNeighborMonitor(listener: NeighborUpdateListener?) {}
        override fun checkPlatformShell() {
            throw UnsupportedOperationException("Platform shell disabled")
        }

        override fun lookupUser(username: String?): PlatformUser {
            throw UnsupportedOperationException("Platform shell disabled")
        }

        override fun openShellSession(
            user: PlatformUser?,
            command: String?,
            args: StringIterator?,
            dir: String?,
            rows: Int,
            cols: Int
        ): ShellSession {
            throw UnsupportedOperationException("Platform shell disabled")
        }

        override fun lookupSFTPServer(): String {
            throw UnsupportedOperationException("SFTP disabled")
        }

        override fun readSystemSSHHostKey(): String {
            throw UnsupportedOperationException("System SSH host key disabled")
        }

        override fun createBridge(options: BridgeOptions?): BridgeSession {
            throw UnsupportedOperationException("Platform bridge disabled")
        }
    }

    private inner class AndroidCommandServerHandler : CommandServerHandler {
        override fun connectSSHAgent(): Int = -1

        override fun getSystemProxyStatus(): SystemProxyStatus =
            SystemProxyStatus().apply {
                available = false
                enabled = false
            }

        override fun serviceReload() {
            LabLogger.i(TAG, "CommandServer serviceReload requested")
        }

        override fun serviceStop() {
            LabLogger.i(TAG, "CommandServer serviceStop requested by libbox")
            onServiceStopRequested()
        }

        override fun setSystemProxyEnabled(isEnabled: Boolean) {}

        override fun triggerNativeCrash() {}

        override fun writeDebugMessage(message: String?) {
            if (!message.isNullOrBlank()) {
                LabLogger.d("libbox", message)
            }
        }
    }

    private inner class AndroidCommandClientHandler : CommandClientHandler {
        override fun clearLogs() {}
        override fun connected() {}
        override fun disconnected(message: String?) {
            if (!message.isNullOrBlank()) {
                LabLogger.d("CommandClient", "Disconnected: $message")
            }
        }

        override fun initializeClashMode(modeList: StringIterator?, currentMode: String?) {}
        override fun setDefaultLogLevel(level: Int) {}
        override fun updateClashMode(newMode: String?) {}
        override fun writeConnectionEvents(events: ConnectionEvents?) {}
        override fun writeGroups(groups: OutboundGroupIterator?) {}
        override fun writeOutbounds(outbounds: OutboundGroupItemIterator?) {}

        override fun writeLogs(messageList: LogIterator?) {
            if (messageList == null) return
            while (messageList.hasNext()) {
                val entry = messageList.next()
                val level = when (entry.level) {
                    0, 1 -> LogLevel.ERROR
                    2 -> LogLevel.WARN
                    3 -> LogLevel.INFO
                    else -> LogLevel.DEBUG
                }
                LabLogger.log(level, "sing-box", entry.message.orEmpty())
            }
        }

        override fun writeStatus(message: StatusMessage?) {
            if (message == null || !message.trafficAvailable) return
            onTrafficStats(
                message.downlink,
                message.uplink,
                message.downlinkTotal,
                message.uplinkTotal
            )
        }
    }
}

private class ListStringIterator(private val items: List<String>) : StringIterator {
    private var idx = 0
    override fun hasNext(): Boolean = idx < items.size
    override fun len(): Int = items.size
    override fun next(): String = items[idx++]
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
private class AndroidLocalDnsTransport(
    private val underlayNetworkProvider: () -> Network?
) : LocalDNSTransport {
    private val executor = Executors.newCachedThreadPool()

    override fun raw(): Boolean = true

    override fun exchange(ctx: ExchangeContext, message: ByteArray) {
        val network = underlayNetworkProvider()
        if (network == null) {
            ctx.errnoCode(101) // ENETUNREACH — never fall back to VPN default route
            return
        }
        val signal = CancellationSignal()
        ctx.onCancel(Func { signal.cancel() })
        DnsResolver.getInstance().rawQuery(
            network,
            message,
            DnsResolver.FLAG_EMPTY,
            executor,
            signal,
            object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(answer: ByteArray, rcode: Int) {
                    ctx.rawSuccess(answer)
                }

                override fun onError(error: DnsResolver.DnsException) {
                    ctx.errnoCode(error.code)
                }
            }
        )
    }

    override fun lookup(ctx: ExchangeContext, networkName: String, domain: String) {
        val network = underlayNetworkProvider()
        if (network == null) {
            ctx.errnoCode(101) // ENETUNREACH — never fall back to VPN default route
            return
        }
        val signal = CancellationSignal()
        ctx.onCancel(Func { signal.cancel() })
        DnsResolver.getInstance().query(
            network,
            domain,
            DnsResolver.FLAG_EMPTY,
            executor,
            signal,
            object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                    val joined = answer.mapNotNull { it.hostAddress }.joinToString("\n")
                    ctx.success(joined)
                }

                override fun onError(error: DnsResolver.DnsException) {
                    ctx.errnoCode(error.code)
                }
            }
        )
    }
}
