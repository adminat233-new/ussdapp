$ErrorActionPreference = "Stop"

$required = @(
    "README.md",
    "Android\settings.gradle",
    "Android\build.gradle",
    "Android\app\build.gradle",
    "Android\app\src\main\AndroidManifest.xml",
    "Android\app\src\main\java\com\ussdapp\mobile\MainActivity.kt",
    "Android\app\src\main\java\com\ussdapp\mobile\CallActivity.kt",
    "Android\app\src\main\java\com\ussdapp\mobile\RelayService.kt",
    "Android\app\src\main\java\com\ussdapp\mobile\CallActionReceiver.kt",
    "Android\src\main\java\com\ussdapp\relay\GeminiAssistant.kt",
    "Android\src\main\java\com\ussdapp\relay\MobileAgent.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayClient.kt",
    "Android\src\main\java\com\ussdapp\relay\MobileIdentityCrypto.kt",
    "Android\src\main\java\com\ussdapp\relay\AndroidRelayIdentity.kt",
    "Android\src\main\java\com\ussdapp\relay\WindowsSealedMessage.kt",
    "Android\src\main\java\com\ussdapp\relay\MobileMessagingSession.kt",
    "Android\src\main\java\com\ussdapp\relay\PeerKeyPins.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayHub.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayCallEngine.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayVideoCamera.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayAudioRoute.kt",
    "Android\src\main\java\com\ussdapp\relay\RelayConnector.kt",
    "Android\SealedMessageCheck.kts",
    "Android\src\main\java\com\ussdapp\relay\TrackerClient.kt",
    "Android\src\main\java\com\ussdapp\relay\MobileFeatures.kt",
    "iOS\RelayIdentity.swift",
    "iOS\RelayClient.swift",
    "iOS\WindowsSealedMessage.swift",
    "iOS\MobileMessagingSession.swift",
    "iOS\MobileMessagingView.swift",
    "iOS\TrackerClient.swift",
    "iOS\MobileFeatures.swift",
    "iOS\GeminiAssistant.swift",
    "iOS\MobileAgent.swift",
    "iOS\UssdMobileApp.swift",
    "iOS\Info.plist"
)

foreach ($relative in $required) {
    if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot $relative))) {
        throw "Missing mobile source: $relative"
    }
}

