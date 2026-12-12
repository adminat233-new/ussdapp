package com.ussdapp.mobile

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.TelephonyManager
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.json.JSONArray
import com.ussdapp.relay.AgentReply
import com.ussdapp.relay.GeminiAssistant
import com.ussdapp.relay.MobileAgent
import com.ussdapp.relay.MobileIdentityStore
import com.ussdapp.relay.PeerKeyPins
import com.ussdapp.relay.RelayConnector
import com.ussdapp.relay.RelayHub
import com.ussdapp.relay.TrackerClient
import com.ussdapp.relay.TrackerCredentialStore
import com.ussdapp.relay.TrackerReply
import com.ussdapp.relay.WindowsSealedMessage
import java.net.URI
import java.util.Locale

/**
 * The voice assistant is local and user-triggered. No microphone or relay
 * connection is started until the user chooses the corresponding action.
 */
class MainActivity : Activity(), TextToSpeech.OnInitListener, RelayHub.Listener {
    private val requestAudioPermission = 41
    private val requestSpeechInput = 42
    private val requestLocationPermission = 43
    private val requestNotifications = 44
    private lateinit var agent: MobileAgent
    private lateinit var wakeNameInput: EditText
    private lateinit var commandInput: EditText
    private lateinit var apiKeyInput: EditText
    private lateinit var aiPromptInput: EditText
    private lateinit var speakRepliesToggle: CheckBox
    private lateinit var responseView: TextView
    private lateinit var agentTranscript: LinearLayout
    private lateinit var agentScroll: ScrollView
    private lateinit var relayEventsView: TextView
    private lateinit var relayEventsLog: ScrollView
    private lateinit var smsStatusPill: TextView
    private lateinit var identityStore: MobileIdentityStore
    private lateinit var myNumberView: TextView
    private lateinit var myNumberStatus: TextView
    private lateinit var relayHostInput: EditText
    private lateinit var relayPortInput: EditText
    private lateinit var relayNumberInput: EditText
    private lateinit var relayTokenInput: EditText
    private lateinit var recipientInput: EditText
    private lateinit var chatInput: EditText
    private lateinit var trackerUrlInput: EditText
    private lateinit var trackerPairInput: EditText
    private lateinit var trackerDeviceInput: EditText
    private lateinit var trackerRevokeTargetInput: EditText
    private lateinit var trackerStatusView: TextView
    private lateinit var trackerOutputView: TextView
    private lateinit var trackerMapLinks: LinearLayout
    private lateinit var appsStatusView: TextView
    private lateinit var locationButton: Button
    private lateinit var ai: GeminiAssistant
    private val trackerCredentials by lazy { TrackerCredentialStore(this) }
    private val trackerButtons = mutableListOf<Button>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var trackerBusy = false
    private var locationListener: LocationListener? = null
    private var locationTimeout: Runnable? = null
    private var locationTargetUrl = ""
    private var locationTargetDeviceId = ""
    private val pins by lazy { PeerKeyPins(this) }
    private var callDialogShowing = false
    private var callDialog: AlertDialog? = null
    private val mobileContacts = LinkedHashMap<String, String>()
    @Volatile private var relayConnectGeneration = 0
    private var speech: TextToSpeech? = null
    private var dialTone: android.media.ToneGenerator? = null
    private var speechReady = false
    private var pendingSpeech: String? = null
    private lateinit var ui: UiTheme
    private lateinit var navigationTitle: TextView
    private lateinit var navigationSubtitle: TextView
    private lateinit var statusDot: View

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val preferences = getSharedPreferences("assistant", MODE_PRIVATE)
        identityStore = MobileIdentityStore(this)
        RelayHub.addListener(this)
        // A rotation recreates this activity but must not tear down the relay
        // or an in-progress call, so re-adopt the shared session.
        readMobileContacts(preferences)
        agent = MobileAgent(preferences.getString("wake_name", "Ussd") ?: "Ussd")
        ai = GeminiAssistant(this)
        speech = TextToSpeech(this, this)

        ui = UiTheme(this)
        window.statusBarColor = ui.bg
        window.navigationBarColor = ui.bg

