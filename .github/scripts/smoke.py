"""Starts the app on an emulator, walks through the main screens and saves a screenshot of each."""
import os, re, subprocess, sys, time, pathlib
import xml.etree.ElementTree as ET

out = pathlib.Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
PKG = os.environ.get("PKG", "dev.rootfox.tv")
TAPS = os.environ.get("TAPS") == "1"
START = f"{PKG}/com.lagradost.cloudstream3.ui.account.AccountSelectActivity2"

def adb(*args, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    return r.stdout if binary else r.stdout.decode(errors="replace")

def shot(name):
    (out / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))

def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try:
        return list(ET.fromstring(adb("shell", "cat", "/sdcard/ui.xml")).iter("node"))
    except ET.ParseError:
        return []

def tap(*texts, wait=2.0):
    for n in nodes():
        label = n.get("text") or n.get("content-desc") or ""
        if label.lower() in [t.lower() for t in texts]:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(wait)
            return True
    print("not found:", texts, [n.get("text") for n in nodes() if n.get("text")][:25])
    return False

def alive(step):
    if not adb("shell", "pidof", PKG).strip():
        print(adb("logcat", "-d", "-b", "crash"))
        sys.exit(f"app is not running after: {step}")

adb("logcat", "-c")
adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
print(adb("shell", "am", "start", "-W", "-n", START))
time.sleep(12); shot("01_first_start"); alive("start")
if not tap("Close"): sys.exit("no welcome screen")
time.sleep(6); shot("01b_after_close"); alive("close")
# The test build has no real version number, so it always finds an update
if any(n.get("text", "").startswith("New update") for n in nodes()): tap("Cancel")
if any(n.get("text", "") == "Close" for n in nodes()): sys.exit("welcome screen came back")
for i in range(8):
    if not tap("Next", "Done", "Skip setup", "Dismiss"): break
    shot(f"02_setup_{i}"); alive("setup")
time.sleep(4); shot("03_home")
if not any(n.get("text") == "Add a source" for n in nodes()): sys.exit("Home does not say that there is no source")
for name in ("search", "downloads", "library"):
    if TAPS: tap(name.capitalize())
    else: adb("shell", "am", "start", "-n", START, "-a", "android.intent.action.VIEW", "-d", f"rootfox:{name}")
    time.sleep(5); shot(f"04_{name}"); alive(name)
if not tap("Settings"): sys.exit("no settings tab")
else:
    shot("05_settings"); alive("settings")
    if not tap("Rootfox TV"): sys.exit("no Rootfox settings")
    else:
        shot("06_rootfox_settings")
        adb("shell", "input", "swipe", "500", "900", "500", "200"); time.sleep(1); shot("06b_rootfox_settings_end")
        adb("shell", "input", "swipe", "500", "200", "500", "900"); time.sleep(1)
        tap("Download button"); shot("07_download_handler"); adb("shell", "input", "keyevent", "4"); time.sleep(1)
        alive("rootfox settings")
adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d",
    "cloudstreamrepo://raw.githubusercontent.com/recloudstream/extensions/master/repo.json", PKG)
time.sleep(10); shot("08_repo_confirm"); alive("repo link")
if tap("Add repository", wait=8):
    shot("08b_repo_added"); tap("Open repository", wait=8); shot("08c_repo_open"); alive("repo open")
    print("repo screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")][:60])
    adb("shell", "input", "keyevent", "4"); time.sleep(1)
adb("shell", "input", "keyevent", "3"); time.sleep(2); shot("09_launcher")
crash = adb("logcat", "-d", "-b", "crash")
(out / "logcat.txt").write_text(adb("logcat", "-d", "*:W")[-400000:])
print(crash)
if PKG in crash: sys.exit("the app crashed")
print("SMOKE OK")
