#!/usr/bin/env python3
"""Temporary: what Android's window manager believes, moment by moment, while LockStudio leaves after an unlock."""
from device import *
import re, subprocess, time

LOOP = r"""i=0; while [ $i -lt 45 ]; do echo "@ $(date +%T.%N | cut -c1-12)";
dumpsys window policy | grep -iE "showing|occluded|inputRestricted|KeyguardDelegate";
dumpsys activity activities | grep -iE "KeyguardShowing|GoingAway|Occluded|topResumedActivity|AodShowing|KeyguardController";
dumpsys window displays | grep -iE "WallpaperTarget|mCurrentFocus|KeyguardGoingAway";
dumpsys window windows | grep -E "Window #|isVisible=|mHasSurface" | grep -A2 -iE "wallpaper" ; i=$((i+1)); done > /sdcard/states.txt"""

def show(number, swipe):
    sleep(); wake(); shown()
    sh("logcat -c")
    loop = subprocess.Popen(["adb", "shell", LOOP], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    if swipe:
        swipe_up()
    unlock()
    loop.wait(timeout=120)
    home()
    print(f"\n######## unlock {number}, swipe {swipe}")
    before = None
    for part in sh("cat /sdcard/states.txt").split("@ ")[1:]:
        when, *lines = [re.sub(r"\s+", " ", line).strip() for line in part.splitlines()]
        state = list(dict.fromkeys(lines))
        if state != before:
            old = before or []
            print(when, "| gone:", [x for x in old if x not in state], "| new:", [x for x in state if x not in old], flush=True)
            before = state
    print("-- app:\n  " + "\n  ".join(line for line in history().splitlines()[-9:]))
    print("-- broadcast:\n  " + "\n  ".join(sh("dumpsys activity broadcasts history | grep -A12 'android.intent.action.USER_PRESENT' | tail -40").splitlines()))
    lines = [l for l in sh("logcat -d -v time").splitlines() if re.search("keyguard|KeyguardView|setShowWhenLocked|WallpaperC", l, re.I)]
    print("-- log:\n  " + "\n  ".join(line[:230] for line in lines[-110:]), flush=True)

adb("install", "-r", apk, check=True)
prepare(png(360, 800, (20, 60, 90, 255)), png(360, 800, (0, 0, 0, 0)), bank_app())
sh(f"am start -W -n {APP}/.MainActivity"); time.sleep(3); home(); enable(); wait(bound, 20); home()
sh(f"am broadcast -W -n {APP}/.BackupProbe -a wallpapers --ei home {(255 << 24 | 30 << 16 | 160 << 8 | 70) - (1 << 32)} --ei lock {(255 << 24 | 200 << 16 | 20 << 8 | 60) - (1 << 32)}")
sleep(); wake(); shown(); unlock(); home()
print("example policy dump:\n" + sh("dumpsys window policy | grep -iA25 keyguard | head -60"))
print("example activity dump:\n" + sh("dumpsys activity activities | grep -iA12 KeyguardController | head -40"))
for number in range(4):
    show(number + 1, number % 2 == 0)
