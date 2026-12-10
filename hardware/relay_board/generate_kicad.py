"""Generate a concept KiCad project for the relay logic board.

This emits a schematic with the architecture blocks and a PCB with placement,
nets, mounting holes and a ground zone. It is intentionally NOT routed and not
fab-ready. Re-run this script after editing BLOCKS / FOOTPRINTS below.

CM5 pin numbers in CM5_PINS are datasheet-backed: they come from the full
PinoutDB CM5 pin table (which mirrors Raspberry Pi datasheet RP-008180-DS,
release 3). Every non-CM5 module pin is TBD pending that module's hardware
guide. See FULL_LOGIC_BOARD_ICD.md for the interface control document.

The tuple shapes of BLOCKS (5 fields) and FOOTPRINTS (7 fields) are load-bearing:
generate_fab_package.py indexes b[4] and unpacks FOOTPRINTS positionally.
"""
import json
import os
import uuid

OUT = os.path.dirname(os.path.abspath(__file__))
PROJECT = "relay_board"


def u():
    return str(uuid.uuid4())


def q(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


# ref, value, x, y, six net names (left pins 1-3, right pins 4-6)
# These are architecture-block placeholders, NOT module pinouts. U4 is the CM5
# block; its real pins are in CM5_PINS and its schematic symbol is relay:CM5_DS.
BLOCKS = [
    ("J1", "RJ45 #1 PoE bt IN",     60,  40, ["POE_IN+", "POE_IN-", "DC_AUX", "ETH0_MDI", "GND", "SHIELD1"]),
    ("U1", "PoE PD 802.3bt T3",    170,  40, ["POE_IN+", "POE_IN-", "DC_AUX", "V12", "GND", "PD_OK"]),
    ("U2", "Power rails",          280,  40, ["V12", "GND", "PD_OK", "V5", "V3V3", "V1V8_SIM"]),
    ("J8", "USB-C maintenance",    390,  40, ["V5", "GND", "USB2_DP", "USB2_DM", "CC1", "CC2"]),
    ("J2", "RJ45 #2 secondary",     60, 110, ["ETH1_MDI", "ETH1_MDI2", "GND", "SHIELD2", "LED1", "LED2"]),
    ("U3", "RTL8211F GbE PHY",     170, 110, ["RGMII", "ETH0_MDI", "V3V3", "ETH0_MDI2", "GND", "LED0"]),
    ("U4", "CM5 (BCM2712)",        280, 110, ["V5", "V3V3", "GND", "RGMII", "PCIE_X1", "USB2"]),
    ("U5", "PCIe 2.0 fan-out",     390, 110, ["PCIE_X1", "V3V3", "GND", "PCIE_WIFI", "PCIE_ETH2", "PERST"]),
    ("U6", "Wi-Fi 6 M.2 E-key",     60, 180, ["PCIE_WIFI", "V3V3", "GND", "ANT_W1", "ANT_W2", "BT"]),
    ("U7", "RTL8111H GbE",         170, 180, ["PCIE_ETH2", "V3V3", "GND", "ETH1_MDI", "ETH1_MDI2", "LED1"]),
    ("U8", "USB 2.0 hub",          280, 180, ["USB2", "V5", "GND", "USB_MODEM", "USB_LORA", "USB_MAINT"]),
    ("U9", "RM520N-GL 5G M.2 B",   390, 180, ["USB_MODEM", "V4V0", "GND", "SIM", "ANT_CMAIN", "ANT_CDIV"]),
    ("J7", "Dual SIM holder",       60, 250, ["SIM", "V1V8_SIM", "GND", "SIM_CLK", "SIM_DATA", "SIM_RST"]),
    ("U10", "RNode SX1262 + MCU",  170, 250, ["USB_LORA", "V3V3", "GND", "SPI_SX", "ANT_LORA", "LORA_DIO"]),
    ("J3", "RP-SMA antenna bank",  280, 250, ["ANT_W1", "ANT_W2", "ANT_LORA", "ANT_CMAIN", "ANT_CDIV", "GND"]),
    ("D1", "Status LEDs + reset",  390, 250, ["V5", "PD_OK", "RELAY_OK", "WAN_LED", "RADIO_LED", "GND"]),
]

# ref, value, x, y, w, h, pad count, first net index offset
FOOTPRINTS = [
    ("J1", "RJ45_POE",      18, 25, 22, 16, 10),
    ("U1", "POE_PD_BT",     48, 25, 24, 20, 16),
    ("U2", "PWR_RAILS",     78, 25, 24, 20, 12),
    ("J8", "USB_C",        104, 25, 14,  9, 12),
    ("J2", "RJ45",          18, 55, 22, 16, 10),
    ("U3", "RTL8211F",      48, 55, 20, 20, 24),
    ("U4", "CM5",           78, 55, 34, 32, 74),
    ("U5", "PCIE_SW",      104, 55, 18, 18, 20),
    ("U6", "M2_EKEY",       18, 85, 20, 26, 24),
    ("U7", "RTL8111H",      48, 85, 20, 20, 24),
    ("U8", "USB_HUB",       78, 85, 20, 20, 16),
    ("U9", "M2_BKEY",      104, 85, 22, 30, 24),
    ("J7", "SIM_DUAL",      18,115, 18, 14, 12),
    ("U10", "SX1262_G0",    48,115, 20, 20, 20),
    ("J3", "RP_SMA_BANK",   78,115, 28, 12,  6),
    ("D1", "LED_RESET",    104,115, 14, 12,  8),
]

# Datasheet-backed CM5 pins.
# (CM5 pin, signal name, net name, source/status)
#
# Source: the full 200-pin table published for the CM5 (PinoutDB, which mirrors
# Raspberry Pi RP-008180-DS release 3). Pins 1-100 are the top DF40 connector,
# 101-200 the bottom. GND pins are power/return, never signal pins. USB3
# differential nets use datasheet RX_N/RX_P/TX_N/TX_P polarity, not guessed +/-.
#
# Do not add a CM5 pin that is not in this list without a datasheet citation.
CM5_PINS = [
    (3,   "GbE_MDI3_P",      "ETH0_MDI3_P",    "CM5_DS_R3"),
    (4,   "GbE_MDI1_P",      "ETH0_MDI1_P",    "CM5_DS_R3"),
    (5,   "GbE_MDI3_N",      "ETH0_MDI3_N",    "CM5_DS_R3"),
    (6,   "GbE_MDI1_N",      "ETH0_MDI1_N",    "CM5_DS_R3"),
    (9,   "GbE_MDI2_N",      "ETH0_MDI2_N",    "CM5_DS_R3"),
    (10,  "GbE_MDI0_N",      "ETH0_MDI0_N",    "CM5_DS_R3"),
    (11,  "GbE_MDI2_P",      "ETH0_MDI2_P",    "CM5_DS_R3"),
    (12,  "GbE_MDI0_P",      "ETH0_MDI0_P",    "CM5_DS_R3"),
    (15,  "Ethernet_nLED3",  "ETH0_NLED3",     "CM5_DS_R3"),
    (17,  "Ethernet_nLED2",  "ETH0_NLED2",     "CM5_DS_R3"),
    (18,  "GbE_SYNC_OUT",    "ETH0_SYNC_OUT",  "CM5_DS_R3"),
    (21,  "LED_nACT",        "CM5_LED_NACT",   "CM5_DS_R3"),
    (76,  "VBAT",            "CM5_VBAT",       "CM5_DS_R3"),
    (77,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (78,  "GPIO_VREF",       "CM5_3V3",       "CM5_DS_R3"),
    (79,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (81,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (83,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (84,  "CM5_3.3V",        "CM5_3V3",        "CM5_DS_R3"),
    (85,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (86,  "CM5_3.3V",        "CM5_3V3",        "CM5_DS_R3"),
    (87,  "5V",              "CM5_5V",         "CM5_DS_R3"),
    (88,  "CM5_1.8V",        "CM5_1V8",        "CM5_DS_R3"),
    (89,  "WL_nDisable",     "CM5_WL_NDISABLE", "CM5_DS_R3"),
    (90,  "CM5_1.8V",        "CM5_1V8",        "CM5_DS_R3"),
    (91,  "BT_nDisable",     "CM5_BT_NDISABLE", "CM5_DS_R3"),
    (92,  "PWR_Button",      "CM5_PWR_BUTTON",  "CM5_DS_R3"),
    (93,  "nRPIBOOT",        "CM5_NRPIBOOT",    "CM5_DS_R3"),
    (94,  "CC1",             "CM5_CC1",         "CM5_DS_R3"),
    (95,  "LED_nPWR",        "CM5_LED_NPWR",    "CM5_DS_R3"),
    (96,  "CC2",             "CM5_CC2",         "CM5_DS_R3"),
    (97,  "CAM_GPIO0",       "CM5_CAM_GPIO0",   "CM5_DS_R3"),
    (98,  "GND",             "GND",             "CM5_DS_R3"),
    (99,  "PMIC_Enable",     "CM5_PMIC_ENABLE", "CM5_DS_R3"),
    (100, "CAM_GPIO1",       "CM5_CAM_GPIO1",   "CM5_DS_R3"),
    (101, "USB2_OTG_ID",     "USB2_OTG_ID",    "CM5_DS_R3"),
    (102, "PCIE_CLKREQ_N",   "PCIE_CLKREQ_N",  "CM5_DS_R3"),
    (103, "USB2_N",          "USB2_N",         "CM5_DS_R3"),
    (104, "PCIE_WAKE_N",     "PCIE_WAKE_N",    "CM5_DS_R3"),
    (105, "USB2_P",          "USB2_P",         "CM5_DS_R3"),
    (106, "PCIE_PWR_EN",     "PCIE_PWR_EN",    "CM5_DS_R3"),
    (109, "PCIE_RST_N",      "PCIE_RST_N",     "CM5_DS_R3"),
    (110, "PCIE_CLK_P",      "PCIE_CLK_P",     "CM5_DS_R3"),
    (111, "USB3_VBUS_EN",    "USB3_VBUS_EN",   "CM5_DS_R3"),
    (112, "PCIE_CLK_N",      "PCIE_CLK_N",     "CM5_DS_R3"),
    (116, "PCIE_RX_P",       "PCIE_RX_P",      "CM5_DS_R3"),
    (118, "PCIE_RX_N",       "PCIE_RX_N",      "CM5_DS_R3"),
    (122, "PCIE_TX_P",       "PCIE_TX_P",      "CM5_DS_R3"),
    (124, "PCIE_TX_N",       "PCIE_TX_N",      "CM5_DS_R3"),
    (128, "USB3_0_RX_N",     "USB3_0_RX_N",    "CM5_DS_R3"),
    (130, "USB3_0_RX_P",     "USB3_0_RX_P",    "CM5_DS_R3"),
    (134, "USB3_0_DP",       "USB3_0_DP",      "CM5_DS_R3"),
    (136, "USB3_0_DM",       "USB3_0_DM",      "CM5_DS_R3"),
    (140, "USB3_0_TX_N",     "USB3_0_TX_N",    "CM5_DS_R3"),
    (142, "USB3_0_TX_P",     "USB3_0_TX_P",    "CM5_DS_R3"),
    (157, "USB3_1_RX_N",     "USB3_1_RX_N",    "CM5_DS_R3"),
    (159, "USB3_1_RX_P",     "USB3_1_RX_P",    "CM5_DS_R3"),
    (163, "USB3_1_DP",       "USB3_1_DP",      "CM5_DS_R3"),
    (165, "USB3_1_DM",       "USB3_1_DM",      "CM5_DS_R3"),
    (169, "USB3_1_TX_N",     "USB3_1_TX_N",    "CM5_DS_R3"),
    (171, "USB3_1_TX_P",     "USB3_1_TX_P",    "CM5_DS_R3"),
    (187, "GND",             "GND",            "CM5_DS_R3"),
    (188, "GND",             "GND",            "CM5_DS_R3"),
    (189, "GND",             "GND",            "CM5_DS_R3"),
    (190, "GND",             "GND",            "CM5_DS_R3"),
    (191, "GND",             "GND",            "CM5_DS_R3"),
    (192, "GND",             "GND",            "CM5_DS_R3"),
    (193, "GND",             "GND",            "CM5_DS_R3"),
    (194, "GND",             "GND",            "CM5_DS_R3"),
    (195, "GND",             "GND",            "CM5_DS_R3"),
    (196, "GND",             "GND",            "CM5_DS_R3"),
    (197, "GND",             "GND",            "CM5_DS_R3"),
    (198, "GND",             "GND",            "CM5_DS_R3"),
    (199, "GND",             "GND",            "CM5_DS_R3"),
    (200, "GND",             "GND",            "CM5_DS_R3"),
]

# No CM5 control pin is left TBD: the official release-3 table lists
# PWR_Button=92, nRPIBOOT=93, LED_nACT=21, LED_nPWR=95, PMIC_Enable=99,
# nWireless_Disable=89 and nBT_Disable=91. Non-CM5 parts still use TBD.
CM5_TBD = []

# Non-CM5 module pins. None of these pin numbers are claimed; each carries the
# hardware guide that must be consulted before a number is written down.
PLACEHOLDER_PINS = [
    ("U1", "PoE PD 802.3bt T3",        "TBD", "POE_IN+",    "TBD_POE_PD_HW_GUIDE"),
    ("U2", "Power rails",              "TBD", "V12",        "TBD_REGULATOR_DS"),
    ("U3", "RTL8211F GbE PHY",         "TBD", "RGMII",      "TBD_RTL8211F_DS"),
    ("U3", "RTL8211F GbE PHY",         "TBD", "ETH0_MDI0_P", "TBD_RTL8211F_DS"),
    ("U5", "PCIe 2.0 fan-out",         "TBD", "PCIE_X1",    "TBD_ASM1182E_DS"),
    ("U5", "PCIe 2.0 fan-out",         "TBD", "PCIE_WIFI",  "TBD_ASM1182E_DS"),
    ("U5", "PCIe 2.0 fan-out",         "TBD", "PERST",      "TBD_ASM1182E_DS"),
    ("U6", "Wi-Fi 6 M.2 E-key",        "TBD", "PCIE_WIFI",  "TBD_AX210_HW_GUIDE"),
    ("U6", "Wi-Fi 6 M.2 E-key",        "TBD", "ANT_W1",     "TBD_AX210_HW_GUIDE"),
    ("U6", "Wi-Fi 6 M.2 E-key",        "TBD", "ANT_W2",     "TBD_AX210_HW_GUIDE"),
    ("U7", "RTL8111H GbE",             "TBD", "PCIE_ETH2",  "TBD_RTL8111H_DS"),
    ("U7", "RTL8111H GbE",             "TBD", "ETH1_MDI",   "TBD_RTL8111H_DS"),
    ("U8", "USB 2.0 hub",              "TBD", "USB_MODEM",  "TBD_USB_HUB_DS"),
    ("U8", "USB 2.0 hub",              "TBD", "USB_LORA",   "TBD_USB_HUB_DS"),
    ("U9", "RM520N-GL 5G M.2 B",       "TBD", "USB_MODEM",  "TBD_RM520N_HW_GUIDE"),
    ("U9", "RM520N-GL 5G M.2 B",       "TBD", "SIM",        "TBD_RM520N_HW_GUIDE"),
    ("U9", "RM520N-GL 5G M.2 B",       "TBD", "ANT_CMAIN",  "TBD_RM520N_HW_GUIDE"),
    ("U9", "RM520N-GL 5G M.2 B",       "TBD", "ANT_CDIV",   "TBD_RM520N_HW_GUIDE"),
    ("J7", "Dual SIM holder",          "TBD", "SIM_CLK",    "TBD_SIM_HOLDER_DS"),
    ("J7", "Dual SIM holder",          "TBD", "SIM_DATA",   "TBD_SIM_HOLDER_DS"),
    ("J7", "Dual SIM holder",          "TBD", "SIM_RST",    "TBD_SIM_HOLDER_DS"),
    ("U10", "RNode SX1262 + MCU",      "TBD", "USB_LORA",   "TBD_RNODE_FIRMWARE_PINOUT"),
    ("U10", "RNode SX1262 + MCU",      "TBD", "SPI_SX",     "TBD_RNODE_FIRMWARE_PINOUT"),
    ("U10", "RNode SX1262 + MCU",      "TBD", "ANT_LORA",   "TBD_SX1262_DS"),
    ("J1", "RJ45 #1 PoE bt IN",        "TBD", "ETH0_MDI0_P", "TBD_RJ45_MAGNETICS_DS"),
    ("J1", "RJ45 #1 PoE bt IN",        "TBD", "ETH0_MDI1_P", "TBD_RJ45_MAGNETICS_DS"),
    ("J2", "RJ45 #2 secondary",        "TBD", "ETH1_MDI",   "TBD_RJ45_MAGNETICS_DS"),
    ("J3", "RP-SMA antenna bank",      "TBD", "ANT_W1",     "TBD_ANTENNA_PART_GRANT"),
    ("J3", "RP-SMA antenna bank",      "TBD", "ANT_LORA",   "TBD_ANTENNA_PART_GRANT"),
    ("J3", "RP-SMA antenna bank",      "TBD", "ANT_CMAIN",  "TBD_ANTENNA_PART_GRANT"),
    ("D1", "Status LEDs + reset",      "TBD", "RELAY_OK",   "TBD_PANEL_IO"),
    ("D1", "Status LEDs + reset",      "TBD", "WAN_LED",    "TBD_PANEL_IO"),
    ("D1", "Status LEDs + reset",      "TBD", "RADIO_LED",  "TBD_PANEL_IO"),
]

# Collect nets (empty string is net 0 in KiCad)
NETS = [""] + sorted(
    {n for b in BLOCKS for n in b[4] if n and n != "~"}
    | {p[2] for p in CM5_PINS if p[2]}
)
NET_ID = {name: i for i, name in enumerate(NETS)}


def cm5_numeric_pins():
    return [p for p in CM5_PINS if isinstance(p[0], int)]


def symbol_lib():
    pins = []
    for i, (x, y, ang, name, num) in enumerate([
        (-10.16, 5.08, 0, "P1", "1"), (-10.16, 0, 0, "P2", "2"),
        (-10.16, -5.08, 0, "P3", "3"), (10.16, 5.08, 180, "P4", "4"),
        (10.16, 0, 180, "P5", "5"), (10.16, -5.08, 180, "P6", "6"),
    ]):
        pins.append(
            '    (pin passive line (at %.2f %.2f %d) (length 2.54)\n'
            '      (name %s (effects (font (size 1.27 1.27))))\n'
            '      (number %s (effects (font (size 1.27 1.27))))\n'
            '    )' % (x, y, ang, q(name), q(num))
        )

    numeric = cm5_numeric_pins()
    half = (len(numeric) + 1) // 2
    left = numeric[:half]
    right = numeric[half:]
    cm5_pins = []
    for i, (pin, sig, _net, _src) in enumerate(left):
        y = (len(left) - 1) / 2.0 * 2.54 - i * 2.54
        cm5_pins.append(
            '    (pin passive line (at -12.70 %.2f 0) (length 2.54)\n'
            '      (name %s (effects (font (size 1.27 1.27))))\n'
            '      (number %s (effects (font (size 1.27 1.27))))\n'
            '    )' % (y, q(sig), q(str(pin)))
        )
    for i, (pin, sig, _net, _src) in enumerate(right):
        y = (len(right) - 1) / 2.0 * 2.54 - i * 2.54
        cm5_pins.append(
            '    (pin passive line (at 12.70 %.2f 180) (length 2.54)\n'
            '      (name %s (effects (font (size 1.27 1.27))))\n'
            '      (number %s (effects (font (size 1.27 1.27))))\n'
            '    )' % (y, q(sig), q(str(pin)))
        )
    cm5_h = ((max(len(left), len(right)) - 1) / 2.0 * 2.54) + 2.54

    block_sym = """  (symbol "relay:BLOCK"
    (pin_numbers hide)
    (pin_names (offset 0.254))
    (in_bom yes)
    (on_board yes)
    (property "Reference" "U" (at 0 5.08 0) (effects (font (size 1.27 1.27))))
    (property "Value" "BLOCK" (at 0 2.54 0) (effects (font (size 1.27 1.27))))
    (property "Footprint" "" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (property "Datasheet" "" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (property "Description" "Architecture block" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (symbol "BLOCK_0_1"
      (rectangle (start -7.62 7.62) (end 7.62 -7.62)
        (stroke (width 0.254) (type default)) (fill (type background)))
    )
    (symbol "BLOCK_1_1"
%s
    )
  )""" % "\n".join(pins)

    cm5_sym = """  (symbol "relay:CM5_DS"
    (pin_names (offset 0.254))
    (in_bom yes)
    (on_board yes)
    (property "Reference" "U" (at 0 %.2f 0) (effects (font (size 1.27 1.27))))
    (property "Value" "CM5 datasheet-backed subset" (at 0 %.2f 0) (effects (font (size 1.27 1.27))))
    (property "Footprint" "" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (property "Datasheet" "RP-008180-DS" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (property "Description" "Raspberry Pi CM5 real pins from the 200-pin table; NOT FAB READY" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
    (symbol "CM5_DS_0_1"
      (rectangle (start -10.16 %.2f) (end 10.16 %.2f)
        (stroke (width 0.254) (type default)) (fill (type background)))
    )
    (symbol "CM5_DS_1_1"
%s
    )
  )""" % (cm5_h + 2.54, -cm5_h - 2.54, cm5_h, -cm5_h, "\n".join(cm5_pins))

    return block_sym + "\n" + cm5_sym


def write_schematic(root_uuid):
    lines = [
        "(kicad_sch",
        "  (version 20231120)",
        '  (generator "eeschema")',
        '  (generator_version "8.0")',
        "  (uuid %s)" % q(root_uuid),
        '  (paper "A3")',
        "  (lib_symbols",
        symbol_lib(),
        "  )",
    ]

    cm5_h = ((max(
        (len(cm5_numeric_pins()) + 1) // 2,
        len(cm5_numeric_pins()) - (len(cm5_numeric_pins()) + 1) // 2,
    ) - 1) / 2.0 * 2.54) + 2.54

    for ref, value, x, y, nets in BLOCKS:
        if ref == "U4":
            # CM5 gets its own symbol with the real numbered pins.
            su = u()
            numeric = cm5_numeric_pins()
            lines.append("  (symbol")
            lines.append('    (lib_id "relay:CM5_DS")')
            lines.append("    (at %d %d 0)" % (x, y))
            lines.append("    (unit 1)")
            lines.append("    (in_bom yes)")
            lines.append("    (on_board yes)")
            lines.append("    (dnp no)")
            lines.append("    (uuid %s)" % q(su))
            lines.append('    (property "Reference" %s (at %d %.2f 0) (effects (font (size 1.27 1.27))) )' % (q(ref), x, y - cm5_h - 5.08))
            lines.append('    (property "Value" %s (at %d %.2f 0) (effects (font (size 1.27 1.27))) )' % (q(value), x, y + cm5_h + 5.08))
            lines.append('    (property "Footprint" "" (at %d %d 0) (effects (font (size 1.27 1.27)) hide) )' % (x, y))
            lines.append('    (property "Datasheet" "RP-008180-DS" (at %d %d 0) (effects (font (size 1.27 1.27)) hide) )' % (x, y))
            for pin, _sig, _net, _src in numeric:
                lines.append('    (pin "%d" (uuid %s))' % (pin, q(u())))
            lines.append("    (instances")
            lines.append('      (project %s (path %s (reference %s) (unit 1)))' % (q(PROJECT), q("/" + root_uuid), q(ref)))
            lines.append("    )")
            lines.append("  )")

            half = (len(numeric) + 1) // 2
            for i, (_pin, _sig, net, _src) in enumerate(numeric):
                left = i < half
                local_i = i if left else i - half
                count = half if left else len(numeric) - half
                py = y + (count - 1) / 2.0 * 2.54 - local_i * 2.54
                px = x - 12.70 if left else x + 12.70
                ex = x - 20.32 if left else x + 20.32
                lines.append("  (wire (pts (xy %.2f %.2f) (xy %.2f %.2f)) (stroke (width 0) (type default)) (uuid %s))" % (px, py, ex, py, q(u())))
                if net and net != "~":
                    lines.append('  (label %s (at %.2f %.2f 0) (effects (font (size 1.27 1.27)) (justify left bottom)) (uuid %s))' % (q(net), ex, py, q(u())))
            continue

        su = u()
        lines.append("  (symbol")
        lines.append('    (lib_id "relay:BLOCK")')
        lines.append("    (at %d %d 0)" % (x, y))
        lines.append("    (unit 1)")
        lines.append("    (in_bom yes)")
        lines.append("    (on_board yes)")
        lines.append("    (dnp no)")
        lines.append("    (uuid %s)" % q(su))
        lines.append('    (property "Reference" %s (at %d %d 0) (effects (font (size 1.27 1.27))) )' % (q(ref), x, y - 11))
        lines.append('    (property "Value" %s (at %d %d 0) (effects (font (size 1.27 1.27))) )' % (q(value), x, y + 11))
        lines.append('    (property "Footprint" "" (at %d %d 0) (effects (font (size 1.27 1.27)) hide) )' % (x, y))
        lines.append('    (property "Datasheet" "" (at %d %d 0) (effects (font (size 1.27 1.27)) hide) )' % (x, y))
        for n in range(1, 7):
            lines.append('    (pin "%d" (uuid %s))' % (n, q(u())))
        lines.append("    (instances")
        lines.append('      (project %s (path %s (reference %s) (unit 1)))' % (q(PROJECT), q("/" + root_uuid), q(ref)))
        lines.append("    )")
        lines.append("  )")

        for i, net in enumerate(nets):
            left = i < 3
            py = y + [5.08, 0, -5.08][i % 3]
            px = x - 10.16 if left else x + 10.16
            ex = x - 20.32 if left else x + 20.32
            lines.append("  (wire (pts (xy %.2f %.2f) (xy %.2f %.2f)) (stroke (width 0) (type default)) (uuid %s))" % (px, py, ex, py, q(u())))
            if net and net != "~":
                lines.append('  (label %s (at %.2f %.2f 0) (effects (font (size 1.27 1.27)) (justify left bottom)) (uuid %s))' % (q(net), ex, py, q(u())))

    lines.append("  (sheet_instances")
    lines.append('    (path "/" (page "1"))')
    lines.append("  )")
    lines.append(")")
    with open(os.path.join(OUT, PROJECT + ".kicad_sch"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def footprint_block(ref, value, x, y, w, h, pads):
    is_cm5 = ref == "U4"
    fp_name = "concept:CONCEPT_CM5_DS" if is_cm5 else "concept:CONCEPT_%02d" % pads
    lines = [
        '  (footprint %s (layer "F.Cu") (uuid %s)' % (q(fp_name), q(u())),
        "    (at %.2f %.2f)" % (x, y),
        '    (descr "Concept placement only - select a real footprint before fabrication")',
        '    (tags "concept relay")',
        "    (attr smd)",
        '    (property "Reference" %s (at %.2f %.2f 0) (layer "F.SilkS") (uuid %s) (effects (font (size 1 1))))' % (q(ref), x, y - h / 2 - 2, q(u())),
        '    (property "Value" %s (at %.2f %.2f 0) (layer "F.Fab") (uuid %s) (effects (font (size 1 1))))' % (q(value), x, y + h / 2 + 2, q(u())),
    ]
    for layer, width in (("F.CrtYd", 0.05), ("F.Fab", 0.1)):
        lines.append("    (fp_rect (start %.2f %.2f) (end %.2f %.2f) (stroke (width %.2f) (type solid)) (fill none) (layer %s) (uuid %s))" % (
            x - w / 2, y - h / 2, x + w / 2, y + h / 2, width, q(layer), q(u())))

    if is_cm5:
        pinlist = [(p[0], p[2]) for p in cm5_numeric_pins()]
        cols = 4
        rows = (len(pinlist) + cols - 1) // cols
        for i, (pin, netname) in enumerate(pinlist):
            col = i % cols
            row = i // cols
            px = x - w / 2 + 3.0 + col * (w - 6.0) / (cols - 1)
            py = y - h / 2 + 2.0 + row * (h - 4.0) / max(1, rows - 1)
            nid = NET_ID[netname]
            lines.append('    (pad "%s" smd rect (at %.2f %.2f) (size 1.2 0.8) (layers "F.Cu" "F.Paste" "F.Mask") (net %d %s) (uuid %s))' % (
                pin, px, py, nid, q(netname), q(u())))
    else:
        netnames = [n for n in NETS[1:]]
        for i in range(pads):
            col = i % 2
            row = i // 2
            px = x - w / 2 + 1.27 + col * (w - 2.54)
            py = y - h / 2 + 1.27 + row * (h - 2.54) / max(1, (pads + 1) // 2 - 1)
            netname = netnames[i % len(netnames)]
            nid = NET_ID[netname]
            lines.append('    (pad "%d" smd rect (at %.2f %.2f) (size 1.2 0.8) (layers "F.Cu" "F.Paste" "F.Mask") (net %d %s) (uuid %s))' % (
                i + 1, px, py, nid, q(netname), q(u())))
    lines.append("  )")
    return "\n".join(lines)


def write_pcb():
    lines = [
        "(kicad_pcb",
        "  (version 20240108)",
        '  (generator "pcbnew")',
        '  (generator_version "8.0")',
        "  (general (thickness 1.6) (legacy_teardrops no))",
        '  (paper "A4")',
        "  (layers",
        '    (0 "F.Cu" signal)',
        '    (1 "In1.Cu" signal)',
        '    (2 "In2.Cu" signal)',
        '    (31 "B.Cu" signal)',
        '    (32 "B.Adhes" user "B.Adhesive")',
        '    (33 "F.Adhes" user "F.Adhesive")',
        '    (34 "B.Paste" user)',
        '    (35 "F.Paste" user)',
        '    (36 "B.SilkS" user "B.Silkscreen")',
        '    (37 "F.SilkS" user "F.Silkscreen")',
        '    (38 "B.Mask" user)',
        '    (39 "F.Mask" user)',
        '    (44 "Edge.Cuts" user)',
        '    (45 "Margin" user)',
        '    (46 "B.CrtYd" user "B.Courtyard")',
        '    (47 "F.CrtYd" user "F.Courtyard")',
        '    (48 "B.Fab" user)',
        '    (49 "F.Fab" user)',
        "  )",
        "  (setup (pad_to_mask_clearance 0))",
    ]
    for name in NETS:
        lines.append("  (net %d %s)" % (NET_ID[name], q(name)))

    for fp in FOOTPRINTS:
        lines.append(footprint_block(*fp))

    # Mounting holes
    for i, (mx, my) in enumerate([(8, 8), (116, 8), (8, 126), (116, 126)], start=1):
        lines.append('  (footprint "MountingHole:MountingHole_3.2mm_M3" (layer "F.Cu") (uuid %s)' % q(u()))
        lines.append("    (at %.2f %.2f)" % (mx, my))
        lines.append('    (property "Reference" "H%d" (at %.2f %.2f 0) (layer "F.SilkS") (uuid %s) (effects (font (size 1 1))))' % (i, mx, my - 4, q(u())))
        lines.append('    (property "Value" "M3" (at %.2f %.2f 0) (layer "F.Fab") (uuid %s) (effects (font (size 1 1))))' % (mx, my + 4, q(u())))
        lines.append('    (attr through_hole)')
        lines.append('    (pad "" np_thru_hole circle (at 0 0) (size 3.2 3.2) (drill 3.2) (layers "*.Cu" "*.Mask") (uuid %s))' % q(u()))
        lines.append("  )")

    lines.append('  (gr_rect (start 0 0) (end 120 130) (stroke (width 0.1) (type solid)) (fill none) (layer "Edge.Cuts") (uuid %s))' % q(u()))
    lines.append('  (gr_text "RELAY LOGIC BOARD - CM5 PINS DATASHEET-BACKED" (at 8 121 0) (layer "F.SilkS") (uuid %s) (effects (font (size 1.5 1.5)) (justify left)))' % q(u()))
    lines.append('  (gr_text "NOT ROUTED - NOT FAB READY - NOT GERBERS" (at 8 124 0) (layer "F.SilkS") (uuid %s) (effects (font (size 1.5 1.5)) (justify left)))' % q(u()))

    # Ground plane on In1.Cu (unfilled; KiCad will fill on open)
    gid = NET_ID.get("GND", 0)
    lines.append("  (zone (net %d) (net_name %s) (layer %s) (uuid %s)" % (gid, q("GND"), q("In1.Cu"), q(u())))
    lines.append("    (hatch (style edge) (pitch 0.508))")
    lines.append("    (connect_pads (clearance 0.5))")
    lines.append("    (min_thickness 0.25)")
    lines.append("    (fill (yes) (thermal_gap 0.5) (thermal_bridge_width 0.5))")
    lines.append("    (polygon (pts")
    for pt in [(2, 2), (118, 2), (118, 128), (2, 128)]:
        lines.append("      (xy %d %d)" % pt)
    lines.append("    ))")
    lines.append("  )")
    lines.append(")")
    with open(os.path.join(OUT, PROJECT + ".kicad_pcb"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def write_project():
    data = {
        "board": {"design_settings": {}, "layer_presets": []},
        "boards": [],
        "cvpcb": {"equivalence_files": []},
        "libraries": {"pinned_footprint_libs": [], "pinned_symbol_libs": []},
        "meta": {"filename": PROJECT + ".kicad_pro", "version": 1},
        "net_settings": {
            "classes": [{
                "name": "Default", "clearance": 0.2, "track_width": 0.25,
                "diameter": 0.6, "microvia_diameter": 0.3, "microvia_drill": 0.1,
                "via_diameter": 0.6, "via_drill": 0.3,
            }],
            "meta": {"version": 4},
            "net_colors": None,
        },
        "pcbnew": {"last_paths": {}, "page_layout_descr_file": ""},
        "schematic": {"legacy_lib_dir": [], "legacy_lib_list": []},
        "sheets": [],
        "text_variables": {},
    }
    with open(os.path.join(OUT, PROJECT + ".kicad_pro"), "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


def write_netlist():
    rows = ["Reference,Value,Pin,Net,Source"]
    for ref, value, _, _, nets in BLOCKS:
        if ref == "U4":
            # The old P1-P6 CM5 rows are deliberately not emitted: they would
            # imply pin 1..6 were CM5 pins. Real CM5 rows follow below.
            continue
        for i, net in enumerate(nets):
            rows.append("%s,%s,%d,%s,CONCEPT_BLOCK" % (ref, value, i + 1, net or "~"))

    cm5_value = next(b[1] for b in BLOCKS if b[0] == "U4")
    for pin, _signal, net, source in CM5_PINS:
        rows.append("%s,%s,%s,%s,%s" % ("U4", cm5_value, pin, net, source))
    for pin, _signal, net, source in CM5_TBD:
        rows.append("%s,%s,%s,%s,%s" % ("U4", cm5_value, pin, net, source))
    for ref, value, pin, net, source in PLACEHOLDER_PINS:
        rows.append("%s,%s,%s,%s,%s" % (ref, value, pin, net, source))

    with open(os.path.join(OUT, "netlist.csv"), "w", encoding="utf-8") as f:
        f.write("\n".join(rows) + "\n")


def write_readme():
    text = """# Relay Logic Board — KiCad concept project

Generated by `generate_kicad.py` from `docs/RELAY_BOARD_SPEC.md`.

> **STATUS: DATASHEET-BACKED CONTROL DOCUMENT — NOT FAB-READY.**
> The CM5 pin numbers are real. Everything else is still a placeholder, and
> nothing is routed. There are no Gerbers, drill files, XY data, STEP models,
> DRC results or filled zones for this logic board. Do not send it to a fab.

## Read this first
- `FULL_LOGIC_BOARD_ICD.md` — interface control document and the authority for
  every pin assignment in this folder.
- `netlist.csv` — real CM5 pin rows (`U4, ..., 77, CM5_5V, CM5_DS_R3`) plus
  clearly-labelled placeholder rows for every non-CM5 module. The generic
  `CONCEPT_BLOCK` rows are block-level placeholders, not module pinouts.

## What this is
- `relay_board.kicad_sch` — architecture blocks (PoE, power, CM5, PCIe
  fan-out, dual GbE, Wi-Fi 6, USB hub, modem/SIM, LoRa RNode, antennas). The
  CM5 block uses the `relay:CM5_DS` symbol with its real pin numbers.
- `relay_board.kicad_pcb` — 120 x 130 mm four-layer placement with nets,
  mounting holes, Edge.Cuts outline and an unfilled GND plane on In1.Cu. The
  CM5 footprint carries a pad per datasheet-backed CM5 pin, numbered with the
  real CM5 pin number. Silkscreen says NOT ROUTED / NOT FAB READY.
- `netlist.csv` — pin-level list: CM5 pins are datasheet-backed; every other
  module pin is TBD pending that module's hardware guide.

## Pin-source status
- **CM5:** datasheet-backed from the full 200-pin CM5 table (Raspberry Pi
  RP-008180-DS release 3, read via PinoutDB because the PDF could not be
  downloaded in this environment). Pins 1-100 are the top DF40 connector,
  101-200 the bottom. CM5 PWR_Button=92, nRPIBOOT=93, PMIC_Enable=99,
  nWireless_Disable=89, nBT_Disable=91, LED_nACT=21 and LED_nPWR=95 are
  included from datasheet section 4.2.
- **Every non-CM5 part:** pin numbers are **TBD**. They must come from the
  RM520N-GL, AX210, RTL8211F, RTL8111H, ASM1182e, USB hub, SIM holder, SX1262
  and RNode hardware guides. See the ICD's gap-closure checklist.

## Locked global choices
- Quectel RM520N-GL (M.2 3052 B-key, dual SIM) is the single worldwide modem.
- 802.3bt Type 3 PoE (60 W injector) with 12 V DC auxiliary as second feed.
- Region-specific Wi-Fi country code, cellular bands and LoRa plan are set at
  commissioning from one image; modular radio approvals + FCC 15B / EN 55032
  Class B are the host design baseline.

## Printable path available now
- `prototype/` contains a fab-able **mechanical carrier plate**
  (`prototype_plate_gerbers.zip`, NPTH drill, KiCad source, assembly SVG,
  COTS BOM, wiring harness, and an M3 standoff STL). That is the item to send
  to a fab today. It is not the logic board below.

## What this is NOT
- Not routed. No tracks, no vias, no filled zones.
- Concept footprints (`concept:CONCEPT_*`) are placeholders. Only the CM5 pad
  numbers are real; the package geometry, the other modules and every
  non-CM5 pin remain unselected.
- No Gerbers, drill files, 3D models, DRC sign-off or regulatory approval.
- No claim that the board is fab-ready, electrically verified or SI-validated.

## Next steps
1. Read `FULL_LOGIC_BOARD_ICD.md` and close its checklist; it lists what is
   still missing before a fab package can exist.
2. Replace concept footprints with real library parts and real non-CM5 pins.
3. Route power first (PoE -> 12 V -> 5 V/3.3 V), then RGMII, PCIe, USB,
   then RF with keepouts.
4. Run ERC/DRC, fill zones, and only then generate Gerbers/drill/XY/STEP.

Run `python validate_full_logic.py` to check that every datasheet-backed CM5
pin appears here and in the ICD, with no duplicate CM5 pin numbers.
"""
    with open(os.path.join(OUT, "README.md"), "w", encoding="utf-8") as f:
        f.write(text)


if __name__ == "__main__":
    root = u()
    write_project()
    write_schematic(root)
    write_pcb()
    write_netlist()
    write_readme()
    print("generated:", ", ".join(sorted(os.listdir(OUT))))
