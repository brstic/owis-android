# PDK gearbox specialist

What [PdkTool](https://github.com/brstic/pdk-3000-tool) does on a Windows PC, inside OWIS on the phone.
Open it from the home screen (**PDK gearbox**) or from the PDK control unit (**PDK specialist**).

| | Panamera 970 (PDK 3000) | 911 991, Boxster / Cayman 981, 718, 918 Spyder |
|---|---|---|
| **Faults** with repair hints | ✅ | ✅ |
| Decoded **freeze frames** | ✅ | – |
| **Teach-in** (shift rods → hydraulics → clutches) with every start condition | ✅ | ✅ (not tried on these models yet) |
| **Live data**: 4 shift-rod sensors, 3 pressures, supplies, valve currents, CSV with marks | ✅ | – |
| **Learned data**: rod positions, clutch touch points, hydraulics, kilometres, hours, what teach-in is missing | ✅ | – |
| **Valve test** (EDS1–7, MV1–3) | ✅ | – |
| **Backup** (EEPROM and calibration block, or the whole flash) | ✅ OpenPort 2.0 only | – |
| **Open a dump** from OWIS, PdkTool or a bench tool, without a car | ✅ | – |

Live data, learned data and backup need `owis.keys`. The control unit's memory is only read, never written.

## Teach-in

Engine idling, selector in P, parking brake on, foot off the pedals, gearbox oil 60…100 °C, charger connected,
nobody in front of or behind the car. **Teach everything** keeps the order the firmware needs. If the control unit
refuses, OWIS lists every start condition as met or not met.

## Backup

Ignition on, engine off. The control unit goes into its programming mode to be read. Afterwards the ignition
**must be off for 10 seconds**; OWIS keeps reminding you until you confirm it.

## Files

Reports, CSV and dumps are saved in `Android/data/com.owis.diag/files/pdk` and can be shared with the button at the
top. A dump holds the gearbox's stored VIN, so share it only with people you trust.

## What is verified

- The decoders give the same result as PdkTool on two real control-unit dumps (software G070 and G088).
- The whole sequence runs against a simulated control unit that keeps the firmware's rules
  (`tools/pdk-test/test_pdk.sh`), also in demo mode.
- PdkTool's diagnosis and live data were confirmed on a real Panamera 970. **From this app the PDK functions have
  not been run on a car yet**; teach-in, valve test and backup have not been confirmed on a car at all.
