# Printable prototype carrier plate

**This package is printable/fab-able as a mechanical carrier plate only.**
It is NOT the custom relay logic PCB. There is no electrical routing, no RF
layout, no impedance control, and no component assembly for the logic board.

## Files

| File | Use |
|---|---|
| `START_HERE.md` | Plain-language order / print / do-not-send instructions |
| `prototype_plate-Edge_Cuts.gbr` | Board outline Gerber (120 x 130 mm) |
| `prototype_plate-F_Silkscreen.gbr` | Simple placement labels |
| `prototype_plate-NPTH.drl` | Excellon drill: 4x M3 enclosure holes + 12 module mounting holes |
| `prototype_plate_gerbers.zip` | One zip to upload: Gerbers + drill + ordering note |
| `prototype_plate.kicad_pcb` | KiCad source for the plate |
| `assembly.svg` | Visual placement guide |
| `BOM.csv` | COTS parts to buy |
| `WIRING.md` | Wiring harness and bring-up checks |
| `M3_standoff_10mm.stl` | 3D-printable M3 standoff (print 4+) |
| `validate_prototype.py` | Syntax / drill-count check |

## How to use

1. Upload `prototype_plate_gerbers.zip` to any PCB fab. Choose **2 layers**,
   1.6 mm FR4, 120 x 130 mm profile, non-plated drill, white silkscreen.
   Copper finish is irrelevant because there is no circuitry; HASL is fine.
2. Print at least four `M3_standoff_10mm.stl` spacers in PETG/ABS if you need
   extra height between the plate and the enclosure floor.
3. Buy the COTS parts in `BOM.csv`.
4. Mount modules per `assembly.svg`; wire per `WIRING.md`.
5. Install `relayd/` on the CM5 and run smoke tests before mast mounting.

## Fab note

The Gerber files are metric, 4.6 format, leading zeros omitted. The Excellon
file is metric, 3.3 format, and every hole is **NPTH**. There are no copper
pads, no tracks, no vias and no impedance requirements on this plate.

## Future custom logic PCB

The real logic board remains in `..\relay_board.kicad_pcb` as a concept.
It needs real footprints, pin assignment, routing, DRC, and proper Gerber/drill
export before it can be fabricated. Do not send it to a fab.
