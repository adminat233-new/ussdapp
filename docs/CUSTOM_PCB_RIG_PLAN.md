# Custom PCB rig plan — USSD Manager Pro hardware gap closure

Status: 2026-11-27. The user reports the existing SIM/modem is corrupted and wants a custom board to close the hardware gaps. Scope is **both**: validate with off-the-shelf gear first, then design this rig. This is a hardware architecture/BOM/test plan; it is not a schematic, Gerber set, or a claim that a board exists.

## What this board is for

The shipped `UssdApp.exe` must stay unchanged. Therefore the board should present only standard Windows device classes:

- a normal network interface for the cellular path, so `mifi_ip` can point at its gateway and the MiFi fallback bind logic can find it;
- a standard UVC camera;
- standard USB Audio Class microphone/speaker endpoints;
- a USB serial/NMEA GPS port.

If any function needs a proprietary driver or changes the app, it is the wrong shape for this sign-off. The Windows app already discovers the active IPv4 gateway, local IP, hostname, and classified COM ports automatically; the board therefore only needs to enumerate as those standard classes. It does not need a machine-specific address or port number baked into the app.

## Gaps closed vs not closed

| Gap | Can this PCB close it? | Note |
|---|---|---|
| Corrupted modem radio | Yes | Replace the modem module and RF frontend |
| Damaged SIM card | No | A new SIM from the carrier is still required |
| No working cellular/NCM interface | Yes | Module in NCM/ECM/RNDIS mode appears as a Windows NIC |
| No GPS receiver | Yes | GNSS module exposed as USB CDC/NMEA; only the mobile/location checks consume it |
| No camera | Partly | Use a UVC camera module; a raw image sensor needing a custom driver is out of scope |
| No microphone/audio | Yes | USB Audio Class codec exposed as normal Windows endpoints |
| Second laptop / peer | No | Still need the user's second Windows PC on another network |
| Human listening/looking | No | A person must hear both sides and see the video |
| Carrier/NAT/network claims | No | Only the actually tested SIM, carrier and path are proven |
| Regulatory approval | No | Band, antenna and PTA/CE/FCC work remain operator tasks |

## Recommended architecture: USB-attached modem board

This is the lower-risk design. It plugs into this Windows PC and behaves like a multi-function USB device. No Wi-Fi AP is needed: the cellular module is the WAN interface, and Windows sees its gateway as `mifi_ip`.

```text
                         ┌──────────────────────────────────────────┐
                         │              Custom PCB                  │
                         │                                          │
 USB-C 5 V/3 A ──► hub ──┼──► LTE Cat 4 module ──► SIM holder       │
                         │      (USB NCM/ECM)   ──► LTE antennas    │
                         │                                          │
                         ├──► USB Audio codec ──► mic + speaker out │
                         │                                          │
                         ├──► GNSS module ──────► USB CDC/NMEA      │
                         │                        active antenna    │
                         │                                          │
                         └──► UVC camera module (USB)               │
                                                                    │
 5 V rail ──► 4.0 V/3 A buck (modem burst) ──► 3.3 V LDO (logic/GPS) │
                                                                    │
 Optional: Li-ion charger + boost, PWRKEY/RESET LEDs, ESD everywhere│
                         └──────────────────────────────────────────┘
```

A standalone MiFi box — cellular plus Wi-Fi AP plus routing firmware — is possible but larger. It is not needed for the current app sign-off because the app already binds to the Windows NIC facing the gateway. Choose it only if the goal is a hotspot that several laptops join without being wired to this PC.

## Indicative BOM

Final part numbers depend on country/bands and stock. These are function-level choices, not a locked order list.

| Block | Suggested choice | Notes |
|---|---|---|
| Cellular modem | Quectel EC25 / EG25-G, or SIMCom SIM7600G-H, regional variant | Must support NCM/ECM/RNDIS mode and the target carrier bands. Verify AT command set and firmware before layout. |
| SIM interface | Full-size or micro-SIM holder, 1.8/3 V support, ESD diodes | If the SIM itself is damaged, replace the SIM; the board cannot repair it. |
| LTE antennas | Main + diversity U.FL antennas for selected bands | Place at board edge with ground keepout; do not bury under metal. |
| GNSS | u-blox NEO-M8N/M9N or equivalent, active antenna, 3.3 V bias | Expose NMEA as USB CDC. Useful for mobile/location checks, not Windows GPS consumption. |
| USB hub | USB 2.0 hub controller such as SL2.1A/FE1.1S class | Lets modem, audio, GPS and camera enumerate as separate standard devices. Use a powered input. |
| USB audio | CMedia CM108B/CM119 class, or a known UAC module | Mic input and speaker/headphone output; ESD on external jacks. |
| Camera | Off-the-shelf 720p/1080p UVC camera module | Prefer a module with its own UVC bridge; avoid raw CSI/MIPI sensors. |
| Power input | USB-C 5 V/3 A receptacle, fuse, TVS | A modem can draw ~2 A peaks; a plain USB 500 mA port is not enough. |
| Regulators | 4.0 V/3 A buck for modem, 3.3 V LDO for logic/GPS/SIM, bulk capacitance near modem | Follow the chosen module datasheet exactly. |
| Optional MCU | STM32F0/F1 class | Only if PWRKEY/RESET control, LEDs, or a GNSS-to-USB bridge are needed. |
| Protection | USB/SIM/antenna/jack ESD, reverse-polarity protection if battery-powered | Mandatory on all external connectors. |
| PCB | 4 layers recommended | Solid ground plane, 90 ohm USB differential pairs, RF keepout, short SIM traces. |

## Bring-up and validation

1. **Enumeration:** confirm Windows shows a new network adapter, camera, microphone/speaker endpoints, and a COM port for GPS. If any shows as an unknown device, stop — the app must not be changed to accommodate it.
2. **Modem:** verify SIM presence, registration, APN and data bearer with AT commands. Confirm the NCM/ECM adapter receives a default gateway; the USSD panel should show it as the auto-detected gateway under Method 1. A manual override remains available if the firmware does not publish a gateway.
3. **MiFi fallback:** run checklist section G against this interface: primary route stays primary, fallback binds only to this NIC, TLS requirement is honoured, sealed chat and keyed call work, and primary is restored.
4. **GPS:** confirm a live NMEA stream and run the mobile/location check. Do not mark it from the PCB's presence alone.
5. **Audio:** confirm Windows selects the USB mic/speaker endpoints, then have a person hear both sides of a call.
6. **Camera:** confirm a UVC frame is captured by the existing helper, then have a person look at the video.
7. **Two-laptop:** run checklist section D with the second Windows laptop on another network. The board does not replace that peer.
8. **Record:** capture boards, SIM carrier, APN, gateway IP, bands, TLS setting and human observations in `diagnostics\manual_signoff_checklist.md`.

## Decisions needed before schematic work

- Target country, carrier and required LTE bands.
- Is the damaged part the modem or the SIM? A bad SIM needs replacement from the carrier.
- USB-attached modem board (recommended) or standalone Wi-Fi MiFi box.
- USB-powered bench rig or battery-powered field rig.
- Camera resolution and audio jack/format.
- Regulatory target (PTA/CE/FCC) and enclosure.
- Confirmation that `UssdApp.exe` must remain byte-for-byte unchanged (recommended).

Once those are fixed, the next deliverable is a schematic-level design review with exact module part numbers, power budget and antenna placement. No board should be ordered or called validated until it is built and the checks above are observed.
