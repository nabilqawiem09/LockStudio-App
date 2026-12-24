package com.lockstudio.depth

// [BARU] What Bank Shield does next. Kept free of Android calls so it can be tested.
internal object BankShieldPolicy {
    enum class Act { NONE, PAUSE, RESUME, CLEAR }

    // Usage access reports a newly opened app a little late.
    const val SETTLE_MS = 1500L
    const val FAST_MS = 500L
    const val IDLE_MS = 3000L
    const val BURST_MS = 6000L

    // bank: whether a chosen bank app is in front, or null when Android cannot tell us.
    fun act(bank: Boolean?, locked: Boolean, accessOn: Boolean, paused: Boolean, pausedForMs: Long): Act = when {
        // A locked phone always needs the lock screen, even with a bank app underneath.
        locked -> resume(accessOn, paused)
        bank == null -> Act.NONE
        bank -> if (accessOn) Act.PAUSE else Act.NONE
        paused && pausedForMs < SETTLE_MS -> Act.NONE
        else -> resume(accessOn, paused)
    }

    // Android's own dialogs, such as a permission request, open above the bank app.
    // So does the lock screen itself. Neither means that the bank was left.
    fun isAbove(pkg: String?, activity: String?) = pkg == "android" || pkg == "com.android.systemui" ||
        pkg?.endsWith(".permissioncontroller") == true ||
        activity == "com.lockstudio.depth.NativeLockActivity" || activity == "com.lockstudio.depth.KeyguardUnlockActivity"

    private fun resume(accessOn: Boolean, paused: Boolean) =
        if (!paused) Act.NONE else if (accessOn) Act.CLEAR else Act.RESUME

    // While accessibility is on, it reports a bank app at once. Quick checks are only
    // needed during a pause and just after an unlock, when a bank may already be open.
    fun nextCheck(paused: Boolean, sinceUnlockMs: Long): Long =
        if (paused || sinceUnlockMs in 0L until BURST_MS) FAST_MS else IDLE_MS
}