        val root = FrameLayout(this).apply {
            setBackgroundColor(ui.bg)
        }
        val appRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
        }
        // Relay settings and the module sheet live further down; the top bar
        // only needs stable names to call.
        var openRelaySettings: () -> Unit = {}
        var openMoreSheet: () -> Unit = {}
        val appBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.surface)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(12), dp(10))
        }
        val badge = FrameLayout(this).apply { background = ui.badge(12) }
        badge.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_radio)
            setColorFilter(ui.onAccent)
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        topRow.addView(badge, LinearLayout.LayoutParams(dp(40), dp(40)))
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titleBlock.addView(TextView(this).apply {
            text = "USSD MANAGER PRO"
            ui.label(this)
            textSize = 9f
        })
        navigationTitle = TextView(this).apply {
            text = "Dialer"
            textSize = 18f
            setTextColor(ui.text)
            setTypeface(ui.bold)
            maxLines = 1
        }
        titleBlock.addView(navigationTitle)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }
        statusDot = View(this).apply {
            background = ui.circle(ui.danger)
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
            rightMargin = dp(6)
        })
        android.animation.ObjectAnimator.ofFloat(statusDot, "alpha", 1f, 0.35f).apply {
            duration = 900
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            start()
        }
        navigationSubtitle = TextView(this).apply {
            text = "Cellular and internet calling"
            textSize = 11f
            setTextColor(ui.muted)
            maxLines = 1
        }
        statusRow.addView(navigationSubtitle, LinearLayout.LayoutParams(0, -2, 1f))
        titleBlock.addView(statusRow)
        topRow.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))

        fun topAction(iconRes: Int, description: String, onClick: () -> Unit): FrameLayout {
            val box = FrameLayout(this).apply {
                background = ui.iconButton()
                isClickable = true
                isFocusable = true
                contentDescription = description
                setOnClickListener { onClick() }
            }
            box.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(ui.muted)
            }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            return box
        }
        topRow.addView(topAction(R.drawable.ic_zap, "Relay settings") {
            openRelaySettings()
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(8) })
        topRow.addView(topAction(R.drawable.ic_phone, "Open call centre") {
            startActivity(Intent(this@MainActivity, CallActivity::class.java))
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(8) })
        topRow.addView(topAction(R.drawable.ic_sliders, "More modules and privacy") {
            openMoreSheet()
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        appBar.addView(topRow, LinearLayout.LayoutParams(-1, -2))
        appBar.addView(ui.divider(this))
        appRoot.addView(appBar, LinearLayout.LayoutParams(-1, -2))

        val dialerContent = createPageContent()
        val contactsContent = createPageContent()
        val videoContent = createPageContent()
        val smsContent = createPageContent()
        val simContent = createPageContent()
        val ussdContent = createPageContent()
        val appsContent = createPageContent()
        val agentContent = createPageContent()
        addPageHeading(dialerContent, "Dialer", "Place an encrypted call to a Windows 700 app number, or hand a carrier number to the system dialer. Calls ring through the app's relay.")
        addPageHeading(contactsContent, "Contacts", "Save app numbers on this device. No phone contacts are read.")
        addPageHeading(videoContent, "Video Call", "Voice and encrypted internet rooms. Create an invitation for a friend, or join theirs.")
        addPageHeading(smsContent, "SMS", "Messages, LAN peers and sealed relay chat. This is not carrier SMS.")
        addPageHeading(simContent, "SIM Manager", "Device and network details an ordinary app can read. Carrier-only identifiers are not exposed by Android.")
        addPageHeading(ussdContent, "USSD", "On supported Android phones, open the system dialer with a code for you to review and submit.")
        addPageHeading(appsContent, "Apps", "Companion bridges, Laptop Tracker and utilities.")
        addPageHeading(agentContent, "Agent", "Your local and AI assistant.")

        var navigateToPage: (Int) -> Unit = {}
        val agentPanel = addSectionCard(agentContent, "Agent console",
            "Run a local assistant command or ask the AI. Requests are sent only when you submit them; this assistant cannot control devices.")
        val agentHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        agentHeaderRow.addView(TextView(this).apply {
            text = "LOCAL COMMANDS + BYOK AI"
            textSize = 9f
            letterSpacing = 0.1f
            typeface = ui.bold
            setTextColor(ui.faint)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        agentHeaderRow.addView(TextView(this).apply {
            text = if (ai.hasApiKey()) "AI READY" else "LOCAL ONLY"
            textSize = 9f
            typeface = ui.bold
            setTextColor(if (ai.hasApiKey()) ui.success else ui.amber)
            background = ui.chipBackground(false)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        agentPanel.addView(agentHeaderRow)

        var sendAgentCommand: (String) -> Unit = {}
        val agentQuickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val agentQuickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        fun agentChip(label: String) {
            agentQuickRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                typeface = ui.medium
                setTextColor(ui.text)
                background = ui.chipBackground(false)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                contentDescription = "Send $label"
                setOnClickListener { sendAgentCommand(label) }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7) })
        }
        agentChip("/agent help")
        agentChip("Relay status")
        agentChip("Open USSD")
        agentChip("SIM details")
        agentQuickScroll.addView(agentQuickRow)
        agentPanel.addView(agentQuickScroll, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })

        val transcriptScroll = ScrollView(this).apply {
            background = ui.card(16)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isFillViewport = true
        }
        agentTranscript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        transcriptScroll.addView(agentTranscript, LinearLayout.LayoutParams(-1, -2))
        agentPanel.addView(transcriptScroll, LinearLayout.LayoutParams(-1, dp(250)))
        agentScroll = transcriptScroll

        fun submitAgentCommand(value: String, echo: Boolean) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return
            if (echo) appendAgentBubble(trimmed, true)
            when (trimmed) {
                "Open USSD" -> {
                    appendAgentBubble("Opening the USSD console. Carrier replies are not readable by this app.", false)
                    navigateToPage(5)
                    return
                }
                "SIM details" -> {
                    appendAgentBubble("Opening SIM Manager. Only details Android exposes to apps are shown.", false)
                    navigateToPage(4)
                    return
                }
            }
            val prompt = agent.aiPromptForText(trimmed)
            if (prompt != null) askAi(prompt) else showReply(agent.handleText(trimmed))
        }
        sendAgentCommand = { value -> submitAgentCommand(value, true) }

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ui.card(999, ui.surfaceAlt)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        commandInput = EditText(this).apply {
            hint = "Type /agent help or enter a command"
            isSingleLine = true
            background = null
            setTextColor(ui.text)
            setHintTextColor(ui.faint)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            textSize = 13f
        }
        composer.addView(commandInput, LinearLayout.LayoutParams(0, -2, 1f))
        val micButton = FrameLayout(this).apply {
            background = ui.rounded(ui.surface, 999)
            isClickable = true
            isFocusable = true
            contentDescription = "Speak a command"
            setOnClickListener { requestVoiceInput() }
        }
        micButton.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_mic)
            setColorFilter(ui.muted)
        }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
        composer.addView(micButton, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            rightMargin = dp(5)
        })
        val sendButton = FrameLayout(this).apply {
            background = ui.rounded(ui.accent, 999)
            isClickable = true
            isFocusable = true
            contentDescription = "Run command"
            setOnClickListener {
                submitAgentCommand(commandInput.text.toString(), true)
                commandInput.text.clear()
            }
        }
        sendButton.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_send)
            setColorFilter(ui.onAccent)
        }, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
        composer.addView(sendButton, LinearLayout.LayoutParams(dp(38), dp(38)))
        agentPanel.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
        })

        responseView = TextView(this).apply {
            text = "Ready. Try /agent help."
            visibility = View.GONE
        }
        agentPanel.addView(responseView)

        val ttsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val speakReplies = CheckBox(this).apply {
            text = "Read replies aloud"
            textSize = 12f
            isChecked = preferences.getBoolean("speak_replies", false)
            ui.checkbox(this)
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean("speak_replies", checked).apply()
            }
        }
        speakRepliesToggle = speakReplies
        ttsRow.addView(speakReplies, LinearLayout.LayoutParams(0, -2, 1f))
        ttsRow.addView(TextView(this).apply {
            text = "Speak last"
            textSize = 12f
            typeface = ui.bold
            setTextColor(ui.accent)
            background = ui.chipBackground(false)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            contentDescription = "Speak the last response"
            setOnClickListener { speak(responseView.text.toString()) }
        })
        agentPanel.addView(ttsRow)

        val wakeNameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        wakeNameInput = EditText(this).apply {
            hint = "Voice wake name"
            setText(agent.wakeName)
            isSingleLine = true
        }
        wakeNameRow.addView(wakeNameInput, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(8)
        })
        wakeNameRow.addView(Button(this).apply {
            text = "Save wake name"
            isAllCaps = false
            minWidth = 0
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                val value = wakeNameInput.text.toString().trim()
                if (value.isBlank()) {
                    showReply(AgentReply("Wake name cannot be empty."))
                } else {
                    agent.wakeName = value
                    preferences.edit().putString("wake_name", value).apply()
                    showReply(AgentReply("Wake name saved as \"$value\"."))
                }
            }
        }, LinearLayout.LayoutParams(-2, -2))
        agentPanel.addView(wakeNameRow)
        val providerPanel = addSectionCard(agentContent, "AI provider",
            "Use your own API key. It is stored on this device and sent only when you submit an AI prompt.")
        providerPanel.addView(TextView(this).apply {
            text = "AI model: ${GeminiAssistant.DEFAULT_MODEL}\nPrompts are sent to Google only when you ask. " +
                "A provider API key is required; any free quota is controlled by the provider."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(12), 0, dp(4))
        })
        apiKeyInput = EditText(this).apply {
            hint = "Gemini API key"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        providerPanel.addView(apiKeyInput)
        providerPanel.addView(Button(this).apply {
            text = "Save API key securely"
            isAllCaps = false
            setOnClickListener {
                try {
                    ai.saveApiKey(apiKeyInput.text.toString())
                    apiKeyInput.text.clear()
                    showReply(AgentReply("API key encrypted and saved on this device."))
                } catch (error: Exception) {
                    showReply(AgentReply("Could not save API key: ${error.message ?: "storage error"}"))
                }
            }
        })
        appsContent.addView(TextView(this).apply {
            text = "Privacy: relay connections, calls, and tracking actions start only when you choose them. Location is shared only after a one-time request and Android permission."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(dp(4), dp(12), dp(4), dp(8))
        })
        providerPanel.addView(Button(this).apply {
            text = "Remove saved API key"
            isAllCaps = false
            setOnClickListener {
                try {
                    ai.removeApiKey()
                    apiKeyInput.text.clear()
                    showReply(AgentReply("Saved API key removed."))
                } catch (error: Exception) {
                    showReply(AgentReply("Could not remove API key: ${error.message ?: "storage error"}"))
                }
            }
        })
        aiPromptInput = EditText(this).apply {
            hint = "Ask the AI a question"
            minLines = 2
            maxLines = 5
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        agentPanel.addView(aiPromptInput)
        agentPanel.addView(Button(this).apply {
            text = "Ask AI"
            isAllCaps = false
            primaryAction()
            setOnClickListener {
                askAi(aiPromptInput.text.toString())
                aiPromptInput.text.clear()
            }
        })

        val smsHub = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.darkCard(20)
            setPadding(dp(16), dp(16), dp(16), dp(14))
        }
        val smsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        smsHeader.addView(TextView(this).apply {
            text = "SECURE MESSAGING"
            textSize = 9f
            letterSpacing = 0.12f
            typeface = ui.bold
            setTextColor(ui.terminalMuted)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        smsStatusPill = TextView(this).apply {
            text = if (RelayHub.connected) "ONLINE" else "OFFLINE"
            textSize = 9f
            typeface = ui.bold
            setTextColor(if (RelayHub.connected) ui.success else ui.danger)
            background = ui.rounded(ui.terminalBg, 999)
            setPadding(dp(9), dp(3), dp(9), dp(3))
        }
        smsHeader.addView(smsStatusPill)
        smsHub.addView(smsHeader)

        myNumberView = TextView(this).apply {
            text = MobileIdentityStore.format(identityStore.number)
            textSize = 24f
            setTextColor(ui.terminalLabel)
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, dp(2))
        }
        smsHub.addView(myNumberView)
        val smsNumberRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        smsNumberRow.addView(TextView(this).apply {
            text = "This phone's app number"
            textSize = 11f
            setTextColor(ui.terminalMuted)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        fun smsIconText(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 11f
            typeface = ui.bold
            setTextColor(ui.terminalLabel)
            background = ui.rounded(ui.terminalBg, 999)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }
        smsNumberRow.addView(smsIconText("Copy") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("App number", identityStore.number))
            Toast.makeText(this@MainActivity, "App number copied.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        smsNumberRow.addView(smsIconText("Share") {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(
                    Intent.EXTRA_TEXT,
                    "My USSD Manager app number is " +
                        MobileIdentityStore.format(identityStore.number) +
                        " (" + identityStore.number + ")."
                )
            }
            try {
                startActivity(Intent.createChooser(share, "Share app number"))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@MainActivity, "No app can share text.", Toast.LENGTH_SHORT).show()
            }
        })
        smsHub.addView(smsNumberRow)
        myNumberStatus = TextView(this).apply {
            text = "Issued on first launch and stored on this device. The relay token was generated with it."
            textSize = 10f
            setTextColor(ui.terminalMuted)
            setPadding(0, dp(6), 0, dp(2))
        }
        smsHub.addView(myNumberStatus)
        smsHub.addView(TextView(this).apply {
            text = "NEW NUMBER"
            textSize = 9f
            typeface = ui.bold
            letterSpacing = 0.1f
            setTextColor(ui.terminalMuted)
            setPadding(0, dp(8), 0, dp(2))
            isClickable = true
            setOnClickListener { confirmRegenerateNumber() }
        })

        fun smsTier(title: String) {
            smsHub.addView(View(this).apply {
                setBackgroundColor(ui.terminalBorder)
            }, LinearLayout.LayoutParams(-1, dp(1)).apply {
                topMargin = dp(12)
                bottomMargin = dp(8)
            })
            smsHub.addView(TextView(this).apply {
                text = title
                textSize = 9f
                typeface = ui.bold
                letterSpacing = 0.12f
                setTextColor(ui.terminalMuted)
            })
        }
        smsTier("PEERS")
        val smsPeers = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        smsHub.addView(smsPeers)
        fun renderSmsPeers() {
            smsPeers.removeAllViews()
            if (mobileContacts.isEmpty()) {
                smsPeers.addView(TextView(this).apply {
                    text = "No saved peers yet. Save an app number on the Contacts page."
                    textSize = 11f
                    setTextColor(ui.terminalMuted)
                    setPadding(0, dp(4), 0, dp(4))
                })
                return
            }
            mobileContacts.entries.take(8).forEach { entry ->
                val peerRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                    isClickable = true
                    contentDescription = "Message ${entry.value}"
                    setOnClickListener {
                        recipientInput.setText(entry.key)
                        Toast.makeText(this@MainActivity, "Recipient set to ${entry.value}.", Toast.LENGTH_SHORT).show()
                    }
                }
                peerRow.addView(TextView(this).apply {
                    text = entry.value.trim().take(2).uppercase().ifBlank { "#" }
                    textSize = 11f
                    typeface = ui.bold
                    gravity = Gravity.CENTER
                    setTextColor(ui.onAccent)
                    background = ui.avatarBackground(entry.value)
                }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
                val peerText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                peerText.addView(TextView(this).apply {
                    text = entry.value
                    textSize = 12f
                    typeface = ui.bold
                    setTextColor(ui.terminalLabel)
                })
                peerText.addView(TextView(this).apply {
                    text = entry.key
                    textSize = 10f
                    setTextColor(ui.terminalMuted)
                    ui.mono(this)
                })
                peerRow.addView(peerText, LinearLayout.LayoutParams(0, -2, 1f))
                peerRow.addView(TextView(this).apply {
                    text = "MESSAGE"
                    textSize = 9f
                    typeface = ui.bold
                    setTextColor(ui.success)
                })
                smsPeers.addView(peerRow)
            }
        }

        smsTier("MESSAGES")
        relayEventsView = TextView(this).apply {
            text = "Secure chat is disconnected."
            textSize = 11f
            setTextColor(ui.terminalMuted)
            ui.mono(this)
            setTextIsSelectable(true)
            background = ui.darkInput()
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        val relayEventsScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(relayEventsView, LinearLayout.LayoutParams(-1, -2))
        }
        smsHub.addView(relayEventsScroll, LinearLayout.LayoutParams(-1, dp(150)).apply {
            topMargin = dp(6)
        })
        relayEventsLog = relayEventsScroll
        recipientInput = EditText(this).apply {
            hint = "Recipient app number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setHintTextColor(ui.terminalMuted)
            setTextColor(ui.terminalLabel)
            background = ui.darkInput()
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 12f
            ui.mono(this)
        }
        smsHub.addView(recipientInput, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
        })
        val smsComposer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        chatInput = EditText(this).apply {
            hint = "Secure message"
            minLines = 1
            maxLines = 4
            setHintTextColor(ui.terminalMuted)
            setTextColor(ui.terminalLabel)
            background = ui.darkInput()
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 13f
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        smsComposer.addView(chatInput, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(8)
        })
        val smsSend = FrameLayout(this).apply {
            background = ui.rounded(ui.indigo, 14)
            isClickable = true
            isFocusable = true
            contentDescription = "Send encrypted message"
            setOnClickListener { sendSecureMessage() }
        }
        smsSend.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_send)
            setColorFilter(ui.onAccent)
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        smsComposer.addView(smsSend, LinearLayout.LayoutParams(dp(46), dp(46)))
        smsHub.addView(smsComposer, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
        })
        smsHub.addView(TextView(this).apply {
            text = "Send encrypted message"
            textSize = 10f
            setTextColor(ui.terminalMuted)
            setPadding(0, dp(6), 0, 0)
        })

        smsTier("RELAY")
        smsHub.addView(TextView(this).apply {
            text = "TLS-validated relay, compatible with the Windows ECHATK format. Nothing connects until you tap Connect."
            textSize = 11f
            setTextColor(ui.terminalMuted)
            setPadding(0, dp(4), 0, dp(8))
        })
        val smsRelayActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        smsRelayActions.addView(Button(this).apply {
            text = "Connect to relay (TLS)"
            isAllCaps = false
            primaryAction()
            setOnClickListener { connectRelay() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        smsRelayActions.addView(Button(this).apply {
            text = "Configure"
            isAllCaps = false
            setOnClickListener { openRelaySettings() }
        }, LinearLayout.LayoutParams(-2, -2))
        smsHub.addView(smsRelayActions)
        smsContent.addView(smsHub, LinearLayout.LayoutParams(-1, -2))

        val relayFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        relayFields.addView(TextView(this).apply {
            text = "Relay connection"
            textSize = 16f
            setTextColor(ui.text)
            typeface = ui.bold
        })
        relayFields.addView(TextView(this).apply {
            text = "Compatible with the Windows ECHATK format. The app contacts your relay only when you tap Connect. TLS certificate and hostname validation stay enabled."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(4), 0, dp(10))
        })
        relayHostInput = EditText(this).apply {
            hint = "Relay hostname or IP"
            isSingleLine = true
            setText(identityStore.relayHost)
        }
        relayFields.addView(relayHostInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        relayPortInput = EditText(this).apply {
            hint = "Relay TCP port"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            if (identityStore.relayPort in 1..65535)
                setText(identityStore.relayPort.toString())
        }
        relayFields.addView(relayPortInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        relayNumberInput = EditText(this).apply {
            hint = "Your app number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setText(identityStore.number)
        }
        relayFields.addView(relayNumberInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        relayTokenInput = EditText(this).apply {
            hint = "Relay registration token (generated)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            setText(identityStore.token)
        }
        relayFields.addView(relayTokenInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        relayFields.addView(TextView(this).apply {
            text = "The number and token above were issued to this phone. Leave them as they are unless the relay says the number is already taken."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(2), 0, dp(8))
        })
        relayFields.addView(Button(this).apply {
            text = "Connect to relay (TLS)"
            isAllCaps = false
            primaryAction()
            setOnClickListener { connectRelay() }
        }, LinearLayout.LayoutParams(-1, -2))

        fun showRelaySettings() {
            val dialog = Dialog(this)
            val scroller = ScrollView(this)
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ui.card(20)
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            if (relayFields.parent is android.view.ViewGroup) {
                (relayFields.parent as android.view.ViewGroup).removeView(relayFields)
            }
            panel.addView(relayFields, LinearLayout.LayoutParams(-1, -2))
            scroller.addView(panel, LinearLayout.LayoutParams(-1, -2))
            dialog.setContentView(scroller)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(0x00000000))
                setLayout(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.45f)
            }
            animateSheetIn(dialog, scroller)
            dialog.show()
        }
        openRelaySettings = { showRelaySettings() }
        relaySettingsAction = { showRelaySettings() }

        renderSmsPeers()
        if (RelayHub.connected) {
            appendRelayEvent(
                "Already connected as #${RelayHub.number}. Incoming app-number calls can ring while this screen is closed."
            )
        }

        val trackerPanel = addSectionCard(appsContent, "Device tracking",
            "Pair devices you control with your HTTPS tracker service. Status and lost-mode actions run only when tapped. Location sharing is a separate one-time action and requires Android permission.")
        trackerUrlInput = EditText(this).apply {
            hint = "Tracker service URL (https://...)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(
                preferences.getString("tracker_url", DEFAULT_TRACKER_SERVICE_URL)
                    ?.takeIf { it.isNotBlank() } ?: DEFAULT_TRACKER_SERVICE_URL
            )
            isSingleLine = true
        }
        trackerPanel.addView(trackerUrlInput)
        trackerPairInput = EditText(this).apply {
            hint = "Pairing code"
            isSingleLine = true
        }
        trackerPanel.addView(trackerPairInput)
        trackerDeviceInput = EditText(this).apply {
            hint = "Device ID"
            isSingleLine = true
            setText(preferences.getString("tracker_device_id", "") ?: "")
        }
        trackerPanel.addView(trackerDeviceInput)
        trackerRevokeTargetInput = EditText(this).apply {
            hint = "Paired device ID to disconnect"
            isSingleLine = true
        }
        trackerPanel.addView(trackerRevokeTargetInput)
        trackerPanel.addView(TextView(this).apply {
            text = "Copy the other device ID from the status response. Disconnecting revokes that device's tracker credential."
            textSize = 12f
            setTextColor(ui.muted)
        })
        trackerStatusView = TextView(this).apply {
            text = "Not connected. Enter the HTTPS tracker service URL to begin."
            textSize = 13f
            setTextColor(ui.muted)
            setPadding(0, dp(8), 0, dp(4))
        }
        trackerPanel.addView(trackerStatusView)
        addTrackerButton(trackerPanel, "Generate pairing code") { client, _, _ ->
            client.generatePair("phone")
        }
        addTrackerButton(trackerPanel, "Verify pairing") { client, pair, _ ->
            client.verifyPair(pair)
        }
        addTrackerButton(trackerPanel, "Refresh status") { client, _, device ->
            client.pairInfo(device)
        }
        addTrackerButton(trackerPanel, "Send status-only check-in") { client, _, device ->
            client.heartbeat(device, null, null, "ussd-app-status")
        }
        locationButton = Button(this).apply {
            text = "Share current location once"
            isAllCaps = false
            primaryAction()
            setOnClickListener { requestLocationCheckin() }
        }
        trackerPanel.addView(locationButton)
        addTrackerButton(trackerPanel, "Enable lost mode") { client, _, device ->
            client.lostMode(device, true)
        }
        addTrackerButton(trackerPanel, "Disable lost mode") { client, _, device ->
            client.lostMode(device, false)
        }
        trackerPanel.addView(Button(this).apply {
            text = "Disconnect paired device"
            isAllCaps = false
            setOnClickListener {
                val target = trackerRevokeTargetInput.text.toString().trim()
                val ownDevice = trackerDeviceInput.text.toString().trim()
                if (target.isBlank()) {
                    showTrackerResult("Enter the paired device ID to disconnect.", "")
                } else if (target == ownDevice) {
                    showTrackerResult("Choose the other paired device. This action cannot revoke this device from itself.", "")
                } else {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Disconnect paired device?")
                        .setMessage("This revokes the selected device's tracker credential. It will stop sharing through this pairing.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Disconnect") { _, _ ->
                            runTrackerAction(
                                "Disconnect paired device",
                                trackerUrlInput.text.toString().trim(),
                                trackerPairInput.text.toString().trim(),
                                ownDevice
                            ) { client, _, device -> client.revokeDevice(device, target) }
                        }
                        .show()
                }
            }
        }.also { trackerButtons.add(it) })
        trackerOutputView = TextView(this).apply {
            text = "Tracker responses will appear here. Device credentials are stored securely and hidden from responses."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextIsSelectable(true)
            background = ui.rounded(ui.surfaceAlt, 10)
        }
        trackerPanel.addView(trackerOutputView)
        trackerMapLinks = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        trackerPanel.addView(trackerMapLinks)
        if (trackerDeviceInput.text.isNullOrBlank()) {
            try {
                trackerDeviceInput.setText(trackerCredentials.load()?.deviceId ?: "")
            } catch (error: Exception) {
                trackerStatusView.text =
                    "Could not read the saved device credential. Pair this device again: ${error.message ?: "secure storage error"}"
            }
        }

        val trackerApps = addSectionCard(appsContent, "Laptop Tracker",
            "The dedicated Laptop Tracker app manages device pairing, account access, permissions, and tracking. This launcher does not add remote shell or hidden device controls.")
        appsStatusView = TextView(this).apply {
            text = "Open More to launch Laptop Tracker. If it is not installed, Android will ask you to confirm installation."
            textSize = 13f
            setTextColor(ui.muted)
            setPadding(0, dp(4), 0, dp(12))
        }
        trackerApps.addView(appsStatusView)
        trackerApps.addView(Button(this).apply {
            text = "Open Laptop Tracker"
            isAllCaps = false
            primaryAction()
            setOnClickListener { openLaptopTrackerApp() }
        })
        trackerApps.addView(TextView(this).apply {
            text = "The included installer is handled by Android's package installer and requires your confirmation."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(12), 0, 0)
        })
        val dialPanel = addSectionCard(dialerContent, "Dialer",
            "Tap the keypad or type a number. Cellular hands it to the system dialer; VoIP / Relay places an encrypted 700 app-number call over the relay.")
        var voipTransport = false
        var renderTransport: () -> Unit = {}
        lateinit var dialStatus: TextView
        lateinit var videoToggle: CheckBox
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.rounded(ui.surfaceAlt, 12)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val cellularPill = TextView(this).apply {
            text = "Cellular"
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = ui.bold
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            contentDescription = "Use the phone's cellular dialer"
            setOnClickListener {
                voipTransport = false
                dialStatus.text = "Cellular selected. CALL opens the system dialer for review."
                renderTransport()
            }
        }
        val voipPill = TextView(this).apply {
            text = "VoIP / Relay"
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = ui.bold
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            contentDescription = "Use the encrypted relay for a 700 app-number call"
            setOnClickListener {
                voipTransport = true
                dialStatus.text = "VoIP / Relay selected. CALL needs a connected relay."
                renderTransport()
            }
        }
        fun renderTransportState() {
            cellularPill.background = if (!voipTransport) ui.rounded(ui.surface, 9) else null
            cellularPill.setTextColor(if (!voipTransport) ui.accent else ui.muted)
            voipPill.background = if (voipTransport) ui.rounded(ui.surface, 9) else null
            voipPill.setTextColor(if (voipTransport) ui.accent else ui.muted)
            videoToggle.visibility = if (voipTransport) View.VISIBLE else View.GONE
        }
        renderTransport = { renderTransportState() }
        transportRow.addView(cellularPill, LinearLayout.LayoutParams(0, -2, 1f))
        transportRow.addView(voipPill, LinearLayout.LayoutParams(0, -2, 1f))
        dialPanel.addView(transportRow)

        val dialDisplayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(8))
        }
        val dialInput = EditText(this).apply {
            hint = "700 123 4567"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            isSingleLine = true
            textSize = 20f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(ui.text)
        }
        dialDisplayRow.addView(dialInput, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(8)
        })
        val backspace = FrameLayout(this).apply {
            background = ui.iconButton()
            isClickable = true
            isFocusable = true
            contentDescription = "Delete the last digit"
            setOnClickListener {
                val text = dialInput.text.toString()
                if (text.isNotEmpty()) {
                    dialInput.setText(text.dropLast(1))
                    dialInput.setSelection(dialInput.text.length)
                }
                it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
        backspace.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_backspace)
            setColorFilter(ui.muted)
        }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        dialDisplayRow.addView(backspace, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            rightMargin = dp(8)
        })
        val clearButton = FrameLayout(this).apply {
            background = ui.iconButton()
            isClickable = true
            isFocusable = true
            contentDescription = "Clear the number"
            setOnClickListener {
                dialInput.setText("")
                it.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
        clearButton.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(ui.muted)
        }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        dialDisplayRow.addView(clearButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        dialPanel.addView(dialDisplayRow)

        fun appendDial(digit: String) {
            val start = dialInput.selectionStart.coerceAtLeast(0)
            dialInput.text.insert(start, digit)
            dialInput.setSelection(start + digit.length)
        }
        try {
            dialTone = android.media.ToneGenerator(android.media.AudioManager.STREAM_DTMF, 55)
        } catch (_: Exception) {
            dialTone = null
        }
        fun keypadKey(digit: String, letters: String): LinearLayout {
            val key = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = ui.secondaryBackground()
                isClickable = true
                isFocusable = true
                contentDescription = if (letters.isEmpty()) digit else "$digit $letters"
                setOnClickListener {
                    appendDial(digit)
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    val tone = if (digit == "*") android.media.ToneGenerator.TONE_DTMF_S
                        else if (digit == "#") android.media.ToneGenerator.TONE_DTMF_P
                        else android.media.ToneGenerator.TONE_DTMF_0 + digit.toInt()
                    try {
                        dialTone?.startTone(tone, 70)
                    } catch (_: Exception) {
                    }
                }
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN ->
                            view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(80).start()
                        android.view.MotionEvent.ACTION_UP,
                        android.view.MotionEvent.ACTION_CANCEL ->
                            view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    }
                    false
                }
            }
            key.addView(TextView(this).apply {
                text = digit
                textSize = 20f
                setTextColor(ui.text)
                typeface = ui.bold
                gravity = Gravity.CENTER
            })
            if (letters.isNotEmpty()) {
                key.addView(TextView(this).apply {
                    text = letters
                    textSize = 8f
                    letterSpacing = 0.12f
                    setTextColor(ui.faint)
                    typeface = ui.medium
                    gravity = Gravity.CENTER
                })
            }
            return key
        }
        val keyRows = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        keyRows.forEach { rowKeys ->
            val keyRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            rowKeys.forEachIndexed { column, pair ->
                keyRow.addView(keypadKey(pair.first, pair.second), LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                    leftMargin = if (column == 0) 0 else dp(5)
                    rightMargin = if (column == 2) 0 else dp(5)
                    bottomMargin = dp(5)
                })
            }
            dialPanel.addView(keyRow, LinearLayout.LayoutParams(-1, -2))
        }

        dialStatus = TextView(this).apply {
            text = "Nothing has been dialled. Relay is " +
                (if (RelayHub.connected) "online" else "offline") + "."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(8), 0, dp(6))
        }
        dialPanel.addView(dialStatus)
        videoToggle = CheckBox(this).apply {
            text = "Start with video (camera and microphone)"
            isChecked = false
            ui.checkbox(this)
            contentDescription = "Include this phone's camera when the app-number call connects"
        }
        dialPanel.addView(videoToggle)
        dialPanel.addView(Button(this).apply {
            text = "Call"
            isAllCaps = false
            primaryAction()
            contentDescription = "Place the call using the selected transport"
            setOnClickListener {
                val raw = dialInput.text.toString().trim()
                if (!voipTransport) {
                    if (!raw.matches(Regex("^[+0-9()*#\\s-]{3,}$"))) {
                        dialStatus.text = "Enter a phone number first. Nothing was opened."
                        return@setOnClickListener
                    }
                    try {
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", raw, null)))
                        dialStatus.text = "Review the number in your phone dialer. The call starts only when you tap Call there."
                    } catch (error: ActivityNotFoundException) {
                        dialStatus.text = "No system dialer is available: ${error.message ?: "operation unavailable"}"
                    }
                    return@setOnClickListener
                }
                val digits = MobileIdentityStore.digits(raw)
                if (digits.length !in 7..15) {
                    dialStatus.text = "Enter the other person's 700 app number."
                    return@setOnClickListener
                }
                if (digits == identityStore.number) {
                    dialStatus.text = "That is this phone's own number."
                    return@setOnClickListener
                }
                val engine = RelayHub.engine
                if (engine == null || !RelayHub.connected) {
                    dialStatus.text = "Connect to the relay first (SMS page). An app-number call needs it."
                    return@setOnClickListener
                }
                if (engine.inCall) {
                    dialStatus.text = "A call is already in progress."
                    return@setOnClickListener
                }
                dialStatus.text = "Opening the encrypted call to #$digits..."
                startActivity(Intent(this@MainActivity, CallActivity::class.java).apply {
                    putExtra("relay_dial", digits)
                    putExtra("relay_video", videoToggle.isChecked)
                })
            }
        }, LinearLayout.LayoutParams(-1, -2))
        dialPanel.addView(TextView(this).apply {
            text = "Your app number is " + MobileIdentityStore.format(identityStore.number) +
                ". The other side needs USSD Manager Pro running and connected to the same relay. Voice is relayed " +
                "in 20 ms encrypted frames; video is 320x240 MJPEG in the desktop app's chunk format, also relayed and encrypted."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(10), 0, 0)
        })
        renderTransport()

        val pinPanel = addSectionCard(dialerContent, "Peer identity pins",
            "A first identity key seen for a 700 number is pinned and announced. If that number later answers with a different key, calls and messages are refused until you forget the old pin here.")
        val pinRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pinInput = EditText(this).apply {
            hint = "700 123 4567"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            isSingleLine = true
        }
        pinRow.addView(pinInput, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        pinRow.addView(Button(this).apply {
            text = "Forget pin"
            isAllCaps = false
            setOnClickListener {
                val digits = MobileIdentityStore.digits(pinInput.text.toString())
                if (digits.length !in 7..15) {
                    appendRelayEvent("Enter the 700 app number whose pin you want to forget.")
                    return@setOnClickListener
                }
                val pinned = pins.pinned(digits)
                if (pinned == null) {
                    appendRelayEvent("No identity key is pinned for #$digits.")
                    return@setOnClickListener
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Forget the pinned key for #$digits?")
                    .setMessage(
                        "The current pin is ${WindowsSealedMessage.fingerprint(pinned)}.\n\n" +
                            "Only do this if you have confirmed out of band that #$digits really has a new identity key " +
                            "(for example after reinstalling the app). The next key seen will be pinned as a first sight."
                    )
                    .setPositiveButton("Forget pin") { _, _ ->
                        pins.forget(digits)
                        appendRelayEvent("Forgot the pinned identity key for #$digits. The next key seen will be pinned as a first sight.")
                    }
                    .setNegativeButton("Keep pin", null)
                    .show()
            }
        }, LinearLayout.LayoutParams(-2, -2))
        pinPanel.addView(pinRow)

        val videoPanel = addSectionCard(videoContent, "Voice and video rooms",
            "Create an invitation and share it with a friend, or join their invitation. Rooms use your configured LiveKit service; this is not 700 app-number dialling.")
        chipRow(videoPanel, listOf("Invitation rooms", "LiveKit service", "Encrypted in transit"))
        videoPanel.addView(Button(this).apply {
            text = "Open call center"
            isAllCaps = false
            primaryAction()
            setOnClickListener { startActivity(Intent(this@MainActivity, CallActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, -2))
        videoPanel.addView(Button(this).apply {
            text = "Dial a 700 app number"
            isAllCaps = false
            setOnClickListener { pageSelector(0) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        videoPanel.addView(TextView(this).apply {
            text = "A reachable LiveKit service is required. Windows-to-mobile calling has not yet been verified on real devices and independent networks."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(12), 0, 0)
        })

        val videoPaths = addSectionCard(videoContent, "Two call paths",
            "The phone uses the relay for app-number calls and LiveKit for invitation rooms. Neither path is a carrier call and neither needs mobile minutes.")
        chipRow(videoPaths, listOf("Relay · 700 numbers", "LiveKit · rooms", "No carrier minutes"))
        addKeyValue(videoPaths, "App-number calls", "Dialer → 700 number → encrypted relay")
        addKeyValue(videoPaths, "Room calls", "Invitation → LiveKit service")
        addKeyValue(videoPaths, "Video", "Camera permission asked when the call starts")

        val telephony = try {
            getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        } catch (_: Exception) {
            null
        }
        val simState = telephony?.simState ?: TelephonyManager.SIM_STATE_UNKNOWN
        val simPanel = addSectionCard(simContent, "Device & network",
            "Values an ordinary app can read without carrier access. ICCID, IMSI and modem AT commands are not exposed to apps on Android.")
        chipRow(simPanel, listOf(
            simStateLabel(simState),
            safeText { telephony?.simOperatorName } ?: "No operator",
            "Android " + (Build.VERSION.RELEASE ?: "?")
        ))
        addKeyValue(simPanel, "Manufacturer", Build.MANUFACTURER ?: "Unknown")
        addKeyValue(simPanel, "Model", Build.MODEL ?: "Unknown")
        addKeyValue(simPanel, "Android", Build.VERSION.RELEASE ?: "Unknown")
        addKeyValue(simPanel, "SIM operator", safeText { telephony?.simOperatorName } ?: "Not available")
        addKeyValue(simPanel, "Network operator", safeText { telephony?.networkOperatorName } ?: "Not available")
        addKeyValue(simPanel, "SIM state", simStateLabel(simState))

        val simLimits = addSectionCard(simContent, "Not exposed to apps",
            "Android gives ordinary apps no carrier-side identifiers. This build does not pretend otherwise, and it has no modem service.")
        chipRow(simLimits, listOf("ICCID · hidden", "IMSI · hidden", "AT commands · none"))
        addKeyValue(simLimits, "SIM serial", "Not readable without carrier privileges")
        addKeyValue(simLimits, "Subscriber ID", "Not readable without carrier privileges")
        addKeyValue(simLimits, "Modem USSD", "Windows-only; the phone routes USSD to the system dialer")

        val aboutPanel = addSectionCard(appsContent, "About this build",
            "USSD Manager Pro for Android. The Windows app exposes a much larger surface; this page states what is shared and what is not.")
        addKeyValue(aboutPanel, "Version", appVersionName())
        addKeyValue(aboutPanel, "Package", packageName)
        addKeyValue(aboutPanel, "My app number", MobileIdentityStore.format(identityStore.number))
        addKeyValue(aboutPanel, "Identity key", "Android Keystore, RSA-2048, Windows XML format")
        aboutPanel.addView(TextView(this).apply {
            text = "Not in this Android build yet: 700 app-number dialling, SIM/modem telemetry, WiFi mesh, sneakernet folder, group calls and file transfer. The app does not claim those here."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(12), 0, 0)
        })

        val quickPanel = addSectionCard(appsContent, "Quick actions",
            "Shortcuts on this device. Nothing here starts in the background; a tap is the only trigger.")
        chipRow(quickPanel, listOf("Assistant", "Laptop Tracker", "Tracker status")) { label ->
            when (label) {
                "Assistant" -> navigateToPage(7)
                "Laptop Tracker" -> openLaptopTrackerApp()
                else -> (appsContent.parent as? ScrollView)
                    ?.smoothScrollTo(0, (trackerPanel.top - dp(8)).coerceAtLeast(0))
            }
        }
        addKeyValue(quickPanel, "Assistant", "Local commands and AI chat")
        addKeyValue(quickPanel, "Laptop Tracker", "Pairing, status checks and lost mode")
        addKeyValue(quickPanel, "Tracker status", "Jumps to Device tracking above")
        appsContent.removeView(quickPanel)
        appsContent.addView(quickPanel, 2)

        val contactPanel = addSectionCard(contactsContent, "Contacts",
            "App numbers saved on this device. Phone and SIM contacts are not read — this build has no contacts permission.")
        val favorites = (preferences.getStringSet("favorite_contacts", emptySet()) ?: emptySet()).toMutableSet()
        var contactFilter = 0
        var renderContactsRef: () -> Unit = {}
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(6))
        }
        val filterLabels = listOf("All", "Favorites", "Device", "SIM")
        val filterViews = mutableListOf<TextView>()
        fun paintFilters() {
            filterViews.forEachIndexed { index, chip ->
                val active = index == contactFilter
                chip.background = ui.chipBackground(active)
                chip.setTextColor(if (active) ui.accent else ui.muted)
            }
        }
        filterLabels.forEachIndexed { index, label ->
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                typeface = ui.medium
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                contentDescription = "Filter contacts by $label"
                setOnClickListener {
                    contactFilter = index
                    paintFilters()
                    renderContactsRef()
                }
            }
            filterViews.add(chip)
            filterRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7) })
        }
        contactPanel.addView(filterRow)

        val contactsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contactPanel.addView(contactsList)
        val contactsStatus = TextView(this).apply {
            text = mobileContactsLoadError
                ?: if (mobileContacts.isEmpty()) "No app contacts saved yet." else ""
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(6), 0, dp(4))
        }
        contactPanel.addView(contactsStatus)

        fun openRelayCall(number: String, video: Boolean) {
            if (!RelayHub.connected || RelayHub.engine == null) {
                dialInput.setText(number)
                navigateToPage(0)
                Toast.makeText(
                    this@MainActivity,
                    "Connect the relay on SMS first. The number was copied to the dialer.",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            startActivity(Intent(this@MainActivity, CallActivity::class.java).apply {
                putExtra("relay_dial", MobileIdentityStore.digits(number))
                putExtra("relay_video", video)
            })
        }
        fun contactAction(iconRes: Int, description: String, tint: Int, onClick: () -> Unit): FrameLayout {
            val box = FrameLayout(this).apply {
                background = ui.rounded(ui.surface, 999)
                isClickable = true
                isFocusable = true
                contentDescription = description
                setOnClickListener { onClick() }
            }
            box.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(tint)
            }, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            return box
        }
        fun renderContacts() {
            contactsList.removeAllViews()
            paintFilters()
            if (contactFilter == 3) {
                contactsList.addView(TextView(this).apply {
                    text = "SIM contacts are not read by this build. Android would require the contacts permission and a SIM-contacts query, which this app does not request."
                    textSize = 12f
                    setTextColor(ui.muted)
                    setPadding(0, dp(8), 0, dp(8))
                })
                return
            }
            val entries = mobileContacts.entries.filter { entry ->
                when (contactFilter) {
                    1 -> favorites.contains(entry.key)
                    else -> true
                }
            }
            if (entries.isEmpty()) {
                contactsList.addView(TextView(this).apply {
                    text = if (contactFilter == 1) "No favourites yet. Tap the star on a contact." else "No app contacts saved yet."
                    textSize = 12f
                    setTextColor(ui.muted)
                    setPadding(0, dp(8), 0, dp(8))
                })
                return
            }
            entries.forEach { entry ->
                val number = entry.key
                val name = entry.value
                val isFavorite = favorites.contains(number)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ui.rounded(ui.surfaceAlt, 14)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    isClickable = true
                    contentDescription = "Message $name"
                    setOnClickListener {
                        recipientInput.setText(number)
                        navigateToPage(3)
                    }
                }
                row.addView(TextView(this).apply {
                    text = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                        .take(2).joinToString("") { it.take(1).uppercase() }
                        .ifBlank { "#" }
                    textSize = 13f
                    setTextColor(ui.onAccent)
                    typeface = ui.bold
                    gravity = Gravity.CENTER
                    background = ui.avatarBackground(name)
                }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
                val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textColumn.addView(TextView(this).apply {
                    text = name
                    textSize = 14f
                    setTextColor(ui.text)
                    typeface = ui.bold
                })
                textColumn.addView(TextView(this).apply {
                    text = MobileIdentityStore.format(number)
                    textSize = 11f
                    setTextColor(ui.muted)
                    ui.mono(this)
                })
                row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(contactAction(
                    R.drawable.ic_star,
                    if (isFavorite) "Remove favourite" else "Mark favourite",
                    if (isFavorite) ui.amber else ui.faint
                ) {
                    if (isFavorite) favorites.remove(number) else favorites.add(number)
                    preferences.edit().putStringSet("favorite_contacts", favorites).apply()
                    renderContacts()
                }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(4) })
                row.addView(contactAction(R.drawable.ic_phone, "Call $name", ui.success) {
                    openRelayCall(number, false)
                }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(4) })
                row.addView(contactAction(R.drawable.ic_chat, "Message $name", ui.accent) {
                    recipientInput.setText(number)
                    navigateToPage(3)
                }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(4) })
                row.addView(contactAction(R.drawable.ic_close, "Remove $name", ui.faint) {
                    mobileContacts.remove(number)
                    favorites.remove(number)
                    preferences.edit().putStringSet("favorite_contacts", favorites).apply()
                    saveMobileContacts(preferences)
                    renderContacts()
                    contactsStatus.text = if (mobileContacts.isEmpty()) "No app contacts saved yet." else ""
                }, LinearLayout.LayoutParams(dp(30), dp(30)))
                contactsList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }
        renderContactsRef = { renderContacts() }
        contactPanel.addView(TextView(this).apply {
            text = "ADD A CONTACT"
            textSize = 10f
            letterSpacing = 0.1f
            typeface = ui.bold
            setTextColor(ui.faint)
            setPadding(0, dp(10), 0, dp(6))
        })
        val contactNameInput = EditText(this).apply {
            hint = "Contact name"
            isSingleLine = true
        }
        contactPanel.addView(contactNameInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        val contactNumberInput = EditText(this).apply {
            hint = "700 app number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }
        contactPanel.addView(contactNumberInput, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        contactPanel.addView(Button(this).apply {
            text = "Save contact"
            isAllCaps = false
            primaryAction()
            setOnClickListener {
                val name = contactNameInput.text.toString().trim()
                val number = contactNumberInput.text.toString().trim()
                if (name.isEmpty() || !number.matches(Regex("[0-9]{4,20}"))) {
                    contactsStatus.text = "Enter a name and a 4-20 digit app number."
                    return@setOnClickListener
                }
                mobileContacts[number] = name
                saveMobileContacts(preferences)
                contactNameInput.text.clear()
                contactNumberInput.text.clear()
                contactsStatus.text = ""
                renderContacts()
            }
        }, LinearLayout.LayoutParams(-1, -2))
        renderContacts()

        val ussdPanel = addSectionCard(ussdContent, "USSD console",
            "Carrier USSD is handed to the system dialer for you to review. Android does not return the carrier's reply to this app, so the terminal records what this app actually did — not a balance or registration result.")
        lateinit var ussdStatus: TextView
        lateinit var ussdInput: EditText
        lateinit var ussdTerminal: TextView
        fun executeUssd(code: String) {
            if (!code.matches(Regex("\\*[0-9*#]+#")) && !code.matches(Regex("[0-9]{2,6}"))) {
                ussdStatus.text = "Enter a code such as *124#. Nothing was opened."
                return
            }
            try {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", code, null)))
                ussdStatus.text = "Review $code in your phone dialer. It runs only if you tap Call there."
                ussdTerminal.text = "> Handing $code to the system dialer\n" +
                    "> Waiting for you to confirm in the dialer\n\n" +
                    "No carrier response is captured: Android does not expose USSD output to ordinary apps.\n" +
                    "Copy the reply from the dialer after you submit the code if you need it."
            } catch (error: ActivityNotFoundException) {
                ussdStatus.text = "No system dialer is available: ${error.message ?: "operation unavailable"}"
                ussdTerminal.text = "> ERROR: no system dialer\n${error.message ?: "operation unavailable"}"
            }
        }
        val quickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        fun quickChip(label: String, code: String) {
            quickRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(ui.text)
                typeface = ui.medium
                background = ui.chipBackground(false)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                contentDescription = "Run $code"
                setOnClickListener {
                    ussdInput.setText(code)
                    executeUssd(code)
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        quickChip("Balance *124#", "*124#")
        quickChip("Registration *404#", "*404#")
        quickChip("Verify *400#", "*400#")
        quickChip("Care 100", "100")
        quickChip("IMEI *#06#", "*#06#")
        quickScroll.addView(quickRow)
        ussdPanel.addView(quickScroll)

        val ussdTransportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = ui.rounded(ui.surfaceAlt, 12)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        ussdTransportRow.addView(TextView(this).apply {
            text = "System dialer"
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = ui.bold
            setTextColor(ui.accent)
            background = ui.rounded(ui.surface, 9)
            setPadding(0, dp(8), 0, dp(8))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        ussdTransportRow.addView(TextView(this).apply {
            text = "MiFi Web API"
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = ui.medium
            setTextColor(ui.faint)
            isClickable = true
            setOnClickListener {
                ussdStatus.text = "MiFi HTTP USSD is Windows-only in this build. The phone uses the system dialer."
            }
            setPadding(0, dp(8), 0, dp(8))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        ussdPanel.addView(ussdTransportRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
        })

        val ussdInputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        ussdInput = EditText(this).apply {
            hint = "Example: *124#"
            isSingleLine = true
            textSize = 16f
            typeface = android.graphics.Typeface.MONOSPACE
        }
        ussdInputRow.addView(ussdInput, LinearLayout.LayoutParams(0, -2, 1f).apply {
            rightMargin = dp(8)
        })
        ussdInputRow.addView(Button(this).apply {
            text = "Send"
            isAllCaps = false
            primaryAction()
            minHeight = dp(48)
            minimumHeight = dp(48)
            setOnClickListener { executeUssd(ussdInput.text.toString().trim()) }
        }, LinearLayout.LayoutParams(-2, -2))
        ussdPanel.addView(ussdInputRow)

        ussdStatus = TextView(this).apply {
            text = "Nothing has been sent."
            textSize = 12f
            setTextColor(ui.muted)
            setPadding(0, dp(8), 0, dp(6))
        }
        ussdPanel.addView(ussdStatus)

        val terminalHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
        }
        terminalHeader.addView(TextView(this).apply {
            text = "USSD RESPONSE"
            textSize = 10f
            letterSpacing = 0.1f
            typeface = ui.bold
            setTextColor(ui.accent)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val ussdCopy = TextView(this).apply {
            text = "Copy"
            textSize = 12f
            typeface = ui.bold
            setTextColor(ui.accent)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            isClickable = true
            contentDescription = "Copy the terminal text"
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("USSD terminal", ussdTerminal.text))
                Toast.makeText(this@MainActivity, "Terminal copied.", Toast.LENGTH_SHORT).show()
            }
        }
        terminalHeader.addView(ussdCopy)
        val ussdClear = TextView(this).apply {
            text = "Clear"
            textSize = 12f
            typeface = ui.bold
            setTextColor(ui.muted)
            setPadding(dp(8), dp(4), 0, dp(4))
            isClickable = true
            contentDescription = "Clear the terminal"
            setOnClickListener { ussdTerminal.text = "Terminal cleared." }
        }
        terminalHeader.addView(ussdClear)
        ussdPanel.addView(terminalHeader)

        val terminalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.darkCard(14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        ussdTerminal = TextView(this).apply {
            text = "Ready. Enter a USSD code or tap a quick code above."
            textSize = 12f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(ui.terminalText)
            ui.mono(this)
            setTextIsSelectable(true)
        }
        terminalCard.addView(ussdTerminal)
        ussdPanel.addView(terminalCard, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        })

        val pageTitles = listOf(
            "Dialer", "Contacts", "Video Call", "SMS",
            "SIM Manager", "USSD", "Apps", "Agent"
        )
        val pages = listOf(
            dialerContent, contactsContent, videoContent, smsContent,
            simContent, ussdContent, appsContent, agentContent
        ).map { page ->
            ScrollView(this).apply {
                isFillViewport = true
                setBackgroundColor(ui.bg)
                addView(page)
            }
        }
        val pageHost = FrameLayout(this)
        pages.forEachIndexed { index, page ->
            if (index != restoredPage(state)) page.visibility = View.GONE
            pageHost.addView(page, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        appRoot.addView(pageHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val pageSubtitles = listOf(
            "Cellular and internet calling",
            "Saved app contacts on this device",
            "Voice and encrypted room invitations",
            "Secure messages, peers and relay",
            "Device and network details",
            "Carrier quick codes via the system dialer",
            "Companion bridges and utilities",
            "Local commands and AI"
        )
        var selectPage: (Int) -> Unit = {}
        val navSpecs = listOf(
            Triple(0, "Dialer", R.drawable.ic_phone),
            Triple(1, "Contacts", R.drawable.ic_contacts),
            Triple(3, "SMS", R.drawable.ic_chat),
            Triple(5, "USSD", R.drawable.ic_terminal)
        )
        val navPills = mutableListOf<View>()
        val navIcons = mutableListOf<ImageView>()
        val navLabels = mutableListOf<TextView>()
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.surface)
        }
        bottomBar.addView(ui.divider(this))
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        fun addNavItem(label: String, iconRes: Int, onClick: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(5), 0, dp(3))
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { onClick() }
            }
            val pill = View(this).apply { background = ui.navPill(false) }
            val holder = FrameLayout(this)
            holder.addView(pill, FrameLayout.LayoutParams(dp(46), dp(26), Gravity.CENTER))
            holder.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(ui.muted)
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            item.addView(holder, LinearLayout.LayoutParams(dp(54), dp(28)))
            val text = TextView(this).apply {
                this.text = label
                textSize = 10f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(ui.muted)
                typeface = ui.medium
                setPadding(0, dp(2), 0, 0)
            }
            item.addView(text)
            navRow.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
            navPills.add(pill)
            navIcons.add(holder.getChildAt(1) as ImageView)
            navLabels.add(text)
        }
        navSpecs.forEach { spec ->
            addNavItem(spec.second, spec.third) { selectPage(spec.first) }
        }
        addNavItem("More", R.drawable.ic_grid) { openMoreSheet() }
        bottomBar.addView(navRow, LinearLayout.LayoutParams(-1, -2))
        appRoot.addView(bottomBar, LinearLayout.LayoutParams(-1, -2))

        fun paintNav(index: Int) {
            val moreActive = index == 2 || index == 4 || index == 6 || index == 7
            navPills.forEachIndexed { slot, pill ->
                val active = if (slot < navSpecs.size) navSpecs[slot].first == index else moreActive
                pill.background = ui.navPill(active)
                navIcons[slot].setColorFilter(if (active) ui.accent else ui.muted)
                navLabels[slot].apply {
                    setTextColor(if (active) ui.accent else ui.muted)
                    typeface = if (active) ui.bold else ui.medium
                }
            }
        }

        fun refreshStatusDot() {
            statusDot.background = ui.circle(if (RelayHub.connected) ui.success else ui.danger)
        }

        selectPage = { index ->
            val selected = index.coerceIn(0, pages.lastIndex)
            if (selected != selectedPage) {
                pages[selectedPage].animate().cancel()
                pages[selectedPage].visibility = View.GONE
                pages[selected].visibility = View.VISIBLE
                animatePageIn(pages[selected])
            }
            selectedPage = selected
            navigationTitle.text = pageTitles[selected]
            navigationSubtitle.text = pageSubtitles[selected] + " · " +
                (if (RelayHub.connected) "Relay online" else "Relay offline")
            refreshStatusDot()
            paintNav(selected)
        }

        fun showPrivacy() {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Privacy & limits")
                .setMessage(
                    "Relay connections, calls and tracking actions start only when you choose them. " +
                        "Location is shared only after a one-time request and Android permission.\n\n" +
                        "700-number calls are relay-carried: there is no direct UDP or STUN path, so " +
                        "audio and video travel through the relay as ciphertext. Ringing in the " +
                        "background is best-effort while the app process lives. Windows sends no " +
                        "camera video without its Python helper. In-call CHAT is refused because it " +
                        "is unsealed on the signalling line.\n\n" +
                        "SIM telemetry through a modem, the WiFi mesh and the shared-folder transport " +
                        "remain Windows-only. Carrier USSD output is not returned to Android apps; the " +
                        "USSD page hands the code to the system dialer for you to review."
                )
                .setPositiveButton("Close", null)
                .show()
        }

        openMoreSheet = {
            val dialog = Dialog(this)
            val sheet = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ui.card(24)
                setPadding(dp(20), dp(10), dp(20), dp(18))
            }
            sheet.addView(View(this).apply {
                background = ui.rounded(ui.border, 999)
            }, LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            })
            sheet.addView(TextView(this).apply {
                text = "ALL MODULES"
                ui.label(this)
                setTextColor(ui.faint)
            })
            sheet.addView(TextView(this).apply {
                text = "Everything the phone build can open."
                textSize = 12f
                setTextColor(ui.muted)
                setPadding(0, dp(4), 0, dp(12))
            })
            fun moduleCard(title: String, description: String, iconRes: Int, page: Int): LinearLayout {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = ui.card(14, ui.surfaceAlt)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Open $title"
                    setOnClickListener {
                        dialog.dismiss()
                        selectPage(page)
                    }
                }
                card.addView(ImageView(this).apply {
                    setImageResource(iconRes)
                    setColorFilter(ui.accent)
                }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(10) })
                val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                text.addView(TextView(this).apply {
                    this.text = title
                    textSize = 13f
                    setTextColor(ui.text)
                    typeface = ui.bold
                })
                text.addView(TextView(this).apply {
                    this.text = description
                    textSize = 10f
                    setTextColor(ui.faint)
                })
                card.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                return card
            }
            val modules = listOf(
                Triple("Video Call", "LiveKit invitation rooms", R.drawable.ic_video),
                Triple("SIM Manager", "Readable device and network details", R.drawable.ic_cpu),
                Triple("Apps", "Tracker bridge and utilities", R.drawable.ic_grid),
                Triple("Agent", "Local commands and AI", R.drawable.ic_bot)
            )
            val pagesForModules = intArrayOf(2, 4, 6, 7)
            modules.chunked(2).forEachIndexed { rowIndex, rowItems ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                rowItems.forEachIndexed { column, module ->
                    val index = rowIndex * 2 + column
                    row.addView(
                        moduleCard(module.first, module.second, module.third, pagesForModules[index]),
                        LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (column == 0) rightMargin = dp(8)
                        }
                    )
                }
                sheet.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            actions.addView(Button(this).apply {
                text = "Configure relay"
                isAllCaps = false
                ui.secondary(this)
                minHeight = dp(44)
                minimumHeight = dp(44)
                setOnClickListener {
                    dialog.dismiss()
                    openRelaySettings()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            actions.addView(Button(this).apply {
                text = "Privacy & limits"
                isAllCaps = false
                ui.secondary(this)
                minHeight = dp(44)
                minimumHeight = dp(44)
                setOnClickListener {
                    dialog.dismiss()
                    showPrivacy()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            sheet.addView(actions, LinearLayout.LayoutParams(-1, -2))
            sheet.addView(TextView(this).apply {
                text = MobileIdentityStore.format(identityStore.number) + "  ·  v" + appVersionName()
                textSize = 10f
                setTextColor(ui.faint)
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, 0)
            })
            dialog.setContentView(sheet)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(0x00000000))
                setLayout(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setGravity(Gravity.BOTTOM)
                setDimAmount(0.45f)
            }
            animateSheetIn(dialog, sheet)
            dialog.show()
        }
        navigateToPage = { index -> selectPage(index) }
        pageSelector = { index -> selectPage(index) }

        root.addView(appRoot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        setContentView(root)
        // First launch: the number card lives on SMS, so open it rather than
        // dropping the person on a dialer with nothing to dial yet.
        selectPage(if (identityStore.firstRun) 3 else restoredPage(state))
        if (identityStore.firstRun) showIssuedNumberDialog()
    }

    private fun showIssuedNumberDialog() {
        AlertDialog.Builder(this)
            .setTitle("Your app number is ready")
            .setMessage(
                "This phone was issued " + MobileIdentityStore.format(identityStore.number) +
                    ".\n\nGive that number to the person on Windows. They can message it, and " +
                    "it will be the number this phone registers under.\n\nTo connect, open SMS, " +
                    "tap Configure to enter the relay host and port, then tap Connect. The " +
                    "number and token are already filled in for you."
            )
            .setPositiveButton("Got it", null)
            .show()
    }

    private fun confirmRegenerateNumber() {
        AlertDialog.Builder(this)
            .setTitle("Get a different number?")
            .setMessage(
                "This replaces this phone's app number and registration token. Contacts must " +
                    "use the new number, and the relay treats this phone as a new device. Do it " +
                    "only if the relay says the current number is taken, or if you want a fresh " +
                    "identity."
            )
            .setNegativeButton("Keep current", null)
            .setPositiveButton("Replace") { _, _ ->
                val fresh = identityStore.regenerate()
                if (::myNumberView.isInitialized) {
                    myNumberView.text = MobileIdentityStore.format(fresh)
                    relayNumberInput.setText(fresh)
                    relayTokenInput.setText(identityStore.token)
                    myNumberStatus.text = "New number issued: " +
                        MobileIdentityStore.format(fresh) + ". Share it with your contact."
                }
                appendRelayEvent(
                    "A new app number was issued: " + MobileIdentityStore.format(fresh) +
                        ". Reconnect to register it."
                )
            }
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_page_v4", selectedPage)
        super.onSaveInstanceState(outState)
    }

    private var selectedPage = 0
    private var pageSelector: (Int) -> Unit = {}
    private var relaySettingsAction: () -> Unit = {}
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (selectedPage != 0) {
            pageSelector(0)
        } else {
            super.onBackPressed()
        }
    }

    private fun restoredPage(state: Bundle?): Int {
        if (state == null) return 0
        if (state.containsKey("selected_page_v4")) {
            return state.getInt("selected_page_v4", 0).coerceIn(0, 7)
        }
        // Older saves used five pages: Dialer, Contacts, SMS, USSD, More.
        val old = state.getInt("selected_page_v3", state.getInt("selected_page", 0))
        return when (old) {
            1 -> 1  // Contacts
            2 -> 3  // SMS
            3 -> 5  // USSD
            4 -> 6  // More -> Apps
            else -> 0
        }
    }

    private var mobileContactsLoadError: String? = null

    private fun readMobileContacts(preferences: android.content.SharedPreferences) {
        val saved = preferences.getString("mobile_contacts", "[]") ?: "[]"
        try {
            val entries = JSONArray(saved)
            for (index in 0 until entries.length()) {
                val entry = entries.getJSONObject(index)
                val name = entry.optString("name").trim()
                val number = entry.optString("number").trim()
                if (name.isNotEmpty() && number.matches(Regex("[0-9]{4,20}")))
                    mobileContacts[number] = name
            }
        } catch (error: org.json.JSONException) {
            mobileContactsLoadError = "Saved contacts could not be read: ${error.message ?: "invalid data"}"
        }
    }

    private fun saveMobileContacts(preferences: android.content.SharedPreferences) {
        val entries = JSONArray()
        mobileContacts.forEach { (number, name) ->
            entries.put(JSONObject().put("name", name).put("number", number))
        }
        preferences.edit().putString("mobile_contacts", entries.toString()).apply()
        mobileContactsLoadError = null
    }

    private fun createPageContent(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(28))
    }

    private fun addPageHeading(parent: LinearLayout, title: String, description: String) {
        parent.addView(TextView(this).apply {
            text = title
            ui.pageTitle(this)
        })
        parent.addView(TextView(this).apply {
            text = description
            ui.body(this)
            setPadding(0, dp(6), 0, dp(18))
        })
    }

    /** Fade the page in and stagger its top-level sections, so a tab change reads as motion rather than a jump. */
    private fun animatePageIn(page: View) {
        page.animate().cancel()
        page.alpha = 0f
        page.translationY = dp(10).toFloat()
        page.animate().alpha(1f).translationY(0f).setDuration(200).start()

        val content = (page as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        val count = minOf(content.childCount, 10)
        for (index in 0 until count) {
            val child = content.getChildAt(index)
            child.animate().cancel()
            child.alpha = 0f
            child.translationY = dp(12).toFloat()
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(28L * index)
                .setDuration(230)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .start()
        }
    }

    /** Slides a bottom sheet up from the navigation bar instead of letting it pop in. */
    private fun animateSheetIn(dialog: Dialog, content: View) {
        dialog.setOnShowListener {
            content.post {
                content.translationY = (content.height + dp(16)).toFloat()
                content.animate()
                    .translationY(0f)
                    .setDuration(240)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
        }
    }

    /**
     * One horizontally scrolling row of pill labels. Pass an [onClick] only for
     * chips that do something; informational chips stay non-clickable so they
     * do not look like dead buttons.
     */
    private fun chipRow(
        parent: LinearLayout,
        labels: List<String>,
        onClick: ((String) -> Unit)? = null
    ): LinearLayout {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        labels.forEach { label ->
            row.addView(TextView(this).apply {
                text = label
                textSize = 11f
                typeface = ui.medium
                setTextColor(if (onClick == null) ui.muted else ui.text)
                background = ui.chipBackground(false)
                setPadding(dp(11), dp(6), dp(11), dp(6))
                if (onClick != null) {
                    isClickable = true
                    isFocusable = true
                    contentDescription = label
                    setOnClickListener { onClick(label) }
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7) })
        }
        scroll.addView(row)
        parent.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })
        return row
    }


    private fun roundedSurface(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    private fun Button.primaryAction() {
        ui.primary(this)
    }

    private fun openLaptopTrackerApp() {
        try {
            val installed = packageManager.getLaunchIntentForPackage(LAPTOP_TRACKER_PACKAGE)
            if (installed != null) {
                appsStatusView.text = "Laptop Tracker is installed. Opening it now."
                startActivity(installed)
                return
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !packageManager.canRequestPackageInstalls()) {
                appsStatusView.text =
                    "Allow USSD Manager Pro to install apps in Android settings, then return and tap Open Laptop Tracker."
                startActivity(Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                ))
                return
            }

            val destination = java.io.File(cacheDir, "apps/laptop-tracker.apk")
            destination.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs()) {
                    throw java.io.IOException("Could not create the temporary installer directory.")
                }
            }
            assets.open(LAPTOP_TRACKER_APK_ASSET).use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", destination)
            val installer = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
                clipData = android.content.ClipData.newRawUri("Laptop Tracker installer", uri)
            }
            appsStatusView.text =
                "Laptop Tracker is not installed. Confirm installation in Android's package installer."
            startActivity(installer)
        } catch (error: Exception) {
            val message = "Could not open or install Laptop Tracker: ${error.message ?: "unknown error"}"
            if (::appsStatusView.isInitialized) appsStatusView.text = message
        }
    }

    companion object {
        private const val LAPTOP_TRACKER_PACKAGE = "com.find.tracker"
        private const val LAPTOP_TRACKER_APK_ASSET = "laptop-tracker.apk"
        private const val DEFAULT_TRACKER_SERVICE_URL = "https://laptop-tracker-k9vi.onrender.com"
    }

    private fun addSectionCard(parent: LinearLayout, title: String, description: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = ui.card(20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
        card.addView(TextView(this).apply {
            text = title
            ui.sectionTitle(this)
        })
        card.addView(TextView(this).apply {
            text = description
            ui.body(this)
            setPadding(0, dp(5), 0, dp(10))
        })
        parent.addView(card)
        return card
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun safeText(read: () -> String?): String? =
        try {
            read()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    private fun simStateLabel(state: Int): String = when (state) {
        TelephonyManager.SIM_STATE_READY -> "Ready"
        TelephonyManager.SIM_STATE_ABSENT -> "No SIM"
        TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN required"
        TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK required"
        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network locked"
        TelephonyManager.SIM_STATE_NOT_READY -> "Not ready"
        TelephonyManager.SIM_STATE_PERM_DISABLED -> "Permanently disabled"
        TelephonyManager.SIM_STATE_CARD_IO_ERROR -> "Card I/O error"
        else -> "Unknown"
    }

    private fun appVersionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "Unknown"
    } catch (_: Exception) {
        "Unknown"
    }

    private fun addKeyValue(parent: LinearLayout, label: String, value: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(ui.muted)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(ui.text)
            gravity = Gravity.END
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(-2, -2))
        parent.addView(row)
    }

    private fun addTrackerButton(
        parent: LinearLayout,
        label: String,
        request: (TrackerClient, String, String) -> TrackerReply
    ) {
        val button = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { runTrackerAction(label, request) }
        }
        trackerButtons.add(button)
        parent.addView(button)
    }

    private fun runTrackerAction(
        action: String,
        request: (TrackerClient, String, String) -> TrackerReply
    ) {
        runTrackerAction(
            action,
            trackerUrlInput.text.toString().trim(),
            trackerPairInput.text.toString().trim(),
            trackerDeviceInput.text.toString().trim(),
            request
        )
    }

    private fun runTrackerAction(
        action: String,
        server: String,
        pair: String,
        device: String,
        request: (TrackerClient, String, String) -> TrackerReply
    ) {
        if (trackerBusy) return
        val needsPair = action == "Verify pairing"
        val needsDevice = action == "Send status-only check-in" ||
            action == "Refresh status" ||
            action == "Share current location once" ||
            action == "Enable lost mode" || action == "Disable lost mode" ||
            action == "Disconnect paired device"
        val uri = try { URI(server) } catch (_: Exception) { null }
        if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() ||
            !uri.userInfo.isNullOrEmpty()) {
            showTrackerResult("Enter a valid HTTPS tracker URL.", "")
            return
        }
        if (needsPair && pair.isBlank()) {
            showTrackerResult("Enter the pairing code first.", "")
            return
        }
        val credentials = try {
            trackerCredentials.load()
        } catch (error: Exception) {
            showTrackerResult("Could not read the saved device credential.", error.message ?: "")
            return
        }
        val needsCredential = needsDevice
        if (needsCredential && credentials == null) {
            showTrackerResult("Pair this device before requesting authenticated tracker actions.", "")
            return
        }
        if (needsDevice && (device.isBlank() || credentials?.deviceId != device)) {
            showTrackerResult("The device ID must match this device's saved pairing.", "")
            return
        }

        getSharedPreferences("assistant", MODE_PRIVATE).edit()
            .putString("tracker_url", server)
            .putString("tracker_device_id", device)
            .apply()
        trackerBusy = true
        trackerButtons.forEach { it.isEnabled = false }
        showTrackerResult("$action in progress...", "")
        Thread({
            val reply = try {
                val client = TrackerClient(server, if (needsCredential) credentials?.token else null)
                request(client, pair, device).also {
                    if (it.ok && (action == "Generate pairing code" || action == "Verify pairing")) {
                        val payload = JSONObject(it.body)
                        val savedId = payload.getString("deviceId")
                        val savedToken = payload.getString("deviceToken")
                        trackerCredentials.save(savedId, savedToken)
                        runOnUiThread {
                            trackerDeviceInput.setText(savedId)
                            getSharedPreferences("assistant", MODE_PRIVATE).edit()
                                .putString("tracker_device_id", savedId)
                                .apply()
                            if (action == "Generate pairing code") {
                                trackerPairInput.setText(payload.getString("pairCode"))
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                TrackerReply(false, 0, error.message ?: "Tracker request failed.")
            }
            runOnUiThread {
                trackerBusy = false
                trackerButtons.forEach { it.isEnabled = true }
                val heading = "$action ${if (reply.ok) "completed" else "failed"}" +
                    if (reply.status > 0) " (HTTP ${reply.status})." else "."
                showTrackerResult(heading, trackerDisplayBody(reply.body))
                if (action == "Refresh status" && reply.ok) {
                    renderTrackerLocations(reply.body)
                }
            }
        }, "ussd-tracker-action").start()
    }

    private fun renderTrackerLocations(body: String) {
        trackerMapLinks.removeAllViews()
        try {
            val devices = JSONObject(body).optJSONArray("devices")
            val points = mutableListOf<Triple<String, Double, Double>>()
            var found = 0
            if (devices != null) {
                for (index in 0 until devices.length()) {
                    val device = devices.optJSONObject(index) ?: continue
                    val location = device.optJSONObject("location") ?: continue
                    val lat = location.optDouble("lat", Double.NaN)
                    val lng = location.optDouble("lng", Double.NaN)
                    if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
                    val deviceId = device.optString("deviceId", "paired device")
                    val updatedAt = location.optLong("updatedAt", 0L)
                    val status = if (device.optBoolean("online", false)) "online" else "offline"
                    val lost = if (device.optBoolean("isLost", false)) " · marked lost" else ""
                    val timestamp = if (updatedAt > 0L) {
                        " · last report ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(updatedAt))}"
                    } else ""
                    trackerMapLinks.addView(TextView(this).apply {
                        text = "$deviceId · $status$lost$timestamp\n${"%.6f".format(java.util.Locale.US, lat)}, ${"%.6f".format(java.util.Locale.US, lng)}"
                        setTextColor(ui.muted)
                        setPadding(0, dp(8), 0, dp(4))
                    })
                    points.add(Triple(deviceId, lat, lng))
                    trackerMapLinks.addView(Button(this).apply {
                        text = "Open last reported location in Maps"
                        isAllCaps = false
                        setOnClickListener {
                            val label = Uri.encode(deviceId)
                            val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng($label)")
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, uri))
                            } catch (error: android.content.ActivityNotFoundException) {
                                showTrackerResult("No map app is installed.", error.message ?: "")
                            }
                        }
                    })
                    found++
                }
            }
            if (points.size > 1) {
                val currentId = trackerDeviceInput.text.toString().trim()
                val origin = points.firstOrNull { it.first == currentId } ?: points[0]
                val destination = points.firstOrNull { it.first != origin.first }
                    ?: points.getOrNull(1)
                if (destination != null) {
                    val url = "https://www.google.com/maps/dir/?api=1&origin=${origin.second},${origin.third}" +
                        "&destination=${destination.second},${destination.third}"
                    trackerMapLinks.addView(Button(this).apply {
                        text = "Compare this device and a paired device in Maps"
                        isAllCaps = false
                        setOnClickListener {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (error: android.content.ActivityNotFoundException) {
                                showTrackerResult("No map app or browser is installed.", error.message ?: "")
                            }
                        }
                    }, 0)
                }
            }
            if (found == 0) {
                trackerMapLinks.addView(TextView(this).apply {
                    text = "No paired-device location has been reported. The device must share a location while it is available."
                    setTextColor(ui.muted)
                    setPadding(0, dp(8), 0, dp(4))
                })
            }
        } catch (error: Exception) {
            showTrackerResult("Could not read paired-device location data.", error.message ?: "")
        }
    }

    private fun requestLocationCheckin() {
        if (trackerBusy || locationListener != null) return
        val server = trackerUrlInput.text.toString().trim()
        val device = trackerDeviceInput.text.toString().trim()
        val uri = try { URI(server) } catch (_: Exception) { null }
        if (uri == null || uri.scheme != "https" || uri.host.isNullOrBlank() ||
            !uri.userInfo.isNullOrEmpty()) {
            showTrackerResult("Enter a valid HTTPS tracker URL.", "")
            return
        }
        if (device.isBlank()) {
            showTrackerResult("Enter the device ID first.", "")
            return
        }
        val credentials = try { trackerCredentials.load() } catch (error: Exception) {
            showTrackerResult("Could not read the saved device credential.", error.message ?: "")
            return
        }
        if (credentials == null || credentials.deviceId != device) {
            showTrackerResult("Pair this device before sharing a location.", "")
            return
        }
        getSharedPreferences("assistant", MODE_PRIVATE).edit()
            .putString("tracker_url", server)
            .putString("tracker_device_id", device)
            .apply()
        locationTargetUrl = server
        locationTargetDeviceId = device
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                requestLocationPermission
            )
            return
        }
        startOneTimeLocationRequest()
    }

    @Suppress("DEPRECATION")
    private fun startOneTimeLocationRequest() {
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = try {
            val providers = if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED) {
                listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            } else {
                listOf(LocationManager.NETWORK_PROVIDER)
            }
            providers
                .filter { manager.isProviderEnabled(it) }
        } catch (error: Exception) {
            locationTargetUrl = ""
            locationTargetDeviceId = ""
            showTrackerResult("Could not check location providers: ${error.message}", "")
            return
        }
        if (providers.isEmpty()) {
            locationTargetUrl = ""
            locationTargetDeviceId = ""
            showTrackerResult("Location is unavailable. Turn on a location provider and try again.", "")
            return
        }

        showTrackerResult("Waiting for one location fix. Nothing is shared until the fix is sent.", "")
        locationButton.isEnabled = false
        trackerButtons.forEach { it.isEnabled = false }
        val handler = mainHandler
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val targetUrl = locationTargetUrl
                val targetDevice = locationTargetDeviceId
                finishOneTimeLocationRequest(manager, handler, this)
                locationTargetUrl = ""
                locationTargetDeviceId = ""
                runTrackerAction("Share current location once", targetUrl, "", targetDevice) { client, _, device ->
                    client.heartbeat(
                        device, location.latitude, location.longitude,
                        "ussd-app-user-approved-${location.provider ?: "device"}"
                    )
                }
            }

            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) { }
            override fun onProviderEnabled(provider: String) { }
            override fun onProviderDisabled(provider: String) { }
        }
        locationListener = listener
        locationTimeout = Runnable {
            finishOneTimeLocationRequest(manager, handler, listener)
            showTrackerResult("No location fix arrived within 30 seconds. Nothing was shared.", "")
        }
        try {
            for (provider in providers) {
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
            handler.postDelayed(locationTimeout!!, 30000)
        } catch (error: SecurityException) {
            finishOneTimeLocationRequest(manager, handler, listener)
            showTrackerResult("Location permission is unavailable. Nothing was shared.", error.message ?: "")
        } catch (error: Exception) {
            finishOneTimeLocationRequest(manager, handler, listener)
            showTrackerResult("Could not request a location fix: ${error.message}", "")
        }
    }

    @Suppress("DEPRECATION")
    private fun finishOneTimeLocationRequest(
        manager: LocationManager,
        handler: Handler,
        listener: LocationListener
    ) {
        if (locationListener !== listener) return
        locationListener = null
        locationTimeout?.let { handler.removeCallbacks(it) }
        locationTimeout = null
        locationTargetUrl = ""
        locationTargetDeviceId = ""
        try {
            manager.removeUpdates(listener)
        } catch (_: SecurityException) {
            // Permission may have been revoked while the one-shot request was active.
        }
        if (::locationButton.isInitialized) locationButton.isEnabled = true
        if (!trackerBusy) trackerButtons.forEach { it.isEnabled = true }
    }

    private fun showTrackerResult(status: String, body: String) {
        if (::trackerStatusView.isInitialized) trackerStatusView.text = status
        if (::trackerOutputView.isInitialized) {
            trackerOutputView.text = if (body.length > 6000) body.take(6000) + "\n[response truncated]" else body
        }
    }

    private fun trackerDisplayBody(body: String): String {
        return try {
            val payload = JSONObject(body)
            if (payload.has("deviceToken")) {
                payload.put("deviceToken", "[stored securely]")
            }
            payload.toString(2)
        } catch (_: Exception) {
            if (body.contains("\"deviceToken\"")) "Credential response stored securely; details hidden." else body
        }
    }

    private fun connectRelay() {
        val host = relayHostInput.text.toString().trim()
        val port = relayPortInput.text.toString().toIntOrNull()
        val typedNumber = relayNumberInput.text.toString()
        val number = identityStore.adoptNumber(typedNumber)
        if (MobileIdentityStore.digits(typedNumber) != number) {
            relayNumberInput.setText(number)
            appendRelayEvent(
                "Kept the number issued to this phone (" +
                    MobileIdentityStore.format(number) +
                    "). Tap NEW NUMBER in the SMS panel to change it."
            )
        }
        val token = relayTokenInput.text.toString().trim().ifBlank { identityStore.token }
        if (host.isBlank() || port == null || port !in 1..65535) {
            appendRelayEvent("Enter the relay host and a valid TCP port in Configure.")
            Toast.makeText(this, "Enter the relay host and port in Configure first.", Toast.LENGTH_LONG).show()
            relaySettingsAction()
            return
        }
        identityStore.saveRelay(host, port)
        if (relayTokenInput.text.toString().isBlank()) relayTokenInput.setText(identityStore.token)
        val generation = ++relayConnectGeneration
        RelayHub.reset()
        appendRelayEvent("Connecting to $host:$port as #$number...")
        Thread({
            try {
                val session = RelayConnector.open(
                    this,
                    host,
                    port,
                    token,
                    number,
                    pins,
                    onLog = { event ->
                        runOnUiThread {
                            if (generation == relayConnectGeneration) appendRelayEvent(event)
                        }
                    }
                )
                runOnUiThread {
                    if (generation == relayConnectGeneration) {
                        RelayHub.install(session, pins)
                        appendRelayEvent("Ready to call: dial a 700 app number from the Dialer page.")
                        startRelayService()
                    } else {
                        session.engine.shutdown()
                        runCatching { session.client.close() }
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (generation == relayConnectGeneration) {
                        RelayHub.connected = false
                        appendRelayEvent("Secure relay connection failed: ${error.message ?: "unknown error"}")
                    }
                }
            }
        }, "ussd-mobile-connect").start()
    }

    private fun startRelayService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestNotifications)
        }
        try {
            RelayService.start(this)
            appendRelayEvent("Background ringing is on while Android keeps this app alive; the notification says so and can be used to disconnect.")
        } catch (error: Exception) {
            RelayService.requested = false
            appendRelayEvent("Background ringing could not be started: ${error.message ?: "foreground service refused"}")
        }
    }

    override fun onResume() {
        super.onResume()
        RelayHub.uiVisible = true
    }

    override fun onPause() {
        RelayHub.uiVisible = false
        super.onPause()
    }

    private fun sendSecureMessage() {
        val to = recipientInput.text.toString().trim()
        val text = chatInput.text.toString()
        val session = RelayHub.messaging
        if (session == null) {
            appendRelayEvent("Connect to a relay before sending a message.")
            return
        }
        Thread({
            try {
                session.sendChat(to, text)
                runOnUiThread { chatInput.text.clear() }
            } catch (error: Exception) {
                runOnUiThread {
                    appendRelayEvent("Secure message was not sent: ${error.message ?: "unknown error"}")
                }
            }
        }, "ussd-mobile-send").start()
    }

    private fun appendRelayEvent(event: String) {
        if (!::relayEventsView.isInitialized) return
        val updated = relayEventsView.text.toString() + "\n" + event
        relayEventsView.text = if (updated.length > 20000) updated.takeLast(20000) else updated
        if (::relayEventsLog.isInitialized) {
            relayEventsLog.post { relayEventsLog.fullScroll(View.FOCUS_DOWN) }
        }
        if (::smsStatusPill.isInitialized) {
            val online = RelayHub.connected
            smsStatusPill.text = if (online) "ONLINE" else "OFFLINE"
            smsStatusPill.setTextColor(if (online) ui.success else ui.danger)
            if (::statusDot.isInitialized) {
                statusDot.background = ui.circle(if (online) ui.success else ui.danger)
            }
        }
    }

    private fun requestVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestAudioPermission)
            return
        }
        launchSpeechInput()
    }

    private fun launchSpeechInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say ${agent.wakeName}, then a command")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        try {
            startActivityForResult(intent, requestSpeechInput)
        } catch (_: android.content.ActivityNotFoundException) {
            showReply(AgentReply("No compatible speech recognition service is installed."))
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestAudioPermission) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                launchSpeechInput()
            } else {
                showReply(AgentReply("Microphone permission was denied. Voice input was not started."))
            }
        } else if (requestCode == requestLocationPermission) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                startOneTimeLocationRequest()
            } else {
                locationTargetUrl = ""
                locationTargetDeviceId = ""
                showTrackerResult("Location permission was denied. Nothing was read or shared.", "")
            }
        } else if (requestCode == requestNotifications) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            appendRelayEvent(
                if (granted) "Call notifications are allowed; incoming calls can ring with this screen closed."
                else "Notifications are off, so an incoming call cannot show its Answer prompt while the app is in the background. Allow notifications in Android settings."
            )
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != requestSpeechInput) return
        val recognized = if (resultCode == RESULT_OK) {
            data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else null
        if (recognized.isNullOrBlank()) {
            showReply(AgentReply("No speech command was recognized."))
        } else {
            val prompt = agent.aiPromptForVoice(recognized)
            if (prompt != null) {
                askAi(prompt, speakResponse = true)
            } else {
                showReply(agent.handleVoice(recognized), speakResponse = true)
            }
        }
    }

    private fun askAi(prompt: String, speakResponse: Boolean = false) {
        val shouldSpeak = speakResponse ||
            (::speakRepliesToggle.isInitialized && speakRepliesToggle.isChecked)
        if (prompt.isBlank()) {
            showReply(AgentReply("Enter a question or say a question after the wake name."))
            return
        }
        if (!ai.hasApiKey()) {
            showReply(AgentReply("Add a Gemini API key above. No shared or bundled API key is provided."))
            return
        }
        responseView.text = "Contacting ${GeminiAssistant.DEFAULT_MODEL}…"
        ai.ask(prompt) { result ->
            runOnUiThread {
                result.fold(
                    onSuccess = { answer -> showReply(AgentReply(answer), shouldSpeak) },
                    onFailure = { error ->
                        showReply(AgentReply("AI request failed: ${error.message ?: "unknown provider error"}"))
                    }
                )
            }
        }
    }

    private fun showReply(reply: AgentReply, speakResponse: Boolean = false) {
        responseView.text = reply.text
        appendAgentBubble(reply.text, false)
        val shouldSpeak = speakResponse || reply.speech != null ||
            (::speakRepliesToggle.isInitialized && speakRepliesToggle.isChecked)
        if (shouldSpeak) {
            speak(reply.speech ?: reply.text)
        }
    }

    /** Appends one transcript bubble and keeps the newest line in view. */
    private fun appendAgentBubble(text: String, fromUser: Boolean) {
        if (!::agentTranscript.isInitialized) return
        val bubble = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(if (fromUser) ui.onAccent else ui.text)
            background = ui.rounded(if (fromUser) ui.accent else ui.surfaceAlt, 14)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setTextIsSelectable(true)
            maxWidth = dp(290)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (fromUser) Gravity.END else Gravity.START
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(bubble, LinearLayout.LayoutParams(-2, -2))
        row.alpha = 0f
        row.translationY = dp(10).toFloat()
        agentTranscript.addView(row, LinearLayout.LayoutParams(-1, -2))
        row.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
        agentScroll.post { agentScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun speak(text: String) {
        if (!speechReady) {
            pendingSpeech = text
            return
        }
        val result = speech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ussd-agent-response")
        if (result != TextToSpeech.SUCCESS && ::responseView.isInitialized) {
            responseView.text = "The installed text-to-speech service could not speak this response."
        }
    }

    override fun onInit(status: Int) {
        speechReady = status == TextToSpeech.SUCCESS
        if (speechReady) {
            val languageStatus = speech?.setLanguage(Locale.getDefault())
            if (languageStatus == TextToSpeech.LANG_MISSING_DATA ||
                languageStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                speechReady = false
                if (::responseView.isInitialized) {
                    responseView.text = "Text-to-speech is not available for the device language."
                }
                return
            }
            pendingSpeech?.let {
                pendingSpeech = null
                speak(it)
            }
        } else if (::responseView.isInitialized) {
            responseView.text = "The installed text-to-speech service could not be initialized."
        }
    }

    // ---- relay call events (RelayHub.Listener) ----

    override fun onCallState(state: String) {
        appendRelayEvent(state)
    }

    override fun onCallEnded(reason: String) {
        callDialogShowing = false
        callDialog?.dismiss()
        callDialog = null
        appendRelayEvent(reason)
    }

    override fun onCallMissed(from: String, video: Boolean) {
        callDialogShowing = false
        callDialog?.dismiss()
        callDialog = null
        appendRelayEvent("Missed ${if (video) "video " else ""}call from #$from.")
    }

    override fun onRelayLost(reason: String) {
        callDialogShowing = false
        callDialog?.dismiss()
        callDialog = null
        appendRelayEvent(reason)
    }

    override fun onIncoming(from: String, video: Boolean, verified: Boolean) {
        if (isFinishing || callDialogShowing) return
        callDialogShowing = true
        val kind = if (video) "video call" else "voice call"
        val trust = if (verified) {
            "The invitation carries a valid signature for #$from, checked against the identity key pinned for that number."
        } else {
            "WARNING: this invitation is not signed by #$from's identity key."
        }
        val device = if (video) "the microphone and camera are used only for the call" else "the microphone is used only for the call"
        val dialog = AlertDialog.Builder(this)
            .setTitle("Incoming encrypted $kind")
            .setMessage("#$from is calling.\n\n$trust\n\nAnswering opens the call screen; $device.")
            .setPositiveButton("Answer") { _, _ ->
                callDialogShowing = false
                callDialog = null
                startActivity(Intent(this@MainActivity, CallActivity::class.java).apply {
                    putExtra("relay_accept", true)
                    putExtra("relay_video", video)
                })
            }
            .setNegativeButton("Decline") { _, _ ->
                callDialogShowing = false
                callDialog = null
                RelayHub.engine?.reject()
            }
            .setOnCancelListener {
                callDialogShowing = false
                callDialog = null
                RelayHub.engine?.reject()
            }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        callDialog = dialog
    }

    override fun onDestroy() {
        relayConnectGeneration++
        RelayHub.removeListener(this)
        RelayHub.uiVisible = false
        val activeLocationListener = locationListener
        if (activeLocationListener != null) {
            val manager = getSystemService(LOCATION_SERVICE) as LocationManager
            finishOneTimeLocationRequest(manager, mainHandler, activeLocationListener)
        }
        if (isFinishing) {
            if (!RelayService.requested) {
                RelayHub.reset()
            }
        }
        speech?.stop()
        speech?.shutdown()
        speech = null
        dialTone?.release()
        dialTone = null
        super.onDestroy()
    }
}
