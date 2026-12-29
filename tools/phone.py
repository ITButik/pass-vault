"""Ways to use a connected emulator like a person: see, tap and type."""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

APP = "com.itbutik.passvault.test"
PW, PW2, CODE = "mangoRiver42x", "teacupViolin9", "k7m2"
ITEM, SECRET, KEY, OWN = "SampleShop", "PapayaKite77", "copperTide58", "paperBoat1234"

def adb(*a, check=True):
    try: return subprocess.run(["adb", *a], capture_output=True, text=True, check=check, timeout=60).stdout
    except subprocess.TimeoutExpired:
        if check: raise
        print(f"no answer after 60 s: adb {' '.join(a)[:80]}", flush=True)
        return ""

def nodes():
    for _ in range(5):
        adb("shell", "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml", check=False)  # never read an old screen
        try: return list(ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml", check=False)).iter("node"))
        except ET.ParseError: time.sleep(1)
    return []

def texts(ns): return [t for n in ns for t in (n.get("text"), n.get("content-desc")) if t]

def diagnose():
    """Shows whether the app or the whole emulator is stuck."""
    for title, cmd in (("Emulator process", "pgrep -a qemu-system | cut -c1-150; tail -15 emulator.log; sudo dmesg | grep -iE 'segfault|trap|killed|oom' | tail -8"),
                       ("Phone memory", "timeout 20 adb shell 'head -5 /proc/meminfo; cat /proc/loadavg'"),
                       ("App and system log", f"timeout 30 adb logcat -d -t 1500 | grep -iE 'passvault|keystore|keymint|ANR|lowmemory|lmkd|watchdog|FATAL' | tail -60")):
        out = subprocess.run(cmd, shell=True, capture_output=True, text=True).stdout
        print(f"--- {title}\n{out or 'no answer'}", flush=True)

def fail(msg):
    diagnose()
    if "device" not in adb("get-state", check=False) or "Emulator quit" in open("emulator.log").read():
        print(f"::error::The emulator itself quit, so this isn't a normal app failure. Step: {msg}"); sys.exit(1)
    crash = [l for l in adb("logcat", "-d", "-b", "crash", check=False).splitlines() if l.strip()][:14]
    for n in nodes(): print({k: n.get(k) for k in ("class", "text", "content-desc", "bounds", "password")})
    print(f"::error::{msg} | On screen: {texts(nodes())} | Crash: {' / '.join(crash) or 'none'}")
    sys.exit(1)

def press(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    if y2 <= y1: return False
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(.7)
    return True

def close_root_warning(ns):
    """Developer emulators count as rooted, so the app rightly warns each time it starts."""
    if not any("appears to be rooted" in t for t in texts(ns)): return False
    return any(press(n) for n in ns if n.get("text") == "I understand")

def see(text, seconds=25):
    end = time.time() + seconds
    while time.time() < end:
        ns = nodes()
        if close_root_warning(ns): continue
        if any(text in t for t in texts(ns)): return ns
    fail(f"Expected to see: {text}")

def tap(text, field=False, last=False):
    """[last] picks the button when the page title has the same words."""
    for i in range(8):
        ns = nodes()
        if close_root_warning(ns): continue
        for n in reversed(ns) if last else ns:
            # A box carries its label as a description; a page title with the same words is plain text.
            if text in ((n.get("content-desc"),) if field else (n.get("text"), n.get("content-desc"))) and press(n): return
        # With the keyboard open, only the upper part of the screen scrolls.
        top = i % 2 * 400
        adb("shell", "input", "swipe", "500", str(1300 - top), "500", str(900 - top), "300"); time.sleep(.5)
    fail(f"Couldn't tap: {text}")

def keyboard_open(): return "mInputShown=true" in adb("shell", "dumpsys", "input_method")
def hide_keyboard():
    """Back, like a person. While the keyboard is open, Android uses Back only to close it, so it is checked right before."""
    for _ in range(3):
        if not keyboard_open(): return
        adb("shell", "input", "keyevent", "4"); time.sleep(1)
    if keyboard_open(): fail("The keyboard doesn't close")

def fill(label, text):
    """Slow emulators can lose typed characters, so the box is checked. Every retype is logged, in case the app is at fault."""
    for attempt in range(3):
        tap(label, True); adb("shell", "input", "text", text.replace(" ", "%s")); time.sleep(.4)  # Android splits at plain spaces; hide_keyboard()
        # Password boxes give out only dots.
        if any(text in (n.get("text") or "") or (n.get("password") == "true" and "•" * len(text) in (n.get("text") or "")) for n in nodes()): print("  filled:", label, flush=True); return
        print(f"::warning::Typing into {label} was incomplete, try {attempt + 1}", flush=True)
        tap(label, True); adb("shell", "input", "keyevent", "123", *["67"] * 40); hide_keyboard()
    fail(f"Couldn't type into: {label}")
def start(): adb("shell", "am", "start", "-W", "-n", f"{APP}/com.itbutik.passvault.MainActivity")
def step(t): print("ok:", t, flush=True)

def tap_start(text):
    """Taps something by how its text begins."""
    for _ in range(8):
        for n in nodes():
            if (n.get("text") or "").startswith(text) and int(re.findall(r"\d+", n.get("bounds"))[3]) > 0:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)); time.sleep(.5); return
        adb("shell", "input", "swipe", "500", "1300", "500", "900", "300"); time.sleep(.5)
    fail(f"Couldn't tap: {text}")

def back():
    """Like a person: the first Back closes an open keyboard, the next one closes the panel or page."""
    print("  keyboard open before Back:", keyboard_open(), flush=True); hide_keyboard(); adb("shell", "input", "keyevent", "4"); time.sleep(.7)
def stop(): adb("shell", "am", "force-stop", APP)
def set_up():
    tap("Get started"); fill("Master password", PW); fill("Type it again", PW); tap("Continue")
    fill("Recovery code", CODE); fill("Type the code again", CODE); tap("Continue"); see("No fingerprint is set up"); tap("Continue"); see("Add your first item")
def unlock(): see("Unlock your vault"); fill("Master password", PW); tap("Unlock")
