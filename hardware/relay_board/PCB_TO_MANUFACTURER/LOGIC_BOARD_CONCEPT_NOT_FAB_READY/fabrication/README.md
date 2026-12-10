# Fabrication handoff — READ THIS FIRST

**Status: NOT FAB-READY. Do not send these files to a PCB fab.**

The KiCad project in `..` is an architecture concept: every footprint is a
placeholder (`concept:CONCEPT_*`), there are no routed tracks or vias, no DRC,
no 3D models, no Gerbers and no drill files. CM5 pin numbers are
datasheet-backed (`CM5_DS_R3` in `netlist.csv` and `FULL_LOGIC_BOARD_ICD.md`),
but non-CM5 pins are still `TBD`, footprints are not selected, and no fab can
build a working board from it. Anything that claims otherwise would be a lie.

This folder exists so the handoff is concrete about *what is missing* and so
you can start the prototype path while the PCB is finished.

**What you can send today:** `..\prototype\prototype_plate_gerbers.zip`.
That is a real 120 x 130 mm mechanical carrier plate with Gerbers and an NPTH
drill file. It holds COTS modules; it is NOT the routed logic board.

## What is in this folder

| File | What it is | Fab can use it? |
|---|---|---|
| `BOM.csv` | Function-level BOM with LOCKED vs INDICATIVE status | No — indicative MPNs, no distributor part numbers |
| `Placement.csv` | Concept XY placement from `generate_kicad.py` | No — placeholder packages |
| `board_outline.svg` / `.dxf` | 120 × 130 mm outline, 4 × M3 holes, layout preview | DXF only as a mechanical reference |
| `stackup.md` | Four-layer stackup and impedance targets | Only as a fab brief, not a specification signed by a fab |
| `prototype_build.md` | COTS prototype you can build and test now | Not a PCB |

Regenerate the CSV/SVG/DXF with `python generate_fab_package.py` from the
parent folder. Do not hand-edit generated files.

## Path A — build a prototype now (recommended)

Use the complete package in `..\prototype\` (Gerber zip, NPTH drill, KiCad
plate, assembly SVG, `BOM.csv`, `WIRING.md`, and `M3_standoff_10mm.stl`), with
`prototype_build.md` as the bring-up sequence. It uses off-the-shelf modules,
needs no custom logic PCB, and lets you verify the relay daemon, modem failover,
radio and antenna placement *before* committing to fab. Findings from that rig
should drive the PCB revision.

## Path B — finish the PCB for fab

All of these are still required:

1. Use the current CM5 datasheet (`RP-008180-DS` release 3) and
   `FULL_LOGIC_BOARD_ICD.md` for the real CM5 pinout, PCIe Gen2 x1, USB
   versions, integrated GbE facts, and reset/status controls. Verify the
   integrated-PHY vs external-PHY choice before layout.
2. Replace every `concept:CONCEPT_*` footprint with real library parts (CM5,
   M.2 E-key/B-key, RJ45 with magnetics, SIM, SX1262, STM32G0, connectors).
3. Assign real pins to all nets; no `TBD` may remain. CM5 pins are already
   listed; complete all non-CM5 pins first. Route power first, then RGMII if
   used (length-matched, 100 Ω diff), PCIe (50 Ω), USB, then RF with keepouts.
4. Run DRC and fix every error; fill zones; add controlled-impedance notes.
5. Export with KiCad 8 (check `kicad-cli --help` on your machine):

   ```
   kicad-cli pcb drc --output fab/drc.rpt relay_board.kicad_pcb
   kicad-cli pcb export gerbers --output fab/ \
     --layers F.Cu,In1.Cu,In2.Cu,B.Cu,F.Mask,B.Mask,F.SilkS,B.SilkS,F.Paste,B.Paste,Edge.Cuts \
     relay_board.kicad_pcb
   kicad-cli pcb export drill --output fab/ relay_board.kicad_pcb
   ```

6. Add a real assembly BOM, XY/pick-and-place, 3D step, and a signed fab note.
7. Pre-scan for FCC Part 15B / EN 55032 Class B; keep modular radio grants.
   A "global" BOM is not a global certificate.

Only after steps 1–7 pass should a Gerber zip be sent anywhere.
