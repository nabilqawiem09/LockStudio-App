# Studio Connect

Lets LockStudio and its companion launcher change wallpaper and focus mode together. Both stay separate apps with their own settings: when one is removed, switched off or broken, the other works as before. Open it under *Studio Connect* in LockStudio's settings.

## How it works

- The package `studio.connect` is the same, line for line, in both apps. Change it in both, `SharedTest.kt` included.
- Each app has one ContentProvider, `<application id>.connect`. There is no service, timer or polling: the apps speak only when something changes, or when the other one is installed or updated.
- The apps are signed with different keys, so Android's `signature` permission cannot protect the provider. Each app knows the other's package name and certificate and checks both on every call, in and out. A debug build also accepts a debug build signed with the same key.
- What is shared is one JSON document in topics, each with its own time and revision. The later change wins and a clash is written to the history. Values from outside are checked and bounded.
- Never shared: PIN, fingerprints, the text of notifications, location, Wi-Fi or Bluetooth names, personal files.
- Clock, depth, widgets, buttons and notifications are LockStudio's alone. The launcher can neither read nor change them. It gets a picture of a look, drawn by LockStudio with the words of calendars, reminders and songs hidden. 17.1.0-beta1 and beta2 shared more; `Shared.RETIRED` keeps those switches off for such versions too.
- The launcher's picture stands in front of LockStudio's own wallpaper, which is never overwritten. It returns as soon as the link is closed.

## Unlocking

Android alone decides when the phone is unlocked. Only after that does LockStudio tell the launcher which picture was shown and where, and fade away while the launcher plays the chosen motion. Without a connected launcher as the Home app, LockStudio leaves as it always did.

## Protection

Effects rest when Android's animations are off, on Battery Saver, on a low battery, when the phone is hot or short of memory, and in the Eco profile. After three calls without an answer the launcher is left alone for a while. Two crashes in a row during a change from the launcher switch on Safe Mode, which only the user ends.

## Limits

- LockStudio's colour filter still applies to a linked picture, so the two screens can differ while it is on.
- Of a video wallpaper the lock screen shows the first frame.
- The launcher is in a private repository, so CI here tests LockStudio alone. The pair is tested by hand on an emulator.
