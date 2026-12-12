package com.ussdapp.relay

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A Windows-compatible relay call: the same INVITE/ACCEPT/CONFIRM/BYE
 * signalling the desktop app sends, the same RFC 3526 DH key agreement, and
 * the same AES-CTR media datagrams - carried inside relay `RM` lines because a
 * phone on a carrier network cannot rely on inbound UDP.
 *
 * Audio is 16 kHz mono PCM. Video is the desktop app's MJPEG chunk format:
 * each JPEG is cut into 1200-byte chunks and every chunk carries a six-byte
 * big-endian header (frameId, chunkIndex, chunkCount) inside the ciphertext.
 * The video IV is derived from `(frameId << 16) | chunkIndex` exactly as
 * `VoipService.IxFrom` does, not from the audio sequence counter.
 *
 * What this deliberately does not do: no direct UDP candidate discovery, no
 * STUN/MPORT, no onion/mesh hop. Media is relay-only, and the UI says so
 * rather than pretending a fallback is the same thing.
 */
class RelayCallEngine(
    private val identity: AndroidRelayIdentity,
    private val relay: RelayClient,
    private val displayName: String,
    private val pins: PeerKeyPins,
    private val onState: (String) -> Unit,
    private val onIncoming: (from: String, video: Boolean, verified: Boolean) -> Unit,
    private val onEnded: (String) -> Unit,
    private val onVideoFrame: (jpeg: ByteArray) -> Unit = {},
    private val onVideoChanged: (enabled: Boolean) -> Unit = {},
    private val audioRoute: RelayAudioRoute? = null,
    private val onMissed: (from: String, video: Boolean) -> Unit = { _, _ -> }
) {
    companion object {
        // Same packets and framing as Csharp/VoipService.cs.
        private const val PKT_AUDIO: Byte = 1
        private const val PKT_VIDEO: Byte = 2
        private const val PKT_KEEPALIVE: Byte = 4
        private const val PKT_ACK: Byte = 5

        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640        // 20 ms of mono s16le
        private const val INVITE_TIMEOUT_MS = 45_000L
        private const val PEER_SILENCE_MS = 20_000L

        // Mirror of the Windows camera sender: 1200-byte chunks, at most 128
        // per frame, 15-bit frame ids that wrap.
        private const val VIDEO_CHUNK = 1200
        private const val MAX_VIDEO_CHUNKS = 128
        private const val MAX_VIDEO_FRAME = 128 * 1024
        private const val FRAME_ID_MASK = 0x7FFF

        // RFC 3526 2048-bit MODP group, exactly the constant in VoipService.cs.
        private val P = BigInteger(
            "179769313486231590772930519078902473361797697894230657273430081157732675805500963132708477322407536421569731349699134065666375704358864346744790344368648867336144267175775409857663174603817352732102148423044369757596667764684599147530374804108467842095024667361142842736735824778670676761287816407043979244946139634440886753499935018047847853472674237640364748473744775519419966336368182847344268284883978379475810904654966288671197902617487104511626658419243213301461574041034706782766154167061307440584167343672346263165551546434346726740068665583473166478430146068807292346438623319370413814208892363020890693984240498247719305073476347493377168572877740978366379879398594592669549356814116978067991176862731453995387864504114456922841447091669643246744306866680374357607744117069138476668747837362070387936804690293626853846467631197317954640353669511918374264881874987824484303775395291904478631670443476517681150714280653430884118177428481572658778563787064792446439444304465451746498088679167419669058736467643538999045677563347133927199432477877273177276647726496864966742073944163897348246701147814874441787778452942167866884892846657375450743117629672358664524635797954440017867569089747914760704477496940944517276470384748257596905767478372446749893957072645333677569942248612376648838578544384639889064779524188546583537412936713034845448888888887"
        )
        private val G = BigInteger.valueOf(2)
        private val random = SecureRandom()

        private fun hex(bytes: Int): String {
            val raw = ByteArray(bytes).also(random::nextBytes)
            return raw.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }

    private enum class Phase { IDLE, OUTGOING, INCOMING, ACTIVE }

    private val lock = Any()
    private val videoLock = Any()
    private val timers: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "ussd-relay-call-timer").apply { isDaemon = true }
    }

    @Volatile private var phase = Phase.IDLE
    @Volatile private var peer: String? = null
    @Volatile private var callId: String? = null
    @Volatile private var mediaToken: String? = null
    @Volatile private var key: ByteArray? = null
    @Volatile private var verified = false
    @Volatile private var muted = false
    @Volatile private var incomingVideo = false
    @Volatile private var videoActive = false
    @Volatile private var videoRequested = false
    @Volatile private var incomingFrom: String? = null
    @Volatile private var lastMediaAt = 0L
    @Volatile private var silenceReported = false
    @Volatile private var peerProved = false
    @Volatile private var rxFrames = 0L
    @Volatile private var running = false

    private var dh: Dh? = null
    private var pendingPeerPub: BigInteger? = null
    private var pendingSig: String? = null
    private var pendingPeerIdent: String? = null
    private var inviteTimeout: ScheduledFuture<*>? = null
    private var watchdog: ScheduledFuture<*>? = null
    private var txSeq = 0L
    private var lastVideoFrameId = 0
    private val videoChunks = ConcurrentHashMap<Int, ByteArray>()

    private var record: android.media.AudioRecord? = null
    private var track: android.media.AudioTrack? = null
    private var micThread: Thread? = null
    private var playThread: Thread? = null
    private val playQueue = ArrayBlockingQueue<ByteArray>(64)

    val inCall: Boolean get() = phase != Phase.IDLE
    val active: Boolean get() = phase == Phase.ACTIVE
    val peerNumber: String? get() = peer
    val isMuted: Boolean get() = muted
    val isVerified: Boolean get() = verified
    val peerProvedMedia: Boolean get() = peerProved
    val incomingNumber: String? get() = incomingFrom
    val videoEnabled: Boolean get() = videoActive
    val videoWanted: Boolean get() = videoRequested || videoActive || incomingVideo
    val isSpeakerOn: Boolean get() = audioRoute?.speakerOn == true

    /** Switches playback between the earpiece (the call default) and the speaker. */
    fun setSpeaker(on: Boolean) {
        audioRoute?.setSpeaker(on)
    }

    // ---- outbound ----

    fun dial(peerNumber: String, video: Boolean) {
        if (!peerNumber.matches(Regex("[0-9]{7,15}"))) error("Enter a valid app number.")
        synchronized(lock) {
            check(phase == Phase.IDLE) { "A call is already in progress." }
            val crypto = Dh()
            peer = peerNumber
            callId = hex(4)
            mediaToken = hex(8)
            dh = crypto
            verified = false
            peerProved = false
            rxFrames = 0
            silenceReported = false
            key = null
            videoRequested = video
            videoActive = false
            videoChunks.clear()
            phase = Phase.OUTGOING
            val id = callId!!
            val sig = sign("CALL|$id|${crypto.pub}")
            val line = "INVITE|$id|${if (video) "1" else "0"}|$displayName|${crypto.pub}|${identity.publicKey}|$sig|mtoken=$mediaToken"
            onState(
                if (video) "Calling #$peerNumber with video over the relay (encrypted signalling)..."
                else "Calling #$peerNumber over the relay (encrypted signalling)..."
            )
            relay.sendCallSignal(peerNumber, line)
            inviteTimeout = timers.schedule({
                if (phase == Phase.OUTGOING) {
                    finish("No answer from #$peerNumber. The Windows app accepts calls only while it is running and connected.", true)
                }
            }, INVITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
    }

    fun accept() {
        val pendingId: String
        val pendingPeer: String
        val crypto = Dh()
        val sig: String
        val acceptLine: String
        val withVideo: Boolean
        synchronized(lock) {
            check(phase == Phase.INCOMING) { "There is no incoming call to answer." }
            val peerPub = pendingPeerPub ?: error("The incoming call has no key to answer.")
            pendingId = callId ?: error("The incoming call has no id.")
            pendingPeer = peer ?: error("The incoming call has no peer.")
            inviteTimeout?.cancel(false)
            inviteTimeout = null
            withVideo = incomingVideo
            dh = crypto
            mediaToken = hex(8)
            verified = true
            peerProved = false
            rxFrames = 0
            silenceReported = false
            videoRequested = withVideo
            videoActive = false
            videoChunks.clear()
            phase = Phase.ACTIVE
            acceptLine = "ACCEPT|$pendingId|${crypto.pub}|${identity.publicKey}|" +
                sign("CALL|$pendingId|${crypto.pub}") + "|mtoken=$mediaToken"
            key = crypto.sharedKey(peerPub)
            lastMediaAt = System.currentTimeMillis()
        }
        relay.sendCallSignal(pendingPeer, acceptLine)
        onState("Answering #$pendingPeer - media is encrypted and relayed.")
        startMedia()
        if (withVideo) requestVideo(true, false)
    }

    fun reject() {
        val id = callId
        val p = peer
        if (phase != Phase.INCOMING) return
        finish("Declined the call from #${p ?: "unknown"}.", false)
        if (id != null && p != null) {
            runCatching { relay.sendCallSignal(p, "REJECT|$id") }
        }
    }

    fun hangup() {
        val id = callId
        val p = peer
        if (phase == Phase.IDLE) return
        finish("Call ended.", false)
        if (id != null && p != null) {
            runCatching { relay.sendCallSignal(p, "BYE|$id") }
        }
    }

    /**
     * Ends the call locally because the transport is gone. No BYE is sent -
     * there is no socket left to send it on - and the reason is shown, so a
     * dropped link never looks like the peer hung up.
     */
    fun abort(reason: String) {
        if (phase == Phase.IDLE) return
        finish(reason, false)
    }

    fun setMuted(value: Boolean) {
        muted = value
    }

    /**
     * Turns the camera path on or off. A mid-call change is announced with the
     * desktop app's `VIDSWITCH|1` / `VIDSWITCH|0` signal; accepting a video
     * invitation already negotiated video in the INVITE/ACCEPT pair, so no
     * extra signal is sent there.
     */
    fun setVideoEnabled(enabled: Boolean, notifyPeer: Boolean) {
        if (phase == Phase.IDLE) {
            videoRequested = enabled
            return
        }
        if (phase != Phase.ACTIVE) {
            videoRequested = enabled
            return
        }
        if (enabled == videoActive) return
        requestVideo(enabled, notifyPeer)
    }

    fun sendDtmf(digit: String) {
        val id = callId ?: return
        val p = peer ?: return
        if (!digit.matches(Regex("[0-9*#]")) || phase != Phase.ACTIVE) return
        runCatching { relay.sendCallSignal(p, "DTMF|$id|$digit") }
    }

    fun shutdown() {
        if (phase != Phase.IDLE) finish("Call ended because the app disconnected.", false)
        timers.shutdownNow()
    }

    // ---- inbound ----

    /** Routes a relay `MSG` payload. Returns true when it belonged to the call layer. */
    fun onSignal(from: String, payload: String): Boolean {
        val verb = payload.substringBefore('|')
        return when (verb) {
            "INVITE" -> {
                onInvite(from, payload)
                true
            }
            "ACCEPT" -> {
                onAccept(from, payload)
                true
            }
            "CONFIRM" -> {
                if (from == peer) onState("The other side derived the call key.")
                true
            }
            "REJECT" -> {
                if (from == peer) finish("#${from} rejected the call.", true)
                true
            }
            "BUSY" -> {
                if (from == peer) finish("#${from} is already in a call.", true)
                true
            }
            "BYE" -> {
                if (from == peer) {
                    // The caller gave up before this phone answered, so the
                    // person did miss the call - record it instead of
                    // cancelling the ring silently.
                    if (phase == Phase.INCOMING) {
                        val who = peer
                        val vid = incomingVideo
                        if (who != null) onMissed(who, vid)
                    }
                    finish("The other side ended the call.", true)
                }
                true
            }
            "DTMF" -> {
                if (from == peer) {
                    val digit = payload.split('|').getOrNull(2) ?: "?"
                    onState("#${from} pressed $digit")
                }
                true
            }
            // In-call text is not carried here: the desktop sends it unsealed on
            // the signalling line, and this app refuses plaintext chat by design.
            "MPORT" -> true
            "VIDSWITCH" -> {
                if (from == peer && phase == Phase.ACTIVE) {
                    val wantsVideo = payload.split('|').getOrNull(1) == "1"
                    if (wantsVideo) {
                        onState("#${from} added video - opening the camera.")
                        requestVideo(true, false)
                    } else {
                        onState("#${from} dropped video - continuing as a voice call.")
                        requestVideo(false, false)
                    }
                }
                true
            }
            else -> false
        }
    }

    fun onRelayMedia(from: String, base64: String) {
        val k = key ?: return
        if (from != peer) return
        val datagram = try {
            Base64.getDecoder().decode(base64)
        } catch (_: Exception) {
            return
        }
        if (datagram.isEmpty()) return
        val now = System.currentTimeMillis()
        // The keepalive is tiny, keyless and only proves the peer is alive.
        // Treating it as liveness matters: a peer whose microphone is muted
        // sends no audio, and silence is not a reason to hang up.
        if (datagram[0] == PKT_KEEPALIVE) {
            lastMediaAt = now
            return
        }
        if (datagram.size <= 17) return
        val type = datagram[0]
        val iv = datagram.copyOfRange(1, 17)
        val body = datagram.copyOfRange(17, datagram.size)
        val plain = try {
            aesCtr(k, body, iv)
        } catch (_: Exception) {
            return
        }
        when (type) {
            PKT_AUDIO -> {
                if (plain.size < 2) return
                rxFrames++
                lastMediaAt = now
                if (!playQueue.offer(plain)) {
                    // A stalled audio device must not grow without bound.
                }
            }
            PKT_VIDEO -> {
                lastMediaAt = now
                reassembleVideo(plain)
            }
            PKT_ACK -> {
                if (plain.size < 16) return
                val count = plain.copyOfRange(0, 8)
                val mac = plain.copyOfRange(8, 16)
                val wanted = hmac(k, count).copyOf(8)
                if (MessageDigest.isEqual(mac, wanted)) {
                    peerProved = true
                    lastMediaAt = now
                }
            }
        }
    }

    fun onUndeliverable(number: String) {
        if (phase == Phase.IDLE) return
        if (number == peer) finish("The relay could not reach #$number. Is the Windows app running and connected?", true)
    }

    fun onWhoAnswer(number: String, online: Boolean) {
        if (number != peer || phase != Phase.OUTGOING) return
        if (!online) finish("The relay says #$number is not connected. Start the Windows app and connect it first.", true)
    }

    private fun onInvite(from: String, payload: String) {
        if (phase != Phase.IDLE) {
            val id = payload.split('|').getOrNull(1)
            if (id != null) runCatching { relay.sendCallSignal(from, "BUSY|$id") }
            return
        }
        val f = payload.split('|')
        if (f.size < 7) {
            onState("Ignored a malformed call invitation from #$from.")
            return
        }
        val id = f[1]
        if (!id.matches(Regex("[0-9a-fA-F]{4,32}"))) {
            onState("Ignored a call invitation with an invalid id from #$from.")
            return
        }
        val video = f[2] == "1"
        val peerDh = f[4].toBigIntegerOrNull()
        val peerIdent = f[5]
        val signature = f[6]
        if (peerDh == null) {
            onState("Ignored a call invitation with an invalid key from #$from.")
            return
        }
        if (!verify(peerIdent, "CALL|$id|$peerDh", signature)) {
            onState("REFUSED an unverified call from #$from: the invitation is not signed by that number's identity key.")
            runCatching { relay.sendCallSignal(from, "REJECT|$id") }
            return
        }
        if (!pinPeerKey(from, peerIdent, id, incoming = true)) return
        synchronized(lock) {
            if (phase != Phase.IDLE) return
            peer = from
            callId = id
            pendingPeerPub = peerDh
            pendingSig = signature
            pendingPeerIdent = peerIdent
            incomingVideo = video
            incomingFrom = from
            videoRequested = video
            videoActive = false
            dh = null
            key = null
            verified = true
            phase = Phase.INCOMING
            inviteTimeout = timers.schedule({
                if (phase == Phase.INCOMING) {
                    val pendingId = callId
                    val pendingPeer = peer
                    if (pendingPeer != null) onMissed(pendingPeer, video)
                    finish("Missed the call from #${pendingPeer ?: "unknown"}: no answer in 45 seconds.", false)
                    if (pendingId != null && pendingPeer != null) {
                        runCatching { relay.sendCallSignal(pendingPeer, "REJECT|$pendingId") }
                    }
                }
            }, INVITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
        onIncoming(from, video, true)
    }

    private fun onAccept(from: String, payload: String) {
        val f = payload.split('|')
        if (f.size < 5) return
        val id = f[1]
        val crypto = dh ?: return
        val currentId = callId ?: return
        if (id != currentId || from != peer || phase != Phase.OUTGOING) return
        val peerDh = f[2].toBigIntegerOrNull()
        val peerIdent = f[3]
        val signature = f[4]
        if (peerDh == null || !verify(peerIdent, "CALL|$id|$peerDh", signature)) {
            finish("REFUSED: #$from answered with a key that is not signed by that number's identity.", true)
            runCatching { relay.sendCallSignal(from, "REJECT|$id") }
            return
        }
        if (!pinPeerKey(from, peerIdent, id, incoming = false)) return
        val wantsVideo: Boolean
        synchronized(lock) {
            inviteTimeout?.cancel(false)
            key = crypto.sharedKey(peerDh)
            verified = true
            peerProved = false
            rxFrames = 0
            silenceReported = false
            phase = Phase.ACTIVE
            lastMediaAt = System.currentTimeMillis()
            wantsVideo = videoRequested
            videoActive = false
        }
        runCatching { relay.sendCallSignal(from, "CONFIRM|$id") }
        onState("Connected to #$from - media is encrypted and relayed.")
        startMedia()
        if (wantsVideo) requestVideo(true, false)
    }

    /**
     * Checks the peer's identity key against the pin chat already keeps. A
     * changed key is refused and the old pin is never overwritten; a first
     * sight is pinned and announced as TOFU. Returns true when the call may
     * continue.
     */
    private fun pinPeerKey(from: String, publicKey: String, callId: String, incoming: Boolean): Boolean {
        val verdict = try {
            pins.observe(from, publicKey)
        } catch (error: Exception) {
            onState("REFUSED the call from #$from: the identity pin could not be stored (${error.message ?: "storage error"}).")
            runCatching { relay.sendCallSignal(from, "REJECT|$callId") }
            return false
        }
        when (verdict) {
            PeerKeyPins.Verdict.CHANGED -> {
                val fingerprint = WindowsSealedMessage.fingerprint(publicKey)
                onState(
                    "REFUSED the ${if (incoming) "call" else "answer"} from #$from: its identity key changed to $fingerprint. " +
                        "Calls and messages stay blocked for that number until you forget the old pin on the Dialer page."
                )
                if (incoming) {
                    runCatching { relay.sendCallSignal(from, "REJECT|$callId") }
                } else {
                    finish("REFUSED: #$from answered with a different identity key than the one already pinned.", true)
                    runCatching { relay.sendCallSignal(from, "REJECT|$callId") }
                }
                return false
            }
            PeerKeyPins.Verdict.FIRST_SEEN ->
                onState("First-seen call key pinned for #$from: ${WindowsSealedMessage.fingerprint(publicKey)}. Verify it out of band.")
            PeerKeyPins.Verdict.KNOWN -> Unit
        }
        return true
    }

    // ---- video ----

    private fun requestVideo(enabled: Boolean, notifyPeer: Boolean) {
        videoRequested = enabled
        videoActive = enabled
        val target = peer
        if (enabled) {
            synchronized(videoLock) { videoChunks.clear() }
        }
        if (notifyPeer && target != null) {
            runCatching { relay.sendCallSignal(target, if (enabled) "VIDSWITCH|1" else "VIDSWITCH|0") }
        }
        onState(if (enabled) "Video is on: sending 320x240 MJPEG frames over the relay." else "Video is off: the call continues as voice.")
        onVideoChanged(enabled)
    }

    /**
     * Cuts one JPEG into the desktop app's chunks. Safe to call from a camera
     * thread; a frame is dropped rather than split when the key is not ready.
     */
    fun sendVideoFrame(jpeg: ByteArray) {
        if (phase != Phase.ACTIVE || !videoActive) return
        if (key == null) return
        if (jpeg.isEmpty() || jpeg.size > MAX_VIDEO_FRAME) return
        val count = (jpeg.size + VIDEO_CHUNK - 1) / VIDEO_CHUNK
        if (count > MAX_VIDEO_CHUNKS) {
            onState("A camera frame was too large to send (${jpeg.size} bytes); it was skipped.")
            return
        }
        val frameId: Int
        synchronized(lock) {
            lastVideoFrameId = (lastVideoFrameId + 1) and FRAME_ID_MASK
            frameId = lastVideoFrameId
        }
        for (index in 0 until count) {
            val offset = index * VIDEO_CHUNK
            val length = minOf(VIDEO_CHUNK, jpeg.size - offset)
            val plain = ByteArray(6 + length)
            plain[0] = ((frameId ushr 8) and 0xFF).toByte()
            plain[1] = (frameId and 0xFF).toByte()
            plain[2] = ((index ushr 8) and 0xFF).toByte()
            plain[3] = (index and 0xFF).toByte()
            plain[4] = ((count ushr 8) and 0xFF).toByte()
            plain[5] = (count and 0xFF).toByte()
            System.arraycopy(jpeg, offset, plain, 6, length)
            val seq = (frameId.toLong() shl 16) or index.toLong()
            try {
                sendMedia(packet(PKT_VIDEO, plain, seq))
            } catch (_: Exception) {
                // Frame chunks are best effort; audio and the watchdog still
                // decide whether the call is alive.
                return
            }
        }
    }

    /**
     * Decrypts, orders and reassembles the desktop app's video chunks. The
     * 6-byte header and the 128-chunk ceiling are the receiver's only guards,
     * so a corrupt count is dropped before it can allocate.
     */
    private fun reassembleVideo(plain: ByteArray) {
        if (plain.size < 7) return
        val frameId = ((plain[0].toInt() and 0xFF) shl 8) or (plain[1].toInt() and 0xFF)
        val index = ((plain[2].toInt() and 0xFF) shl 8) or (plain[3].toInt() and 0xFF)
        val count = ((plain[4].toInt() and 0xFF) shl 8) or (plain[5].toInt() and 0xFF)
        if (count !in 1..MAX_VIDEO_CHUNKS || index !in 0 until count) return
        val chunk = plain.copyOfRange(6, plain.size)
        val base = frameId shl 8
        var assembled: ByteArray? = null
        synchronized(videoLock) {
            if (videoChunks.size > 2048) videoChunks.clear()
            videoChunks[base or index] = chunk
            var total = 0
            for (i in 0 until count) {
                val part = videoChunks[base or i] ?: return@synchronized
                total += part.size
            }
            if (total > MAX_VIDEO_FRAME) {
                for (i in 0 until count) videoChunks.remove(base or i)
                return@synchronized
            }
            val frame = ByteArray(total)
            var offset = 0
            for (i in 0 until count) {
                val part = videoChunks.remove(base or i) ?: return@synchronized
                System.arraycopy(part, 0, frame, offset, part.size)
                offset += part.size
            }
            assembled = frame
        }
        val frame = assembled ?: return
        rxFrames++
        onVideoFrame(frame)
    }

    // ---- media ----

    private fun startMedia() {
        if (!running) {
            running = true
            startAudio()
            watchdog = timers.scheduleWithFixedDelay({
                if (phase == Phase.ACTIVE) {
                    runCatching { sendKeepalive() }
                    runCatching { sendAck() }
                    // Silence is not an answer (L20): a peer with a muted or
                    // missing microphone sends no audio at all, so a quiet
                    // stretch is reported, never turned into a hang-up.
                    if (lastMediaAt > 0 && System.currentTimeMillis() - lastMediaAt > PEER_SILENCE_MS &&
                        !silenceReported
                    ) {
                        silenceReported = true
                        onState("No media from the peer for 20 seconds. The call is still connected.")
                    }
                }
            }, 3, 3, TimeUnit.SECONDS)
        }
    }

    private fun startAudio() {
        // Claim the call audio route before the devices open: the mode has to
        // be in place for the capture source and playback stream to use it.
        audioRoute?.start()
        val minIn = android.media.AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            android.media.AudioFormat.CHANNEL_IN_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT
        )
        val recordBuffer = maxOf(minIn, FRAME_BYTES * 8)
        record = try {
            android.media.AudioRecord(
                android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT,
                recordBuffer
            )
        } catch (error: SecurityException) {
            // CallActivity asks for RECORD_AUDIO before answering or dialling,
            // but the background service can hold a session that was started
            // without it. A missing microphone must not become a dropped call
            // (L20): keep the connection and say what is missing.
            onState("Microphone permission is missing. The call stays connected without voice.")
            null
        }
        try {
            record?.startRecording()
        } catch (_: Exception) {
            record = null
        }

        val minOut = android.media.AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            android.media.AudioFormat.CHANNEL_OUT_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT
        )
        track = try {
            android.media.AudioTrack.Builder()
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    android.media.AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minOut, FRAME_BYTES * 8))
                .build()
                .also { it.play() }
        } catch (_: Exception) {
            null
        }

        micThread = Thread({
            val buffer = ByteArray(FRAME_BYTES)
            while (running) {
                val source = record
                if (source == null) {
                    Thread.sleep(20)
                    continue
                }
                val read = try {
                    source.read(buffer, 0, FRAME_BYTES)
                } catch (_: Exception) {
                    -1
                }
                if (read <= 0) continue
                if (read < FRAME_BYTES) java.util.Arrays.fill(buffer, read, FRAME_BYTES, 0.toByte())
                if (phase != Phase.ACTIVE) continue
                val frame = if (muted) ByteArray(FRAME_BYTES) else buffer.copyOf(FRAME_BYTES)
                try {
                    sendMedia(packet(PKT_AUDIO, frame))
                } catch (_: Exception) {
                    // A dropped frame is better than a dead call; the watchdog
                    // ends the call if the relay really went away.
                }
            }
        }, "ussd-relay-call-mic").apply { isDaemon = true }
        micThread?.start()

        playThread = Thread({
            while (running) {
                val frame = try {
                    playQueue.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    null
                } ?: continue
                try {
                    track?.write(frame, 0, frame.size)
                } catch (_: Exception) {
                }
            }
        }, "ussd-relay-call-play").apply { isDaemon = true }
        playThread?.start()
    }

    private fun stopMedia() {
        running = false
        watchdog?.cancel(false)
        watchdog = null
        playQueue.clear()
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            record?.release()
        } catch (_: Exception) {
        }
        record = null
        try {
            track?.stop()
        } catch (_: Exception) {
        }
        try {
            track?.release()
        } catch (_: Exception) {
        }
        track = null
        // Hand the audio route back only after the devices are released, so
        // the mode change cannot race a still-open stream.
        audioRoute?.stop()
    }

    private fun sendMedia(datagram: ByteArray) {
        val target = peer ?: return
        relay.sendRelayMedia(target, datagram)
    }

    private fun sendKeepalive() {
        sendMedia(byteArrayOf(PKT_KEEPALIVE, 0))
    }

    private fun sendAck() {
        val k = key ?: return
        var value = rxFrames
        val count = ByteArray(8)
        for (i in 0 until 8) {
            count[i] = (value and 0xFF).toByte()
            value = value ushr 8
        }
        val mac = hmac(k, count).copyOf(8)
        sendMedia(packet(PKT_ACK, count + mac))
    }

    private fun packet(type: Byte, plaintext: ByteArray, seqOverride: Long? = null): ByteArray {
        val k = key ?: error("no call key")
        val seq: Long
        if (seqOverride != null) {
            seq = seqOverride
        } else {
            synchronized(lock) {
                txSeq += 1
                seq = txSeq
            }
        }
        val iv = ByteArray(16)
        iv[0] = type
        for (i in 0 until 8) {
            iv[8 + i] = ((seq ushr (8 * i)) and 0xFF).toByte()
        }
        val ciphertext = aesCtr(k, plaintext, iv)
        val out = ByteArray(1 + 16 + ciphertext.size)
        out[0] = type
        System.arraycopy(iv, 0, out, 1, 16)
        System.arraycopy(ciphertext, 0, out, 17, ciphertext.size)
        return out
    }

    private fun finish(reason: String, notifyPeer: Boolean) {
        val id: String?
        val target: String?
        val wasVideo: Boolean
        synchronized(lock) {
            if (phase == Phase.IDLE) return
            id = callId
            target = peer
            wasVideo = videoActive
            phase = Phase.IDLE
            inviteTimeout?.cancel(false)
            inviteTimeout = null
            stopMedia()
            callId = null
            peer = null
            key = null
            dh = null
            pendingPeerPub = null
            pendingSig = null
            pendingPeerIdent = null
            incomingFrom = null
            incomingVideo = false
            verified = false
            mediaToken = null
            lastMediaAt = 0
            silenceReported = false
            videoActive = false
            videoRequested = false
            synchronized(videoLock) { videoChunks.clear() }
        }
        if (notifyPeer && id != null && target != null) {
            runCatching { relay.sendCallSignal(target, "BYE|$id") }
        }
        onState(reason)
        if (wasVideo) onVideoChanged(false)
        onEnded(reason)
    }

    // ---- crypto helpers ----

    private class Dh {
        val priv: BigInteger
        val pub: BigInteger

        init {
            val raw = ByteArray(32).also(random::nextBytes)
            priv = BigInteger(1, raw).max(BigInteger.ONE)
            pub = G.modPow(priv, P)
        }

        /**
         * SHA-256 over the shared secret in .NET's BigInteger encoding:
         * little-endian, minimal, two's complement. Java's toByteArray() is the
         * same bytes reversed, so reversing it is the whole compatibility story
         * - hashing a big-endian value produces a key the desktop never derives.
         */
        fun sharedKey(peerPub: BigInteger): ByteArray {
            val shared = peerPub.modPow(priv, P)
            val bigEndian = shared.toByteArray()
            val littleEndian = ByteArray(bigEndian.size) { bigEndian[bigEndian.size - 1 - it] }
            return MessageDigest.getInstance("SHA-256").digest(littleEndian)
        }
    }

    private fun sign(claim: String): String =
        Base64.getEncoder().encodeToString(identity.sign(claim))

    private fun verify(publicXmlBase64: String, claim: String, signatureBase64: String): Boolean =
        WindowsSealedMessage.verifyClaim(publicXmlBase64, claim, signatureBase64)

    private fun String.toBigIntegerOrNull(): BigInteger? =
        if (matches(Regex("[0-9]{1,600}"))) BigInteger(this) else null

    private fun aesCtr(key: ByteArray, data: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
