package net.ccbluex.documentmanager

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import android.net.NetworkRequest
import androidx.core.content.getSystemService
import androidx.work.Constraints
import androidx.work.NetworkType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import net.ccbluex.documentmanager.library.summary
import net.ccbluex.documentmanager.settings.Location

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

/** @agent claude-opus-5-6 */
fun reaching(places: Collection<Location>): Constraints {
    val builder = Constraints.Builder()
    when {
        places.any { it is Location.Phone } -> Unit
        places.any { isInHomeNetwork(it.summary) } ->
            builder.setRequiredNetworkRequest(anyNetwork(), NetworkType.CONNECTED)
        else -> builder.setRequiredNetworkType(NetworkType.CONNECTED)
    }
    return builder.build()
}

/** @agent claude-opus-5-6 */
private fun anyNetwork(): NetworkRequest =
    NetworkRequest.Builder().addCapability(NET_CAPABILITY_INTERNET).removeCapability(NET_CAPABILITY_NOT_VPN).build()
