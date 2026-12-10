"""Generate a printable mechanical prototype carrier plate for the relay.

This is NOT the custom logic PCB. It is a simple 2-layer blank carrier plate
with mounting holes for COTS modules inside an IP66 enclosure. It has no
electrical routing and no RF layout. A PCB fab can make it as a plain board.
"""
import math
import os
import struct
import uuid
import zipfile

OUT = os.path.dirname(os.path.abspath(__file__))
BOARD_W = 120.0
BOARD_H = 130.0
M3 = [(8.0, 8.0), (112.0, 8.0), (8.0, 122.0), (112.0, 122.0)]

# COTS mounting grid: (x,y,diameter_mm,label)
HOLES = [
    # CM5 / CM5IO-style carrier corners (example 85x56 module footprint area)
    (20.0, 20.0, 2.7, "CM5_1"), (78.0, 20.0, 2.7, "CM5_2"),
    (20.0, 76.0, 2.7, "CM5_3"), (78.0, 76.0, 2.7, "CM5_4"),
    # M.2 2230 Wi-Fi (approx. mounting)
    (95.0, 35.0, 2.7, "M2E_1"), (95.0, 58.0, 2.7, "M2E_2"),
    # M.2 3052 modem (approx. mounting)
    (95.0, 78.0, 2.7, "M2B_1"), (95.0, 110.0, 2.7, "M2B_2"),
    # PoE splitter / DC-DC board (generic 4-hole 50x30)
    (25.0, 92.0, 3.2, "PWR_1"), (75.0, 92.0, 3.2, "PWR_2"),
    (25.0, 117.0, 3.2, "PWR_3"), (75.0, 117.0, 3.2, "PWR_4"),
]
ALL_DRILLS = [("M3_ENC", x, y, 3.2) for x, y in M3] + [(l, x, y, d) for x, y, d, l in HOLES]


def u():
    return str(uuid.uuid4())


def gerber_header(name):
    return [
        "%TF.GenerationSoftware,OpenCode,relay_prototype,1.0*%",
        "%TF.FileFunction,Profile,NP*%" if name == "Edge.Cuts" else "%TF.FileFunction,Legend,Top*%",
        "%FSLAX46Y46*%",
        "%MOMM*%",
        "G04 Prototype carrier plate - mechanical only, no electrical routing*",
    ]


