#!/usr/bin/env bash
# Create and boot a headless emulator. Usage: start_emulator.sh <system image api, such as 37.0>
set -euo pipefail
image="system-images;android-$1;default;x86_64"
tools="$ANDROID_HOME/cmdline-tools/latest/bin"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
(yes || true) 2> /dev/null | "$tools/sdkmanager" --licenses > /dev/null 2>&1 || true
"$tools/sdkmanager" emulator platform-tools "$image" > /dev/null
echo no | "$tools/avdmanager" create avd --force --name lockstudio --package "$image" --device pixel_6
nohup "$ANDROID_HOME/emulator/emulator" -avd lockstudio -no-window -no-audio -no-boot-anim \
  -no-snapshot -gpu swiftshader_indirect -memory 4096 > emulator.log 2>&1 &
timeout 300 adb wait-for-device
timeout 420 bash -c 'until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; do sleep 3; done'
adb shell settings put global window_animation_scale 0
[ -z "${GITHUB_PATH:-}" ] || echo "$ANDROID_HOME/platform-tools" >> "$GITHUB_PATH"
