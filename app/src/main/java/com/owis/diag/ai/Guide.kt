package com.owis.diag.ai

/** What an AI needs to know to use OWIS well: given to MCP clients at connect, and served at /guide. */
object Guide {
    val instructions = """
OWIS is Porsche dealer-level diagnostics (built from the owner's PIWIS data) running on an Android phone that is
connected to the car with an OBD adapter. These tools act on a REAL CAR. Start with status, read owis_guide once,
then: connect → full_scan → read faults → list_functions / read_values / sample_live to find the cause → explain
it to the person. Before anything that moves, writes or clears (run_function A/R/W, run_service_job, clear_*),
tell the person what will happen and what the car must be like (engine off/on, standing, secured), and only go on
when they agree. Never guess coding values; read the current value first and write only a value you know is right.
""".trim()

    val text = """
# OWIS for AI — what it can and cannot do

OWIS is a Porsche diagnostic app on the owner's Android phone. The data (control units, faults, live values, tests,
routines, coding, service procedures) is built from the owner's own PIWIS installation, with the names PIWIS shows.
The phone talks to the car through an OBD adapter. **Everything you call acts on a real car.**

## Model lines
Up to 13 lines: 9x6 (996/986), 9x7 (997/987), 9x1 (991/981/718), 992, CS1 (Clubsport race cars), E1
(Cayenne 9PA), E2 (Cayenne 92A), E3 (Cayenne 9Y0), G1 (Panamera 970), G2 (Panamera 971), J1 (Taycan),
Cajun (Macan 95B), 918S (918 Spyder). `list_vehicle_lines` shows which are on this phone. `connect` reads the VIN and
loads the right one; `choose_vehicle_line` loads one by hand.

## Adapters and reach
- **OpenPort 2.0** (USB): reaches every unit, including those behind the gateway, CAN and K-line.
- **ELM327 / vLinker** (Bluetooth, Bluetooth LE, Wi-Fi, USB): reaches the units on the diagnostic CAN and the
  K-line (engine, gearbox, ABS/PSM, airbag, …). Units behind the gateway (doors, seats, comfort) may not answer.
- A unit that "does not answer" may simply not be fitted, or be out of the adapter's reach.

## The order of work
1. `status` — is the app open, an adapter connected, a car found, what may you do (AI access level).
2. `connect` — ignition on (engine off unless you need it running). It reads the VIN and loads the data.
3. `full_scan` — every unit: identification, faults with status (active now / stored) and freeze-frame data.
4. Work on a unit: `read_unit`, `list_functions`, `read_values` (once), `sample_live` (a series over time).
5. Explain what you found: the likely cause with your confidence, what to check mechanically, what to replace.
6. Only then, with the person's agreement: tests, routines, coding, clearing faults, service procedures.
7. After a repair: `clear_faults` / `clear_all_faults`, then check again (and a test drive where it matters).

## Function categories (list_functions)
- **L** live value (read) · **I** identification (read) · **C** coding / adaptation value (read)
- **W** coding / adaptation write · **A** actuator test (something moves or switches) · **R** routine / basic setting
- Reads go through `read_values` / `sample_live`; everything goes through `run_function`.
- `function_inputs` shows what a function asks for (choices with their values, ranges, units) and a **safety
  note** when one applies. Pass the values in `inputs`, in that order.
- C and W share a name: read the C first, change one thing, write it with the W, read the C again.
- A unit may exist in several versions behind one address (e.g. hybrid and V8 engine units); OWIS finds the fitted
  version and lists only its functions. A value "not offered by this unit version" is normal, not a fault.

## Service procedures (list_service_jobs)
PIWIS maintenance procedures: service interval reset, brake bleeding, calibrations, teach-ins, … Each has a
**note** with its conditions and safety points — read it out to the person before `run_service_job`. Some ask for
values (`service_job_inputs`).

## PDK gearbox (Panamera 970 PDK 3000; faults and teach-in also on 991, 981, 718, 918)
For anything about the PDK prefer the **pdk_** tools over the generic ones:
1. `pdk_diagnose`: faults with a repair hint and decoded freeze frames.
2. `pdk_learned_data`: what is learned and which teach-in is missing (P1870 rods, P1871 clutches, P1872 hydraulics).
3. `pdk_live`: rod sensors while the person shifts. Duty outside 8..92 % or a rod that jumps = sensor or wiring.
   A learned end position is 6..12 mm on each side, neutral within 1.5 mm.
4. `pdk_teach_in`: only after the mechanical fault is fixed and with the person's agreement.
`pdk_backup` leaves the control unit in its programming mode: tell the person to switch the ignition off for 10 s.

## Results and the log
- Calls that talk to the car return `log`: the requests and answers, with refusals and their reason
  (e.g. "conditions not correct", "security access denied"). `get_log` gives more.
- A unit's answer "conditions not correct" usually means the car is not in the state the function needs (engine
  must be off/on, speed 0, temperature, gear in P…).
- Coding writes need the coding keys file (owis.keys, `status.coding_keys` > 0). The unit's own key is used; if the
  unit rejects the key, stop and tell the person — do not retry.
- Long routines may run until they end or until `stop`.

## Not in OWIS (by design — do not try to work around it)
- Immobiliser, key learning, KESSY, component protection, anti-theft.
- Odometer / mileage changes.
- Airbag crash data reset.
- Disabling high-voltage safety functions (hybrid / Taycan).
- Engine calibration data (maps), emissions-relevant writes.
- Software flashing / programming, writing memory, security-access commands by hand. (Memory is read only by the
  pdk_ tools, at known places of the PDK 3000.)
- No raw "send these bytes" tool: everything goes through the functions PIWIS defines.

## Access levels (set by the owner on the phone)
- **Full control**: all tools work directly.
- **Ask on the phone**: changes wait until the person taps Allow on the phone (up to 2 minutes).
- **Read only**: changes are refused; reading works.

## Safety, always
You are working on someone's car, sometimes with people near it. Before a test, routine, write or service:
say what will move or change, the conditions (engine off/running, car standing and secured, nobody under it,
hands clear), and wait for a yes. Airbag, brakes, parking brake, suspension, steering and high-voltage work carry
extra risk — follow the safety note. When unsure, read and explain instead of acting.
""".trim()

    /** MCP prompts: ready-made starts for a diagnosis. */
    val prompts = mapOf(
        "diagnose" to ("Find out what is wrong with the car" to """
Diagnose this Porsche with the OWIS tools. Read owis_guide first. Check status, connect if needed, run full_scan,
then look at every unit with faults: the fault texts, active or stored, freeze frames. Read the live values that
matter for those faults (sample_live when values change over time). Tell me the most likely causes with a
percentage each, what to check by hand to confirm, and which parts are likely needed. Do not clear faults, run
tests, routines or writes without asking me first.""".trim()),
        "health_check" to ("Quick health check" to """
Do a quick health check of this Porsche with the OWIS tools: status, connect, full_scan. Summarise per unit what
is fine and what has faults (active now or stored), and what deserves attention. Change nothing.""".trim()),
    )
}
