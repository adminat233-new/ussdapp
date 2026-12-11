package com.ussdapp.mobile

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.SurfaceViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import io.livekit.android.room.track.DataPublishReliability
import com.ussdapp.relay.RelayHub
import com.ussdapp.relay.RelayVideoCamera
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CallActivity : Activity(), RelayHub.Listener {
    private val requestMediaPermissions = 61
    private val requestChooseFile = 62
    private val requestSaveFile = 63
    private val maxFileBytes = 50L * 1024L * 1024L
    private val chunkBytes = 6 * 1024
    private val dataTopic = "ussd.e2e.v1"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var ui: UiTheme
    private var relayMode = false
    private var relayEnded = false
    private var relayStartedAt = 0L
    private var relayWantsVideo = false
    private lateinit var relayStatus: TextView
    private lateinit var relayMedia: TextView
    private lateinit var relayMute: Button
    private lateinit var relaySpeaker: Button
    private lateinit var relayVideoToggle: Button
    private lateinit var relayHangup: Button
    private lateinit var relayStage: FrameLayout
    private lateinit var relayStageCenter: LinearLayout
    private lateinit var relayRemoteVideo: ImageView
    private lateinit var relayLocalVideo: ImageView
    private lateinit var relayStageHint: TextView
    private var relayCamera: RelayVideoCamera? = null
    private val videoDecoder = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ussd-relay-video-ui").apply { isDaemon = true }
    }
    @Volatile private var decodingRemote = false
    @Volatile private var decodingLocal = false
    private var lastRemoteDecodeAt = 0L
    private var lastLocalPreviewAt = 0L
    private var remoteFrames = 0L
    private val relayTicker = android.os.Handler(Looper.getMainLooper())
    private val relayTick = object : Runnable {
        override fun run() {
            if (!relayMode || relayEnded || isFinishing) return
            val engine = RelayHub.engine ?: return
            if (relayStartedAt == 0L && engine.active) relayStartedAt = System.currentTimeMillis()
            val seconds = if (relayStartedAt == 0L) 0 else (System.currentTimeMillis() - relayStartedAt) / 1000
            val route = if (engine.active) {
                val proof = if (engine.peerProvedMedia) "peer confirmed the media" else "waiting for the peer's receipt"
                val video = when {
                    engine.videoEnabled && remoteFrames > 0 -> "  ·  video ${remoteFrames} frames in"
                    engine.videoEnabled -> "  ·  video on, no frame received yet"
                    else -> ""
                }
                "Media: AES-CTR encrypted, carried by the relay - $proof$video"
            } else {
                "Media: not flowing yet"
            }
            relayMedia.text = route + if (engine.active) "  ·  ${seconds}s" else ""
            if (engine.active && engine.videoWanted != relayWantsVideo) applyRelayVideo(engine.videoWanted)
            if (::relayVideoToggle.isInitialized) relayVideoToggle.isEnabled = engine.active
            if (::relaySpeaker.isInitialized) {
                relaySpeaker.isEnabled = engine.active
                // Keep the label describing the route actually in use, even
                // if the system moved it (a headset plugging in, say).
                if (engine.active) relaySpeaker.text = if (engine.isSpeakerOn) "Earpiece" else "Speaker"
            }
            relayTicker.postDelayed(this, 1000)
        }
    }

    private lateinit var apiInput: EditText
    private lateinit var nameInput: EditText
    private lateinit var inviteInput: EditText
    private lateinit var callStatus: TextView
    private lateinit var inviteView: TextView
    private lateinit var tiles: GridLayout
    private lateinit var chatLog: TextView
    private lateinit var chatInput: EditText
    private lateinit var cameraButton: Button
    private lateinit var microphoneButton: Button
    private lateinit var transferButton: Button
    private lateinit var saveIncomingButton: Button
    private var room: Room? = null
    private var eventJob: kotlinx.coroutines.Job? = null
    private var pendingAction: (() -> Unit)? = null
    private var cameraEnabled = false
    private var microphoneEnabled = true
    private var callKey: ByteArray? = null
    private var invitationCode = ""
    private val participants = LinkedHashMap<String, String>()
    private val remoteVideos = LinkedHashMap<String, Pair<String, VideoTrack>>()
    private val tileRenderers = LinkedHashMap<String, Pair<SurfaceViewRenderer, VideoTrack>>()
    private var activeIncomingFile: File? = null
    private var activeIncomingId: String? = null
    private var activeIncomingSize = 0L
    private var activeIncomingBytes = 0L
    private var completedIncomingFile: File? = null
    private var completedIncomingName = ""

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = UiTheme(this)
        val relayDial = intent.getStringExtra("relay_dial")
        val relayAccept = intent.getBooleanExtra("relay_accept", false)
        if (relayDial != null || relayAccept) {
            relayWantsVideo = intent.getBooleanExtra("relay_video", false)
            getSystemService(android.app.NotificationManager::class.java)?.cancel(RelayService.CALL_ID)
            showRelayCall(relayDial, relayAccept, relayWantsVideo)
            return
        }
        val preferences = getSharedPreferences("assistant", MODE_PRIVATE)
        window.statusBarColor = ui.bg
        window.navigationBarColor = ui.bg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(28))
            setBackgroundColor(ui.bg)
        }
        root.addView(TextView(this).apply {
            text = "Calls and video"
            ui.pageTitle(this)
        })
        root.addView(TextView(this).apply {
            text = "Create or join an invitation. Voice stays connected when video is toggled. Calls support up to eight people. Audio/video are encrypted in transit but are not app-level end-to-end encrypted yet; chat and files use the invitation key."
            ui.body(this)
            setPadding(0, dp(6), 0, dp(18))
        })
        val setupPanel = sectionCard("Start or join a call")
        root.addView(setupPanel)
        apiInput = EditText(this).apply {
            hint = "Call service URL (https://api.your-domain)"
            isSingleLine = true
            setText(preferences.getString("call_api_url", ""))
        }
        setupPanel.addView(apiInput)
        nameInput = EditText(this).apply {
            hint = "Your display name"
            isSingleLine = true
            setText(preferences.getString("call_display_name", android.os.Build.MODEL ?: "Android"))
        }
        setupPanel.addView(nameInput)
        val createActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        createActions.addView(Button(this).apply {
            text = "Start voice call"
            isAllCaps = false
            primaryAction()
            setOnClickListener { requestMicrophone { createRoomAndJoin(false) } }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        createActions.addView(Button(this).apply {
            text = "Start video call"
            isAllCaps = false
            primaryAction()
            setOnClickListener { requestCameraAndMicrophone { createRoomAndJoin(true) } }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        setupPanel.addView(createActions)
        inviteView = TextView(this).apply {
            text = "Your invitation code appears here after creating a call."
            setTextIsSelectable(true)
            setPadding(0, 8, 0, 8)
        }
        setupPanel.addView(inviteView)
        setupPanel.addView(Button(this).apply {
            text = "Share invitation"
            isAllCaps = false
            setOnClickListener { shareInvitation() }
        })
        inviteInput = EditText(this).apply {
            hint = "Paste invitation code from a friend"
            isSingleLine = true
        }
        setupPanel.addView(inviteInput)
        setupPanel.addView(Button(this).apply {
            text = "Join call"
            isAllCaps = false
            primaryAction()
            setOnClickListener { requestMicrophone { joinInvitation(inviteInput.text.toString(), false) } }
        })
        val callPanel = sectionCard("In-call workspace")
        root.addView(callPanel)
        callStatus = TextView(this).apply {
            text = "Not in a call."
            setPadding(0, dp(8), 0, dp(8))
        }
        callPanel.addView(callStatus)

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        microphoneButton = Button(this).apply {
            text = "Mute microphone"
            isAllCaps = false
            isEnabled = false
            setOnClickListener { toggleMicrophone() }
        }
        cameraButton = Button(this).apply {
            text = "Turn video on"
            isAllCaps = false
            isEnabled = false
            setOnClickListener { toggleCamera() }
        }
        controls.addView(microphoneButton, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(cameraButton, LinearLayout.LayoutParams(0, -2, 1f))
        callPanel.addView(controls)

        tiles = GridLayout(this).apply {
            columnCount = 1
            useDefaultMargins = true
        }
        callPanel.addView(tiles)
        chatLog = TextView(this).apply {
            text = "In-call chat is end-to-end encrypted with the invitation's private key."
            setTextIsSelectable(true)
            setPadding(0, 8, 0, 8)
        }
        callPanel.addView(chatLog)
        chatInput = EditText(this).apply {
            hint = "Message people in this call"
        }
        callPanel.addView(chatInput)
        val chatActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chatActions.addView(Button(this).apply {
            text = "Send encrypted chat"
            isAllCaps = false
            primaryAction()
            setOnClickListener { sendChat() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        transferButton = Button(this).apply {
            text = "Send encrypted file"
            isEnabled = false
            setOnClickListener {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    },
                    requestChooseFile
                )
            }
        }
        chatActions.addView(transferButton, LinearLayout.LayoutParams(0, -2, 1f))
        callPanel.addView(chatActions)
        saveIncomingButton = Button(this).apply {
            text = "Save received file"
            setOnClickListener { chooseIncomingFileDestination() }
            visibility = View.GONE
        }
        callPanel.addView(saveIncomingButton)
        callPanel.addView(Button(this).apply {
            text = "Leave call"
            isAllCaps = false
            setOnClickListener { leaveCall() }
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(ui.bg)
            addView(root)
        })
        rebuildTiles()
    }

    private fun sectionCard(title: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(16))
        background = ui.card(20)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(14)
        }
        addView(TextView(this@CallActivity).apply {
            text = title
            ui.sectionTitle(this)
            setPadding(0, 0, 0, dp(10))
        })
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    /**
     * The 700 app-number call: the same signalling and media the Windows app
     * uses, carried inside the relay's TCP session because a phone cannot
     * expect inbound UDP through a carrier NAT.
     */
    private fun showRelayCall(dial: String?, accept: Boolean, video: Boolean) {
        relayMode = true
        relayWantsVideo = video
        RelayHub.addListener(this)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = ui.callBg
        window.navigationBarColor = ui.callBg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
            setBackgroundColor(ui.callBg)
        }

        // Top strip: a seal chip on the left and the product mark on the right.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(TextView(this).apply {
            text = "\u25C8  Encrypted"
            textSize = 12f
            setTextColor(ui.callText)
            setTypeface(ui.medium)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ui.rounded(ui.callOverlay, 999)
        })
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addView(TextView(this).apply {
            text = "USSD MANAGER"
            textSize = 11f
            letterSpacing = 0.08f
            setTextColor(ui.callAccent)
            setTypeface(ui.medium)
        })
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        relayStatus = TextView(this).apply {
            text = if (accept) "Answering the invitation..." else "Calling #$dial..."
            textSize = 22f
            setTextColor(ui.callText)
            setTypeface(ui.bold)
            setPadding(0, dp(18), 0, dp(4))
        }
        root.addView(relayStatus)
        relayMedia = TextView(this).apply {
            text = "Media: not flowing yet"
            textSize = 12f
            setTextColor(ui.callMuted)
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(relayMedia)

        val peerDigits = (RelayHub.engine?.peerNumber ?: dial ?: "").filter { it.isDigit() }
        val initials = peerDigits.takeLast(2).ifBlank { "70" }

        relayStage = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BL_TR,
                intArrayOf(ui.callSurface, ui.callBg)
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), ui.callBorder)
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(20) }
        }
        relayRemoteVideo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "The other side's camera"
        }
        relayStage.addView(relayRemoteVideo, FrameLayout.LayoutParams(-1, -1))

        relayStageCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        relayStageCenter.addView(TextView(this).apply {
            text = initials
            textSize = 30f
            setTextColor(ui.callText)
            setTypeface(ui.bold)
            gravity = Gravity.CENTER
            background = ui.circle(ui.callOverlay)
        }, LinearLayout.LayoutParams(dp(92), dp(92)))
        relayStageCenter.addView(TextView(this).apply {
            text = "Secure relay call"
            textSize = 17f
            setTextColor(ui.callText)
            setTypeface(ui.medium)
            setPadding(0, dp(14), 0, dp(4))
        })
        relayStageHint = TextView(this).apply {
            text = if (video) "Waiting for the camera picture..." else "Voice call · camera off"
            textSize = 12f
            setTextColor(ui.callMuted)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
        }
        relayStageCenter.addView(relayStageHint)
        relayStage.addView(relayStageCenter, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        relayLocalVideo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "This phone's camera preview"
            background = ui.rounded(ui.callBg, 12)
            clipToOutline = true
        }
        relayStage.addView(relayLocalVideo, FrameLayout.LayoutParams(dp(96), dp(72), Gravity.END or Gravity.BOTTOM).apply {
            setMargins(0, 0, dp(12), dp(12))
        })
        root.addView(relayStage)

        fun callControl(label: String, description: String): Button = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11f
            typeface = ui.medium
            setTextColor(ui.callText)
            background = ui.callCircle()
            stateListAnimator = null
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            gravity = Gravity.CENTER
            contentDescription = description
        }

        relayMute = callControl("Mute", "Mute or unmute the microphone").apply {
            setOnClickListener {
                val active = RelayHub.engine ?: return@setOnClickListener
                active.setMuted(!active.isMuted)
                text = if (active.isMuted) "Unmute" else "Mute"
            }
        }
        relaySpeaker = callControl("Speaker", "Play the call through the phone's speaker instead of the earpiece").apply {
            isEnabled = false
            setOnClickListener {
                val engine = RelayHub.engine ?: return@setOnClickListener
                if (!engine.active) return@setOnClickListener
                val on = !engine.isSpeakerOn
                engine.setSpeaker(on)
                text = if (on) "Earpiece" else "Speaker"
            }
        }
        relayVideoToggle = callControl(if (video) "Video on" else "Video off", "Turn this phone's camera on or off during the call").apply {
            isEnabled = false
            setOnClickListener {
                val engine = RelayHub.engine ?: return@setOnClickListener
                if (!engine.active) return@setOnClickListener
                if (engine.videoEnabled) {
                    engine.setVideoEnabled(false, true)
                } else {
                    requestCameraAndMicrophone { engine.setVideoEnabled(true, true) }
                }
            }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dialSize = dp(68)
        controls.addView(relayMute, LinearLayout.LayoutParams(dialSize, dialSize).apply { rightMargin = dp(20) })
        controls.addView(relaySpeaker, LinearLayout.LayoutParams(dialSize, dialSize).apply { rightMargin = dp(20) })
        controls.addView(relayVideoToggle, LinearLayout.LayoutParams(dialSize, dialSize))
        root.addView(controls, LinearLayout.LayoutParams(-1, -2))

        relayHangup = Button(this).apply {
            text = "End call"
            isAllCaps = false
            textSize = 15f
            typeface = ui.medium
            setTextColor(ui.callText)
            background = ui.callPill(ui.callDanger, 16)
            stateListAnimator = null
            contentDescription = "End the call"
            setOnClickListener {
                RelayHub.engine?.hangup()
                finish()
            }
        }
        root.addView(relayHangup, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(14) })

        root.addView(TextView(this).apply {
            text = "AES-CTR over the relay's RM lines · 16 kHz audio · 320x240 video · no direct UDP path"
            textSize = 11f
            setTextColor(ui.callMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        })

        setContentView(root)

        val engine = RelayHub.engine
        if (engine == null) {
            relayStatus.text = "This phone is not connected to the relay. Go back, open SMS, enter the relay address and tap Connect."
            return
        }
        if (accept) {
            if (engine.inCall) {
                relayStatus.text = "Connected to ${engine.peerNumber ?: "the caller"}."
                if (engine.videoEnabled) applyRelayVideo(true)
            } else if (video) {
                requestCameraAndMicrophone { engine.accept() }
            } else {
                requestMicrophone { engine.accept() }
            }
        } else if (dial != null) {
            if (engine.inCall) {
                relayStatus.text = "Call to #$dial is already in progress."
            } else if (video) {
                requestCameraAndMicrophone {
                    try {
                        engine.dial(dial, true)
                    } catch (error: Exception) {
                        relayStatus.text = error.message ?: "The call could not be placed."
                    }
                }
            } else {
                requestMicrophone {
                    try {
                        engine.dial(dial, false)
                    } catch (error: Exception) {
                        relayStatus.text = error.message ?: "The call could not be placed."
                    }
                }
            }
        }
        if (engine.videoEnabled) applyRelayVideo(true)
        relayTicker.post(relayTick)
    }

    override fun onCallState(state: String) {
        if (!relayMode) return
        if (::relayStatus.isInitialized) relayStatus.text = state
    }

    override fun onCallEnded(reason: String) {
        if (!relayMode) return
        relayEnded = true
        stopRelayCamera()
        if (::relayStatus.isInitialized) relayStatus.text = reason
        if (::relayMedia.isInitialized) relayMedia.text = "Media stopped."
        if (::relayHangup.isInitialized) relayHangup.isEnabled = false
        if (::relayMute.isInitialized) relayMute.isEnabled = false
        if (::relaySpeaker.isInitialized) relaySpeaker.isEnabled = false
        if (::relayVideoToggle.isInitialized) relayVideoToggle.isEnabled = false
        if (::relayStageHint.isInitialized) relayStageHint.text = "Call ended"
        relayTicker.postDelayed({ if (!isFinishing) finish() }, 2500)
    }

    // ---- relay video ----

    override fun onVideoChanged(enabled: Boolean) {
        if (!relayMode) return
        applyRelayVideo(enabled)
    }

    override fun onVideoFrame(jpeg: ByteArray) {
        if (!relayMode || relayEnded) return
        val now = SystemClock.elapsedRealtime()
        if (decodingRemote || now - lastRemoteDecodeAt < 60) return
        lastRemoteDecodeAt = now
        decodingRemote = true
        videoDecoder.execute {
            val bitmap = try {
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                decodingRemote = false
                if (bitmap == null || !relayMode || relayEnded) return@runOnUiThread
                relayRemoteVideo.setImageBitmap(bitmap)
                relayStageHint.visibility = View.GONE
                if (::relayStageCenter.isInitialized) relayStageCenter.visibility = View.GONE
                remoteFrames++
            }
        }
    }

    private fun applyRelayVideo(enabled: Boolean) {
        relayWantsVideo = enabled
        if (!::relayStage.isInitialized) return
        // The stage is always on screen; video fills it and the centre label is
        // hidden once a remote frame arrives.
        relayStage.visibility = View.VISIBLE
        if (::relayVideoToggle.isInitialized) {
            relayVideoToggle.text = if (enabled) "Video on" else "Video off"
        }
        if (enabled) {
            if (remoteFrames == 0L && ::relayStageCenter.isInitialized) {
                relayStageCenter.visibility = View.VISIBLE
            }
            startRelayCamera()
        } else {
            stopRelayCamera()
            relayRemoteVideo.setImageDrawable(null)
            if (::relayStageHint.isInitialized) {
                relayStageHint.visibility = View.VISIBLE
                relayStageHint.text = "Voice call · camera off"
            }
            if (::relayStageCenter.isInitialized) relayStageCenter.visibility = View.VISIBLE
            if (::relayLocalVideo.isInitialized) relayLocalVideo.visibility = View.GONE
        }
    }

    private fun startRelayCamera() {
        if (relayCamera != null) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            relayStageHint.visibility = View.VISIBLE
            relayStageHint.text = "Camera permission is needed to send video. The call continues with voice."
            return
        }
        val camera = RelayVideoCamera(this) { jpeg ->
            RelayHub.engine?.sendVideoFrame(jpeg)
            val now = SystemClock.elapsedRealtime()
            if (now - lastLocalPreviewAt >= 500 && !decodingLocal) {
                lastLocalPreviewAt = now
                decodingLocal = true
                videoDecoder.execute {
                    val bitmap = try {
                        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    } catch (_: Throwable) {
                        null
                    }
                    runOnUiThread {
                        decodingLocal = false
                        if (bitmap != null && relayMode && !relayEnded) {
                            relayLocalVideo.setImageBitmap(bitmap)
                            relayLocalVideo.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
        relayCamera = camera
        relayStageHint.visibility = View.VISIBLE
        relayStageHint.text = "Opening the camera..."
        if (!camera.start()) {
            relayCamera = null
            val why = camera.failure ?: "the camera could not be opened"
            relayStageHint.text = "Camera unavailable: $why. The call continues with voice."
            RelayHub.engine?.setVideoEnabled(false, true)
        } else {
            relayStageHint.text = "Sending this phone's camera over the relay..."
        }
    }

    private fun stopRelayCamera() {
        relayCamera?.stop()
        relayCamera = null
        if (::relayLocalVideo.isInitialized) {
            relayLocalVideo.setImageBitmap(null)
            relayLocalVideo.visibility = View.GONE
        }
    }

    @Deprecated("Back should end the call, not leave it running invisibly")
    override fun onBackPressed() {
        if (relayMode) {
            RelayHub.engine?.hangup()
            finish()
            return
        }
        super.onBackPressed()
    }

    private fun Button.primaryAction() {
        ui.primary(this)
    }

    private fun requestMicrophone(continuation: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            continuation()
        } else {
            pendingAction = continuation
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestMediaPermissions)
        }
    }

    private fun requestCameraAndMicrophone(continuation: () -> Unit) {
        val missing = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) continuation()
        else {
            pendingAction = continuation
            requestPermissions(missing.toTypedArray(), requestMediaPermissions)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != requestMediaPermissions) return
        val action = pendingAction
        pendingAction = null
        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (relayMode) {
            if (micGranted) {
                // A denied camera is not a reason to drop the call: the engine
                // answers, the camera start reports why, and VIDEO is turned off
                // with a VIDSWITCH|0 so the other side stops expecting frames.
                try {
                    action?.invoke()
                } catch (error: Exception) {
                    val why = error.message ?: "The call could not continue."
                    if (::relayStatus.isInitialized) relayStatus.text = why
                }
            } else {
                val why = "Microphone permission was denied, so no call media was started."
                if (::relayStatus.isInitialized) relayStatus.text = why
                RelayHub.engine?.reject()
                finish()
            }
            return
        }
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            try {
                action?.invoke()
            } catch (error: Exception) {
                setStatus(error.message ?: "The call could not continue.")
            }
        } else {
            setStatus("Microphone permission was denied, so no call media was started.")
        }
    }

    private fun createRoomAndJoin(withVideo: Boolean) {
        val api = validatedApiUrl() ?: return
        val displayName = validatedDisplayName() ?: return
        persistSettings(api, displayName)
        setStatus("Creating a private invitation…")
        scope.launch {
            try {
                val created = postJson(api, "/api/rooms", JSONObject())
                invitationCode = created.getString("invitationCode")
                val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
                callKey = key
                val invite = invitationCode + ":" + encodeBase64Url(key)
                inviteView.text = "Private call invitation (share this whole code):\n$invite"
                joinWithCode(api, displayName, invitationCode, withVideo)
            } catch (error: Exception) {
                setStatus("Could not create call: ${error.message ?: "service unavailable"}")
            }
        }
    }

    private fun joinInvitation(raw: String, withVideo: Boolean) {
        val api = validatedApiUrl() ?: return
        val displayName = validatedDisplayName() ?: return
        val parts = raw.trim().split(':')
        if (parts.size != 2 || !parts[0].matches(Regex("[a-f0-9]{48}"))) {
            setStatus("Invitation format is invalid. Ask the caller to share the complete private invitation code.")
            return
        }
        val key = decodeBase64Url(parts[1])
        if (key == null || key.size != 32) {
            setStatus("Invitation's private key is invalid.")
            return
        }
        invitationCode = parts[0]
        callKey = key
        inviteView.text = "Private call invitation (share this whole code):\n${parts[0]}:${encodeBase64Url(key)}"
        persistSettings(api, displayName)
        scope.launch {
            joinWithCode(api, displayName, invitationCode, withVideo)
        }
    }

    private suspend fun joinWithCode(api: String, displayName: String, code: String, withVideo: Boolean) {
        try {
            setStatus("Joining call…")
            val body = JSONObject().put("invitationCode", code).put("displayName", displayName)
            val credentials = postJson(api, "/api/token", body)
            val newRoom = LiveKit.create(applicationContext)
            room = newRoom
            eventJob?.cancel()
            eventJob = scope.launch {
                newRoom.events.collect { event -> onRoomEvent(event) }
            }
            newRoom.connect(credentials.getString("serverUrl"), credentials.getString("token"))
            newRoom.localParticipant.setMicrophoneEnabled(true)
            microphoneEnabled = true
            if (withVideo) {
                newRoom.localParticipant.setCameraEnabled(true)
                cameraEnabled = true
            }
            microphoneButton.isEnabled = true
            cameraButton.isEnabled = true
            transferButton.isEnabled = true
            microphoneButton.text = "Mute microphone"
            cameraButton.text = if (cameraEnabled) "Turn video off" else "Turn video on"
            setStatus("Connected. Audio continues while video is switched on or off.")
            for (participant in newRoom.remoteParticipants.values) {
                val identity = participant.identity?.value ?: continue
                participants[identity] = participant.name.orEmpty().ifBlank { identity }
                for (publication in participant.trackPublications.values) {
                    val track = publication.track as? VideoTrack ?: continue
                    remoteVideos[identity] = participants.getValue(identity) to track
                }
            }
            rebuildTiles()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val failure = "Could not join call: ${error.message ?: "connection failed"}"
            leaveCall()
            setStatus(failure)
        }
    }

    private suspend fun onRoomEvent(event: RoomEvent) {
        when (event) {
            is RoomEvent.ParticipantConnected -> {
                val participant = event.participant
                val identity = participant.identity?.value ?: return
                participants[identity] = participant.name.orEmpty().ifBlank { identity }
                rebuildTiles()
            }
            is RoomEvent.ParticipantDisconnected -> {
                val identity = event.participant.identity?.value ?: return
                participants.remove(identity)
                remoteVideos.remove(identity)
                rebuildTiles()
            }
            is RoomEvent.TrackSubscribed -> {
                val track = event.track
                if (track is VideoTrack) {
                    val identity = event.participant.identity?.value ?: return
                    val name = event.participant.name.orEmpty().ifBlank { identity }
                    participants[identity] = name
                    remoteVideos[identity] = name to track
                    rebuildTiles()
                }
            }
            is RoomEvent.TrackUnsubscribed -> {
                val identity = event.participant.identity?.value ?: return
                remoteVideos.remove(identity)
                rebuildTiles()
            }
            is RoomEvent.DataReceived -> {
                if (event.topic == dataTopic) {
                    withContext(Dispatchers.IO) { receiveEncryptedData(event.data) }
                }
            }
            else -> { }
        }
    }

    private fun rebuildTiles() {
        if (!::tiles.isInitialized) return
        val liveRoom = room
        tileRenderers.values.forEach { (renderer, track) ->
            track.removeRenderer(renderer)
            renderer.release()
        }
        tileRenderers.clear()
        val all = LinkedHashMap<String, Pair<String, VideoTrack?>>()
        val localParticipant = liveRoom?.localParticipant
        val localVideo = if (cameraEnabled) {
            localParticipant?.trackPublications?.values
                ?.mapNotNull { it.track as? VideoTrack }
                ?.firstOrNull()
        } else {
            null
        }
        all["local"] = (localParticipant?.name.orEmpty()
            .ifBlank { nameInput.text.toString().ifBlank { "You" } }) to localVideo
        participants.forEach { (id, name) -> all[id] = name to remoteVideos[id]?.second }
        val count = all.size.coerceAtLeast(1)
        val columns = when {
            count == 1 -> 1
            count <= 4 -> 2
            else -> 3
        }
        tiles.removeAllViews()
        tiles.columnCount = columns
        val tileWidth = (resources.displayMetrics.widthPixels - 64) / columns
        all.forEach { (id, item) ->
            val frame = FrameLayout(this)
            frame.setBackgroundColor(0xff202a3a.toInt())
            val label = TextView(this).apply {
                text = item.first
                setTextColor(0xffffffff.toInt())
                setBackgroundColor(0xaa000000.toInt())
                setPadding(8, 4, 8, 4)
                gravity = Gravity.BOTTOM
            }
            val track = item.second
            if (track != null && liveRoom != null) {
                val renderer = SurfaceViewRenderer(this)
                liveRoom.initVideoRenderer(renderer)
                track.addRenderer(renderer)
                tileRenderers[id] = renderer to track
                frame.addView(renderer, FrameLayout.LayoutParams(-1, -1))
            } else {
                frame.setBackgroundColor(0xff202a3a.toInt())
            }
            frame.addView(label, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            tiles.addView(frame, GridLayout.LayoutParams().apply {
                width = tileWidth
                height = (tileWidth * 0.72).toInt()
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                rowSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(4, 4, 4, 4)
            })
        }
    }

    private fun toggleMicrophone() {
        val liveRoom = room ?: return
        scope.launch {
            try {
                microphoneEnabled = !microphoneEnabled
                liveRoom.localParticipant.setMicrophoneEnabled(microphoneEnabled)
                microphoneButton.text = if (microphoneEnabled) "Mute microphone" else "Unmute microphone"
            } catch (error: Exception) {
                microphoneEnabled = !microphoneEnabled
                setStatus("Could not change microphone: ${error.message}")
            }
        }
    }

    private fun toggleCamera() {
        if (!cameraEnabled && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCameraAndMicrophone { toggleCamera() }
            return
        }
        val liveRoom = room ?: return
        scope.launch {
            try {
                val enabled = !cameraEnabled
                liveRoom.localParticipant.setCameraEnabled(enabled)
                cameraEnabled = enabled
                cameraButton.text = if (enabled) "Turn video off" else "Turn video on"
                rebuildTiles()
                setStatus(if (enabled) "Video enabled; your voice call stayed connected." else "Video disabled; your voice call stayed connected.")
            } catch (error: Exception) {
                setStatus("Could not change video: ${error.message}")
            }
        }
    }

    private fun sendChat() {
        val message = chatInput.text.toString().trim()
        if (message.isEmpty()) return
        scope.launch {
            try {
                val payload = JSONObject().put("kind", "chat").put("text", message)
                publishEncrypted(payload)
                appendChat("You: $message")
                chatInput.text.clear()
            } catch (error: Exception) {
                setStatus("Could not send encrypted chat: ${error.message}")
            }
        }
    }

    private fun sendFile(uri: Uri) {
        if (room == null) return
        if (callKey == null) return setStatus("This call has no private invitation key.")
        val name = queryDisplayName(uri).take(100)
        scope.launch {
            val stagedFile = File(cacheDir, "call-send-${UUID.randomUUID()}.tmp")
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(stagedFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                require(total <= maxFileBytes) { "Files are limited to 50 MB." }
                                output.write(buffer, 0, read)
                            }
                        }
                    } ?: error("Unable to read the selected file.")
                }
                val size = stagedFile.length()
                val id = UUID.randomUUID().toString()
                publishEncrypted(JSONObject().put("kind", "file-start").put("id", id)
                    .put("name", name).put("size", size))
                stagedFile.inputStream().use { input ->
                    val buffer = ByteArray(chunkBytes)
                    while (true) {
                        val read = withContext(Dispatchers.IO) { input.read(buffer) }
                        if (read < 0) break
                        val chunk = buffer.copyOf(read)
                        publishEncrypted(JSONObject().put("kind", "file-chunk").put("id", id)
                            .put("data", android.util.Base64.encodeToString(chunk, android.util.Base64.NO_WRAP)))
                    }
                }
                publishEncrypted(JSONObject().put("kind", "file-end").put("id", id))
                appendChat("You shared a file: $name")
                setStatus("Encrypted file sent: $name ($size bytes).")
            } catch (error: Exception) {
                setStatus("File was not sent: ${error.message ?: "transfer failed"}")
            } finally {
                stagedFile.delete()
            }
        }
    }

    private suspend fun publishEncrypted(payload: JSONObject) {
        val liveRoom = room ?: error("Not connected to a call.")
        val key = callKey ?: error("Call private key is missing.")
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(invitationCode.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val envelope = JSONObject()
            .put("v", 1)
            .put("iv", android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP))
            .put("ct", android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP))
            .toString()
        require(envelope.toByteArray(Charsets.UTF_8).size < 14000) { "Message chunk exceeded the transport limit." }
        liveRoom.localParticipant.publishData(
            envelope.toByteArray(Charsets.UTF_8),
            reliability = DataPublishReliability.RELIABLE,
            topic = dataTopic
        ).getOrThrow()
    }

    private fun receiveEncryptedData(data: ByteArray) {
        try {
            val key = callKey ?: return
            val envelope = JSONObject(data.toString(Charsets.UTF_8))
            require(envelope.optInt("v") == 1)
            val iv = android.util.Base64.decode(envelope.getString("iv"), android.util.Base64.DEFAULT)
            val encrypted = android.util.Base64.decode(envelope.getString("ct"), android.util.Base64.DEFAULT)
            require(iv.size == 12 && encrypted.size <= 14000)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(invitationCode.toByteArray(Charsets.UTF_8))
            val payload = JSONObject(String(cipher.doFinal(encrypted), Charsets.UTF_8))
            when (payload.getString("kind")) {
                "chat" -> appendChat("Friend: " + payload.getString("text").take(2000))
                "file-start" -> beginIncomingFile(payload)
                "file-chunk" -> appendIncomingChunk(payload)
                "file-end" -> finishIncomingFile(payload)
            }
        } catch (error: Exception) {
            appendChat("Rejected invalid or unauthenticated in-call data.")
        }
    }

    private fun beginIncomingFile(payload: JSONObject) {
        val id = payload.getString("id")
        val size = payload.getLong("size")
        require(id.matches(Regex("[a-fA-F0-9-]{36}")) && size in 0..maxFileBytes)
        activeIncomingFile?.delete()
        val file = File(cacheDir, "call-receive-$id.part")
        file.outputStream().use { }
        activeIncomingId = id
        activeIncomingSize = size
        activeIncomingBytes = 0
        activeIncomingFile = file
        completedIncomingName = payload.getString("name").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(100)
        appendChat("Receiving encrypted file: $completedIncomingName")
    }

    private fun appendIncomingChunk(payload: JSONObject) {
        require(payload.getString("id") == activeIncomingId)
        val bytes = android.util.Base64.decode(payload.getString("data"), android.util.Base64.DEFAULT)
        val file = activeIncomingFile ?: error("No active file transfer.")
        require(bytes.size <= chunkBytes)
        require(activeIncomingBytes + bytes.size <= activeIncomingSize)
        FileOutputStream(file, true).use { it.write(bytes) }
        activeIncomingBytes += bytes.size
    }

    private fun finishIncomingFile(payload: JSONObject) {
        require(payload.getString("id") == activeIncomingId)
        require(activeIncomingBytes == activeIncomingSize) { "Received file size did not match." }
        completedIncomingFile = activeIncomingFile
        activeIncomingFile = null
        activeIncomingId = null
        runOnUiThread { saveIncomingButton.visibility = View.VISIBLE }
        setStatus("Encrypted file received: $completedIncomingName. Choose Save received file to keep it.")
    }

    private fun chooseIncomingFileDestination() {
        if (completedIncomingFile == null) return
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_TITLE, completedIncomingName)
        }, requestSaveFile)
    }

    private fun shareInvitation() {
        val code = inviteView.text.toString().substringAfter(":\n", "")
        if (!code.contains(":")) {
            setStatus("Create a call before sharing an invitation.")
            return
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Join my private USSD Manager Pro call:\n$code")
        }, "Share call invitation"))
    }

    private suspend fun postJson(api: String, path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = (URL(api.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            try {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) {
                    val reason = try { JSONObject(text).optString("error") } catch (_: Exception) { "" }
                    error(reason.ifBlank { "HTTP $code" })
                }
                JSONObject(text)
            } finally {
                connection.disconnect()
            }
        }

    private fun validatedApiUrl(): String? {
        val raw = apiInput.text.toString().trim()
        val url = try { URL(raw) } catch (_: Exception) { null }
        if (url == null || url.protocol != "https" || url.host.isBlank()) {
            setStatus("Enter the HTTPS call service URL from the app administrator.")
            return null
        }
        return raw
    }

    private fun validatedDisplayName(): String? {
        val value = nameInput.text.toString().trim()
        if (value.isEmpty() || value.length > 32 || value.any { it.isISOControl() }) {
            setStatus("Enter a display name of 1-32 characters.")
            return null
        }
        return value
    }

    private fun persistSettings(api: String, name: String) {
        getSharedPreferences("assistant", MODE_PRIVATE).edit()
            .putString("call_api_url", api)
            .putString("call_display_name", name)
            .apply()
    }

    private fun queryDisplayName(uri: Uri): String {
        var result = "shared-file"
        val cursor: Cursor? = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) result = it.getString(0) ?: result
        }
        return result.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
    }

    private fun encodeBase64Url(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)

    private fun decodeBase64Url(value: String): ByteArray? = try {
        android.util.Base64.decode(value, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
    } catch (_: Exception) { null }

    private fun appendChat(line: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { appendChat(line) }
            return
        }
        val combined = chatLog.text.toString() + "\n" + line
        chatLog.text = if (combined.length > 12000) combined.takeLast(12000) else combined
    }

    private fun setStatus(message: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { setStatus(message) }
            return
        }
        if (::callStatus.isInitialized) callStatus.text = message
    }

    private fun leaveCall() {
        eventJob?.cancel()
        eventJob = null
        val oldRoom = room
        room = null
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        cleanupScope.launch {
            try {
                oldRoom?.disconnect()
            } catch (error: Exception) {
                setStatus("Call ended; disconnect reported: ${error.message}")
            } finally {
                cleanupScope.cancel()
            }
        }
        tileRenderers.values.forEach { (renderer, track) ->
            try { track.removeRenderer(renderer) } catch (_: Exception) { }
            try { renderer.release() } catch (_: Exception) { }
        }
        tileRenderers.clear()
        remoteVideos.clear()
        participants.clear()
        callKey?.fill(0)
        callKey = null
        invitationCode = ""
        inviteView.text = "Your invitation code appears here after creating a call."
        activeIncomingFile?.delete()
        activeIncomingFile = null
        activeIncomingId = null
        completedIncomingFile?.delete()
        completedIncomingFile = null
        if (::saveIncomingButton.isInitialized) saveIncomingButton.visibility = View.GONE
        cameraEnabled = false
        microphoneEnabled = true
        if (::microphoneButton.isInitialized) microphoneButton.isEnabled = false
        if (::cameraButton.isInitialized) cameraButton.isEnabled = false
        if (::transferButton.isInitialized) transferButton.isEnabled = false
        setStatus("Not in a call.")
        rebuildTiles()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        when (requestCode) {
            requestChooseFile -> sendFile(data.data!!)
            requestSaveFile -> saveIncomingFile(data.data!!)
        }
    }

    private fun saveIncomingFile(destination: Uri) {
        val file = completedIncomingFile ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(destination)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    } ?: error("Could not open selected destination.")
                }
                file.delete()
                completedIncomingFile = null
                saveIncomingButton.visibility = View.GONE
                setStatus("Saved $completedIncomingName.")
            } catch (error: Exception) {
                setStatus("Could not save received file: ${error.message}")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (relayMode && RelayService.requested) {
            // Re-declare the foreground-service types while this screen is in
            // front. A microphone type added while the app is in the background
            // can be refused on Android 14; a while-in-use start is not.
            runCatching { RelayService.start(this) }
        }
    }

    override fun onDestroy() {
        if (relayMode) {
            RelayHub.removeListener(this)
            relayTicker.removeCallbacksAndMessages(null)
            stopRelayCamera()
            videoDecoder.shutdownNow()
            if (!isChangingConfigurations && !relayEnded) RelayHub.engine?.hangup()
            super.onDestroy()
            return
        }
        leaveCall()
        scope.cancel()
        super.onDestroy()
    }
}
