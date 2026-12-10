# Relay Logic Board — hardware architecture specification

Status: 2026-12-01. The logic board is a datasheet-backed concept/interface
control document for review, **not** a routed or fab-ready board. The COTS
mechanical prototype in `hardware/relay_board/prototype/` **is**
printable/fab-able as a carrier plate; see section 11. Companion files:
`hardware/relay_board/*.kicad_*` (concept schematic and placement) and
`hardware/relay_board/FULL_LOGIC_BOARD_ICD.md`.
This document supersedes the "decisions needed" list in `CUSTOM_PCB_RIG_PLAN.md`
for this separate hardware project. It does **not** change the shipped
`UssdApp.exe`.

## 1. Decisions that define this design

| Decision | Value | Source |
|---|---|---|
| Deliverable | Spec + KiCad project, spec first | user, 2026-12-01 |
| Compute | Raspberry Pi CM5 on a custom carrier | user |
| Coverage layers | LoRa/RNode KISS, LTE/5G + SIM failover, high-gain Wi-Fi 6 + RP-SMA, dual GbE + PoE | user |
| Mounting | Outdoor, weatherproof mast | user |
| Relay role | Always-on relay server for the app's `CallServer` protocol | user |
| Target market | Global / multi-region | user, 2026-12-01 |
| Modem | Quectel RM520N-GL, M.2 3052 B-key, global 5G + LTE fallback | suggested below |
| PoE | 802.3bt Type 3 (60 W injector, 51 W PD) | suggested below |
| Regulatory baseline | Modular approvals + FCC Part 15B / EN 55032 Class B | suggested below |
| Enclosure | IP66 die-cast aluminium, mast mount, surge protected | suggested below |

## 2. What the board must actually run

The app's relay is a C# class, not a separate binary:

- `Csharp\CallServer.cs:85` — `CallServer`, default TCP port **45675**
  (`CallServer.cs:87`), `Start()` binds `TcpListener(IPAddress.Any, port)` at
  `CallServer.cs:1994-2012`.
- Newline text verbs (`REG`, `KA`, `MSG`, `CONF_*`, federation `RLINK`/`RDIST`,
  `MWHO`, `ONION`, `RPUB`/`PKQ`, …) — `CallServer.cs:15-83` and
  `CallServer.cs:2426-2518`.
- TLS is optional server-cert-only on hosted relay sockets:
  `<home>\relay_tls.pfx`, password from `USSD_RELAY_TLS_PFX_PASSWORD` —
  `CallServer.cs:1953-1966`, `:2146-2150`. `relay_tls` is server hosting only.
  Clients can independently require TLS with `--require-relay-tls` or
  `"require_relay_tls": true`, using `tls://`/`ssl://` relay addresses.
- State under `Home.Dir`: sealed `mail/*.mail`, `number_leases.txt`,
  `relay_ledger.txt`, `relay_id.key`, `relay_keys.txt`, `peer_keys.txt`
  (`CallServer.cs:176-178`, `:710-717`, `:520-525`, `:2878-2886`, `:3138-3145`).
- Threads: accept, one dedicated peer notifier (sole writer of `PEERS`), 5 s
  upkeep, one thread per client; `KA` every 20 s, 95 s receive timeout
  (`CallServer.cs:2037-2069`, `:2131-2150`, `:3433-3454`).
- Radio path is **USB serial**, not IP: `SerialPort(port, 115200, None, 8, 1)`
  then `RadioTransport("kiss", stream, 1200, 100, carries)` at
  `UssdApp.cs:5435-5466`; KISS/AX.25-shaped framing in `Csharp\Radio.cs:13-26`,
  `:330-459`. Hardware is explicitly untested there.
- The shipped exe is Windows-only WPF/.NET 4.0 (`Csharp\build.bat:1-28`,
  `README.md:201-210`). **A Linux board cannot run `UssdApp.exe`.** A headless
  relay daemon must be ported from `CallServer.cs` + `Security.cs` plus small
  shims for `Home.Dir`, `Emit`/`Hang.Trace`, config and TLS (section 8).

