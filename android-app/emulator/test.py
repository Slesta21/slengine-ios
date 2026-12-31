#!/usr/bin/env python3
"""Installs the release APK on an emulator and uses it like a person would. Any crash or missing text fails the run.

usage: test.py <Slengine.apk> <screen-debug.apk> <output folder>
"""
import json, os, re, subprocess, sys, time, zipfile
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
        # Away with the old file first: a dump that fails would otherwise hand out the screen of a moment ago.
        x = sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml 2>&1; cat /sdcard/ui.xml 2>/dev/null", check=False)
        try:
            return [n for n in ET.fromstring(x[x.index("<?xml"):]).iter("node")]
        except (ValueError, ET.ParseError):
            print("  no view of the screen:", x.strip()[:160])
            time.sleep(1)
    return []


def settled(place):
    """Asks for a place until it stands still: a tap on a page that still glides only stops it."""
    last = place()
    for _ in range(8):
        now = place()
        if now == last:
            break
        last = now
    return last


def texts():
    return [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")]


def seen_nodes():
    """Without what is not drawn: Android 10 also names rows off the screen, all at 0,0."""
    return [n for n in nodes() if (n.get("bounds") or "[0,0][0,0]") != "[0,0][0,0]"]


def find(pattern, wait=20):
    end = time.time() + wait
    while time.time() < end:
        for n in seen_nodes():
            if re.fullmatch(pattern, n.get("text") or "") or re.fullmatch(pattern, n.get("content-desc") or ""):
                x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
                return (x0 + x1) // 2, (y0 + y1) // 2
        alive()
        time.sleep(1)
    return None


def all_of(pattern):
    """The middle of everything on the screen with this text."""
    hits = []
    for n in seen_nodes():
        if re.fullmatch(pattern, n.get("text") or ""):
            x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
            hits.append(((x0 + x1) // 2, (y0 + y1) // 2))
    return hits


def need(pattern, wait=20):
    p = find(pattern, wait)
    if p is None:
        shot("missing")
        raise SystemExit(f"„{pattern}“ not on the screen. Visible: {texts()}")
    return p


def bar_top():
    """Where the floating bar begins; what lies below it cannot be tapped. None without the bar (dialogs, other apps)."""
    ys, names = [], set()
    for n in nodes():  # one picture of the screen: asked three times, a slow emulator once gave no answer in between
        t = n.get("text") or ""
        names.add(t)
        if t == "History":
            ys.append(sum(list(map(int, re.findall(r"\d+", n.get("bounds"))))[1::2]) // 2)
    return min(ys) - 130 if ys and {"Settings", "Overlay"} <= names else None


def drag(y0, y1):
    """Scrolls with a slow finger. Of a quick swipe the emulator without a graphics card draws one or two steps only, and
    the page moves 70 instead of 500 pixels."""
    sh(f"input swipe 460 {y0} 460 {y1} 1500"); time.sleep(.6)


def to_top():
    """Up until nothing moves any more."""
    last = None
    for _ in range(12):
        now = [(n.get("text"), n.get("bounds")) for n in nodes()]
        if now == last:
            break
        last = now
        drag(800, 1600)


def tap(pattern, wait=20):
    x, y = need(pattern, wait)
    top = None if pattern in ("Draft", "Overlay", "History", "Settings") else bar_top()
    for _ in range(12):
        if not top or y <= top:
            break
        drag(1400, 1000)
        x, y = need(pattern, wait)
    x, y = settled(lambda: need(pattern, wait))
    top = None if pattern in ("Draft", "Overlay", "History", "Settings") else bar_top()
    if top and y > top:
        print(f"  „{pattern}“ at {x},{y} is still under the bar, which begins at {top}")
        shot("under-the-bar")
    sh(f"input tap {x} {y}")
    time.sleep(1.5)


def alive():
    log = adb("logcat", "-d", "-b", "crash", check=False)
    if PKG in log:
        shot("crash")
        raise SystemExit("CRASH\n" + log[-6000:])
    failed = adb("logcat", "-d", "-s", "SlengineLive:E", check=False)
    if "reading a picture failed" in failed:
        raise SystemExit("A picture could not be read\n" + failed[-6000:])


def live_log():
    return adb("logcat", "-d", "-s", "SlengineLive", check=False)


def overlay():
    return any(PKG in l and "MainActivity" not in l for l in sh("dumpsys window windows | grep -E 'Window #'").splitlines())


def windows():
    """How many floating windows of the app are open."""
    return sum(1 for l in sh("dumpsys window windows | grep -E 'Window #'").splitlines() if PKG in l and "MainActivity" not in l)


def install(*a):
    adb("install", *a)
    time.sleep(10)  # Android stops the package once more shortly after an install


def overlay_rect():
    """Left, top, right, bottom of the floating window (the largest one: the lock is a small window above it)."""
    found = []
    for block in re.split(r"\n\s*Window #\d+ ", sh("dumpsys window windows")):
        if PKG in block.split("\n")[0] and "MainActivity" not in block.split("\n")[0]:
            m = re.search(r"\bm?[fF]rame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
            if m:
                found.append(list(map(int, m.groups())))
    if not found:
        raise SystemExit("The floating window was not found")
    return max(found, key=lambda r: (r[2] - r[0]) * (r[3] - r[1]))


FRAMES = f"/sdcard/Android/data/{PKG}/files/test-frames"


def keep_frames():
    """Fetches the pictures the app itself saw when it lost something. Newer Android hides the folder from adb,
    the emulator lets us look as root."""
    print("root:", adb("root", check=False).strip())
    adb("wait-for-device")
    time.sleep(2)
    os.makedirs(f"{OUT}/frames", exist_ok=True)
    there = sh(f"ls /data/media/0/Android/data/{PKG}/files/test-frames", check=False).split()
    for name in there:
        adb("pull", f"/data/media/0/Android/data/{PKG}/files/test-frames/{name}", f"{OUT}/frames/{name}", check=False)
    print("pictures the app kept:", len(there), "fetched:", len(os.listdir(f"{OUT}/frames")))


def app():
    sh(f"am start -n {PKG}/.MainActivity >/dev/null")
    time.sleep(2)


def screen(image, wait):
    sh(f"am start -n com.slesdrafts.testscreen/.ScreenActivity --es image {image} >/dev/null")
    time.sleep(wait)
    alive()


def game_fills_screen():
    """The game hides the status bar. When Android shows it for a moment (after a wake or a swipe) it lies above the overlay
    and takes taps meant for the lock, so wait until it is gone. If it stays, start the picture again."""
    for i in range(20):
        block = re.search(r"Window #\d+ Window\{\S+ \S+ StatusBar\}.*?(?=\n\s*Window #|\Z)", sh("dumpsys window windows"), re.S)
        if not block or "isVisible=false" in block.group(0):
            return
        if i == 8:
            sh("cmd statusbar collapse", check=False)
        if i == 12:
            sh("am start -S -n com.slesdrafts.testscreen/.ScreenActivity --es image phone-pick-gemgrab-gemfort-hover.jpg >/dev/null")
            time.sleep(6)
        time.sleep(1)
    print("  the status bar stays above the game")


sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
sh("settings put secure immersive_mode_confirmations confirmed", check=False)
sh("wm size 923x2000; wm density 370")
adb("logcat", "-c", check=False)
failed = []

# The parts are shared among several emulators at the same time (GROUP); without it one emulator does everything.
GROUPS = {
    "start": ("update over the installed version", "first start and pages", "draft by hand"),
    "live": ("live reads a phone draft", "ban phase beside the game", "live reads a tablet draft", "covered pick",
             "hidden during the match", "read through the window"),
    "looks": ("other looks", "marks in the game", "tap through"),
    "devices": ("screens of other devices", "nothing to see says so"),
    "update": ("updates itself by one tap", "opens again after the update", "updates itself quietly"),
    "again-1": ("again and again",),
    "again-2": ("again and again",),
}
GROUP = os.environ.get("GROUP", "")
WANTED = GROUPS[GROUP] + (() if GROUP == "update" else ("start live", "stop live")) if GROUP else None


def part(name):
    """Runs a part at once; the other parts still run after a failure, the run fails at the end."""
    def run(f):
        if WANTED and name not in WANTED and name != "the app rests":
            return
        try:
            f()
            alive()
            print(f"{name}: OK")
        except (SystemExit, subprocess.TimeoutExpired) as e:
            failed.append(name)
            print(f"{name}: FAILED - {e}")
            adb("logcat", "-b", "crash", "-c", check=False)
    return run


# Until this day the app may rest (engine/Break.kt). Then nothing but its break page can be reached, so every emulator checks
# the break instead of the pages. The app itself decides: once the server opens it, all parts below run as always.
BREAK_END = 1_799_103_600
BREAK = "Slengine is taking a break"
RESTS = False
if time.time() < BREAK_END:
    install("-r", APK)
    for _ in range(8):  # right after the boot an emulator can be slow or miss the start: wait until the app shows something
        app()
        if find(f"{BREAK}|Before you start", 15):
            break
    else:
        shot("no-start")
        raise SystemExit(f"The app shows neither its start nor the break: {texts()}")
    time.sleep(10)  # the server may open the app
    RESTS = not find("Before you start", 3)
    if RESTS:
        need(BREAK)
    adb("uninstall", PKG, check=False)
print("the app rests:", RESTS)
START = BREAK if RESTS else "Start live"


if os.path.exists("old.apk") and GROUP in ("", "start"):
    @part("update over the installed version")
    def _():
        install("old.apk")
        app()
        p = find("Allow", 8)  # the old version asks for notifications at its first start
        if p:
            sh(f"input tap {p[0]} {p[1]}")
            time.sleep(2)
        adb("logcat", "-b", "crash", "-c", check=False)
        install("-r", APK)
        app()
        # The break page has no notice before it: there the window of the new version covers everything at once.
        need(f"Before you start|{START}|Live starten" + ("|Slengine is up to date" if RESTS else ""), 60)  # who comes from a version without the notice gets it now
        for _ in range(5):  # right after the update a slow emulator can miss one of the two taps
            if not find("Before you start", 3):
                break
            box = [n for n in nodes() if n.get("checkable") == "true"]
            if not box or box[0].get("checked") != "true":
                tap("I have read this and use Slengine at my own risk.")
            tap("Continue")
        # Says what is new and waits. With nothing written it says "Small fixes" and closes by itself, often before it can be read.
        if json.loads(zipfile.ZipFile(APK).read("assets/neu.json")):
            need("Slengine is up to date", 60)
        shot("updated")
        if find("Continue", 3):
            tap("Continue")
        need(f"{START}|Live starten", 60)
    adb("uninstall", PKG, check=False)


# ── The app updates itself: version 1 of this app has to become the published one, from the real release page ──

def version():
    m = re.search(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}", check=False))
    return int(m.group(1)) if m else 0


def updated(wait):
    end = time.time() + wait
    while time.time() < end:
        if version() > 1:
            return True
        time.sleep(2)
    return False


def later(hours):
    """Needs adb root."""
    sh("settings put global auto_time 0")
    sh(f"date @{int(sh('date +%s').strip()) + hours * 3600}")


def update_log():
    return adb("logcat", "-d", "-s", "SlengineUpdate", check=False)[-2500:]


def old_version(window=False):
    """[window]: leave the offer of the new version open, it comes by itself and covers the start page."""
    adb("uninstall", PKG, check=False)
    adb("logcat", "-c", check=False)
    install("-r", "Slengine-old.apk")
    app()
    if not RESTS:
        need("Before you start", 60)
        tap("I have read this and use Slengine at my own risk."); tap("Continue")
    need("Update now", 90)
    if not window:
        tap("Later"); need(START, 30)
    if version() != 1:
        raise SystemExit(f"The old version has the number {version()}")


API = int(sh("getprop ro.build.version.sdk").strip())


@part("updates itself by one tap")
def _():
    old_version(window=True)
    shot("update-window")
    if "looks in the background" in update_log():
        raise SystemExit("The look in the background runs during the first start")
    need("Already loaded.*", 60); shot("update-loaded")  # on Wi-Fi it is there before the tap
    line = "New version available" if RESTS else "Update"
    tap("Later"); need(line); shot("update-line")  # the window goes, the line stays
    sh(f"am force-stop {PKG}"); app()
    need("New version available", 40)
    if find("Update now", 3):
        raise SystemExit("The window comes again for the same version")
    tap(line)
    if RESTS:
        tap("Update now")
    need("Android asks only once.*"); shot("update-right")
    tap("Continue")
    time.sleep(3); shot("update-switch")
    x, y = need("Allow from this source", 20)
    sh(f"input tap {x} {y}"); time.sleep(2)
    if "allow" not in sh(f"appops get {PKG} REQUEST_INSTALL_PACKAGES", check=False):
        raise SystemExit(f"The right was not given: {texts()}")
    sh("input keyevent 4")  # back in the app it goes on without another tap
    asked = False
    end = time.time() + 150
    while time.time() < end and version() == 1:
        p = find("(?i)install|update", 2) if "packageinstaller" in sh("dumpsys window | grep mCurrentFocus", check=False).lower() else None
        if p:
            asked = True
            shot("update-dialog")
            sh(f"input tap {p[0]} {p[1]}")
        time.sleep(1)
    print("  now version", version(), "| Android asked:", asked)
    if version() == 1:
        shot("update-stuck")
        raise SystemExit(f"Not updated. Visible: {texts()}\n{update_log()}")
    if asked and API >= 31:
        raise SystemExit("Android 12+ should not ask when the app updates itself")


@part("opens again after the update")
def _():
    old_version()
    sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
    sh("input keyevent 3"); time.sleep(2)
    adb("root", check=False); adb("wait-for-device"); time.sleep(2)
    p = f"/data/data/{PKG}/shared_prefs/slengine_update.xml"
    sh(f"am kill {PKG}"); time.sleep(2)
    now = int(sh("date +%s").strip()) * 1000
    # As after a tap on "Update"; Android starts the new version itself once it is installed.
    sh(f"o=$(stat -c %u:%g /data/data/{PKG}); echo '<?xml version=\"1.0\" encoding=\"utf-8\"?><map><long name=\"reopen\" value=\"{now}\" /></map>' > {p}; chown $o {p}; restorecon {p}")
    install("-r", APK)
    end = time.time() + 40
    while time.time() < end and PKG not in sh("dumpsys window | grep mCurrentFocus", check=False):
        time.sleep(1)
    shot("update-open-again")
    if PKG not in sh("dumpsys window | grep mCurrentFocus", check=False):
        raise SystemExit("The app did not open again")


@part("updates itself quietly")
def _():
    old_version()
    if API >= 33:
        sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
    sh("input keyevent 3"); time.sleep(3)
    adb("root", check=False); adb("wait-for-device"); time.sleep(2)
    # The note is spread over the first day after a release: without this the test fails on every day with a new version.
    later(26)
    job = f"cmd jobscheduler run -f {PKG} 4711"
    # Without the right it cannot go on alone: one notification, and a tap on it opens the window.
    print(" ", sh(job, check=False).strip()); time.sleep(12)
    sh("cmd statusbar expand-notifications"); time.sleep(3); shot("update-note")
    tap("New Slengine version"); need("Update now", 30)
    if "New Slengine version" in sh("dumpsys notification --noredact | grep android.title", check=False):
        raise SystemExit("The notification stays although the app is open")
    tap("Later")
    sh(f"appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
    sh("input keyevent 3"); time.sleep(3)
    print(" ", sh(job, check=False).strip())
    time.sleep(40)  # the app was in use just now and the screen is on: it only loads
    if version() != 1:
        raise SystemExit("Updated while the phone was in use")
    if "the phone is in use" not in update_log() and "waits for a tap" not in update_log():
        raise SystemExit("Not loaded:\n" + update_log())
    adb("root", check=False); adb("wait-for-device"); time.sleep(2)
    later(26)  # a day later nobody uses the phone
    sh("input keyevent 223"); time.sleep(4)
    print(" ", sh(job, check=False).strip())
    ok = updated(90 if API >= 31 else 20)
    sh("input keyevent 224; wm dismiss-keyguard", check=False); time.sleep(2)
    shot("update-quiet")
    print("  now version", version())
    if API >= 31 and not ok:
        raise SystemExit("Not updated:\n" + update_log())
    if API < 31:
        if ok:
            raise SystemExit("Android 10 cannot do that without asking")
        app(); need("New version available", 40)
        if "packageinstaller" in sh("dumpsys window | grep mCurrentFocus", check=False).lower():
            raise SystemExit("A dialog came out of nowhere")


if not GROUP:
    adb("uninstall", PKG, check=False)
if GROUP == "update":
    if failed:
        raise SystemExit("FAILED: " + ", ".join(failed))
    print("ALL OK")
    raise SystemExit(0)
install("-r", APK)
install("-r", SCREEN)
adb("logcat", "-c", check=False)


def resting():
    """Every way to the overlay is closed while the app rests."""
    sh(f"appops set {PKG} SYSTEM_ALERT_WINDOW allow")
    app()
    need(BREAK, 60); need("The app and the overlay are back on January 5.", 5); shot("break")
    if find("Start live|Before you start|Settings", 2):
        raise SystemExit("More than the break page can be reached")
    sh("svc wifi disable; svc data disable")  # also without an answer of the server
    sh(f"am force-stop {PKG}"); app(); need(BREAK, 60)
    sh("svc wifi enable; svc data enable"); time.sleep(10)
    # The way of the reminder over the game.
    sh(f"am start -n {PKG}/.MainActivity -a com.slesdrafts.slengine.action.START_LIVE >/dev/null"); time.sleep(4)
    shot("break-reminder")
    if "MediaProjection" in sh("dumpsys window | grep mCurrentFocus", check=False):
        raise SystemExit("Live asks for the screen")
    need(BREAK, 20)
    screen("phone-pick-gemgrab-gemfort-hover.jpg", 10); shot("break-game")
    if overlay():
        raise SystemExit("The overlay is there")


if RESTS:
    part("the app rests")(resting)
    if failed:
        raise SystemExit("FAILED: " + ", ".join(failed))
    print("ALL OK: the app rests, its other pages could not be checked")
    raise SystemExit(0)


@part("first start and pages")  # phone language (English)
def _():
    app()
    need("Before you start", 60); shot("notice")
    tap("Close app"); time.sleep(2)
    app(); need("Before you start", 60)  # not accepted: it asks again
    tap("Continue"); time.sleep(1); need("Before you start")  # nothing happens without the tick
    tap("I have read this and use Slengine at my own risk."); shot("notice-ticked"); tap("Continue")
    need("Start live", 60)
    sh(f"am force-stop {PKG}"); app()
    need("Start live", 60)
    if find("Before you start", 2):
        raise SystemExit("The notice comes a second time")
    time.sleep(4)
    shot("start")
    if find("Allow", 1):
        raise SystemExit("The app asks for a right before anything was tapped")
    for tab, text in (("Overlay", "Behavior"), ("History", "Recent drafts"), ("Settings", "Language")):
        tap(tab)
        need(text)
        shot(tab.lower())
    tap("Language"); tap("Deutsch"); need("Einstellungen"); tap("Sprache"); tap("English")
    tap("Connect"); need("Your profile"); shot("me")
    tap("Live")


if WANTED and "first start and pages" not in WANTED:
    app()
    need("Before you start", 60)
    tap("I have read this and use Slengine at my own risk."); tap("Continue")
    need("Start live", 60)


@part("draft by hand")
def _():
    app()
    tap("History"); tap("Manual"); need("Enter bans")
    tap("Go to picks")
    for _ in range(15):  # the list of brawlers is further down
        if find("8-Bit", 1):
            break
        drag(1500, 900)
    sh("svc wifi disable; svc data disable")  # a short gap in the network: the app has to recover on its own
    time.sleep(3)
    shot("manual-before-pick")
    tap("8-Bit", 3)
    shot("manual-after-pick")
    to_top()
    need("No connection to the Slengine", 40)
    shot("manual-offline")
    sh("svc wifi enable; svc data enable")
    for _ in range(20):
        time.sleep(3)
        if find("No connection to the Slengine", 1) is None:
            break
    else:
        shot("manual-still-offline")
        raise SystemExit("The app did not ask again after the network came back")
    time.sleep(4)
    shot("manual")
    need("Pick 2/6")
    tap("Close")


@part("start live")  # without the overlay right the system page opens, with it the capture dialog
def _():
    app()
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
        raise SystemExit(f"The floating window is missing after Start live. Visible: {texts()}")
    need("Stop live")
    shot("live-waiting")


@part("live reads a phone draft")
def _():
    screen("phone-pick-gemgrab-gemfort-hover.jpg", 25)
    shot("live-phone")
    app()
    need("Gem Fort", 10)
    shot("live-phone-app")


def memory(name):
    """Memory of our app next to the game: too much of it and Android closes the game."""
    m = re.search(r"TOTAL(?: PSS)?:?\s+(\d+)", sh("dumpsys meminfo " + PKG, check=False))
    mb = int(m.group(1)) // 1024 if m else -1
    print("memory", name, mb, "MB")
    return mb


@part("ban phase beside the game")  # here the text recognition starts: how much memory that takes, and that it is given back
def _():
    sh("wm size 1396x2000; wm density 320")
    memory("before the ban phase")
    screen("ipad-ban-empty-gemgrab-hardrockmine.jpg", 4)
    memory("ban phase after 4 s")
    time.sleep(20)
    shot("ban-phase")
    memory("ban phase after 24 s")
    if not overlay():
        raise SystemExit("The window is gone")


@part("live reads a tablet draft")  # the format changes while Live is running: five picks
def _():
    sh("wm size 1396x2000; wm density 320")
    screen("ipad-pick-knockout-flaringphoenix.jpg", 30)
    shot("live-tablet")
    app()
    tap("Flaring Phoenix", 10)  # the live map opens the board
    found = [k for k in ("Mandy", "Max", "Barley", "Najia", "Berry") if find(k, 4)]
    shot("live-tablet-app")
    print("read picks:", found)
    if len(found) < 5:
        raise SystemExit(f"only {found} of 5 picks were read")
    screen("ipad-pick-knockout-flaringphoenix.jpg", 8)
    memory("beside the draft")


sh(f"mkdir -p {FRAMES} && chmod 777 {FRAMES}", check=False)


@part("covered pick")  # window dragged onto the open sixth pick: it says so, "Move" makes room, nothing is forgotten
def _():
    screen("ipad-pick-knockout-flaringphoenix.jpg", 8)
    x0, y0, x1, y1 = overlay_rect()
    unit = (x1 - x0) / 448
    sh(f"input swipe {int(x0 + 60 * unit)} {int(y0 + 20 * unit)} {int(75 * unit)} {int(720 + 20 * unit)} 900")
    time.sleep(6)
    shot("covered")
    a = overlay_rect()
    if a[0] >= x0:
        raise SystemExit(f"The window did not follow the finger: {x0} -> {a[0]}")
    sh(f"input tap {int((a[0] + a[2]) / 2)} {int(a[1] + 68 * unit)}")
    time.sleep(4)
    shot("moved-aside")
    b = overlay_rect()
    if b[0] <= a[0]:
        raise SystemExit(f"The window did not make room: {a} -> {b}")
    before = live_log().count("recording follows")  # the evening's dark mode turns nothing: the window stays
    sh("cmd uimode night yes", check=False); time.sleep(3)
    c = overlay_rect()
    sh("cmd uimode night no", check=False); time.sleep(3)
    if c != b or overlay_rect() != b or live_log().count("recording follows") != before:
        raise SystemExit(f"Dark mode moved the window: {b} -> {c} -> {overlay_rect()}")
    app()
    found = [k for k in ("Mandy", "Max", "Barley", "Najia", "Berry") if find(k, 4)]
    if len(found) < 5:
        shot("covered-app")
        raise SystemExit(f"After covering only {found} of 5 picks are left. Visible: {texts()}\n{live_log()[-1500:]}")


def to(text, tab):
    """Opens a tab of the overlay page and scrolls until the text can be seen; returns its place."""
    to_top()  # the page keeps its place
    for _ in range(15):
        if find(tab, 1):
            break
        drag(1500, 1000)
    tap(tab)
    for _ in range(20):
        # The last hit: the page may name the same thing further up, too.
        top = bar_top()
        if top is None:  # this page always has the bar: not drawn yet, or no answer
            time.sleep(1)
            continue
        hits = settled(lambda: [p for p in all_of(text) if p[1] < top])
        if hits:
            return max(hits, key=lambda p: p[1])
        drag(1500, 1000)
    shot("not-found")
    print("  on the screen:", texts())
    raise SystemExit(f"{text} was not found on the tab {tab}")


def gallery(look):
    """Chooses a look, then opens the examples of it on the next tab: they must not end the app."""
    x, y = to(look, "Style")[:2]
    sh(f"input tap {x} {y}"); time.sleep(1)
    if look == "Pip":
        to("With ranks", "Marks")
    else:
        to("Brawler names", "Display")
    alive()


@part("other looks")  # every look while Live is running: its windows are there and still read the draft
def _():
    sh("wm size 923x2000; wm density 370")
    lost = []
    for look in ("Broadcast", "Cards", "Island", "Dock", "Side rail", "In game", "Strategist", "Pip", "Classic"):
        app()
        tap("Overlay")
        gallery(look)
        screen("phone-pick-gemgrab-gemfort-hover.jpg", 9)
        shot("look-" + look.lower().replace(" ", "-"))
        n = windows()
        print(look, "windows:", n)
        if n < 1 or (look in ("Broadcast", "Dock", "Island", "Side rail", "In game") and n < 2):
            lost.append(f"{look} ({n} windows)")
    app()
    tap("Live")
    need("Gem Fort", 10)
    memory("after all looks")
    if lost:
        raise SystemExit("Windows missing: " + ", ".join(lost))


@part("marks in the game")  # the best pick stands out, with and without the dark rest, nothing flickers and taps still reach the game
def _():
    def lines(what):
        return [l for l in adb("logcat", "-d", "-s", "SlengineLive", check=False).splitlines() if what in l]

    def touches():
        return adb("logcat", "-d", "-s", "TestScreen", check=False).count("touch ")

    app()
    tap("Overlay")
    x, y = to("With ranks", "Marks")[:2]
    sh(f"input tap {x} {y}"); time.sleep(1.5)
    if find("Turn on anyway", 4):  # the emulator counts as a weak device
        shot("heat-warning")
        tap("Turn on anyway")
    else:
        print("  no heat warning on this device")
    try:
        for dark in (False, True):
            if dark:
                sh("wm size 923x2000; wm density 370")
                app()
                x, y = to("Darken the rest", "Marks")[:2]
                sh(f"input tap {x} {y}"); time.sleep(1)
            n = len(lines("grid marks: "))
            # The best ban lies in sight here, beside the window; the phone pictures hide every suggestion under it.
            sh("wm size 1396x2000; wm density 320")
            screen("ipad-ban-empty-gemgrab-hardrockmine.jpg", 14)
            seen = [l for l in lines("grid marks: ")[n:] if " best at " in l]
            if not lines("grid marks: ")[n:] or " best at " not in lines("grid marks: ")[-1]:
                # The window made room for the map name and lies on the best ban now: up with it.
                a = overlay_rect()
                sh(f"input swipe {a[0] + 380} {a[1] + 40} {a[0] + 380} 45 1500"); time.sleep(6)
                print("  the window moved:", a, "->", overlay_rect())
                seen = [l for l in lines("grid marks: ")[n:] if " best at " in l]
            shot(f"marks-{'dark' if dark else 'bright'}")
            if not seen:
                raise SystemExit("No mark in the game\n" + live_log()[-3000:])
            print("  " + seen[-1].split("grid marks: ")[1], "windows:", windows())
            d, m = len(lines("grid dark: ")), len(lines("grid marks: "))
            time.sleep(8)
            d, m = len(lines("grid dark: ")) - d, len(lines("grid marks: ")) - m
            if d or m:
                raise SystemExit(f"The marks flicker: light changed {d} times, marks {m} times on a still screen")
            # By name: while the screen still turns, the same brawler lies elsewhere.
            names = [set(re.search(r"\((.*?)\) best at", l).group(1).split(", ")) for l in seen]
            if any(k - names[-1] for k in names):
                raise SystemExit(f"Another brawler was marked first: {seen}")
            bx, by = map(int, re.search(r"best at (\d+),(\d+)", seen[-1]).groups())
            t = touches()
            sh(f"input tap {bx} {by}"); time.sleep(1)
            if touches() != t + 1:
                raise SystemExit("The tap on the marked brawler did not reach the game")
    finally:
        sh("wm size 923x2000; wm density 370")
        app()
        x, y = to("Off", "Marks")[:2]
        sh(f"input tap {x} {y}"); time.sleep(1)


@part("tap through")  # taps on the window reach the game, the lock makes the window usable again
def _():
    def touches():
        return adb("logcat", "-d", "-s", "TestScreen", check=False).count("touch ")

    def switch():
        app()
        tap("Overlay")
        x, y = to("Tap through", "Behavior")[:2]
        before = bool(all_of("Transparency"))  # stands below the switch only while it is on
        sh(f"input tap {x} {y}"); time.sleep(1)
        drag(1400, 1000)
        now = bool(all_of("Transparency"))
        print(f"  switch at {x},{y}, bar at {bar_top()}, on: {before} -> {now}")
        screen("phone-pick-gemgrab-gemfort-hover.jpg", 6)

    screen("phone-pick-gemgrab-gemfort-hover.jpg", 6)
    x0, y0, x1, y1 = overlay_rect()
    x, y = x0 + (x1 - x0) // 4, y0 + (y1 - y0) * 2 // 3
    n = touches()
    sh(f"input tap {x} {y}"); time.sleep(1)
    if touches() != n:
        raise SystemExit("The usable window let a tap through")
    switch()
    for _ in range(12):  # while the window has something to say, it stays usable; "Move" makes room
        if windows() == 2:
            break
        a = overlay_rect()
        k = (a[2] - a[0]) / 448
        sh(f"input tap {int(a[2] - 40 * k)} {int(a[1] + 68 * k)}"); time.sleep(2)
    game_fills_screen()
    shot("tap-through")
    x0, y0, x1, y1 = overlay_rect()
    x, y = x0 + (x1 - x0) // 4, y0 + (y1 - y0) * 2 // 3
    if windows() != 2:
        raise SystemExit(f"Window and lock expected, {windows()} windows found")
    n = touches()
    sh(f"input tap {x} {y}"); time.sleep(1)
    if touches() != n + 1:
        raise SystemExit("The tap did not reach the game")
    unit = (x1 - x0) / 448
    sh(f"input tap {int(x1 - 21 * unit)} {int(y0 + 21 * unit)}"); time.sleep(2)
    if windows() != 1:
        raise SystemExit("The lock did not make the window usable again")
    n = touches()
    sh(f"input tap {x} {y}"); time.sleep(1)
    if touches() != n:
        raise SystemExit("The window still lets taps through")


@part("again and again")  # turning, switching and dragging many times: the draft is found every time
def _():
    def state():
        l = [x for x in adb("logcat", "-d", "-s", "SlengineLive", check=False).splitlines() if "draft: " in x]
        return l[-1].split("draft: ")[1].strip() if l else "never"

    def seen(wait=10):  # the last word counts, once it stays the same for two seconds
        end = time.time() + wait
        while time.time() < end:
            if state() == "found":
                time.sleep(2)
                if state() == "found":
                    return True
            time.sleep(0.5)
        return False

    def why():  # what the app itself saw, for the search
        print(f"-- {i}: " + "\n   ".join(adb("logcat", "-d", "-s", "SlengineLive", check=False).splitlines()[-7:]))

    bad = []
    for i in range(12 if GROUP else 24):
        app()
        time.sleep(2)
        tablet = i % 2 == 1
        sh("wm size 1396x2000; wm density 320" if tablet else "wm size 923x2000; wm density 370")
        screen("ipad-pick-knockout-flaringphoenix.jpg" if tablet else "phone-pick-gemgrab-gemfort-hover.jpg", 3)
        if not seen():
            bad.append(f"{i} after switching")
            why()
            shot(f"again-{i}-switch")
            continue
        x0, y0, x1, y1 = overlay_rect()
        unit = (x1 - x0) / 448
        x, y = int(x0 + 60 * unit), int(y0 + 20 * unit)
        sh(f"input swipe {x} {y} {int(75 * unit)} {720 if tablet else 480} 900")
        time.sleep(3)
        if not seen():
            bad.append(f"{i} after dragging")
            why()
            shot(f"again-{i}-drag")
        a = overlay_rect()
        sh(f"input swipe {int(a[0] + 60 * unit)} {int(a[1] + 20 * unit)} {x} {y} 900")
        time.sleep(1)
    keep_frames()
    if bad:
        raise SystemExit("The draft was lost: " + ", ".join(bad))


@part("nothing to see says so")
def _():  # before any draft, so the window is there to say it
    sh("wm size 2136x3200; wm density 400")
    screen("match", 4)
    adb("logcat", "-c", check=False)
    screen("black", 14)
    shot("black")
    if "problem: BLACK" not in live_log():
        raise SystemExit("A black recording is not reported: " + live_log()[-1500:])
    screen("ipad-pick-knockout-flaringphoenix.jpg", 10)
    shot("after-black")
    if "problem: NONE" not in live_log():
        raise SystemExit("The message stays although pictures come again: " + live_log()[-1500:])
    app()
    tap("Settings")
    for _ in range(8):
        if find("Not working\\?", 1):
            break
        sh("input swipe 1000 2400 1000 1200 300"); time.sleep(1)
    tap("Not working\\?")
    for _ in range(4):
        if find("Copy error report", 1):
            break
        sh("input swipe 1000 2400 1000 1600 300"); time.sleep(1)
    shot("error-report")
    tap("Copy error report"); need("Copied", 5)


@part("screens of other devices")  # the format changes while Live is running, as after turning, unfolding or another resolution
def _():
    bad = []
    # Xiaomi Pad 7, 16:10, 4:3, foldable opened, 16:9, 18:9, 20:9 small, 21:9 (short side x long side, density)
    for w, h, d in ((2136, 3200, 400), (1200, 1920, 280), (800, 1280, 200), (1536, 2048, 320), (1840, 2208, 420),
                    (1080, 1920, 420), (1080, 2160, 440), (720, 1600, 300), (1080, 2520, 420)):
        screen("match", 3)  # first away from the last draft: it would be read in the new size before the log is emptied
        sh(f"wm size {w}x{h}; wm density {d}")
        screen("match", 4)
        adb("logcat", "-c", check=False)
        screen("ipad-pick-knockout-flaringphoenix.jpg", 3)
        end = time.time() + 15
        while time.time() < end and "reads FLARINGPHOENIX" not in live_log():
            time.sleep(1)
        time.sleep(2)
        shot(f"device-{w}x{h}")
        if "reads FLARINGPHOENIX" not in live_log():
            bad.append(f"{w}x{h}")
            print(f"-- {w}x{h}:\n" + live_log()[-1500:])
        else:
            print(f"{w}x{h}: read")
    sh("wm size 923x2000; wm density 370")
    if bad:
        raise SystemExit("Not read on: " + ", ".join(bad))


@part("hidden during the match")  # the draft is over: the window goes; the next draft: it is back
def _():
    def on_screen():
        """Our floating windows that really have something on the screen."""
        n = 0
        for block in re.split(r"\n\s*Window #\d+ ", sh("dumpsys window windows")):
            head = block.split("\n")[0]
            if PKG in head and "MainActivity" not in head and "mHasSurface=true" in block:
                n += 1
        return n

    def until(want, wait):
        end = time.time() + wait
        while time.time() < end:
            if (on_screen() > 0) == want:
                return True
            time.sleep(.5)
        return False

    sh("wm size 923x2000; wm density 370")
    for i in range(3):
        screen("phone-pick-gemgrab-gemfort-hover.jpg", 6)
        if not until(True, 8):
            shot("match-missing")
            keep_frames()
            raise SystemExit(f"Round {i}: no window beside the draft")
        screen("match", 3)
        if not until(True, 1):
            raise SystemExit(f"Round {i}: the window left too early")
        if not until(False, 20):
            shot("match-stays")
            raise SystemExit(f"Round {i}: the window stays during the match")
        shot("match")
    app()  # who misses the window opens the app; back in the match it has to be there, without a new start of Live
    screen("match", 0)
    if not until(True, 10):
        shot("match-not-back-after-app")
        raise SystemExit("The window did not come back after opening the app")
    t = time.time()
    screen("phone-pick-gemgrab-gemfort-hover.jpg", 0)
    if not until(True, 10):
        shot("match-not-back")
        raise SystemExit("The window did not come back with the next draft")
    print(f"back after {time.time() - t:.1f} s")
    time.sleep(3)
    shot("match-back")


@part("stop live")
def _():
    app()
    tap("Stop live", 10)
    time.sleep(3)
    if overlay():
        raise SystemExit("The floating window stays after Stop live")
    print("texts at the end:", texts())
    shot("stopped")
    if sh(f"pidof {PKG}", check=False).strip() == "":
        raise SystemExit("The app is not running any more")


@part("read through the window")  # Android 14+: only the game is recorded, so the window hides nothing
def _():
    if int(sh("getprop ro.build.version.sdk").strip()) < 34:
        print("not offered on this Android")
        return
    sh("wm size 1396x2000; wm density 320")
    screen("ipad-pick-knockout-flaringphoenix.jpg", 3)
    app()
    tap("Overlay")
    x, y = to("Read through the window", "Behavior")[:2]
    sh(f"input tap {x} {y}"); time.sleep(1)
    shot("through-setting")
    tap("Live")
    adb("logcat", "-c", check=False)
    tap("Start live")
    time.sleep(3)
    shot("through-dialog")
    print("dialog:", texts())
    if not find("A single app|Share one app|Single app", 3):
        for entry in ("Entire screen|Share entire screen",):
            p = find(entry, 3)
            if p:
                sh(f"input tap {p[0]} {p[1]}"); time.sleep(2)
        p = find("A single app|Share one app|Single app", 3)
        if p is None:
            print("This Android only records the whole screen:", texts())
            return
        sh(f"input tap {p[0]} {p[1]}"); time.sleep(2)
    tap("Start|Start now|Next|Share screen|Continue")
    time.sleep(4)
    shot("through-apps")
    print("apps:", texts())
    for _ in range(5):
        if find("Test screen", 2):
            break
        sh("input swipe 700 1700 700 900 300"); time.sleep(1)
    tap("Test screen")
    time.sleep(5)
    screen("ipad-pick-knockout-flaringphoenix.jpg", 6)
    x0, y0, x1, y1 = overlay_rect()
    unit = (x1 - x0) / 448
    # Over the red team and a part of the blue one.
    sh(f"input swipe {int(x0 + 60 * unit)} {int(y0 + 20 * unit)} {int(75 * unit)} {int(720 + 20 * unit)} 900")
    time.sleep(12)
    shot("through-covered")
    log = adb("logcat", "-d", "-s", "SlengineLive", check=False)
    print(log[-2500:])
    if "own window in the picture: false" not in log:
        raise SystemExit("The app did not notice that its window is not in the picture")
    app()
    tap("Flaring Phoenix", 10)  # the live map opens the board
    found = [k for k in ("Mandy", "Max", "Barley", "Najia", "Berry") if find(k, 4)]
    shot("through-app")
    if len(found) < 5:
        raise SystemExit(f"Only {found} of 5 picks were read behind the window")


print(adb("logcat", "-d", "-s", "SlengineLive", check=False)[-3000:])
print("problems reported by the app:", [l[-40:] for l in live_log().splitlines() if "problem: " in l])
if failed:
    raise SystemExit("FAILED: " + ", ".join(failed))
print("ALL OK")
