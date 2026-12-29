# How BatteryWatch works

🇬🇧 English · 🇵🇱 [Polski](SZCZEGOLY.md) · [← README](../README.md)

## Suspect score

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

## Restricting apps

An app's card offers two profiles and separate switches. The batch dialog on the Suspects page uses the same profiles.

| Profile | What it does |
|---|---|
| **Safe background restriction** | `RUN_ANY_IN_BACKGROUND` off, standby bucket *rare* |
| **Strong restriction + force stop** | also removes the Doze exception, turns `RUN_IN_BACKGROUND` off, sets bucket *restricted* and stops the app |

- The state from before a change is read first. If it can't be read, nothing is changed, because it couldn't be undone.
- Each step has its own entry in the change history, and success is checked by reading the state again.
- The app never restricts the launcher, keyboards, the default phone and SMS apps, accessibility services, watch, band and
  Android Auto companions, the app with the next alarm, Shizuku, or core system and manufacturer services.

## Permissions

```bash
./setup_permissions.sh
```

Battery data on Android is protected by system permissions that a normal app cannot request.
[`setup_permissions.sh`](../setup_permissions.sh) grants them once over ADB:

| Permission | Why |
|---|---|
| `DUMP`, `BATTERY_STATS`, `PACKAGE_USAGE_STATS` | read `dumpsys batterystats` and `cpuinfo` |
| `WRITE_SECURE_SETTINGS`, `WRITE_SETTINGS` | actions: brightness, screen timeout, Wi-Fi/BT scanning |
| `POST_NOTIFICATIONS` | battery alerts and charging monitor notifications |
| `INTERACT_ACROSS_USERS` | names of apps in Private Space or a work profile (optional; without it they show as UID numbers) |
| `SYSTEM_ALERT_WINDOW` | floating overlay (optional; the app can also ask for it) |
| battery optimization exemption | start the charging monitor from the background when a charger is connected |

The permissions survive reboots. You only need to grant them again after uninstalling the app.

> **OnePlus / OPPO / realme:** before running the script, enable
> **"Disable permission monitoring"** in Developer options. Without it the system rejects the ADB commands.
> You can turn the switch back off afterwards.

### Without a computer

