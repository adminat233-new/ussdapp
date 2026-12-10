# START HERE — what to send, what to print, what NOT to send

## 1. What you can send to a PCB factory today

Upload this one file:

**`prototype_plate_gerbers.zip`**

It is a real, checked package for a **blank mechanical carrier plate**:

- Board size: **120 × 130 mm**
- Thickness: **1.6 mm FR4**
- Layers: **2** (no circuitry)
- Holes: **16 non-plated mounting holes**
- Silkscreen: placement outlines
- Copper: none needed; HASL finish is fine

When the factory asks for file type, choose **Gerber / Excellon / ZIP**.
Do not choose "KiCad project" and do not upload the concept logic board.

## 2. What you can 3D print today

Print this file:

**`M3_standoff_10mm.stl`**

Print at least **4 copies** in PETG or ABS (0.2 mm layers, no supports needed).
They are spacers to lift the carrier plate off the enclosure floor.

## 3. What to buy

Open **`BOM.csv`**. The important locked parts are:

- Raspberry Pi **CM5** + carrier board
- Quectel **RM520N-GL** M.2 B-key modem
- **RNode-compatible SX1262 USB** LoRa device
- **802.3bt Type 3** PoE splitter plus a **60 W injector**
- Wi-Fi 6 adapter with external RP-SMA antennas
- IP66 aluminium enclosure, glands, antennas, M3 screws

Buy the exact modem and PoE class. Do not substitute a regional modem.

## 4. How to assemble

1. Look at **`assembly.svg`** — it shows where each module goes.
2. Screw the carrier plate to the standoffs/enclosure using the 16 holes.
3. Fit the modules roughly inside the outlined boxes.
4. Wire it exactly as described in **`WIRING.md`**.
5. Attach all antennas **before** powering the modem.
6. Power it on the bench first, not on the mast.
7. Install the relay daemon from `ussdApp\relayd\` on the CM5.
8. Confirm you see `RELAY UP` and `SEED LINE` in the log.

## 5. What NOT to send to a factory

Do **not** send any of these yet:

- `..\relay_board.kicad_pcb`
- `..\relay_board.kicad_sch`
- `..\fabrication\BOM.csv`
- `..\fabrication\board_outline.dxf`

Those describe the future custom logic board. It still needs real footprints,
pin assignments, routing, DRC and proper Gerber export. It is a design intent,
not something a factory can build from.

## 6. Check before uploading

Run:

```
python validate_prototype.py
```

Expected last line:

```
VALIDATE PASS: prototype package is internally consistent
```
