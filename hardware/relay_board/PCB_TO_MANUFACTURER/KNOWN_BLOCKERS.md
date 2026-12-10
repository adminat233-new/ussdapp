# What cannot be closed from this environment

These are not wording cleanups; they are fabrication/security/physical blockers.

## Hardware / PCB fabrication

- No fab-ready custom logic PCB exists yet.
- `relay_board.kicad_pcb` has **0 tracks, 0 vias**.
- `relay_board.kicad_pcb` has **16 concept footprints** and no `concept:*`
  replacement with real manufacturer geometry.
- No non-CM5 pin map is complete. `TBD` remains for RM520N-GL, AX210, PoE PD,
  RJ45/magnetics, PCIe switch, USB hub, SIM, RTL8211F, RTL8111H, SX1262/RNode,
  regulators, antennas, LEDs, RTC, surge parts, etc.
- No real KiCad footprint libraries are selected for every part.
- No real routing, controlled-impedance stackup, antenna keepouts, RF matching,
  stitching, thermal vias, thermal pad, or RF shielding.
- No KiCad ERC/DRC run. `kicad-cli`/KiCad is not installed in this environment.
- No logic-board Gerber set, Excellon drill, XY/pick-and-place, assembly drawing,
  BOM fully locked with orderable MPNs, or board STEP.
- No fab-first-article check.
- No physical PCB test: power, PoE negotiation, both GbE, PCIe, Wi-Fi, cellular,
  dual SIM, RNode/LoRa, USB, reset, relay TLS/federation, thermal, IP66, surge,
  grounding, emissions, antenna SWR, and field range.
- No certified antenna choice, regulatory approval, module grant confirmation,
  carrier approval, or site-survey proof.
- No Linux/Mono board bring-up. `relayd` builds here, but no Mono runtime is
  installed.
- Communication distance is not proven. It depends on certified radios,
  approved antennas, power limits, RF layout, grounding, site geometry, cellular
  coverage, and field testing.
- The separate mechanical prototype can be ordered; it does not close logic-PCB
  fabrication.

## Software / security limits

- `relay_tls` is server hosting only; clients need `require_relay_tls`.
- TLS uses OS trust + hostname checks + app relay-key pinning; no separate
  TLS-certificate pin was added.
- `relay_tls.pfx`, `identity.key`, `relay_id.key`, `relay_keys.txt`, and related
  key files still require OS file-permission hardening.
- Existing external plaintext backups cannot be scrubbed from this workspace.
  No plaintext `number_token`, `ai_api_key`, or `tracker_pair_code` is emitted
  by this app now.
- `OfflineSeal` has an 8-day / 1-day timestamp window; no persistent replay
  cache.
- Onion force mode blocks clear fallback but cannot eliminate traffic analysis.
- `relayd` `--relay-port-map` is accepted but UPnP is not implemented; forward
  TCP 45675.
- `relayd` does not open LoRa/RNode; RNode KISS is a separate USB-serial
  endpoint.
- `relayd` does not write `ussd_config.json`; configure by file/CLI.
- Linux/Mono, real modem/SIM, LoRa, regulatory, and physical field testing are
  not verified here.
