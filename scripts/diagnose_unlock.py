#!/usr/bin/env python3
"""Temporary: what Android's window manager believes, moment by moment, while LockStudio leaves after an unlock."""
from device import *
import re, subprocess, time

def film(name):
    recorder = subprocess.Popen(["adb", "shell", f"screenrecord --size 320x720 --time-limit 40 /sdcard/{name}"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1.2)
    swipe_up()
    unlock()
    wait(lambda: LOCK not in front(), 8)
    time.sleep(1.5)
    sh("settings put system show_touches 1")
    for _ in range(8):
        sh("input tap 30 1300")
    sh("settings put system show_touches 0")
    time.sleep(1.5)
    sh("pkill -INT screenrecord")
    recorder.communicate(timeout=30)
    home()
    adb("pull", f"/sdcard/{name}", str(out / name))
    done = subprocess.run(["ffmpeg", "-v", "error", "-i", str(out / name), "-vf", "crop=4:ih*8/10:iw/2:ih/10,scale=1:3:flags=area,format=rgb24", "-fps_mode", "passthrough", "-f", "rawvideo", "-"], capture_output=True)
    raw = done.stdout
    return [tuple(tuple(raw[at + k:at + k + 3]) for k in (0, 3, 6)) for at in range(0, len(raw) - 8, 9)]


def show(moment, number):
    sleep(); wake(); shown(); time.sleep(1)
    sh("logcat -c")
    frames = film(f"release{moment}-{number}.mp4")
    first = next((at for at, f in enumerate(frames) if all(max(abs(a - b) for a, b in zip(c, LIT)) < 40 for c in f)), None)
    red = 0 if first is None else sum(sum(r > 140 and g < 130 for r, g, _ in f) > 1 for f in frames[first:])
    if red:
        print(f"RED {moment} #{number}, from the picture on: {frames[first:first + 60]}", flush=True)
    else:
        (out / f"release{moment}-{number}.mp4").unlink(missing_ok=True)
    log = sh("logcat -d -v time")
    at = lambda line: (lambda t: int(t[0]) * 3600 + int(t[1]) * 60 + float(t[2]))(line.split()[1].split(":"))
    lines = log.splitlines()
    start = next((at(line) for line in lines if "keyguardDonePending" in line and "tryKeyguardDone" not in line), None)
    steps = []
    for line in lines:
        found = re.search(r"(STARTED|FINISHED|CANCELED) transition: TransitionStep\(from=(\w+), to=(\w+), value=([\d.]+)", line)
        what = f"{found[1][:5].lower()} {found[2]}>{found[3]}@{found[4]}" if found else "UNCOVERED" if "handleSetOccluded(false)" in line else None
        if what and start is not None and at(line) >= start:
            steps.append(f"{at(line) - start:.2f} {what}")
    print(f"release {moment} #{number}: filmed {first is not None}, red {red}, LOCKSCREEN {'yes' if any('LOCKSCREEN' in x for x in steps) else 'no'} | " + "; ".join(steps), flush=True)


adb("install", "-r", apk, check=True)
prepare(png(360, 800, (20, 60, 90, 255)), png(360, 800, (0, 0, 0, 0)), bank_app())
sh(f"am start -W -n {APP}/.MainActivity"); time.sleep(3); home(); enable(); wait(bound, 20); home()
sh(f"am broadcast -W -n {APP}/.BackupProbe -a wallpapers --ei home {(255 << 24 | 30 << 16 | 160 << 8 | 70) - (1 << 32)} --ei lock {(255 << 24 | 200 << 16 | 20 << 8 | 60) - (1 << 32)}")
sleep(); wake(); shown(); unlock(); home()
for number in range(28):
    for moment in (-1, 500):
        sh(f"am broadcast -W -n {APP}/.BackupProbe -a release --ei ms {moment}")
        show(moment, number)
