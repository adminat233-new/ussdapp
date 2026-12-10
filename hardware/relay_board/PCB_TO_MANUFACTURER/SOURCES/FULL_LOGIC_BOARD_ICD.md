# Full relay logic board — Interface Control Document (ICD)

**Status: DATASHEET-BACKED CONTROL DOCUMENT, NOT FAB-READY.** This is a real
module-level relay PCB architecture and a pin-level CM5 interface map. It is
not a routed KiCad board, not a finished schematic with selected non-CM5
footprints, not a Gerber set, and not a communication-distance guarantee.

This ICD exists so the full relay-server board can be reviewed and completed.
The earlier `prototype/` plate remains a **mechanical carrier only**, not the
relay logic PCB.

## 1. Sources and confidence

- CM5 datasheet: Raspberry Pi Ltd, `RP-008180-DS`, **release 3**, build 08/06/2026;
  published `https://pip.raspberrypi.com/documents/RP-008180-DS-cm5-datasheet.pdf`.
  Direct PDF download was not usable in this environment; the facts below are
  taken from the full CM5 200-pin table mirrored by
  `https://pinoutdb.org/en/component/raspberry-pi-compute-module-5`.
- CM5 facts used here: two 100-pin Hirose DF40 connectors; 55 x 40 mm;
  PCIe Gen2 x1; one USB 2.0; two USB 3.0; integrated GbE PHY; pins 1-100 on
  the top connector and 101-200 on the bottom connector. CM5 PCB is 1.24 mm;
  total mounted height is 4.94 mm or 7.44 mm depending on connector stacking.
  Connector parts `10164227-1001A1RLF` / `10164227-1004A1RLF` are named by
  Raspberry Pi for 1.5 mm / 4.0 mm stacking; verify supply and layout.
- Source tag `CM5_DS_R3` means "CM5 datasheet/pinout table release 3."
- Source tag `CONCEPT_BLOCK` means architecture-block placeholder, not a real
  module pinout.
- Source tag `TBD_*` means pin number/pin function/feature must be taken from
  that part's own hardware guide before layout. Do not invent it.
- `hardware/relay_board/netlist.csv` is generated from `generate_kicad.py`.
  `FULL_LOGIC_BOARD_ICD.md` is the human-readable interface authority.

### Known gaps, not hidden

- No real non-CM5 footprints or pinouts are selected. RM520N-GL, AX210, M.2,
  RJ45/magnetics, PoE PD, regulator, USB hub, SIM, RNode/SX1262, LED/reset,
  RTC, antenna, and surge parts remain **TBD**.
- No RGMII/PCIe/USB/RF signal-integrity constraints are verified.
- No tracks, vias, controlled-impedance stackup, antenna keepouts, thermal
  vias, stitching, or routing are generated.
- No ERC/DRC run, filled-zone verification, Gerber, drill, XY, or STEP output
  exists for the logic board.
- No module grant, host-emissions test, antenna approval, or field distance
  measurement is claimed.
- `kicad-cli`/KiCad is not installed in this environment, so ERC/DRC cannot
  be run here.

## 2. Board role and relay wiring

The board must host the app relay server, not merely expose radios.

- CM5 runs Linux plus `ussd-relayd` from `relayd/`.
- `ussd-relayd` serves the app `CallServer` protocol on TCP 45675 by default.
- Optional TLS uses `relay_tls.pfx`, `USSD_RELAY_TLS_PFX_PASSWORD`, `--relay-tls`,
  or `relay_tls: true`. TLS fails closed if the certificate is missing.
- Clients can require TLS with `--require-relay-tls` or
  `"require_relay_tls": true`; addresses must then be `tls://host:port` or
  `ssl://host:port` with a trusted, hostname-matching certificate.
- `relay_tls` and `require_relay_tls` are distinct: server hosting vs client
  enforcement.
- Sealed app payloads remain sealed inside the transport; TLS is not a
  substitute for app-level identity, number leases, sealed mail, or onion mode.
- CM5 is Linux-capable; the shipped Windows-only WPF app is not run on the
  board. The relay uses `relayd/`, `CallServer.cs`, `Security.cs`,
  `NumberLease.cs`, and `VoipCrypto.g.cs`.
- RNode KISS/LoRa remains a USB serial path at 115200 baud; it is not another
  Ethernet/Wi-Fi route and not a fab-tested radio path here.
