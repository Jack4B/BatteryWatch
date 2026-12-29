# Changelog

All notable changes to BatteryWatch (Strażnik Baterii) are listed here.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.8.1] - 2026-12-29

### Added
- The repair plan shows when Bluetooth scans most of the time, and which apps do it. Scanning time by app is also in Diagnosis, Data and in the report for AI.
- Diagnosis and the report for AI show how long Wi-Fi was turned off, which explains high mobile data use.

### Fixed
- The repair plan offered to restrict apps you had left alone, and gave advice about protected apps. It now only describes them. The report for AI marks them everywhere, not only in the app table.
- Wakeups by Bluetooth and the modem were not recognized on phones with a MediaTek chip.
- "Wi-Fi disconnected" showed zero when the phone didn't report it. It now shows "no data".

## [1.8.0] - 2026-12-27

### Added
- Notifications: fast drain with the screen off (with the apps that used the most), a hot phone, a battery that may not last until morning, a setting changed outside the app, and a silent night summary. They are checked with the history sample every 15 minutes, so nothing extra wakes the phone. Limits and switches are in Settings.
- Charging: a silent summary after unplugging, and battery level and time to full in the monitor's notification.
- History shows the drain of the last 14 nights (23:00 to 6:00), the simplest way to see whether changes help. The report for AI includes the last seven nights.
- Overview shows the last 24 hours and how long the battery should last at that rate.
- Settings screen (the slider icon at the top) with notifications, a light or dark theme, updates and problem reports.
- More power settings in Manage: mobile data always active, always-on display, lift to wake, Adaptive Battery, and the level at which Battery Saver turns on. Only those the phone lets the app read are shown, each with Undo.
- Through Shizuku: block an app's mobile data in the background (app card, Advanced), with Undo, and start a new measurement without a full charge (Diagnosis, Repair plan).
- "Set again" next to a setting that something else changed back.

### Changed
- New charts: labelled axes, a value readout by touching or dragging, and strips that show when the screen was on or the phone was charging. Days and nights are bar charts. Charging has one chart with a choice of level, power, current, temperature and voltage.
- The bug icon at the top was replaced by Settings, where problem reports now are. Updates and appearance moved there from Manage.

### Fixed
- Notifications about detected charging and finished updates never appeared on Android 12.
- Tapping a notification while the app was open restarted its screen instead of switching the tab.

## [1.7.1] - 2026-12-27

### Added
- Manage and the report for AI warn when a phone setting changed by the app was later changed by something else.

### Fixed
- The report for AI could show phone settings from before the latest change.
- Diagnosis and the report for AI said "since the last full charge" even when the statistics had been reset in the middle of a cycle. They now say so and give the battery level.
- A cycle too short to measure no longer erases the earlier result used for the before and after comparison.
- Hardware service names with a version, e.g. `composer@2.4-service`, were hidden as e-mail addresses.

## [1.7.0] - 2026-12-27

### Added
- Preset from AI (Diagnosis → Repair plan → Load preset): paste the AI's answer or load a file, check the list, select what to change and apply it. A preset can only pick a safe or strong restriction per app and four phone settings. Protected apps and apps left alone can't be selected, and items that may break something are not selected by default.
- Backup before every preset, in the app (the last five) and as a file in Downloads. It can be restored with one button, also from the file after reinstalling the app. Every change still has its own Undo.

### Changed
- The report for AI lists package names and asks the assistant to end its answer with a preset.

## [1.6.0] - 2026-12-27

### Added
- Report for AI (Diagnosis → Repair plan): battery data with ready instructions to copy or share with any AI assistant. The app sends nothing by itself, protected apps are marked, and e-mail addresses, accounts and names of apps from other profiles are left out.

### Changed
- Shorter README with new screenshots and a comparison with the original app. Technical details moved to `docs/DETAILS.md`.

### Fixed
- "Left alone" was shown twice for protected apps on the Suspects page, and its Polish text was cut off.

## [1.5.1] - 2026-12-27

### Changed
- The label on the battery card says what is wrong: "Fast drain" instead of "Critical", with a line explaining that it rates battery use with the screen off, not the condition of the battery.
- Protected apps and system parts on the suspects list are marked "Left alone" with the reason, without opening the app card.
- The bug report includes the raw voltage, current and charge counter readings.

