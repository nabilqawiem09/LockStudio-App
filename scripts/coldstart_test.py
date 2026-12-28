#!/usr/bin/env python3
"""End the app again and again around a lock, and measure how soon the new process shows its first picture.

Usage: coldstart_test.py app-debug.apk output-folder [rounds] [seed]
"""
import collections
import random
import re
import statistics
import struct
import sys
import time
import zlib

from device import *  # The steps read like a script; device.py holds only these helpers.

rounds = int(sys.argv[3]) if len(sys.argv) > 3 else 24
seed = int(sys.argv[4]) if len(sys.argv) > 4 else 1
chance = random.Random(seed)
LISTENER = f"{APP}/{APP}.LockNotificationService"


def person(width, height):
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


def trace_summary(text, pid):
    """Time inside each named step of the app's main and drawing threads, without the steps inside it."""
    open_steps, own, number = collections.defaultdict(list), collections.Counter(), collections.Counter()
    for m in re.finditer(r"^\s*(.+?)-(\d+)\s+(?:\(\s*\S+\)\s+)?\[\d+\]\s+\S+\s+([\d.]+): tracing_mark_write: ([BE])(?:\|(\d+)(?:\|(.*))?)?", text, re.M):
        name, tid, at, kind, owner, step = m[1].strip(), m[2], float(m[3]), m[4], m[5], m[6]
        who = "main" if tid == pid else name if name in ("RenderThread",) else None
        if not who:
            continue
        stack = open_steps[tid]
        if kind == "B":
            stack.append([owner == pid, re.sub(r"[\d.x@#-]{2,}", "N", step or "")[:60], at, 0.0])
        elif stack:
            mine, step, start, inner = stack.pop()
            took = at - start
            if stack:
                stack[-1][3] += took
            if mine:
                own[who, step] += took - inner
                number[who, step] += 1
    return [f"{who:12} {took * 1000:7.0f} ms {number[who, step]:4}x {step}" for (who, step), took in own.most_common(22)]


adb("install", "-r", apk, check=True)
prepare(png(1080, 2400, (20, 60, 90, 255)), person(1080, 2400), bank_app())
sh(f"cmd notification allow_listener {LISTENER}")
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
enable()
check("accessibility service starts", wait(bound, 20))
home()
print("      disk cache: " + sh(f"run-as {APP} sh -c 'ls -la cache code_cache' ").replace("\n", "\n      "))

first, held, seen_anrs = [], [], sh("logcat -d -b events").count("am_anr")
for number in range(1, rounds + 1):
    probe("look", chance.randrange(1 << 16))
    if chance.random() < .6:
        sh(f"cmd notification post -t 'Friend {number % 4}' tag{number % 7} 'Message {number}'")
    if chance.random() < .3:
        probe(chance.choice(["play", "pause", "stop"]), number)
    asleep = chance.random() < .5
    sh("input keyevent KEYCODE_SLEEP")
    time.sleep(2)
    if not asleep:
        wake()
        wait(lambda: LOCK in front(), 10)
        time.sleep(1)
    traced = number % 8 == 1
    sh("logcat -c")
    if traced:
        sh("atrace --async_start -b 60000 gfx view")
    kill()
    if asleep:
        time.sleep(chance.uniform(.2, 2.5))
        wake()
    time.sleep(13)
    trace = sh("atrace --async_stop") if traced else ""
    lines = [re.sub(r"^.*?LockFrames\(\s*\d+\): ", "", line) for line in sh("logcat -d -v time -s LockFrames").splitlines() if "LockFrames" in line]
    frames = [list(map(int, m)) for m in re.findall(r"^(\d+) frame (\d+) total (\d+)", "\n".join(lines), re.M)]
    stall = max([int(x) for x in re.findall(r"main held (\d+)", "\n".join(lines))] or [0])
    anrs = sh("logcat -d -b events").count("am_anr")
    frozen, seen_anrs = anrs > seen_anrs, anrs
    begin = next((at for at, count, total in frames if count == 1), None)
    first.append(begin or 99999)
    held.append(stall)
    print(f"round {number} {'asleep' if asleep else 'shown'}{' traced' if traced else ''}: first picture {begin} ms after start, main held {stall} ms{', FROZEN' if frozen else ''}")
    if number <= 4 or stall > 1500 or begin is None or frozen:
        print("      " + "\n      ".join(line[:900] for line in lines[:40]))
    pid = sh(f"pidof {APP}").split(" ")[0]
    if trace:
        print("      " + "\n      ".join(trace_summary(trace, pid)))
    sys.stdout.flush()

print(f"RESULT first picture median {statistics.median(first):.0f} max {max(first)}; main held median {statistics.median(held):.0f} max {max(held)}; over 2 s: {sum(h > 2000 for h in held)} of {rounds}")
events, stacks, emulator = freezes()
print(f"      {len(events)} freezes, {emulator} proven to be the emulator's graphics driver")