- Modem/Wi-Fi reach, cellular bands, SIM failover, NAT, carrier rules, and
  relay federation still require live testing.

## 3. What "improve communication distance" means

The board does not make packets travel farther merely by being a custom PCB.
Distance comes from:

1. selecting certified radio modules and approved antennas;
2. correct 50-ohm RF routing, keepouts, matching, filtering, and antenna
   placement;
3. higher/lower transmit power strictly within module and regional limits;
4. stable power, thermal, grounding, surge protection, and clean site geometry;
5. antenna height, line-of-sight, cable loss, mast grounding, interference,
   and channel/band selection;
6. relay reach over Ethernet/cellular/Wi-Fi and optional federation; and
7. LoRa/RNode parameters for low-rate long-range links, not voice/bulk chat.

No fab-ready routed board here proves longer range. Field site survey and two-
radio interoperability tests are required.

## 4. CM5 module and power facts

| Fact | Value / rule |
|---|---|
| Compute module | Raspberry Pi CM5, BCM2712, optional eMMC; global BOM uses CM5 8 GB / 64 GB eMMC |
| Connectors | two 100-pin Hirose DF40; pins 1-100 top, 101-200 bottom |
| Size | 55 x 40 mm; PCB 1.24 mm; mounted height 4.94 mm or 7.44 mm by connector stacking |
| Input power | 5 V on pins 77/79/81/83/85/87 |
| CM5 3.3 V output | pins 84/86; not an input for the carrier to power CM5 |
| CM5 1.8 V output | pins 88/90; not an input for the carrier to power CM5 |
| GPIO_VREF | pin 78; CM5 GPIO reference voltage for the selected GPIO mode; do not drive it as a power rail |
| VBAT | pin 76; backup/RTC supply only; not listed as module main power; require datasheet confirmation before use |
| GND | many CM5 GND pins; star/solid return topology must be completed in layout. Never power a signal pin. |

CM5 5 V input needs adequate current for CM5 + downstream supplies; rail
capacitance, inrush, sequencing, fuses, bulk caps, thermal design, and module
datasheet limits are not closed. Do not use CM5_3.3V or CM5_1.8V to power the
carrier except as documented loads within module limits.

## 5. Datasheet-backed CM5 pin map

Nets match `netlist.csv`. `U4` is the CM5 reference. All pins below are
`CM5_DS_R3`. `GND` pins are return connections, not controls.

