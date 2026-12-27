package com.codegram.android.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure JVM-testable debouncer preventing transient Wi-Fi/5G handoff `onLost` callbacks
 * from killing live `agy` turns. Only reports sustained loss if offline persists for >= [debounceMs].
 */
class NetworkLossDebouncer(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    @Volatile
    private var lostSinceMs: Long? = null

    @Volatile
    private var lossReported = false

    fun onAvailable() {
        lostSinceMs = null
        lossReported = false
    }

    /** Returns `true` strictly ONCE when `isOnline == false` persists for >= [debounceMs]. */
    fun onCheck(isOnline: Boolean): Boolean {
        if (isOnline) {
            onAvailable()
            return false
        }
        val now = clockMs()
        val start = lostSinceMs
        if (start == null) {
            lostSinceMs = now
            return false
        }
        if (!lossReported && (now - start) >= debounceMs) {
            lossReported = true
            return true
        }
        return false
    }

    fun isPendingLoss(): Boolean = lostSinceMs != null && !lossReported

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 2500L
    }
}

/**
 * Real Android ConnectivityManager monitor.
 *
 * CRITICAL INVARIANT:
 * - NEVER checks `NET_CAPABILITY_VALIDATED` (fluctuates falsely on mobile carriers, VPNs, and private DNS).
 * - Only reports offline when `cm.activeNetwork == null` (true Airplane Mode / zero network interface).
 * - Debounces `onLost` for >= 2500ms so transient Wi-Fi/5G handoffs never kill active `agy` runs.
 */
class NetworkConnectivityMonitor(
    context: Context,
    private val debounceMs: Long = NetworkLossDebouncer.DEFAULT_DEBOUNCE_MS,
    private val onConnectionLost: () -> Unit = {}
) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val debouncer = NetworkLossDebouncer(debounceMs)

    private val _isOnline = MutableStateFlow(checkHasActiveNetwork())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    @Volatile
    private var registered = false

    private val pendingLossCheck = Runnable {
        val online = checkHasActiveNetwork()
        _isOnline.value = online
        if (debouncer.onCheck(online)) {
            onConnectionLost()
        }
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            mainHandler.removeCallbacks(pendingLossCheck)
            debouncer.onAvailable()
            _isOnline.value = true
        }

        override fun onLost(network: Network) {
            val onlineNow = checkHasActiveNetwork()
            _isOnline.value = onlineNow
            if (onlineNow) {
                mainHandler.removeCallbacks(pendingLossCheck)
                debouncer.onAvailable()
                return
            }
            // Start sustained loss debounce window (>= 2500ms) instead of killing active turns immediately.
            debouncer.onCheck(false)
            mainHandler.removeCallbacks(pendingLossCheck)
            mainHandler.postDelayed(pendingLossCheck, debounceMs)
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            registered = true
            val online = checkHasActiveNetwork()
            _isOnline.value = online
            if (online) debouncer.onAvailable()
        }
    }

    /** Returns false ONLY when `activeNetwork == null` (true Airplane Mode / no interface). */
    fun isCurrentlyOnline(): Boolean {
        val online = checkHasActiveNetwork()
        _isOnline.value = online
        if (online) {
            mainHandler.removeCallbacks(pendingLossCheck)
            debouncer.onAvailable()
        }
        return online
    }

    private fun checkHasActiveNetwork(): Boolean {
        return runCatching { cm.activeNetwork != null }.getOrDefault(true)
    }
}
