"""Generate the manufacturing handoff package from the concept board data.

Honest status: this package is a HANDOFF, not a Gerber set. The KiCad project
has placeholder footprints and no routing, so no fab can build from it yet.
Run generate_kicad.py first, then this script.
"""
import os

import generate_kicad as g

OUT = os.path.join(g.OUT, "fabrication")
os.makedirs(OUT, exist_ok=True)

# ref, function, MPN / part family, package, status, note
BOM = [
    ("U1", "Raspberry Pi CM5 8GB/64GB eMMC", "CM5-8-64", "CM5 module", "LOCKED", "Confirm datasheet interfaces before order"),
    ("U2", "PCIe 2.0 x1 2-port fan-out", "ASM1182e", "QFN", "INDICATIVE", "Shared by Wi-Fi + second GbE"),
    ("U3", "Wi-Fi 6 module", "Intel AX210 M.2 2230 E-key", "M.2 2230", "LOCKED", "Use modular grant antenna list"),
    ("U4", "GbE PHY (RGMII)", "RTL8211F", "QFP", "INDICATIVE", "Eth0, PoE input jack"),
    ("U5", "GbE controller (PCIe)", "RTL8111H", "QFN", "INDICATIVE", "Eth1, Intel i210-AT alternate"),
    ("U6", "USB 2.0 hub", "FE1.1S / VL812", "QFN", "INDICATIVE", "Per-port power switching required"),
    ("U7", "Global 5G/LTE modem + GNSS", "Quectel RM520N-GL", "M.2 3052 B-key", "LOCKED", "One worldwide part; dual SIM"),
    ("U8", "LoRa MCU (RNode USB CDC)", "STM32G0B1", "QFN", "INDICATIVE", "Must enumerate at 115200 baud"),
    ("U9", "LoRa transceiver", "Semtech SX1262", "QFN", "INDICATIVE", "Region plan gated in firmware"),
    ("U10", "PoE PD 802.3bt Type 3", "TPS23756 class / equivalent", "QFN/HTSSOP", "LOCKED", "51 W PD; 60 W injector required"),
    ("U11", "12V -> 5V 5A buck", "low-EMI synchronous", "QFN", "INDICATIVE", "Fuse each branch"),
    ("U12", "5V -> 3.3V 3A buck", "low-EMI synchronous", "QFN", "INDICATIVE", "Separate analog/RF filtering"),
    ("J1/J2", "RJ45 + magnetics", "PoE-rated integrated magnetics", "RJ45", "INDICATIVE", "J1 PoE in, J2 secondary"),
    ("J3/J4/J5", "RP-SMA bulkhead", "50 ohm, surge arrestor", "Bulkhead", "INDICATIVE", "Wi-Fi x2, LoRa x1"),
    ("J6", "M.2 sockets", "E-key 2230 + B-key 3052", "M.2", "LOCKED", "Keyed correctly"),
    ("J7", "Dual SIM holder", "micro-SIM 1.8/3V", "SMD", "LOCKED", "ESD diodes mandatory"),
    ("J8", "USB-C maintenance", "USB 2.0 receptacle", "SMD", "INDICATIVE", "ESD + 5V polyfuse"),
    ("D1", "Protection array", "TVS/ESD/GDT/fuse/ideal-diode", "various", "INDICATIVE", "Every external conductor"),
    ("Y1", "RTC + coin cell", "PCF8523", "SOIC", "INDICATIVE", "Relay clock in field"),
]