| CM5 pin | Connector | Signal / net | Use / direction |
|---:|---|---|---|
| 3 | top | `ETH0_MDI3_P` | GbE MDI pair 3 positive; to GbE PHY / RJ45, 100-ohm diff pair |
| 5 | top | `ETH0_MDI3_N` | GbE MDI pair 3 negative; to GbE PHY / RJ45, 100-ohm diff pair |
| 4 | top | `ETH0_MDI1_P` | GbE MDI pair 1 positive; to GbE PHY / RJ45, 100-ohm diff pair |
| 6 | top | `ETH0_MDI1_N` | GbE MDI pair 1 negative; to GbE PHY / RJ45, 100-ohm diff pair |
| 9 | top | `ETH0_MDI2_N` | GbE MDI pair 2 negative; to GbE PHY / RJ45, 100-ohm diff pair |
| 11 | top | `ETH0_MDI2_P` | GbE MDI pair 2 positive; to GbE PHY / RJ45, 100-ohm diff pair |
| 10 | top | `ETH0_MDI0_N` | GbE MDI pair 0 negative; to GbE PHY / RJ45, 100-ohm diff pair |
| 12 | top | `ETH0_MDI0_P` | GbE MDI pair 0 positive; to GbE PHY / RJ45, 100-ohm diff pair |
| 15 | top | `ETH0_NLED3` | Ethernet active-low activity indicator; CM5_3.3V, 8 mA; buffer/external LED per requirements |
| 17 | top | `ETH0_NLED2` | Ethernet active-low speed indicator; CM5_3.3V, 8 mA |
| 18 | top | `ETH0_SYNC_OUT` | GbE sync output; not a reset or general-purpose pin |
| 21 | top | `CM5_LED_NACT` | Active-low Pi activity LED; 20 mA max, 5 V tolerant; buffer external LED |
| 76 | top | `CM5_VBAT` | VBAT backup supply; confirm ratings/sequencing; not main 5 V power |
| 77 | top | `CM5_5V` | 5 V input to CM5 |
| 78 | top | `CM5_3V3` | GPIO_VREF; must be connected to CM5_3V3 (84/86) or CM5_1V8 (88/90); never floating or grounded; here CM5_3V3 |
| 79 | top | `CM5_5V` | 5 V input to CM5 |
| 81 | top | `CM5_5V` | 5 V input to CM5 |
| 83 | top | `CM5_5V` | 5 V input to CM5 |
| 84 | top | `CM5_3V3` | CM5 3.3 V output; do not backfeed |
| 85 | top | `CM5_5V` | 5 V input to CM5 |
| 86 | top | `CM5_3V3` | CM5 3.3 V output; do not backfeed |
| 87 | top | `CM5_5V` | 5 V input to CM5 |
| 88 | top | `CM5_1V8` | CM5 1.8 V output; do not backfeed |
| 89 | top | `CM5_WL_NDISABLE` | WL_nDisable; can float, internally pulled up; driven low disables Wi-Fi |
| 90 | top | `CM5_1V8` | CM5 1.8 V output; do not backfeed |
| 91 | top | `CM5_BT_NDISABLE` | BT_nDisable; can float, internally pulled up; driven low disables Bluetooth |
| 92 | top | `CM5_PWR_BUTTON` | PWR_Button; pull low; internally pulled up to 5 V through 10 k; not ground |
| 93 | top | `CM5_NRPIBOOT` | nRPIBOOT; low forces RPI boot; leave floating if unused; internally pulled up through 10 k |
| 94 | top | `CM5_CC1` | USB PSU PD CC1; can wire to USB-C; not ground |
| 95 | top | `CM5_LED_NPWR` | Active-low power LED output; buffer required; not ground |
| 96 | top | `CM5_CC2` | USB PSU PD CC2; can wire to USB-C; not ground |
| 97 | top | `CM5_CAM_GPIO0` | CAM GPIO0 / GPIO34 or bus with pin 100; not ground |
| 98 | top | `GND` | Ground return |
| 99 | top | `CM5_PMIC_ENABLE` | PMIC_Enable; drive low to power off; internally pulled up 100 k to 5 V |
| 100 | top | `CM5_CAM_GPIO1` | CAM GPIO1 / GPIO35; internally pulled up 15 k; not ground |
| 101 | bottom | `USB2_OTG_ID` | USB2 OTG ID; terminate per CM5/hub requirements; not reset |
| 102 | bottom | `PCIE_CLKREQ_N` | PCIe clock request; pull-up/termination per switch/module requirements |
| 103 | bottom | `USB2_N` | USB 2.0 D- data |
| 104 | bottom | `PCIE_WAKE_N` | PCIe wake; termination/control per switch requirements |
| 105 | bottom | `USB2_P` | USB 2.0 D+ data |
| 106 | bottom | `PCIE_PWR_EN` | PCIe power enable output; route to downstream power switch as required |
| 109 | bottom | `PCIE_RST_N` | PCIe reset; shared PERST# scheme to verify against switch/module |
| 110 | bottom | `PCIE_CLK_P` | PCIe reference clock positive; 100-ohm diff pair |
| 111 | bottom | `USB3_VBUS_EN` | USB VBUS enable; route to power switch per requirements |
| 112 | bottom | `PCIE_CLK_N` | PCIe reference clock negative; 100-ohm diff pair |
| 116 | bottom | `PCIE_RX_P` | PCIe RX positive (CM5 receive); 100-ohm diff pair |
| 118 | bottom | `PCIE_RX_N` | PCIe RX negative (CM5 receive); 100-ohm diff pair |
| 122 | bottom | `PCIE_TX_P` | PCIe TX positive (CM5 transmit); 100-ohm diff pair |
| 124 | bottom | `PCIE_TX_N` | PCIe TX negative (CM5 transmit); 100-ohm diff pair |
| 128 | bottom | `USB3_0_RX_N` | USB3 port 0 RX input negative; 100-ohm diff pair |
| 130 | bottom | `USB3_0_RX_P` | USB3 port 0 RX input positive; 100-ohm diff pair |
| 134 | bottom | `USB3_0_DP` | USB3 port 0 USB2 D+ companion |
| 136 | bottom | `USB3_0_DM` | USB3 port 0 USB2 D- companion |
| 140 | bottom | `USB3_0_TX_N` | USB3 port 0 TX output negative; 100-ohm diff pair |
| 142 | bottom | `USB3_0_TX_P` | USB3 port 0 TX output positive; 100-ohm diff pair |
| 157 | bottom | `USB3_1_RX_N` | USB3 port 1 RX input negative; 100-ohm diff pair |
| 159 | bottom | `USB3_1_RX_P` | USB3 port 1 RX input positive; 100-ohm diff pair |
| 163 | bottom | `USB3_1_DP` | USB3 port 1 USB2 D+ companion |
| 165 | bottom | `USB3_1_DM` | USB3 port 1 USB2 D- companion |
| 169 | bottom | `USB3_1_TX_N` | USB3 port 1 TX output negative; 100-ohm diff pair |
| 171 | bottom | `USB3_1_TX_P` | USB3 port 1 TX output positive; 100-ohm diff pair |
| 187 | bottom | `GND` | Ground return |
| 188 | bottom | `GND` | Ground return |
| 189 | bottom | `GND` | Ground return |
| 190 | bottom | `GND` | Ground return |
| 191 | bottom | `GND` | Ground return |
| 192 | bottom | `GND` | Ground return |
| 193 | bottom | `GND` | Ground return |
| 194 | bottom | `GND` | Ground return |
| 195 | bottom | `GND` | Ground return |
| 196 | bottom | `GND` | Ground return |
| 197 | bottom | `GND` | Ground return |
| 198 | bottom | `GND` | Ground return |
| 199 | bottom | `GND` | Ground return |
| 200 | bottom | `GND` | Ground return |

