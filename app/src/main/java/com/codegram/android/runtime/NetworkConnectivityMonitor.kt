package com.codegram.android.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real Android ConnectivityManager monitor detecting validated internet loss immediately
 * so active `agy` runs halt cleanly instead of spinning forever.
 */
class NetworkConnectivityMonitor(
    context: Context,
    private val onConnectionLost: () -> Unit = {}
) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isOnline = MutableStateFlow(checkValidatedOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    @Volatile
    private var registered = false

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val online = checkValidatedOnline()
            _isOnline.value = online
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasNet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val online = hasNet && validated
            val wasOnline = _isOnline.value
            _isOnline.value = online
            if (wasOnline && !online && !checkValidatedOnline()) {
                onConnectionLost()
            }
        }

        override fun onLost(network: Network) {
            val stillOnline = checkValidatedOnline()
            _isOnline.value = stillOnline
            if (!stillOnline) {
                onConnectionLost()
            }
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            registered = true
            _isOnline.value = checkValidatedOnline()
        }
    }

    fun isCurrentlyOnline(): Boolean {
        val online = checkValidatedOnline()
        _isOnline.value = online
        return online
    }

    private fun checkValidatedOnline(): Boolean {
        return runCatching {
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)
    }
}
