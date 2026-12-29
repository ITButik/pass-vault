"""Uses the finished APK the way a person would, on a connected emulator: real encryption, storage and secure keys."""
from phone import *

adb("install", "-r", sys.argv[1]); adb("logcat", "-c", check=False); start()
see("Get started"); step("first launch")
if "SECURE" not in adb("shell", "dumpsys", "window", "windows"): fail("Screenshots are not blocked")
step("screenshots blocked")
tap("Get started"); fill("Master password", PW); fill("Type it again", PW); tap("Continue")
fill("Recovery code", CODE); fill("Type the code again", CODE); tap("Continue")
see("No fingerprint is set up"); step("vault created"); tap("Continue"); see("Add your first item")

tap("Add first item"); tap("Login"); fill("Title", ITEM); fill("Username", "asha"); fill("Password", SECRET); tap("Save"); see(ITEM); step("item saved")

adb("shell", "am", "force-stop", APP); start(); see("Unlock your vault"); step("locked after closing the app")
fill("Master password", "wrongwrong11"); tap("Unlock"); see("4 tries left"); step("wrong password refused")
fill("Master password", PW)  # added after the wrong one, so still wrong
tap("Unlock"); see("3 tries left")
adb("shell", "am", "force-stop", APP); start(); see("Unlock your vault")
fill("Master password", PW); t = time.time(); tap("Unlock"); see(ITEM); step(f"unlocked ({time.time()-t:.1f} s including test overhead)")

tap(ITEM); see("Copy Password")
if any(SECRET in t for t in texts(nodes())): fail("The password was visible before tapping Show")
tap("Show Password"); see(SECRET); step("item opens and reveals its password")
def paste(): tap("Search titles", True); adb("shell", "input", "keyevent", "279"); time.sleep(1); return any(SECRET in t for t in texts(nodes()))
def clearing(): return "ClipboardCleaner" in adb("shell", "dumpsys jobscheduler | grep 'JOB #' | grep passvault || true")
tap("Copy Password"); see("Clears in 30 seconds"); tap("Back")
if not clearing(): fail("Clearing the clipboard wasn't scheduled")
if not paste(): fail("The copied password couldn't be pasted")
tap("Clear search"); hide_keyboard(); adb("shell", "input", "keyevent", "3"); time.sleep(35)
if clearing(): fail("The clipboard wasn't cleared while the app was in the background")
start(); see(ITEM)
if paste(): fail("The copied password was still on the clipboard")
hide_keyboard(); step("copied password cleared after 30 seconds")

tap(ITEM); tap("Change lock"); tap("Unique key"); tap("Save lock")
fill("Unique key", KEY); fill("Type the key again", KEY); tap("I understand"); tap("Save key"); see("Delete item"); step("item locked with a unique key")
tap("Back"); tap(ITEM); see("Unique key needed"); fill("Unique key", "wrongwrong11"); tap("Open item"); see("4 tries left"); step("wrong unique key refused")
def open_locked():
    tap(ITEM); see("Unique key needed"); fill("Unique key", KEY); tap("Open item"); see("Copy Password"); tap("Show Password"); see(SECRET); tap("Back"); see("Search titles")
adb("shell", "am", "force-stop", APP); start(); see("Unlock your vault"); fill("Master password", PW); tap("Unlock"); see(ITEM); open_locked(); step("right unique key opens it after a restart")

adb("shell", "input", "keyevent", "26"); time.sleep(3); adb("shell", "input", "keyevent", "224"); adb("shell", "wm", "dismiss-keyguard"); start()
see("Unlock your vault"); step("locked when the screen turned off")
tap("Forgot it? Use recovery code"); fill("Recovery code", CODE); tap("Continue"); see("Your code is correct")
fill("New master password", PW2); fill("Type it again", PW2); tap("Continue"); see(ITEM); step("recovery code set a new master password")
tap("Lock now"); fill("Master password", PW2); tap("Unlock"); see(ITEM); open_locked(); step("new password works, and the unique key still opens its item")

