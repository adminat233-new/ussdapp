package com.ussdapp.relay

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One relay connection per process, shared by the shell, the SMS page and a
 * call screen. Two connections with the same number would be refused by the
 * relay (`ERR|inuse`), and an incoming INVITE has to reach whichever screen is
 * showing, so this is deliberately a singleton rather than per-activity state.
 */
object RelayHub {
    interface Listener {
        fun onCallState(state: String) {}
        fun onIncoming(from: String, video: Boolean, verified: Boolean) {}
        fun onCallEnded(reason: String) {}
        fun onCallMissed(from: String, video: Boolean) {}
        fun onRelayLog(line: String) {}
        fun onRelayLost(reason: String) {}
        fun onVideoChanged(enabled: Boolean) {}
        fun onVideoFrame(jpeg: ByteArray) {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var client: RelayClient? = null
    @Volatile var engine: RelayCallEngine? = null
    @Volatile var messaging: MobileMessagingSession? = null
    @Volatile var identity: AndroidRelayIdentity? = null
    @Volatile var pins: PeerKeyPins? = null
    @Volatile var number: String = ""
    @Volatile var connected: Boolean = false

    /** True while a screen that can show the incoming-call dialog is resumed. */
    @Volatile var uiVisible: Boolean = false

    fun addListener(listener: Listener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun state(text: String) {
        post { listeners.forEach { it.onCallState(text) } }
    }

    fun incoming(from: String, video: Boolean, verified: Boolean) {
        post { listeners.forEach { it.onIncoming(from, video, verified) } }
    }

    fun ended(reason: String) {
        post { listeners.forEach { it.onCallEnded(reason) } }
    }

    fun missed(from: String, video: Boolean) {
        post { listeners.forEach { it.onCallMissed(from, video) } }
    }

    /**
     * Makes a freshly connected session the one the whole process uses and
     * wires the transport's drop callback. A dead link is otherwise invisible
     * until the next write, which is too late for ringing.
     */
    fun install(session: RelayConnector.Session, peerPins: PeerKeyPins) {
        val staleClient = client
        val staleEngine = engine
        val staleMessaging = messaging
        client = session.client
        engine = session.engine
        messaging = session.messaging
        identity = session.identity
        pins = peerPins
        number = session.number
        connected = true
        session.client.onClosed = {
            if (session.client === client) {
                lost("The relay connection dropped. Reconnecting in the background...")
            }
        }
        // The socket can die before the callback is attached; treat a client
        // that is already dead as the loss it is instead of claiming a link.
        if (!session.client.alive) {
            lost("The relay connection closed during registration.")
        }
        if (staleClient !== session.client) runCatching { staleClient?.close() }
        if (staleEngine !== session.engine) staleEngine?.shutdown()
        if (staleMessaging !== session.messaging) runCatching { staleMessaging?.close() }
    }

    /**
     * The link died without the user asking. Ends any call with an explicit
     * reason (a dropped socket must not look like the peer hung up) and tells
     * listeners, so the background service can start reconnecting.
     */
    fun lost(reason: String) {
        if (client == null) return
        client = null
        connected = false
        post { listeners.forEach { it.onRelayLost(reason) } }
        engine?.abort(reason)
    }

    fun videoChanged(enabled: Boolean) {
        post { listeners.forEach { it.onVideoChanged(enabled) } }
    }

    fun videoFrame(jpeg: ByteArray) {
        post { listeners.forEach { it.onVideoFrame(jpeg) } }
    }

    fun log(line: String) {
        post { listeners.forEach { it.onRelayLog(line) } }
    }

    fun reset() {
        engine?.shutdown()
        engine = null
        runCatching { messaging?.close() }
        messaging = null
        runCatching { client?.close() }
        client = null
        identity = null
        connected = false
    }
}
