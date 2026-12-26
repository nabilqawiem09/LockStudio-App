package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context

/** Where the user wants a widget. TOP is right below the clock; AUTO is too, unless Contour moves it. */
internal enum class WidgetPlace(val id:String){
    AUTO("auto"),TOP("top"),BOTTOM("bottom");
    companion object{fun parse(value:String?)=entries.firstOrNull{it.id==value}?:AUTO}
}

/** Free of Android APIs for JVM tests. */
internal object FaceClearance {
    /** The band between the clock and the cards, where the AUTO widgets normally stand. */
    private const val FROM=.28f
    private const val TO=.60f
    fun widgetsCover(faceTop:Float,faceBottom:Float,height:Float)=
        height>0f&&faceBottom>faceTop&&faceBottom>height*FROM&&faceTop<height*TO
}

/** Widget rows near the fingerprint. [strip] is the bare space between it and the Now Bar. */
internal class WidgetBand(val ids:List<String>,val top:Float,val bottom:Float,val strip:Boolean)

/**
 * One frame's division of the enabled widgets. [middle] is right below the clock and [lift] is the
 * room a bottom row above the fingerprint takes from the cards.
 */
internal class WidgetArrangement(val middle:List<String>,val bottom:WidgetBand?,val lift:Float)

internal object WidgetPlacement {
    /** Smaller surfaces (landscape, thumbnails) have no room for a separate row. */
    private const val MIN_HEIGHT_DP=480f
    const val GLOBAL="smart_global_place"
    fun key(id:String)="smart_place_$id"
    fun of(c:Context,id:String):WidgetPlace {
        val p=DepthStore.prefs(c)
        return WidgetPlace.parse(p.getString(key(id),null)?:p.getString(GLOBAL,null))
    }
    private fun ids(c:Context)=StudioV16.widgetIds(c,SmartWidgets.selected(c))
    private fun separate(c:Context,h:Float)=h>=MIN_HEIGHT_DP*c.resources.displayMetrics.density

    /** AUTO widgets leave the faces of the picture on screen uncovered. Main thread only. */
    private var aside=false
    /** Call before the clock is measured, so that it uses the room the widgets give up. */
    fun keepClear(c:Context,w:Float,h:Float,faces:Pair<Float,Float>?) {
        aside=faces!=null&&separate(c,h)&&FaceClearance.widgetsCover(faces.first,faces.second,h)&&
            strip(c,w,h,ids(c).filter{of(c,it)!=WidgetPlace.TOP})!=null
    }
    private fun near(c:Context,id:String)=when(of(c,id)){WidgetPlace.TOP->true;WidgetPlace.AUTO->!aside;WidgetPlace.BOTTOM->false}

    /** Widgets that stay between the clock and the cards. */
    fun middle(c:Context,h:Float)=if(separate(c,h))ids(c).filter{near(c,it)} else ids(c)
    /** The opened player also needs that room, unless the user moved every widget away. */
    fun reservesMiddle(c:Context,h:Float)=middle(c,h).isNotEmpty()||
        (ids(c).isEmpty()&&DepthStore.prefs(c).getBoolean("smart_music_allowed",false))

    fun base(c:Context,w:Float,h:Float):WidgetArrangement {
        val density=c.resources.displayMetrics.density
        val near=middle(c,h)
        val lower=ids(c).filter{it !in near}
        if(lower.isEmpty())return WidgetArrangement(near,null,0f)
        strip(c,w,h,lower)?.let{return WidgetArrangement(near,it,0f)}
        val layout=LockLayout.current(c)
        val end=layout.accessoryBottom(h,h*FingerprintLocation.y(c),density,StudioV16.clearance(c),DepthStore.prefs(c).getBoolean("now_bar",true))
        val rows=SmartWidgetRenderer.gridHeight(c,w,lower)
        return WidgetArrangement(near,WidgetBand(lower,end-rows,end,false),rows+layout.accessoryGapDp*density)
    }

    /**
     * Contour moves the AUTO widgets into the strip under the fingerprint if they fit, so nothing stands
     * between the digits and the subject. Widgets that the user placed stay where they are.
     */
    fun contour(c:Context,w:Float,h:Float):WidgetArrangement {
        val base=base(c,w,h)
        val fixed=base.middle.filter{of(c,it)==WidgetPlace.TOP}
        if(fixed.size==base.middle.size||base.bottom?.strip==false)return base
        return strip(c,w,h,ids(c).filter{it !in fixed})?.let{WidgetArrangement(fixed,it,0f)}?:base
    }

    private fun strip(c:Context,w:Float,h:Float,ids:List<String>):WidgetBand? {
        val rows=SmartWidgetRenderer.gridHeight(c,w,ids)
        return LockLayout.current(c).widgetStrip(h,h*FingerprintLocation.y(c),c.resources.displayMetrics.density,rows,DepthStore.prefs(c).getBoolean("now_bar",true))
            // Squeezed rows have no room for buttons, so widgets with controls keep a full-height place.
            ?.takeIf{(top,bottom)->bottom-top>=rows-1f||ids.none{it in listOf("music","focus","countdown")}}
            ?.let{(top,bottom)->WidgetBand(ids,top,bottom,true)}
    }

    fun name(c:Context,place:WidgetPlace)=when(place){
        WidgetPlace.AUTO->"Auto"
        WidgetPlace.TOP->if(StudioLocale.ms(c))"Atas" else "Top"
        WidgetPlace.BOTTOM->if(StudioLocale.ms(c))"Bawah" else "Bottom"
    }
    /** The place all enabled widgets share, or "Mixed". */
    fun summary(c:Context):String {
        val places=SmartWidgets.selected(c).map{of(c,it)}.distinct()
        return if(places.size>1)(if(StudioLocale.ms(c))"Campuran" else "Mixed")
            else name(c,places.firstOrNull()?:WidgetPlace.parse(DepthStore.prefs(c).getString(GLOBAL,null)))
    }
    /** Choice for one widget, or for every widget when [id] is null. */
    fun choose(a:Activity,id:String?,title:String,changed:()->Unit){
        val ms=StudioLocale.ms(a)
        val labels=arrayOf(if(ms)"Auto (elak muka, ikut gaya jam)" else "Auto (avoids faces, follows the clock style)",
            if(ms)"Atas (terus di bawah jam)" else "Top (right below the clock)",if(ms)"Bawah (dekat cap jari)" else "Bottom (near the fingerprint)")
        val current=if(id!=null)of(a,id).ordinal else SmartWidgets.selected(a).map{of(a,it)}.distinct().singleOrNull()?.ordinal?:-1
        AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(labels,current){dialog,index->
            val place=WidgetPlace.entries[index].id
            val edit=DepthStore.prefs(a).edit()
            if(id!=null)edit.putString(key(id),place) else {
                edit.putString(GLOBAL,place)
                SmartWidgets.kinds.forEach{edit.remove(key(it.id))}
            }
            edit.apply()
            changed()
            dialog.dismiss()
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
}
