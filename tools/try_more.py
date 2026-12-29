"""Acceptance checks that need a real phone: kills during saves, 1,000 items, waits across restarts, and an app that tries to read the screen."""
from phone import *

adb("install", "-r", sys.argv[1]); adb("install", "-r", sys.argv[2]); adb("logcat", "-c", check=False); start(); see("Get started"); set_up(); step("vault created")
ANDROID = int(adb("shell", "getprop", "ro.build.version.sdk"))

# Q2: closing the app by force in the middle of saves must leave a vault that opens, with no damaged item.
def test_tools():
    tap("Settings"); see("Unlocking")
    # A slow emulator can lose a tap, so this looks after each one from the seventh on.
    for i in range(12):
        tap_start("Pass Vault 0")
        if i >= 6 and "Test tools" in texts(nodes()): return
    fail("Test tools didn't open")
for seconds in (1.0, 2.3):
    test_tools(); tap("Add 1,000 sample items"); time.sleep(seconds); stop(); start(); unlock(); see("Sample 0001")
    fill("Search titles", "Damaged"); see("No titles match"); step(f"vault opens after a forced close {seconds} s into saving, and no item is damaged"); tap("Clear search"); hide_keyboard()

# Q1
test_tools(); t = time.time(); tap("Add 1,000 sample items"); see("1000 items added", 150); print(f"  1,000 saves took {time.time() - t:.0f} s", flush=True)
stop(); start(); see("Unlock your vault"); fill("Master password", PW); t = time.time(); tap("Unlock"); see("Sample 0001"); step(f"over 1,000 items listed {time.time() - t:.1f} s after tapping Unlock, including test overhead")
hide_keyboard(); adb("shell", "dumpsys", "gfxinfo", APP, "reset")
for _ in range(8): adb("shell", "input", "swipe", "500", "1500", "500", "500", "150")
print("  scrolling (this emulator has no graphics chip):", [l.strip() for l in adb("shell", "dumpsys", "gfxinfo", APP).splitlines() if re.search("Total frames|Janky frames:|50th|90th", l)], flush=True)
stop(); start(); unlock(); see("Sample 0001"); fill("Search titles", "Sample 0999"); see("Sample 0999"); hide_keyboard(); step("search finds an item far down the list")

# S17: restarting the app or the phone must not end a wait.
tap("Clear search"); hide_keyboard(); tap("Lock now"); fill("Master password", "wrongwrong11")
for _ in range(8):
    if any("Too many wrong tries" in t for t in texts(nodes())): break
    tap("Unlock"); time.sleep(2)
see("Too many wrong tries"); stop(); start(); see("Too many wrong tries"); step("the wait survives an app restart")
adb("reboot", check=False); time.sleep(15); adb("wait-for-device", check=False)
for _ in range(90):
    if adb("shell", "getprop", "sys.boot_completed", check=False).strip() == "1": break
    time.sleep(2)
else: fail("The phone didn't restart")
time.sleep(8); adb("shell", "wm", "dismiss-keyguard", check=False); start(); see("Too many wrong tries", 40); step("the wait survives a phone restart")
time.sleep(32); fill("Master password", PW); tap("Unlock"); see("Sample 0001"); step("after the wait, the right password works")

# An app with accessibility access, but not an accessibility tool, tries to read everything.
def spied(): return adb("logcat", "-d", "-s", "Spy:I")
adb("shell", "settings", "put", "secure", "enabled_accessibility_services", "com.itbutik.passvault.spy/.Spy"); adb("shell", "settings", "put", "secure", "accessibility_enabled", "1"); time.sleep(3)
adb("logcat", "-c", check=False); adb("shell", "am", "start", "-a", "android.settings.SETTINGS"); time.sleep(5)
if "Spy" not in spied() or not re.search("Network|Connected|Display|Battery", spied()): fail("The spy app itself doesn't work, so this check proves nothing: " + spied()[-600:])
print("  the spy app can read Android's Settings", flush=True)
stop(); adb("logcat", "-c", check=False); start(); time.sleep(4)
# Looking at the screen pauses other accessibility apps for a moment, so the spy gets time to come back before anything is typed.
box = next((n for n in see("Unlock your vault") if n.get("password") == "true"), None) or fail("No password box")
x1, y1, x2, y2 = map(int, re.findall(r"\d+", box.get("bounds"))); time.sleep(3); adb("logcat", "-c", check=False)
adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(2); adb("shell", "input", "text", PW); time.sleep(3); typed = spied()
hide_keyboard(); tap("Unlock"); see("Sample 0001"); time.sleep(3); adb("logcat", "-c", check=False); adb("shell", "input", "swipe", "500", "1500", "500", "900", "300"); time.sleep(4); listed = spied()
if PW in typed: fail("The spy app read the typed master password")
step("the spy app can't read a typed password")
print(f"  what it saw while typing: {typed[-300:]!r}\n  what it saw in the list: {listed[-300:]!r}", flush=True)
if ANDROID >= 34:
    if "Sample" in listed or "Unlock your vault" in typed: fail("The spy app can read the screen")
    step("the spy app can't read anything in the app")
else: print(f"  Android {ANDROID} has no way to hide the rest of the screen from it: titles visible = {'Sample' in listed}", flush=True)

if adb("logcat", "-d", "-b", "crash", check=False).count(APP): fail("The app crashed")
step("no crashes")
