# Studio Connect

Lets LockStudio and its companion launcher change together. Both stay separate apps with their own settings: when one is removed, switched off or broken, the other works as before. Open it under *Studio Connect* in LockStudio's settings.

## How it works

- The package `studio.connect` is the same, line for line, in both apps. Change it in both, `SharedTest.kt` included.
- Each app has one ContentProvider, `<application id>.connect`. There is no service, timer or polling: the apps speak only when something changes, or when the other one is installed or updated.
- The apps are signed with different keys, so Android's `signature` permission cannot protect the provider. Each app knows the other's package name and certificate and checks both on every call, in and out. A debug build also accepts a debug build signed with the same key.
- What is shared is one JSON document in topics, each with its own time and revision. The later change wins and a clash is written to the history. Values from outside are checked and bounded.
- Never shared: PIN, fingerprints, the text of notifications, location, Wi-Fi or Bluetooth names, personal files.
- The launcher can edit a look. LockStudio draws the preview itself and hides the words of calendars, reminders and songs in it. Only what the user changes is written, with what has to change along with it: a size, height or position ends Auto Fit, a colour ends the automatic colour, and a widget joins the widget list. Nothing is written otherwise, also not by an update.
- The launcher's picture, widget material and icons stand in front of LockStudio's own choices, which are never overwritten. They return as soon as the link is closed.

## Unlocking

Android alone decides when the phone is unlocked. Only after that does LockStudio tell the launcher which picture was shown and where, and fade away while the launcher plays the chosen motion. Without a connected launcher as the Home app, LockStudio leaves as it always did.

## Protection

Effects rest when Android's animations are off, on Battery Saver, on a low battery, when the phone is hot or short of memory, and in the Eco profile. After three calls without an answer the launcher is left alone for a while. Two crashes in a row during a change from the launcher switch on Safe Mode, which only the user ends.

## Limits

- LockStudio's colour filter still applies to a linked picture, so the two screens can differ while it is on.
- Of a video wallpaper the lock screen shows the first frame.
- Notification settings decide what LockStudio draws. Android still receives every notification.
- The launcher is in a private repository, so CI here tests LockStudio alone. The pair is tested by hand on an emulator.