### Reset / control pins

- CM5 `PWR_Button` = **pin 92**; pull low; internally pulled up to 5 V through
  10 k. `nRPIBOOT` = **pin 93**; low forces RPI boot; leave floating if unused;
  internally pulled up through 10 k. `PMIC_Enable` = **pin 99**; drive low to
  power off CM5; internally pulled up 100 k to 5 V. `nWireless_Disable` =
  **pin 89**; `nBT_Disable` = **pin 91**; both can float and are internally
  pulled up. `LED_nACT` = **pin 21**; `LED_nPWR` = **pin 95**. No separate
  CM5 run/reset pin is invented.
- `PCIe_nRST` pin 109 is a PCIe output, not a CM5 reset. USB OTG ID pin 101 is
  a USB host role signal, not a CM5 reset.

## 6. Subsystem interfaces

### 6.1 Power / PoE / PD

- J1 RJ45 PoE input plus PoE PD 802.3bt Type 3, 51 W PD class; 60 W injector
  target; optional 12 V auxiliary second feed.
- PoE pins, magnetics, bridge rectifier, surge, common-mode chokes, fuses,
  TVS, grounding, output isolation, and power-good signals are **TBD** from
  the PoE PD and RJ45 magnetics guides.
- Rails: input protection -> PD -> 12 V; 12 V -> 5 V/5 A; 5 V -> 3.3 V/3 A;
  SIM voltage separately per modem requirement; modem 4 V rail per RM520N-GL
  guide. Exact regulator pins are **TBD**.
- CM5 5 V outputs listed above feed CM5, not unbounded downstream loads.
- Power-up sequencing, discharge, reverse-polarity, reset hold, bulk/local
  capacitance, inrush, thermal pad, and rail monitoring are not closed.

### 6.2 GbE primary (CM5 integrated PHY)

- `U4` CM5 integrated GbE PHY -> `U3` RTL8211F/or selected PHY -> J1 RJ45
  with PoE-rated magnetics. Current concept placeholder is RTL8211F; no need
  to add a second PHY if using CM5 GbE directly should be re-evaluated.
- CM5 MDI pair 3 = pins 3/5; pair 1 = 4/6; pair 2 = 9/11; pair 0 = 10/12.
- MDI ordering/polarity at the RJ45 magnetics must match the selected jack and
  cable; 100-ohm differential, length matching, stub limits, and ESD are not
  routed. Jack pins and LED scheme are **TBD**.
- CM5 GbE LEDs pins 15/17 and SYNC_OUT pin 18 are listed, but exact LED/PHY
  wiring is not claimed. `U3` RTL8211F pins and RGMII requirements are **TBD**
  from Realtek and the actual schematic; if no external PHY is needed, remove U3.

### 6.3 GbE secondary

- `U7` RTL8111H or selected GbE controller -> J2 RJ45 with separate magnetics.
- PCIe lane sharing uses `U5` PCIe fan-out `ASM1182e` or verified alternative;
  PCIe assignment must match selected switch and `U7`.
