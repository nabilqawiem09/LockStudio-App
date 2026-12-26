package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import kotlin.math.max
import kotlin.math.min

/** Where the user wants a widget. AUTO keeps it below the clock, or wherever Contour moves it. */
internal enum class WidgetPlace(val id:String){
    AUTO("auto"),TOP("top"),BOTTOM("bottom");
    companion object{fun parse(value:String?)=entries.firstOrNull{it.id==value}?:AUTO}
}

/** Widget rows with a fixed place. [strip] is the bare row between the fingerprint and the Now Bar. */
internal class WidgetBand(val ids:List<String>,val top:Float,val bottom:Float,val strip:Boolean=false)

/**
 * One frame's division of the enabled widgets. [middle] follows the clock, [clockTop] is where the
 * clock may start and [lift] is the room a bottom row above the fingerprint takes from the cards.
 */
internal class WidgetArrangement(val top:WidgetBand?,val middle:List<String>,val bottom:WidgetBand?,val clockTop:Float,val lift:Float){
    val bands get()=listOfNotNull(top,bottom)
}

internal object WidgetPlacementPolicy {
    const val CLOCK_TOP=.095f
    const val CLOCK_GAP_DP=12f
    /** Smaller surfaces (landscape, thumbnails) have no room for separate rows. */
    const val MIN_HEIGHT_DP=480f
    fun bandTop(h:Float,density:Float)=max(h*.045f,44f*density)
    fun clockBelow(h:Float,density:Float,rows:Float)=max(h*CLOCK_TOP,bandTop(h,density)+rows+CLOCK_GAP_DP*density)
    /** The clock keeps at least two thirds of the screen below its top edge. */
    fun clockHasRoom(h:Float,density:Float,rows:Float)=clockBelow(h,density,rows)<=h*.32f
    /**
     * A clock with a fixed area moves down together with its top edge, as far as [room] (the space left
     * by cards and widgets) allows.
     */
    fun shiftedBottom(normal:Float,shift:Float,room:Float)=if(shift<=0f)normal else min(normal+shift,max(normal,room))
}

internal object WidgetPlacement {
    const val GLOBAL="smart_global_place"
    fun key(id:String)="smart_place_$id"
    fun of(c:Context,id:String):WidgetPlace {
        val p=DepthStore.prefs(c)
        return WidgetPlace.parse(p.getString(key(id),null)?:p.getString(GLOBAL,null))
    }
    private fun ids(c:Context)=StudioV16.widgetIds(c,SmartWidgets.selected(c))
    private fun separate(c:Context,h:Float)=h>=WidgetPlacementPolicy.MIN_HEIGHT_DP*c.resources.displayMetrics.density

    /** Widgets that need room between the clock and the cards. */
    fun middle(c:Context,h:Float)=if(separate(c,h))ids(c).filter{of(c,it)==WidgetPlace.AUTO} else ids(c)
    /** The opened player also needs that room, unless the user moved every widget away. */
    fun reservesMiddle(c:Context,h:Float)=middle(c,h).isNotEmpty()||
        (ids(c).isEmpty()&&DepthStore.prefs(c).getBoolean("smart_music_allowed",false))

    fun base(c:Context,w:Float,h:Float):WidgetArrangement {
        val density=c.resources.displayMetrics.density
        val all=ids(c)
        val plain=WidgetArrangement(null,all,null,h*WidgetPlacementPolicy.CLOCK_TOP,0f)
        if(all.isEmpty()||!separate(c,h))return plain
        val groups=all.groupBy{of(c,it)}
        val upper=groups[WidgetPlace.TOP].orEmpty()
        val lower=groups[WidgetPlace.BOTTOM].orEmpty()
        if(upper.isEmpty()&&lower.isEmpty())return plain
        val top=if(upper.isEmpty())null else {
            val start=WidgetPlacementPolicy.bandTop(h,density)
            WidgetBand(upper,start,start+SmartWidgetRenderer.gridHeight(c,w,upper))
        }
        val bottom=if(lower.isEmpty())null else strip(c,w,h,lower)?:run{
            val end=LockLayout.current(c).accessoryBottom(h,h*FingerprintLocation.y(c),density,StudioV16.clearance(c),DepthStore.prefs(c).getBoolean("now_bar",true))
            WidgetBand(lower,end-SmartWidgetRenderer.gridHeight(c,w,lower),end)
        }
        return WidgetArrangement(top,groups[WidgetPlace.AUTO].orEmpty(),bottom,
            if(top==null)plain.clockTop else WidgetPlacementPolicy.clockBelow(h,density,top.bottom-top.top),
            if(bottom==null||bottom.strip)0f else bottom.bottom-bottom.top+LockLayout.current(c).accessoryGapDp*density)
    }

    /**
     * Contour also moves the AUTO widgets, so nothing stands between the digits and the subject: into the
     * strip under the fingerprint if they fit, else to the top. Null when neither has room.
     */
    fun contour(c:Context,w:Float,h:Float):WidgetArrangement? {
        val base=base(c,w,h)
        if(base.middle.isEmpty())return base
        val order=ids(c)
        fun with(band:WidgetBand?)=order.filter{it in base.middle||it in band?.ids.orEmpty()}
        if(base.bottom==null||base.bottom.strip)strip(c,w,h,with(base.bottom))?.let{
            return WidgetArrangement(base.top,emptyList(),it,base.clockTop,0f)
        }
        val density=c.resources.displayMetrics.density
        val upper=with(base.top)
        val rows=SmartWidgetRenderer.gridHeight(c,w,upper)
        if(!WidgetPlacementPolicy.clockHasRoom(h,density,rows))return null
        val start=WidgetPlacementPolicy.bandTop(h,density)
        return WidgetArrangement(WidgetBand(upper,start,start+rows),emptyList(),base.bottom,WidgetPlacementPolicy.clockBelow(h,density,rows),base.lift)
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
        val labels=arrayOf(if(ms)"Auto (ikut jam)" else "Auto (follows the clock)",
            if(ms)"Atas (di atas jam)" else "Top (above the clock)",if(ms)"Bawah (dekat cap jari)" else "Bottom (near the fingerprint)")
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
