package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

// [BARU] Normalized free layers: finite bounds, fixed type whitelist, bounded
// text/count, no remote URI or arbitrary file paths in imported configurations.
internal object FreeClockLayers {
    const val KEY="master_layers"
    const val IMAGE_REQUEST=419
    val types=listOf("Digital","Analog","Date","Text","Image","GIF","Shape","Weather","Battery","Timezone")
    data class Layer(val type:String,val x:Float=0.5f,val y:Float=0.5f,val size:Float=0.35f,
                     val rotation:Float=0f,val text:String="",val color:Int=Color.WHITE)
    // [BARU] Map all slider values onto a bounded movable clock box. Keep
    // a separate area for widget/notification cards and the authentication shortcut.
    // [BARU] More selected widgets reserve more room, while the clock stays
    // inside its existing safe area. The old allocation is kept in classic mode.
    private fun widgetClockLimit(c:Context,h:Float,normal:Float):Float{
        // [BARU] Reserve the same height for every real widget material. Previously
        // classic cards bypassed Auto Fit and an empty selection was shortened.
        val count=StudioV16.widgetIds(c,SmartWidgets.selected(c)).size
        return StudioV16Policy.widgetClockLimit(h,normal,count)
    }
    // [BARU] Resolve one notification budget for live and sample rendering.
    fun notificationCount(c:Context,notificationCountOverride:Int?=null):Int {
        val prefs=DepthStore.prefs(c)
        return NotificationStackPolicy.resolveCount(prefs.getBoolean("glass_notifications",true),notificationCountOverride){
            val entries=LockNotificationService.lockEntries() // [BARU] One listener snapshot per layout calculation.
            NotificationStackPolicy.displayCount(entries.map{it.chatIdentity},entries.map{it.packageName},
                prefs.getBoolean("smart_notification_group",true)) // [BARU] Match the rows users actually see.
        }
    }
    fun morphRegion(c:Context,w:Float,h:Float,config:ClockConfig,notificationCountOverride:Int?=null):RectF{ // [BARU]
        val p=DepthStore.prefs(c)
        val cards=notificationCount(c,notificationCountOverride)>0 // [BARU]
        val widgets=StudioV16.widgetIds(c,SmartWidgets.selected(c)).isNotEmpty()||p.getBoolean("smart_music_allowed",false)
        val top=h*0.095f
        val bottom=if(widgets)widgetClockLimit(c,h,h*(if(cards)0.43f else 0.49f)) else h*(if(cards)0.43f else 0.64f)
        // [BARU] Graffiti receives a wider canvas without altering existing clock faces.
        val graffiti=config.preset.collection==MultiStyleDepthClockView.Collection.GRAFFITI
        val height=(h*(if(graffiti).20f else .145f)*config.size*(config.stretch/1.25f)).coerceIn(h*0.045f,(bottom-top)*0.78f)
        val width=(w*(if(graffiti).82f else .58f)*config.size).coerceIn(w*0.24f,w*0.86f)
        val x=((config.x-0.10f)/0.80f).coerceIn(0f,1f)
        val y=((config.y-0.12f)/0.68f).coerceIn(0f,1f)
        val l=w*0.055f+(w*0.89f-width)*x
        val t=top+(bottom-top-height)*y
        return RectF(l,t,l+width,t+height)
    }
    // [BARU] A tall, independently resizable clock box, bounded before widgets/cards.
    // [BARU] Reversible height mapping gives the entire slider useful travel.
    fun adaptiveBottom(c:Context,h:Float,manual:Boolean=false,notificationCountOverride:Int?=null,widgetsAside:Boolean=false):Float{ // [BARU]
        val p=DepthStore.prefs(c) // [BARU]
        val auth=h*FingerprintLocation.y(c)
        val normal=min(h*0.73f,auth-h*0.045f).coerceAtLeast(h*0.58f)
        // [BARU] Manual Tall preferences must not disable Magazine's accessory budget.
        // [BARU] Manual editor and live surfaces share the same room. Auto fit
        // may reserve cards; manual geometry may deliberately overlap the subject.
        val mode=MultiStyleDepthClockView.depthMode(p)
        if(manual||((!p.getBoolean("smart_layout",true)||
            (ClockFitPolicy.extended(mode)&&!p.getBoolean(ClockFitPolicy.key(mode),true)))&&SmartWidgets.selected(c).isEmpty()))return normal
        // [BARU] Reserve space for widgets and actual notification entries.
        val density=c.resources.displayMetrics.density
        val widgets=!widgetsAside&&(StudioV16.widgetIds(c,SmartWidgets.selected(c)).isNotEmpty()||p.getBoolean("smart_music_allowed",false))
        val count=notificationCount(c,notificationCountOverride) // [BARU]
        val transparent=p.getBoolean("notifications_transparent",false)
        val limit=LockLayout.current(c).clockLimit(h,auth,density,normal,widgets,count>0,
            StudioV16.dots(c),transparent,StudioV16.clearance(c),count,p.getBoolean("now_bar",true),StudioV16.widgetIds(c,SmartWidgets.selected(c)).size) // [BARU]
        // [BARU] The room the widgets leave behind first gives the cards their full height.
        return if(!widgetsAside||StudioV16.dots(c))limit else (limit-NotificationStackPolicy.fullRowsExtraDp(count,transparent)*density).coerceAtLeast(min(limit,h*.30f))
    }
    // [BARU] Contour moves the widgets out of the way, so nothing stands between the digits and the
    // subject. [clock] is where the clock may start; [strip] is the bare row under the fingerprint.
    class WidgetPlace(val top:Float,val bottom:Float,val clock:Float,val strip:Boolean)
    // First choice is the strip between the fingerprint and the Now Bar, then the top of the screen.
    // Null on surfaces too small for either.
    fun widgetPlace(c:Context,w:Float,h:Float):WidgetPlace? {
        val density=c.resources.displayMetrics.density
        val ids=StudioV16.widgetIds(c,SmartWidgets.selected(c))
        val rows=SmartWidgetRenderer.gridHeight(c,w,ids)
        if(rows<=0f)return WidgetPlace(h*.095f,h*.095f,h*.095f,false)
        LockLayout.current(c).widgetStrip(h,h*FingerprintLocation.y(c),density,rows,DepthStore.prefs(c).getBoolean("now_bar",true))
            // Squeezed rows have no room for buttons, so widgets with controls keep the full-height place.
            ?.takeIf{(top,bottom)->bottom-top>=rows-1f||ids.none{it in listOf("music","focus","countdown")}}
            ?.let{(top,bottom)->return WidgetPlace(top,bottom,h*.095f,true)}
        val top=max(h*.045f,44f*density)
        val clock=top+rows+12f*density
        return if(clock<=h*.32f)WidgetPlace(top,top+rows,clock,false) else null
    }
    fun adaptiveHeight(c:Context,h:Float,stretch:Float):Float{
        val low=h*0.045f
        val high=(adaptiveBottom(c,h)-h*0.095f)*0.99f
        return low+(high-low)*((stretch-0.60f)/5.40f).coerceIn(0f,1f)
    }
    fun stretchForHeight(c:Context,h:Float,height:Float):Int{
        val low=adaptiveHeight(c,h,.60f)
        val high=adaptiveHeight(c,h,6f)
        return (60f+540f*((height-low)/(high-low).coerceAtLeast(1f)).coerceIn(0f,1f)).roundToInt()
    }
    // [BARU] Resolve the manual bounds before disabling Auto Fit in the same edit.
    fun clockSpace(c:Context,w:Float,h:Float,config:ClockConfig,manual:Boolean=false,notificationCountOverride:Int?=null):ClockSpace { // [BARU]
        val p=DepthStore.prefs(c)
        val tall=ClockFitPolicy.extended(MultiStyleDepthClockView.depthMode(p)) // [BARU] Magazine uses full height travel too.
        val bottom=if(tall)adaptiveBottom(c,h,manual,notificationCountOverride) else {
            val cards=notificationCount(c,notificationCountOverride)>0 // [BARU]
            val widgets=StudioV16.widgetIds(c,SmartWidgets.selected(c)).isNotEmpty()||p.getBoolean("smart_music_allowed",false)
            if(widgets)widgetClockLimit(c,h,h*(if(cards).43f else .49f)) else h*(if(cards).43f else .65f)
        }
        return ClockSpace(w,h,bottom,tall,config.size,config.preset==MultiStyleDepthClockView.ClockStyle.SAM_02)
    }
    fun iosRegion(c:Context,w:Float,h:Float,config:ClockConfig,notificationCountOverride:Int?=null):RectF { // [BARU]
        return clockBox(clockSpace(c,w,h,config,notificationCountOverride=notificationCountOverride),config)
    }
    // [BARU] Reuse one measured space for the box and the depth search.
    fun clockBox(space:ClockSpace,config:ClockConfig):RectF {
        val width=space.width(config.width)
        val height=space.height(config.stretch)
        val left=space.left(config.x,width)
        val top=space.top(config.y,height)
        return RectF(left,top,left+width,top+height)
    }
    // [BARU] Reserve independent interactive space without shortening hidden clock ink.
    fun accessoryTop(c:Context,w:Float,h:Float,bottom:Float,cards:Boolean,notificationCountOverride:Int?=null):Float{ // [BARU]
        val r=region(c,w,h,notificationCountOverride=notificationCountOverride)
        val p=DepthStore.prefs(c)
        if(!ClockFitPolicy.extended(MultiStyleDepthClockView.depthMode(p))||
            !GlassNumerals.adjustable(p))return r.bottom
        val d=c.resources.displayMetrics.density
        val widgetSpace=if(StudioV16.widgetIds(c,SmartWidgets.selected(c)).isNotEmpty()||p.getBoolean("smart_music_allowed",false)) max(CompactWidgetPolicy.rowBudgetDp(SmartWidgets.selected(c).size)*d,h*0.10f) else 0f
        val cardSpace=if(cards)max(100f*d,h*0.12f) else 0f
        return min(r.bottom,(bottom-widgetSpace-cardSpace-12f*d).coerceAtLeast(h*0.39f))
    }
    fun region(c:Context,w:Float,h:Float,overrideConfig:ClockConfig?=null,notificationCountOverride:Int?=null):RectF { // [BARU]
        val p=DepthStore.prefs(c)
        val config=overrideConfig?:ClockConfig.read(c)
        if(overrideConfig==null&&GlassNumerals.active(p)!=null)return iosRegion(c,w,h,config,notificationCountOverride) // [BARU]
        if(config.preset.name.startsWith("XM_"))return morphRegion(c,w,h,config,notificationCountOverride)
        if(config.preset.adjustable)return iosRegion(c,w,h,config,notificationCountOverride) // [BARU]
        val cards=notificationCount(c,notificationCountOverride)>0 // [BARU]
        // [BARU] Standard Depth uses the same modern selection as preview, Tall and Magazine.
        val widgets=StudioV16.widgetIds(c,SmartWidgets.selected(c)).isNotEmpty()||
            p.getBoolean("smart_music_allowed",false)
        val normal=h*(if(cards)0.31f else if(widgets)0.34f else 0.53f)
        val bottom=if(widgets)widgetClockLimit(c,h,normal) else normal
        return RectF(w*0.055f,h*0.095f,w*0.945f,bottom)
    }
    fun decode(raw:String):List<Layer>{
        require(raw.length<=12000)
        val array=JSONArray(raw);require(array.length()<=24)
        return (0 until array.length()).map{i->
            val o=array.getJSONObject(i);val type=o.getString("type");require(type in types)
            fun n(k:String,default:Double,lo:Double,hi:Double):Float{
                val value=o.optDouble(k,default);require(value.isFinite()&&value in lo..hi);return value.toFloat()
            }
            val txt=o.optString("text","");require(txt.length<=80)
            Layer(type,n("x",0.5,0.05,0.95),n("y",0.5,0.05,0.95),n("size",0.35,0.08,0.95),n("rotation",0.0,-180.0,180.0),txt,o.optInt("color",Color.WHITE))
        }
    }
    fun read(p:SharedPreferences):List<Layer> = runCatching { decode(p.getString(KEY,"[]")?:"[]") }.getOrDefault(emptyList())
    fun write(p:SharedPreferences,layers:List<Layer>){
        val arr=JSONArray()
        for(l in layers.take(24))arr.put(JSONObject().put("type",l.type).put("x",l.x.toDouble()).put("y",l.y.toDouble()).put("size",l.size.toDouble()).put("rotation",l.rotation.toDouble()).put("text",l.text.take(80)).put("color",l.color))
        p.edit().putString(KEY,arr.toString()).apply()
    }
    fun chooseImage(a:Activity){a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {addCategory(Intent.CATEGORY_OPENABLE);type="image/*"},IMAGE_REQUEST)}
    fun importImage(a:Activity,data:Intent?,changed:()->Unit){
        val uri=data?.data?:return;val c=a.applicationContext
        Thread {
            val ok=runCatching {
                val bitmap=android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(c.contentResolver,uri)){decoder,info,_->
                    val maxDim=max(info.size.width,info.size.height);if(maxDim>1200)decoder.setTargetSampleSize(ceil(maxDim/1200.0).toInt())
                    decoder.allocator=android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val tmp=File(c.filesDir,"clock_layer_image.tmp")
                tmp.outputStream().use{require(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
                bitmap.recycle();require(tmp.renameTo(File(c.filesDir,"clock_layer_image.png")))
            }.isSuccess
            a.runOnUiThread{if(!a.isDestroyed){Toast.makeText(a,if(ok)"Image imported" else "Image unavailable",Toast.LENGTH_SHORT).show();changed()}}
        }.start()
    }
    class Painter {
        private val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var imageAt=-1L;private var gifAt=-1L
        private var bitmap:Bitmap?=null;private var movie:Movie?=null
        private val gifPlayer=GifFramePlayer()
        var animated=false;private set
        fun draw(c:Canvas,context:Context,layers:List<Layer>,r:RectF,now:ZonedDateTime,cfg:ClockConfig,ink:Int,accent:Int){
            animated=false
            val fmt=DateTimeFormatter.ofPattern(if(cfg.is24)"HH:mm" else "h:mm",Locale.getDefault())
            val prefs=DepthStore.prefs(context)
            for(l in layers){
                val x=r.left+r.width()*l.x;val y=r.top+r.height()*l.y
                val maxW=r.width()*l.size;val maxH=r.height()*l.size
                val color=if(l.color==Color.WHITE)ink else l.color
                c.save();c.clipRect(r);c.rotate(l.rotation,x,y)
                p.reset();p.isAntiAlias=true;p.isFilterBitmap=true;p.color=color
                fun text(s:String){
                    p.typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
                    p.textSize=max(1f,maxH*0.95f);val m=p.measureText(s);if(m>maxW&&m>0)p.textSize*=maxW/m
                    c.drawText(s,x-p.measureText(s)/2,y-(p.ascent()+p.descent())/2,p)
                }
                when(l.type){
                    "Digital"->text(now.format(fmt))
                    "Date"->text(now.format(DateTimeFormatter.ofPattern("EEE, d MMM",Locale.getDefault())))
                    "Text"->text(l.text.ifBlank{"MY CLOCK"})
                    "Battery"->{val b=StudioAppearance.battery(context).first;text(if(b>=0)"$b%" else "—")}
                    "Timezone"->text(now.withZoneSameInstant(cfg.secondaryZone).format(fmt))
                    "Weather"->text(MasterClockExtras.weatherLabel(prefs))
                    "Shape"->{p.style=Paint.Style.STROKE;p.strokeWidth=max(1f,maxH*0.045f);c.drawRoundRect(RectF(x-maxW/2,y-maxH/2,x+maxW/2,y+maxH/2),maxH*0.18f,maxH*0.18f,p)}
                    "Analog"->{
                        val rad=min(maxW,maxH)/2
                        p.style=Paint.Style.STROKE;p.strokeWidth=max(1f,rad*0.045f);c.drawCircle(x,y,rad,p)
                        fun hand(a:Double,len:Float){val angle=Math.toRadians(a-90);c.drawLine(x,y,x+cos(angle).toFloat()*rad*len,y+sin(angle).toFloat()*rad*len,p)}
                        hand((now.hour%12)*30+now.minute*0.5+now.second/120.0,0.5f);hand(now.minute*6+now.second*0.1,0.75f)
                    }
                    "Image"->{
                        val f=File(context.filesDir,"clock_layer_image.png");if(f.lastModified()!=imageAt){imageAt=f.lastModified();bitmap=BitmapFactory.decodeFile(f.path)}
                        val b=bitmap;if(b!=null){val scale=min(maxW/b.width,maxH/b.height);val bw=b.width*scale;val bh=b.height*scale;c.drawBitmap(b,null,RectF(x-bw/2,y-bh/2,x+bw/2,y+bh/2),p)}
                        else text("Import image")
                    }
                    "GIF"->{
                        val play=cfg.motion&&!cfg.lowPower&&android.animation.ValueAnimator.areAnimatorsEnabled()&&prefs.getBoolean("gif_play",true)
                        if(gifPlayer.draw(c,context,MasterClockExtras.gifKey(context),RectF(x-maxW/2,y-maxH/2,x+maxW/2,y+maxH/2),play))animated=animated||play
                        else text("GIF unavailable")
                    }
                }
                c.restore()
            }
        }
    }
}

// [BARU] The editor inverts the same travel and size limits used by the renderer.
internal class ClockSpace(val w:Float,val h:Float,val bottom:Float,val tall:Boolean,size:Float,duo:Boolean){
    private val minX=w*.055f
    private val minY=h*.095f
    // [BARU] Piecewise width mapping keeps the upper half of the slider useful.
    private val middleWidth=(w*(if(tall).79f else .70f)*size).coerceIn(w*.34f,w*.82f)
    private val baseHeight=h*(if(duo).29f else .17f)*size
    private val low=h*.045f
    private val high=max(low,(bottom-minY)-h*.045f) // [BARU] Leave room for manual Y travel at max height.
    fun width(scale:Float):Float {
        val f=scale.coerceIn(.5f,1.5f)
        return if(f<=1f)w*.20f+(middleWidth-w*.20f)*(f-.5f)*2f
            else middleWidth+(w*.89f-middleWidth)*(f-1f)*2f
    }
    fun height(stretch:Float)=if(tall)low+(high-low)*((stretch-.60f)/5.40f).coerceIn(0f,1f)
        else (baseHeight*(stretch.coerceAtMost(3f)/1.25f)).coerceIn(low,high)
    fun left(x:Float,width:Float)=minX+(w*.89f-width)*((x-.10f)/.80f).coerceIn(0f,1f)
    fun top(y:Float,height:Float)=minY+(bottom-minY-height)*((y-.12f)/.68f).coerceIn(0f,1f)
    fun xAt(left:Float,width:Float,previous:Int):Int{
        val travel=w*.89f-width
        return if(travel<1f)previous else (10+80*((left-minX)/travel).coerceIn(0f,1f)).roundToInt()
    }
    fun yAt(top:Float,height:Float,previous:Int):Int{
        val travel=bottom-minY-height
        return if(travel<1f)previous else (12+68*((top-minY)/travel).coerceIn(0f,1f)).roundToInt()
    }
    fun widthAt(px:Float):Int { // [BARU] Exact inverse of the width slider.
        val f=if(px<=middleWidth).5f+.5f*(px-w*.20f)/(middleWidth-w*.20f).coerceAtLeast(.001f)
            else 1f+.5f*(px-middleWidth)/(w*.89f-middleWidth).coerceAtLeast(.001f)
        return (100f*f).roundToInt().coerceIn(50,150)
    }
    fun stretchAt(px:Float)=if(tall)
        (60f+540f*((px-low)/(high-low).coerceAtLeast(1f)).coerceIn(0f,1f)).roundToInt()
        else (125f*min(px,high)/baseHeight.coerceAtLeast(1f)).roundToInt().coerceIn(60,300)
}