def tap_any(*names):
    """Android's file picker differs between versions, so several names are accepted."""
    for _ in range(8):
        # The keyboard can cover the picker's Save button, which then has no size. Back closes the keyboard first.
        if keyboard_open(): print("  keyboard open over the file picker", flush=True); adb("shell", "input", "keyevent", "4"); time.sleep(1)
        for n in nodes():
            if any(x.lower() == t.lower() for t in (n.get("text") or "", n.get("content-desc") or "") for x in names):
                if press(n): return
                # Android 11's inspection tool leaves out the bottom strip of the screen, where the picker's Save button is.
                w, h = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
                print("  button is in the strip above the navigation bar", flush=True)
                adb("shell", "input", "tap", str(w * 88 // 100), str(h - 198)); time.sleep(1); return
        time.sleep(1)
    fail(f"Couldn't tap any of: {names}")
def touch(n):
    """A touch through the emulator's own touchscreen, so Android sees a real finger."""
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds"))); x, y = str((x1 + x2) // 2), str((y1 + y2) // 2)
    out = adb("emu", "event", "mouse", x, y, "0", "1", check=False); time.sleep(.12); out += adb("emu", "event", "mouse", x, y, "0", "0", check=False)
    print("  touchscreen answered:", out.split(), flush=True)
def by_keyboard(n):
    for _ in range(12):
        adb("shell", "input", "keyevent", "61")  # Tab
        if any(f.get("focused") == "true" and f.get("bounds") != "[0,0][0,0]" and any(n.get("text") == c.get("text") for c in f.iter("node")) for f in nodes()): break
    adb("shell", "input", "keyevent", "66")  # Enter
def find_in_picker(start_of_name):
    """Android 11's picker ignores artificial taps on files, so other ways are tried too. The one that works is logged."""
    for name, choose in (("artificial tap", press), ("touchscreen", touch), ("keyboard", by_keyboard), ("touchscreen again", touch)):
        n = next((n for n in nodes() if (n.get("text") or "").startswith(start_of_name)), None)
        if n is None: time.sleep(2); continue
        choose(n); time.sleep(3)
        if not any(t.startswith(start_of_name) for t in texts(nodes())): print(f"  file chosen by {name}", flush=True); return
        print(f"  file not chosen by {name}", flush=True)
    fail(f"The file picker doesn't open: {start_of_name}")
tap("Settings"); tap("Make a backup"); fill("Backup password", OWN)
def box_top(label):
    for n in nodes():
        if n.get("content-desc") == label:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
            if y2 - y1 > 60: return y1
tap("Backup password", True); time.sleep(2); print("  keyboard open:", keyboard_open(), flush=True)
for i in range(6):
    print(f"  after {i} swipes: first box {box_top('Backup password')}, second box {box_top('Type it again')}", flush=True)
    if box_top("Type it again"): break
    adb("shell", "input", "swipe", "500", "900", "500", "500", "600"); time.sleep(1.5)
else: fail("The second password box can't be reached above the keyboard")
step(f"second password box reached above the keyboard after {i} swipes")
fill("Type it again", OWN); tap("Continue")
see("Approve this backup"); fill("Master password", PW2); tap("Choose where to save"); time.sleep(4); hide_keyboard(); tap_any("Save"); see("1 item saved and checked"); tap("Done"); see("Last backup: today"); step("backup saved with Android's file picker")
found = adb("shell", "find /sdcard/ -name 'PassVault-*.pvb' 2>/dev/null", check=False).split()
if not found: fail("The backup file isn't on the phone")
data = subprocess.run(["adb", "exec-out", "cat", found[0]], capture_output=True, timeout=60).stdout
if not data.startswith(b"PASSVAULT") or any(w.encode() in data for w in (ITEM, SECRET, KEY, OWN, PW2, "asha", "Login")): fail("The backup file has readable data in it")
step(f"nothing readable in the backup file ({len(data)} bytes)")
tap("Back"); tap("Add"); tap("Wi-Fi"); fill("Title", "ExtraItem"); fill("Network name", "x"); tap("Save"); see("ExtraItem")
tap("Settings"); tap("Restore a backup"); tap("Choose backup file"); time.sleep(4); find_in_picker("PassVault-"); see("Open this backup")
fill("Backup password", PW2); tap("Open backup"); see("doesn’t open this backup"); step("master password refused for a backup with its own password")
adb("shell", "input", "keyevent", "4"); see("Choose backup file"); tap("Choose backup file"); time.sleep(4); find_in_picker("PassVault-"); see("Open this backup"); fill("Backup password", OWN); tap("Open backup")
see("Replace your vault?"); fill("Master password", PW2); tap("Replace my vault"); see("1 item is back"); tap("OK"); ns = see(ITEM)
if any("ExtraItem" in t for t in texts(ns)): fail("Restoring didn't replace the vault")
open_locked(); step("backup restored, and the unique key still opens its item")
adb("shell", "am", "force-stop", APP); start(); see("Unlock your vault"); fill("Master password", PW2); tap("Unlock"); see(ITEM); step("restored vault opens after a restart")
tap("Settings"); tap("Delete everything"); fill("Master password", PW2); fill("Type DELETE to confirm", "DELETE"); tap("Delete everything", last=True); see("Get started"); step("everything deleted")
adb("shell", "am", "force-stop", APP); start(); see("Get started"); step("still empty after a restart")

if adb("logcat", "-d", "-b", "crash", check=False).strip(): fail("The app crashed")
log = adb("logcat", "-d", check=False)
if any(s in log for s in (PW, PW2, SECRET, ITEM, KEY, OWN)): fail("A password was written to the phone's log")
step("nothing private in the log")
