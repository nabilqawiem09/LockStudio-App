package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

// [BARU] Screen broadcasts are registered dynamically for the service lifetime.
internal class ScreenReceiver(
    private val onScreenOff: () -> Unit,
    private val onScreenOn: () -> Unit,
    private val onUserPresent: () -> Unit
) : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SCREEN_OFF -> {
                // [BARU] Play before artwork/session cleanup can delay the click.
                StudioAppearance.beginLockCycle()
                context?.let{c->if(DepthStore.prefs(c).getBoolean("overlay_enabled",false)&&
                    !NativeLockSession.callActive(c))StudioSound.play(c,"lock")}
                onScreenOff()
            }
            Intent.ACTION_SCREEN_ON -> onScreenOn()
            Intent.ACTION_USER_PRESENT -> onUserPresent()
            // [BARU] Real charger connection event, not every lockscreen render.
            Intent.ACTION_POWER_CONNECTED -> context?.let{c->
                val battery=c.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                // [BARU] Use Android's real charging type, not inferred MagSafe hardware.
                val plugged=battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,0)?:0
                if(plugged and android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS !=0)StudioSound.play(c,"wireless")
                else if(plugged>0)StudioSound.play(c,"charge")
            }
        }
    }

    companion object {
        fun filter(): IntentFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
    }
}
