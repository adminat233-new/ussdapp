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
        fun onRelayLog(line: String) {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var engine: RelayCallEngine? = null
    @Volatile var messaging: MobileMessagingSession? = null
    @Volatile var identity: AndroidRelayIdentity? = null
    @Volatile var number: String = ""
    @Volatile var connected: Boolean = false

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

    fun log(line: String) {
        post { listeners.forEach { it.onRelayLog(line) } }
    }

    fun reset() {
        engine?.shutdown()
        engine = null
        runCatching { messaging?.close() }
        messaging = null
        identity = null
        connected = false
    }
}