def write_edge_cuts():
    # Simple rectangular outline in Gerber X2-like RS-274X
    lines = [
        "%TF.GenerationSoftware,OpenCode,relay_prototype,1.0*%",
        "%TF.FileFunction,Profile,NP*%",
        "%FSLAX46Y46*%",
        "%MOMM*%",
        "%ADD10C,0.100000*%",
        "G01*",
        "D10*",
        "X0Y0D02*",
        "X120000000Y0D01*",
        "X120000000Y130000000D01*",
        "X0Y130000000D01*",
        "X0Y0D01*",
        "M02*",
    ]
    with open(os.path.join(OUT, "prototype_plate-Edge_Cuts.gbr"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def write_silkscreen():
    # Minimal text/marks as simple draws; kept tiny to avoid Gerber complexity.
    lines = [
        "%TF.GenerationSoftware,OpenCode,relay_prototype,1.0*%",
        "%TF.FileFunction,Legend,Top*%",
        "%FSLAX46Y46*%",
        "%MOMM*%",
        "%ADD10C,0.150000*%",
        "G01*",
        "D10*",
        # border inset
        "X2000000Y2000000D02*", "X118000000Y2000000D01*",
        "X118000000Y128000000D01*", "X2000000Y128000000D01*", "X2000000Y2000000D01*",
        # module labels as simple boxes
    ]
    boxes = [
        (18, 18, 62, 60, "CM5"),
        (90, 30, 18, 30, "WIFI"),
        (90, 74, 20, 38, "5G"),
        (20, 89, 60, 31, "PWR"),
    ]
    for x, y, w, h, _ in boxes:
        x1, y1, x2, y2 = x*1e6, y*1e6, (x+w)*1e6, (y+h)*1e6
        lines += [
            "X%dY%dD02*" % (x1, y1), "X%dY%dD01*" % (x2, y1),
            "X%dY%dD01*" % (x2, y2), "X%dY%dD01*" % (x1, y2), "X%dY%dD01*" % (x1, y1),
        ]
    lines.append("M02*")
    with open(os.path.join(OUT, "prototype_plate-F_Silkscreen.gbr"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def write_drill():
    # Excellon drill file. All holes are mechanical/non-plated: there is no
    # copper circuitry on this plate, so a plated barrel would add no value.
    tools = {}
    tool_num = 1
    # Ascending diameter keeps T01 = 2.7 mm modules, T02 = 3.2 mm M3 corners,
    # matching ORDERING.txt.
    for d in sorted(set(item[3] for item in ALL_DRILLS)):
        tools["%.3f" % d] = tool_num
        tool_num += 1
    lines = [
        "M48",
        "; Prototype carrier plate - mounting holes only",
        ";FILE_FORMAT=3:3",
        ";TYPE=NPTH",
        "METRIC",
        "FMAT,2",
    ]
    for diam, t in sorted(tools.items(), key=lambda kv: kv[1]):
        lines.append("T%dC%s" % (t, diam))
    lines.append("%")
    lines.append("G90")
    lines.append("G05")
    for diam, t in sorted(tools.items(), key=lambda kv: kv[1]):
        lines.append("T%d" % t)
        for _, x, y, d in ALL_DRILLS:
            if "%.3f" % d == diam:
                lines.append("X%.3fY%.3f" % (x, y))
    lines.append("M30")
    with open(os.path.join(OUT, "prototype_plate-NPTH.drl"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def write_kicad_pcb():
    lines = [
        "(kicad_pcb",
        "  (version 20240108)",
        '  (generator "pcbnew")',
        '  (generator_version "8.0")',
        "  (general (thickness 1.6) (legacy_teardrops no))",
        '  (paper "A4")',
        "  (layers",
        '    (0 "F.Cu" signal) (31 "B.Cu" signal)',
        '    (36 "B.SilkS" user "B.Silkscreen") (37 "F.SilkS" user "F.Silkscreen")',
        '    (38 "B.Mask" user) (39 "F.Mask" user)',
        '    (44 "Edge.Cuts" user) (46 "B.CrtYd" user) (47 "F.CrtYd" user)',
        '    (48 "B.Fab" user) (49 "F.Fab" user)',
        "  )",
        "  (setup (pad_to_mask_clearance 0))",
        "  (net 0 \"\")",
    ]
    for i, (x, y) in enumerate(M3, start=1):
        lines.append('  (footprint "MountingHole:MountingHole_3.2mm_M3" (layer "F.Cu") (uuid "%s")' % u())
        lines.append("    (at %.2f %.2f)" % (x, y))
        lines.append('    (property "Reference" "H%d" (at 0 -3 0) (layer "F.SilkS") (uuid "%s") (effects (font (size 1 1))))' % (i, u()))
        lines.append('    (property "Value" "M3" (at 0 3 0) (layer "F.Fab") (uuid "%s") (effects (font (size 1 1))))' % u())
        lines.append('    (pad "" np_thru_hole circle (at 0 0) (size 3.2 3.2) (drill 3.2) (layers "*.Cu" "*.Mask") (uuid "%s"))' % u())
        lines.append("  )")
    for i, (x, y, d, label) in enumerate(HOLES, start=1):
        lines.append('  (footprint "MountingHole:MountingHole_%.1fmm" (layer "F.Cu") (uuid "%s")' % (d, u()))
        lines.append("    (at %.2f %.2f)" % (x, y))
        lines.append('    (property "Reference" "MH%d" (at 0 -2.5 0) (layer "F.SilkS") (uuid "%s") (effects (font (size 0.8 0.8))))' % (i, u()))
        lines.append('    (property "Value" "%s" (at 0 2.5 0) (layer "F.Fab") (uuid "%s") (effects (font (size 0.8 0.8))))' % (label, u()))
        lines.append('    (pad "" np_thru_hole circle (at 0 0) (size %.2f %.2f) (drill %.2f) (layers "*.Cu" "*.Mask") (uuid "%s"))' % (d, d, d, u()))
        lines.append("  )")
    lines.append('  (gr_rect (start 0 0) (end 120 130) (stroke (width 0.1) (type solid)) (fill none) (layer "Edge.Cuts") (uuid "%s"))' % u())
    lines.append('  (gr_text "PROTOTYPE CARRIER PLATE - NO ELECTRICAL ROUTING" (at 60 126 0) (layer "F.SilkS") (uuid "%s") (effects (font (size 1.2 1.2)) (justify center)))' % u())
    for x, y, w, h, name in [(18,18,62,60,"CM5"),(90,30,18,30,"WIFI M2E"),(90,74,20,38,"RM520N M2B"),(20,89,60,31,"POE/DC POWER")]:
        lines.append('  (gr_rect (start %.2f %.2f) (end %.2f %.2f) (stroke (width 0.15) (type solid)) (fill none) (layer "F.SilkS") (uuid "%s"))' % (x, y, x+w, y+h, u()))
        lines.append('  (gr_text "%s" (at %.2f %.2f 0) (layer "F.SilkS") (uuid "%s") (effects (font (size 1 1))))' % (name, x+2, y+3, u()))
    lines.append(")")
    with open(os.path.join(OUT, "prototype_plate.kicad_pcb"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def write_svg():
    W, H = BOARD_W, BOARD_H
    m = 10
    s = 4
    parts = [
        '<svg xmlns="http://www.w3.org/2000/svg" width="%gmm" height="%gmm" viewBox="0 0 %g %g">' % (W+2*m, H+2*m, W+2*m, H+2*m),
        '<rect width="100%" height="100%" fill="#fff"/>',
        '<g transform="translate(%g %g) scale(%g)">' % (m, m, s),
        '<rect x="0" y="0" width="120" height="130" fill="#f4f4f4" stroke="#000" stroke-width="0.3"/>',
    ]
    for x, y, w, h, name in [(18,18,62,60,"CM5/IO"),(90,30,18,30,"Wi-Fi M.2E"),(90,74,20,38,"RM520N M.2B"),(20,89,60,31,"PoE/DC"),(18,82,62,5,"USB hub/RNode area")]:
        parts.append('<rect x="%g" y="%g" width="%g" height="%g" fill="#dceaf7" stroke="#456" stroke-width="0.2"/>' % (x, y, w, h))
        parts.append('<text x="%g" y="%g" font-size="1.8" fill="#123">%s</text>' % (x+1, y+3.2, name))
    for x, y in M3:
        parts.append('<circle cx="%g" cy="%g" r="1.6" fill="#fff" stroke="#000" stroke-width="0.2"/>' % (x, y))
        parts.append('<text x="%g" y="%g" font-size="1.2" fill="#000">M3</text>' % (x-1.5, y-2.2))
    for x, y, d, label in HOLES:
        parts.append('<circle cx="%g" cy="%g" r="%g" fill="#fff" stroke="#c00" stroke-width="0.15"/>' % (x, y, d/2))
    parts.append('<text x="60" y="126" text-anchor="middle" font-size="1.8" fill="#a00">MECHANICAL PROTOTYPE - NOT LOGIC PCB</text>')
    parts.append('</g></svg>')
    with open(os.path.join(OUT, "assembly.svg"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(parts) + "\n")


def write_bom():
    rows = [
        "Qty,Item,Example_part,Notes",
        "1,Raspberry Pi CM5 8GB/64GB,CM5 kit,Compute module; verify CM5IO/carrier compatibility",
        "1,CM5 IO/carrier board,Official CM5IO or compatible,Must expose USB/PCIe/Ethernet as needed",
        "1,Global 5G modem,Quectel RM520N-GL M.2 3052,LOCKED global modem; use M.2 B-key USB adapter/breakout for prototype",
        "2,Nano/micro SIM,Carrier SIMs,Different carriers for failover test",
        "1,Wi-Fi 6 module or adapter,Intel AX210 M.2 2230 or USB Wi-Fi 6,External RP-SMA antennas",
        "1,LoRa RNode USB device,SX1262 RNode-compatible,Must enumerate as USB CDC at 115200",
        "1,PoE splitter / PD,802.3bt Type 3 to 12V/5V,60W injector upstream; confirm modem burst current",
        "1,Dual GbE path,Onboard GbE + USB3 GbE adapter,Prototype only; custom PCB will use PCIe GbE",
        "1,IP66 enclosure,Die-cast aluminium box,External RP-SMA bulkheads and cable glands",
        "5,RP-SMA bulkhead pigtails,50 ohm,Cell main/div/GNSS, Wi-Fi, LoRa as applicable",
        "1,Mast mount kit,Stainless bracket,Ground/bond enclosure",
        "1,Hardware kit,M2.5/M3 standoffs screws,Use nylon washers where isolation needed",
        "1,Wiring kit,18-24AWG silicone wire ferrules,Power wires short and fused",
    ]
    with open(os.path.join(OUT, "BOM.csv"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(rows) + "\n")


def write_wiring():
    text = """# Prototype wiring harness (COTS, no custom logic PCB)

This harness is for the mechanical/COTS prototype. It uses purchased modules and
cables. Do not confuse it with the future routed logic PCB.

## Power
- 802.3bt Type 3 injector (60 W) -> PoE splitter -> 12 V rail.
- 12 V rail -> buck to 5 V (>=5 A) for CM5/carrier and USB peripherals.
- Fuse every branch: 12 V input, 5 V rail, modem 5 V/3.8 V as required by adapter.
- Common ground at one star point near power entry; bond enclosure to mast ground.

## Data
- CM5/carrier Ethernet -> PoE splitter data side / LAN as designed.
- CM5 USB3 -> USB hub (powered) if needed.
- USB hub -> RM520N-GL M.2 USB adapter (or modem breakout USB).
- USB hub -> RNode LoRa USB device.
- USB hub -> USB3 GbE adapter (prototype second Ethernet).

## RF / antennas (all outside enclosure)
- RM520N main -> RP-SMA bulkhead -> cellular antenna.
- RM520N div -> RP-SMA bulkhead -> cellular diversity antenna.
- RM520N GNSS -> GNSS antenna (if used).
- Wi-Fi -> 2x RP-SMA bulkheads -> Wi-Fi antennas.
- RNode -> RP-SMA bulkhead -> LoRa antenna (region-appropriate).

## Checks before power-on
1. No short between 12 V and GND; verify polarity.
2. PoE splitter rated for 802.3bt Type 3 and observed modem burst.
3. SIMs seated; antennas attached before modem transmit.
4. RNode appears as /dev/ttyACM* at 115200.
5. `ussd-relayd` starts and prints `RELAY UP` and `SEED LINE`.

## What this does NOT prove
- No custom PCIe fan-out, no board-level PD controller, no controlled-impedance RF.
- No regulatory approval; module grants must match antennas and enclosure.
- USB GbE is not the planned PCIe second Ethernet.
"""
    with open(os.path.join(OUT, "WIRING.md"), "w", encoding="ascii", newline="\n") as f:
        f.write(text)


def write_readme():
    text = """# Printable prototype carrier plate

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

The real logic board remains in `..\\relay_board.kicad_pcb` as a concept.
It needs real footprints, pin assignment, routing, DRC, and proper Gerber/drill
export before it can be fabricated. Do not send it to a fab.
"""
    with open(os.path.join(OUT, "README.md"), "w", encoding="ascii", newline="\n") as f:
        f.write(text)


def write_ordering():
    text = """ORDERING NOTE - mechanical carrier plate only

Board: 120 x 130 mm, 1.6 mm FR4, 2 layers.
Profile: use prototype_plate-Edge_Cuts.gbr as Edge.Cuts / outline.
Silkscreen: prototype_plate-F_Silkscreen.gbr (white preferred).
Drill: prototype_plate-NPTH.drl, 16 holes total, all NON-PLATED.
  T01: 8 x 2.7 mm (CM5 + M.2 module mounting)
  T02: 8 x 3.2 mm (4 M3 enclosure corners + 4 power-module M3)
Copper: no tracking and no pads. Do not add a ground pour.
Impedance: none. This plate carries COTS modules, not RF traces.

Do NOT substitute the concept relay_board.kicad_pcb for this plate.
"""
    with open(os.path.join(OUT, "ORDERING.txt"), "w", encoding="ascii", newline="\n") as f:
        f.write(text)


def write_standoff_stl():
    # Simple watertight M3 standoff: hollow cylinder, 10 mm tall.
    segments = 24
    ro, ri, height = 3.6, 1.65, 10.0
    rings = {}
    for z in (0.0, height):
        for key, radius in (("o", ro), ("i", ri)):
            rings[(z, key)] = [
                (radius * math.cos(2 * math.pi * i / segments),
                 radius * math.sin(2 * math.pi * i / segments), z)
                for i in range(segments)
            ]
    bo, bi = rings[(0.0, "o")], rings[(0.0, "i")]
    to, ti = rings[(height, "o")], rings[(height, "i")]
    tris = []
    for i in range(segments):
        j = (i + 1) % segments
        tris.extend([
            (bo[i], bo[j], to[j]), (bo[i], to[j], to[i]),      # outer wall
            (bi[i], ti[j], bi[j]), (bi[i], ti[i], ti[j]),      # inner wall
            (ti[i], to[i], to[j]), (ti[i], to[j], ti[j]),      # top annulus
            (bi[i], bo[j], bo[i]), (bi[i], bi[j], bo[j]),      # bottom annulus
        ])

    def normal(a, b, c):
        ux, uy, uz = b[0] - a[0], b[1] - a[1], b[2] - a[2]
        vx, vy, vz = c[0] - a[0], c[1] - a[1], c[2] - a[2]
        nx, ny, nz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
        length = math.sqrt(nx * nx + ny * ny + nz * nz) or 1.0
        return (nx / length, ny / length, nz / length)

    with open(os.path.join(OUT, "M3_standoff_10mm.stl"), "wb") as f:
        f.write(b"USSD relay M3 standoff 10mm".ljust(80, b"\0"))
        f.write(struct.pack("<I", len(tris)))
        for a, b, c in tris:
            f.write(struct.pack("<12fH", *(normal(a, b, c) + a + b + c), 0))


def write_gerber_zip():
    write_ordering()
    members = [
        "prototype_plate-Edge_Cuts.gbr",
        "prototype_plate-F_Silkscreen.gbr",
        "prototype_plate-NPTH.drl",
        "ORDERING.txt",
    ]
    path = os.path.join(OUT, "prototype_plate_gerbers.zip")
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name in members:
            z.write(os.path.join(OUT, name), arcname=name)
        z.writestr("MANIFEST.txt",
                   "USSD relay COTS prototype carrier plate - REV A\n"
                   "Not the custom logic PCB. Mechanical only.\n"
                   + "\n".join(members) + "\n")


if __name__ == "__main__":
    write_edge_cuts()
    write_silkscreen()
    write_drill()
    write_kicad_pcb()
    write_svg()
    write_bom()
    write_wiring()
    write_readme()
    write_standoff_stl()
    write_gerber_zip()
    print("generated prototype:", ", ".join(sorted(os.listdir(OUT))))
    print("drill holes:", len(ALL_DRILLS), "(8 x 2.7 mm + 8 x 3.2 mm)")
