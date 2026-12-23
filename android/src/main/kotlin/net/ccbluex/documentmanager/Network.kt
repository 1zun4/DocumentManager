package net.ccbluex.documentmanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import androidx.core.content.getSystemService
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** @agent claude-opus-5-6 */
fun Context.limitedWifi(): Flow<Boolean> = callbackFlow {
    val manager = getSystemService<ConnectivityManager>()
    val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val isLimited = !capabilities.hasCapability(NET_CAPABILITY_NOT_METERED)
                trySend(isLimited && capabilities.hasTransport(TRANSPORT_WIFI))
            }

            override fun onLost(network: Network) {
                trySend(false)
            }
        }
    manager?.registerDefaultNetworkCallback(callback)
    awaitClose { manager?.unregisterNetworkCallback(callback) }
}