- `U7` pins, jack pins, magnetics pins, PCIe reset/clock wiring, and RGMII/
  PCIe constraints are **TBD** from Realtek and switch guides.

### 6.4 PCIe

- CM5 exposes one PCIe Gen2 x1 lane; `U5` fans it out to Wi-Fi and second GbE
  in the current concept. Real ASM1182e pinout, straps, reset, reference clock,
  power sequencing, and calibration are **TBD**.
- PCIe nets listed: `PCIE_CLKREQ_N`, `PCIE_WAKE_N`, `PCIE_PWR_EN`, `PCIE_RST_N`,
  `PCIE_CLK_P/N`, `PCIE_RX_P/N`, `PCIE_TX_P/N`, `PCIE_X1`, `PCIE_WIFI`,
  `PCIE_ETH2`, `PERST`.
- 100-ohm differential pairs, length matching, reference clock routing, AC
  coupling, termination, stitching, keepouts, and reset timing are not closed.
- The current concept shares one CM5 lane; it does not claim more bandwidth.

### 6.5 USB 2.0

- `U8` USB2 hub, `USB_MODEM`, `USB_LORA`, `USB_MAINT`, `USB_MAINT` / J8
  maintenance, modem and RNode ports. CM5 USB2 pins are 101/103/105.
- Hub pins, port power switching, ESD, pull-ups, CC1/CC2 on USB-C, VBUS
  sourcing, inrush, and `USB_OTG_ID` termination are **TBD**.
- CM5 has one USB2; hub downstream count, speed, and power are not claimed.

### 6.6 USB 3.0

- CM5 has two USB3 ports. Current concept puts modem/LoRa/maintenance behind
  a USB2 hub and uses USB3 for PCIe-backed peripherals only if selected; this
  must not be claimed until hub/switch wiring is completed.
- Port 0 pins: RX 128/130, DP/DM 134/136, TX 140/142.
- Port 1 pins: RX 157/159, DP/DM 163/165, TX 169/171.
- `USB3_VBUS_EN` pin 111 listed; actual VBUS power and termination are **TBD**.
- USB3 polarity in the netlist uses datasheet `RX_N`/`RX_P`, `TX_N`/`TX_P`;
  it is not guessed.
- Modem currently uses USB mode; USB3 modem routing is not claimed.

### 6.7 Wi-Fi 6 / antennas

- `U6` M.2 E-key Wi-Fi 6 `AX210` or regional equivalent; `PCIE_WIFI`;
  `ANT_W1` / `ANT_W2`; separate Bluetooth if used. Real M.2 E-key pinout,
  3.3 V requirements, straps, USB/PCIe assignment, and approved antenna list
  are **TBD** from Intel/AX210 and the module grant.
- RP-SMA bulkheads at edge with surge protection; no copper under antenna;
  keepouts and ground plane clearance are not routed.

### 6.8 Cellular modem and dual SIM

- `U9` Quectel RM520N-GL, M.2 3052 B-key, global 5G NR SA/NSA + LTE Cat-20 +
  GNSS, USB mode currently, `V4V0`, `SIM`, `ANT_CMAIN`, `ANT_CDIV`.
- USB_MODEM connection to hub; exact USB 2.0/USB3 mode, `PWRKEY`, `RESET`,
  `WAKE`, `DTR`, `RING`, `STATUS`, `PERST`, modem 4 V regulator, and antenna
  pins are **TBD** from Quectel RM520N-GL hardware guide.
- `J7` dual SIM holder: SIM1/SIM2 selection, hot-swap, `V1V8_SIM`/`V3V3_SIM`,
  `SIM_CLK`, `SIM_DATA`, `SIM_RST`, `SIM_SELECT`, `SIM_DET`, ESD are **TBD**
  from RM520N-GL and SIM holder datasheets. Dual SIM failover is not tested.
- Cellular and GNSS antennas are separate; approved antenna lists and band
  coverage are not closed.

### 6.9 LoRa / RNode KISS

- `U10` RNode-compatible KISS at 115200 USB serial. Current concept is
  STM32G0B1 + SX1262; exact RNode firmware/pinout and `SX1262` `SPI`, `DIO1`,
  `BUSY`, `NRESET`, `NSS`, `RXEN`, `TXEN`, `DIO2`, `DIO3`, TCXO, `ANT_LORA`
  wiring are **TBD** from RNode firmware and Semtech guides.