The "six companion services" in the UI are launchers, not daemons
(`UssdApp.cs:9301-9365`, `docs\CAPABILITY_BOUNDARIES.md:9-15`). LiveKit/TURN in
`CallingServer/` is a separate product and is **out of scope** for this board.

## 3. Architecture

```mermaid
flowchart TB
  subgraph MAST["Outdoor mast enclosure (IP66, grounded)"]
    PoE["802.3bt Type 3 injector (60 W)<br/>(non-PoE switch side)"] --> PD["PoE PD + surge<br/>802.3bt Type 3 controller"]
    DC["12 V DC aux (optional)"] --> PD
    PD --> PWR["12 V / 5 V / 3.3 V rails<br/>fused, bulk caps, thermal vias"]

    subgraph CM5["CM5 carrier"]
      SOC["CM5 (BCM2712, 8 GB,<br/>64 GB eMMC, heatsink)"]
      PHY["RTL8211F<br/>RGMII PHY"]
      SW["ASM1182e<br/>PCIe 2.0 x1 -> 2 lanes"]
      WIFI["M.2 E-key<br/>Wi-Fi 6 (AX210)"]
      ETH2["RTL8111H<br/>GbE controllers"]
      HUB["USB 2.0 hub<br/>FE1.1S / VL812"]
      MODEM["M.2 B-key modem<br/>(USB mode) + SIM"]
      LORA["STM32G0 + SX1262<br/>RNode USB CDC 115200"]
    end

    PWR --> SOC
    SOC -- RGMII --> PHY --> J1["RJ45 #1 (PoE in)<br/>WAN / primary relay"]
    SOC -- PCIe x1 --> SW
    SW --> WIFI
    SW --> ETH2 --> J2["RJ45 #2<br/>LAN / secondary"]
    SOC -- USB 2.0 --> HUB
    HUB --> MODEM
    HUB --> LORA
    HUB --> USB["USB-C maintenance<br/>(console / provisioning)"]
  end

  WIFI --> A1["2x RP-SMA high-gain<br/>2.4/5/6 GHz"]
  MODEM --> A2["4x U.FL -> SMA<br/>cellular + GNSS"]
  LORA --> A3["RP-SMA<br/>LoRa antenna"]
  MODEM --> SIM["Dual SIM holder<br/>( failover )"]

  J1 --> NET["Existing LAN / internet"]
  J2 --> PEER["Local peers / second board"]
  A2 --> CELL["Carrier network"]
  A3 --> LORAWAN["Long-range low-rate mesh"]
```

### Why this shape

- **One PCIe lane, two consumers.** CM5 exposes a single PCIe 2.0 lane. A
  `ASM1182e` fan-out lets Wi-Fi 6 and the second GbE controller share it; both
  are lane-width-limited but the relay protocol is small text frames, so this
  is acceptable. *Verify CM5 lane count and RGMII/Ethernet PHY requirement
  against the current CM5 datasheet before ordering.*
- **Modem and radio on USB.** Both naturally enumerate as standard Linux
  devices: the modem as a WWAN/NCM or AT serial interface, the RNode as
  `/dev/ttyACM*` at 115200 — exactly what `Radio.cs` expects.
- **PoE first, DC second.** A mast is usually powered by the Ethernet run.
  802.3bt gives headroom for a modem burst; 802.3at is only enough with an LTE
  (not 5G) modem.

## 4. Power budget (peak, worst case)

| Block | Typical | Peak | Note |
|---|---:|---:|---|
| CM5 + eMMC + heatsink | 7 W | 12 W | 8 GB module, no display |
| Wi-Fi 6 (AX210) | 2 W | 3 W | high tx power |
| 5G modem (RM520N) | 3 W | 8 W | LTE Cat-4 baseline ~4 W |
| LoRa SX1262 + MCU | 0.4 W | 1 W | TX bursts |
| GbE PHY x2, hub, PCIe switch | 1.5 W | 2.5 W | |
| PoE PD + regulator losses | 2 W | 3 W | |
| **Total** | **16 W** | **29.5 W** | |

