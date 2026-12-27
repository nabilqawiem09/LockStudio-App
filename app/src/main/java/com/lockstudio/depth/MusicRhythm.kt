package com.lockstudio.depth

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Small bars and glowing waves that move while a song plays. This is decoration: Android gives other apps no sound levels
 * without the microphone permission, so the movement never claims to follow the real audio.
 */
internal class MusicRhythm {
    /** Why the waves hold still although a song plays. */
    enum class Still { SAVER, REDUCED, SYSTEM, HOT, SAFE }

    /** 0 while resting, 1 while dancing; it eases between them so a pause settles instead of freezing. */
    var energy=0f
        private set
    /** Time of the drawn pose. It only runs while the bars may move. */
    var pose=POSE_MS
        private set
    /** True while another frame would look different. */
    var moving=false
        private set
    private var at=-1L

    fun update(playing:Boolean,motion:Boolean,now:Long){
        val target=if(playing)1f else 0f
        val step=if(at<0L)0L else (now-at).coerceIn(0L,MAX_STEP_MS)
        at=now
        if(!motion){energy=target;moving=false;return} // A still pose; nothing asks for more frames.
        energy=if(energy<target)(energy+step/RISE_MS).coerceAtMost(target) else (energy-step/FALL_MS).coerceAtLeast(target)
        pose+=step
        moving=playing||energy>0f
    }
    fun level(index:Int,count:Int)=REST+(level(index,count,pose)-REST)*energy

    /** Height of a wave at [x], 0 to 1. At rest a low, nearly flat line is left. */
    fun wave(layer:Int,x:Float):Float {
        val beat=.45f+.55f*swell(pose)
        val moving=lift[layer]*(.7f+.3f*beat)+swing[layer]*beat*curve(layer,x,pose)
        val still=.10f+.03f*curve(layer,x,pose)
        return (still+(moving-still)*energy).coerceIn(0f,1f)
    }

    companion object {
        const val KEY="media_rhythm"
        /** Light enough to go on while a phone is merely warm, as it is when charging; then it is drawn at half the pace. */
        const val WARM_FRAME_MS=84L
        fun still(saver:Boolean,reduced:Boolean,animators:Boolean,thermal:Int):Still?=when{
            thermal>=android.os.PowerManager.THERMAL_STATUS_SEVERE->Still.HOT
            saver->Still.SAVER
            reduced->Still.REDUCED
            !animators->Still.SYSTEM
            else->null
        }
        fun still(c:android.content.Context)=if(SafeMode.reduced)Still.SAFE else still(!StudioV16.powerMotion(c),DepthStore.prefs(c).getBoolean("studio_reduce_motion",false),
            android.animation.ValueAnimator.areAnimatorsEnabled(),LockPerformance.thermal(c))
        fun frameDelay(c:android.content.Context)=
            if(LockPerformance.thermal(c)>=android.os.PowerManager.THERMAL_STATUS_MODERATE)WARM_FRAME_MS else FRAME_MS
        /** About 24 frames a second: smooth enough for bars, and far fewer redraws than the display's rate. */
        const val FRAME_MS=42L
        const val REST=.12f
        const val WAVES=3
        private val travel=doubleArrayOf(.42,-.30,.22)
        private val length=doubleArrayOf(1.0,.74,1.42)
        private val lift=floatArrayOf(.34f,.44f,.26f)
        private val swing=floatArrayOf(.42f,.36f,.34f)

        /** Sideways moving curve from -1 to 1; [x] counts wavelengths. */
        fun curve(layer:Int,x:Float,time:Long):Float {
            val seconds=time/1000.0
            val main=sin(2*PI*(x*length[layer]-seconds*travel[layer])+layer*2.1)
            val ripple=sin(2*PI*(x*length[layer]*1.73-seconds*travel[layer]*1.6)+layer*1.3)
            return ((main+.38*ripple)/1.38).toFloat()
        }
        /** Swell of the beat from 0 to 1: a quick rise that never jumps, then a slow fall. */
        fun swell(time:Long):Float {
            val since=(time%BEAT_MS.toLong())/BEAT_MS
            val strong=if((time/BEAT_MS.toLong())%2L==0L)1.0 else .7
            return (strong*(if(since<.22)sin(since/.22*PI/2) else 1.0-(since-.22)/.78).coerceIn(0.0,1.0)).toFloat()
        }
        private const val POSE_MS=1310L
        private const val MAX_STEP_MS=120L
        private const val RISE_MS=260f
        private const val FALL_MS=420f
        private const val BEAT_MS=520.0

        /** Height of one bar from [REST] to 1. Low bars follow a beat, high bars flicker faster. */
        fun level(index:Int,count:Int,time:Long):Float {
            val place=if(count<=1)0.0 else index.toDouble()/(count-1)
            val seconds=time/1000.0
            val since=(time%BEAT_MS.toLong())/BEAT_MS
            val strong=if((time/BEAT_MS.toLong())%2L==0L)1.0 else .72
            val beat=exp(-since*3.4)*strong*(1.0-place*.65)
            val sway=abs(sin(2*PI*seconds*(.55+place*.5)+index*1.7))
            val flicker=abs(sin(2*PI*seconds*(1.1+place*1.3)+index*2.9))
            val shape=.78+.22*sin(index*.9+seconds*.8)
            return (REST+(1.0-REST)*(beat*.62+sway*.42+flicker*.32)*shape).coerceIn(REST.toDouble(),1.0).toFloat()
        }
    }
}
