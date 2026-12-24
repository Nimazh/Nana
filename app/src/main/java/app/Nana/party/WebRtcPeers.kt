package app.Nana.party

import android.content.Context
import android.os.SystemClock
import org.webrtc.CandidatePairChangeEvent
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * WebRTC data channels only: no microphone, camera, audio or video tracks. Traffic is encrypted between the two phones
 * (DTLS), also when a relay carries it.
 */
class WebRtcPeers private constructor(context: Context) : PeerFactory {
    private val factory: PeerConnectionFactory
    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "party-webrtc").apply { isDaemon = true } }

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions())
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    override fun create(servers: List<IceServerInfo>, listener: PeerListener): PeerEndpoint = Endpoint(factory, work, servers, listener)

    companion object {
        @Volatile private var instance: WebRtcPeers? = null
        /** Loaded on the first online party, never at app start. */
        fun get(context: Context): WebRtcPeers = instance ?: synchronized(this) { instance ?: WebRtcPeers(context).also { instance = it } }

        private fun PeerConnection.RTCConfiguration.common() = apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            // Keep looking for paths, so a change from Wi-Fi to mobile data can recover without starting over.
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        private fun List<IceServerInfo>.rtc() = map { s ->
            PeerConnection.IceServer.builder(s.urls).apply { s.username?.let(::setUsername); s.credential?.let(::setPassword) }.createIceServer()
        }
    }

    private class Endpoint(factory: PeerConnectionFactory, private val work: Executor, servers: List<IceServerInfo>, private val out: PeerListener) : PeerEndpoint {
        // Every PeerConnection call and every continuation runs on [work]. WebRTC's own threads only ever hand over: they
        // must never wait for a lock that is held during a call into WebRTC (that call may need the same thread).
        private var closed = false
        private var remoteSet = false
        private val early = ArrayList<IceCandidate>()
        private val open = AtomicInteger()
        private lateinit var pc: PeerConnection
        private lateinit var control: Channel
        private lateinit var media: Channel
        private fun run(f: () -> Unit) = work.execute { if (!closed) try { f() } catch (e: RuntimeException) { out.onError(e.javaClass.simpleName) } }

        init {
            run {
                pc = factory.createPeerConnection(PeerConnection.RTCConfiguration(servers.rtc()).common(), Observer()) ?: error("no peer connection")
                // Both phones declare the same two channels, so nothing has to be announced or matched by name.
                fun channel(label: String, id: Int) = Channel(pc.createDataChannel(label, DataChannel.Init().apply { ordered = true; negotiated = true; this.id = id })) { opened() }
                control = channel("control", 0)
                media = channel("media", 1)
                control.begin(); media.begin()
            }
        }
        private fun opened() { if (open.incrementAndGet() == 2) run { out.onChannels(control, media) } }

        private open inner class Sdp(val done: () -> Unit) : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) {}
            override fun onSetSuccess() = run { done() }
            override fun onCreateFailure(e: String?) = out.onError("create")
            override fun onSetFailure(e: String?) = out.onError("set")
        }
        private inner class Created(val kind: String) : Sdp({}) {
            override fun onCreateSuccess(d: SessionDescription) = run { pc.setLocalDescription(Sdp { out.onDescription(kind, d.description) }, d) }
        }

        override fun offer(restart: Boolean) = run { if (restart) pc.restartIce(); pc.createOffer(Created("offer"), MediaConstraints()) }
        override fun acceptOffer(sdp: String) = run {
            pc.setRemoteDescription(Sdp { remoteReady(); pc.createAnswer(Created("answer"), MediaConstraints()) }, SessionDescription(SessionDescription.Type.OFFER, sdp))
        }
        override fun acceptAnswer(sdp: String) = run { pc.setRemoteDescription(Sdp { remoteReady() }, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }
        private fun remoteReady() { remoteSet = true; early.forEach { pc.addIceCandidate(it) }; early.clear() }
        override fun addIce(ice: IceInfo) = run { val c = IceCandidate(ice.mid, ice.line, ice.candidate); if (remoteSet) pc.addIceCandidate(c) else early.add(c) }
        override fun setIceServers(servers: List<IceServerInfo>) = run { pc.setConfiguration(PeerConnection.RTCConfiguration(servers.rtc()).common()) }
        override fun close() = run {
            closed = true
            if (::control.isInitialized) control.release()
            if (::media.isInitialized) media.release()
            if (::pc.isInitialized) pc.dispose() // closes first
        }

        private inner class Observer : PeerConnection.Observer {
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
                when (s) {
                    PeerConnection.PeerConnectionState.CONNECTED -> out.onState(PeerState.CONNECTED)
                    PeerConnection.PeerConnectionState.DISCONNECTED -> out.onState(PeerState.DISCONNECTED)
                    PeerConnection.PeerConnectionState.FAILED -> out.onState(PeerState.FAILED)
                    else -> {}
                }
            }
            override fun onIceCandidate(c: IceCandidate) = out.onIce(IceInfo(c.sdp, c.sdpMid ?: "0", c.sdpMLineIndex))
            override fun onSelectedCandidatePairChanged(e: CandidatePairChangeEvent) = out.onRoute(" typ relay" in e.local.sdp || " typ relay" in e.remote.sdp)
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(c: DataChannel?) { c?.dispose() }
            override fun onRenegotiationNeeded() {}
        }
    }

    private class Channel(private val dc: DataChannel, private val onOpen: () -> Unit) : PeerChannel, DataChannel.Observer {
        private val use = Any() // guards the native handle for senders; WebRTC callbacks never take it
        private var gone = false
        private val announced = AtomicBoolean()
        private val inbox = PeerInbox()

        fun begin() { dc.registerObserver(this); onStateChange() }
        override fun setListener(l: PeerChannel.Listener) = inbox.listen(l)
        override val bufferedAmount: Long get() = synchronized(use) { if (gone) 0 else dc.bufferedAmount() }
        private fun send(b: DataChannel.Buffer) = synchronized(use) { !gone && dc.state() == DataChannel.State.OPEN && dc.send(b) }
        override fun send(text: String) = send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8)), false))
        override fun send(bytes: ByteArray) = send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
        override fun close() { synchronized(use) { if (!gone) dc.close() } }
        /** After [gone] is set nobody else uses the handle, and no callback runs once the observer is unregistered. */
        fun release() { synchronized(use) { if (gone) return; gone = true }; dc.unregisterObserver(); dc.close(); dc.dispose(); inbox.close() }

        override fun onBufferedAmountChange(previous: Long) {}
        override fun onStateChange() {
            when (dc.state()) {
                DataChannel.State.OPEN -> if (announced.compareAndSet(false, true)) onOpen()
                DataChannel.State.CLOSED -> inbox.close()
                else -> {}
            }
        }
        override fun onMessage(b: DataChannel.Buffer) { // the buffer is only valid during this call
            val at = SystemClock.elapsedRealtime()
            val bytes = ByteArray(b.data.remaining()).also { b.data.get(it) }
            if (b.binary) inbox.binary(bytes) else inbox.text(String(bytes, Charsets.UTF_8), at)
        }
    }
}

/** Keeps messages that arrive before a listener is attached, then delivers everything in order. */
class PeerInbox {
    private var listener: PeerChannel.Listener? = null
    private val early = ArrayList<(PeerChannel.Listener) -> Unit>()
    private var closed = false
    @Synchronized private fun give(f: (PeerChannel.Listener) -> Unit) { listener?.let(f) ?: early.add(f) }
    fun text(s: String, atMs: Long) = give { it.onText(s, atMs) }
    fun binary(b: ByteArray) = give { it.onBinary(b) }
    @Synchronized fun close() { if (!closed) { closed = true; give { it.onClosed() } } }
    @Synchronized fun listen(l: PeerChannel.Listener) { listener = l; early.toList().also { early.clear() }.forEach { it(l) } }
}
