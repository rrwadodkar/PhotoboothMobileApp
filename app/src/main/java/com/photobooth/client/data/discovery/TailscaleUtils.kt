package com.photobooth.client.data.discovery

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

enum class EndpointType {
    USB,
    LAN,
    TAILSCALE,
    EMULATOR,
    OTHER
}

@Serializable
data class TailscaleDevicesResponse(
    val devices: List<TailscaleDeviceDto> = emptyList()
)

@Serializable
data class TailscaleDeviceDto(
    val id: String? = null,
    val name: String? = null,
    val hostname: String? = null,
    val addresses: List<String> = emptyList(),
    @SerialName("connectedToControl") val connectedToControl: Boolean? = null,
    val online: Boolean? = null
)

object TailscaleUtils {

    private const val EMULATOR_HOST = "10.0.2.2"

    /**
     * Returns true if [address] is an IPv4 address within Tailscale's CGNAT block (100.64.0.0/10).
     */
    fun isTailscaleIpv4(address: InetAddress): Boolean {
        if (address !is Inet4Address) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return first == 100 && second in 64..127
    }

    fun isTailscaleIpv4Literal(host: String): Boolean {
        val parts = host.trim().split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return octets[0] == 100 && octets[1] in 64..127
    }

    fun isPrivateLanHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        if (clean == EMULATOR_HOST) return false
        if (clean.endsWith(".local")) return true
        val parts = clean.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b) = octets
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)
    }

    fun isUsbLoopbackHost(host: String): Boolean {
        val clean = host.trim().lowercase()
        return clean == "127.0.0.1" || clean == "localhost"
    }

    fun isUsbTetherInterfaceName(name: String?): Boolean {
        val clean = name?.trim()?.lowercase().orEmpty()
        return clean.startsWith("rndis") ||
            clean.startsWith("usb") ||
            clean.startsWith("ncm") ||
            clean.startsWith("ecm")
    }

    fun extractUsbGatewayUrls(gateways: Iterable<InetAddress>, port: Int): List<String> {
        val ports = linkedSetOf(port, 3000, 8080)
        return gateways
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isAnyLocalAddress }
            .flatMap { addr ->
                val host = addr.hostAddress ?: return@flatMap emptyList()
                ports.mapNotNull { p -> buildServerUrl(host, p) }
            }
            .distinct()
    }

    fun classifyEndpoint(url: String): EndpointType {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return EndpointType.OTHER
        return when {
            isUsbLoopbackHost(host) -> EndpointType.USB
            host == EMULATOR_HOST -> EndpointType.EMULATOR
            isTailscaleIpv4Literal(host) || host.endsWith(".ts.net") -> EndpointType.TAILSCALE
            isPrivateLanHost(host) -> EndpointType.LAN
            else -> EndpointType.OTHER
        }
    }

    /**
     * Converts a raw host/IP or URL into a normalized base URL without trailing slash.
     */
    fun buildServerUrl(hostOrUrl: String, defaultPort: Int): String? {
        val trimmed = hostOrUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed.toHttpUrlOrNull()?.toString()?.trimEnd('/')
        }

        // Handle bracketed IPv6 or bare IPv6 without port
        val formattedHost = if (trimmed.contains(':') && !trimmed.startsWith('[') && trimmed.count { it == ':' } > 1) {
            "[$trimmed]"
        } else {
            trimmed
        }

        val hasExplicitPort = formattedHost.substringAfterLast(']').contains(':')
        val withScheme = if (hasExplicitPort) {
            "http://$formattedHost"
        } else {
            "http://$formattedHost:$defaultPort"
        }
        return withScheme.toHttpUrlOrNull()?.toString()?.trimEnd('/')
    }

    /**
     * Picks the best IP address from DNS resolution, prioritizing Tailscale IPv4 (100.64.0.0/10),
     * then any other IPv4, then IPv6.
     */
    fun pickPreferredResolvedHost(addresses: Array<InetAddress>): String? {
        if (addresses.isEmpty()) return null
        val tailscaleV4 = addresses.firstOrNull { isTailscaleIpv4(it) }
        if (tailscaleV4 != null) return tailscaleV4.hostAddress
        val anyV4 = addresses.firstOrNull { it is Inet4Address }
        if (anyV4 != null) return anyV4.hostAddress
        return addresses.firstOrNull { it is Inet6Address }?.hostAddress
    }

    /**
     * Extracts candidate Tailscale IPv4 addresses from the Tailscale Devices API JSON payload.
     */
    fun extractTailscaleIpsFromDevicesJson(rawJson: String, json: Json): List<String> {
        val parsed = runCatching {
            json.decodeFromString<TailscaleDevicesResponse>(rawJson)
        }.getOrNull() ?: return emptyList()

        return parsed.devices
            .asSequence()
            .filter { device ->
                // Skip devices explicitly offline; include when online/connectedToControl is true or omitted.
                device.online != false && device.connectedToControl != false
            }
            .flatMap { it.addresses.asSequence() }
            .map { it.trim() }
            .filter { isTailscaleIpv4Literal(it) }
            .distinct()
            .toList()
    }
}