$android = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayClient.kt")
$ios = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\RelayClient.swift")
if ($android -notmatch "REG\|" -or $ios -notmatch "REG\|") {
    throw "Registration contract is missing"
}
if ($android -notmatch "ECHATK\|" -or $ios -notmatch "ECHATK\|") {
    throw "Windows-compatible sealed-message gate is missing"
}
if ($android -notmatch "ECHAT\|" -or $ios -notmatch "ECHAT\|") {
    throw "Encrypted message gate is missing"
}
if ($android -match "(^|[^E])CHAT\|" -or $ios -match "(^|[^E])CHAT\|") {
    throw "Plaintext chat path is present"
}
if ($android -notmatch "signOwnsClaim" -or $ios -notmatch "signOwnsClaim") {
    throw "Identity proof gate is missing"
}
if ($android -notmatch "SSLSocketFactory" -or
    $android -notmatch "getDefaultHostnameVerifier" -or
    $ios -notmatch "using: \.tls") {
    throw "Platform-validated relay TLS is missing"
}
$androidSeal = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\WindowsSealedMessage.kt")
$androidSession = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\MobileMessagingSession.kt")
$iosSeal = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\WindowsSealedMessage.swift")
$iosSession = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\MobileMessagingSession.swift")
$iosView = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\MobileMessagingView.swift")
if ($androidSeal -notmatch "OAEPWithSHA-1AndMGF1Padding" -or
    $androidSeal -notmatch "AES/CTR/NoPadding" -or
    $androidSeal -notmatch "HmacSHA256" -or
    $androidSeal -notmatch "fingerprint" -or
    -not $androidSeal.Contains('identity.sign("$VERB|$box")') -or
    -not $androidSeal.Contains('signature.update("PUBK|$number"') -or
    -not $androidSeal.Contains('verifier.update("$VERB|${fields[1]}"') -or
    -not $androidSession.Contains('identity.sign("PUBK|${identity.number}")') -or
    $androidSession -notmatch "verifyPublishedKey" -or
    $iosSeal -notmatch "rsaEncryptionOAEPSHA1" -or
    $iosSeal -notmatch "kCCModeCTR" -or
    $iosSeal -notmatch "fingerprint" -or
    -not $iosSeal.Contains('sign("PUBK|\(number)")') -or
    -not $iosSeal.Contains('Data("\(Self.verb)|\(fields[1])".utf8)') -or
    $iosSession -notmatch "verifyPublishedKey" -or
    $iosView -notmatch "Connect to relay" -or $iosView -notmatch "Send encrypted message") {
    throw "Cross-platform sealed chat implementation is incomplete"
}
$androidActivity = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\MainActivity.kt")
if ($androidActivity -notmatch "Connect to relay" -or
    $androidActivity -notmatch "Send encrypted message" -or
    $androidActivity -notmatch "RelayConnector|MobileMessagingSession") {
    throw "Android secure chat user interface is incomplete"
}
$manifest = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\AndroidManifest.xml")
if ($manifest -match 'usesCleartextTraffic\s*=\s*"true"' -or
    $androidActivity -match "TCP, no TLS" -or $iosView -match "TCP, no TLS") {
    throw "Mobile relay must not permit or advertise cleartext transport"
}
$atr = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\TrackerClient.kt")
$itr = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\TrackerClient.swift")
$bearerPrefix = -join @([char]66, [char]101, [char]97, [char]114, [char]101, [char]114, [char]32)
$androidAuth = 'conn.setRequestProperty("Authorization", "' + $bearerPrefix + '$token")'
$iosAuth = 'req.setValue("' + $bearerPrefix + [char]92 + '(token)", forHTTPHeaderField: "Authorization")'
if ($atr -notmatch "/api/v2/pair/generate" -or $atr -notmatch "/api/v2/heartbeat" -or
    $atr -notmatch "/api/v2/revoke-device" -or $atr -notmatch "revokeDevice" -or
    $atr -notmatch "Authorization" -or $atr -notmatch "AndroidKeyStore" -or
    -not $atr.Contains($androidAuth) -or
    -not $atr.Contains('conn.setRequestProperty("Authorization", "Bearer $token")') -or
    $atr.Contains('conn.setRequestProperty("Authorization", "******")') -or
    $atr -match '"/api/(generate|verify|heartbeat|lost-mode)' -or
    $atr -notmatch "instanceFollowRedirects\s*=\s*false" -or
    $itr -notmatch "/api/v2/pair/generate" -or $itr -notmatch "/api/v2/heartbeat" -or
    $itr -notmatch "/api/v2/revoke-device" -or $itr -notmatch "revokeDevice" -or
    $itr -notmatch "Authorization" -or $itr -notmatch "SecItemAdd" -or
    -not $itr.Contains($iosAuth) -or
    -not $itr.Contains('req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")') -or
    $itr.Contains('req.setValue("******", forHTTPHeaderField: "Authorization")') -or
    $itr -match '"/api/(generate|verify|heartbeat|lost-mode)' -or
    $itr -notmatch "completionHandler\(nil\)") {
    throw "Tracker API bridge surface is incomplete"
}
$androidActivity = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\MainActivity.kt")
$iosApp = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\UssdMobileApp.swift")
$plist = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\Info.plist")
if ($androidActivity -notmatch "Device pairing" -or
    $androidActivity -notmatch "Send status-only check-in" -or
    $androidActivity -notmatch "Share current location once" -or
    $androidActivity -notmatch "TrackerCredentialStore" -or
    $androidActivity -notmatch "requestSingleUpdate" -or

    $androidActivity -notmatch "Open last reported location in Maps" -or
    $androidActivity -notmatch "TrackerClient" -or
    $androidActivity -notmatch 'uri\.scheme != "https"' -or
    $iosApp -notmatch "DeviceTrackingView" -or
    $iosApp -notmatch "Send status-only check-in" -or
    $iosApp -notmatch "Share current location once" -or
    $iosApp -notmatch "TrackerCredentialStore" -or
    $iosApp -notmatch "Last reported locations" -or
    $iosApp -notmatch "maps\.apple\.com" -or
    $iosApp -notmatch "requestWhenInUseAuthorization" -or
    $iosApp -notmatch 'components\.scheme == "https"' -or
    $manifest -notmatch "ACCESS_FINE_LOCATION" -or
    $manifest -notmatch "ACCESS_COARSE_LOCATION" -or
    $manifest -match "ACCESS_BACKGROUND_LOCATION" -or
    $plist -notmatch "NSLocationWhenInUseUsageDescription" -or
    $plist -match "NSLocationAlways") {
    throw "One-time consent-based location sharing is incomplete or requests background access"
}
if ($androidActivity -notmatch 'trackerUrlInput = EditText' -or
    $androidActivity -notmatch 'DEFAULT_TRACKER_SERVICE_URL = "https://laptop-tracker-k9vi\.onrender\.com"' -or
    $androidActivity -notmatch 'addTrackerButton\(trackerPanel, "Generate pairing code"\)' -or
    $androidActivity -notmatch 'addTrackerButton\(trackerPanel, "Verify pairing"\)' -or
    $androidActivity -notmatch 'trackerRevokeTargetInput = EditText' -or
    $androidActivity -notmatch 'client\.revokeDevice\(device, target\)' -or
    $androidActivity -notmatch 'Disconnect paired device\?' -or
    $androidActivity -notmatch 'locationButton = Button' -or
    $androidActivity -notmatch 'setOnClickListener \{ requestLocationCheckin\(\) \}' -or
    $iosApp -notmatch 'tracker\.server.*https://laptop-tracker-k9vi\.onrender\.com' -or
    $iosApp -notmatch 'case revoke = "Disconnect paired device"' -or
    $iosApp -notmatch 'run\(\.revoke\)') {
    throw "Android native tracker actions are not connected to the Device Tracking panel"
}
$androidAgent = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\MobileAgent.kt")
$androidAi = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\GeminiAssistant.kt")
$androidActivity = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\MainActivity.kt")
$iosAgent = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\MobileAgent.swift")
$iosAi = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\GeminiAssistant.swift")
$iosApp = Get-Content -Raw (Join-Path $PSScriptRoot "iOS\UssdMobileApp.swift")
if ($androidAgent -notmatch 'handleText' -or $androidAgent -notmatch 'handleVoice' -or
    $androidAgent -notmatch '500' -or $androidActivity -notmatch 'RecognizerIntent' -or
    $androidActivity -notmatch 'TextToSpeech' -or $manifest -notmatch 'RECORD_AUDIO') {
    throw "Android user-triggered speech assistant is incomplete"
}
if ($iosAgent -notmatch 'requiresOnDeviceRecognition = true' -or
    $iosAgent -notmatch 'AVSpeechSynthesizer' -or $iosApp -notmatch 'startListening' -or
    $plist -notmatch 'NSSpeechRecognitionUsageDescription' -or
    $plist -notmatch 'NSMicrophoneUsageDescription') {
    throw "iOS on-device speech assistant or permission disclosure is incomplete"
}
if ($androidAgent -match 'Runtime\.getRuntime|ProcessBuilder|TrackerClient' -or
    $iosAgent -match 'Process\(|TrackerClient') {
    throw "Agent command path must not execute shell or tracker actions"
}
if ($androidAi -notmatch 'AndroidKeyStore' -or $androidAi -notmatch 'AES/GCM/NoPadding' -or
    $androidAi -notmatch 'x-goog-api-key' -or $androidAi -notmatch 'https://generativelanguage\.googleapis\.com' -or
    $androidActivity -notmatch 'Save API key securely' -or $androidActivity -notmatch 'askAi') {
    throw "Android BYOK AI client or secure key storage is incomplete"
}
if ($iosAi -notmatch 'SecItemAdd' -or $iosAi -notmatch 'SecItemUpdate' -or
    $iosAi -notmatch 'kSecAttrAccessibleWhenUnlockedThisDeviceOnly' -or
    $iosAi -notmatch 'x-goog-api-key' -or
    $iosAi -notmatch 'https://generativelanguage\.googleapis\.com' -or
    $iosApp -notmatch 'SecureField' -or $iosAgent -notmatch 'askAI') {
    throw "iOS BYOK AI client or Keychain storage is incomplete"
}

