# Proposed board stackup (fab brief, not sign-off)

- Board: 120 × 130 mm, 4 layers, nominal finished thickness 1.6 mm.
- Copper: 35 µm (1 oz) on all four layers; 2 oz only if the power reviewer
  asks for it after the modem burst measurement.

| Order | Layer | Function |
|---|---|---|
| 1 | F.Cu | Components, short power fanout, RF keepouts |
| 2 | In1.Cu | Solid GND plane (existing zone in the concept PCB) |
| 3 | In2.Cu | Power planes / low-speed signals |
| 4 | B.Cu | Signals, remaining ground fill |

Targets to confirm with the chosen fab:

- 50 Ω single-ended for PCIe and RF feed transitions; 90–100 Ω differential
  for USB 2.0 and RGMII pairs.
- RGMII intra-pair skew and total length to be set from the CM5 datasheet —
  **not** guessed from this concept.
- Add a controlled-impedance coupon on the panel and require a report.
- Minimum drill 0.25 mm, min trace/clearance 0.15/0.15 mm as a starting
  capability check; confirm the fab's actual process before routing.
- Edge clearance ≥ 0.5 mm; M3 holes non-plated with 3.2 mm drills.
- Surface finish: ENIG (flat for M.2 and SIM contacts).

Thermal and environmental notes:

- CM5 heatsink bonds to the enclosure backplate through a thermal pad.
- Modem keepout and bulk capacitance per the RM520N-GL hardware guide.
- Conformal coat is optional; the IP66 enclosure is the primary barrier.
