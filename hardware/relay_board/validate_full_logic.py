"""Validate the datasheet-backed CM5 rows in the concept netlist and ICD.

This does NOT run KiCad DRC, check footprints, verify routing, or make the
logic board fab-ready. It only catches drift between generate_kicad.py,
netlist.csv, and FULL_LOGIC_BOARD_ICD.md.
"""
import csv
import os
import sys

import generate_kicad as g

OUT = os.path.dirname(os.path.abspath(__file__))
ICD = os.path.join(OUT, "FULL_LOGIC_BOARD_ICD.md")
NETLIST = os.path.join(OUT, "netlist.csv")


def main():
    real = [p for p in g.CM5_PINS if isinstance(p[0], int)]
    pins = [p[0] for p in real]
    if len(pins) != len(set(pins)):
        print("FAIL: duplicate CM5 pin number in generate_kicad.CM5_PINS")
        return 1

    if not os.path.exists(ICD):
        print("FAIL: missing FULL_LOGIC_BOARD_ICD.md")
        return 1
    with open(ICD, "r", encoding="utf-8") as f:
        icd = f.read()
    if "NOT FAB-READY" not in icd:
        print("FAIL: ICD must say NOT FAB-READY")
        return 1

    rows = []
    with open(NETLIST, "r", encoding="utf-8", newline="") as f:
        for row in csv.DictReader(f):
            if row.get("Reference") == "U4" and row.get("Source") == "CM5_DS_R3":
                rows.append(row)

    by_pin = {}
    for row in rows:
        try:
            pin = int(row.get("Pin", ""))
        except ValueError:
            print("FAIL: non-numeric CM5 pin in netlist: %r" % row.get("Pin"))
            return 1
        if pin in by_pin:
            print("FAIL: duplicate CM5 pin in netlist: %d" % pin)
            return 1
        by_pin[pin] = row

    missing_netlist = [p for p in pins if p not in by_pin]
    if missing_netlist:
        print("FAIL: CM5 pins missing from netlist.csv: %s" % missing_netlist)
        return 1

    missing_icd = [p for p in pins if ("| %d |" % p) not in icd]
    if missing_icd:
        print("FAIL: CM5 pins missing from FULL_LOGIC_BOARD_ICD.md: %s" % missing_icd)
        return 1

    print("PASS: %d datasheet-backed CM5 pins present once in netlist.csv and ICD; no duplicate pin numbers." % len(pins))
    print("This is interface drift validation only, not ERC/DRC or fab readiness.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
