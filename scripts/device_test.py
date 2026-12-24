#!/usr/bin/env python3
"""Lock, bank app, call, camera, crash and update checks on an emulator.

Usage: device_test.py app-debug.apk output-folder
Needs one running emulator and a debug APK, because it uses run-as.
"""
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


def unlock():
    for _ in range(3):
        sh("wm dismiss-keyguard")
        time.sleep(1.5)
        sh(f"input text {PIN}")
        sh("input keyevent KEYCODE_ENTER")
        if wait(lambda: not locked(), 6):
            time.sleep(1)
            return True
        wake()
    return False


def home():
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1.5)


def enable():
    sh(f"settings put secure enabled_accessibility_services {SERVICE}")
    sh("settings put secure accessibility_enabled 1")


def bank_app():
    for name in ("com.android.contacts", "com.google.android.contacts", "com.android.deskclock",
                 "com.google.android.deskclock", "com.android.gallery3d"):
        if name in sh(f"pm list packages {name}"):
            return name
    sys.exit("No stand-in for a bank app on this image")


adb("install", "-r", apk, check=True)
bank = bank_app()
layer = "depth-00000000-0000-4000-8000-000000000001"
put(f"files/{layer}/background.png", png(360, 800, (20, 60, 90, 255)))
put(f"files/{layer}/foreground.png", png(360, 800, (0, 0, 0, 0)))
put("files/active_depth_layers", layer.encode())
put("shared_prefs/depth_settings.xml", f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="overlay_enabled" value="true" />
<boolean name="bank_shield_enabled" value="true" />
<boolean name="bank_shield_seeded" value="true" />
<set name="bank_shield_packages"><string>{bank}</string></set>
<long name="revision" value="1" />
</map>
""".encode())
sh(f"pm grant {APP} android.permission.WRITE_SECURE_SETTINGS")
sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
sh(f"appops set {APP} GET_USAGE_STATS allow")
sh(f"locksettings set-pin {PIN}")
sh("settings put system screen_off_timeout 600000")
sh("settings put secure lock_screen_lock_after_timeout 0")
sh("locksettings set-disabled false")
wake()
unlock()
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
enable()
check("accessibility service starts", wait(bound, 20))
home()

sleep()
wake()
check("lock screen appears after waking", shown())
check("PIN unlocks the phone", unlock())
check("lock screen is gone after unlocking", wait(lambda: LOCK not in front(), 6))

# Something other than the user switches the service off.
home()
sh("settings delete secure enabled_accessibility_services")
check("accessibility comes back by itself", wait(access, 15))
time.sleep(3)

# Bank app. This part is what used to leave Android's own lock screen showing.
sh(f"monkey -p {bank} -c android.intent.category.LAUNCHER 1")
check("bank app switches accessibility off", wait(lambda: not access(), 8))
check("accessibility stays off inside the bank app", stays(lambda: not access(), 8))
sleep()
check("locking inside the bank app switches accessibility on", wait(access, 6))
wake()
check("lock screen appears over an open bank app", shown())
check("accessibility stays on while locked", stays(access, 5))
unlock()
check("bank app gets accessibility off again after unlocking", wait(lambda: not access(), 10))
home()
check("leaving the bank app switches accessibility on", wait(access, 12))
time.sleep(3)

# Call while locked.
sleep()
wake()
shown()
adb("emu", "gsm", "call", "5551234")
time.sleep(6)
adb("emu", "gsm", "cancel", "5551234")
check("lock screen returns after a call", shown(15))
unlock()

# Update over the installed app.
home()
adb("install", "-r", apk, check=True)
check("accessibility is still on after an update", wait(access, 15))
time.sleep(8)
sleep()
wake()
check("lock screen appears after an update", shown())
unlock()

# Crash of the whole process.
home()
sh(f"am crash {APP}")
check("the crash is in the problem report", wait(lambda: "CRASH" in history(), 15))
time.sleep(12)
sleep()
wake()
check("lock screen appears after a crash", shown(15))
unlock()

# The user's own switch in Android settings must win.
home()
sh("am start -W -a android.settings.ACCESSIBILITY_SETTINGS")
time.sleep(3)
sh("settings delete secure enabled_accessibility_services")
check("switching it off in settings is respected", stays(lambda: not access(), 12))

(out / "history.txt").write_text(history())
print("\nHistory kept by the app:\n" + history())
sys.exit(f"{len(failures)} failed: " + "; ".join(failures) if failures else 0)
