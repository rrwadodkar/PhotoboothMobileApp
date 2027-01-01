package com.photobooth.client.data.discovery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.photobooth.client.data.api.dto.ApiErrorResponse
import com.photobooth.client.data.api.dto.HealthResponse
import com.photobooth.client.data.local.DiscoverySettingsStore
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.di.ProbeHttpClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

enum class DiscoverySource(val label: String) {
    USB_ADB_TUNNEL("USB ADB Tunnel"),
    USB_TETHER("USB Tethering"),
    LAN_SAVED("Saved LAN"),
    LAN_MDNS("LAN mDNS"),
    TAILSCALE_MAGIC_DNS("Tailscale MagicDNS"),
    TAILSCALE_SAVED("Saved Tailscale"),
    TAILSCALE_API("Tailscale Peers"),
    EMULATOR("Emulator Host"),
    SAVED_DEFAULT("Saved URL");

    val isUsb: Boolean
        get() = this == USB_ADB_TUNNEL || this == USB_TETHER
}

data class DiscoveredServer(
    val url: String,
    val source: DiscoverySource,
    val healthStatus: String = "ok"
)

sealed interface DiscoveryStatus {
    data object Idle : DiscoveryStatus
    data object Discovering : DiscoveryStatus
    data class Found(val server: DiscoveredServer) : DiscoveryStatus
    data class NotFound(val message: String) : DiscoveryStatus
}

