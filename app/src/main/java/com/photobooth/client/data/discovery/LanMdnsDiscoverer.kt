package com.photobooth.client.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

data class DiscoveredMdnsService(
    val name: String,
    val host: String,
    val port: Int,
    val url: String
)

/**
 * Discovers Photobooth instances advertised on the local Wi-Fi network via mDNS/DNS-SD
 * (service type `_photobooth._tcp.`). Note that mDNS multicast does not cross Tailscale VPN.
 */
@Singleton
class LanMdnsDiscoverer @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    suspend fun discover(timeoutMs: Long = DEFAULT_DISCOVERY_TIMEOUT_MS): List<DiscoveredMdnsService> =
        withContext(Dispatchers.IO) {
            val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
                ?: return@withContext emptyList()

            val discoveredQueue = Channel<NsdServiceInfo>(capacity = Channel.UNLIMITED)
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    discoveredQueue.close()
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.serviceType.contains("photobooth", ignoreCase = true)) {
                        discoveredQueue.trySend(serviceInfo)
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            }

            val started = runCatching {
                nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }.isSuccess

            if (!started) {
                discoveredQueue.close()
                return@withContext emptyList()
            }

            val results = mutableListOf<DiscoveredMdnsService>()
            val seenNames = mutableSetOf<String>()

            try {
                withTimeoutOrNull(timeoutMs) {
                    // Drain discovered services serially so NsdManager.resolveService never collides.
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (System.currentTimeMillis() < deadline) {
                        val next = discoveredQueue.tryReceive().getOrNull()
                        if (next == null) {
                            delay(100.milliseconds)
                            continue
                        }
                        if (!seenNames.add(next.serviceName)) continue
                        val resolved = resolveService(nsdManager, next)
                        if (resolved != null) {
                            results.add(resolved)
                        }
                    }
                }
            } finally {
                discoveredQueue.close()
                runCatching { nsdManager.stopServiceDiscovery(listener) }
            }

            results.distinctBy { it.url }
        }

    private suspend fun resolveService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): DiscoveredMdnsService? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveWithCallbackApi34(nsdManager, serviceInfo)
        } else {
            resolveWithLegacyListener(nsdManager, serviceInfo)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private suspend fun resolveWithCallbackApi34(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): DiscoveredMdnsService? {
        val executor = Executors.newSingleThreadExecutor()
        var registeredCallback: NsdManager.ServiceInfoCallback? = null
        return try {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                            val host = TailscaleUtils.pickPreferredResolvedHost(
                                updatedInfo.hostAddresses.toTypedArray()
                            )
                            val port = updatedInfo.port
                            val url = if (host != null && port > 0) {
                                TailscaleUtils.buildServerUrl(host, port)
                            } else {
                                null
                            }
                            if (host != null && url != null && cont.isActive) {
                                cont.resume(
                                    DiscoveredMdnsService(
                                        name = updatedInfo.serviceName,
                                        host = host,
                                        port = port,
                                        url = url
                                    )
                                )
                            }
                        }

                        override fun onServiceLost() = Unit
                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                    registeredCallback = callback

                    runCatching {
                        nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        } finally {
            registeredCallback?.let { cb ->
                runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
            }
            executor.shutdownNow()
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveWithLegacyListener(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): DiscoveredMdnsService? = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val resolveListener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    val port = info.port
                    val url = if (host != null && port > 0) {
                        TailscaleUtils.buildServerUrl(host, port)
                    } else {
                        null
                    }
                    if (cont.isActive) {
                        cont.resume(
                            if (url != null && host != null) {
                                DiscoveredMdnsService(
                                    name = info.serviceName,
                                    host = host,
                                    port = port,
                                    url = url
                                )
                            } else {
                                null
                            }
                        )
                    }
                }
            }
            runCatching {
                nsdManager.resolveService(serviceInfo, resolveListener)
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_photobooth._tcp."
        private const val DEFAULT_DISCOVERY_TIMEOUT_MS = 2200L
        private const val RESOLVE_TIMEOUT_MS = 1200L
    }
}
