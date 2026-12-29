"""Steps shared by the emulator tests. The app must be a debug build, because run-as needs one."""
import base64
import re
import struct
import subprocess
import sys
import time
import zlib
from pathlib import Path

APP = "com.lockstudio.depth"
SERVICE = f"{APP}/{APP}.LockscreenAccessibilityService"
LOCK = "NativeLockActivity"
PIN = "1234"
LAYER = "depth-00000000-0000-4000-8000-000000000001"
# A plain picture in this colour, 36 by 80 pixels. A real JPEG, because restoring a backup checks for one.
LIT = (250, 200, 40)
LIT_JPEG = base64.b64decode("""
/9j/4AAQSkZJRgABAgAAAQABAAD/2wBDAAgEBAQEBAUFBQUFBQYGBgYGBgYGBgYGBgYHBwcICAgHBwcGBgcHCAgICAkJCQgICAgJCQoKCgwMCw
sODg4RERT/xABNAAEBAAAAAAAAAAAAAAAAAAAABwEBAQEAAAAAAAAAAAAAAAAAAAYHEAEAAAAAAAAAAAAAAAAAAAAAEQEAAAAAAAAAAAAAAAAA
AAAA/8AAEQgAUAAkAwESAAISAAMSAP/aAAwDAQACEQMRAD8AooyYUwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA//2Q==
""")
apk, out = sys.argv[1], Path(sys.argv[2])
out.mkdir(parents=True, exist_ok=True)
failures = []


def adb(*args, data=None, check=False):
    done = subprocess.run(["adb", *args], input=data, capture_output=True, timeout=180)
    if check and done.returncode:
        sys.exit(f"adb {args[0]} failed: {done.stdout.decode()} {done.stderr.decode()}")
    return done.stdout.decode(errors="replace")


def sh(command):
    return adb("shell", command).strip()


def wait(condition, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if condition():
            return True
        time.sleep(0.4)
    return False


def stays(condition, seconds):
    return not wait(lambda: not condition(), seconds)


def check(name, ok):
    print(("PASS  " if ok else "FAIL  ") + name, flush=True)
    if not ok:
        failures.append(name)
        slug = re.sub(r"\W+", "-", name)
        shot = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True)
        (out / f"{slug}.png").write_bytes(shot.stdout)
        (out / f"{slug}.txt").write_text(sh("dumpsys activity activities") + "\n" + history())
        # The same facts in the job log, where they can be read without a download.
        print(f"      front: {front()}, locked: {locked()}, accessibility on: {access()}")
        print("      " + "\n      ".join(history().splitlines()[-14:]), flush=True)
        # Whether Android stopped or froze the app, which its own history cannot tell.
        events = [line for line in sh("logcat -d -b events").splitlines()
                  if APP in line and re.search(r"am_(kill|proc_died|proc_start|freeze|unfreeze|crash|schedule_service_restart)", line)]
        print("      " + "\n      ".join(events[-12:]), flush=True)


def history():
    return sh(f"run-as {APP} cat files/lock_diary.txt")


def png(width, height, pixel):
    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    rows = (b"\0" + bytes(pixel) * width) * height
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def put(name, body):
    adb("shell", f"run-as {APP} sh -c 'mkdir -p $(dirname {name}); cat > {name}'", data=body, check=True)


def active_files():
    folder = sh(f"run-as {APP} cat files/active_depth_layers")
    return folder + " " + sh(f"run-as {APP} ls files/{folder}")


def front():
    text = sh("dumpsys activity activities")
    found = re.search(r"(?:topResumedActivity|mResumedActivity)[=:].*?u0 (\S+)", text)
    return found.group(1) if found else ""


def access():
    return SERVICE.lower() in sh("settings get secure enabled_accessibility_services").lower()


def bound():
    return "accessibility connected" in history()


def locked():
    return "mKeyguardShowing=true" in sh("dumpsys activity activities") or \
        "isKeyguardShowing=true" in sh("dumpsys window policy") or "showing=true" in sh("dumpsys window policy")


def sleep():
    sh("input keyevent KEYCODE_SLEEP")
    time.sleep(3)


def wake():
    sh("input keyevent KEYCODE_WAKEUP")


def shown(seconds=12):
    return wait(lambda: LOCK in front(), seconds)


def fallback():
    """The app says it used its overlay and that the lock screen is up."""
    text = history()
    return "wake: shown" in text.partition("using the overlay")[2]


def focus():
    return (re.findall(r"mCurrentFocus=(.*)", sh("dumpsys window")) or ["none"])[-1]


def pin_screen_opened(since):
    """Whether the PIN screen has finished opening since that time. Digits typed before that are lost."""
    return "to=PRIMARY_BOUNCER, value=1.0, transitionState=FINISHED" in sh(f"logcat -d -T '{since}' -s KeyguardTransitionRepository")


