package com.lockstudio.depth

import android.media.session.PlaybackState

/**
 * What a tap on the player should already show. Music apps confirm a command only after a moment, so the
 * buttons follow the tap at once and go back to the session's own state if it has not agreed by then.
 */
internal class PlaybackEcho<T:Any> {
    private var token:T?=null
    private var state=PlaybackState.STATE_NONE
    private var toggled=false
    private var until=0L

    /** Play or pause was sent; the session should end up in [wanted]. */
    fun toggle(session:T,wanted:Int,now:Long){token=session;state=wanted;toggled=true;until=now+HOLD_MS}
    /** Next or previous was sent; the session may stop or buffer briefly between two songs. */
    fun skip(session:T,displayed:Int,now:Long){token=session;state=displayed;toggled=false;until=now+HOLD_MS}
    fun clear(){token=null}
    fun holds(session:T,now:Long)=session==token&&now<until
    /** The session reported [real] by itself, so there is nothing left to bridge. */
    fun reported(session:T,real:Int?){if(toggled&&session==token&&real==state)clear()}
    fun shown(session:T,real:Int,now:Long)=when{
        holds(session,now)->state
        inTransit(real)->PlaybackState.STATE_PLAYING
        else->real
    }

    companion object {
        const val HOLD_MS=2500L
        /** Between two playing moments of the same session. */
        fun inTransit(state:Int)=state in listOf(PlaybackState.STATE_BUFFERING,PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_SKIPPING_TO_NEXT,PlaybackState.STATE_SKIPPING_TO_PREVIOUS,PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
            PlaybackState.STATE_FAST_FORWARDING,PlaybackState.STATE_REWINDING)
    }
}

/** Finds a skip button that an app offers under its own name instead of the standard action. */
internal object SkipWords {
    private val next=listOf("next","seterusnya","berikut")
    private val previous=listOf("previous","prev","sebelum")
    fun matches(name:String?,forward:Boolean):Boolean {
        val word=name.orEmpty().lowercase(java.util.Locale.ROOT)
        return "preview" !in word&&(if(forward)next else previous).any{it in word}
    }
}

/** Where the opened player stands, in pixels. Free of Android APIs for JVM tests. */
internal object PlayerSpot {
    const val FULL_DP=156f
    const val COMPACT_DP=68f
    const val PAGES_DP=24f
    /** A folded or single notification below the player. */
    const val CARDS_DP=NotificationFoldPolicy.CARD_DP+NotificationFoldPolicy.EDGES_DP

    /** The upright music card, and the least height that still shows the cover well. */
    const val CARD_DP=190f
    const val CARD_WIDTH_DP=164f
    const val CARD_MIN_DP=158f
    /** On: the upright card. Off: the wide player. */
    const val CARD="music_card"
    const val SIDE="music_player_side"

    /**
     * Top and lower limit of the upright card, or null without room for it. It stands as low as it can, right above
     * [end], and unlike the wide player it may cover a face.
     */
    fun card(usual:Float,end:Float,density:Float,pages:Boolean):Pair<Float,Float>? {
        val extra=if(pages)PAGES_DP*density else 0f
        if(end-usual<CARD_MIN_DP*density+extra)return null
        return maxOf(usual,end-CARD_DP*density-extra) to end
    }
    fun cardLeft(side:String?,screen:Float,margin:Float,width:Float)=when(side){
        "left"->margin
        "right"->screen-margin-width
        else->(screen-width)/2f
    }

    /**
     * Top and lower limit of the player between the clock and [end], the top of what stands below it. It keeps
     * below [headBottom] (0 when nothing has to stay clear), as the small card when the large one does not fit there.
     */
    fun place(usual:Float,end:Float,headBottom:Float,density:Float,pages:Boolean):Pair<Float,Float> {
        val extra=if(pages)PAGES_DP*density else 0f
        val full=FULL_DP*density+extra
        val compact=COMPACT_DP*density+extra
        val top=maxOf(usual,headBottom)
        if(end-top>=full)return top to top+full
        // Lifted a little if necessary: the small card always keeps room for its buttons.
        val low=minOf(top,end-compact)
        return low to if(headBottom>usual)low+compact else end
    }
}
