<p align="center">
  <img src="assets/owis-banner.png" alt="OWIS" width="100%">
</p>

<h1 align="center">OWIS for Android</h1>

<p align="center">
  <b>Open Workshop Information System — Porsche diagnostics on your phone.</b><br>
  The same engine as desktop <a href="https://github.com/brstic/owis">OWIS</a>, over a Tactrix OpenPort 2.0 and a USB-OTG cable.
</p>

<p align="center">
  <img alt="platform" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84">
  <img alt="adapter" src="https://img.shields.io/badge/adapter-OpenPort%202.0-38E8B0">
  <img alt="license" src="https://img.shields.io/badge/license-MIT-5BC8FF">
</p>

---

> ⚠️ **Development preview.** Tested from the phone on a Panamera 970, over a vLinker and over an OpenPort 2.0:
> VIN, a full check of the car, clearing faults, value reads and a coding write (battery registration). Live data and
> most service jobs are not yet confirmed on a car. Try it and report back with the session log (More ▸ Share logs & recordings).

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
- **Reports** — printable HTML scan report with optional VIN redaction, shareable from the app.
- **Record / replay** — record a session to a `.ptrace` file and replay it later without the car.
- UDS & KWP2000 over ISO-TP (11/29-bit CAN) and VW TP 2.0 for the units behind the gateway, all in user space on
  top of raw CAN frames.

13 Porsche lines, Panamera 970 to Taycan — the same coverage as desktop OWIS.

## How it works

```
  Jetpack Compose UI  (Kotlin)
          │
   MainViewModel ──► Native (JNI)  ──►  libowis.so
          │                               │  engine/*.h  (scan, jobs, coding, ISO-TP, TP 2.0)
          │                               │  op2_bus.h   (OpenPort 2.0 transport)
   Op2Usb (CDC-ACM) ◄───── USB bulk ──────┘  reads/writes raw CAN frames
          │
   USB-OTG → Tactrix OpenPort 2.0 → OBD → car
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

## Vehicle data (and coding keys)

Like desktop OWIS, the app **ships no vehicle data**. Build it once on a PC from your own licensed installation and
copy it to the phone:

1. On a PC, in the [OWIS](https://github.com/brstic/owis) repo, run `build_data.py` to produce the `data/` folder,
   and `tools/seedkey` + `build_keyfile.py` to produce `owis.keys` (coding; optional).
2. Copy the `*.json` packs and `owis.keys` into one folder on the phone.
3. In the app, **Import data folder** and pick it (or push the files to
   `Android/data/com.owis.diag/files/data/` directly).

Without data, the app explains what to add; without `owis.keys`, everything except coding writes works.

## Build

Needs Android Studio (or the command-line tools) with **NDK 27** and **CMake 3.22**.

```sh
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

The engine headers under `app/src/main/cpp/engine/` are vendored from the desktop repo; refresh them with
`tools/sync-engine.sh ../porsche-tool`.

## What is verified

- **Software, on an Android device:** the engine test suite builds with the NDK and **passes on-device** —
  scan, fault + freeze-frame decode, **coding writes** (`0x27` unlock + `0x2E`, wrong-key rejection, no-key
  handling), **K-line KWP2000 SecurityAccess**, **guided jobs** (PDK teach-in with its conditions), **VW TP 2.0**
  and live data, all against the built-in simulated car. Run it yourself:

  ```sh
  tools/run-engine-tests.sh <your data pack>.json      # on a connected device/emulator -> "ALL ENGINE TESTS PASSED"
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
- **Not yet verified on a car:** live data graphs and the other service jobs. Please report back with a recorded
  session.

## Hardware

- A **Tactrix OpenPort 2.0** (VID `0403`, PID `CC4B/CC4C/CC4D`) with a **USB-OTG** cable, or
- a **vLinker** / **OBDLink** / **ELM327** over USB-OTG, Bluetooth or Wi-Fi.
- Ignition on, engine off, a battery charger recommended.

## Credits

- Diagnostic engine: [OWIS](https://github.com/brstic/owis) (MIT).
- OpenPort 2.0 J2534 library: [roffe/libj2534_openport2](https://github.com/roffe/libj2534_openport2) (Apache-2.0),
  vendored under `app/src/main/cpp/op2lib/` with its `LICENSE` and `NOTICE`.
- USB-serial drivers for ELM327 / vLinker: [mik3y/usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT).

---

Not affiliated with or endorsed by Porsche AG; "Porsche" only names the compatible vehicles. Use at your own risk and
follow the workshop manual. MIT license (the vendored OpenPort 2.0 library is Apache-2.0).
