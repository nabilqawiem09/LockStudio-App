package com.lockstudio.depth

import android.content.Context

// [BARU] Local appearance checkpoint; never copies credentials, messages or permissions.
internal object IntelligentStudio {
    fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    fun motion(c:Context)=!SafeMode.reduced&&StudioV16.powerMotion(c)&&!DepthStore.prefs(c).getBoolean("studio_reduce_motion",false)&&
        android.animation.ValueAnimator.areAnimatorsEnabled()
    fun checkpoint(c:Context):Boolean=runCatching{
        c.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).edit()
            .putString("clock",ClockPresets.snapshot(DepthStore.prefs(c)))
            .putLong("time",System.currentTimeMillis()).commit()
    }.getOrDefault(false)
    fun restore(c:Context):Boolean{
        val raw=c.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).getString("clock",null)?:return false
        return ClockPresets.restore(DepthStore.prefs(c),raw)
    }
    fun checkpointAt(c:Context)=c.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).getLong("time",0L) // [BARU]
}