def write_bom():
    rows = ["Ref,Function,MPN_or_family,Package,Status,Notes"]
    for r in BOM:
        rows.append(",".join('"%s"' % c.replace('"', '""') for c in r))
    with open(os.path.join(OUT, "BOM.csv"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(rows) + "\n")


def write_placement():
    rows = ["Ref,Value,X_mm,Y_mm,Layer,Footprint_placeholder,Nets"]
    for ref, value, x, y, w, h, pads in g.FOOTPRINTS:
        nets = " ".join(net for net in next(b[4] for b in g.BLOCKS if b[0] == ref) if net and net != "~")
        rows.append('"%s","%s",%s,%s,F.Cu,"concept:%s (%dx%dmm, %d pads)","%s"' % (
            ref, value, x, y, "CONCEPT_%02d" % pads, w, h, pads, nets))
    with open(os.path.join(OUT, "Placement.csv"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(rows) + "\n")


def write_svg():
    W, H = 120.0, 130.0
    m = 12.0
    s = 4.0
    lines = [
        '<svg xmlns="http://www.w3.org/2000/svg" width="%gmm" height="%gmm" viewBox="0 0 %g %g">' % (
            W + 2 * m, H + 2 * m, W + 2 * m, H + 2 * m),
        '<rect width="100%%" height="100%%" fill="#ffffff"/>',
        '<g transform="translate(%g %g) scale(%g)">' % (m, m, s),
    ]
    for ref, value, x, y, w, h, pads in g.FOOTPRINTS:
        fill = "#dceaf7" if ref.startswith("U") else "#f7e7cd"
        lines.append('<rect x="%.2f" y="%.2f" width="%.2f" height="%.2f" fill="%s" stroke="#355" stroke-width="0.08"/>' % (
            x - w / 2.0, y - h / 2.0, w, h, fill))
        lines.append('<text x="%.2f" y="%.2f" font-size="0.9" fill="#123">%s</text>' % (x - w / 2.0 + 0.4, y - h / 2.0 + 1.3, ref))
    lines.append('<rect x="0" y="0" width="120" height="130" fill="none" stroke="#000" stroke-width="0.3"/>')
    for mx, my in [(8, 8), (116, 8), (8, 126), (116, 126)]:
        lines.append('<circle cx="%g" cy="%g" r="1.6" fill="#fff" stroke="#000" stroke-width="0.2"/>' % (mx, my))
    lines.append('<text x="60" y="126" text-anchor="middle" font-size="1.5" fill="#a00">CONCEPT - NOT FAB READY</text>')
    lines.append("</g></svg>")
    with open(os.path.join(OUT, "board_outline.svg"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def write_dxf():
    e = []
    def ent(kind, layer, vals):
        e.append("0"); e.append(kind); e.append("8"); e.append(layer)
        for code, value in vals:
            e.append(str(code)); e.append(str(value))

    corners = [(0, 0), (120, 0), (120, 130), (0, 130)]
    for i in range(4):
        x1, y1 = corners[i]; x2, y2 = corners[(i + 1) % 4]
        ent("LINE", "EDGE.CUTS", [(10, "%.3f" % x1), (20, "%.3f" % y1), (30, 0),
                                  (11, "%.3f" % x2), (21, "%.3f" % y2), (31, 0)])
    for mx, my in [(8, 8), (116, 8), (8, 126), (116, 126)]:
        ent("CIRCLE", "EDGE.CUTS", [(10, "%.3f" % mx), (20, "%.3f" % my), (30, 0), (40, 1.6)])
    for ref, value, x, y, w, h, pads in g.FOOTPRINTS:
        ent("TEXT", "F.SILK", [(10, "%.3f" % (x - w / 2.0)), (20, "%.3f" % (y - h / 2.0)),
                               (30, 0), (40, 1.0), (1, ref)])
    ent("TEXT", "F.SILK", [(10, 60), (20, 126), (30, 0), (40, 1.5),
                           (1, "RELAY LOGIC BOARD - CONCEPT - NOT FAB READY")])
    head = ["0", "SECTION", "2", "HEADER", "9", "$ACADVER", "1", "AC1009", "0", "ENDSEC",
            "0", "SECTION", "2", "ENTITIES"]
    tail = ["0", "ENDSEC", "0", "EOF"]
    with open(os.path.join(OUT, "board_outline.dxf"), "w", encoding="ascii", newline="\n") as f:
        f.write("\n".join(head + e + tail) + "\n")


if __name__ == "__main__":
    write_bom()
    write_placement()
    write_svg()
    write_dxf()
    print("generated fabrication handoff:", ", ".join(sorted(os.listdir(OUT))))