- **Locked: 802.3bt Type 3 (51 W PD)** with a 60 W injector at the mast.
  802.3at (25.5 W PD) is insufficient at 5G peak; it works only with a
  lower-power LTE-only BOM. The 12 V DC auxiliary input remains as a second
  feed for sites without a bt-capable switch.
- **Global bands:** the RM520N-GL covers the broad NR/LTE band set across
  regions with one part number, so no regional modem variant is needed for
  the primary BOM. Antennas must still cover the bands actually used.
- Rails: 12 V from PD → 5 V/5 A buck for CM5 and modem → 3.3 V/3 A for PHYs,
  SIM, flash; 1.8 V for SIM where required. Fuse each branch; bulk capacitance
  at modem input per module datasheet.
- Fanless: CM5 on a finned heatsink bonded to the enclosure's metal backplate;
  thermal soak test at 45 °C ambient with modem transmitting.

## 5. Subsystem design notes (schematic-level)

### 5.1 Power / PoE
- RJ45 #1 magnetics rated for PoE; PoE PD controller with 802.3bt signature,
  bridge rectifier for either polarity, and a 12 V flyback/dc-dc stage.
- Input protection: gas-discharge tube + TVS on pairs, common-mode choke,
  fuse, reverse-polarity MOSFET on the DC aux input.
- Ground: chassis ground to enclosure and antenna surge arrestors; digital
  ground tied through a single 0 Ω/ferrite at the PD stage.

### 5.2 Ethernet
- Eth0: CM5 RGMII → RTL8211F → RJ45 #1 with integrated magnetics and LEDs.
  Match RGMII length, 100 Ω differential pairs, 2.5 kV isolation.
- Eth1: PCIe → RTL8111H → RJ45 #2. Separate magnetics, own LED pair.
- Both jacks at opposite board edges, with Ethernet ESD arrays at the pins.

### 5.3 PCIe / Wi-Fi
- ASM1182e upstream to CM5 PCIe, two downstream ports.
- M.2 2230 E-key socket for AX210 (or regional equivalent), 3.3 V rail,
  PCIe 50 Ω routing, REFCLK and PERST# handled per module spec.
- Two u.FL pigtails to RP-SMA bulkheads at the board edge; keep a no-copper
  keepout under antenna traces and the module keepout area.

### 5.4 USB / modem / radio
- USB 2.0 hub with individual port power control and ESD on every external
  port. CM5 downstream ports used: modem, LoRa bridge, maintenance USB-C.
- **Locked modem:** Quectel RM520N-GL in an M.2 3052 B-key socket. It is a
  global 5G NR SA/NSA + LTE Cat-20 part with GNSS and a single broad band set,
  so one BOM serves all target regions. Route USB 2.0 (USB 3 only if the CM5
  datasheet confirms it on the chosen port), SIM 1.8/3 V with ESD, PWRKEY/
  RESET via GPIO or a small MCU, and 4× u.FL to SMA for main/diversity/GNSS.
  A lower-cost regional LTE variant is not part of the global primary BOM.
- LoRa: STM32G0 (USB CDC, 115200 baud) + SX1262, SPI + DIO1/BUSY, TCXO,
  RP-SMA with gas-discharge protection. Firmware = RNode-compatible KISS so
  no app change is needed. Isolate this section with a ground moat and keep
  switching regulators away from the RF input.
- Status: 4 LEDs (PWR, WAN, RELAY, RADIO), one recessed reset button.

### 5.5 Mechanical / environmental
- **Locked enclosure:** 120 × 130 mm four-layer board, four M3 mounting holes
  with ground pads, in an IP66 die-cast aluminium case with cable glands and
  drip loops on every cable.
- Antennas mounted **outside** the enclosure on RP-SMA bulkheads; modem and
  Wi-Fi antennas separated vertically on the mast.
- Surge protection on every external conductor; bond enclosure to mast ground.
- Metal backplate doubles as the CM5 heatsink (thermal pad to the BCM2712).

## 6. Coverage: what "wider" means here

