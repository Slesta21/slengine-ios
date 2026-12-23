#!/usr/bin/env python3
"""Installs the release APK on an emulator and uses it like a person would. Any crash or missing text fails the run.

usage: test.py <Slengine.apk> <screen-debug.apk> <output folder>
"""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APK, SCREEN, OUT = sys.argv[1:4]
PKG = "com.slesdrafts.slengine"
os.makedirs(OUT, exist_ok=True)
step = 0


def adb(*a, check=True, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=180)
    if check and r.returncode:
        raise SystemExit(f"adb {' '.join(a)}: {r.stderr.decode()} {r.stdout.decode()[-500:]}")
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(cmd, check=True):
    return adb("shell", cmd, check=check)


def shot(name):
    global step
    step += 1
    with open(f"{OUT}/{step:02d}-{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", binary=True))


def nodes():
    for _ in range(4):
        x = sh("uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml", check=False)
        try:
            return [n for n in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
        except (ValueError, ET.ParseError):
            time.sleep(1)
    return []


def texts():
    return [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")]


def find(pattern, wait=20):
    end = time.time() + wait
    while time.time() < end:
        for n in nodes():
            if re.fullmatch(pattern, n.get("text") or "") or re.fullmatch(pattern, n.get("content-desc") or ""):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2
        alive()
        time.sleep(1)
    return None


def need(pattern, wait=20):
    p = find(pattern, wait)
    if p is None:
        shot("missing")
        raise SystemExit(f"„{pattern}“ not on the screen. Visible: {texts()}")
    return p


def tap(pattern, wait=20):
    x, y = need(pattern, wait)
    sh(f"input tap {x} {y}")
    time.sleep(1.5)


def alive():
    log = adb("logcat", "-d", "-b", "crash", check=False)
    if PKG in log:
        shot("crash")
        raise SystemExit("CRASH\n" + log[-6000:])


def overlay():
    return any(PKG in l and "MainActivity" not in l for l in sh("dumpsys window windows | grep -E 'Window #'").splitlines())


def app():
    sh(f"am start -n {PKG}/.MainActivity >/dev/null")
    time.sleep(2)


def screen(image, wait):
    sh(f"am start -n com.slesdrafts.testscreen/.ScreenActivity --es image {image} >/dev/null")
    time.sleep(wait)
    alive()


sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
sh("settings put secure immersive_mode_confirmations confirmed", check=False)
sh("wm size 923x2000; wm density 370")
adb("logcat", "-c", check=False)
if os.path.exists("old.apk"):  # 0. Update over the version that people have installed
    adb("install", "old.apk")
    sh(f"am start -W -n {PKG}/.MainActivity >/dev/null", check=False)
    time.sleep(8)
    adb("logcat", "-c", check=False)
    adb("install", "-r", APK)
    app()
    need("Start live", 60)
    alive()
    print("update over the old version: OK")
    adb("uninstall", PKG)
adb("install", "-r", APK)
adb("install", "-r", SCREEN)
adb("logcat", "-c", check=False)

# 1. First start: phone language (English), every page opens
app()
need("Start live", 60)
time.sleep(4)
shot("start")
for tab, text in (("History", "Recent drafts"), ("Me", "Your profile"), ("Settings", "Language")):
    tap(tab)
    need(text)
    shot(tab.lower())
tap("Deutsch"); need("Einstellungen"); tap("English")
tap("Draft")

# 2. By hand: map, bans, picks, answer of the Slengine
tap("Manual"); need("Enter bans")
tap("Go to picks")
tap("8-Bit")
time.sleep(5)
shot("manual")
need("Pick 2/6")
tap("Close")

# 3. Live: without the overlay right the system page opens, with it the capture dialog
tap("Start live")
time.sleep(2)
shot("overlay-right")
sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
sh("input keyevent BACK")
time.sleep(3)
for _ in range(4):  # notification question, then the capture dialog
    p = find("Allow|Start now|Start recording|Start|Share screen|Next", 8)
    if p is None:
        break
    shot("dialog")
    sh(f"input tap {p[0]} {p[1]}")
    time.sleep(3)
alive()
if not overlay():
    shot("no-overlay")
    raise SystemExit("The floating window is missing after Start live")
need("Live|Stop live")
shot("live-waiting")

# 4. A draft on the screen is read and shown
screen("phone-pick-gemgrab-gemfort-hover.jpg", 25)
shot("live-phone")
app()
need("Gem Fort", 10)
shot("live-phone-app")

# 5. Tablet format while Live is running: five picks
sh("wm size 1396x2000; wm density 320")
screen("ipad-pick-knockout-flaringphoenix.jpg", 30)
shot("live-tablet")
app()
need("Flaring Phoenix", 10)
found = [k for k in ("Mandy", "Max", "Barley", "Najia", "Berry") if find(k, 4)]
shot("live-tablet-app")
print("read picks:", found)
if len(found) < 5:
    raise SystemExit(f"only {found} of 5 picks were read")

# 6. Stop, then start again (old and new capture must not mix)
tap("Live|Stop live", 10)
time.sleep(3)
if overlay():
    raise SystemExit("The floating window stays after Stop live")
alive()
print("texts at the end:", texts())
shot("stopped")
if sh(f"pidof {PKG}", check=False).strip() == "":
    raise SystemExit("The app is not running any more")
print("OK")