def unlock():
    for _ in range(3):
        # Android's own power menu once came up while its System UI was starting again. It covers the PIN screen and
        # takes the typing. LockStudio never opens that menu.
        if "GlobalActions" in focus():
            print("      Android's power menu is in the way, closing it", flush=True)
            ends = [line for line in sh("logcat -d -b events -v time").splitlines() if re.search(r"am_(proc_died|kill|anr|crash|proc_start).*systemui", line)]
            print("        " + "\n        ".join(line[:300] for line in ends[-6:]), flush=True)
            sh("input keyevent KEYCODE_BACK")
            wait(lambda: "GlobalActions" not in focus(), 5)
        # Android hides its PIN screen again when it was asked for while the lock screen is still opening.
        wait(lambda: LOCK not in front() or LOCK in focus(), 6)
        since = sh("date '+%m-%d %H:%M:%S.000'")
        sh("wm dismiss-keyguard")
        # Typing before Android's PIN screen is there loses digits. NotificationShade is the window that holds it,
        # and it has the focus before the PIN screen has finished opening.
        asked = wait(lambda: "NotificationShade" in focus() or not locked(), 6)
        wait(lambda: pin_screen_opened(since) or not locked(), 3)
        time.sleep(1)
        if locked() and "NotificationShade" not in focus():
            print(f"      PIN screen closed again, focus: {focus()}", flush=True)
            continue
        sh("input keyevent " + " ".join(f"KEYCODE_{digit}" for digit in PIN) + " KEYCODE_ENTER")
        if wait(lambda: not locked(), 6):
            time.sleep(1)
            return True
        # Not uiautomator: it turns accessibility services off while it reads the screen.
        print(f"      PIN did not unlock yet, PIN screen {'came' if asked else 'did not come'}, focus: {focus()}", flush=True)
        lines = [line for line in sh("logcat -d -v time").splitlines() if re.search(r"(?i)bouncer|lockout|LockSettings|Gatekeeper|Dropping event", line)]
        print("        " + "\n        ".join(line[:200] for line in lines[-12:]), flush=True)
        wake()
    return False


def swipe_up():
    width, height = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    sh(f"input swipe {width // 2} {height * 85 // 100} {width // 2} {height * 20 // 100} 250")


def touched():
    """The windows that received the last input. Android writes a line only when they change."""
    return ([""] + [line for line in sh("logcat -d -b events").splitlines() if "input_interaction" in line])[-1]


def first_try(name, ask, pause, rounds=6):
    """
    Whether every swipe that reached LockStudio unlocks the phone with one PIN. Right after a wake Android's own lock
    screen can still be the window on top; it then takes the swipe, and no app can change that. Those are
    only counted, and only for the first half second.
    """
    good = missed = lost = 0
    for number in range(rounds):
        sleep()
        wake()
        time.sleep(pause)
        began, steps = time.time(), []

        def note(what):
            window = focus()
            window = next((short for short in ("NativeLockActivity", "NotificationShade", "Launcher") if short in window), window[-60:])
            steps.append(f"{time.time() - began:.1f} {what}: {window}")
            return window
        note("awake")
        ask()
        window = touched()
        elsewhere = "Interaction with" in window and "NativeLockActivity" not in window
        # NotificationShade is Android's lock screen as well as its PIN screen, and typing before the PIN screen is
        # there loses the PIN. So it only counts once LockStudio was on top; without that this waits the full time.
        seen = []

        def prompted():
            seen.append(note("asked"))
            return seen[-1] == "NotificationShade" and "NativeLockActivity" in seen
        wait(prompted, 5)
        time.sleep(1)
        note("typing")
        sh(f"input text {PIN}")
        note("typed")
        sh("input keyevent KEYCODE_ENTER")
        done = wait(lambda: note("entered") and not locked(), 6)
        good += done
        missed += not done and elsewhere
        lost += not done and not elsewhere
        if not done:
            print("      " + (window or "no input recorded"))
            print(f"      {name} {number + 1}: " + ", ".join(steps), flush=True)
            unlock()
        home()
    print(f"      {name}: {good} of {rounds} at the first try, {missed} went to Android's own window, {lost} lost", flush=True)
    return lost == 0 and (pause < .5 or missed == 0)


def home():
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1.5)


def enable():
    sh(f"settings put secure enabled_accessibility_services {SERVICE}")
    sh("settings put secure accessibility_enabled 1")


def grant():
    sh(f"pm grant {APP} android.permission.WRITE_SECURE_SETTINGS")
    sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    sh(f"appops set {APP} GET_USAGE_STATS allow")


def bank_app():
    for name in ("com.android.contacts", "com.google.android.contacts", "com.android.deskclock",
                 "com.google.android.deskclock", "com.android.gallery3d"):
        if name in sh(f"pm list packages {name}"):
            return name
    sys.exit("No stand-in for a bank app on this image")


