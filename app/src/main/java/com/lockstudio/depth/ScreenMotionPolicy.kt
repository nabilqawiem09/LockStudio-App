package com.lockstudio.depth

import kotlin.math.min
import kotlin.math.roundToInt

// [BARU] Pure geometry shared by the editor, dashboard and regression tests.
internal object ScreenMotionPolicy {
    data class Fit(val scale:Float,val left:Float,val top:Float)
    fun fit(screenW:Int,screenH:Int,availableW:Int,availableH:Int):Fit?{
        if(screenW<=0||screenH<=0||availableW<=0||availableH<=0)return null
        val scale=min(availableW.toFloat()/screenW,availableH.toFloat()/screenH)
        return Fit(scale,(availableW-screenW*scale)*.5f,(availableH-screenH*scale)*.5f)
    }
    // Ease-out cubic, with an exact end value even after a skipped frame.
    fun progress(elapsed:Long,duration:Long):Float{
        if(duration<=0L)return 1f
        val remaining=1f-(elapsed.toFloat()/duration).coerceIn(0f,1f)
        return 1f-remaining*remaining*remaining
    }
    fun clockOpacity(elapsed:Long):Int=(153f+102f*progress(elapsed,260L)).roundToInt().coerceIn(153,255)
    fun wallpaperZoom(elapsed:Long):Float=1f+.035f*(1f-progress(elapsed,360L))
}
