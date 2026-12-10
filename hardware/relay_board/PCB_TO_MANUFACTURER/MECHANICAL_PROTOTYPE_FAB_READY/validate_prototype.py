"""Validate the generated prototype package. Fails loudly on any broken file."""
import os
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

OUT = os.path.dirname(os.path.abspath(__file__))
failures = []


def check(condition, message):
    if condition:
        print("PASS", message)
    else:
        failures.append(message)
        print("FAIL", message)


def text(name):
    with open(os.path.join(OUT, name), "r", encoding="utf-8") as f:
        return f.read()


edge = text("prototype_plate-Edge_Cuts.gbr")
silk = text("prototype_plate-F_Silkscreen.gbr")
drill = text("prototype_plate-NPTH.drl")
pcb = text("prototype_plate.kicad_pcb")
bom = text("BOM.csv")
wiring = text("WIRING.md")
readme = text("README.md")
start_here = text("START_HERE.md")

check("%FSLAX46Y46*%" in edge and "%MOMM*%" in edge, "edge Gerber metric 4.6 format")
check("X0Y0D02*" in edge and "X120000000Y130000000D01*" in edge, "edge Gerber has 120 x 130 mm outline")
check(edge.rstrip().endswith("M02*"), "edge Gerber ends with M02")
check("%ADD10C,0.150000*%" in silk, "silkscreen Gerber defines aperture")
check(silk.rstrip().endswith("M02*"), "silkscreen Gerber ends with M02")

check(";TYPE=NPTH" in drill, "drill file declares NPTH")
check("METRIC" in drill, "drill file is metric")
coord_lines = [ln for ln in drill.splitlines() if ln.startswith("X")]
check(len(coord_lines) == 16, "drill has 16 coordinate holes (got %d)" % len(coord_lines))
tool_defs = {}
tool_counts = {}
current_tool = None
for line in drill.splitlines():
    if re.match(r"^T\d+C", line):
        tool_defs[line[:line.index("C")]] = line
    elif re.match(r"^T\d+$", line):
        current_tool = line
    elif line.startswith("X") and current_tool:
        tool_counts[current_tool] = tool_counts.get(current_tool, 0) + 1
check("T1C2.700" in tool_defs.values(), "T01 defined as 2.7 mm")
check("T2C3.200" in tool_defs.values(), "T02 defined as 3.2 mm")
check(tool_counts.get("T1") == 8, "T01 has 8 x 2.7 mm holes")
check(tool_counts.get("T2") == 8, "T02 has 8 x 3.2 mm holes")
check(drill.rstrip().endswith("M30"), "drill file ends with M30")

check(pcb.count("(") == pcb.count(")"), "KiCad PCB parentheses balanced")
check('(gr_rect (start 0 0) (end 120 130)' in pcb, "KiCad PCB outline is 120 x 130 mm")
check(pcb.count('np_thru_hole circle') == 16, "KiCad PCB has 16 NPTH pads")
check(pcb.count('(uuid "') >= 30, "KiCad PCB objects carry UUIDs")

try:
    ET.parse(os.path.join(OUT, "assembly.svg"))
    check(True, "assembly.svg is valid XML")
except ET.ParseError as exc:
    check(False, "assembly.svg is valid XML: %s" % exc)

check(len(bom.splitlines()) >= 12, "BOM.csv has COTS rows")
check("RM520N-GL" in bom and "CM5" in bom, "BOM names CM5 and locked modem")
check("wiring harness" in wiring.lower() and "RP-SMA" in wiring, "WIRING.md covers harness and RF")
check("mechanical carrier plate only" in readme, "README states honest status")
check("prototype_plate_gerbers.zip" in start_here and "Do **not** send" in start_here,
      "START_HERE.md has upload and do-not-send instructions")

with open(os.path.join(OUT, "M3_standoff_10mm.stl"), "rb") as f:
    header = f.read(80)
    count = struct.unpack("<I", f.read(4))[0]
    f.seek(0, os.SEEK_END)
    size = f.tell()
check(count > 0 and size == 84 + 50 * count, "STL size matches %d facets" % count)

with open(os.path.join(OUT, "M3_standoff_10mm.stl"), "rb") as f:
    f.seek(84)
    edges = {}
    for _ in range(count):
        vals = struct.unpack("<12fH", f.read(50))
        pts = [tuple(round(v, 6) for v in vals[3 + i * 3:6 + i * 3]) for i in range(3)]
        for i in range(3):
            edge = tuple(sorted((pts[i], pts[(i + 1) % 3])))
            edges[edge] = edges.get(edge, 0) + 1
check(bool(edges) and all(c == 2 for c in edges.values()), "STL is watertight (all edges shared twice)")

with zipfile.ZipFile(os.path.join(OUT, "prototype_plate_gerbers.zip")) as z:
    names = set(z.namelist())
    required = {
        "prototype_plate-Edge_Cuts.gbr",
        "prototype_plate-F_Silkscreen.gbr",
        "prototype_plate-NPTH.drl",
        "ORDERING.txt",
        "MANIFEST.txt",
    }
    check(required.issubset(names), "Gerber zip contains all required files")
    check(z.testzip() is None, "Gerber zip CRC check")

if failures:
    print("VALIDATE FAIL: %d problem(s)" % len(failures))
    sys.exit(1)
print("VALIDATE PASS: prototype package is internally consistent")