| Layer | Mechanism | Realistic gain | Honest limit |
|---|---|---|---|
| WAN reach | Ethernet primary + LTE/5G failover | Relay stays online when the wired path drops | Needs active SIM/plan and carrier bands; no claim until tested |
| Local client reach | Wi-Fi 6 + high-gain RP-SMA antennas | Larger local client radius and more clients than an SBC's onboard radio | Regulated EIRP and antenna gain caps; site survey required |
| Long-range, low-rate | LoRa/RNode KISS radio at 115200 USB serial | Kilometre-scale links where IP is unavailable | `RadioTransport` frames at 1200 bps — command/telemetry, not voice or bulk chat |
| Geographic federation | `RLINK`/`RLIST` consented links between boards (`CallServer.cs`) | Multi-site mesh; onion option hides end identifiers | Peers must opt in; cross-relay media still needs a real path (AGENTS.md L16) |

The board widens **access and reach**; it does not make carrier, firewall, NAT,
or peer-availability claims true. Those still need observation.

### Global regulatory strategy (applies to every region)

A single board cannot hold one worldwide radio approval, so design for
**modular approval plus a host digital-device pass**:

- Keep the CM5, AX210 and RM520N-GL as certified modules on their approved
  carrier footprints. Do not modify their RF sections or feed an unapproved
  antenna; the antenna list in each module grant is part of the approval.
- Design the carrier to the strictest common baseline: **FCC Part 15B Class B**
  (US) and **EN 55032 / EN 55035 Class B** (EU). Passing both covers the
  digital-device emissions most other regimes reference.
- The LoRa SX1262 section is an intentional radiator of its own. Use a
  module/grant with regional approval or gate its TX power and band plan by
  region in firmware; 915 MHz (Americas), 868 MHz (EU) and 433/920 MHz bands
  are not interchangeable.
- Wi-Fi channel 12/13 and 6 GHz operation are allowed in some regions and not
  others — region code must be set at provisioning, not assumed at build.
- Country-specific approvals (e.g. PTA, MIC, SRRC, ANATEL) remain operator
  tasks. A "global" BOM is not a global certificate.
- Keep a per-region provisioning file with band plan, Wi-Fi country code and
  LoRa region; ship one image, select the profile at commissioning.

## 7. Indicative BOM

The target is global; the primary BOM below is therefore locked to one
worldwide modem part and an 802.3bt power path. Alternates exist only where
they do not break that global claim. Stock, regulatory grants and antenna
gains still need checking before an order is placed.

| Ref | Function | Primary | Alternate / note |
|---|---|---|---|
| U1 | Compute module | Raspberry Pi CM5 8 GB / 64 GB eMMC | CM5 4 GB; verify datasheet interfaces |
| U2 | PCIe fan-out | ASM1182e | other PCIe 2.0 x1 2-port switch |
| U3 | Wi-Fi 6 | Intel AX210 M.2 2230 E-key | regional MT7921; regulatory approval |
| U4 | GbE PHY (RGMII) | Realtek RTL8211F | LAN8720 (10/100 only — not acceptable) |
| U5 | GbE controller (PCIe) | Realtek RTL8111H | Intel i210-AT |
| U6 | USB 2.0 hub | FE1.1S / VL812 | must support per-port power switching |
| U7 | Modem — **global primary** | Quectel RM520N-GL (5G NR SA/NSA + LTE Cat-20, GNSS), M.2 3052 B-key | no regional modem variant in the primary BOM; EG25-G is an LTE-only cost option outside it |
| U8 | LoRa MCU | STM32G0B1 | must present USB CDC at 115200 |
| U9 | LoRa transceiver | Semtech SX1262 | SX1276 (older band plan) |
| U10 | PoE PD — **locked** | 802.3bt Type 3 controller (51 W PD), e.g. TPS23753/TPS23756 class with bt signature | 802.3at parts (TPS23754/Si34061) only for an LTE-only BOM |
| U11/U12 | DC-DC | 12→5 V 5 A, 5→3.3 V 3 A | low-EMI, sync buck |
| J1/J2 | RJ45 + magnetics | PoE-rated integrated magnetics | separate magnetics also fine |
| J3/J4/J5 | RP-SMA bulkhead | Wi-Fi x2, LoRa x1 | with surge arrestors |
| J6 | M.2 sockets | E-key 2230 + B-key 3052 | keyed correctly |
| J7 | SIM holder | dual micro-SIM, 1.8/3 V | ESD diodes mandatory |
| J8 | USB-C maintenance | USB 2.0 receptacle | ESD + 5 V polyfuse |
| D1..Dn | Protection | TVS/ESD arrays, GDT, fuse, ideal-diode | on every external line |
| Y1 | RTC + battery | PCF8523 + coin cell | relay clock in field |

