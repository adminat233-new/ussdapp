# Hardware validation plan and PCB decision

Status: 2026-11-27. The user has explicitly permitted real validation and reports that a MiFi, a second laptop, a GPS receiver, and camera/microphone can be provided. The user also reports the existing SIM modem is corrupted and wants a custom PCB to close that gap. Scope confirmed: **both** off-the-shelf validation first and a custom PCB rig design afterwards. This document records what that permission can and cannot change; `CUSTOM_PCB_RIG_PLAN.md` covers the board.

## Permission is not access

The agent can only use hardware that is attached to, or reachable from, this Windows machine. Permission to test does not create a MiFi hotspot, a carrier SIM, a second laptop, a GPS receiver, or a human at the other end listening to audio and looking at video.

Observed on this machine when this document was written:

| Item | Observation |
|---|---|
| Network | Wi-Fi NIC at `10.6.9.170`, gateway `10.6.0.1` — an ordinary Wi-Fi network, not an identified MiFi hotspot |
| Candidate MiFi gateways | `192.168.100.1`, `192.168.8.1`, `192.168.0.1` did not answer |
| Cellular adapter | Present but disconnected; user reports the SIM/modem is corrupted; no working carrier path detected |
| Camera / microphones | Detected; local OS capture succeeded on 2026-11-27, but no human listened/looked at a real call (`diagnostics\media_capture_probe.log`) |
| GPS | No GPS device found at scan time, although the user reports one can be provided |
| Second laptop | None reachable from this session, although the user reports one can be provided |

None of these observations is a product sign-off. The boxes in `diagnostics\manual_signoff_checklist.md` stay unchecked until the reported devices are actually attached/reachable and observed.

## Automatic discovery on any Windows install

The shipped app no longer starts from one MiFi model's address. On every launch it
reads the active Windows IPv4 interfaces, their default gateways (or DHCP server
where a cellular adapter does not publish a gateway), route metrics when WMI
provides them, and the machine hostname. Cellular/WWAN and Wi-Fi candidates are
offered before wired and other adapters; VPN and virtual adapters are skipped.
The USSD panel shows the detected gateway, local IP, hostname, and its source.
An explicit address is kept in `mifi_ip_manual`, so switching auto-detection off
and on never destroys a user's own gateway.

The same passive pass classifies COM ports by Windows device caption as
GPS/NMEA, cellular AT, generic PCB/USB-serial, or radio. Saved choices survive
while the device is still present. Detection only fills candidates in the UI
and config: it never opens a COM port, connects a modem, changes a route, or
turns on the opt-in MiFi fallback. AT-port verification runs only after the user
chooses the serial path or auto-connect; it is not part of startup discovery.
`/agent sysinfo` and the MCP telemetry tool
report the same hostname, local/gateway IP, and port candidates.

This is hardware-independent discovery, not a claim that every hotspot,
carrier, NAT, or device works. A candidate is called a MiFi route only when the
user opts in and that gateway actually answers.

## Decision: a PCB is not required

For sign-off of the shipped `UssdApp.exe`, **no custom PCB is needed**. Off-the-shelf hardware is enough:

1. A second Windows laptop running the same `UssdApp.exe`, on a different network from this PC. Loopback and two profiles on one machine are not a substitute.
2. A real MiFi hotspot with an active SIM/data plan, joined to this Windows PC. Record the gateway shown by auto-discovery under USSD Method 1; a manual override is available if the router hides its gateway.
3. A TLS-capable fallback relay if you intend to leave `mifi_fallback_require_tls` on. A plain `host:port` relay cannot satisfy the default TLS requirement; a disabled TLS requirement must be described as **app-level sealing only (relay socket is not TLS)**.
4. Camera and microphone on each laptop, with OS consent granted and a person actually listening/looking at both ends.
5. A USB/Bluetooth GPS receiver only if the mobile/location checks are in scope. The Windows app does not read a GPS receiver directly; location checks belong to the mobile clients.

A PCB does not make carrier, NAT, or network claims true. It only provides devices. The off-the-shelf path is the faster and lower-risk way to validate this binary.

## Validation order using off-the-shelf gear

1. Keep the primary relay and LAN path working. Confirm the app stays on the primary route and does not bind the relay socket to the MiFi NIC merely because the fallback tick is on.
2. Run the two-laptop checks from checklist sections D: sealed chat both ways, a keyed voice call, matching safety number on both screens, and the route shown agreeing with the path used. Add video only after camera consent; add microphone only after a human hears both sides.
3. Join this PC to the MiFi hotspot. Confirm the configured gateway is the one that actually answers and that Windows names that interface.
4. Make the primary relay unavailable and remove the LAN path. Opt in to the fallback. Confirm the log and route table name the MiFi interface/gateway and the relay address, in words.
5. Send sealed chat and place a keyed voice call over that fallback; confirm the safety number still matches. If TLS is required, confirm the relay completes authenticated TLS 1.2. If TLS was deliberately disabled, use only the “app-level sealing only” wording.
6. Restore the primary relay and confirm the app returns to it.
7. Record machines, networks, gateway IP, TLS setting, observed failures and caveats in the checklist sign-off block.

Details and exact boxes are in `diagnostics\manual_signoff_checklist.md`, sections D–H.

## When a custom PCB would be justified

A PCB is only justified if you want a dedicated, repeatable hardware rig rather than sign-off of the current binary. It becomes a separate hardware project and should not change the shipped app.

To be useful without modifying `UssdApp.exe`, the board should enumerate to Windows as standard device classes:

| Function | Preferred interface | Why it matters |
|---|---|---|
| Cellular / MiFi path | USB NCM/ECM/RNDIS or a standard WWAN modem, SIM holder, and antenna | The app binds to a normal Windows network interface and uses `mifi_ip`; a proprietary driver path would need code changes |
| Audio | USB Audio Class microphone/speaker, or a codec exposed as normal Windows audio endpoints | The call path uses Windows audio endpoints; a custom driver is out of scope |
| Camera | UVC webcam interface | The existing camera helper expects a normal webcam |
| GPS | USB serial/NMEA receiver | Useful only for the mobile/location side; the Windows app does not consume GPS directly |
| Power | USB 5 V, or battery + charger + regulated rails, reverse-polarity and ESD protection | Required for a standalone rig, not for using a phone/hotspot |
| Antennas / compliance | Correct bands for the country, antenna connectors, SIM/PTA/CE/FCC as applicable | A board cannot be assumed legal or reliable without this |

A PCB would still need an active SIM plan, a peer laptop, and a human validation pass. It does not replace any checklist box.

If you want that rig, confirm these before any design work starts: target country/bands, exact modem and GPS modules, whether the app must remain byte-for-byte unchanged (recommended), power source, enclosure, and whether the goal is lab repeatability or field deployment. A block diagram, BOM and test plan can then be drafted as a separate document. No board should be ordered or represented as validated until it exists and has been tested.

## Honest claims

- Real validation is permitted. Local OS-level camera/microphone capture was observed on this machine; MiFi, carrier, second-laptop, GPS and end-to-end media validation were not performed.
- No claim that MiFi/Wi-Fi fallback works on every carrier, NAT, hotspot or firewall.
- A plain relay socket is not transport-encrypted; app-level sealing alone is a different claim.
- No claim of two-laptop, carrier-network, GPS, or end-to-end camera/microphone validation until the corresponding checklist boxes are filled from observation. Local capture is a separate, narrower observation.
