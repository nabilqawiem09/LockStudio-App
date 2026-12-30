# LockStudio

An Android lock screen and clock app: depth clocks that sit behind the subject of your photo, widgets, notifications, a Now Bar and charging animations.

## Install

Download `app-debug.apk` from the [latest release](https://github.com/nabilqawiem09/LockStudio-App/releases/latest). Later versions install from inside the app.

## Build

Needs Python 3.12, JDK 17 and the Android SDK (platform 35).

```
python3 -m pip install onnx==1.17.0
python3 prepare_assets.py
./gradlew :app:assembleDebug
```

`prepare_assets.py` synthesises the sounds and downloads the scene model, checking its checksum.

## Release

Raise `versionCode` in `app/build.gradle.kts`, then run the Build workflow on `main` with *publish* ticked. It needs the `LOCKSTUDIO_SIGNING_BUNDLE` secret and refuses to publish with a different signing key.

## Studio Connect

LockStudio can work together with its companion launcher. See [STUDIO_CONNECT.md](STUDIO_CONNECT.md).

## Third-party parts

- PP-MobileSeg-Base scene model, PaddlePaddle/PaddleSeg, Apache-2.0
- ONNX Runtime, MIT
- Google ML Kit, under Google's terms
- Material Icons, Google, Apache-2.0

LockStudio is not affiliated with Samsung, Apple, Google or Xiaomi.