@Singleton
class ServerDiscoveryManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ProbeHttpClient private val probeClient: OkHttpClient,
    private val json: Json,
    private val tokenStore: TokenStore,
    private val discoverySettingsStore: DiscoverySettingsStore,
    private val lanMdnsDiscoverer: LanMdnsDiscoverer
) {
    private data class ProbeCandidate(
        val url: String,
        val source: DiscoverySource
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val discoveryMutex = Mutex()
    private val monitoringStarted = AtomicBoolean(false)
    private var debounceJob: Job? = null

    private val _status = MutableStateFlow<DiscoveryStatus>(DiscoveryStatus.Idle)
    val status: StateFlow<DiscoveryStatus> = _status.asStateFlow()

    private val _tailscaleActive = MutableStateFlow(isTailscaleActive())
    val tailscaleActive: StateFlow<Boolean> = _tailscaleActive.asStateFlow()

    fun startNetworkMonitoring() {
        if (!monitoringStarted.compareAndSet(false, true)) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged()
            override fun onLost(network: Network) = onNetworkChanged()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                onNetworkChanged()
            }
        }

        runCatching { cm.registerNetworkCallback(request, callback) }
    }

    private fun onNetworkChanged() {
        _tailscaleActive.value = isTailscaleActive()
        if (!discoverySettingsStore.getSnapshot().autoDiscoveryEnabled) return

        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(NETWORK_DEBOUNCE_MS.milliseconds)
            discoverBestServer(updateActiveUrl = true)
        }
    }

    fun refreshTailscaleStatus(): Boolean {
        val active = isTailscaleActive()
        _tailscaleActive.value = active
        return active
    }

    fun hasLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < ANDROID_17_API_LEVEL) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_LOCAL_NETWORK
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isTailscaleActive(): Boolean {
        val hasTailscaleInterface = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching false
            interfaces.toList().any { iface ->
                iface.isUp && !iface.isLoopback &&
                    iface.inetAddresses.toList().any { TailscaleUtils.isTailscaleIpv4(it) }
            }
        }.getOrDefault(false)

        if (hasTailscaleInterface) return true

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    /**
     * Ensures the active server URL is reachable before background operations like PhotoBackupWorker.
     */
    suspend fun ensureReachableServer(preferUsb: Boolean = false): DiscoveredServer? {
        if (preferUsb) {
            discoverUsbServer(updateActiveUrl = true)?.let { return it }
        }

        val currentUrl = tokenStore.getServerBaseUrl()
        val currentType = TailscaleUtils.classifyEndpoint(currentUrl)
        val currentHealthy = probeHealth(ProbeCandidate(currentUrl, DiscoverySource.SAVED_DEFAULT))

        // If already on USB or fast LAN and reachable, no need to re-discover.
        if (currentHealthy != null && (currentType == EndpointType.USB || currentType == EndpointType.LAN)) {
            return if (currentType == EndpointType.USB) {
                currentHealthy.copy(source = DiscoverySource.USB_ADB_TUNNEL)
            } else {
                currentHealthy
            }
        }

        // If on Tailscale or unreachable, check whether a better/reachable endpoint exists.
        if (discoverySettingsStore.getSnapshot().autoDiscoveryEnabled) {
            val discovered = discoverBestServer(updateActiveUrl = true, preferUsb = preferUsb).getOrNull()
            if (discovered != null) return discovered
        }

        return currentHealthy
    }

    fun isOnUnmeteredWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    fun hasActiveUsbTetherNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            val lp = cm.getLinkProperties(network)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                TailscaleUtils.isUsbTetherInterfaceName(lp?.interfaceName)
        }
    }

    suspend fun discoverUsbServer(updateActiveUrl: Boolean = true): DiscoveredServer? =
        withContext(Dispatchers.IO) {
            val settings = discoverySettingsStore.getSnapshot()
            val candidates = buildUsbCandidates(settings.serverPort)
            val found = probeFirstHealthy(candidates) ?: return@withContext null
            if (updateActiveUrl) {
                tokenStore.setServerBaseUrl(found.url)
            }
            _status.value = DiscoveryStatus.Found(found)
            found
        }

    private fun buildUsbCandidates(configuredPort: Int): List<ProbeCandidate> {
        val candidates = mutableListOf<ProbeCandidate>()
        val seen = mutableSetOf<String>()

        fun add(url: String, source: DiscoverySource) {
            val norm = TokenStore.normalizeUrl(url)
            if (seen.add(norm)) {
                candidates.add(ProbeCandidate(norm, source))
            }
        }

        // 1. USB Tethering gateways (RNDIS / CDC NCM / Ethernet over USB)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val gateways = mutableListOf<InetAddress>()
            @Suppress("DEPRECATION")
            cm.allNetworks.forEach { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@forEach
                val lp = cm.getLinkProperties(network) ?: return@forEach
                val isUsbNet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    TailscaleUtils.isUsbTetherInterfaceName(lp.interfaceName)
                if (isUsbNet) {
                    lp.routes.forEach { route ->
                        route.gateway?.let { gateways.add(it) }
                    }
                }
            }
            TailscaleUtils.extractUsbGatewayUrls(gateways, configuredPort).forEach { url ->
                add(url, DiscoverySource.USB_TETHER)
            }
        }

        // 2. USB ADB reverse tunnel (adb reverse tcp:3000 tcp:3000)
        linkedSetOf(configuredPort, 3000, 8080).forEach { port ->
            add("http://127.0.0.1:$port", DiscoverySource.USB_ADB_TUNNEL)
        }

        return candidates
    }

    /**
     * Verifies a user-supplied server URL (supports both JSON /healthz and nginx-proxied /api/v1/).
     */
    suspend fun verifyServerReachable(url: String): Result<String> = withContext(Dispatchers.IO) {
        val normalized = TokenStore.normalizeUrl(url)
        val result = probeHealth(ProbeCandidate(normalized, DiscoverySource.SAVED_DEFAULT))
        if (result != null) {
            discoverySettingsStore.recordDiscoveredUrl(normalized)
            Result.success(result.healthStatus)
        } else {
            Result.failure(IllegalStateException("Photobooth API is not reachable at $normalized"))
        }
    }

    /**
     * Probes USB (when preferred or active), then LAN (saved + mDNS), then Tailscale
     * (MagicDNS + saved + API peers), then fallback URLs.
     */
    suspend fun discoverBestServer(
        updateActiveUrl: Boolean = true,
        preferUsb: Boolean = false
    ): Result<DiscoveredServer> =
        withContext(Dispatchers.IO) {
            discoveryMutex.withLock {
                _status.value = DiscoveryStatus.Discovering
                val tsActive = refreshTailscaleStatus()
                val settings = discoverySettingsStore.getSnapshot()
                val seenUrls = mutableSetOf<String>()

                fun addUnique(list: MutableList<ProbeCandidate>, url: String?, source: DiscoverySource) {
                    val normalized = url?.let { TokenStore.normalizeUrl(it) } ?: return
                    if (seenUrls.add(normalized)) {
                        list.add(ProbeCandidate(normalized, source))
                    }
                }

                val currentUrl = tokenStore.getServerBaseUrl()

                // 0. USB tier (ADB reverse 127.0.0.1 or USB Tethering gateway) when USB is connected/preferred
                if (preferUsb || hasActiveUsbTetherNetwork() || TailscaleUtils.classifyEndpoint(currentUrl) == EndpointType.USB) {
                    val usbCandidates = buildUsbCandidates(settings.serverPort)
                    probeFirstHealthy(usbCandidates)?.let { found ->
                        return@withLock finishSuccess(found, updateActiveUrl)
                    }
                }

                // 1. LAN tier (only run when Android 17+ local network permission is granted,
                // otherwise NsdManager triggers an unrequested system picker dialog).
                if (hasLocalNetworkPermission()) {
                    val fastLanCandidates = mutableListOf<ProbeCandidate>()
                    addUnique(fastLanCandidates, settings.lastLanUrl, DiscoverySource.LAN_SAVED)
                    if (TailscaleUtils.classifyEndpoint(currentUrl) == EndpointType.LAN) {
                        addUnique(fastLanCandidates, currentUrl, DiscoverySource.LAN_SAVED)
                    }
                    probeFirstHealthy(fastLanCandidates)?.let { found ->
                        return@withLock finishSuccess(found, updateActiveUrl)
                    }

                    val mdnsCandidates = mutableListOf<ProbeCandidate>()
                    lanMdnsDiscoverer.discover().forEach { service ->
                        addUnique(mdnsCandidates, service.url, DiscoverySource.LAN_MDNS)
                    }
                    probeFirstHealthy(mdnsCandidates)?.let { found ->
                        return@withLock finishSuccess(found, updateActiveUrl)
                    }
                }

                // 2. Tailscale tier (prioritized whenever Tailscale VPN is active, or host/API configured)
                val tailscaleCandidates = mutableListOf<ProbeCandidate>()
                if (tsActive || settings.tailscaleHostname.isNotBlank() || settings.lastTailscaleUrl != null) {
                    if (settings.tailscaleHostname.isNotBlank()) {
                        resolveMagicDnsCandidates(settings.tailscaleHostname, settings.serverPort)
                            .forEach { url ->
                                addUnique(tailscaleCandidates, url, DiscoverySource.TAILSCALE_MAGIC_DNS)
                            }
                    }
                    addUnique(tailscaleCandidates, settings.lastTailscaleUrl, DiscoverySource.TAILSCALE_SAVED)
                    if (TailscaleUtils.classifyEndpoint(currentUrl) == EndpointType.TAILSCALE) {
                        addUnique(tailscaleCandidates, currentUrl, DiscoverySource.TAILSCALE_SAVED)
                    }
                }
                if (tsActive && settings.tailscaleApiKey.isNotBlank()) {
                    fetchTailscaleApiPeerUrls(settings.tailscaleApiKey, settings.serverPort).forEach { url ->
                        addUnique(tailscaleCandidates, url, DiscoverySource.TAILSCALE_API)
                    }
                }
                Log.d(TAG, "Tailscale candidates (tsActive=$tsActive, host='${settings.tailscaleHostname}'): $tailscaleCandidates")
                probeFirstHealthy(tailscaleCandidates)?.let { found ->
                    return@withLock finishSuccess(found, updateActiveUrl)
                }

                // 3. Fallbacks (saved URL + emulator host if running in emulator)
                val fallbackCandidates = mutableListOf<ProbeCandidate>()
                addUnique(fallbackCandidates, currentUrl, DiscoverySource.SAVED_DEFAULT)
                if (isRunningOnEmulator()) {
                    addUnique(
                        fallbackCandidates,
                        "http://10.0.2.2:${settings.serverPort}",
                        DiscoverySource.EMULATOR
                    )
                }
                probeFirstHealthy(fallbackCandidates)?.let { found ->
                    return@withLock finishSuccess(found, updateActiveUrl)
                }

                val hint = if (tsActive) {
                    "No Photobooth server reachable on LAN or Tailscale (port ${settings.serverPort})."
                } else {
                    "No Photobooth server found on LAN. Connect Tailscale or enter URL manually."
                }
                _status.value = DiscoveryStatus.NotFound(hint)
                Result.failure(IllegalStateException(hint))
            }
        }

    private fun finishSuccess(server: DiscoveredServer, updateActiveUrl: Boolean): Result<DiscoveredServer> {
        if (updateActiveUrl) {
            tokenStore.setServerBaseUrl(server.url)
        }
        if (!server.source.isUsb) {
            discoverySettingsStore.recordDiscoveredUrl(server.url)
        }
        _status.value = DiscoveryStatus.Found(server)
        return Result.success(server)
    }

    private suspend fun resolveMagicDnsCandidates(rawHostOrUrl: String, port: Int): List<String> =
        withContext(Dispatchers.IO) {
            val urls = mutableListOf<String>()
            val directUrl = TailscaleUtils.buildServerUrl(rawHostOrUrl, port)
            val parsedHost = directUrl?.toHttpUrlOrNull()?.host
            val targetPort = directUrl?.toHttpUrlOrNull()?.port ?: port
            val scheme = directUrl?.toHttpUrlOrNull()?.scheme ?: "http"

            if (!parsedHost.isNullOrBlank()) {
                val resolvedIp = runCatching {
                    val addrs = InetAddress.getAllByName(parsedHost)
                    TailscaleUtils.pickPreferredResolvedHost(addrs)
                }.onFailure { err ->
                    Log.w(TAG, "DNS lookup failed for '$parsedHost': ${err.message}")
                }.getOrNull()
                Log.d(TAG, "DNS lookup '$parsedHost' -> $resolvedIp")

                if (!resolvedIp.isNullOrBlank()) {
                    // Use resolved 100.x.y.z IP directly for HTTP, and also keep the MagicDNS URL
                    // in case HTTPS/reverse proxy routes by hostname.
                    if (scheme.equals("http", ignoreCase = true)) {
                        TailscaleUtils.buildServerUrl(resolvedIp, targetPort)?.let { urls.add(it) }
                    }
                }
                urls.add(directUrl)
            }
            urls.distinct()
        }

    private suspend fun fetchTailscaleApiPeerUrls(apiKey: String, port: Int): List<String> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(TAILSCALE_DEVICES_API)
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()

            val bodyString = runCatching {
                probeClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.string()
                }
            }.getOrNull() ?: return@withContext emptyList()

            TailscaleUtils.extractTailscaleIpsFromDevicesJson(bodyString, json)
                .mapNotNull { ip -> TailscaleUtils.buildServerUrl(ip, port) }
        }

    private suspend fun probeFirstHealthy(candidates: List<ProbeCandidate>): DiscoveredServer? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return probeHealth(candidates.first())

        return coroutineScope {
            val channel = Channel<DiscoveredServer?>(candidates.size)
            candidates.forEach { candidate ->
                launch {
                    channel.send(probeHealth(candidate))
                }
            }
            repeat(candidates.size) {
                val result = channel.receive()
                if (result != null) {
                    coroutineContext.cancelChildren()
                    return@coroutineScope result
                }
            }
            null
        }
    }

    private fun probeHealth(candidate: ProbeCandidate): DiscoveredServer? {
        val baseUrl = candidate.url.trimEnd('/')
        val healthReq = Request.Builder()
            .url("$baseUrl/healthz")
            .get()
            .build()

        val healthOk = runCatching {
            probeClient.newCall(healthReq).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) return@use null
                val health = runCatching {
                    json.decodeFromString<HealthResponse>(raw)
                }.getOrNull() ?: return@use null
                val serviceName = health.service
                if (serviceName != null && !serviceName.equals("photobooth", ignoreCase = true)) {
                    return@use null
                }
                DiscoveredServer(
                    url = baseUrl,
                    source = candidate.source,
                    healthStatus = health.status
                )
            }
        }.onFailure { err ->
            Log.d(TAG, "healthz probe failed for $baseUrl: ${err.javaClass.simpleName}: ${err.message}")
        }.getOrNull()

        if (healthOk != null) return healthOk

        // Fallback for reverse-proxied setups (e.g. nginx SPA fallback on /healthz) where /api/v1/
        // is proxied to the backend and returns JSON 401 (or 200).
        val apiReq = Request.Builder()
            .url("$baseUrl/api/v1/albums")
            .get()
            .build()

        return runCatching {
            probeClient.newCall(apiReq).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty()
                Log.d(TAG, "api probe $baseUrl -> code=${response.code} ct=$contentType")
                if (!contentType.contains("application/json", ignoreCase = true)) {
                    return@use null
                }
                if (response.isSuccessful) {
                    return@use DiscoveredServer(
                        url = baseUrl,
                        source = candidate.source,
                        healthStatus = "ok"
                    )
                }
                if (response.code == 401) {
                    val raw = response.body?.string().orEmpty()
                    val apiErr = runCatching {
                        json.decodeFromString<ApiErrorResponse>(raw)
                    }.getOrNull()
                    if (apiErr != null && (!apiErr.error.isNullOrBlank() || !apiErr.message.isNullOrBlank())) {
                        return@use DiscoveredServer(
                            url = baseUrl,
                            source = candidate.source,
                            healthStatus = "ok"
                        )
                    }
                }
                null
            }
        }.onFailure { err ->
            Log.d(TAG, "api probe failed for $baseUrl: ${err.javaClass.simpleName}: ${err.message}")
        }.getOrNull()
    }

    private fun isRunningOnEmulator(): Boolean {
        return Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for x86") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.PRODUCT.contains("sdk")
    }

    companion object {
        private const val TAG = "ServerDiscovery"
        private const val ANDROID_17_API_LEVEL = 37
        private const val TAILSCALE_DEVICES_API = "https://api.tailscale.com/api/v2/tailnet/-/devices"
        private const val NETWORK_DEBOUNCE_MS = 1500L
    }
}
