# BatteryWatch (Strażnik Baterii)

🇬🇧 English · 🇵🇱 [Polski](README.pl.md)

[![CI](../../actions/workflows/ci.yml/badge.svg)](../../actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/Jack4B/BatteryWatch)](../../releases/latest)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

An Android app that shows **what is really draining your battery** and helps you fix it.
It reads the same data the system uses (`dumpsys batterystats`, `dumpsys cpuinfo`),
turns it into a readable diagnosis and suggests concrete fixes. Every fix can be undone.

> **No internet permission.** The only network connection is the optional [update](#updates), made by Shizuku. All measurements and history stay on your phone. No ads, no trackers.

> The interface is available in **English** and **Polish** and follows the system language.
> On Android 13+ you can also pick it per app: Settings → Apps → BatteryWatch → Language.

## Screenshots

<table>
<tr><th align="center">Overview</th><th align="center">Suspects</th><th align="center">App card</th><th align="center">Manage</th><th align="center">Setup</th></tr>
<tr><td><img src="docs/screenshots/overview.png" width="160" alt="Overview"></td><td><img src="docs/screenshots/suspects.png" width="160" alt="Suspects"></td><td><img src="docs/screenshots/app.png" width="160" alt="App card"></td><td><img src="docs/screenshots/manage.png" width="160" alt="Manage"></td><td><img src="docs/screenshots/setup.png" width="160" alt="Setup"></td></tr>
</table>

## Features

| Tab | What it shows |
|---|---|
| **Overview** | "Battery right now": level, current (mA), power (W), temperature, Doze state and Shizuku status. Below it the three biggest **suspects** (tap one to open its card), the current chart, the processes using the most CPU (live list needs Shizuku; without it, apps by battery use since the last charge) and the optional **floating overlay** with mA, W and °C over other apps. Refreshes only while the screen is open. |
| **Diagnosis** | Three pages. **Suspects**: apps scored 0–100 by how much they keep the phone from saving battery, with the reasons in plain words. **Repair plan**: numbered steps with the estimated gain in %/h, one-tap fixes and a before/after comparison with the previous charge cycle. **Data**: apps, wakelocks, wakeups, network and foreground services, with CSV export. |
| **Manage** | Every change made in the app, grouped by app, with undo for one app or for everything. Also auto-brightness, screen timeout, background Wi-Fi/Bluetooth scanning, and the list of apps you chose to leave alone. |
| **Charging** | A monitor that runs only while plugged in and starts automatically when you connect a charger. Every 10 s it records level, current, voltage, power, temperature and screen state. For each session it computes the rate in %/h, time to 80% and 100%, mAh added and estimated battery capacity, peak and average power, and time above 40 °C. It detects thermal throttling and charging pauses. Includes charts, 30-day history and alerts for charge thresholds (80/85/90/100%) and overheating. |
| **History** | A sample every 15 minutes (WorkManager, no permanent background service), kept for 30 days. Separate drain rates for screen off and screen on, time-based charts of level and temperature, and a per-day summary: battery used, screen-on time, charges and max temperature. |

### How the suspect score works

The score is a sum of six parts. The same data always gives the same score. A source that isn't available counts as zero and is
shown as "no data", so without Shizuku a score can be too low but never too high.

| Part | Points | Full points at |
|---|---|---|
| Screen-off drain | 35 | 0.5% of the battery per hour |
| Wakelocks | 20 | 10% of the screen-off time |
| Wake-up alarms | 15 | 12 per hour |
| Background jobs | 10 | 20 per hour; repeated timeouts, failures or crashes give at least 6 |
| CPU now | 10 | 15% |
| Battery optimization exception | 10 | only when the other parts add up to 15 or more |

60 and above is high risk, 30 and above is medium. Apps below 10 are not listed.

### Restricting apps

An app's card offers two profiles and separate switches. The batch dialog on the Suspects page uses the same profiles.

| Profile | What it does |
|---|---|
| **Safe background restriction** | `RUN_ANY_IN_BACKGROUND` off, standby bucket *rare* |
| **Strong restriction + force stop** | also removes the Doze exception, turns `RUN_IN_BACKGROUND` off, sets bucket *restricted* and stops the app |

- The state from before a change is read first. If it can't be read, nothing is changed, because it couldn't be undone.
- Each step has its own entry in the change history, and success is checked by reading the state again.
- The app never restricts the launcher, keyboards, the default phone and SMS apps, accessibility services, watch, band and
  Android Auto companions, the app with the next alarm, Shizuku, or core system and manufacturer services.

## Requirements

- Android 12 (API 31) or newer. Developed and tested on a **OnePlus CPH2609 running Android 16**. On other phones some data may be missing or formatted differently. Please [report it](../../issues).
- A computer with [ADB](https://developer.android.com/tools/adb), and USB or wireless debugging enabled on the phone.
- Optional: [Shizuku](https://shizuku.rikka.app/) for actions that need shell privileges.

## Installation

### Download

Get the signed APK from [**Releases**](../../releases/latest), install it, then grant the permissions (see below).

> Download the **`.apk`** file from *Assets*, not "Source code (zip)"; the source archive can't be installed.
> **"There was a problem parsing the package"** usually means Android older than 12 or an incomplete download.
> The **Play Protect** warning appears for every app installed outside the Play Store; it is not a detected threat.

From version 1.4.1 on, Release APKs are built by GitHub Actions from a tagged commit and come with a SHA-256 checksum and a
[build provenance attestation](../../attestations). You can check that a file was built from this repository:

```bash
gh attestation verify BatteryWatch-*.apk --repo Jack4B/BatteryWatch
```

### Build from source

```bash
# JDK 17+ (e.g. the one bundled with Android Studio) and the Android SDK
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Grant permissions

```bash
./setup_permissions.sh
```

Battery data on Android is protected by system permissions that a normal app cannot request.
[`setup_permissions.sh`](setup_permissions.sh) grants them once over ADB:

| Permission | Why |
|---|---|
| `DUMP`, `BATTERY_STATS`, `PACKAGE_USAGE_STATS` | read `dumpsys batterystats` and `cpuinfo` |
| `WRITE_SECURE_SETTINGS`, `WRITE_SETTINGS` | actions: brightness, screen timeout, Wi-Fi/BT scanning |
| `POST_NOTIFICATIONS` | charging monitor notifications |
| `INTERACT_ACROSS_USERS` | names of apps in Private Space or a work profile (optional; without it they show as UID numbers) |
| `SYSTEM_ALERT_WINDOW` | floating overlay (optional; the app can also ask for it) |
| battery optimization exemption | start the charging monitor from the background when a charger is connected |

The permissions survive reboots. You only need to grant them again after uninstalling the app.

> **OnePlus / OPPO / realme:** before running the script, enable
> **"Disable permission monitoring"** in Developer options. Without it the system rejects the ADB commands.
> You can turn the switch back off afterwards.

#### Without a computer: Shizuku

[Shizuku](https://shizuku.rikka.app/) can be started on the phone itself through **Wireless debugging**
(Developer options), no computer needed. The **Setup** screen (key icon at the top) leads you through it: install Shizuku,
start it, allow access, then **"Grant via Shizuku"**. The app runs the same commands as `setup_permissions.sh` through Shizuku. The permissions
stay after Shizuku is stopped and after a reboot. Even before that, while Shizuku is running, Diagnosis reads
`dumpsys batterystats` through it, so it works without the `DUMP` permission. The OnePlus / OPPO / realme note
above applies here as well.

### Shizuku (optional)

While [Shizuku](https://shizuku.rikka.app/) is running, the app can also:

- restrict and stop apps directly (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`) and undo it;
  without Shizuku it opens that app's settings page and you make the change yourself,
- read standby buckets and live CPU use for the suspect score, and show the live **top processes** list. Android doesn't let
  regular apps read `dumpsys cpuinfo`, even with the `DUMP` permission.

### Updates

With Shizuku running, the app checks this repository's [Releases](../../releases) twice a day, downloads a newer version over
an unmetered network and installs it in the background. It waits while you are using the app or a charge is being recorded. You can check
at once, or turn it off, under **Manage → Updates**. Without Shizuku the app makes no network connection at all.

- The app itself has no `INTERNET` permission. A separate process started by Shizuku downloads the file
  ([`UpdateFetcher.kt`](app/src/main/java/pl/foxsoftware/batterywatch/update/UpdateFetcher.kt)), only over HTTPS and only from GitHub.
- The request carries no data about you or your phone. GitHub sees your IP address, as with any download.
- Before installing, the app checks the SHA-256 sum, package name and version. Android rejects a file signed with a different key.

## Project structure

```
app/src/main/java/pl/foxsoftware/batterywatch/
├── data/       device readers, history and charging session databases
│   ├── dumps/  parsers for dumpsys power, deviceidle, alarm, jobscheduler, activity
│   └── diag/   diagnostics log, crash file, removal of personal data, bug report
├── domain/     diagnosis rules (FindingsEngine), DrainSuspectsEngine, protection rules, changes and undo
├── state/      state shared by all screens: permissions, analysis, actions, messages
├── update/     background updates through Shizuku
├── charging/   charging monitor service and its automatic start
├── overlay/    floating overlay
└── ui/         Jetpack Compose screens, one ViewModel per area, theme
```

## Reporting a bug

Tap the bug icon at the top of the app, or **Report a problem** on an error message. The app prepares a report in the layout of
the GitHub issue form: version, phone model, permissions, Shizuku state and recent errors. You see the whole text first, then copy it,
share it as `.md` or `.zip`, or save it to Downloads. After an unexpected crash the app offers the report on the next start.

E-mail addresses, account names, Wi-Fi names, IP addresses and serial numbers are removed before anything is written to the log
(up to 200 KB, stored only on the phone). The first lines of system dumps are added only if you turn that on.
The app never sends anything by itself.

## Tests

```bash
./gradlew testDebugUnitTest lint
```

The parser and diagnosis rules are tested against a real, **anonymized** `batterystats` dump
from a OnePlus CPH2609 ([`app/src/test/resources`](app/src/test/resources)). Email addresses and
third-party app names were replaced with `example.com` and `com.example.appNN`.

To add a dump from your own phone (`adb shell dumpsys batterystats > dump.txt`), remove email
addresses and the list of installed apps before sharing it.

## Contributing

Contributions are welcome, especially:

- **Testing on other phones** (Samsung, Pixel, Xiaomi…) and reporting what's missing
- **Translations** into other languages: copy [`res/values/strings.xml`](app/src/main/res/values/strings.xml) to `res/values-xx/` and add the language to [`locales_config.xml`](app/src/main/res/xml/locales_config.xml). `TranslationsTest` checks that every language has the same keys and format arguments
- New diagnosis rules in [`FindingsEngine`](app/src/main/java/pl/foxsoftware/batterywatch/domain/FindingsEngine.kt)

Look for issues labeled [`good first issue`](../../issues?q=is%3Aopen+label%3A%22good+first+issue%22),
or ask in [Discussions](../../discussions). When reporting a bug, include your phone model, Android
version and what doesn't show up, or paste the report from the app. Don't paste a full `batterystats` dump, because it contains personal data.

## FAQ

**How is this different from Settings → Battery, AccuBattery or Battery Guru?**
The built-in screen and most apps show a percentage per app or estimate battery health. BatteryWatch reads the full
`dumpsys batterystats` and shows *causes*: who holds wakelocks and wakes the phone with the screen off, what runs in the
background, how much the cellular radio, flashlight or GPS use. Most findings come with a ready, reversible action.
No ads, no paywall, no tracking.

**How much battery does the app itself use?**
Very little: live data refreshes only while the screen is open, history is one sample every 15 min (WorkManager, no
permanent service), the charging monitor runs only while plugged in, and the optional floating overlay refreshes only while the screen is on.
On the author's phone it is about 0.5% of total
drain. You can also install it, review the diagnosis, apply fixes and uninstall it.

**Is it safe? The ADB permissions are powerful.**
They are, which is why the code is open and the app has **no `INTERNET` permission**. The only code that uses the network is the [updater](#updates), which Shizuku runs and which only downloads from GitHub.
System data is read with `dumpsys` (`batterystats`, `power`, `alarm`, `jobscheduler`, `deviceidle`, `activity`, `appops`, `companiondevice`) only while the app is open; the
15-minute history sample doesn't call it. Changes (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`, settings) run
only after you tap, and all except force stop can be undone. With Shizuku, commands run as the shell user, which does have network access, so
there the guarantee is the code itself: a fixed list of commands, no arbitrary input.
Release APKs can be verified (see [Download](#download)). An AI code review helps but proves nothing: a model can be
manipulated by text inside the repository itself.

**Nothing shows up on my Samsung / Pixel / Xiaomi.**
Usually the permissions are missing: run `setup_permissions.sh` (see [Grant permissions](#grant-permissions)), or,
without a computer, start Shizuku and follow the Setup screen (see [Without a computer](#without-a-computer-shizuku)). The app was
mostly tested on OnePlus; if something is still missing after granting them, [report it](../../issues) with your model and Android version.

**How does it detect, say, a flashlight turned on in a pocket?**
`batterystats` counts flashlight time with the screen off. Above a threshold, Diagnosis shows a "flashlight with screen
off" finding (high severity above 20 min) naming the app that turned it on, and on OnePlus/OPPO links to the screen-off
gestures that can trigger it.

**Is the capacity in mAh an exact measurement?**
No, it's an estimate from the charge counter, not a model of the cell chemistry. The diagnosis doesn't need exact mAh:
wakelocks, wakeups and run times are event counters. Ideas for a better capacity estimate are welcome as an issue or PR.

**Will it be on Google Play / F-Droid / iOS?**
F-Droid is in progress. Google Play: the app relies on permissions granted over ADB, which the Store can't grant, so
most of it wouldn't work from there anyway. iOS doesn't give apps this kind of data, so there won't be an iPhone version.

## Security

- The app doesn't send any data. Its only network connection is the [update](#updates) through Shizuku, which you can turn off.
- Every change stores the previous value, so you can undo it from the app. Strong restrictions, force stop and plan steps ask for confirmation first.
- The ADB permissions are powerful (`WRITE_SECURE_SETTINGS`, `DUMP`). Only install APKs built from this source, or Release APKs (1.4.1+) verified with `gh attestation verify`.

## License

[MIT](LICENSE)
