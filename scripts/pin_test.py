#!/usr/bin/env python3
"""Why a typed PIN sometimes does not unlock the emulator. Usage: pin_test.py app-debug.apk output-folder [rounds]"""
import random
import sys
import time

from device import *

rounds = int(sys.argv[3]) if len(sys.argv) > 3 else 48
chance = random.Random(3)
adb("install", "-r", apk, check=True)
prepare(png(1080, 2400, (20, 60, 90, 255)), png(1080, 2400, (0, 0, 0, 0)), bank_app())
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
enable()
check("accessibility service starts", wait(bound, 20))
home()

MODES = ("text", "keys", "clear", "late")
tally = {mode: [0, 0] for mode in MODES}


def state():
    text = sh("dumpsys window | grep -E 'mCurrentFocus|mInputMethodTarget|KeyguardShowing|showing='; dumpsys activity service SystemUIService 2>/dev/null | grep -iE 'bouncerShowing|mPrimaryBouncerShowing|isBouncerShowing|primaryBouncer' | head -5")
    return " / ".join(line.strip()[:110] for line in text.splitlines()[:9])


for number in range(rounds):
    mode = MODES[number % 4]
    sh("input keyevent KEYCODE_SLEEP")
    time.sleep(chance.uniform(1, 2.5))
    wake()
    wait(lambda: LOCK in front(), 12)
    time.sleep(chance.uniform(.3, 1.5))
    ok = False
    for attempt in range(3):
        began = time.time()
        log = []
        note = lambda what: log.append(f"{time.time() - began:5.2f} {what}")
        sh("logcat -c")
        sh("wm dismiss-keyguard")
        note("dismissed " + focus())
        asked = wait(lambda: "NotificationShade" in focus() or not locked(), 6)
        note(f"asked {asked} " + focus())
        time.sleep(3 if mode == "late" else 1)
        note("typing " + focus())
        if mode in ("text", "late"):
            sh(f"input text {PIN}")
            sh("input keyevent KEYCODE_ENTER")
        else:
            digits = " ".join(f"KEYCODE_{digit}" for digit in PIN)
            sh(("input keyevent " + "KEYCODE_DEL " * 8 + "; " if mode == "clear" else "") + f"input keyevent {digits}; input keyevent KEYCODE_ENTER")
        note("typed " + focus())
        tally[mode][0] += 1
        end = time.time() + 6
        while time.time() < end and locked():
            note("locked " + focus())
            time.sleep(.5)
        if not locked():
            ok = True
            break
        tally[mode][1] += 1
        note(state())
        print(f"round {number} {mode} attempt {attempt}: PIN failed\n        " + "\n        ".join(log))
        print("        " + "\n        ".join(line[:220] for line in sh("logcat -d -v time | grep -iE 'Keyguard|Bouncer|LockSettings|Gatekeeper|Dropping event|InputDispatcher|LockStudio' | tail -25").splitlines()))
        print("        " + "\n        ".join(history().splitlines()[-5:]))
        subprocess.run(["true"])
        wake()
    print(f"round {number} {mode}: {'unlocked' if ok else 'NOT UNLOCKED'}", flush=True)
    home()
print("RESULT " + ", ".join(f"{mode}: {bad} of {tries} failed" for mode, (tries, bad) in tally.items()))
