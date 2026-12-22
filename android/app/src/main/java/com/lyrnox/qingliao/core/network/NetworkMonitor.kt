package com.lyrnox.qingliao.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface NetworkMonitor {
    val isOnline: StateFlow<Boolean>
}

/** 单测/无 ConnectivityManager 场景使用。 */
class AlwaysOnlineNetworkMonitor : NetworkMonitor {
    override val isOnline: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
}

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val cm = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val _isOnline = MutableStateFlow(readCurrent())
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOnline.value = true
        }

        override fun onLost(network: Network) {
            _isOnline.value = readCurrent()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            _isOnline.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    init {
        try {
            cm?.registerDefaultNetworkCallback(callback)
        } catch (_: Throwable) {
            // 权限或系统限制时保留初始判断。
        }
    }

    private fun readCurrent(): Boolean {
        val manager = cm ?: return true
        val network = try {
            manager.activeNetwork
        } catch (_: Throwable) {
            null
        } ?: return false
        val caps = try {
            manager.getNetworkCapabilities(network)
        } catch (_: Throwable) {
            null
        } ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun close() {
        try {
            cm?.unregisterNetworkCallback(callback)
        } catch (_: Throwable) {
            // 忽略重复注销。
        }
    }
}
