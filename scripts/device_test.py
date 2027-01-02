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

from device import *  # The steps read like a script; device.py holds only these helpers.


def probe(action):
    sh(f"am broadcast -W -n {APP}/.BackupProbe -a {action}")


def photo_file():
    path = out / "device-test.png"
    path.write_bytes(png(600, 600, (220, 90, 40, 255)))
    return path


def recorded(name):
    """The colours near the top, in the middle and near the bottom of every frame of a screen recording."""
    film = out / name
    adb("pull", f"/sdcard/{name}", str(film))
    done = subprocess.run(["ffmpeg", "-v", "error", "-i", str(film), "-vf", "crop=4:ih*8/10:iw/2:ih/10,scale=1:3:flags=area,format=rgb24",
                           "-fps_mode", "passthrough", "-f", "rawvideo", "-"], capture_output=True, timeout=60)
    if done.returncode:
        print("      " + done.stderr.decode(errors="replace").strip()[-300:])
    pixels = [tuple(done.stdout[at:at + 3]) for at in range(0, len(done.stdout) - 2, 3)]
    return [tuple(pixels[at:at + 3]) for at in range(0, len(pixels) - 2, 3)]


def blend(frame, picture, home):
    """
    Whether a frame is the second picture partly faded into the Home screen, equally much everywhere.
    The picture is compared as it was recorded, because a recording can shift its colour a little.
    """
    for step in range(2, 9):
        part = step / 10
        if all(abs(lit * (1 - part) + behind * part - seen) < 16
               for colours in zip(frame, picture, home) for seen, lit, behind in zip(*colours)):
            return True
    return False


def near(frame, home):
    """Whether a frame is the Home screen already, give or take what is left of the last tenth of a fade."""
    return all(abs(seen - behind) < 16 for colours in zip(frame, home) for seen, behind in zip(*colours))


def is_lit(colour):
    return away(colour) < 40


def away(colour):
    """How far a colour is from the second picture."""
    return max(abs(a - b) for a, b in zip(colour, LIT))


