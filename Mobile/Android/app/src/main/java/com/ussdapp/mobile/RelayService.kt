package com.ussdapp.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ussdapp.relay.MobileIdentityStore
import com.ussdapp.relay.PeerKeyPins
import com.ussdapp.relay.RelayConnector
import com.ussdapp.relay.RelayHub

/**
 * Keeps the relay session and the call engine alive when no screen is
 * showing, and rings for an incoming 700-number call.
 *
 * Android has no push channel for this app - there is no FCM project behind a
 * relay the user hosts - so this is a foreground service with an ongoing
 * notification, not a wake-up from a cold process. If the system or an
 * aggressive battery profile kills the process, calls do not ring until the
 * app is opened again. That limit is stated in the UI instead of being hidden
 * behind a "background calls" claim.
 */
class RelayService : Service(), RelayHub.Listener {
    companion object {
        private const val ACTION_START = "com.ussdapp.mobile.relay.START"
        private const val ACTION_STOP = "com.ussdapp.mobile.relay.STOP"
        const val STATUS_ID = 71
        const val CALL_ID = 72
        const val MISSED_ID = 73
        private const val STATUS_CHANNEL = "relay_status"
        private const val CALL_CHANNEL = "incoming_calls"
        private const val MISSED_CHANNEL = "missed_calls"

        // A link that dies is retried rather than left dead: the relay is one
        // TCP socket, and a phone changes networks far more often than a PC.
        // Backoff stops a dead relay from being hammered every second.
        private val RECONNECT_DELAYS_MS = longArrayOf(2_000, 5_000, 10_000, 20_000, 30_000)

        /** True from service creation until the system or the user stops it. */
        @Volatile var running = false

        /** Set synchronously by [start], before the service has been created. */
        @Volatile var requested = false

        fun start(context: Context) {
            requested = true
            ContextCompat.startForegroundService(
                context,
                Intent(context, RelayService::class.java).setAction(ACTION_START)
            )
        }
    }

    private val notifications get() = getSystemService(NotificationManager::class.java)

