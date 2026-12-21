package net.ccbluex.documentmanager.scan

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.ccbluex.documentmanager.app
import okhttp3.OkHttpClient

/** @agent claude-opus-5-5 */
class Printers(context: Context, private val http: OkHttpClient) {
    private val manager = context.getSystemService<NsdManager>()
    private val state = MutableStateFlow<List<Printer>>(emptyList())
    private val executor = Executors.newSingleThreadExecutor()

    val found: StateFlow<List<Printer>> = state.asStateFlow()

    private val listener =
        object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) = resolve(info)

            override fun onServiceLost(info: NsdServiceInfo) {
                state.update { printers -> printers.filterNot { it.name == info.serviceName } }
            }

            override fun onDiscoveryStarted(type: String) = Unit

            override fun onDiscoveryStopped(type: String) = Unit

            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit

            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }

    fun start() {
        manager?.discoverServices("_uscan._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stop() {
        try {
            manager?.stopServiceDiscovery(listener)
        } catch (_: IllegalArgumentException) {}
    }

    private fun resolve(info: NsdServiceInfo) {
        val manager = manager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.registerServiceInfoCallback(
                info,
                executor,
                object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(resolved: NsdServiceInfo) {
                        add(
                            resolved,
                            resolved.hostAddresses.firstOrNull { it is Inet4Address }
                                ?: resolved.hostAddresses.firstOrNull(),
                        )
                        manager.unregisterServiceInfoCallback(this)
                    }

                    override fun onServiceInfoCallbackRegistrationFailed(code: Int) = Unit

                    override fun onServiceLost() = Unit

                    override fun onServiceInfoCallbackUnregistered() = Unit
                },
            )
        } else {
            resolveLegacy(manager, info)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(manager: NsdManager, info: NsdServiceInfo) {
        manager.resolveService(
            info,
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(resolved: NsdServiceInfo) = add(resolved, resolved.host)

                override fun onResolveFailed(info: NsdServiceInfo, code: Int) = Unit
            },
        )
    }

    private fun add(info: NsdServiceInfo, host: InetAddress?) {
        val address = host?.hostAddress ?: return
        val authority = if (host is Inet6Address) "[$address]" else address
        val path = info.attributes["rs"]?.decodeToString()?.trim('/')?.ifBlank { null } ?: "eSCL"
        val name = info.serviceName
        val printer = Printer(name, "http://$authority:${info.port}/$path", http)
        state.update { printers -> (printers.filterNot { it.name == name } + printer).sortedBy { it.name } }
    }
}

/** @agent claude-opus-5-5 */
@Composable
fun rememberPrinters(): List<Printer> {
    val app = LocalContext.current.app
    val printers = remember { Printers(app, app.http) }
    DisposableEffect(printers) {
        printers.start()
        onDispose { printers.stop() }
    }
    val found by printers.found.collectAsStateWithLifecycle()
    return found
}
