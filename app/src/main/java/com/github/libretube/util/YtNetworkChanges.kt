package com.github.libretube.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.getSystemService
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** YT: the connection in use and its changes (Wi-Fi, mobile data, a VPN: mostly another address). */
object YtNetworkChanges {
    fun current(context: Context): Network? = context.getSystemService<ConnectivityManager>()?.activeNetwork

    /**
     * Emits when the connection is another one than when this was called or last emitted, also for
     * a change nobody was collecting for.
     */
    fun of(context: Context): Flow<Unit> {
        var seen = current(context)
        return callbackFlow {
            val manager = context.getSystemService<ConnectivityManager>()
            val callback = object : ConnectivityManager.NetworkCallback() {
                // also called at once with the connection in use
                override fun onAvailable(network: Network) {
                    if (network == seen) return
                    seen = network
                    trySend(Unit)
                }
            }
            // Android limits the callbacks per app
            runCatching { manager?.registerDefaultNetworkCallback(callback) }
            awaitClose { runCatching { manager?.unregisterNetworkCallback(callback) } }
        }
    }
}