def waits_for_emulator(record):
    """
    True only when the stacks prove that the emulator's graphics driver caused the freeze: the main thread waits
    for the drawing thread, and that one waits for the computer's graphics card through the emulator's own pipe
    (qemu_pipe, reading or writing). Phones do not have that driver. Without this proof a freeze counts as the app's.
    """
    def thread(name):
        found = re.search(rf'^"{name}".*?(?=\n\s*\n|\Z)', record.replace("\r", ""), re.M | re.S)
        return found.group() if found else ""
    main, drawing = thread("main"), thread("RenderThread")
    first = next((line.strip() for line in main.splitlines() if line.strip().startswith("at ")), "")
    steps = [line for line in drawing.splitlines() if "native: #" in line]
    return first.startswith("at android.graphics.HardwareRenderer.n") and any(re.search(r"\(qemu_pipe_(read|write)\b", line) for line in steps[:3])


def dropbox(tag):
    """Android's own reports about the app. Unlike the log they outlive a restart."""
    records = sh(f"dumpsys dropbox --print {tag}").split("========================================")
    return [record for record in records if f"Process: {APP}\n" in record.replace("\r", "")]


def freezes():
    """Android's reports that the app froze, what its threads were doing, and how many were the emulator's fault."""
    events = [line for line in sh("logcat -d -b events").splitlines() if "am_anr" in line and APP in line]
    ours = dropbox("data_app_anr")
    # A freeze is counted when either source knows of it.
    events = (events + ["reported by Android's dropbox"] * len(ours))[:max(len(events), len(ours))]
    if not events:
        return [], "", 0
    emulator = sum(map(waits_for_emulator, ours))
    # What the main thread did in every freeze without that proof, not only in the one shown in full below.
    for record in ours:
        if not waits_for_emulator(record):
            main = re.search(r'^"main".*?(?=\n\s*\n|\Z)', record.replace("\r", ""), re.M | re.S)
            print("      unproven freeze: " + (" < ".join(re.findall(r"at ([^(]+)\(", main.group())[:14]) if main else "no main thread"), flush=True)
    # Show the app's own freeze first when there is one.
    ours = min(ours, key=waits_for_emulator, default="")
    # The drawing threads run no Java, so only their native steps tell what they wait for.
    drawing = re.compile(r'^"?(RenderThread|hwuiTask|GPU|\S*[Vv]ulkan)', re.M)
    threads = [re.sub(r"\n +\|.*", "", thread) if drawing.search(thread) else re.sub(r"\n +(\||native:).*", "", thread)
               for thread in re.split(r"\n\s*\n", ours[ours.find("DALVIK THREADS"):])]
    return events, "\n".join(thread for thread in threads if '"main"' in thread or "at com.lockstudio" in thread or drawing.search(thread)), emulator


def exits():
    """Why each process of the app ended, as Android remembers it, newest first."""
    text = sh(f"dumpsys activity exit-info {APP}")
    return [f"{when}  {why}" for when, why in re.findall(r"timestamp=(\S+ \S+).*?(reason=.*?)(?:\n|$)", text, re.S)]


def connection():
    """The newest start of the accessibility service. The app trims its history, so starts cannot be counted."""
    return ([""] + [line for line in history().splitlines() if "accessibility connected" in line])[-1]


def kill():
    """End the process the way Android does when it needs memory: no warning, no crash."""
    sh(f"run-as {APP} sh -c 'kill -9 $(pidof {APP})'")


def prepare(background, foreground, bank):
    """Give the app a wallpaper, its settings and its grants, and the phone a PIN."""
    put(f"files/{LAYER}/background.png", background)
    put(f"files/{LAYER}/foreground.png", foreground)
    put(f"files/{LAYER}/lit.jpg", LIT_JPEG)
    put("files/active_depth_layers", LAYER.encode())
    put("shared_prefs/depth_settings.xml", f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="overlay_enabled" value="true" />
<boolean name="effect_alive_unlock" value="true" />
<boolean name="bank_shield_enabled" value="true" />
<boolean name="bank_shield_seeded" value="true" />
<set name="bank_shield_packages"><string>{bank}</string></set>
<long name="revision" value="1" />
</map>
""".encode())
    grant()
    sh("logcat -G 16M")  # The log of a freeze must still be there at the end.
    sh(f"locksettings set-pin {PIN}")
    sh("settings put system screen_off_timeout 600000")
    # Android's own "Viewing full screen" hint would cover the first lock screens and take the keys.
    sh("settings put secure immersive_mode_confirmations confirmed")
    sh("settings put secure lock_screen_lock_after_timeout 0")
    sh("locksettings set-disabled false")
    wake()
    unlock()
