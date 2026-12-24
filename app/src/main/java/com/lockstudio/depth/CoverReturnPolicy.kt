package com.lockstudio.depth

// [BARU] When LockStudio may return after an app, such as the camera, was opened
// above the lock screen. It must never cover an app that is still in use.
internal object CoverReturnPolicy {
    // Switching between lenses also releases the camera for a moment.
    const val SETTLE_MS = 800L
    // A window opened this close before the release replaced the viewfinder.
    const val WINDOW_LEAD_MS = 400L

    // appWindowAt: when an app last opened a window in this lock cycle, or 0 for none.
    // Without one, the camera was used by Android itself, for example for face unlock.
    fun cameraLeft(appWindowAt: Long, releasedAt: Long, now: Long): Boolean =
        appWindowAt > 0L && releasedAt > 0L && now - releasedAt >= SETTLE_MS &&
            appWindowAt < releasedAt - WINDOW_LEAD_MS
}
