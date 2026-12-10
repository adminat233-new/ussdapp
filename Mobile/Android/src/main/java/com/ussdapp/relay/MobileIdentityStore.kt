package com.ussdapp.relay

import android.content.Context
import java.security.SecureRandom

/**
 * This phone's persistent app identity, mirroring the Windows app's
 * AppConfig.EnsureIdentity: a 10-digit "700" number and a 32-hex registration
 * token, minted on first launch and reused on every later launch.
 *
 * The Windows app does this quietly and shows the result; this store exists so
 * the Android app can do the same instead of asking a person to invent a
 * number and a secret they were never given. Nothing here is sent anywhere
 * until the user taps Connect to a relay.
 *
 * The values live in a dedicated SharedPreferences file. They survive process
 * death and app upgrades. An uninstall normally removes the file; Android Auto
 * Backup may restore it on reinstall, but the keystore identity key is never
 * backed up, so the restored number arrives with a new key that an existing
 * relay lease will refuse. That is recoverable in the app: "Get a different
 * number" mints a fresh number and token. No backup is forced or promised.
 */
class MobileIdentityStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("device_identity", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    /** The number this phone was issued. Always a 10-digit "700" number. */
    var number: String = ""
        private set

    /** The relay registration secret. Generated with the number; never typed. */
    var token: String = ""
        private set

    /** True only in the launch that minted the number, so the UI can say so. */
    val firstRun: Boolean

    init {
        val savedNumber = preferences.getString(KEY_NUMBER, null)
        val mintedNumber = !isAppNumber(savedNumber)
        number = if (mintedNumber) {
            mintNumber()
        } else {
            digits(savedNumber)
        }
        // commit(), not apply(): an identity that is only queued to disk can be
        // lost by an abrupt kill, which is exactly the "I have no number" bug
        // this store exists to end.
        if (mintedNumber) preferences.edit().putString(KEY_NUMBER, number).commit()

        val savedToken = preferences.getString(KEY_TOKEN, null)
        token = if (isToken(savedToken)) {
            savedToken!!
        } else {
            mintToken().also { preferences.edit().putString(KEY_TOKEN, it).commit() }
        }

        firstRun = mintedNumber || !isToken(savedToken)
    }

    /** The device name shown to the relay; a stable default rather than a prompt. */
    val displayName: String =
        preferences.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }
            ?: android.os.Build.MODEL?.takeIf { it.isNotBlank() }
            ?: "Android"

    /**
     * Keep a number the person explicitly chose. Returns the number now in use:
     * the stored one when [value] is not a valid 700 app number, so a typo can
     * never silently replace the issued address.
     */
    fun adoptNumber(value: String?): String {
        val candidate = digits(value)
        if (!isAppNumber(candidate)) return number
        if (candidate != number) {
            number = candidate
            // The keystore alias is derived from the number, so a new number is
            // a new identity key. Good: an edited number cannot inherit the old
            // one's proof.
            preferences.edit().putString(KEY_NUMBER, number).commit()
        }
        return number
    }

    /**
     * Replace number and token together. Used when the relay says the issued
     * number is already claimed by someone else. Returns the new number.
     */
    fun regenerate(): String {
        number = mintNumber()
        token = mintToken()
        preferences.edit()
            .putString(KEY_NUMBER, number)
            .putString(KEY_TOKEN, token)
            .commit()
        return number
    }

    var relayHost: String
        get() = preferences.getString(KEY_RELAY_HOST, "") ?: ""
        private set(value) { preferences.edit().putString(KEY_RELAY_HOST, value).apply() }

    var relayPort: Int
        get() = preferences.getInt(KEY_RELAY_PORT, 0)
        private set(value) { preferences.edit().putInt(KEY_RELAY_PORT, value).apply() }

    fun saveRelay(host: String, port: Int) {
        relayHost = host
        relayPort = port
    }

    private fun mintNumber(): String {
        val value = random.nextInt(10_000_000) // 0 .. 9,999,999
        return "700" + value.toString().padStart(7, '0')
    }

    private fun mintToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val hex = "0123456789abcdef"
        val text = StringBuilder(32)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            text.append(hex[value ushr 4]).append(hex[value and 0x0f])
        }
        return text.toString()
    }

    companion object {
        private const val KEY_NUMBER = "app_number"
        private const val KEY_TOKEN = "number_token"
        private const val KEY_NAME = "display_name"
        private const val KEY_RELAY_HOST = "relay_host"
        private const val KEY_RELAY_PORT = "relay_port"

        fun digits(value: String?): String =
            value?.filter { it in '0'..'9' } ?: ""

        /** Matches the Windows AppNum.IsApp rule: 10 digits, leading "700". */
        fun isAppNumber(value: String?): Boolean {
            val d = digits(value)
            return d.length == 10 && d.startsWith("700")
        }

        fun isToken(value: String?): Boolean =
            value != null && value.length == 32 &&
                value.all { it in '0'..'9' || it in 'a'..'f' }

        /** 7001111111 -> "700 111 1111" (anything else returned unchanged). */
        fun format(value: String?): String {
            val d = digits(value)
            return if (d.length == 10 && d.startsWith("700"))
                d.substring(0, 3) + " " + d.substring(3, 6) + " " + d.substring(6)
            else
                value ?: ""
        }
    }
}
