package app.Nana.party

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Which local addresses a Local Party may use: private IPv4 on Wi-Fi, hotspot, Ethernet or USB/Bluetooth tethering
 * interfaces. Mobile-data interfaces are excluded so the party server is never reachable through the carrier.
 */
object LanAddresses {
    private val LAN_PREFIXES = listOf("wlan", "swlan", "ap", "softap", "eth", "rndis", "bt-pan", "wigig", "p2p")

    data class LanAddress(val interfaceName: String, val address: String)

    fun isLanInterface(name: String) = LAN_PREFIXES.any { name.startsWith(it) }

    fun candidates(): List<LanAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && isLanInterface(it.name) }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { LanAddress(ni.name, it.hostAddress ?: "") } }
            .sortedBy { if (it.interfaceName.startsWith("wlan")) 0 else 1 }
    }.getOrDefault(emptyList())

    fun isLanAddress(a: InetAddress): Boolean {
        if (a !is Inet4Address || !a.isSiteLocalAddress) return false
        val ni = runCatching { NetworkInterface.getByInetAddress(a) }.getOrNull() ?: return false
        return isLanInterface(ni.name)
    }

    /** Both ends must be private LAN addresses and the local end must be a LAN interface. */
    fun isLanSocket(s: Socket): Boolean {
        val remote = s.inetAddress ?: return false
        return isLanAddress(s.localAddress) && remote is Inet4Address && remote.isSiteLocalAddress
    }
}