### Fixed
- Power shown as 0.00 W on phones that report the voltage in whole volts instead of millivolts. When the voltage is unknown, the app shows "–". Applies to Overview, the overlay, charging sessions and CSV.

## [1.5.0] - 2026-12-27

First release of this fork. It is signed with a different key than the original app, so uninstall the original first (this deletes its history).

### Added
- Export to CSV (#29). "Export CSV" buttons on History (battery samples from the selected range), Charging (every saved session with its samples: level, current, voltage, power, temperature, screen, charge counter) and Diagnosis (per-app battery use since the last full charge: mAh screen on/off, time in foreground/background, alarms, CPU, network). The file is saved through the system file picker, so the app needs no storage permission. Comma-separated, dot decimals, UTF-8, local time plus a Unix timestamp in ms.
- Suspects: apps get a score from 0 to 100 and a risk level (high, medium, low) for how much they keep the phone from saving battery, with the reasons in plain words. Sources: `batterystats`, `power`, `deviceidle`, `alarm`, `jobscheduler`, `activity services`, `activity processes`, standby buckets and `cpuinfo`. A missing source lowers the score and is shown as "no data". The three biggest suspects are on the Overview tab.
- App card: what each part of the score is based on, two restriction profiles, standby bucket, Doze exception, background and wakelock permissions, force stop, system settings and "Leave alone".
- Restricting several apps at once, with "Safe background restriction" or "Strong restriction + force stop".
- Manage tab: change history grouped by app, undo for one app or for everything, and the list of apps left alone. The message after a change has an Undo button.
- Setup screen that leads through Shizuku and the permissions and says what works without them. It opens by itself once, on the first start without permissions.
- Background updates from GitHub Releases through Shizuku: checked twice a day, downloaded over an unmetered network, verified (SHA-256, package, version; Android checks the signature) and installed without a prompt. Can be turned off under Manage. The app still has no `INTERNET` permission.
- Bug report without internet: a log of up to 200 KB on the phone, personal data removed before writing, a preview, then copy, share as `.md` / `.zip` or save to Downloads. After a crash the app offers a report on the next start.
- Wallpaper colors can be turned off. Own light and dark colors are used then.
- CI runs lint and checks that the built APK has no `INTERNET` permission.

### Changed
- Tabs: Overview, Diagnosis, Manage, Charging, History (before: Live, Charging, Diagnosis, History, Actions). Diagnosis has three pages: Suspects, Repair plan, Data.
- "Restrict in background" now sets the standby bucket to *rare* instead of *restricted*. The stricter limit is in the strong profile.
- Protected apps also include the app with the next alarm, Shizuku, battery and security managers of phone makers, and known watch, band and Android Auto apps, even when the system doesn't list them.
- One ViewModel per area instead of one for the whole app. The repair plan is computed outside the UI.

### Fixed
- Android 12 to 15: per-app battery use was empty because the system prints it in a different format there.
- Undo of an app that was exempt from battery optimization always failed, because bucket 5 can't be set by a command.
- When the state of an app couldn't be read, the app still changed it and later "restored" a guessed value. Now it changes nothing.
- Restricting ran two commands as one. If the second failed, the first change stayed without an undo entry.
- The app closed when Shizuku stopped during force stop or undo.
- The app closed when the system refused to start the charging monitor or the overlay from the background.
- Two changes in the same millisecond got the same number in the change log, and undoing one removed both.
- Commands without a time limit could block the analysis forever.
- Battery capacity was assumed to be 5500 mAh when unknown. Now it is read from the charge counter or shown as unknown.
- Unusual number formats in system data could close the app.
- The message about a standby bucket that can't be changed now says why (battery optimization exception, or buckets turned off on the whole phone).
- An unreadable list of restricted apps was treated as "none restricted".
- Shizuku started or stopped while the app was open is noticed right away.

## [1.4.2] - 2026-12-15

### Added
- App icon: a shield with a lightning bolt (the app guards the battery against what drains it), adaptive, with a monochrome layer for themed icons (Android 13+). Before, the app used a system bitmap.
- F-Droid metadata: icon and five screenshots in `fastlane/metadata/android/en-US/images`.

### Changed
- The release APK no longer contains the dependency info block, which only Google can read. F-Droid flags that block.

## [1.4.1] - 2026-12-15

### Added
- Diagnosis: new "Weak cellular signal" finding when the signal was weak at least 20% of the time on battery (high severity from 40%), or when the phone searched for a network at least 5% of the time (high from 15%). It explains why a weak signal drains the battery. With two active SIM cards it suggests turning off the one you don't need at the moment. It also suggests Wi-Fi calling plus airplane mode with Wi-Fi where the signal is weak but Wi-Fi is good, and has buttons for mobile network and airplane mode settings. The SIM count comes from the SIM state, so no new permission is needed. Phones without the RSRP breakdown (AOSP, Pixel) are read from "Phone signal levels" and "Signal scanning time".
- The gestures shortcut (flashlight with the screen off, sensor wakeups, Actions screen) is no longer OnePlus/OPPO only. The app checks the phone for a gestures screen it can really open: OnePlus/OPPO/realme screen-off gestures, Moto Actions on Motorola, Settings → Gestures on Pixel and other AOSP-based phones. Where none opens, the flashlight finding names the menu path for that brand instead (Samsung: Advanced features → Motions and gestures; Motorola: Moto app → Gestures; Pixel; Xiaomi; or a hint to search Settings for "gestures").
- No computer needed for setup: with Shizuku running (it can be started through Wireless debugging), the "Missing permissions" banner has a "Grant via Shizuku" button that runs the same commands as `setup_permissions.sh`. The permissions stay after Shizuku is stopped. If the phone still rejects some of them, the message names which ones and points to "Disable permission monitoring" on OnePlus / OPPO / realme.
- Without the `DUMP` permission, Diagnosis and the other `dumpsys` reads fall back to Shizuku when it is running with access, so they work on phones where ADB was never used (e.g. Samsung). After Shizuku access is allowed, a diagnosis that failed on missing permissions runs again by itself.
- Release workflow: APKs in Releases are built by GitHub Actions from a version tag, with a SHA-256 checksum and a build provenance attestation (`gh attestation verify`).
- README: FAQ (differences from the system screen and other apps, the app's own battery use, safety, capacity estimate, platforms) and install notes (which file to download, "problem parsing the package", Play Protect).

### Changed
- Bottom bar: own 24 dp vector icons instead of the system bitmaps, which came in different sizes (the Charging icon was tiny and its label sat higher than the others, and the selection indicator on Live went past the screen edge).
- Actions screen: screen timeout options are one row of equal buttons (30 s to 10 min) with the current value highlighted. The settings shortcuts (Gestures, Display / AOD, Wi-Fi) are one even row. In the app list, name and mAh share a line, the stats fit on one line (alarms only when there are any), the buttons line up with the text, and the entries are separated by dividers.

## [1.4.0] - 2026-12-15

### Added
- Diagnosis is now a "Repair plan". At the top: screen-off drain now and the estimate after the steps, progress ("Done: 2 of 6") and an "Apply settings" button that applies the reversible setting changes from the plan in one go, after confirmation (restricting apps is left to each step). Below it, numbered steps sorted by severity and estimated gain in %/h, each with its buttons. A step is marked done from the phone's real state (setting value, app restricted in background); steps that only open a settings screen can be marked done by hand. Findings without an action are under "Other findings", the tiles and raw data under "Detailed data".
- Repair plan: after the next full charge, the plan compares screen-off drain with the previous charge cycle ("Previous charge cycle: 4.5%/h → now 2.1%/h"). The cycle is recognized by the stats reset time in batterystats; hand-made marks are cleared when a new cycle starts.
- Diagnosis: the "Screen off" finding now names the three biggest causes (apps and the flashlight) with their share in %/h, estimates the drain without them, and has a "Restrict <app>" button for each. When apps explain only part of the drain, it points to the modem, Wi-Fi and wakeup findings.
- Diagnosis: new per-app findings for GPS used with the screen off (opens the app's permissions to set location to "only while using") and for mobile data with the screen off (opens the app's background data screen, plus "Restrict in background").
- Diagnosis: kernel wakelocks and wakeup reasons are grouped by hardware source (modem, Wi-Fi, Bluetooth, sensors, app alarms). Each group that wakes the phone often gets a finding with a step-by-step plan and buttons: mobile network settings, Wi-Fi or Bluetooth settings, Bluetooth scanning off, screen-off gestures and display settings, or "Restrict" for the apps with the most alarms.

### Changed
- Live screen: while plugged in, the current chart is titled "Charging current" instead of "Current draw".
- Without Shizuku, "Restrict in background" and "Stop" now open the app's own battery screen (Restricted / Don't allow and Force stop in one place) instead of the general App info page. Phones without that screen still get App info.
- Apps that already have background work restricted show "Restricted in background" instead of the button, on the Actions and Diagnosis screens. The state is read with the existing DUMP permission (`dumpsys appops`), so no new permission or Shizuku is needed, and it refreshes when you come back from Settings.
- The current home screen app (e.g. Moto App Launcher) no longer gets "Restrict in background" or "Stop", so the launcher cannot be stopped or restricted by accident. The same applies to the enabled keyboards (e.g. Gboard), since a stopped keyboard leaves you unable to type. On the Diagnosis screen "Stop" now follows the same exclusions as "Restrict" (system core, Google services, the launcher).
- Apps that are currently stopped (after "Stop" here or Force stop in Settings) are hidden from the Actions list until they run again. The list refreshes right after "Stop" and when you come back from Settings.
- Chrome (`com.android.chrome`) can now get "Restrict in background" and "Stop". Its package name starts with `com.android`, so it was treated like a part of the system and never offered them.
- A vendor package name (e.g. `com.oneplus`, `com.coloros`, `com.oplus`) now protects an app only when it is a system app. Apps from these vendors installed from a store, such as OnePlus Notes, Recorder or ColorOS Translate, can get "Restrict in background" and "Stop" like any other app.
- The default SMS app and the default phone app no longer get "Restrict in background" or "Stop", so messages and calls keep arriving. The same applies to apps with an enabled accessibility service (e.g. a call recorder) and to companion apps of paired devices (a watch or band app, Android Auto), read from `dumpsys companiondevice` with the existing DUMP permission.

### Fixed
- Live screen: while charging, the current chart was a flat line at 0, because charging current is negative and the chart started at 0. The chart now includes negative values.
- Charging monitor: after pressing "Stop", auto-start came back only with the next history sample (15 minutes or more, much later in Doze), so unplugging and plugging in again soon after did not start the monitor. The same happened after the system blocked a start in the background. Auto-start is now re-armed as soon as the charger is unplugged.
- The "Wi-Fi scanning" switch on the Actions screen and the scanning finding read a setting that Android 11+ no longer keeps up to date, so the switch could show the wrong state and not move after being changed. The state now comes from the Wi-Fi service.
- After opening the app from a notification, rotating the phone switched back to the notification's tab.
- "Undo" for a setting that had no value before wrote 0 instead of restoring the system default.
- The "Screen-off gestures" button, and the same action on the flashlight finding, opened the main Settings on phones other than OnePlus/OPPO. They are now shown only on phones that have this screen.
- On phones that report the battery current in µA, small currents (below 20 mA, e.g. at 100% or in deep sleep) were read as mA, so 8 mA showed as 8000 mA on the Live screen, in the overlay, in History and in the charging monitor. The app now learns the unit from the readings and remembers it.
- The direction of the current was taken from the battery status, so while plugged in (also at "Full") a phone using more than the charger gives was still shown as charging. The app now learns the sign convention of the phone (on battery, and confirmed once while charging) and shows the real direction; the Live screen labels it "Draw" in that case. Phones that always report a positive value keep the old behaviour.
- Charging monitor: stopping it ("Stop" or unplugging) while it was taking a sample could still save that sample under no session (it stayed in the database forever) and bring back the removed monitor notification. Saving a sample and ending the session no longer overlap, and the session is ended only once.
- Shizuku commands could hang forever when a command wrote more than ~64 KB to stderr, because stdout was read to the end before stderr. Both are now read at the same time, and the command's input is closed so it cannot wait for it.
- The Actions screen asked the system for the home screen app and the enabled keyboards for every app on every redraw. They are now read once per analysis, and the Actions and Diagnosis screens use that result.
- Every wakelock finding said "Audio/music playback is a normal reason", also for wakelocks that have nothing to do with audio (e.g. a background job of an ad library). The sentence is now shown only for audio wakelocks (AudioMix, AudioOffload and similar).
- Motorola "Battery care" (`com.motorola.batterycare`) was offered "Restrict in background" when it set many wakeup alarms. It is a system app that handles charging protection, so it is now protected like other system apps.
- OnePlus/OPPO system services outside the protected vendor prefixes (AON service `com.aiunit.aon`, WAPI certificates, carrier notifications `com.cota`, FIDO) could get "Restrict in background". They are now protected like other system apps.

## [1.3.2] - 2026-12-09

### Fixed
- Diagnosis failed with "getPackagesForUid … requires INTERACT_ACROSS_USERS" when Private Space (or another profile) was set up, e.g. on Pixel with Android 15+ (#13). Apps from another profile are now marked "(other profile)" instead of "(clone)" and are not offered for background restriction, because the commands act on the main profile.

### Added
- `setup_permissions.sh` optionally grants `INTERACT_ACROSS_USERS`, so apps in Private Space or a work profile show their names instead of UID numbers.

## [1.3.1] - 2026-12-08

### Fixed
- The floating overlay could disappear off screen: a position saved in landscape, or after dragging past the right edge, left the bubble outside the screen in portrait while its notification stayed on. The bubble now always stays fully on screen, also after rotating the phone; an existing wrong position is corrected on the next start.

### Changed
- The Live and Charging screens refresh only while the app is visible. Before, they kept reading the battery, CPU and charging state every few seconds in the background and with the screen off.
- The APK is much smaller (about 2.6 MB instead of 21.7 MB): the release build is now minified and unused resources are removed.

## [1.3.0] - 2026-12-04

### Added
- **Floating overlay** on the Live screen. Shows current (mA), power (W) and temperature (°C) over other apps; level (%) and voltage (V) can be turned on too. Green while charging, orange on battery. Close it with ✕ (long-press the bubble), from its notification or with the switch.
- **App search in Diagnosis.** Find any app by name or package name, not only the top 25 by battery use.
- **App details in Diagnosis.** Tap an app to see battery use on battery, screen on, screen off and while charging; what used power with the screen off; time in foreground, foreground service, background and cached; CPU time; wakeup alarms; data downloaded over Wi-Fi and mobile; its wakelocks. With **Restrict background** and **Stop** buttons.
- `setup_permissions.sh` also grants `SYSTEM_ALERT_WINDOW` for the overlay (optional; the app can ask for it itself).

## [1.2.0] - 2026-12-02

### Added
- History keeps 30 days of samples (was 14), with a new "30 days" range.
- Battery level and temperature charts use a real time axis; gaps in the data show as gaps in the line.
- Per-day summary: battery used, screen-off drain rate, screen-on time, number of charges and max temperature.

### Fixed
- Empty "Top processes" section on the Live screen ([#4](https://github.com/FoxSoftware-code/BatteryWatch/issues/4)). The live list needs Shizuku; without it the section shows apps by battery use since the last charge.

### Changed
- Clearer names for system components (e.g. "Media codecs" instead of "UID 1046"); apps that share a name are told apart.

## [1.1.0] - 2026-11-25

### Added
- English interface. The app follows the system language: English by default, Polish on Polish phones.
- Per-app language on Android 13+.
- `TranslationsTest` checks that every language has the same strings and format arguments.

### Changed
- Dates and times use the locale's format.

## [1.0.0] - 2026-11-25

First public release.

### Added
- **Live**: current draw (mA/W), temperature, drain rate, top CPU processes.
- **Charging**: monitoring while plugged in, charge rate, time to 80%/100%, estimated capacity, overheating and throttling detection, 30-day history, alerts.
- **Diagnosis**: `batterystats` analysis with findings sorted by severity and one-tap fixes.
- **History**: screen-on vs screen-off drain, sampled every 15 minutes.
- **Actions**: brightness, timeout, background scanning, restricting apps. Every change can be undone.

[1.4.2]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.4.1...v1.4.2
[1.4.1]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.4.0...v1.4.1
[1.4.0]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.3.2...v1.4.0
[1.3.2]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.3.1...v1.3.2
[1.3.1]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.3.0...v1.3.1
[1.3.0]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.2.0...v1.3.0
[1.2.0]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/FoxSoftware-code/BatteryWatch/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/FoxSoftware-code/BatteryWatch/releases/tag/v1.0.0