    /** Background reconnect loop, alive only while a retry is pending. */
    @Volatile private var supervisor: Thread? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        RelayHub.addListener(this)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                requested = false
                supervisor?.interrupt()
                supervisor = null
                RelayHub.state("Disconnected from the relay by the notification action.")
                RelayHub.reset()
                notifications?.cancel(CALL_ID)
                notifications?.cancel(MISSED_ID)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        startInForeground()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        requested = false
        supervisor?.interrupt()
        supervisor = null
        RelayHub.removeListener(this)
        notifications?.cancel(CALL_ID)
        super.onDestroy()
    }

    // ---- RelayHub.Listener ----

    override fun onCallState(state: String) {
        startInForeground()
    }

    override fun onIncoming(from: String, video: Boolean, verified: Boolean) {
        // A visible screen shows the Answer/Decline dialog; only ring from the
        // notification when nobody is looking at the app.
        if (RelayHub.uiVisible) return
        val open = PendingIntent.getActivity(
            this,
            CALL_ID,
            Intent(this, CallActivity::class.java)
                .putExtra("relay_accept", true)
                .putExtra("relay_video", video)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val decline = PendingIntent.getBroadcast(
            this,
            CALL_ID + 1,
            Intent(this, CallActionReceiver::class.java)
                .setAction(CallActionReceiver.ACTION_DECLINE)
                .putExtra("video", video)
                .putExtra("from", from),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val trust = if (verified) "signature checked against the pinned identity" else "unverified identity"
        val notification = NotificationCompat.Builder(this, CALL_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (video) "Incoming encrypted video call" else "Incoming encrypted call")
            .setContentText("#$from is calling - $trust")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "#$from is calling.\n\nThe invitation is $trust. Answering starts the encrypted call; " +
                        "the microphone and camera are used only while the call is connected."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setShowWhen(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, "Decline", decline)
            .addAction(0, "Answer", open)
            .build()
        notifications?.notify(CALL_ID, notification)
    }

    override fun onCallEnded(reason: String) {
        notifications?.cancel(CALL_ID)
        startInForeground()
    }

    override fun onCallMissed(from: String, video: Boolean) {
        notifications?.cancel(CALL_ID)
        // A visible screen shows the miss in its own event log; a second
        // notification for something the person just watched happen is noise.
        if (RelayHub.uiVisible) return
        val open = PendingIntent.getActivity(
            this,
            MISSED_ID,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val kind = if (video) "video call" else "call"
        val notification = NotificationCompat.Builder(this, MISSED_CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle("Missed encrypted $kind")
            .setContentText("#$from called while this phone did not answer.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "#$from called and the call was not answered. The caller may try again " +
                        "while both apps are connected."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setShowWhen(true)
            .setContentIntent(open)
            .build()
        notifications?.notify(MISSED_ID, notification)
    }

    override fun onRelayLost(reason: String) {
        // Only the in-progress call is tied to the dead link. A missed-call
        // notice is a record of something that already happened and has to
        // outlive the reconnect, or a drop hides the very event it reports.
        notifications?.cancel(CALL_ID)
        startInForeground()
        ensureSupervisor()
    }

    // ---- background reconnect ----

    private fun ensureSupervisor() {
        if (supervisor?.isAlive == true) return
        if (!requested) return
        supervisor = Thread({
            var attempt = 0
            try {
                while (requested) {
                    if (RelayHub.connected && RelayHub.client?.alive == true) break
                    val delay = RECONNECT_DELAYS_MS[minOf(attempt, RECONNECT_DELAYS_MS.size - 1)]
                    Thread.sleep(delay)
                    if (!requested) break
                    if (RelayHub.connected && RelayHub.client?.alive == true) break
                    attempt++
                    val store = MobileIdentityStore(this)
                    val host = store.relayHost
                    val port = store.relayPort
                    if (host.isBlank() || port !in 1..65535) {
                        RelayHub.state("Cannot reconnect: the relay address is not saved on this phone.")
                        break
                    }
                    try {
                        val pins = RelayHub.pins ?: PeerKeyPins(this)
                        val session = RelayConnector.open(
                            this,
                            host,
                            port,
                            store.token,
                            store.number,
                            pins,
                            onLog = { line -> RelayHub.log(line) }
                        )
                        RelayHub.install(session, pins)
                        RelayHub.state("Relay reconnected as #${session.number}. Calls ring again.")
                        startInForeground()
                        break
                    } catch (error: Exception) {
                        RelayHub.state(
                            "Relay reconnect attempt $attempt failed: " +
                                (error.message ?: "connection refused") + ". Will retry."
                        )
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                supervisor = null
            }
        }, "ussd-relay-supervisor").apply { isDaemon = true }
        supervisor?.start()
    }

    // ---- foreground notification ----

    private fun startInForeground() {
        val notification = statusNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(STATUS_ID, notification, foregroundTypes())
            } else {
                startForeground(STATUS_ID, notification)
            }
        } catch (error: Exception) {
            // A microphone-typed service needs while-in-use access. If the
            // system refuses that type (SecurityException on 14, or a missing
            // type on older releases), keep the relay alive with the declared
            // special-use type instead of taking the whole call down.
            val fallback = if (Build.VERSION.SDK_INT >= 34) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(STATUS_ID, notification, fallback)
                } else {
                    startForeground(STATUS_ID, notification)
                }
            } catch (_: Exception) {
                // The notification is the only thing left to lose here; the
                // relay connection itself stays up.
            }
        }
    }

    private fun foregroundTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var types = 0
        if (Build.VERSION.SDK_INT >= 34) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        if (RelayHub.engine?.active == true) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return types
    }

    private fun statusNotification(): Notification {
        val engine = RelayHub.engine
        val number = RelayHub.number.ifBlank { "an app number" }
        val call = engine?.peerNumber
        val state = when {
            !RelayHub.connected -> "Reconnecting to the relay..."
            engine?.active == true && call != null ->
                "In an encrypted call with #$call" + if (engine.videoEnabled) " (video)" else ""
            engine != null && engine.inCall ->
                "Call with #${engine.peerNumber ?: "unknown"} is connecting"
            else -> "Connected as #$number - calls ring even with this screen closed"
        }
        val open = PendingIntent.getActivity(
            this,
            STATUS_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            STATUS_ID,
            Intent(this, RelayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, STATUS_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("USSD Manager relay")
            .setContentText(state)
            .setStyle(NotificationCompat.BigTextStyle().bigText(state))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(0, "Disconnect", stop)
            .build()
    }

    private fun createChannels() {
        val manager = notifications ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val status = NotificationChannel(
            STATUS_CHANNEL,
            "Relay connection",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shown while this phone is registered with the relay."
            setShowBadge(false)
        }
        val calls = NotificationChannel(
            CALL_CHANNEL,
            "Incoming calls",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Rings when another app number calls this phone."
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            val ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            if (ringtone != null) {
                setSound(
                    ringtone,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        }
        val missed = NotificationChannel(
            MISSED_CHANNEL,
            "Missed calls",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Shown after a call to this number went unanswered."
            setShowBadge(true)
        }
        manager.createNotificationChannels(listOf(status, calls, missed))
    }
}
