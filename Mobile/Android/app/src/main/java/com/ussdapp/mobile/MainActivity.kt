package com.ussdapp.mobile

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.json.JSONArray
import com.ussdapp.relay.AgentReply
import com.ussdapp.relay.AndroidRelayIdentity
import com.ussdapp.relay.GeminiAssistant
import com.ussdapp.relay.MobileAgent
import com.ussdapp.relay.MobileIdentityStore
import com.ussdapp.relay.MobileMessagingSession
import com.ussdapp.relay.PeerKeyPins
import com.ussdapp.relay.RelayCallEngine
import com.ussdapp.relay.RelayClient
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
    private lateinit var relayEventsView: TextView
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
    private var messaging: MobileMessagingSession? = null
    private var callDialogShowing = false
    private val mobileContacts = LinkedHashMap<String, String>()
    @Volatile private var relayConnectGeneration = 0
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var pendingSpeech: String? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val preferences = getSharedPreferences("assistant", MODE_PRIVATE)
        identityStore = MobileIdentityStore(this)
        RelayHub.addListener(this)
        // A rotation recreates this activity but must not tear down the relay
        // or an in-progress call, so re-adopt the shared session.
        if (RelayHub.connected) messaging = RelayHub.messaging
        readMobileContacts(preferences)
        agent = MobileAgent(preferences.getString("wake_name", "Ussd") ?: "Ussd")
        ai = GeminiAssistant(this)
        speech = TextToSpeech(this, this)

        window.statusBarColor = Color.rgb(15, 23, 42)
        window.navigationBarColor = Color.rgb(15, 23, 42)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(15, 23, 42))
        }
        val appRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(15, 23, 42))
        }
        // The drawer is assigned after the page list exists; the app bar only
        // needs a stable name to call.
        var openDrawer: () -> Unit = {}
        val appBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(14), dp(10))
            setBackgroundColor(Color.rgb(30, 41, 59))
        }
        appBar.addView(Button(this).apply {
            text = "\u2630"
            isAllCaps = false
            textSize = 20f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setTextColor(Color.rgb(226, 232, 240))
            background = roundedSurface(Color.rgb(51, 65, 85), dp(10))
            contentDescription = "Open navigation"
            setOnClickListener { openDrawer() }
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10) })
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(TextView(this).apply {
            text = "\u25C9"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundedSurface(Color.rgb(59, 130, 246), dp(12))
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
        val brandTitle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brandTitle.addView(TextView(this).apply {
            text = "USSD MANAGER PRO"
            textSize = 9f
            setTextColor(Color.rgb(96, 165, 250))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = 0.08f
        })
        val navigationTitle = TextView(this).apply {
            text = "Dialer"
            textSize = 15f
            setTextColor(Color.rgb(226, 232, 240))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        brandTitle.addView(navigationTitle)
        brandTitle.addView(TextView(this).apply {
            text = "My number " + MobileIdentityStore.format(identityStore.number)
            textSize = 10f
            setTextColor(Color.rgb(148, 163, 184))
        })
        brand.addView(brandTitle)
        appBar.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        appBar.addView(Button(this).apply {
            text = "Video"
            isAllCaps = false
            textSize = 12f
            primaryAction()
            contentDescription = "Open calls, video, chat and file transfer"
            setOnClickListener {
                startActivity(Intent(this@MainActivity, CallActivity::class.java))
            }
        })
        appRoot.addView(appBar)

        val dialerContent = createPageContent()
        val contactsContent = createPageContent()
        val videoContent = createPageContent()
        val smsContent = createPageContent()
        val simContent = createPageContent()
        val ussdContent = createPageContent()
        val appsContent = createPageContent()
        val agentContent = createPageContent()
        addPageHeading(dialerContent, "Dialer", "Cellular and internet calling. This phone can hand a carrier number to the system dialer; dialing a Windows 700 app number is not available yet.")
        addPageHeading(contactsContent, "Contacts", "Save app numbers on this device. No phone contacts are read.")
        addPageHeading(videoContent, "Video Call", "Voice and encrypted internet rooms. Create an invitation for a friend, or join theirs.")
        addPageHeading(smsContent, "SMS", "Messages, LAN peers and sealed relay chat. This is not carrier SMS.")
        addPageHeading(simContent, "SIM Manager", "Device and network details an ordinary app can read. Carrier-only identifiers are not exposed by Android.")
        addPageHeading(ussdContent, "USSD", "On supported Android phones, open the system dialer with a code for you to review and submit.")
        addPageHeading(appsContent, "Apps", "Companion bridges, Laptop Tracker and utilities.")
        addPageHeading(agentContent, "Agent", "Your local and AI assistant.")

        var navigateToPage: (Int) -> Unit = {}
        val agentPanel = addSectionCard(agentContent, "Agent workspace",
            "Ask a question or run a local assistant command. Requests are sent only when you submit them; this assistant cannot control devices.")
        wakeNameInput = EditText(this).apply {
            hint = "Voice wake name"
            setText(agent.wakeName)
            isSingleLine = true
        }
        val wakeNameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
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

        commandInput = EditText(this).apply {
            hint = "Type /agent help or enter a local command"
            isSingleLine = true
        }
        agentPanel.addView(commandInput)
        val commandActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        commandActions.addView(Button(this).apply {
            text = "Run command"
            isAllCaps = false
            primaryAction()
            setOnClickListener {
                val value = commandInput.text.toString()
                val prompt = agent.aiPromptForText(value)
                if (prompt != null) askAi(prompt) else showReply(agent.handleText(value))
                commandInput.text.clear()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        commandActions.addView(Button(this).apply {
            text = "Speak command"
            isAllCaps = false
            setOnClickListener { requestVoiceInput() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        agentPanel.addView(commandActions)
        responseView = TextView(this).apply {
            text = "Ready. Try /agent help."
            textSize = 15f
            setTextColor(Color.rgb(226, 232, 240))
            setPadding(0, dp(10), 0, dp(8))
            setTextIsSelectable(true)
            background = GradientDrawable().apply {
                setColor(Color.rgb(15, 23, 42))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.rgb(51, 65, 85))
            }
        }
        agentPanel.addView(responseView)
        agentPanel.addView(Button(this).apply {
            text = "Speak response"
            isAllCaps = false
            setOnClickListener { speak(responseView.text.toString()) }
        })
        val speakReplies = CheckBox(this).apply {
            text = "Read AI responses aloud"
            isChecked = preferences.getBoolean("speak_replies", false)
            setTextColor(Color.rgb(148, 163, 184))
            setOnCheckedChangeListener { _, checked ->
                preferences.edit().putBoolean("speak_replies", checked).apply()
            }
        }
        speakRepliesToggle = speakReplies
        agentPanel.addView(speakReplies)
        val providerPanel = addSectionCard(agentContent, "AI provider",
            "Use your own API key. It is stored on this device and sent only when you submit an AI prompt.")
        providerPanel.addView(TextView(this).apply {
            text = "AI model: ${GeminiAssistant.DEFAULT_MODEL}\nPrompts are sent to Google only when you ask. " +
                "A provider API key is required; any free quota is controlled by the provider."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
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
            setTextColor(Color.rgb(148, 163, 184))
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

        val identityPanel = addSectionCard(smsContent, "My app number",
            "This phone was issued the number below on first launch. It is the address a Windows contact messages or dials; share it. You do not have to invent a number or a token.")
        myNumberView = TextView(this).apply {
            text = MobileIdentityStore.format(identityStore.number)
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextIsSelectable(true)
            setPadding(0, dp(2), 0, dp(8))
        }
        identityPanel.addView(myNumberView)
        val identityActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        identityActions.addView(Button(this).apply {
            text = "Copy number"
            isAllCaps = false
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("App number", identityStore.number))
                Toast.makeText(this@MainActivity, "App number copied.", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        identityActions.addView(Button(this).apply {
            text = "Share number"
            isAllCaps = false
            setOnClickListener {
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
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        identityPanel.addView(identityActions)
        myNumberStatus = TextView(this).apply {
            text = "Stored on this device. A relay registration token was generated with it; the app fills that in for you."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(8), 0, dp(6))
        }
        identityPanel.addView(myNumberStatus)
        identityPanel.addView(Button(this).apply {
            text = "Get a different number"
            isAllCaps = false
            setOnClickListener { confirmRegenerateNumber() }
        })

        val relayPanel = addSectionCard(smsContent, "Relay connection",
            "Compatible with the Windows ECHATK format. The app contacts your relay only when you tap Connect. TLS certificate and hostname validation stay enabled.")
        relayHostInput = EditText(this).apply {
            hint = "Relay hostname or IP"
            isSingleLine = true
            setText(identityStore.relayHost)
        }
        relayPanel.addView(relayHostInput)
        relayPortInput = EditText(this).apply {
            hint = "Relay TCP port"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            if (identityStore.relayPort in 1..65535)
                setText(identityStore.relayPort.toString())
        }
        relayPanel.addView(relayPortInput)
        relayNumberInput = EditText(this).apply {
            hint = "Your app number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setText(identityStore.number)
        }
        relayPanel.addView(relayNumberInput)
        relayTokenInput = EditText(this).apply {
            hint = "Relay registration token (generated)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            setText(identityStore.token)
        }
        relayPanel.addView(relayTokenInput)
        relayPanel.addView(TextView(this).apply {
            text = "The number and token above were issued to this phone. Leave them as they are unless the relay says the number is already taken."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(2), 0, dp(4))
        })
        relayPanel.addView(Button(this).apply {
            text = "Connect to relay (TLS)"
            isAllCaps = false
            primaryAction()
            setOnClickListener { connectRelay() }
        })
        recipientInput = EditText(this).apply {
            hint = "Recipient app number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }
        relayPanel.addView(recipientInput)
        chatInput = EditText(this).apply {
            hint = "Secure message"
            minLines = 2
            maxLines = 4
        }
        relayPanel.addView(chatInput)
        relayPanel.addView(Button(this).apply {
            text = "Send encrypted message"
            isAllCaps = false
            primaryAction()
            setOnClickListener { sendSecureMessage() }
        })
        relayEventsView = TextView(this).apply {
            text = "Secure chat is disconnected."
            setPadding(0, 8, 0, 12)
            setTextIsSelectable(true)
        }
        relayPanel.addView(relayEventsView)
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
            setTextColor(Color.rgb(148, 163, 184))
        })
        trackerStatusView = TextView(this).apply {
            text = "Not connected. Enter the HTTPS tracker service URL to begin."
            textSize = 13f
            setTextColor(Color.rgb(148, 163, 184))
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
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextIsSelectable(true)
            background = roundedSurface(Color.rgb(30, 41, 59), dp(10))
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
            setTextColor(Color.rgb(148, 163, 184))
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
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(12), 0, 0)
        })
        val dialPanel = addSectionCard(dialerContent, "Calling",
            "Type a 700 app number to place an encrypted call over the relay, or type a carrier number and hand it to the system dialer.")
        val dialInput = EditText(this).apply {
            hint = "700 123 4567 or +234 801 234 5678"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            isSingleLine = true
        }
        dialPanel.addView(dialInput)
        val dialStatus = TextView(this).apply {
            text = "Nothing has been dialled."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(8), 0, dp(6))
        }
        dialPanel.addView(dialStatus)
        val dialRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val videoToggle = CheckBox(this).apply {
            text = "Start with video (camera and microphone)"
            isChecked = false
            contentDescription = "Include this phone's camera when the app-number call connects"
        }
        dialRow.addView(Button(this).apply {
            text = "Call app number"
            isAllCaps = false
            primaryAction()
            contentDescription = "Place an encrypted call to a 700 app number"
            setOnClickListener {
                val digits = MobileIdentityStore.digits(dialInput.text.toString())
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
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        dialRow.addView(Button(this).apply {
            text = "System dialer"
            isAllCaps = false
            contentDescription = "Hand a carrier number to the phone dialer for review"
            setOnClickListener {
                val number = dialInput.text.toString().trim()
                if (!number.matches(Regex("^[+0-9()*#\\s-]{3,}$"))) {
                    dialStatus.text = "Enter a phone number first. Nothing was opened."
                    return@setOnClickListener
                }
                try {
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
                    dialStatus.text = "Review the number in your phone dialer. The call starts only when you tap Call there."
                } catch (error: ActivityNotFoundException) {
                    dialStatus.text = "No system dialer is available: ${error.message ?: "operation unavailable"}"
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        dialPanel.addView(dialRow)
        dialPanel.addView(videoToggle)
        dialPanel.addView(TextView(this).apply {
            text = "Your app number is " + MobileIdentityStore.format(identityStore.number) +
                ". The other side needs USSD Manager Pro running and connected to the same relay. Voice is relayed " +
                "in 20 ms encrypted frames; video is 320x240 MJPEG in the desktop app's chunk format, also relayed and encrypted."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(12), 0, 0)
        })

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
        videoPanel.addView(Button(this).apply {
            text = "Open call center"
            isAllCaps = false
            primaryAction()
            setOnClickListener { startActivity(Intent(this@MainActivity, CallActivity::class.java)) }
        })
        videoPanel.addView(TextView(this).apply {
            text = "A reachable LiveKit service is required. Windows-to-mobile calling has not yet been verified on real devices and independent networks."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(12), 0, 0)
        })

        val simPanel = addSectionCard(simContent, "Device & network",
            "Values an ordinary app can read without carrier access. ICCID, IMSI and modem AT commands are not exposed to apps on Android.")
        val telephony = try {
            getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        } catch (_: Exception) {
            null
        }
        addKeyValue(simPanel, "Manufacturer", Build.MANUFACTURER ?: "Unknown")
        addKeyValue(simPanel, "Model", Build.MODEL ?: "Unknown")
        addKeyValue(simPanel, "Android", Build.VERSION.RELEASE ?: "Unknown")
        addKeyValue(simPanel, "SIM operator", safeText { telephony?.simOperatorName } ?: "Not available")
        addKeyValue(simPanel, "Network operator", safeText { telephony?.networkOperatorName } ?: "Not available")
        addKeyValue(simPanel, "SIM state", simStateLabel(telephony?.simState ?: TelephonyManager.SIM_STATE_UNKNOWN))
        simPanel.addView(TextView(this).apply {
            text = "SIM serial (ICCID), subscriber ID (IMSI) and modem AT commands are deliberately not read: Android does not give them to ordinary apps, and this build has no modem service."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(12), 0, 0)
        })

        val aboutPanel = addSectionCard(appsContent, "About this build",
            "USSD Manager Pro for Android. The Windows app exposes a much larger surface; this page states what is shared and what is not.")
        addKeyValue(aboutPanel, "Version", appVersionName())
        addKeyValue(aboutPanel, "Package", packageName)
        addKeyValue(aboutPanel, "My app number", MobileIdentityStore.format(identityStore.number))
        addKeyValue(aboutPanel, "Identity key", "Android Keystore, RSA-2048, Windows XML format")
        aboutPanel.addView(TextView(this).apply {
            text = "Not in this Android build yet: 700 app-number dialling, SIM/modem telemetry, WiFi mesh, sneakernet folder, group calls and file transfer. The app does not claim those here."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(12), 0, 0)
        })

        val contactPanel = addSectionCard(contactsContent, "Your app contacts",
            "Save app numbers locally and tap one to address a secure message. This does not read your phone contacts.")
        val contactNameInput = EditText(this).apply {
            hint = "Contact name"
            isSingleLine = true
        }
        contactPanel.addView(contactNameInput)
        val contactNumberInput = EditText(this).apply {
            hint = "App number"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
        }
        contactPanel.addView(contactNumberInput)
        val contactsStatus = TextView(this).apply {
            text = mobileContactsLoadError
                ?: if (mobileContacts.isEmpty()) "No app contacts saved yet." else ""
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(8), 0, dp(6))
        }
        contactPanel.addView(contactsStatus)
        val contactsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contactPanel.addView(contactsList)
        fun renderContacts() {
            contactsList.removeAllViews()
            mobileContacts.forEach { (number, name) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(Button(this).apply {
                    text = "$name\n$number"
                    isAllCaps = false
                    setOnClickListener {
                        recipientInput.setText(number)
                        navigateToPage(2)
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Button(this).apply {
                    text = "Remove"
                    isAllCaps = false
                    setOnClickListener {
                        mobileContacts.remove(number)
                        saveMobileContacts(preferences)
                        renderContacts()
                        contactsStatus.text = if (mobileContacts.isEmpty()) "No app contacts saved yet." else ""
                    }
                })
                contactsList.addView(row)
            }
        }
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
        })
        renderContacts()

        val ussdPanel = addSectionCard(ussdContent, "Open a carrier code",
            "USSD support depends on your phone, SIM, carrier, and dialer. The code is not sent by this app: review it and tap Call in the system dialer.")
        val ussdInput = EditText(this).apply {
            hint = "Example: *124#"
            isSingleLine = true
        }
        ussdPanel.addView(ussdInput)
        val ussdStatus = TextView(this).apply {
            text = "Nothing has been sent."
            textSize = 12f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(8), 0, dp(6))
        }
        ussdPanel.addView(ussdStatus)
        ussdPanel.addView(Button(this).apply {
            text = "Review in system dialer"
            isAllCaps = false
            primaryAction()
            setOnClickListener {
                val code = ussdInput.text.toString().trim()
                if (!code.matches(Regex("\\*[0-9*#]+#"))) {
                    ussdStatus.text = "Enter a code such as *124#. Nothing was opened."
                    return@setOnClickListener
                }
                try {
                    startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", code, null)))
                    ussdStatus.text = "Review the code in your phone dialer. It will run only if you tap Call there."
                } catch (error: ActivityNotFoundException) {
                    ussdStatus.text = "No system dialer is available: ${error.message ?: "operation unavailable"}"
                }
            }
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
                setBackgroundColor(Color.rgb(15, 23, 42))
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

        // Navigation mirrors the Windows shell: grouped COMMUNICATION /
        // DEVICE TOOLS / ASSISTANT destinations in a drawer, with the current
        // page named in the app bar. The bottom bar had five slots and hid
        // Video Call, SIM Manager, Apps and Agent behind "More".
        var selectPage: (Int) -> Unit = {}
        var closeDrawer: () -> Unit = {}
        val drawerItems = mutableListOf<Pair<Int, TextView>>()
        val drawerWidth = minOf(dp(312), (resources.displayMetrics.widthPixels * 0.82f).toInt())
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(17, 24, 39))
            setPadding(dp(16), dp(22), dp(16), dp(16))
            visibility = View.GONE
        }
        drawer.addView(TextView(this).apply {
            text = "USSD MANAGER PRO"
            textSize = 10f
            setTextColor(Color.rgb(96, 165, 250))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            letterSpacing = 0.08f
        })
        drawer.addView(TextView(this).apply {
            text = "Communication, made simple"
            textSize = 13f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(2), 0, dp(2))
        })
        drawer.addView(TextView(this).apply {
            text = "My number " + MobileIdentityStore.format(identityStore.number)
            textSize = 14f
            setTextColor(Color.rgb(226, 232, 240))
            setTypeface(android.graphics.Typeface.MONOSPACE)
            setPadding(0, dp(2), 0, dp(10))
            setTextIsSelectable(true)
        })
        fun addDrawerSection(title: String) {
            drawer.addView(TextView(this).apply {
                text = title
                textSize = 10f
                setTextColor(Color.rgb(100, 116, 139))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                letterSpacing = 0.12f
                setPadding(dp(12), dp(14), dp(12), dp(6))
            })
        }
        fun addDrawerItem(index: Int, icon: String, label: String) {
            val row = TextView(this).apply {
                text = "$icon   $label"
                textSize = 15f
                setTextColor(Color.rgb(203, 213, 225))
                setPadding(dp(12), dp(11), dp(12), dp(11))
                isClickable = true
                isFocusable = true
                contentDescription = "Open $label"
                setOnClickListener {
                    selectPage(index)
                    closeDrawer()
                }
            }
            drawerItems.add(index to row)
            drawer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(2) })
        }
        addDrawerSection("COMMUNICATION")
        addDrawerItem(0, "\uD83D\uDCDE", "Dialer")
        addDrawerItem(1, "\uD83D\uDC65", "Contacts")
        addDrawerItem(2, "\uD83D\uDCF9", "Video Call")
        addDrawerItem(3, "\uD83D\uDCAC", "SMS")
        addDrawerSection("DEVICE TOOLS")
        addDrawerItem(4, "\uD83D\uDCF1", "SIM Manager")
        addDrawerItem(5, "\uD83D\uDDA5", "USSD")
        addDrawerItem(6, "\u22F9", "Apps")
        addDrawerSection("ASSISTANT")
        addDrawerItem(7, "\uD83E\uDD16", "Agent")
        drawer.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        drawer.addView(Button(this).apply {
            text = "Privacy & limits"
            isAllCaps = false
            textSize = 12f
            minHeight = 0
            minimumHeight = 0
            setOnClickListener {
                closeDrawer()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Privacy & limits")
                    .setMessage(
                        "Relay connections, calls and tracking actions start only when you choose them. " +
                            "Location is shared only after a one-time request and Android permission.\n\n" +
                            "This Android build does not yet dial Windows 700 app numbers, read SIM " +
                            "telemetry through a modem, join the WiFi mesh, or use a shared folder. " +
                            "Those remain Windows-only for now."
                    )
                    .setPositiveButton("Close", null)
                    .show()
            }
        })
        drawer.addView(TextView(this).apply {
            text = "v" + appVersionName() + " · Android"
            textSize = 10f
            setTextColor(Color.rgb(100, 116, 139))
            setPadding(dp(12), dp(6), dp(12), 0)
        })

        val scrim = View(this).apply {
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            visibility = View.GONE
        }

        scrim.setOnClickListener { closeDrawer() }
        openDrawer = {
            if (!drawerOpen) {
                drawerOpen = true
                drawer.visibility = View.VISIBLE
                drawer.translationX = -drawerWidth.toFloat()
                drawer.animate().translationX(0f).setDuration(200).start()
                scrim.visibility = View.VISIBLE
                scrim.alpha = 0f
                scrim.animate().alpha(1f).setDuration(200).start()
            }
        }
        closeDrawer = {
            if (drawerOpen) {
                drawerOpen = false
                drawer.animate().translationX(-drawerWidth.toFloat()).setDuration(180)
                    .withEndAction { drawer.visibility = View.GONE }.start()
                scrim.animate().alpha(0f).setDuration(180)
                    .withEndAction { scrim.visibility = View.GONE }.start()
            }
        }
        closeDrawerAction = closeDrawer

        selectPage = { index ->
            val selected = index.coerceIn(0, pages.lastIndex)
            val changed = selected != selectedPage
            if (changed) {
                pages[selectedPage].animate().cancel()
                pages[selectedPage].visibility = View.GONE
                pages[selected].apply {
                    alpha = 0f
                    translationY = dp(8).toFloat()
                    visibility = View.VISIBLE
                    animate().alpha(1f).translationY(0f).setDuration(180).start()
                }
            }
            drawerItems.forEach { (itemIndex, row) ->
                val active = itemIndex == selected
                row.setTextColor(if (active) Color.WHITE else Color.rgb(203, 213, 225))
                row.background = if (active)
                    roundedSurface(Color.rgb(37, 99, 235), dp(10))
                else
                    null
                row.isSelected = active
            }
            selectedPage = selected
            navigationTitle.text = pageTitles[selected]
        }
        navigateToPage = { index -> selectPage(index) }

        root.addView(appRoot, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(scrim, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(drawer, FrameLayout.LayoutParams(
            drawerWidth, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START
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
                    "enter the relay host and port, then tap Connect. The number and token are " +
                    "already filled in for you."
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
    private var drawerOpen = false
    private var closeDrawerAction: () -> Unit = {}

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (drawerOpen) {
            closeDrawerAction()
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
        setPadding(dp(16), dp(20), dp(16), dp(20))
    }

    private fun addPageHeading(parent: LinearLayout, title: String, description: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 24f
            setTextColor(Color.rgb(226, 232, 240))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        parent.addView(TextView(this).apply {
            text = description
            textSize = 13f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(4), 0, dp(16))
        })
    }

    private fun roundedSurface(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    private fun Button.primaryAction() {
        background = getDrawable(R.drawable.button_primary)
        setTextColor(Color.WHITE)
        minHeight = dp(48)
        minimumHeight = dp(48)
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
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.rgb(30, 41, 59))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(51, 65, 85))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
        card.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.rgb(226, 232, 240))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = description
            textSize = 13f
            setTextColor(Color.rgb(148, 163, 184))
            setPadding(0, dp(5), 0, dp(8))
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
            setTextColor(Color.rgb(148, 163, 184))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(Color.rgb(226, 232, 240))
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
                        setTextColor(Color.rgb(148, 163, 184))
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
                    setTextColor(Color.rgb(148, 163, 184))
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
                    "). Tap \"Get a different number\" to change it."
            )
        }
        val token = relayTokenInput.text.toString().trim().ifBlank { identityStore.token }
        if (host.isBlank() || port == null || port !in 1..65535) {
            appendRelayEvent("Enter the relay host and a valid TCP port.")
            return
        }
        identityStore.saveRelay(host, port)
        if (relayTokenInput.text.toString().isBlank()) relayTokenInput.setText(identityStore.token)
        val generation = ++relayConnectGeneration
        messaging?.close()
        messaging = null
        RelayHub.reset()
        appendRelayEvent("Connecting to $host:$port as #$number...")
        Thread({
            var pendingSession: MobileMessagingSession? = null
            var pendingEngine: RelayCallEngine? = null
            try {
                val identity = AndroidRelayIdentity(number)
                val client = RelayClient(host, port, identity, android.os.Build.MODEL ?: "Android")
                val session = MobileMessagingSession(this, client, identity) { event ->
                    runOnUiThread {
                        if (generation == relayConnectGeneration) appendRelayEvent(event)
                    }
                }
                val engine = RelayCallEngine(
                    identity,
                    client,
                    android.os.Build.MODEL ?: "Android",
                    pins,
                    onState = { RelayHub.state(it) },
                    onIncoming = { from, video, verified -> RelayHub.incoming(from, video, verified) },
                    onEnded = { reason -> RelayHub.ended(reason) },
                    onVideoFrame = { jpeg -> RelayHub.videoFrame(jpeg) },
                    onVideoChanged = { enabled -> RelayHub.videoChanged(enabled) }
                )
                session.calls = engine
                pendingSession = session
                pendingEngine = engine
                session.connect(token)
                runOnUiThread {
                    if (generation == relayConnectGeneration) {
                        messaging = session
                        RelayHub.messaging = session
                        RelayHub.engine = engine
                        RelayHub.identity = identity
                        RelayHub.pins = pins
                        RelayHub.number = number
                        RelayHub.connected = true
                        appendRelayEvent("Ready to call: dial a 700 app number from the Dialer page.")
                        startRelayService()
                    } else {
                        session.close()
                        engine.shutdown()
                    }
                }
            } catch (error: Exception) {
                pendingSession?.close()
                pendingEngine?.shutdown()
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
        val session = messaging ?: RelayHub.messaging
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
        if (speakResponse || reply.speech != null) {
            speak(reply.speech ?: reply.text)
        }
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
                startActivity(Intent(this@MainActivity, CallActivity::class.java).apply {
                    putExtra("relay_accept", true)
                    putExtra("relay_video", video)
                })
            }
            .setNegativeButton("Decline") { _, _ ->
                callDialogShowing = false
                RelayHub.engine?.reject()
            }
            .setOnCancelListener {
                callDialogShowing = false
                RelayHub.engine?.reject()
            }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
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
            if (RelayService.requested) {
                // The foreground service owns the session now. Closing it here
                // would kill the one thing that can still receive a call.
                messaging = null
            } else {
                messaging?.close()
                messaging = null
                RelayHub.reset()
            }
        }
        speech?.stop()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }
}
