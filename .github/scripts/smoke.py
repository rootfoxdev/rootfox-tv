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
# Android's own full screen tip takes the first key press
adb("shell", "settings", "put", "secure", "immersive_mode_confirmations", "confirmed")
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
for name in ("search", "live", "downloads", "library"):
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
        for _ in range(3): adb("shell", "input", "swipe", "500", "200", "500", "900"); time.sleep(1)
        tap("Download button"); shot("07_download_handler"); adb("shell", "input", "keyevent", "4"); time.sleep(1)
        alive("rootfox settings")
adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d",
    "cloudstreamrepo://raw.githubusercontent.com/recloudstream/extensions/master/repo.json", PKG)
time.sleep(10); shot("08_repo_confirm"); alive("repo link")
if tap("Add repository", wait=8):
    shot("08b_repo_added"); tap("Open repository", wait=8); shot("08c_repo_open"); alive("repo open")
    print("repo screen:", [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")][:60])
    adb("shell", "input", "keyevent", "4"); time.sleep(1)

# Live TV, with the test channels from live_server.py
served = pathlib.Path(sys.argv[2])
def key(code, wait=1.5): adb("shell", "input", "keyevent", str(code)); time.sleep(wait)
def texts(): return [n.get("text") or n.get("content-desc") for n in nodes() if n.get("text") or n.get("content-desc")]
def need(what, ok):
    if not ok:
        shot("10_failed"); print(texts()); print(served.read_text()[-1500:]); sys.exit("Live TV: " + what)
def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"): key(4)
def wait_served(path, count=1, since=0):
    for _ in range(40):
        if served.read_text()[since:].count(path) >= count: return True
        time.sleep(1)
    return False

adb("shell", "am", "start", "-n", START, "-a", "android.intent.action.VIEW", "-d", "rootfox:live"); time.sleep(4)
shot("10_live_empty"); need("no add button", tap("Add playlist"))
shot("10b_live_add"); need("no link field", tap("M3U link"))
adb("shell", "input", "text", "http://10.0.2.2:8099/list.m3u"); time.sleep(1); hide_keyboard(); shot("10c_live_link")
need("no add", tap("Add")); time.sleep(1); shot("10d_live_http")
need("plain http was used without asking", served.read_text().strip() == "")
need("not asked about http", tap("Allow for Live TV", wait=5)); shot("10e_live_channels")
seen = " ".join(texts()); print("channels:", seen)
for text in ("Test One", "Test Two", "Morning test card", "Evening test card", "News", "Sport"): need(text + " is missing", text in seen)
tap("Add to favourites"); tap("Favourites"); shot("10f_live_favourites")
need("favourite", "Test One" in texts() and "Test Two" not in texts()); tap("All")
tap("Test One", wait=0); need("the first channel does not play", wait_served(".ts", 3)); time.sleep(5); shot("10g_live_one"); alive("channel one")
if "tv" in sys.argv[1]: key(23, 1)
else: adb("shell", "input", "tap", "1200", "300"); time.sleep(1)
shot("10g_live_one_controls"); time.sleep(5)
mark = len(served.read_text())
key(166); need("channel up does not work", wait_served("GET /two", 1, mark)); time.sleep(6); shot("10h_live_two"); alive("channel two")
mark = len(served.read_text())
key(167); need("channel down does not work", wait_served(".ts", 2, mark)); time.sleep(5); shot("10i_live_one_again"); alive("channel one again")
key(4, 3)
if "Test Two" not in texts(): key(4, 3)
shot("10j_live_back"); need("back does not return to the channels", "Test Two" in texts())
tap("Recent"); shot("10k_live_recent"); need("recent", "Test Three" not in texts() and "Test Two" in texts()); tap("All")
tap("Test Three", wait=12); shot("10l_live_broken"); alive("broken channel"); key(4, 3)
if "tv" in sys.argv[1]:
    # Only with the remote: side bar, Live TV, first channel
    tap("Home", wait=3)
    def focused():
        # The labels of the focused element and of everything in it
        for n in nodes():
            if n.get("focused") == "true":
                return " ".join(filter(None, (m.get("text") or m.get("content-desc") for m in n.iter("node")))) + " " + n.get("resource-id", "")
        return ""
    def press_until(code, what, tries):
        for _ in range(tries):
            at = focused(); print("focus:", at)
            if what in at: return True
            key(code, 1)
        return what in focused()
    press_until(21, "navigation_home", 4)
    need("remote can't reach the tab", press_until(20, "navigation_live_tv", 8)); key(23, 4); shot("11b_remote_live")
    if "navigation_" in focused(): key(22, 2)
    shot("11c_remote_right")
    need("remote can't reach a channel", press_until(20, "Test One", 6)); shot("11d_remote_channel")
    mark = len(served.read_text()); key(23, 0); need("remote can't play", wait_served(".ts", 2, mark)); time.sleep(4); shot("11e_remote_play")
    key(166, 6); key(4, 3)
    if "Test Two" not in texts(): key(4, 3)
    at = focused(); print("focus after the player:", at); shot("11f_remote_back"); need("focus is lost after the player", "Test One" in at)
    for _ in range(5): key(20, .7)
    at = focused(); print("focus at the end:", at); shot("11g_remote_end"); need("focus left the list", "Test Three" in at)
    key(21, 1); at = focused(); print("focus left:", at); need("can't go back to the side bar", "navigation_" in at)
    key(4, 3)

adb("shell", "input", "keyevent", "3"); time.sleep(2); shot("09_launcher")
crash = adb("logcat", "-d", "-b", "crash")
(out / "logcat.txt").write_text(adb("logcat", "-d", "*:W")[-400000:])
print(crash)
if PKG in crash: sys.exit("the app crashed")
print("SMOKE OK")
