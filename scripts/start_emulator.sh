#!/usr/bin/env bash
# Create and boot a headless emulator. Usage: start_emulator.sh <system image api, such as 37.0>
set -euo pipefail
image="system-images;android-$1;default;x86_64"
tools="$ANDROID_HOME/cmdline-tools/latest/bin"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
# avdmanager and the emulator otherwise disagree on the folder on GitHub's runners.
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
(yes || true) 2> /dev/null | "$tools/sdkmanager" --licenses > /dev/null 2>&1 || true
"$tools/sdkmanager" emulator platform-tools "$image" > /dev/null
echo no | "$tools/avdmanager" create avd --force --name lockstudio --package "$image" --device pixel_6
# Name every system library the runner image lacks, not only the first one.
qemu="$ANDROID_HOME/emulator/qemu/linux-x86_64/qemu-system-x86_64-headless"
LD_LIBRARY_PATH="$ANDROID_HOME/emulator/lib64:$ANDROID_HOME/emulator/lib64/qt/lib" ldd "$qemu" | grep 'not found' || true
nohup "$ANDROID_HOME/emulator/emulator" -avd lockstudio -no-window -no-audio -no-boot-anim \
  -no-snapshot -gpu swiftshader_indirect -memory 4096 > emulator.log 2>&1 &
emulator=$!
for _ in $(seq 140); do
  if [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
    adb shell settings put global window_animation_scale 0
    [ -z "${GITHUB_PATH:-}" ] || echo "$ANDROID_HOME/platform-tools" >> "$GITHUB_PATH"
    echo "Emulator is ready"
    exit 0
  fi
  kill -0 "$emulator" 2> /dev/null || break
  sleep 3
done
echo "Emulator did not start" >&2
adb devices -l || true
tail -n 60 emulator.log
exit 1