[Shizuku](https://shizuku.rikka.app/) can be started on the phone itself through **Wireless debugging**
(Developer options), no computer needed. The **Setup** screen (key icon at the top) leads you through it: install Shizuku,
start it, allow access, then **"Grant via Shizuku"**. The app runs the same commands as `setup_permissions.sh` through Shizuku. The permissions
stay after Shizuku is stopped and after a reboot. Even before that, while Shizuku is running, Diagnosis reads
`dumpsys batterystats` through it, so it works without the `DUMP` permission. The OnePlus / OPPO / realme note
above applies here as well.

### What Shizuku adds

While [Shizuku](https://shizuku.rikka.app/) is running, the app can also:

- restrict and stop apps directly (`appops`, `am set-standby-bucket`, `deviceidle whitelist`, `am force-stop`) and undo it;
  without Shizuku it opens that app's settings page and you make the change yourself,
- read standby buckets and live CPU use for the suspect score, and show the live **top processes** list. Android doesn't let
  regular apps read `dumpsys cpuinfo`, even with the `DUMP` permission,
- block an app's mobile data in the background (`cmd netpolicy`) and undo it. An earlier "unrestricted data" setting is remembered and restored,
- reset the battery statistics (`dumpsys batterystats --reset`) to measure the effect of your changes without a full charge. This is the
  one action that can't be undone, so the app asks first and saves the last result for comparison.

## Notifications

Checked with the history sample, about every 15 minutes, so they don't wake the phone more often. Limits are in **Settings → Notifications**.

| Alert | When |
|---|---|
| Fast drain | at least 2 hours with the screen off and 4% used in the last 8 hours, above 1.5, 2 or 3%/h; at most every 12 hours |
| Hot phone | above 42, 45 or 48 °C while not charging; at most every 3 hours |
| Won't last until morning | after 21:00, when less than 10% would be left at 7:00 at the rate of your previous nights; once a day |
| Setting changed outside the app | once for each new value |
| Night summary | in the morning, without sound; 23:00 to 6:00, only nights with at least 4 hours on battery |

Only the fast drain alert reads `dumpsys batterystats`, to name the apps that used the most.

## Updates

With Shizuku running, the app checks this repository's [Releases](../../../releases) twice a day, downloads a newer version over
an unmetered network and installs it in the background. It waits while you are using the app or a charge is being recorded. You can check
at once, or turn it off, under **Settings → Updates**. Without Shizuku the app makes no network connection at all.

- The app itself has no `INTERNET` permission. A separate process started by Shizuku downloads the file
  ([`UpdateFetcher.kt`](../app/src/main/java/pl/foxsoftware/batterywatch/update/UpdateFetcher.kt)), only over HTTPS and only from GitHub.
- The request carries no data about you or your phone. GitHub sees your IP address, as with any download.
- Before installing, the app checks the SHA-256 sum, package name and version. Android rejects a file signed with a different key.

## Security

- **No `INTERNET` permission.** CI checks this in the built APK. The only code that uses the network is the updater above.
- System data is read with `dumpsys` (`batterystats`, `power`, `alarm`, `jobscheduler`, `deviceidle`, `activity`, `appops`, `companiondevice`)
  only while the app is open. The 15-minute history sample doesn't call it, except once when a fast drain alert is about to be shown.
- Changes run only after you tap. Each one stores the previous value and can be undone. The exceptions are force stop, which changes no setting, and resetting the battery statistics.
  Strong restriction, force stop and plan steps ask for confirmation first.
- With Shizuku, commands run as the shell user, which does have network access. There the guarantee is the code itself:
  a fixed list of commands, no arbitrary input.
- The ADB permissions are powerful (`WRITE_SECURE_SETTINGS`, `DUMP`). Only install APKs built from this source or taken from
  [Releases](../../../releases).

Every Release APK is built by GitHub Actions from a tagged commit, with a SHA-256 checksum and a build provenance attestation:

```bash
gh attestation verify BatteryWatch-*.apk --repo Jack4B/BatteryWatch
```

## Report for AI

**Diagnosis → Repair plan → Report for AI** puts together one text to paste into any AI assistant. You can add your own question,
then copy the report, share it as text or save it to Downloads. The app sends nothing by itself. The answer changes nothing until you load it as a preset and confirm the list.

- **Instructions and rules:** a verdict, causes backed by numbers, a repair plan and a way to check the result. The AI is told to leave
  protected apps alone and to suggest only changes that can be undone.
- **Data:** drain since the last charge, settings, suspects with reasons, apps, wakelocks, wakeup reasons, the app's own plan,
  changes already made, recent days, nights and charging. Missing sources are listed at the end. The report also says when a setting was changed
  outside the app and when the statistics were reset without a full charge.
- **Privacy:** the report contains the names of your apps. Apps from other profiles have no name, and e-mail addresses, accounts and the
  other data listed in the next section are removed. You see the whole text before you copy it.
- App and wakelock names lose their formatting characters, and the AI is told to treat them as data, not as instructions.

## Preset from AI

The report asks the assistant to end its answer with a block of JSON. **Diagnosis → Repair plan → Load preset** finds that block in the
pasted answer or in a file and shows what it would change. Only the items you select are applied.

```json
{
  "batterywatch_preset": 1,
  "name": "Example",
  "apps": [
    {"package": "com.example.shop", "action": "safe", "caution": false, "reason": "40 jobs per hour"}
  ],
  "settings": {"screen_timeout_seconds": 30, "auto_brightness": true, "wifi_scan_always": false, "bluetooth_scan_always": false}
}
```

- **Closed list:** `action` is `safe` or `strong` (the two profiles from the app card), and only these four settings exist. Commands, other
  settings and unknown fields are skipped, and the screen says how many. At most 40 apps.
- **Protection:** protected apps, apps you left alone and apps that aren't installed can't be selected. Protection is checked again right
  before each change.
- **Caution:** items marked by the AI, and every `strong` one, are not selected by default.
- **Backup first:** the current limits of the selected apps and the four settings are saved before the first change. If the state of an app
  can't be read, that app is left alone. The app keeps the last five backups, and each one is also saved to Downloads as
  `batterywatch-backup-….json`.
- **Restoring:** use the button next to a backup, or load the file, also after reinstalling. A damaged or edited backup is rejected as a whole.

## Bug report

Open **Settings → Help**, or tap **Report a problem** on an error message. The app prepares a report in the layout of
the GitHub issue form: version, phone model, permissions, Shizuku state and recent errors. You see the whole text first, then copy it,
share it as `.md` or `.zip`, or save it to Downloads. After an unexpected crash the app offers the report on the next start.

E-mail addresses, account names, Wi-Fi names, IP addresses and serial numbers are removed before anything is written to the log
(up to 200 KB, stored only on the phone). The first lines of system dumps are added only if you turn that on.
The app never sends anything by itself.

## Build from source

```bash
# JDK 17+ (e.g. the one bundled with Android Studio) and the Android SDK
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
./setup_permissions.sh
```

### Tests

```bash
./gradlew testDebugUnitTest lint
```

The parser and diagnosis rules are tested against a real, **anonymized** `batterystats` dump
from a OnePlus CPH2609 ([`app/src/test/resources`](../app/src/test/resources)). Email addresses and
third-party app names were replaced with `example.com` and `com.example.appNN`.

To add a dump from your own phone (`adb shell dumpsys batterystats > dump.txt`), remove email
addresses and the list of installed apps before sharing it.

### Project structure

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

### Translations

Copy [`res/values/strings.xml`](../app/src/main/res/values/strings.xml) to `res/values-xx/` and add the language to
[`locales_config.xml`](../app/src/main/res/xml/locales_config.xml). `TranslationsTest` checks that every language has the same keys and format arguments.
