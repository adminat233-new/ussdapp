# Capability boundaries and verification status

This document records what the current sources actually implement. It exists to
stop a UI label, a test double, or a planned feature from being read as a shipped
capability.

## Windows store shelf

The Windows Apps page has a **Collaborated Apps** shelf above the six-module
grid. Its cards point at the real FIND Laptop Tracker `.exe`, the FIND Android
`.apk`, and the USSD Manager Calls `.exe`. **Open** launches a configured path
or a bounded-discovery result; **Browse...** asks for a path. A found app is
marked installed. Launch is always a user action, and the tracker keeps its own
consent prompts. No hidden persistence, stealth mode, or remote shell is part of
this path.

## Calls and media

* Windows voice/video uses the existing UDP/TCP relay and 700-number signalling.
  Real media-route assertions count frames on the relay, because a loopback test
  cannot prove that media crossed a link.
* Flutter now contains a source-level `WebRtcCallService`: offer/answer/ICE
  signalling travels as `WRTC|<base64 JSON>` inside the relay `MSG` envelope,
  and media is direct WebRTC/ICE. `WRTC|` frames are delivered to call listeners
  only; they do not increment chat unread and do not appear in the SMS panel.
* TURN is user-configurable in **Settings > Calls**. STUN is enabled by default.
  Without TURN, symmetric NAT or strict firewalls can block media. **No version
  of this app claims calls work over every network type or distance.**
* There is **no common signalling protocol** between the Flutter WebRTC path,
  the Windows 700-number call stack, and the iOS LiveKit stack. A Flutter peer
  can call another Flutter peer; Flutter-to-Windows and Flutter-to-iOS media
  interoperability is not claimed.
* Real Windows microphone capture was re-tested on this machine on 2026-11-27
  after OS consent became `Allow`. A temporary `winmm`/`waveIn` probe using the
  app's exact 16 kHz mono 16-bit format opened device 0 (`mmresult 0`) and
  received 162 data buffers in 3 s with a non-zero peak sample of 123
  (`diagnostics\media_capture_probe.log`). This proves the local OS capture
  path, **not** app-to-peer audio or a human hearing both sides. The earlier
  `mmresult 1` / `Deny` result no longer describes this machine. The synthetic
  `USSD_FAKE_MIC=1` hook remains harness-only and is not evidence of a working
  microphone.
* Real camera capture was also checked locally on 2026-11-27: OpenCV 5.0.0
  opened DirectShow camera indices 0 and 1, read a 640x480 frame from each, and
  JPEG-encoded both. This proves local capture/encoding, **not** that video
  crossed to a second laptop or that a human viewed it.

## Flutter/native host status

No `dart`, `flutter`, `swiftc`, or `xcodebuild` toolchain was available in the
verification environment, so all Dart and Swift changes are source-level work.
They were checked against tagged `flutter_webrtc` 0.10.0 and
`webrtc_interface` 1.2.x sources, **not** compiled here.

The checked-in Android project does not currently host the Dart screens:
`Mobile/android/app/build.gradle` has no Flutter embedding, and `MainActivity`
extends `Activity` and builds native views. The Dart screens and the new
MethodChannel bridges are therefore source-level until that structural mismatch
is resolved. The native Android/iOS apps continue to have their own call,
chat, tracker, and agent implementations.

## Chat, queueing, and relay sealing

The relay refuses to store unsealed mail. A plain `MSG` to an absent peer
returns `ERR|nokey`; only `ECHAT`/`ECHATK` sealed traffic is retained and
flushed on registration. The Windows client uses that sealed path and has an
offline chat/missed-call queue. The Flutter chat screen currently sends plain
`CHAT|` over `MSG` and does not claim offline mail delivery. Do not describe
Flutter chat as end-to-end encrypted or store-and-forward until it uses the
sealed protocol.

## Local network and serial discovery

* The Windows app derives its gateway from the active Windows IPv4 route, not
  from a hardcoded router model. It also reports the local IP and hostname and
  classifies COM ports from WMI captions as GPS/NMEA, cellular AT, PCB/USB-serial,
  or radio. Virtual and VPN adapters are skipped where their names/descriptions
  say so; route metrics are a hint, not proof of reachability.
* Discovery is passive. It does not open a serial port, connect a modem, change
  a route, probe a gateway until the user tests it, or enable the MiFi fallback.
  AT-port probing is gated behind the explicit serial/auto-connect opt-in; a
  fresh install classifies captions only. A typed gateway is stored separately
  from the auto-detected one so either mode can be selected without losing the
  other.
* Detection finds candidates on any Windows install that exposes standard
  interfaces and device captions. It is **not** evidence that every carrier,
  NAT, hotspot, cable, or PCB works, and a generic USB-serial port is labelled a
  PCB candidate rather than asserted to be one.

## Device telemetry

* Windows can read modem/SIM telemetry when a real modem is attached.
* `700XXXXXXX` app numbers are modem/SIM-free identities.
* Flutter `DeviceTelemetryService` reports device model/OS where available and
  asks a native channel for carrier data. Most mobile OSes deny ICCID, IMSI, and
  IMEI to ordinary apps; those fields remain explicitly unavailable.
* iOS uses CoreTelephony for carrier name when iOS exposes it. It does not read
  or invent ICCID, IMSI, IMEI, signal strength, or AT modem diagnostics.
* The SIM Manager simulation toggle is labelled as simulation and never
  represents a modem action.

## Agent and AI

Agent settings (provider, endpoint, model, read-aloud, and BYOK secret) are
persisted with SharedPreferences/secure storage in Flutter and with
UserDefaults/keychain in the native clients. Read-aloud calls a native speech
channel and reports failure honestly when no engine is attached. All remote
control tools remain command requests behind a local approval dialog. The
assistant is a deterministic command router plus an optional model call; no AGI
or ASI is implemented or claimed.

## Protocol caveats

* DERP is experimental and is labelled as such.
* The post-quantum KEM is an explicit placeholder, not a proven PQ exchange.
* There is no basis for claiming that penetration is impossible. The build
  contains specific, reviewable controls, not an absolute security guarantee.
