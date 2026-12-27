package com.lockstudio.depth

import android.media.AudioManager

// [BARU] How long call audio must stay quiet before the lock screen returns.
// The wait only exists so that LockStudio never covers a call that is still going.
internal object CallRecoveryPolicy {
    const val ANSWERED_MS = 200L
    const val RINGING_MS = 400L
    const val CAUTIOUS_MS = 1500L
    // A stop this soon after a relaunch is the closing call screen, not the user.
    const val EARLY_STOP_MS = 1200L

    fun active(mode: Int): Boolean = mode == AudioManager.MODE_RINGTONE ||
        mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION

    fun answered(mode: Int): Boolean = active(mode) && mode != AudioManager.MODE_RINGTONE

    // callNotice: whether a call notification is showing, or null without notification access.
    // Internet calls can fall silent between ringing and connecting, or while changing
    // audio route, so they need proof that the call is gone before the short wait applies.
    fun settle(lastCallMode: Int, callNotice: Boolean?): Long = when {
        lastCallMode == AudioManager.MODE_IN_CALL -> ANSWERED_MS
        callNotice != false -> CAUTIOUS_MS
        lastCallMode == AudioManager.MODE_IN_COMMUNICATION -> ANSWERED_MS
        else -> RINGING_MS
    }

    fun earlyStop(recoveredAt: Long, now: Long): Boolean =
        recoveredAt > 0L && now - recoveredAt in 0L until EARLY_STOP_MS
}
