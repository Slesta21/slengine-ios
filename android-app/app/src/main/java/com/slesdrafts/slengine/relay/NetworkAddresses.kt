package com.slesdrafts.slengine.relay

import java.net.Inet4Address
import java.net.NetworkInterface

/** Android counterpart of `WiFiAddressHelper` (iOS): the phone's local Wi-Fi / hotspot IPv4 address. */
object NetworkAddresses {
    /** Shown instead of the real address until the user taps the eye (iOS `displayedRelayAddress`). */
    fun maskedUrl(port: Int = MirrorRelayServer.RELAY_PORT) = "http://•••.•••.•••.•••:$port"

    fun streamUrl(port: Int = MirrorRelayServer.RELAY_PORT): String? = localWifiIPv4()?.let { "http://$it:$port" }

    fun localWifiIPv4(): String? {
        val candidates = ArrayList<Pair<String, String>>()
        val ifaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        for (ni in ifaces) {
            val up = try { ni.isUp && !ni.isLoopback } catch (e: Exception) { false }
            if (!up) continue
            val name = ni.name ?: continue
            for (addr in ni.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    candidates += name to (addr.hostAddress ?: continue)
                }
            }
        }
        return pick(candidates)
    }

    /** Wi-Fi first (`wlan0`, like iOS `en0`), then hotspot / other Wi-Fi / Ethernet; never mobile data. */
    internal fun pick(candidates: List<Pair<String, String>>): String? {
        candidates.firstOrNull { it.first == "wlan0" }?.let { return it.second }
        val order = listOf("wlan", "swlan", "ap", "softap", "eth")
        for (prefix in order) {
            candidates.firstOrNull { it.first.startsWith(prefix) }?.let { return it.second }
        }
        return null
    }
}
