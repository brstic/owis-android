# AI access — let an AI diagnose the car through OWIS

OWIS can let an AI on a computer on the **same Wi-Fi** use the app the way you do: check the whole car, read
faults with their freeze frames, read and record live values, run actuator tests, routines and service
procedures, read and write coding, clear faults. It works with any AI client that speaks
[MCP](https://modelcontextprotocol.io) (Claude Code, Claude Desktop, Cursor, VS Code, LM Studio, …), and with
anything else that can make HTTP calls.

## Turn it on

1. On the phone: **⋮ → AI access → On**.
2. Choose what the AI may do:
   - **Full control**: it reads, writes, clears faults and runs routines and services by itself.
   - **Ask on the phone**: it reads by itself; every change waits for your **Allow** on the phone.
   - **Read only**: faults and values only; it cannot change anything.
3. Tap **Copy setup for the AI** and paste it to the AI or into its settings. It holds the address
   (e.g. `http://192.168.1.198:8484/mcp`) and the pairing code.

The phone and the computer must be on the same network. With no Wi-Fi around (in a garage), turn on the
phone's hotspot and join it with the computer.

While AI access is on, the phone stays awake and reachable (a notification shows it). Turn it off when you are done.

## Connect your AI

**Claude Code**

```
claude mcp add --transport http owis http://<phone-ip>:8484/mcp --header "Authorization: Bearer <code>"
```

**Claude Desktop** (`claude_desktop_config.json`), through the `mcp-remote` bridge:

```json
"mcpServers": {
  "owis": { "command": "npx", "args": ["-y", "mcp-remote", "http://<phone-ip>:8484/mcp", "--allow-http",
            "--header", "Authorization: Bearer <code>"] }
}
```

**Cursor, VS Code, LM Studio and other clients with HTTP MCP** (`mcp.json`):

```json
"owis": { "url": "http://<phone-ip>:8484/mcp", "headers": { "Authorization": "Bearer <code>" } }
```

**Any other AI or script**: plain HTTP and JSON, same header.

| | |
|---|---|
| `GET /tools` | the tools with their JSON schemas |
| `POST /call/<tool>` | JSON arguments in, `{ok, result}` out |
| `GET /openapi.json` | OpenAPI 3.1 for function calling (local models, agents) |
| `GET /guide` | what OWIS can and cannot do (Markdown) |

```
curl -H "Authorization: Bearer <code>" -X POST http://<phone-ip>:8484/call/full_scan -d '{}'
```

The phone also announces itself on the network as `_owis._tcp` (port 8484), so tools can find it.

## Then just ask

> Connect to the car through OWIS and find out why the check-engine light is on.

The AI reads a guide when it connects: what OWIS can and cannot do, the order of work and the safety rules.
MCP clients also get two ready prompts, **diagnose** and **health_check**.

## The tools

| Tool | What it does |
|---|---|
| `status` | app, data, adapter, car, AI access level |
| `connect` / `disconnect` / `demo_mode` | adapter link (as chosen in the app), or the simulated car |
| `list_vehicle_lines` / `choose_vehicle_line` / `read_vin` | model line data |
| `full_scan` | every unit: identification, faults, freeze frames |
| `list_units` / `read_unit` | units of the car, one unit in detail |
| `clear_faults` / `clear_all_faults` | clear fault memory (one unit / all) |
| `list_functions` / `function_inputs` | what a unit offers, what a function asks for (with its safety note) |
| `read_values` / `sample_live` | read values once / record them over time |
| `run_function` | actuator test, routine, coding / adaptation write, any read |
| `list_service_jobs` / `service_job_inputs` / `run_service_job` | guided service procedures |
| `pdk_diagnose`, `pdk_learned_data`, `pdk_live`, `pdk_clutch_pressure` | the PDK gearbox in detail (Panamera 970) |
| `pdk_teach_in`, `pdk_valve_test`, `pdk_backup` | gearbox teach-in, valve test, read-only backup |
| `stop`, `get_log`, `get_report`, `import_vehicle_data`, `owis_guide` | |

What OWIS does not do stays out for the AI too: immobiliser and keys, component protection, odometer, airbag
crash data, disabling high-voltage safety, engine calibration, flashing, writing memory.

## Security

- Every request needs the pairing code. **New pairing code** on the AI access screen locks out the old one.
- The server only listens while AI access is on, and only on your local network. Don't turn it on in public Wi-Fi.
- Everything the AI does shows up on the phone (status line, session log, **Last requests**), and goes into the
  session log and recording like your own actions.
