package com.joif.lab.vpn

import com.joif.lab.model.LiveMetrics
import com.joif.lab.model.TunnelState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

object LabVpnBridge {
    const val ACTION_START = "com.joif.lab.vpn.ACTION_START"
    const val ACTION_STOP = "com.joif.lab.vpn.ACTION_STOP"
    const val EXTRA_PROFILE_JSON = "extra_profile_json"

    val sessionGen = AtomicLong(0L)

    private val _tunnelState = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    val tunnelState: StateFlow<TunnelState> = _tunnelState.asStateFlow()

    private val _liveMetrics = MutableStateFlow(LiveMetrics())
    val liveMetrics: StateFlow<LiveMetrics> = _liveMetrics.asStateFlow()

    @Volatile
    var socketProtector: ((Socket) -> Boolean)? = null

    fun updateState(state: TunnelState) {
        _tunnelState.value = state
    }

    fun updateMetrics(metrics: LiveMetrics) {
        _liveMetrics.value = metrics
    }
}
