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
| **EEPROM editor**: compare up to six control units, change learned values in a copy, without a car | ✅ | – |
| **Open a dump** from OWIS, PdkTool or a bench tool, without a car | ✅ | – |

Live data, learned data and backup need `owis.keys`. The control unit's memory is only read, never written.

## EEPROM editor

**PDK gearbox ▸ EEPROM editor**, or **More ▸ Gearbox EEPROM editor**. No car, adapter or vehicle data needed. You can also
open or share a file into OWIS from an email or a file manager.

It opens dumps of 32 or 128 KB, a flash file with the EEPROM in it, a `.zip`, and what OWIS reads from the car. Up to six
files stay open, also after Android closes the app.

| Page | What it shows |
|---|---|
| **Files** | Software, market, mileage, what is learned, how many values differ. Tap a card for the VIN and use. |
| **Values** | Every learned value side by side, differences marked. Tap one to change it. |
| **Charts** | Shift-rod positions, clutch touch points, pressure correction |
| **Maps** | The two clutch pressure maps, as values or as the difference to another file |
| **Faults** | The fault memory in the file with its freeze frames |
| **Hex** | Two files line by line, jump from difference to difference |
| **Check** | Every record and checksum |

- **Change** a value by hand, take it from another file, or copy a group or everything learned (**Copy…**). Undo and redo
  work on every step.
- **Save as a new file** calculates the checksums, reads the new file back and compares it. The original never changes.
- VIN, mileage, operating hours, faults and race-start counters are only shown, and copying never carries them over.
- A read from the car is only a part of the EEPROM. Copy its values into a full dump to save them.
- Values marked *likely* or *unknown* are not fully understood. Leave them alone unless you know why.

**OWIS does not write the file into a control unit**, and no file it saved has been tried in one yet. Keep a full backup.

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
- The EEPROM editor reads the same values as a second, separate implementation on four real files (software G064, G070,
  G088), saves an unchanged file byte for byte, and its changed files pass the C++ reader. The tests in the repository
  use a made-up EEPROM; `PDK_DUMPS=<folder> ./gradlew testReleaseUnitTest` runs them on your own dumps.
- The whole sequence runs against a simulated control unit that keeps the firmware's rules
  (`tools/pdk-test/test_pdk.sh`), also in demo mode.
- On a real Panamera 970 (software G070) over an ELM327 v1.5, engine idling: faults, live data and clutch pressure
  worked. Learned data failed there in 0.1.4; the cause is fixed in 0.1.5 and passes against the simulated control
  unit, but **has not been repeated on the car yet**.
- **Teach-in, valve test and backup have not been confirmed on a car at all.**
