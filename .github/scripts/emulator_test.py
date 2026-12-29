#!/usr/bin/env python3
"""Test APK na emulatorze: ekrany, zmiana ustawienia z cofnięciem, alert z pracy w tle i zrzuty ekranu.

Użycie: emulator_test.py app.apk katalog_na_zrzuty. Potrzebny obraz z dostępem do roota (nie „playstore”).
"""
import pathlib
import re
import sqlite3
import subprocess
import sys
import tempfile
import time

PKG = "pl.foxsoftware.batterywatch"
TABS = ["Overview", "Diagnosis", "Manage", "Charging", "History"]
SAVER = "low_power_trigger_level"
apk, out = sys.argv[1], pathlib.Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)


def adb(*args, check=False):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=240)
    if check and r.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)}: {r.stdout}{r.stderr}")
    return r.stdout.strip()


def sh(command):
    return adb("shell", command)


def wait(what, probe, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        value = probe()
        if value:
            print("OK  ", what, flush=True)
            return value
        time.sleep(2)
    shot("failure")
    print(adb("logcat", "-d", "-b", "crash")[-4000:])
    print(sh(f"logcat -d --pid=$(pidof {PKG}) | cut -c1-300 | tail -60"))
    print("on screen:", re.findall(r'(?: text| content-desc)="([^"]+)"', ui()))
    raise SystemExit(f"FAIL {what}")


def ui():
    return sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml")


def find(text, below=0, above=10_000):
    """Środek elementu o danym tekście albo opisie, w podanym zakresie wysokości."""
    for node in re.findall(r"<node [^>]*>", ui()):
        if f' text="{text}"' in node or f' content-desc="{text}"' in node:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            if x2 > x1 and y2 > y1 and below <= y1 < above:
                return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def size():
    return tuple(map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]))


