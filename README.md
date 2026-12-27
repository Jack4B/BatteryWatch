<div align="center">

<img src="docs/images/icon.png" width="96" alt="">

# BatteryWatch (Strażnik Baterii)

**Find out which apps drain your battery, limit them with one tap, and undo it any time.**

[![Latest release](https://img.shields.io/github/v/release/Jack4B/BatteryWatch)](../../releases/latest)
[![CI](../../actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

🇬🇧 English · 🇵🇱 [Polski](README.pl.md)

### [⬇ Download the APK](../../releases/latest)

</div>

BatteryWatch reads the same data Android uses (`dumpsys batterystats` and others), names the apps that keep your phone awake,
and explains why. No ads, no trackers, no internet permission. The interface is in English and Polish.

## Screenshots

<table>
<tr>
<td align="center"><img src="docs/screenshots/overview.png" width="240" alt="Overview screen with the battery card and top suspects"><br><b>Overview</b></td>
<td align="center"><img src="docs/screenshots/suspects.png" width="240" alt="List of suspects with scores"><br><b>Suspects</b></td>
<td align="center"><img src="docs/screenshots/app.png" width="240" alt="App card with the reasons for its score"><br><b>App card</b></td>
</tr>
<tr>
<td align="center"><img src="docs/screenshots/manage.png" width="240" alt="Manage screen with the change history and undo"><br><b>Changes and undo</b></td>
<td align="center"><img src="docs/screenshots/charging.png" width="240" alt="Summary of a charging session"><br><b>Charging</b></td>
<td align="center"><img src="docs/screenshots/history.png" width="240" alt="Charts of battery level and temperature"><br><b>History</b></td>
</tr>
</table>

<sub>Sample data, not a real phone.</sub>

## How this version differs from the original

This is a separate version of [BatteryWatch by FoxSoftware](https://github.com/FoxSoftware-code/BatteryWatch), developed from version 1.4.2.
The battery statistics reader, charging monitor, history and repair plan come from the original. This version adds:

| | Original 1.4.2 | This version |
|---|---|---|
| **Which app is to blame** | findings and data tables | every app scored **0–100**, with reasons in plain words |
| **Data sources** | `batterystats`, `cpuinfo` | also wakelocks, alarms, background jobs, services, Doze and standby buckets |
| **Limiting apps** | one app at a time, one level | two ready profiles, several apps at once, separate switches on the app card |
| **Undo** | one change at a time | also a whole app or everything; the state is read before and checked after each change |
| **Protected apps** | launcher, keyboards, phone, SMS, accessibility, watch and car apps reported by the system | also the alarm clock, Shizuku, phone makers' battery managers, and known watch and car apps the system doesn't report |
| **Updates** | manual | in the background from GitHub, through Shizuku |
| **Setup** | "Missing permissions" banner | step-by-step screen |
| **Report for AI** | none | your data with ready instructions, to paste into any AI assistant |
| **Preset from AI** | none | paste the answer, select what to change, apply; a backup is made first |
| **Notifications** | alerts while charging | also drain, temperature, nights and settings changed outside the app |
| **Reporting a problem** | by hand | report prepared in the app, personal data removed |
| **Android 12–15** | no per-app battery use | works |

The full list is in the [changelog](CHANGELOG.md).

> [!IMPORTANT]
> This version is signed with a different key, so it can't be installed over the original.
> Uninstall the original first. This deletes its history.

## What's inside

- **Overview**: level, current, power and temperature now, the last 24 hours with an estimate of how long the battery will last, the three biggest suspects, the processes using the most CPU, and an optional floating overlay.
- **Diagnosis**: suspects with scores, a repair plan with the estimated gain in %/h, and detailed data with CSV export.
- **Manage**: every change with undo, phone settings that affect the battery, and apps to leave alone.
- **Charging**: runs only while plugged in. Rate, power, temperature, estimated battery capacity, and alerts at 80–100% or when the phone overheats.
- **History**: one sample every 15 minutes, kept for 30 days, with separate drain rates for screen on and screen off, and a chart of recent nights.
- **Notifications**: fast drain with the screen off, a hot phone, a battery that won't last until morning, a setting changed outside the app, and a night summary. Each can be turned off.

## Installation

You need Android 12 or newer.

1. Download the **`.apk`** from [Releases](../../releases/latest) and install it. Play Protect may warn you, as it does for apps from outside the Play Store.
2. Install [Shizuku](https://shizuku.rikka.app/) and start it through Wireless debugging. No computer needed.
3. Open BatteryWatch. The **Setup** screen leads you through the rest.

> [!TIP]
> **OnePlus, OPPO, realme:** first turn on **"Disable permission monitoring"** in Developer options, otherwise the system rejects the permissions.

Prefer a computer? Run [`setup_permissions.sh`](setup_permissions.sh) over ADB instead of steps 2 and 3. Without Shizuku, the app opens the system
settings page and you limit the app yourself, and there are no background updates.

## Questions

**Is it safe?**
Before every change the app saves the previous state, and it changes nothing if it can't read that state. It never limits the launcher, keyboards,
phone, SMS, accessibility services, watch apps or core system parts. [More about security](docs/DETAILS.md#security).

**How does it update without an internet permission?**
A separate process started by Shizuku downloads the file, only from GitHub. You can turn this off under **Settings → Updates**.
[How it works](docs/DETAILS.md#updates).

**How do I ask an AI for advice?**
Open **Diagnosis → Repair plan → Report for AI**, then copy the report or share it with an assistant such as Claude, ChatGPT or Gemini.
The app sends nothing by itself. [What the report contains](docs/DETAILS.md#report-for-ai).
The answer ends with a preset: copy it, tap **Load preset**, check the list and apply. [How presets work](docs/DETAILS.md#preset-from-ai).

**What does "Fast drain" mean?**
The phone loses more than 1.5% per hour with the screen off. It rates battery use since the last charge, not the condition of the battery.

**Something is missing on my phone.**
Check the Setup screen first. If that doesn't help, open **Settings → Help**: the app prepares a report that you can read and copy.

## For developers

[How it works](docs/DETAILS.md): scoring, permissions, restrictions, security, project structure, tests and building from source.

```bash
./gradlew testDebugUnitTest lint assembleDebug
```

## Credits and license

Based on [BatteryWatch](https://github.com/FoxSoftware-code/BatteryWatch) by Piotr Foks (FoxSoftware). [MIT](LICENSE) license.