$androidCall = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayCallEngine.kt")
$androidPins = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\PeerKeyPins.kt")
$androidVideo = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayVideoCamera.kt")
$androidCallScreen = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\CallActivity.kt")
$androidService = Get-Content -Raw (Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\RelayService.kt")
if ($androidCall -match "(^|[^E])CHAT\|" -or $androidCall -match "ECHAT") {
    throw "Plaintext chat path is present in the call engine"
}
if ($androidPins -notmatch '"trusted_peers"' -or
    $androidPins -notmatch "fun observe" -or
    $androidPins -notmatch "fun forget" -or
    $androidPins -notmatch "Verdict\.(FIRST_SEEN|KNOWN|CHANGED)" -or
    $androidSession -notmatch "pins\.observe" -or
    $androidSession -notmatch "pins\.isBlocked" -or
    $androidCall -notmatch "pins\.observe" -or
    $androidSession -match "blockedPeers") {
    throw "One shared identity pin store must gate both chat and calls"
}
if ($androidCall -notmatch 'INVITE\|' -or $androidCall -notmatch 'ACCEPT\|' -or
    $androidCall -notmatch 'CONFIRM\|' -or $androidCall -notmatch 'BYE\|' -or
    $androidCall -notmatch 'REJECT\|' -or $androidCall -notmatch 'BUSY\|' -or
    $androidCall -notmatch 'DTMF\|' -or $androidCall -notmatch 'VIDSWITCH\|' -or
    $androidCall -notmatch 'mtoken=' -or
    $androidCall -notmatch 'sendRelayMedia' -or
    $androidCall -notmatch 'PKT_VIDEO: Byte = 2' -or
    $androidCall -notmatch 'VIDEO_CHUNK = 1200' -or
    $androidCall -notmatch 'MAX_VIDEO_CHUNKS = 128' -or
    $androidCall -notmatch '0x7FFF' -or
    $androidCall -notmatch 'shl 16') {
    throw "Android 700-number call wire format or video chunking is incomplete"
}
if ($androidVideo -notmatch 'TARGET_WIDTH = 320' -or $androidVideo -notmatch 'TARGET_HEIGHT = 240' -or
    $androidVideo -notmatch 'JPEG_QUALITY = 55' -or $androidVideo -notmatch 'MIN_FRAME_MS' -or
    $androidVideo -notmatch 'YuvImage' -or $androidVideo -notmatch 'CAMERA_FACING_FRONT') {
    throw "Android camera must mirror the desktop MJPEG sender shape"
}
if ($manifest -notmatch 'FOREGROUND_SERVICE' -or
    $manifest -notmatch 'FOREGROUND_SERVICE_SPECIAL_USE' -or
    $manifest -notmatch 'FOREGROUND_SERVICE_MICROPHONE' -or
    $manifest -notmatch 'USE_FULL_SCREEN_INTENT' -or
    $manifest -notmatch 'foregroundServiceType="specialUse\|microphone"' -or
    $manifest -notmatch 'PROPERTY_SPECIAL_USE_FGS_SUBTYPE' -or
    $manifest -notmatch 'android:showWhenLocked="true"' -or
    $manifest -notmatch 'android:turnScreenOn="true"' -or
    $manifest -notmatch 'CallActionReceiver' -or
    $androidService -notmatch 'setFullScreenIntent' -or
    $androidService -notmatch 'FOREGROUND_SERVICE_TYPE_MICROPHONE' -or
    $androidService -notmatch 'ACTION_STOP' -or
    $androidCallScreen -notmatch 'setShowWhenLocked') {
    throw "Background incoming calls or full-screen call surface is incomplete"
}
if ($androidActivity -notmatch 'Forget pin' -or
    $androidActivity -notmatch 'PeerKeyPins' -or
    $androidActivity -notmatch 'RelayService\.start' -or
    $androidCallScreen -notmatch 'RelayVideoCamera' -or
    $androidCallScreen -notmatch 'startRelayCamera' -or
    $androidCallScreen -notmatch 'setVideoEnabled') {
    throw "Android call UI does not expose pin recovery, video or background ringing"
}

$androidAudio = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayAudioRoute.kt")
$androidHub = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayHub.kt")
$androidConnector = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayConnector.kt")
$androidRelay = Get-Content -Raw (Join-Path $PSScriptRoot "Android\src\main\java\com\ussdapp\relay\RelayClient.kt")
if ($androidAudio -notmatch 'MODE_IN_COMMUNICATION' -or
    $androidAudio -notmatch 'isSpeakerphoneOn' -or
    $androidAudio -notmatch 'requestAudioFocus' -or
    $androidCall -notmatch 'audioRoute\?\.start' -or
    $androidCall -notmatch 'fun setSpeaker' -or
    $androidCallScreen -notmatch 'relaySpeaker' -or
    $androidCallScreen -notmatch 'isSpeakerOn') {
    throw "In-call audio route or speaker toggle is incomplete"
}
if ($androidCall -notmatch 'fun abort' -or
    $androidCall -notmatch 'onMissed' -or
    $androidHub -notmatch 'fun lost' -or
    $androidHub -notmatch 'fun install' -or
    $androidHub -notmatch 'onCallMissed' -or
    $androidRelay -notmatch 'onClosed' -or
    $androidRelay -notmatch 'closedByUs' -or
    $androidConnector -notmatch 'object RelayConnector' -or
    $androidService -notmatch 'onCallMissed' -or
    $androidService -notmatch 'ensureSupervisor' -or
    $androidService -notmatch 'RECONNECT_DELAYS_MS') {
    throw "Relay reconnect, missed-call reporting or the shared connect path is incomplete"
}

# A dropped link must not erase a missed-call notice: it records something that
# already happened, and the reconnect would otherwise hide the event it reports.
$lostBody = [regex]::Match(
    $androidService,
    '(?s)override fun onRelayLost\(reason: String\)\s*\{(.*?)\n    \}'
).Groups[1].Value
if ([string]::IsNullOrWhiteSpace($lostBody) -or $lostBody -match 'cancel\(MISSED_ID\)') {
    throw "A relay drop must not cancel the missed-call notification"
}

# ---- Slate Pro UI tokens ----
# One token set drives code, XML styles and drawables. Light and dark must
# define exactly the same names; otherwise a missing night token silently
# falls back to the light value and the theme stops being a theme.
$themeDir = Join-Path $PSScriptRoot "Android\app\src\main\res"
$lightTokens = Join-Path $themeDir "values\colors.xml"
$darkTokens = Join-Path $themeDir "values-night\colors.xml"
$uiTheme = Join-Path $PSScriptRoot "Android\app\src\main\java\com\ussdapp\mobile\UiTheme.kt"
if (-not (Test-Path -LiteralPath $lightTokens) -or
    -not (Test-Path -LiteralPath $darkTokens) -or
    -not (Test-Path -LiteralPath $uiTheme)) {
    throw "Slate Pro token set is missing"
}
$lightNames = @(Select-String -Path $lightTokens -Pattern '<color name="([^"]+)"' -AllMatches |
    ForEach-Object { $_.Matches } | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
$darkNames = @(Select-String -Path $darkTokens -Pattern '<color name="([^"]+)"' -AllMatches |
    ForEach-Object { $_.Matches } | ForEach-Object { $_.Groups[1].Value } | Sort-Object)
if ($lightNames.Count -eq 0 -or ($lightNames -join ",") -ne ($darkNames -join ",")) {
    throw "Light and dark token sets define different color names"
}
$uiThemeSource = Get-Content -Raw $uiTheme
if ($uiThemeSource -notmatch "val accent" -or
    $uiThemeSource -notmatch "fun primary\(button: Button\)" -or
    $uiThemeSource -notmatch "fun card\(" -or
    $uiThemeSource -notmatch "callBg") {
    throw "UiTheme helper layer is incomplete"
}
if ($androidActivity -notmatch "ui = UiTheme\(this\)" -or
    $androidActivity -notmatch "ui\.label\(this\)" -or
    $androidActivity -notmatch "ui\.pageTitle\(this\)" -or
    $androidActivity -notmatch "addSectionCard" -or
    $androidActivity -notmatch "ui\.checkbox\(this\)") {
    throw "MainActivity does not use the shared UI token layer"
}
if ($androidCallScreen -notmatch "ui = UiTheme\(this\)" -or
    $androidCallScreen -notmatch "ui\.callBg" -or
    $androidCallScreen -notmatch "ui\.callCircle\(" -or
    $androidCallScreen -notmatch "ui\.callPill\(" -or
    $androidCallScreen -notmatch "relayHangup" -or
    $androidCallScreen -notmatch "relaySpeaker") {
    throw "The in-call screen does not use the call-surface token layer"
}
$staleColors = '\bColor\.(rgb|argb|parseColor|WHITE|BLACK)\b'
if ($androidActivity -match $staleColors -or $androidCallScreen -match $staleColors) {
    throw "A hardcoded color literal survived the token migration"
}
if ($androidActivity -notmatch "fun addPageHeading" -or
    $androidActivity -match "does not yet dial") {
    throw "Dialer copy still says 700-number dialing is missing"
}

Write-Output "MOBILE CONTRACT VALIDATION: PASS"