## 8. Software plan (the part that makes it a relay)

1. **Done:** `relayd\` hosts the shipped `CallServer.cs`, `Security.cs` and
   `NumberLease.cs` unchanged, so wire verbs and state-file formats stay
   byte-compatible. `relayd\build.bat` uses this repository's C# 5 `csc.exe`;
   `relayd\build.sh` uses Mono `mcs` on the board. No NuGet or SDK is needed.
   Verified 2026-12-01: REG/KA/WHO smoke test PASS, a two-daemon sealed
   cross-relay chat test PASS (8/8 checks), and a TLS 1.2 handshake test PASS
   (see `relayd\README.md`).
2. Windows-only dependencies replaced by `relayd\Program.cs` / `Shims.cs`:
   `Home.Dir` → `/var/lib/ussd-relay`; `Hang.Trace` → opt-in trace file;
   `VoipCrypto` → generated verbatim from `VoipService.cs`. PFX stays on disk
   with `USSD_RELAY_TLS_PFX_PASSWORD`. No Registry/WMI/DPAPI in the relay path.
3. `relayd\ussd-relayd.service` is provided with `install-linux.sh`.
   `modem-watchdog.service` and `network-failover.service` remain to write.
4. Radio: RNode firmware on U8 exposes `/dev/ttyACM0` at 115200; the daemon
   opens it with the same KISS framing as `Csharp\Radio.cs`, or the Windows
   app can consume it over USB when attached locally.
5. Config mapping from `AppConfig` fields (`relay_policy`, `relay_allow`,
   `relay_peers`, `relay_onion`, `relay_carry_mail`, `relay_store_kb`,
   `relay_bandwidth_kbps`, TLS) to daemon arguments from `UssdApp.cs:2973-3090`
   and `README.md:238-251`. `relay_tls` maps server hosting; app clients use
   `require_relay_tls` separately.
6. Firewall: allow TCP 45675 (and 5349 if TLS is moved to a reverse proxy);
   no inbound rule for LoRa or modem management.

## 9. Validation before anyone calls this board good

1. **Power:** PoE negotiation at 802.3bt, rail voltages under modem burst,
   thermal soak in enclosure at 45 °C.
2. **Enumeration:** `ip link` shows both GbE interfaces; `nmcli` shows the
   modem; `/dev/ttyACM*` appears for the RNode.
3. **Relay:** start `ussd-relayd`, run `diagnostics\build_conf_test.bat` and
   the federation/cold-cache suites against the board's address.
4. **TLS:** present the PFX/PEM, confirm a TLS handshake from the Windows app.
   On Windows this is already proven twice: a pinned TLS 1.2 test and the
   shipped app over `tls://` with the OS trust chain (`relayd\tls_app_test.ps1`).
   It still has to be repeated on the board; until then do not claim board-level
   "encrypted transport".
5. **Radio:** KISS loopback at 115200; verify frames are counted on the
   receiving side; no claim of air interoperability until two real RNodes link.
6. **Failover:** remove Ethernet, confirm modem bearer and relay re-registration;
   restore Ethernet and confirm the primary path returns.
7. **Field:** mast-ground continuity, surge prototypes, IP66 rain test,
   antenna pattern check, carrier band scan.
8. **Record** results in `diagnostics/manual_signoff_checklist.md`; keep the
   "honest claims" bar from `HARDWARE_VALIDATION_PLAN.md:89-94`.

## 10. Locked decisions and verification actions

No architectural choice remains open for the prototype. These are locked:

