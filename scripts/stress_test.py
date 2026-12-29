#!/usr/bin/env python3
"""Lock and unlock an emulator many times while music, notifications and looks change.

Usage: stress_test.py app-debug.apk output-folder [cycles] [seed]
The same seed gives the same steps, so a failure can be repeated.
"""
import random
import re
import statistics
import struct
import sys
import time
import zlib

from device import *  # The steps read like a script; device.py holds only these helpers.

cycles = int(sys.argv[3]) if len(sys.argv) > 3 else 120
seed = int(sys.argv[4]) if len(sys.argv) > 4 else 1
chance = random.Random(seed)
LISTENER = f"{APP}/{APP}.LockNotificationService"
# A lock screen that needs longer than this was missed, even if the guard opened it later.
SLOW = 6.0


def person(width, height):
    """A see-through picture with a solid figure in the lower middle."""
    empty = b"\0" + bytes(4) * width
    side = width // 4
    figure = b"\0" + bytes(4) * side + bytes((180, 140, 120, 255)) * (width - 2 * side) + bytes(4) * side
    rows = empty * (height // 2) + figure * (height - height // 2)

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def probe(action, number=0):
    sh(f"am broadcast -n {APP}/.StressProbe -a {action} --ei n {number}")


def memory():
    found = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {APP}"))
    return int(found.group(1)) // 1024 if found else 0


kept = {}  # Every line the app wrote, in order, because the app trims its own file.


def keep_history():
    kept.update(dict.fromkeys(history().splitlines()))


def restart_phone():
    adb("reboot")
    time.sleep(20)
    adb("wait-for-device")
    ready = wait(lambda: sh("getprop sys.boot_completed") == "1", 240)
    time.sleep(15)
    wake()
    return ready and unlock()


def up():
    """The lock screen, or the overlay the app uses when Android does not open it."""
    return LOCK in front() or "LockStudio Depth Overlay" in sh("dumpsys window windows")


def disturb(number):
    """One change that a real day brings between two locks."""
    step = chance.choice(["play", "play", "pause", "stop", "note", "note", "note", "look", "look", "look", "power", "clear", "none"])
    if step in ("play", "pause", "stop"):
        probe(step, number)
    elif step == "note":
        for i in range(chance.randint(1, 3)):
            sh(f"cmd notification post -t 'Friend {chance.randint(1, 4)}' tag{chance.randint(1, 9)} 'Message {number}.{i}'")
    elif step == "look":
        probe("look", chance.randrange(1 << 16))
    elif step == "power":
        sh(f"dumpsys battery set ac {chance.randint(0, 1)}; dumpsys battery set level {chance.randint(5, 100)}")
    elif step == "clear":
        sh("service call notification 1")
    return step


adb("install", "-r", apk, check=True)
prepare(png(1080, 2400, (20, 60, 90, 255)), person(1080, 2400), bank_app())
sh(f"cmd notification allow_listener {LISTENER}")
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
enable()
check("accessibility service starts", wait(bound, 20))
home()

# The first wake of a cold emulator can outlast the loading of the wallpaper. It is not counted.
sleep()
wake()
wait(up, 25)
unlock()
home()

times, late, steps, since_kill = [], 0, [], 0
start_memory = 0
began = time.time()
for number in range(1, cycles + 1):
    steps.append(disturb(number))
    if number == cycles // 2:
        check("the phone restarts and unlocks", restart_phone())
        wait(access, 20)
        time.sleep(5)
        steps.append("restart")
    sh("input keyevent KEYCODE_SLEEP")
    time.sleep(chance.uniform(.4, 2.0))
    since_kill += 1
    killed = since_kill > 8 and chance.random() < .3
    in_sleep = chance.random() < .5
    before = connection() if killed else 0
    if killed and in_sleep:
        kill()
        steps.append("killed asleep")
        wait(lambda: connection() != before, 40)
    if chance.random() < .15:
        # A quick look at the clock: on, off and on again.
        wake()
        time.sleep(chance.uniform(.1, .8))
        sh("input keyevent KEYCODE_SLEEP")
        time.sleep(chance.uniform(.1, .6))
        steps.append("quick look")
    wake()
    woke = time.time()
    appeared = wait(up, 25)
    took = time.time() - woke
    times.append(took)
    if appeared and killed and not in_sleep:
        kill()
        steps.append("killed while shown")
        appeared = wait(lambda: connection() != before, 40) and wait(up, 20)
    late += took > SLOW
    if took > SLOW / 2:
        print(f"      cycle {number}: {took:.1f} s after " + ", ".join(steps[-4:]), flush=True)
        print("      " + "\n      ".join(history().splitlines()[-24:]), flush=True)
    if killed:
        since_kill = 0
    if not appeared:
        check(f"lock screen appears in cycle {number} after " + ", ".join(steps[-4:]), False)
        if len(failures) >= 5:
            break
    if chance.random() < .3:
        # Fingers on the cards, the widgets and the picture.
        x, y = chance.randint(150, 930), chance.randint(700, 1900)
        sh(f"input tap {x} {y}" if chance.random() < .5 else f"input swipe {x} {y} {chance.randint(100, 980)} {y} 120")
        time.sleep(.6)
    if chance.random() < .6 or number == cycles // 2 - 1:
        if not unlock():
            check(f"PIN unlocks the phone in cycle {number}", False)
        home()
    if number == 10:
        start_memory = memory()
    if number % 20 == 0:
        keep_history()
        print(f"      {number} cycles in {time.time() - began:.0f} s, memory {memory()} MB", flush=True)

keep_history()
text = "\n".join(kept)
end_memory = memory()
ordered = sorted(times)
print(f"      seed {seed}: {len(times)} locks, median {statistics.median(times):.1f} s, "
      f"95% within {ordered[int(len(ordered) * .95) - 1]:.1f} s, slowest {ordered[-1]:.1f} s, {late} later than {SLOW:.0f} s")
print(f"      memory {start_memory} MB after 10 locks, {end_memory} MB at the end")
lines = list(kept)
for i, line in enumerate(lines):
    if re.search(r"guard: \w+, |NOT SHOWN", line):
        print("      before a repair:\n        " + "\n        ".join(lines[max(0, i - 10):i + 1]))
print("      guard: " + ("; ".join(re.findall(r"guard: (.*)", text)) or "nothing to repair"))
check("every lock screen appeared", not any("appears in cycle" in name for name in failures))
told = [line for line in lines if re.search("safe mode|CRASH|FROZEN", line)]
print("      crashes, freezes and safe mode in the history: " + ("\n        ".join([""] + told) if told else "none"))
native = dropbox("data_app_native_crash")
for record in native:
    print("      " + "\n      ".join(record.strip().splitlines()[:60]))
crashed = [line for line in exits() if "CRASH" in line]
print("      ends of the app:\n        " + "\n        ".join(exits()[:16]))
if crashed or native:
    print("      " + "\n      ".join(sh("logcat -d -b crash").splitlines()[-90:]))
check("no crash", "CRASH" not in text and not native and not crashed)
frozen, trace, emulator = freezes()
if frozen:
    print("      " + "\n      ".join(frozen + trace.splitlines()[:120]))
    print(f"      {len(frozen)} freezes, {emulator} of them proven to be the emulator's graphics driver")
# Every freeze needs its own proof, so one without a stored report still fails.
check("no freeze caused by the app", len(frozen) <= emulator)
check(f"no lock screen needed more than {SLOW:.0f} s", late == 0)
check("nothing failed to draw", "could not draw" not in text)
# Two freezes within 10 minutes switch it on, as they should, also when the emulator caused them.
check("safe mode was not needed", "safe mode level" not in text or (emulator >= 2 and "CRASH" not in text))
check("memory stays level", end_memory < start_memory + 250)
(out / "history.txt").write_text(text)
sys.exit(f"{len(failures)} failed: " + "; ".join(failures) if failures else 0)
