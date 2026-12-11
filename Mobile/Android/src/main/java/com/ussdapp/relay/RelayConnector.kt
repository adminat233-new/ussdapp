package com.ussdapp.relay

import android.content.Context

/**
 * One place that builds and connects a relay session: the messaging session
 * and the call engine sharing a single [RelayClient].
 *
 * Used by the Connect button and by the background reconnect supervisor, so
 * the two paths cannot drift apart - a reconnect that built the engine even
 * slightly differently would be a different app.
 */
object RelayConnector {
    class Session(
        val client: RelayClient,
        val messaging: MobileMessagingSession,
        val engine: RelayCallEngine,
        val identity: AndroidRelayIdentity,
        val number: String
    )

    /**
     * Blocking: connects, registers and starts listening. Call it from a
     * background thread. On failure the partial session is closed and the
     * exception is rethrown unchanged.
     */
    fun open(
        context: Context,
        host: String,
        port: Int,
        token: String,
        number: String,
        pins: PeerKeyPins,
        onLog: (String) -> Unit = {}
    ): Session {
        val app = context.applicationContext
        val machine = android.os.Build.MODEL ?: "Android"
        val identity = AndroidRelayIdentity(number)
        val client = RelayClient(host, port, identity, machine)
        val messaging = MobileMessagingSession(app, client, identity, onLog)
        val engine = RelayCallEngine(
            identity,
            client,
            machine,
            pins,
            onState = { RelayHub.state(it) },
            onIncoming = { from, video, verified -> RelayHub.incoming(from, video, verified) },
            onEnded = { reason -> RelayHub.ended(reason) },
            audioRoute = RelayAudioRoute(app),
            onMissed = { from, video -> RelayHub.missed(from, video) },
            onVideoFrame = { jpeg -> RelayHub.videoFrame(jpeg) },
            onVideoChanged = { enabled -> RelayHub.videoChanged(enabled) }
        )
        messaging.calls = engine
        try {
            messaging.connect(token)
        } catch (error: Exception) {
            engine.shutdown()
            runCatching { client.close() }
            throw error
        }
        return Session(client, messaging, engine, identity, number)
    }
}
