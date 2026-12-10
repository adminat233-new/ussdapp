# Prototype wiring harness (COTS, no custom logic PCB)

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