def scroll(down=True):
    w, h = size()
    a, b = (h * 7 // 10, h * 3 // 10) if down else (h * 3 // 10, h * 7 // 10)
    sh(f"input swipe {w // 2} {a} {w // 2} {b} 400")
    time.sleep(1)


def scroll_to(text, down=True):
    for _ in range(12):
        if at := find(text):
            return at
        scroll(down)
    return None


def tap(text, scrolling=True):
    at = wait(f"visible: {text}", lambda: scroll_to(text) if scrolling else find(text), 90)
    sh(f"input tap {at[0]} {at[1]}")
    time.sleep(1)


def shot(name):
    with open(out / f"{name}.png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=60)


def tab(index, expected):
    # Pierwszy start otwiera konfigurację; ekrany pamiętają przewinięcie, więc wracamy na górę
    sh(f"am start -W -n {PKG}/.MainActivity --ei tab {index}")
    if wait(f"tab: {expected}", lambda: find("Back") and "setup" or find(expected, above=350)) == "setup":
        tap("Back", scrolling=False)
        wait(f"tab after setup: {expected}", lambda: find(expected, above=350))
    w, h = size()
    for _ in range(3):
        sh(f"input swipe {w // 2} {h * 3 // 10} {w // 2} {h * 7 // 10} 80")
    time.sleep(1)


def saver():
    return sh(f"settings get global {SAVER}")


def alive():
    crash = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if PKG in l]
    anr = [l for l in adb("logcat", "-d").splitlines() if "ANR in " + PKG in l]
    if crash or anr:
        print(adb("logcat", "-d", "-b", "crash")[-6000:])
        raise SystemExit(f"FAIL crash or ANR: {(crash + anr)[:3]}")


def seed():
    """Dwa tygodnie historii; ostatnie osiem godzin to 3,5%/h przy zgaszonym ekranie, więc ma przyjść alert."""
    path = pathlib.Path(tempfile.mkdtemp()) / "history.db"
    db = sqlite3.connect(path)
    db.execute("PRAGMA user_version=1")
    db.execute("CREATE TABLE android_metadata (locale TEXT)")
    db.execute("INSERT INTO android_metadata VALUES ('en_US')")
    db.execute("CREATE TABLE samples (ts INTEGER PRIMARY KEY, level INTEGER, ma INTEGER, temp REAL, charging INTEGER, screen_on REAL)")
    now = int(sh("date +%s")) * 1000
    for i in range(14 * 96):
        cycle = i % 96
        charging = cycle >= 88
        level = 40 + cycle * 0.875 if cycle < 60 else 92 if cycle < 88 else 92 - (cycle - 88) * 6
        screen = 0 if cycle < 36 or cycle % 3 else 0.6
        db.execute("INSERT INTO samples VALUES (?,?,?,?,?,?)", (now - i * 900_000 - 60_000, round(level), -3000 if charging else 200, 28 + screen * 5, int(charging), screen))
    db.commit()
    db.close()
    folder = f"/data/data/{PKG}/databases"
    adb("push", str(path), "/data/local/tmp/history.db", check=True)
    sh(f"mkdir -p {folder}; cp /data/local/tmp/history.db {folder}/; chown -R $(stat -c %u:%g /data/data/{PKG}) {folder}; restorecon -R {folder}")


adb("root")
time.sleep(3)
adb("wait-for-device")
print("Android", sh("getprop ro.build.version.release"), "SDK", sh("getprop ro.build.version.sdk"))
sh("svc power stayon true; input keyevent WAKEUP; wm dismiss-keyguard; settings delete global " + SAVER)
sh("for x in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $x 0; done")

# Odpowiedzi poleceń, które aplikacja czyta przez Shizuku, na tej wersji Androida
sh("cmd netpolicy add restrict-background-blacklist 10099")
assert re.search(r"UIDs:.*\b10099\b", sh("cmd netpolicy list restrict-background-blacklist")), "netpolicy list"
sh("cmd netpolicy remove restrict-background-blacklist 10099")
assert "10099" not in sh("cmd netpolicy list restrict-background-blacklist"), "netpolicy remove"
assert "reset" in sh("dumpsys batterystats --reset").lower(), "batterystats --reset"
print("OK   shell command formats")

adb("install", "-r", "-g", apk, check=True)
sh(f"for p in DUMP BATTERY_STATS WRITE_SECURE_SETTINGS PACKAGE_USAGE_STATS; do pm grant {PKG} android.permission.$p; done")
sh(f"appops set {PKG} GET_USAGE_STATS allow; appops set {PKG} WRITE_SETTINGS allow")
# Poziom ustawiony w samym emulatorze, bo „dumpsys battery” nie zmienia odczytu z BatteryManager
for value in ("ac off", "status discharging", "capacity 40"):
    adb("emu", "power", *value.split(), check=True)
wait("battery at 40%", lambda: re.search(r"level: 40\b", sh("dumpsys battery")))
seed()
adb("logcat", "-c")

for i, name in enumerate(TABS):
    tab(i, name)
    time.sleep(6)
    shot(f"{i + 1}-{name.lower()}")
    scroll()
    shot(f"{i + 1}-{name.lower()}-2")
wait("chart of nights", lambda: scroll_to("Nights"))
wait("fast drain alert from background work", lambda: re.search(rf"NotificationRecord\(.*pkg={PKG} .*id=110 ", sh("dumpsys notification --noredact")), 120)
alive()

# Dane z batterystats tej wersji Androida, z sekcją łączności na dole
tab(1, "Diagnosis")
tap("Data", scrolling=False)
wait("network data", lambda: scroll_to("Wi-Fi turned off"), 120)
shot("9-data")

tab(0, "Overview")
tap("Settings", scrolling=False)
shot("6-settings")
tap("Send a test")
wait("test notification", lambda: re.search(rf"NotificationRecord\(.*pkg={PKG} .*id=115 ", sh("dumpsys notification --noredact")))
tap("Dark")
time.sleep(2)
shot("7-settings-dark")
sh("input keyevent BACK")
for i in (0, 4):
    tab(i, TABS[i])
    time.sleep(4)
    shot(f"8-{TABS[i].lower()}-dark")

# Zmiana, nadpisanie z zewnątrz, ponowne ustawienie i cofnięcie do braku wartości
assert saver() == "null", saver()
tab(2, "Manage")
tap("20%")
wait("setting changed", lambda: saver() == "20")
sh(f"settings put global {SAVER} 5; input keyevent HOME")
time.sleep(2)
tab(2, "Manage")
tap("Set again")
wait("setting set again", lambda: saver() == "20")
tap("Undo")
wait("undo returns to no value", lambda: saver() == "null")
alive()
print("ALL OK")
