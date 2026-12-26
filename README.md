<p align="center">
  <img src="assets/owis-banner.png" alt="OWIS" width="100%">
</p>

<h1 align="center">OWIS for Android</h1>

<p align="center">
  <b>Open Workshop Information System — Porsche diagnostics on your phone.</b><br>
  The same engine as desktop <a href="https://github.com/brstic/owis">OWIS</a>, over a Tactrix OpenPort 2.0 or an ELM327 / vLinker.
</p>

<p align="center">
  <a href="https://github.com/brstic/owis-android/releases/latest"><b>⬇ Download the app (APK)</b></a> ·
  <a href="docs/VEHICLE_DATA.md"><b>📖 First time? Build your vehicle data — step by step</b></a>
</p>

<p align="center">
  <img alt="platform" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84">
  <img alt="adapter" src="https://img.shields.io/badge/adapter-OpenPort%202.0%20·%20ELM327%20·%20vLinker-38E8B0">
  <img alt="license" src="https://img.shields.io/badge/license-MIT-5BC8FF">
</p>

---

> **This is the actively maintained OWIS.** The desktop version ([brstic/owis](https://github.com/brstic/owis)) is no
> longer developed; it stays as the project this app grew out of and holds the shared engine and data-build tools.

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.png" width="19%" alt="Home">
  <img src="docs/screenshots/check.png" width="19%" alt="Check">
  <img src="docs/screenshots/fault.png" width="19%" alt="Fault detail">
  <img src="docs/screenshots/live.png" width="19%" alt="Live data">
  <img src="docs/screenshots/connect.png" width="19%" alt="Connect">
</p>

<p align="center"><sub>Home · check of every control unit · a fault with what was recorded when it happened · live data ·
choosing the adapter. A real phone (Moto G60, Android 12) in demo mode: a simulated car with a made-up VIN.</sub></p>

## Quick start

1. **Get the app**: download `owis-android-<version>.apk` from the
   [latest release](https://github.com/brstic/owis-android/releases/latest) on an Android 8+ phone and open it
   (allow *Install unknown apps* for your browser or file manager when Android asks).
2. **Build your vehicle data** once on a computer, from your own diagnostic installation, and import it:
   **[step-by-step guide](docs/VEHICLE_DATA.md)** (a double-click on the computer, one tap in the app).
3. **Connect the adapter** (see [Adapters](#adapters)): tap *Not connected* at the top and pick it.
4. Ignition on: OWIS reads the VIN, picks the car line and you can **check the car**, clear faults, watch live data
   or run a service job. No adapter yet? Tap *Not connected* ▸ **Demo mode**: everything runs against a simulated car.

## What it is

A native Android app that runs the **portable OWIS diagnostic engine** (the exact `src/*.h` from the desktop
project, compiled with the NDK) and talks to the car through one of:

- a **Tactrix OpenPort 2.0** on a USB-OTG / USB-C cable — raw CAN, so every unit, including those behind the gateway;
- a **vLinker** (Vgate) or **OBDLink** — STN chip, over **USB, Bluetooth (classic or BLE) or Wi-Fi**;
- any **ELM327**-compatible adapter over the same three links.

An ELM327 reaches the units on the diagnostic CAN and the K-line; the units behind the gateway (VW TP 2.0: doors,
seats …) need raw CAN, so the OpenPort 2.0. Requests longer than 7 bytes (some service resets, coding) need an STN
chip (vLinker, OBDLink) — a plain ELM327 refuses them and the app says so. **Demo mode** runs everything against a
simulated car, no adapter needed.

What it does:

- **Scan** every control unit, read and **clear faults** with their freeze-frame data.
- **Guided jobs**, one tap each: service reset, bleeding, calibrations, PDK teach-in, adaptation resets …
- **Live data** with value tiles.
- **Open any control unit** — run its actuator tests, routines and **coding writes** (the unit unlocks with its own
  seed/key, needs your `owis.keys`), watch read values live.
- **PDK gearbox specialist** and an **EEPROM editor** for the Panamera 970: compare control units, change learned values in
  a copy ([guide](docs/PDK.md)).
- **Reports** — printable HTML scan report with optional VIN redaction, shareable from the app.
- **Record / replay** — record a session to a `.ptrace` file and replay it later without the car.
- UDS & KWP2000 over ISO-TP (11/29-bit CAN) and VW TP 2.0 for the units behind the gateway, all in user space on
  top of raw CAN frames.

## Vehicle lines

13 Porsche lines, **996 to Taycan**, the same coverage as desktop OWIS:

| Line | Models | Line | Models |
|---|---|---|---|
| 9x6 | 911 (996) / Boxster (986) 1997-2005 | G1 | Panamera (970) 2010-2016 |
| 9x7 | 911 (997) / Boxster, Cayman (987) 2005-2012 | G2 | Panamera (971) 2017-2023 |
| 9x1 | 911 (991) / Boxster, Cayman (981, 718) 2012-2019 | E1 | Cayenne (9PA) 2003-2010 |
| 992 | 911 (992) 2019- | E2 | Cayenne (92A) 2011-2017 |
| CS1 | 911 / Cayman Clubsport race cars | E3 | Cayenne (9Y0) 2018- |
| 918S | 918 Spyder 2013-2015 | Cajun | Macan (95B) 2014- |
| J1 | Taycan (9J1) 2020- | | |

**English names.** Units, functions, faults and values use the **same English names as the manufacturer's tester**:
they come from your own installation's English text export, for every line (also from a German installation). The
few texts it lacks use a built-in translation, so nothing is left in German.

**Online-only coding.** On newer units (992, Taycan, Cayenne 9Y0, Panamera 971) coding writes need the manufacturer's
server and are not available offline. Reading, faults, live data, tests and service jobs work normally.

## Adapters

| Adapter | Link | Reaches |
|---|---|---|
| **Tactrix OpenPort 2.0** | USB-OTG cable | everything on CAN, incl. the units behind the gateway (doors, seats …, VW TP 2.0) |
| **vLinker** (Vgate), **OBDLink** (STN chip) | USB, Bluetooth (classic or BLE), Wi-Fi | the diagnostic CAN and the K-line; long requests (some service resets, coding) |
| plain **ELM327** | USB, Bluetooth (classic or BLE), Wi-Fi | the diagnostic CAN and the K-line; requests up to 7 bytes, the app says when one is longer |

If the adapter answers but sees no car (`CAN ERROR`: not plugged in, or ignition off) the app says so and offers
**Read the car** again. Ignition on, engine off, and a battery charger for long jobs.

## How it works

```
  Jetpack Compose UI  (Kotlin)
          │
   MainViewModel ──► Native (JNI)  ──►  libowis.so
          │                               │  engine/*.h  (scan, jobs, coding, ISO-TP, TP 2.0)
          │                               │  op2_bus.h   (OpenPort 2.0: raw CAN frames)
          │                               │  elm_bus.h   (ELM327 / STN: AT commands)
   Op2Usb  ◄──── USB bulk ────────────────┤
   ElmLinks ◄─── USB-serial · Bluetooth SPP / BLE · Wi-Fi TCP
          │
   adapter → OBD → car
```

The engine is unchanged; the Android-specific parts are small and self-contained:

- **`app/src/main/cpp/op2lib/`** — the vendored **[roffe/libj2534_openport2](https://github.com/roffe/libj2534_openport2)**
  library (Apache-2.0): its J2534 PassThru implementation and OpenPort 2.0 command protocol, built with
  `-DOP2_ANDROID_USB` so only its byte I/O is replaced by Android USB bulk transfers (the `op2_usb_*` hooks).
- **`app/src/main/cpp/op2_bus.h`** — drives that library's `PassThru*` API to move raw CAN frames; OWIS's own
  `isotp.h` / `tp20.h` run ISO-TP and VW TP 2.0 on top.
- **`app/src/main/java/com/owis/diag/usb/Op2Usb.kt`** — opens the adapter over the Android USB host API (bulk
  transfers on the CDC-data interface) and hands the bytes to native code.
- **`app/src/main/cpp/elm_bus.h`** + **`usb/ElmLinks.kt`** — ELM327 / STN: AT setup, headers and reply filter,
  flow control, multi-frame answers, `STPX` for long requests, K-line wake-up; the byte link is USB-serial
  (CH340 / FTDI / CP210x / PL2303), Bluetooth SPP, BLE GATT serial or Wi-Fi TCP.
- **`owis_jni.cpp`** — the JNI bridge: the engine runs in native code, USB I/O and log/live callbacks cross back to
  Kotlin.

K-line (996 / 986 / 955) is not available over the OpenPort 2.0 yet; an ELM327 / vLinker does the K-line init itself.

## PDK gearbox specialist

For the Panamera 970's PDK 3000 OWIS has its own screen: faults with repair hints and decoded freeze frames, live
shift-rod sensors, learned data, guided teach-in with every start condition, valve test, read-only backup and
analysis of dumps. Faults and teach-in also on the 911 991, 981, 718 and 918. See [docs/PDK.md](docs/PDK.md).

## AI access (MCP)

Turn on **⋮ → AI access** and an AI on the same Wi-Fi can use OWIS: check the car, read faults and live values,
run tests, routines, services and coding. It works with any MCP client (Claude Code, Claude Desktop, Cursor,
VS Code, LM Studio…) and with plain HTTP / OpenAPI. You choose: full control, ask on the phone before every
change, or read only. Setup: [docs/AI_ACCESS.md](docs/AI_ACCESS.md).

## Vehicle data (and coding keys)

Like desktop OWIS, the app **ships no vehicle data**. You build it once on a computer from your own licensed
installation (a double-click and about 15 minutes), copy it to the phone and tap **Import data folder**.

> ### 📖 [Step-by-step guide: build your vehicle data and `owis.keys`](docs/VEHICLE_DATA.md)

In short:

1. On a computer, download [OWIS](https://github.com/brstic/owis) and double-click **`Get-vehicle-data.bat`**
   (Windows) or **`get-vehicle-data.command`** (macOS); drag your `Projects-V` folder onto it.
2. Copy the `*.json` packs (and `owis.keys`, optional) from its `data` folder into one folder on the phone.
3. In the app, tap **Import data folder** and pick that folder.

Without data, the app explains what to add; without `owis.keys`, everything except coding writes works.

## Build

Ready-made APKs are on the [releases page](https://github.com/brstic/owis-android/releases). To build it yourself you
need Android Studio (or the command-line tools) with **NDK 27** and **CMake 3.22**.

```sh
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease      # signed when a keystore.properties (storeFile, storePassword, keyAlias,
                                    # keyPassword) sits next to settings.gradle.kts; never commit it
```

A build signed with a different key can't update an installed one: uninstall first (your `data` folder is removed
with it, so keep a copy of the packs and `owis.keys`).

The engine headers under `app/src/main/cpp/engine/` are vendored from the desktop repo; refresh them with
`tools/sync-engine.sh ../porsche-tool`.

## What is verified

- **Software, on an Android device:** the engine test suite builds with the NDK and **passes on-device** —
  scan, fault + freeze-frame decode, **coding writes** (`0x27` unlock + `0x2E`, wrong-key rejection, no-key
  handling), **K-line KWP2000 SecurityAccess**, **guided jobs** (PDK teach-in with its conditions), **VW TP 2.0**
  and live data, all against the built-in simulated car. Run it yourself:

  ```sh
  tools/run-engine-tests.sh <your G1>.json   # the simulated car is a Panamera 970, so a G1 pack -> "ALL ENGINE TESTS PASSED"
  ```

  The app itself also runs on-device (the screenshots above are a real, replayed session).
- **Hardware, bench-tested:** the engine was run against a **real Tactrix OpenPort 2.0** (firmware 1.17.4877) from a
  desktop over its serial port with `tools/op2-cli` (same engine + the same vendored `op2lib/op2.c`): the adapter
  opened, the 500 kbit/s CAN channel came up and the VIN request went out on the real hardware. The real firmware also
  accepts the **ISO 14230 (K-line) channel** (`ato4 10400` → `aro`), so the K-line path establishes its channel on the
  adapter; its init + exchange still need an old K-line car to confirm. On the bench there is no car, so no ECU answers.

  ```sh
  tools/op2-cli/build.sh                                   # builds ./op2-cli for macOS/Linux
  ./op2-cli /dev/cu.usbmodemXXXX <data-dir> probe          # or: detect | scan  (plug into the car's OBD port)
  ```
- **ELM327 / vLinker path, against an emulator:** `tools/elm-sim` is an ELM327 emulator in front of the simulated
  car, served on TCP like a Wi-Fi adapter. From the phone (ELM327 / vLinker ▸ Wi-Fi ▸ the computer's IP) the app
  set the adapter up, read the VIN (multi-frame), checked every unit, showed live data and ran a service reset —
  as an STN/vLinker (8-byte request via `STPX`) and as a cheap clone without `ATCRA` / `ATFCSH` / `STPX` (same
  check result; the 8-byte request refused with a clear message). TP 2.0 units are skipped over ELM, as expected.

  ```sh
  tools/elm-sim/run.sh 35000 --stn        # or --clone, or nothing for a plain ELM327 v1.5
  ```
- **On a car, over a vLinker (2026-12-03):** a Panamera 970 (model year 2010), phone app + vLinker. The app set the
  adapter up, read the VIN (KWP from the engine unit) and recognised the car, read faults with their recorded
  details from the airbag and parking-assistant units, read the engine unit's identification (KWP) and **cleared the
  parking assistant's fault memory**. That session found two bugs, fixed since: codes with only "not tested" status
  bits were listed as faults, and the Info tab flooded the log when a unit is a different version than the data.
- **On a car, over an OpenPort 2.0 (2026-12-05):** the same Panamera 970, phone app + Tactrix OpenPort 2.0 over
  USB-OTG. Covered: VIN and model detection, a **full check of the car** (20 units answering, 27 faults with their
  recorded details), **clear all** (every unit confirmed), identification and value reads, VW TP 2.0 queries, the
  Gateway's **security unlock** and a real **coding write**: the new 12 V battery was registered in the Gateway, and
  read back afterwards with the new values. Bugs that session found, fixed since:
  - the battery job used the newer battery record, which early 970 Gateways do not have. The job now picks the
    variant the fitted Gateway has before asking for values, and never writes a record the unit refuses to read.
  - a unit that answers with data belonging to no question (the parking assistant, right after a clear, replied
    `7F 3F 11` to everything) showed as "0 faults". It is now reported as "not read: the unit is confused".
  - the "Clearing…" spinner on the check screen stayed after clearing had finished.
- **Bluetooth ELM327, on the bench (2026-12-12):** a BLE ELM327 clone ("OBDII", ELM327 v1.5) powered on 12 V without
  a car: found in the app's search, connected over BLE, every AT setup command answered, and the missing car was
  reported as such (`CAN ERROR` → "The adapter sees no car" with **Read the car**), with no request storm.
- **Not yet verified on a car:** live data graphs, the other service jobs, and classic (SPP) Bluetooth adapters. Please report back with a recorded
  session.

## Safety and scope

- **Confirmations** before anything that moves, bleeds, lifts or writes, with a plain-language note of the hazard.
- **Coding keys are never guessed.** A key is only sent when the unit's own algorithm is known; a rejected key is never
  retried (a wrong key costs one of the unit's unlock attempts). Without `owis.keys` everything else still works.
- **Not offered, on purpose:** odometer changes, immobiliser / key learning / component protection, airbag crash
  data, high-voltage safety disable, engine calibration and other emissions-relevant changes, flashing.
- **Privacy:** reports and shared logs can hide the VIN (**More ▸ Hide the VIN in reports**). Nothing leaves the
  phone unless you share it.

## Reporting a problem

Open an [issue](https://github.com/brstic/owis-android/issues) with the car, the adapter and what you tapped, and
attach the session (**More ▸ Share logs & recordings**; hide the VIN first). A recorded session can be replayed
without the car, which is how most bugs get fixed.

## Credits

- Diagnostic engine: [OWIS](https://github.com/brstic/owis) (MIT).
- OpenPort 2.0 J2534 library: [roffe/libj2534_openport2](https://github.com/roffe/libj2534_openport2) (Apache-2.0),
  vendored under `app/src/main/cpp/op2lib/` with its `LICENSE` and `NOTICE`.
- USB-serial drivers for ELM327 / vLinker: [mik3y/usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT).
- Logo lettering: [Montserrat](https://github.com/JulietaUla/Montserrat) ExtraBold, SIL Open Font License 1.1
  (only the letters O, W, I, S are bundled; licence in `app/src/main/assets/licenses/`).

---

Not affiliated with or endorsed by Porsche AG; "Porsche" only names the compatible vehicles. Use at your own risk and
follow the workshop manual. MIT license (the vendored OpenPort 2.0 library is Apache-2.0).
