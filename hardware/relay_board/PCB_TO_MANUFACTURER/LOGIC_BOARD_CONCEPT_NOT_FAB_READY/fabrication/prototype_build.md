# COTS prototype — no custom PCB required

This is the fastest honest path from "I have no prototype" to a working mast
node. It uses standard modules so the daemon, radio and WAN failover can be
tested before paying for a PCB. Part names are function-level examples; verify
availability, regional approval and pin compatibility before buying.

The ordered, validated package is in `..\prototype\`:
`prototype_plate_gerbers.zip` is the fab file, `assembly.svg` is the placement
guide, `BOM.csv` is the shopping list, `WIRING.md` is the harness, and
`M3_standoff_10mm.stl` can be 3D printed. Run `validate_prototype.py` there
before uploading.

## Shopping list

| Function | Buy | Notes |
|---|---|---|
| Compute | Raspberry Pi CM5 8 GB / 64 GB eMMC + official CM5IO carrier or equivalent | Needs Linux/arm64 and a PCIe or USB path for expansion |
| Cellular | Quectel RM520N-GL M.2 3052 B-key eval/breakout with USB, dual SIM, u.FL | Locked global modem; needs active SIM and data plan |
| SIM | Two carrier SIMs from different networks | Failover is untested until both are present |
| LoRa | RNode-compatible USB dongle (SX1262), region plan for your country | Must enumerate as `/dev/ttyACM*` at 115200 |
| Wi-Fi | Wi-Fi 6 adapter with external RP-SMA antennas | If the carrier has M.2 E-key use AX210; otherwise a USB adapter |
| Ethernet | Carrier's GbE + one USB3-to-GbE adapter for the second port | Second GbE on the custom board is PCIe; prototype can use USB |
| Power | 802.3bt Type 3 PoE splitter to 12 V/5 V, plus 12 V DC fallback | 60 W injector at the switch end; check modem peak |
| Protection | Surge-protected Ethernet coupler, GDT/TVS on DC, grounded enclosure | Mast installation, not bench-only |
| Enclosure | IP66 die-cast aluminium box, cable glands, RP-SMA bulkheads, mast bracket | Antennas outside the box, drip loops on every cable |
| Antennas | Cellular (main/div/GNSS), Wi-Fi 6, LoRa, all outside the box | Gain must stay inside module approval limits |

## Bench bring-up (do this before mast mounting)

1. Power the carrier from the PoE splitter; confirm 12 V and 5 V rails under
   modem transmit burst. Log voltages; do not assume the budget.
2. `ip link` shows both GbE interfaces. `nmcli dev` shows the modem after
   PWRKEY/USB mode setup. `/dev/ttyACM*` appears for the RNode.
3. Install Mono and the daemon: `cd relayd && sh build.sh && sudo sh install-linux.sh`.
4. Start it manually first:
   `mono /opt/ussd-relayd/ussd-relayd.exe --home=/var/lib/ussd-relay --relay-policy=everyone --verbose`
5. Confirm `RELAY UP ... transport=tcp` and the `SEED LINE` in the journal.
   The seed fingerprint is what the other machine must compare.
6. Point a Windows app at it with `--relay=<board-ip>:45675`; run
   `diagnostics\call_e2e.ps1` and `bootstrap_e2e.ps1` against that address.
7. Pull the Ethernet cable; confirm the modem bearer comes up and the relay
   re-registers. Restore it and confirm the primary path returns.
8. For TLS, put `relay_tls.pfx` in the state dir, set
   `USSD_RELAY_TLS_PFX_PASSWORD`, pass `--relay-tls`, and use
   `--relay=tls://<dns-name>:45675` in the app (the certificate SAN must match).
9. Only after 1–8 pass: mount in the IP66 enclosure on the mast, bond the
   enclosure to mast ground, and repeat a shorter soak test at 45 °C.

## What this prototype cannot prove

- It is not the custom PCB: no shared PCIe fan-out, no board-level PoE PD, no
  custom RF layout or controlled-impedance routing.
- Two GbE ports via USB are not the same as the planned PCIe second port.
- No regulatory approval comes from buying modules; modular grants still have
  to be checked against the exact antennas used.
- LoRa range claims require two real RNodes in the field, not a loopback.

Use the measurements from this rig to correct `RELAY_BOARD_SPEC.md` before
Path B in `fabrication/README.md` is started.
