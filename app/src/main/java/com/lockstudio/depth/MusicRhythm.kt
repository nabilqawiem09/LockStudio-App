package com.lockstudio.depth

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Bars and a glow that dance while a song plays. This is decoration: Android gives other apps no sound levels
 * without the microphone permission, so the movement never claims to follow the real audio.
 */
internal class MusicRhythm {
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

    companion object {
        const val KEY="media_rhythm"
        /** About 24 frames a second: smooth enough for bars, and far fewer redraws than the display's rate. */
        const val FRAME_MS=42L
        const val REST=.12f
        /** Soft lights along the bottom of a surface. */
        const val GLOWS=6
        /** The album's glow colour is itself dark enough for the text, so it may be nearly solid. */
        const val GLOW_ALPHA=.95f
        /** Without album colours the glow is a light tint and has to stay faint. */
        const val PLAIN_ALPHA=.24f
        const val EDGE_ALPHA=.55f
        /** Strength at distance [d] from the middle of a light, from 1 to 0 without a visible border. */
        fun falloff(d:Float):Float {val rest=1f-(d*d).coerceIn(0f,1f);return rest*rest}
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