- `LORA_DIO`, `SPI_SX`, `USB_LORA`, `ANT_LORA`, `V3V3`, `GND` are conceptual
  nets only. No app change is required if RNode KISS works; no interoperability
  or distance is claimed.
- LoRa region plan and regional power/TX gating are commissioning decisions,
  not automatic global settings.

### 6.10 LEDs / reset / misc

- Status LEDs `PWR`, `WAN`, `RELAY`, `RADIO`, `PD_OK`, `RELAY_OK`, `WAN_LED`,
  `RADIO_LED`, `LED1`, `LED2`, `LED0`, `BT`, reset button, surge indicator:
  exact pins, resistors, polarity, and CM5/PHY interaction are **TBD**.
- `D1` current concept is `Status LEDs + reset`; no GPIO assignment is claimed.
- CM5 power/reset/status pins are real from section 5; external LED/reset
  circuitry is still not selected.

### 6.11 RTC

- RTC + coin cell `Y1 PCF8523` or verified alternative; `VBAT`, battery,
  I2C, interrupt, oscillator, and reset wiring are **TBD**. CM5 `VBAT` pin 76
  is listed but its use is not assumed.

## 7. Netlist policy

- `Reference,Value,Pin,Net,Source` in `netlist.csv`.
- `CM5_DS_R3` = datasheet-backed CM5 pin number.
- `CONCEPT_BLOCK` = generic architecture block pin, not a module pinout.
- `TBD` = pin number/pin assignment not known; not fab-ready.
- `TBD_*` source = exact hardware guide needed.
- `CONCEPT_BLOCK` rows inside other references do not satisfy footprint
  selection, pin mapping, or routing.
- Multiple `CM5_5V`, `CM5_3V3`, `CM5_1V8`, and `GND` pins may share nets by
  design; signal nets must not be duplicated by accident.
- Original generic `P1-P6` CM5 rows are intentionally not emitted for U4.

## 8. What must be closed before calling the logic board fab-ready

1. Select a real CM5 carrier socket/footprint and verify DF40 parts and 55 x
   40 mm keepouts against CM5 datasheet.
2. Select exact non-CM5 parts and real KiCad footprints. No `concept:CONCEPT_*`.
3. Complete pin maps for every selected part. No `TBD`.
4. Rebuild schematic with correct symbols, power flags, pull-ups/pull-downs,
   termination, straps, ESD, fuses, capacitors, and reset sequencing.
5. Run KiCad ERC. Resolve all errors/warnings that matter.
6. Choose and verify a 4-layer stackup, copper weights, impedance, surface
   finish, hole sizes, padstacks, courtyards, clearances, and DF40 geometry.
7. Route power first; then RGMII; then PCIe; then USB; then RF. Match pairs;
   place vias/termination correctly; verify return paths.
8. Complete antenna keepouts, RF matching, ground moats, surge grounding, and
   module keepouts. Keep switching regulators away from RF.
9. Fill and verify zones/stitching. Confirm thermal vias and heat sinking.
10. Run KiCad DRC. Fix all errors; document intentional exceptions.
11. Generate and inspect Gerber, Excellon drill, `XY.csv`, `netlist`, STEP/3D,
    assembly drawing, pick-and-place, and BOM. Compare against KiCad source.
12. Get fab quote/build-set check, stencil, assembly, and first-article test.
13. Verify on a real board: power rails, PoE negotiation, both GbE, PCIe
    enumeration, Wi-Fi, cellular + dual SIM failover, RNode KISS, USB-C,
    reset, relay TLS, federation, store-and-forward, thermal, IP66, ground,
    surge, emissions, antenna SWR, and distance. Do not claim until measured.
14. Regulatory signoff: modular grants, host FCC/EN 55032, LoRa region,
    cellular carrier approvals, antenna lists, and site-specific checks.

## 9. What can be honestly said today

- CM5 pin numbers above are datasheet-backed from release 3.
- The board architecture covers the app relay server and the requested radio/
  network layers.
- A complete concept `netlist.csv` exists with explicit `TBD` placeholders.
- A separate 120 x 130 mm mechanical carrier plate remains fab-able; it is not
  this logic PCB.
- The logic PCB itself is **not** fab-ready, **not** routed, **not** DRC-clean,
  **not** a Gerber set, and **not** distance-tested. Do not send it to a fab.