def film_unlock(name, slower, swipe=False):
    """Unlock while the screen is recorded. Animations can be slowed, because an emulator records few frames."""
    recorder = subprocess.Popen(["adb", "shell", f"screenrecord --size 320x720 --time-limit 60 /sdcard/{name}"],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    time.sleep(1.5)
    sh(f"settings put global animator_duration_scale {slower}")
    if swipe:
        swipe_up()  # As a person does it: LockStudio asks Android for the PIN screen and opens the Home screen itself.
    unlock()
    wait(lambda: LOCK not in front(), 8)
    time.sleep(1.5)
    # The recorder keeps the last frames back until newer ones come, and a still Home screen gives none.
    # A shown touch at the edge does, away from the middle column that recorded() looks at.
    sh("settings put system show_touches 1")
    for _ in range(8):
        sh("input tap 30 1300")
    sh("settings put system show_touches 0")
    time.sleep(2)
    sh("pkill -INT screenrecord")
    sh("settings put global animator_duration_scale 1")
    said = recorder.communicate(timeout=30)[0].decode(errors="replace").strip()
    home()
    return recorded(name), said


def stock_lock_wallpaper(tries):
    """
    How many unlocks were filmed after the second picture, and how many of them showed the wallpaper of Android's own
    lock screen. It is red here and the Home screen is green, so neither the picture nor its fade can look like it.
    """
    colour = lambda red, green, blue: (255 << 24 | red << 16 | green << 8 | blue) - (1 << 32)
    sh(f"am broadcast -W -n {APP}/.BackupProbe -a wallpapers --ei home {colour(30, 160, 70)} --ei lock {colour(200, 20, 60)}")
    time.sleep(3)
    filmed = wrong = 0
    for number in range(tries):
        sleep()
        wake()
        shown()
        frames, _ = film_unlock(f"wallpaper-{number}.mp4", 1 if number % 2 else 5, swipe=True)
        first = next((at for at, frame in enumerate(frames) if all(map(is_lit, frame))), None)
        rest = [] if first is None else frames[first:]
        red = [at for at, frame in enumerate(rest) if sum(r > 140 and g < 130 for r, g, _ in frame) > 1]
        early = [frame for frame in frames[:first] if sum(r > 140 and g < 130 for r, g, _ in frame) > 1]
        print(f"      unlock {number + 1}: red in {len(early)} frames before the picture, {len(rest)} after it, red in {red[:20]}: "
              f"{list(dict.fromkeys(rest))[:24]}", flush=True)
        filmed += len(set(rest)) > 1
        wrong += bool(red)
    return filmed, wrong


def comes_alive():
    """Unlock while the screen is recorded: a single screenshot can take longer than the whole effect."""
    shows = False
    for number in range(4):
        sleep()
        wake()
        shown()
        frames, said = film_unlock(f"alive-{number}.mp4", 5)
        print(f"      {len(frames)} frames while unlocking: {list(dict.fromkeys(frames))[:60]} {said}", flush=True)
        full = [at for at, frame in enumerate(frames) if all(map(is_lit, frame))]
        if full:
            rest = frames[full[-1] + 1:]
            print(f"      after it: {list(dict.fromkeys(rest))[:60]}", flush=True)
            shows = True
            if len(set(rest)) < 2:
                # The recorder stopped before or during the fade, so this recording cannot tell. Without any
                # fade there is only the Home screen left, in every recording, and the check still fails.
                continue
            # Sliding away would show the picture unchanged in one part of the screen after it has left another.
            slides = any(min(map(away, frame)) < 25 and max(map(away, frame)) > 110 for frame in rest)
            if not slides and all(near(frame, rest[-1]) for frame in rest):
                # Only the Home screen came after the picture: the recorder missed every frame between them. This
                # recording cannot tell either, and a picture that is simply cut away fails in all of them.
                continue
            return True, not slides and any(blend(frame, frames[full[-1]], rest[-1]) for frame in rest)
    return shows, False


def print_pixels():
    """How many near-white pixels are where the fingerprint appears."""
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    width, height = struct.unpack("<II", raw[:8])
    body = raw[len(raw) - width * height * 4:]
    count = 0
    for y in range(height * 72 // 100, height * 79 // 100, 2):
        row = body[(y * width + width * 42 // 100) * 4:(y * width + width * 58 // 100) * 4]
        count += sum(1 for i in range(0, len(row), 4) if min(row[i:i + 3]) > 190)
    return count


def screen_colour():
    """The colour of the wallpaper on the left edge, half way down, where no part of the lock screen is."""
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    width, height = struct.unpack("<II", raw[:8])
    at = len(raw) - width * height * 4 + (height * 55 // 100 * width + 4) * 4
    return tuple(raw[at:at + 3])


def shows(colour, seconds=10):
    return wait(lambda: max(abs(a - b) for a, b in zip(screen_colour(), colour)) < 30, seconds)


def tap_photo():
    """Tap the first picture in the photo picker, once its grid has loaded."""
    screen = ""
    for _ in range(12):
        sh("uiautomator dump /sdcard/picker.xml")
        screen = sh("cat /sdcard/picker.xml")
        for node in re.findall(r"<node [^>]*>", screen):
            label = re.search(r'content-desc="([^"]*)"', node)
            box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
            if label and box and re.match(r"(Photo|Media|Image)\b.*\d", label.group(1)):
                left, top, right, bottom = map(int, box.groups())
                sh(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
                if wait(lambda: "photopicker" not in front().lower(), 8):
                    return True
        time.sleep(1.5)
    print("      labels: " + " | ".join(filter(None, re.findall(r'(?:content-desc|text)="([^"]*)"', screen))))
    return False


adb("install", "-r", apk, check=True)
bank = bank_app()
prepare(png(360, 800, (20, 60, 90, 255)), png(360, 800, (0, 0, 0, 0)), bank)
sh(f"am start -W -n {APP}/.MainActivity")
time.sleep(3)
home()
enable()
check("accessibility service starts", wait(bound, 20))
home()

sleep()
wake()
# The first wake on a cold emulator can be too slow for the activity. The app then puts its
# overlay up instead, which is also its lock screen. Every later check needs the activity.
check("lock screen appears after waking", shown() or wait(fallback, 4))
check("PIN unlocks the phone", unlock())
check("lock screen is gone after unlocking", wait(lambda: LOCK not in front(), 6))
home()
alive, fades = comes_alive()
check("the second picture shows while unlocking", alive)
check("the second picture fades away as a whole", fades)
check("the app notes the second picture", "unlock: second picture" in history())
filmed, wrong = stock_lock_wallpaper(8)
print(f"      {filmed} unlocks filmed, {wrong} with the wallpaper of Android's own lock screen")
check("unlocks are filmed with two wallpapers", filmed >= 4)
check("the wallpaper of Android's own lock screen stays unseen after the picture", wrong == 0)
# A swipe up brings Android's PIN screen, also when it comes right after the screen turns on.
for pause in (.2, .8, 2):
    check(f"no swipe on LockStudio is lost {pause} s after waking",
          first_try(f"swiped after {pause} s", swipe_up, pause, 24 if pause < .5 else 5))
print("      " + "\n      ".join(line for line in history().splitlines() if re.search("unlock|swipe|touch|closed", line)), flush=True)

check("Android is not asked for its PIN screen again after the unlock",
      not re.search(r"unlock: second picture\n.*the PIN screen is missing", history()))

# The fingerprint is hidden until a finger is on it or close to it. CANCEL lifts the finger without a tap.
home()
sleep()
wake()
shown()
time.sleep(5)
wide, tall = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
hidden = print_pixels()
for place, x in (("on", 50), ("near", 32)):
    spot = f"{wide * x // 100} {tall * 756 // 1000}"
    sh(f"input motionevent DOWN {spot}")
    time.sleep(.7)
    touched_pixels = print_pixels()
    sh(f"input motionevent CANCEL {spot}")
    time.sleep(2.5)
    print(f"      white pixels: {hidden} before, {touched_pixels} touched {place} it, {print_pixels()} after", flush=True)
    check(f"the fingerprint appears when touched {place} it", touched_pixels > hidden + 150)
    check(f"the fingerprint hides again after a touch {place} it", print_pixels() <= hidden + 20)
unlock()
home()

# Focus modes: each has its own wallpaper, and a button on the lock screen goes to the next one.
normal, special = (20, 60, 90), (120, 30, 140)
sh(f"am broadcast -W -n {APP}/.FocusProbe -a create --es name Work --ei colour {(255 << 24 | 120 << 16 | 30 << 8 | 140) - (1 << 32)}")
sleep()
wake()
shown()
check("the lock screen shows the wallpaper of the focus mode", shows(special))
density = int(re.findall(r"\d+", sh("wm density"))[-1]) / 160
button = f"{round(wide - 45 * density)} {round(min(tall * .91, tall - 71 * density))}"
sh(f"input tap {button}")
check("the focus button brings the normal wallpaper back", shows(normal))
check("the focus button does not unlock the phone", locked() and LOCK in front())
sh(f"input tap {button}")
check("the focus button turns the mode on again", shows(special))
sh(f"input tap {button}")
print(f"      colour: {screen_colour()}, " + "; ".join(line for line in history().splitlines()[-12:] if "focus" in line), flush=True)
shows(normal)
unlock()
home()
sh(f"am broadcast -W -n {APP}/.FocusProbe -a clear")

# Opening the app brings an older wallpaper to the chosen size. The scan of an older
# wallpaper may first save its layers in a new folder, so look in the one in use.
sh(f"am start -W -n {APP}/.MainActivity")
large = wait(lambda: "sharp.jpg" in active_files(), 60)
print("      wallpaper files: " + " ".join(active_files().split()))
if not large:
    print(sh("logcat -d -s PhotoQuality AutoSceneDepth DepthStore AndroidRuntime | tail -30"))
check("the wallpaper is brought to the chosen size", large)

# Choosing a picture opens the photo grid, and the picture is kept in the app's own files.
adb("push", str(photo_file()), "/sdcard/Pictures/device-test.png", check=True)
sh("content call --uri content://media --method scan_file --arg /sdcard/Pictures/device-test.png")
for kind in ("image/gif", "video/*", "image/*"):
    home()
    sh(f"am start --activity-clear-task -n {APP}/.PickProbe --es type '{kind}'")
    check(f"choosing {kind} opens Photos", wait(lambda: "photopicker" in front().lower(), 15))
check("a picture can be tapped in Photos", tap_photo())
check("the chosen picture is kept by the app",
      wait(lambda: sh(f"run-as {APP} ls files/smart_widget_photo.png") == "files/smart_widget_photo.png", 20))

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

# Answered calls. Android may not report a silent call to apps until it is answered.
def audio_mode():
    return (re.findall(r"Actual mode\s*=\s*(\S+)", sh("dumpsys audio")) or ["unknown"])[0]


def call_screen():
    return "incallui" in front().lower()


def answered_call(ringer, asleep):
    """
    A call that comes with the display off always opens the call screen; otherwise it may only be a banner.
    The emulated modem sometimes drops a call before it is answered. Android's audio mode shows that, whatever
    LockStudio does, and only then is the call made again.
    """
    for _ in range(3):
        sh(f"cmd audio set-ringer-mode {ringer}")
        sleep()
        if not asleep:
            wake()
            shown()
        adb("emu", "gsm", "call", "5551234")
        time.sleep(6)
        ringing = audio_mode()
        sh("input keyevent KEYCODE_CALL")
        time.sleep(4)
        answered = audio_mode()
        print(f"      {ringer} call, ringer {sh('settings get global mode_ringer')}: {ringing} while ringing, "
              f"{answered} after answering, front: {front()}", flush=True)
        if answered == "MODE_IN_CALL":
            return
        end_call()
        time.sleep(3)
        unlock()
        home()
    check(f"the emulator connects a {ringer.lower()} call", False)


def end_call():
    adb("emu", "gsm", "cancel", "5551234")


for ringer in ("NORMAL", "VIBRATE", "SILENT"):
    kind = f"{ringer.lower()} call"
    for asleep in (False, True):
        when = "asleep" if asleep else "awake"
        answered_call(ringer, asleep)
        if asleep:
            check(f"{kind}, {when}: LockStudio does not cover the call screen", call_screen() and stays(call_screen, 5))
        end_call()
        check(f"{kind}, {when}: lock screen returns after it was answered", shown(12))
        check(f"{kind}, {when}: lock screen stays", stays(lambda: LOCK in front(), 4))
        unlock()
        home()
    answered_call(ringer, True)
    home()
    check(f"{kind}: lock screen shows when the call screen is left", shown(12))
    end_call()
    check(f"{kind}: lock screen is still up when that call ends", stays(lambda: LOCK in front(), 6))
    unlock()
    home()
answered_call("NORMAL", True)
sleep()
wake()
time.sleep(6)
check("locking during a call shows LockStudio or the call screen", call_screen() or LOCK in front())
end_call()
check("lock screen returns after a call that was locked", shown(12))
unlock()

# The app ends while its lock screen is up. It must return without another wake.
sleep()
wake()
shown()
before = connection()
kill()
check("the app starts again after it was stopped while locked", wait(lambda: connection() != before, 30))
check("lock screen returns after the app was stopped", shown(15))
before = connection()
sh("settings delete secure enabled_accessibility_services")
check("accessibility comes back while locked", wait(lambda: connection() != before, 20))
check("lock screen returns after accessibility went off", shown(15))
time.sleep(9)
check("the guard keeps the reason", "guard: APP_STOPPED, recovered" in history())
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

# A backup has to bring everything back after an uninstall.
probe("save")
backup = subprocess.run(["adb", "exec-out", f"run-as {APP} cat cache/probe.zip"], capture_output=True).stdout
check("backup file is written", len(backup) > 500 and backup[:2] == b"PK")
(out / "history.txt").write_text(history())
print("\nHistory kept by the app:\n" + history())
home()
adb("uninstall", APP, check=True)
adb("install", apk, check=True)
grant()
put("cache/probe.zip", backup)
probe("restore")
prefs = sh(f"run-as {APP} cat shared_prefs/depth_settings.xml")
check("restore brings the settings back", bank in prefs and 'name="overlay_enabled" value="true"' in prefs)
check("restore leaves out the old install's own state", "access_guard_known" not in prefs)
check("accessibility is not switched on before the user does it", stays(lambda: not access(), 15))
enable()
wait(bound, 20)
time.sleep(3)
sleep()
wake()
check("lock screen appears after restoring a backup", shown())
unlock()

# A damaged wallpaper must not bring Android's own lock screen back.
home()
sh(f"run-as {APP} sh -c 'for f in files/depth-*/*.png; do echo broken > $f; done'")
sh(f"am crash {APP}")
time.sleep(12)
sleep()
wake()
check("lock screen appears with a damaged wallpaper", shown())
check("the plain background is used", "plain background used" in history())
unlock()

# Repeated crashes: first the effects rest, then only the plain clock stays.
for level, crashes in ((1, 1), (2, 2)):  # One crash is already on record from the step above.
    for _ in range(crashes):
        home()
        before = connection()
        sh(f"am crash {APP}")
        wait(lambda: connection() != before, 60)
        time.sleep(3)
    check(f"repeated crashes switch on safe mode level {level}", f"safe mode level {level} is on" in history())
    sleep()
    wake()
    check(f"lock screen appears in safe mode level {level}", shown(15))
    check(f"PIN unlocks the phone in safe mode level {level}", unlock())

# After several crashes Android lets a stopped app wait, for minutes or longer. The app's own alarm must bring it back.
sleep()
wake()
check("lock screen appears before the app is stopped again", shown(15))
time.sleep(3)
before = connection()
kill()
check("the app starts again soon after crashes and a stop", wait(lambda: connection() != before, 25))
check("lock screen returns after crashes and a stop", shown(15))
unlock()

frozen, trace, emulator = freezes()
if frozen:
    print("      " + "\n      ".join(frozen + trace.splitlines()[:120]))
    print(f"      {len(frozen)} freezes, {emulator} of them proven to be the emulator's graphics driver")
    # What the app drew before each freeze.
    log = sh("logcat -d -v time -s LockFrames ActivityManager:E").splitlines()
    for i, line in enumerate(log):
        if f"ANR in {APP}" in line:
            print("      before the freeze:\n        " + "\n        ".join(row[:300] for row in log[max(0, i - 40):i + 8]))
check("no freeze caused by the app", len(frozen) <= emulator)

print("\nHistory after the restore:\n" + history())
sys.exit(f"{len(failures)} failed: " + "; ".join(failures) if failures else 0)
