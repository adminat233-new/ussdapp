package com.ussdapp.mobile

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ussdapp.relay.RelayHub

/**
 * Notification actions must work without opening an activity. Declining an
 * incoming call is the only one: answering opens the call screen, because the
 * microphone and camera permissions live there.
 */
class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DECLINE = "com.ussdapp.mobile.call.DECLINE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DECLINE) return
        val engine = RelayHub.engine
        val from = intent.getStringExtra("from")
        if (engine != null && engine.incomingNumber != null && (from == null || engine.incomingNumber == from)) {
            engine.reject()
        }
        context.getSystemService(NotificationManager::class.java)?.cancel(RelayService.CALL_ID)
    }
}
