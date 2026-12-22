package app.Nana.party

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * A per-session host identity: a fresh P-256 key and a self-signed certificate that only lives in memory for one
 * party. Guests pin its SHA-256 fingerprint; nothing in Nana trusts it for anything else, and TLS verification is
 * never disabled globally (the pinning trust manager is used only on party sockets).
 */
class SessionIdentity private constructor(val keyPair: KeyPair, val certificate: X509Certificate) {
    val fingerprint: ByteArray = PartyProtocol.sha256(certificate.encoded)

    /** Serves this one in-memory key; no platform KeyStore type (BKS/PKCS12) is involved. */
    fun serverContext(): SSLContext =
        SSLContext.getInstance("TLS").apply { init(arrayOf(SingleKeyManager(keyPair.private, certificate)), null, SecureRandom()) }

    companion object {
        fun create(commonName: String = "Nana Party"): SessionIdentity {
            val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), SecureRandom()) }.generateKeyPair()
            return SessionIdentity(kp, SelfSignedCertificate.create(kp, commonName))
        }
    }
}

private class SingleKeyManager(private val key: java.security.PrivateKey, private val cert: X509Certificate) : javax.net.ssl.X509ExtendedKeyManager() {
    private fun alias(keyType: String?) = if (keyType == null || keyType.contains("EC")) ALIAS else null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?) = alias(keyType)
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?) = alias(keyType)
    override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = alias(keyType)?.let { arrayOf(it) }
    override fun getCertificateChain(alias: String?) = if (alias == ALIAS) arrayOf(cert) else null
    override fun getPrivateKey(alias: String?) = if (alias == ALIAS) key else null
    override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?): String? = null
    private companion object { const val ALIAS = "party" }
}

/** Minimal DER writer for one X.509 v3 certificate (no extensions), signed with ECDSA-SHA256. */
object SelfSignedCertificate {
    private val ECDSA_SHA256 = byteArrayOf(0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)
    private val OID_CN = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    fun create(kp: KeyPair, cn: String, now: Long = System.currentTimeMillis()): X509Certificate {
        val alg = seq(ECDSA_SHA256)
        val name = seq(set(seq(OID_CN, tlv(0x0C, cn.toByteArray(Charsets.UTF_8)))))
        val serial = BigInteger(1, ByteArray(16).also { SecureRandom().nextBytes(it) }).setBit(120)
        val validity = seq(time(now - 24 * 3600_000L), time(now + 3 * 24 * 3600_000L))
        val tbs = seq(tlv(0xA0, tlv(0x02, byteArrayOf(2))), tlv(0x02, serial.toByteArray()), alg, name, validity, name, kp.public.encoded)
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(kp.private); update(tbs); sign() }
        val der = seq(tbs, alg, tlv(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun time(ms: Long): ByteArray {
        val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, f.format(Date(ms)).toByteArray(Charsets.US_ASCII))
    }
    private fun seq(vararg p: ByteArray) = tlv(0x30, cat(p))
    private fun set(vararg p: ByteArray) = tlv(0x31, cat(p))
    private fun cat(p: Array<out ByteArray>) = ByteArrayOutputStream().apply { p.forEach { write(it) } }.toByteArray()
    private fun tlv(tag: Int, v: ByteArray): ByteArray {
        val len = if (v.size < 128) byteArrayOf(v.size.toByte()) else {
            val b = BigInteger.valueOf(v.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            byteArrayOf((0x80 or b.size).toByte()) + b
        }
        return byteArrayOf(tag.toByte()) + len + v
    }
}

/**
 * Accepts exactly one certificate: the one whose SHA-256 matches [pin]. With no pin yet (manual address entry) the
 * presented self-signed certificate is accepted only so its fingerprint can be bound into the verification code the
 * host and guest compare before anything is admitted; every later connection is pinned.
 */
class PinnedTrustManager(private val pin: ByteArray?, private val onPresented: (ByteArray) -> Unit = {}) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        val fp = PartyProtocol.sha256(leaf.encoded)
        if (pin != null && !MessageDigest.isEqual(fp, pin)) throw CertificateException("Nana Party: host identity changed")
        try { leaf.verify(leaf.publicKey) } catch (e: Exception) { throw CertificateException("not self-signed", e) }
        onPresented(fp)
    }
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("clients are not authenticated by certificate")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

object PartyTls {
    private val PROTOCOLS = arrayOf("TLSv1.3", "TLSv1.2")
    private fun limit(supported: Array<String>) = PROTOCOLS.filter { it in supported }.toTypedArray()

    fun serverSocket(identity: SessionIdentity, port: Int = 0): SSLServerSocket {
        val ss = identity.serverContext().serverSocketFactory.createServerSocket() as SSLServerSocket
        ss.reuseAddress = true
        ss.enabledProtocols = limit(ss.supportedProtocols)
        ss.needClientAuth = false
        ss.bind(InetSocketAddress(port), 16)
        return ss
    }

    fun connect(host: String, port: Int, pin: ByteArray?, timeoutMs: Int = 5_000, onPresented: (ByteArray) -> Unit = {}): SSLSocket {
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrustManager(pin, onPresented)), SecureRandom()) }
        val raw = Socket()
        try {
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(host, port), timeoutMs)
            raw.soTimeout = 15_000
            val s = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            s.enabledProtocols = limit(s.supportedProtocols)
            s.startHandshake()
            return s
        } catch (e: Exception) { runCatching { raw.close() }; throw e }
    }
}
