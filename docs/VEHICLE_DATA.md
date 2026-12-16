# Your vehicle data — step by step

OWIS for Android **ships no Porsche data**. It reads its vehicle data from files you build yourself, once, on a
computer, from your **own licensed** installation of the manufacturer's diagnostic software. This page walks you
through it. It takes about 15 minutes, most of it waiting.

You end up with:

| File | What it is | Needed? |
|---|---|---|
| `G1.json`, `9x7.json`, … | one **vehicle data pack** per car line (control units, functions, fault texts, service jobs) | **Yes** |
| `owis.keys` | the **coding key file**, unlocks coding writes | No — everything else works without it |

---

## What you need

- A **computer** (Windows, macOS or Linux). The phone can't build the data itself.
- Access to your **own installation** of the diagnostic software. You need its `Projects-V` folder, e.g.
  `C:\PIWIS\PIDT\Projects-V`. For **older cars** (996 / 986, 997 / 987, Cayenne 955 / 957) you also need
  the `PIDT_MIG\Projects-V` folder.
- **Python 3**: [python.org/downloads](https://www.python.org/downloads/). On Windows, tick
  **"Add python.exe to PATH"** in the installer.
- The desktop **OWIS** repository, which has the build tools: on
  [github.com/brstic/owis](https://github.com/brstic/owis) click **Code → Download ZIP** and unzip it.

---

## Step 1 — Build the vehicle data (on the computer)

**Windows:** in the unzipped OWIS folder, double-click **`Get-vehicle-data.bat`**.
**macOS:** double-click **`get-vehicle-data.command`** (first time: right-click → Open).

When it asks for the `Projects-V` folder, **drag that folder onto the window** and press **Enter**. If a
`PIDT_MIG` folder sits next to it, the older cars are picked up automatically.

It then builds one pack per car line it finds and prints a line for each, e.g.:

```
== 9x7 911 (997) / Boxster, Cayman (987) 2005-2012
   -> data/9x7.json  (37 control units, 3372 functions, 1.3 MB, 0 texts not translated)
```

When it's done, the packs are in the **`data`** folder inside the OWIS folder.

<details>
<summary>Prefer the command line / Linux?</summary>

```sh
python3 tools/build_data.py "/path/to/PIDT/Projects-V" "/path/to/PIDT_MIG/Projects-V" --out ./data
python3 tools/build_data.py "/path/to/PIDT/Projects-V" --out ./data G1 9x7     # only some lines
```
</details>

**English names.** The packs use the **same English names your diagnostic software shows**, read from its own
English text export (a German installation has one too). The script fetches the small reader for it
(`javaobj-py3`) by itself the first time. If that isn't possible, it says so and uses a built-in translation.

---

## Step 2 — Copy the files to the phone

Copy the **`*.json`** files from the `data` folder (and `owis.keys`, if you built it) to the phone, all **into one
folder** (or zip them into one `.zip`), for example `Download/owis`. Any of these works:

- a USB cable (the phone shows up as a drive),
- Google Drive / OneDrive / email to yourself, then save the files on the phone,
- `adb push data/ /sdcard/Download/owis/`.

You only need the packs for your own cars, e.g. just `9x7.json` for a 997.

> Don't copy files ending in **`_de.json`** — those are untranslated working copies. The app skips them anyway.

---

## Step 3 — Import in the app

1. Open **OWIS**.
2. Tap **Import vehicle data** on the home screen (it's there when the app has no data yet). Later: **⋮ → Import vehicle data**.
3. Pick one of three ways:
   - **Download link**: paste a link to a `.zip`, a `.json` pack or `owis.keys` and tap **Download and import**.
     Google Drive, Dropbox, OneDrive and GitHub share links work as they are. A link on the clipboard is filled in
     for you. The link must start with `https://`.
   - **Choose files**: pick a `.zip`, the `.json` packs and `owis.keys` (several at once).
   - **Choose a folder**: pick the folder from Step 2, then **Use this folder → Allow**.

Even quicker: open a `.zip`, `.json` or `owis.keys` (an email attachment, a download) and choose **OWIS**, or share
it to OWIS. It's imported right away.

OWIS recognises the files by their content, not their names: `G1 (1).json`, a folder inside the zip, a zip inside
the zip, a `.gz`, all fine. German working copies (`_de.json`) and other files are skipped.

The app says what it imported, e.g. **"Imported 2 model lines (9x7, E1) and owis.keys"**. Connect the adapter. OWIS
reads the VIN and opens the right pack by itself.

To update later, build again and import again. Packs of the same model line are replaced.

---

## Optional — coding keys (`owis.keys`)

Without `owis.keys`, **everything works except coding writes** (and the few tests that need an unlock). The app
tells you so clearly when it gets to one.

`owis.keys` is built on the computer from your own installation too, with the tools in the desktop repo. Follow
**[`tools/seedkey/README.md`](https://github.com/brstic/owis/blob/main/tools/seedkey/README.md)** there, then
copy `owis.keys` next to the `*.json` packs and import the folder as in Step 3.

Keys are never guessed. A key is only sent when the unit's own algorithm is known, and a rejected key is never
retried, because a wrong key costs one of the unit's unlock attempts.

---

## Troubleshooting

| You see | Do this |
|---|---|
| `Python 3 is required` | Install Python 3 (tick *Add to PATH* on Windows) and run the script again. |
| `Tip: for the exact English names ... pip install javaobj-py3` | Run that one command, then the script again (otherwise the built-in translation is used). |
| `Built 0 vehicle line(s)` | Wrong folder. Pick the folder named **`Projects-V`** itself — the one with sub-folders like `G1`, `992`, `9x1`. |
| Your 996 / 997 / Cayenne 955 is missing | Point it at `PIDT_MIG\Projects-V` too (the script does it automatically when the two sit side by side). |
| `No vehicle data (.json) or owis.keys found there` | Wrong folder, file or link: it holds no packs and no `owis.keys`. |
| `That link opened a web page, not a file` | The link isn't shared publicly, or it's a page about the file. Share it as "anyone with the link", or use a direct download link. |
| `Use an https:// link` | Android blocks plain `http://` downloads. Use an `https://` link, or copy the files over. |
| The app shows the wrong car | **⋮ → Choose the model line** and pick it by hand. |
| Coding says no key | `owis.keys` is missing, or that unit's algorithm isn't in it. Everything else still works. |

**Advanced:** you can also put the files directly into
`Android/data/com.owis.diag/files/data/` (e.g. `adb push 9x7.json /sdcard/Android/data/com.owis.diag/files/data/`).

---

**Never share** your packs or `owis.keys`. They come from your licensed installation and are for your own use.
