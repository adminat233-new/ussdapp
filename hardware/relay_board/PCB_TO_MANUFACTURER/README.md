# PCB_TO_MANUFACTURER

Open this folder. The package is organized to make the fab boundary unambiguous.

## What can be sent to a PCB manufacturer today

Use **only**:

```text
MECHANICAL_PROTOTYPE_FAB_READY\prototype_plate_gerbers.zip
```

Equivalent unzipped files are also present:

```text
prototype_plate-Edge_Cuts.gbr
prototype_plate-F_Silkscreen.gbr
prototype_plate-NPTH.drl
prototype_plate.kicad_pcb
```

`MECHANICAL_PROTOTYPE_FAB_READY` is a real 120 x 130 mm, 1.6 mm blank FR4
mechanical carrier. It has no copper routing, no RF, no logic, and no claim to
be the relay logic PCB. It is meant to hold COTS CM5, PoE, modem, Wi-Fi, LoRa,
SIM, and antennas. Read `ORDERING.txt` in that folder and `START_HERE.md` in
`FULL_PROTOTYPE`.

## Full prototype package

`FULL_PROTOTYPE` duplicates the complete prototype package for app-suitable
bring-up:

```text
prototype_plate_gerbers.zip
prototype_plate-Edge_Cuts.gbr
prototype_plate-F_Silkscreen.gbr
prototype_plate-NPTH.drl
prototype_plate.kicad_pcb
assembly.svg
BOM.csv
WIRING.md
START_HERE.md
ORDERING.txt
M3_standoff_10mm.stl
validate_prototype.py
```

`FULL_PROTOTYPE` is for building a working app relay prototype with COTS
modules. It does not contain a custom logic PCB.

## Custom relay logic PCB

`LOGIC_BOARD_CONCEPT_NOT_FAB_READY` contains:

```text
relay_board.kicad_pcb
relay_board.kicad_sch
relay_board.kicad_pro
netlist.csv
FULL_LOGIC_BOARD_ICD.md
fabrication\BOM.csv
fabrication\Placement.csv
fabrication\board_outline.svg
fabrication\board_outline.dxf
fabrication\stackup.md
fabrication\prototype_build.md
fabrication\README.md
```

**Do not send `LOGIC_BOARD_CONCEPT_NOT_FAB_READY` to a fab.** There are no
logic-board Gerbers, no Excellon drill, no XY/pick-and-place, no board STEP, no
DRC-clean signoff, no routed tracks/vias, no real non-CM5 footprints, and no
`TBD`-free pin assignment. See `KNOWN_BLOCKERS.md`.

## Sources

`SOURCES` contains regeneration/validation scripts and copies of `netlist.csv`
and `FULL_LOGIC_BOARD_ICD.md`.

## Validation already run

- `validate_prototype.py` passes for `MECHANICAL_PROTOTYPE_FAB_READY`.
- `validate_full_logic.py` passes for the CM5 pin-map/netlist drift check.
- Logic-board `relay_board.kicad_pcb` currently has **0 tracks, 0 vias**, 16
  concept footprints, no `concept:*` replacement, and no generated Gerbers.

This is not a claim of app testing, regulatory approval, field range, or
physical PCB testing.