| Item | Locked value |
|---|---|
| Target market | Global / multi-region, one hardware BOM |
| Compute | CM5 8 GB / 64 GB eMMC; relay state on eMMC at `/var/lib/ussd-relay` |
| Modem | Quectel RM520N-GL, M.2 3052 B-key, dual SIM failover |
| Power | 802.3bt Type 3 (60 W injector), 12 V DC auxiliary as second feed |
| Board / enclosure | 120 × 130 mm, four-layer, IP66 die-cast aluminium mast enclosure |
| Regulatory baseline | Modular radio approvals + FCC Part 15B / EN 55032 Class B host design |
| Radio regions | Selected at commissioning from one image via a per-region profile |
| Watchdog | systemd + PoE/DC power-cycle recovery for the prototype; add a supervisor IC only if field testing shows an unrecoverable hang |

What remains is **verification**, not design choice. Do not order until each
has a written answer:

1. **CM5 datasheet / ICD:** CM5 datasheet `RP-008180-DS` release 3 is located
   at `https://pip.raspberrypi.com/documents/RP-008180-DS-cm5-datasheet.pdf`.
   The direct PDF could not be downloaded here, but the full pin table was
   read via PinoutDB. Real CM5 pins are mapped in
   `hardware/relay_board/FULL_LOGIC_BOARD_ICD.md` and `netlist.csv`.
   PCIe Gen2 x1, two USB3 ports, one USB2, integrated GbE, connector, power,
   and reset/status controls have a datasheet basis; non-CM5 footprints,
   high-temperature eMMC rating, signal integrity, routing and DRC are still
   unverified and not fab-ready.
2. **Mast power:** confirm an 802.3bt injector exists at the far end. If only
   802.3at or DC is available, re-run the power budget and drop to LTE.
3. **Band/operator check:** confirm RM520N-GL band coverage against the actual
   SIM operators in each deployment region; antenna parts must cover those
   bands and stay inside each module grant's approved antenna list.
4. **Regulatory confirmation:** modular grants for CM5/AX210/RM520N-GL, LoRa
   module grant or firmware TX gating per region, and host Class B pre-scan.
   A global BOM is not a global certificate.
5. **Antenna and enclosure check:** RP-SMA gain limits, mast separation, IP66
   test, surge/ground continuity, and thermal soak at 45 °C ambient.
6. **Stock and lead time:** verify every primary part is obtainable; do not
   silently substitute a regional modem or a non-bt PoE controller.
7. **Software:** run the already-built `ussd-relayd` on the board under Mono
   and pass the relay/e2e suites against the board's address before calling it
   a relay rather than a radio box. On Windows the port, sealed federation
   (8/8), TLS 1.2 handshake and shipped-app-over-`tls://` test all pass; the
   Linux runtime does not. The shipped app needs a trusted-root certificate for
   `tls://` — see `relayd\README.md`.

## 11. What can actually be printed / sent today

| Item | Status | Where |
|---|---|---|
| COTS mechanical carrier plate | **Fab-ready as a blank board** | `hardware/relay_board/prototype/prototype_plate_gerbers.zip` |
| 3D-printable M3 standoff | **Print-ready** | `hardware/relay_board/prototype/M3_standoff_10mm.stl` |
| COTS module placement and harness | **Ready to build** | `hardware/relay_board/prototype/assembly.svg`, `BOM.csv`, `WIRING.md` |
| Datasheet-backed logic-board ICD + concept netlist | **Not fab-ready** | `hardware/relay_board/FULL_LOGIC_BOARD_ICD.md`, `hardware/relay_board/netlist.csv`, `hardware/relay_board/validate_full_logic.py` |
| Routed logic PCB (CM5, PCIe fan-out, PoE PD, RF) | **Not fab-ready** | `hardware/relay_board/relay_board.kicad_*`, `fabrication/README.md` |

The carrier plate is 120 × 130 mm, 1.6 mm FR4, with 16 non-plated mounting
holes. It has no copper routing, no RF layout and no impedance requirements.
It is how you build and test a real node now. The concept logic PCB has a
datasheet-backed CM5 pin map and complete architecture-level concept netlist,
but remains a design intent until real footprints, non-CM5 pin assignments,
routing, ERC/DRC and Gerber export are completed; do not upload it to a fab.
