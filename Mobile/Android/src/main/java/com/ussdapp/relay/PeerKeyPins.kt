package com.ussdapp.relay

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * One identity pin per app number, shared by sealed chat and the 700-number
 * call layer.
 *
 * Chat and calls authenticate differently - chat seals to a peer's published
 * key, calls verify an RSA signature inside INVITE/ACCEPT - but "which key
 * belongs to #1234567" is the same question. Keeping two answers would let a
 * number answer calls with a key the chat side already refuses, or the other
 * way round. This store is that single answer, and it is the same
 * `trusted_peers` SharedPreferences file the Windows app's key exchange has
 * always pinned into.
 *
 * `observe` never overwrites a pin: a changed key blocks the number until a
 * person explicitly forgets the old pin. A blocking verdict that stale data
 * could silently lift would not be a pin.
 */
class PeerKeyPins(context: Context) {
    enum class Verdict { FIRST_SEEN, KNOWN, CHANGED }

    companion object {
        // One process, one blocked set: the SMS page, the dialer and the call
        // engine each construct this store, and a refusal in one must be
        // visible to the others without a restart.
        private val blocked = ConcurrentHashMap.newKeySet<String>()
    }

    private val preferences =
        context.applicationContext.getSharedPreferences("trusted_peers", Context.MODE_PRIVATE)

    /** The pinned identity key for [number], or null when this number is still unseen. */
    fun pinned(number: String): String? = preferences.getString(number, null)

    /** True after this process refused the number because its key changed. */
    fun isBlocked(number: String): Boolean = number in blocked

    /**
     * Records [publicKey] for [number] on first sight and compares it after
     * that. A first sight is reported honestly as TOFU, not as verification.
     */
    @Synchronized
    fun observe(number: String, publicKey: String): Verdict {
        val existing = preferences.getString(number, null)
        if (existing == null) {
            check(preferences.edit().putString(number, publicKey).commit()) {
                "Could not persist the peer identity pin."
            }
            blocked.remove(number)
            return Verdict.FIRST_SEEN
        }
        if (existing == publicKey) {
            blocked.remove(number)
            return Verdict.KNOWN
        }
        blocked.add(number)
        return Verdict.CHANGED
    }

    /**
     * Drops the pin so the next key seen for [number] is accepted as a first
     * sight. This is the explicit recovery path after a peer reinstalled and
     * lost its key - it must be a human decision, never automatic.
     */
    @Synchronized
    fun forget(number: String) {
        preferences.edit().remove(number).commit()
        blocked.remove(number)
    }
}
