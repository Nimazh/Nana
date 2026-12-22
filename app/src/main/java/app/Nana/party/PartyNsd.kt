package app.Nana.party

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address

data class DiscoveredHost(val name: String, val host: String, val port: Int, val fingerprint: ByteArray?)

/**
 * Advertises a hosted Local Party on the current network with Android NSD (DNS-SD) and lists nearby ones. The TXT
 * record carries only the protocol version and the public certificate fingerprint, never an invite secret.
 */
class PartyNsd(context: Context) {
    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val found = LinkedHashMap<String, DiscoveredHost>()
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var onChange: ((List<DiscoveredHost>) -> Unit)? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun advertise(name: String, port: Int, fingerprint: ByteArray) {
        stopAdvertising()
        val m = nsd ?: return
        val info = NsdServiceInfo().apply {
            serviceName = name.take(60); serviceType = PartyProtocol.SERVICE_TYPE; this.port = port
            setAttribute("v", PartyProtocol.VERSION.toString()); setAttribute("fp", PartyProtocol.b64(fingerprint))
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registration = l
        runCatching { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stopAdvertising() { registration?.let { l -> runCatching { nsd?.unregisterService(l) } }; registration = null }

    fun discover(onChange: (List<DiscoveredHost>) -> Unit) {
        stopDiscovery()
        val m = nsd ?: return
        this.onChange = onChange
        found.clear(); onChange(emptyList())
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { main.post { toResolve.addLast(info); resolveNext() } }
            override fun onServiceLost(info: NsdServiceInfo) { main.post { if (found.remove(info.serviceName) != null) publish() } }
        }
        discovery = l
        runCatching { m.discoverServices(PartyProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    /** Resolves one service at a time (older Android rejects concurrent resolves). */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        val m = nsd ?: return
        if (resolving || discovery == null) return
        val next = toResolve.removeFirstOrNull() ?: return
        resolving = true
        runCatching {
            m.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { main.post { resolving = false; resolveNext() } }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    main.post {
                        resolving = false
                        val addr = info.host
                        val fp = info.attributes["fp"]?.let { b -> runCatching { PartyProtocol.unb64(String(b, Charsets.UTF_8)) }.getOrNull() }
                        val v = info.attributes["v"]?.let { String(it, Charsets.UTF_8) }
                        if (addr is Inet4Address && v == PartyProtocol.VERSION.toString() && discovery != null) {
                            found[info.serviceName] = DiscoveredHost(info.serviceName, addr.hostAddress ?: "", info.port, fp)
                            publish()
                        }
                        resolveNext()
                    }
                }
            })
        }.onFailure { resolving = false }
    }

    private fun publish() { onChange?.invoke(found.values.toList()) }

    fun stopDiscovery() {
        discovery?.let { l -> runCatching { nsd?.stopServiceDiscovery(l) } }
        discovery = null; onChange = null; toResolve.clear(); resolving = false
    }

    fun release() { stopAdvertising(); stopDiscovery() }
}
