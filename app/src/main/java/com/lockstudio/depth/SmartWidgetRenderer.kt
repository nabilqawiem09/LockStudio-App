package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.widget.*
import kotlin.math.*

/** The weather conditions of the label, in the app's language. */
internal object WeatherWords {
    private val malay=mapOf("Clear" to "Cerah","Cloudy" to "Mendung","Fog" to "Kabus","Rain" to "Hujan","Snow" to "Salji","Storm" to "Ribut")
    fun of(c:Context,condition:String)=if(StudioLocale.ms(c))malay[condition]?:condition else condition
}

// [BARU] Shared premium card surface. Wallpaper sampling is confined to the
// rounded card before drawing crisp content. Software frosted proxy is fallback.
internal class PremiumCardMaterial(private val context:Context) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val hardware=PremiumGlass()
    private val optics=OpticalBackdrop() // [BARU] Shape-aware standard glass.
    private var source:Bitmap?=null
    private var proxy:Bitmap?=null
    private val density=context.resources.displayMetrics.density
    fun draw(c:Canvas,r:RectF,style:String,radius:Float,opacity:Int=92,bg:Bitmap?=null,w:Float=c.width.toFloat(),h:Float=c.height.toFloat(),notification:Boolean=false,lightOverride:Boolean?=null){
        if(r.width()<=0f||r.height()<=0f)return
        val light=lightOverride?:StudioAppearance.light(context)
        // [BARU] One draw call with no wallpaper sampling on the widget frame path.
        if(LockLayout.current(context)==LockLayout.ORBIT){
            p.reset();p.isAntiAlias=true
            // The usual opacity gives clear glass; a higher one makes it denser.
            if(style=="Frost"&&LiquidCardGlass.on(context)&&LiquidCardGlass.draw(context,c,bg,w,h,r,radius,false,light,(opacity-74)/100f))return
            if(style=="Frost"&&bg!=null&&!bg.isRecycled)optics.draw(c,bg,w,h,r,radius,18f*density,0f,1.0f,0f,reduced=true) // [BARU]
            if(CardMaterials.draw(c,r,style,radius,opacity,light,WallpaperPalette.now?.card(light)?:if(light)0xfff0f3f8.toInt() else 0xff171c24.toInt(),density,p){
                    optics.draw(c,bg?:return@draw,w,h,r,radius,16f*density,0f,1.0f,0f,reduced=true)})return // [BARU]
            p.color=WallpaperPalette.now?.card(light)?:if(light)0xfff0f3f8.toInt() else 0xff171c24.toInt()
            p.alpha=((opacity.coerceIn(40,100)*(if(style=="Deep")2.55f else if(style=="Frost")1.45f else 1.98f)).roundToInt()).coerceIn(0,255)
            c.drawRoundRect(r,radius,radius,p)
            return
        }
        val shape=Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)}
        p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
        c.save();c.clipPath(shape)
        if(style in listOf("Liquid Glass","Crystal Glass","Soft Frost","Frost","Magazine Editorial")&&bg!=null&&!bg.isRecycled){
            val liquid=style=="Liquid Glass"
            val frost=style in listOf("Soft Frost","Frost")
            val rendered=if(liquid||frost)optics.draw(c,bg,w,h,r,radius,(if(liquid)8f else 18f)*density,
                if(liquid)11f*density else 0f,if(liquid)1.35f else 1.18f,if(liquid).35f else .10f,reduced=LockPerformance.constrained(context))
                else hardware.draw(c,bg,w,h,(if(style=="Crystal Glass")16f else 28f)*density,if(style=="Crystal Glass")0.12f else 0.08f)
            if(!rendered){ // [BARU] Existing other widget materials remain unchanged.
                if(source!==bg){source=bg;proxy=runCatching{Bitmap.createScaledBitmap(bg,36,(36f*bg.height/bg.width).toInt().coerceIn(16,100),true)}.getOrNull()}
                proxy?.let{b->c.drawBitmap(b,null,RectF().also{WallpaperFrame.place(it,b,WallpaperFrame.of(bg),w,h)},p)}
            }
        }
        // [BARU] Dark optical glass, with a readable tint over bright wallpapers.
        val alpha=if(style=="Liquid Glass")(opacity*.78f).roundToInt().coerceIn(42,78) else if(notification)max(74,opacity) else max(72,opacity) // [BARU] Reveal optical detail while keeping text contrast.
        val tint=if(light)0xfff4f5f8.toInt() else if(style=="Liquid Glass")0xff0c0d11.toInt() else 0xff18202c.toInt()
        fun col(v:Int,a:Int)=(v and 0xffffff) or ((a.coerceIn(0,255)) shl 24)
        val top=when(style){
            "Luxury Graphite"->if(light)0xffe3e6ec.toInt() else 0xff414956.toInt()
            "Magazine Editorial"->if(light)0xfff5eee1.toInt() else 0xff343129.toInt()
            "Crystal Glass"->if(light)0xffe7f4fb.toInt() else 0xff26364b.toInt()
            "Soft Frost","Frost"->if(light)0xfff5f2fb.toInt() else 0xff303045.toInt()
            else->if(light)0xffeff9fc.toInt() else 0xff25272e.toInt()
        }
        p.shader=LinearGradient(r.left,r.top,r.right,r.bottom,col(top,alpha*255/100),col(tint,alpha*255/100),Shader.TileMode.CLAMP)
        c.drawRect(r,p);p.shader=null
        p.shader=LinearGradient(r.left,r.top,r.left,r.top+r.height()*0.38f,0x30ffffff,Color.TRANSPARENT,Shader.TileMode.CLAMP);c.drawRect(r,p);p.shader=null
        if(style=="Liquid Glass"){
            // A thin inner optical highlight, not a broad gray strip over the content.
            p.style=Paint.Style.STROKE;p.strokeWidth=density*0.7f
            val inset=RectF(r).apply{inset(density*1.3f,density*1.3f)}
            p.shader=LinearGradient(r.left,r.top,r.right,r.bottom,intArrayOf(0x88ffffff.toInt(),0x12ffffff,0x44ffffff),floatArrayOf(0f,0.56f,1f),Shader.TileMode.CLAMP)
            c.drawRoundRect(inset,(radius-density).coerceAtLeast(0f),(radius-density).coerceAtLeast(0f),p);p.shader=null;p.style=Paint.Style.FILL
        }
        c.restore()
        p.style=Paint.Style.STROKE;p.strokeWidth=if(style=="Crystal Glass")density*1.4f else density*0.8f
        p.shader=LinearGradient(r.left,r.top,r.right,r.bottom,if(light)0xffc5cbd3.toInt() else 0xaaffffff.toInt(),if(light)0x55a8aeb5 else 0x335c6774,Shader.TileMode.CLAMP)
        c.drawRoundRect(r,radius,radius,p);p.shader=null;p.style=Paint.Style.FILL
    }
}
internal object NotificationLooks {
    // [BARU] Single GlassLock notification design; only the color theme is selectable.
    // [BARU] Only the two approved standard materials. Unknown/old variants normalize safely.
    fun material(c:Context)=if(DepthStore.prefs(c).getString("notification_glass_material","liquid")=="frosted")"frosted" else "liquid"
    /** Whether the notification cards carry dark text. Frosted cards keep the chosen theme when all colours follow the wallpaper. */
    fun light(c:Context)=if(!NotificationFrost.on(c))shared(c) else if(SafeMode.reduced)chosen(c) else NotificationFrost.darkText(chosen(c))
    /** Theme of the widgets. */
    fun shared(c:Context)=WallpaperPalette.now?.light?:chosen(c)
    /** Theme of solid cards outside the lock screen. */
    fun solid(c:Context)=if(NotificationFrost.on(c))chosen(c) else shared(c)
    /** The theme picked for the notification cards. */
    fun chosen(c:Context)=when(DepthStore.prefs(c).getString("smart_notification_theme","dark")){"light"->true;"system"->StudioAppearance.light(c);else->false}
    fun configure(a:Activity,changed:()->Unit){
        val p=DepthStore.prefs(a)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(20,12,20,12)}
        // [BARU] Discard obsolete notification-style preferences, not widget materials.
        p.edit().remove("smart_notification_style").remove("glasslock_style_migrated").apply()
        root.addView(TextView(a).apply{text=if(StudioLocale.ms(a))"Notifikasi skrin kunci" else "Lock screen notifications";textSize=16f})
        root.addView(TextView(a).apply{text=a.getString(R.string.studio_text_165);textSize=13f})
        val theme=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf(a.getString(R.string.studio_text_116),a.getString(R.string.studio_text_117),a.getString(R.string.studio_text_119)));setSelection(listOf("dark","light","system").indexOf(p.getString("smart_notification_theme","dark")).coerceAtLeast(0))}
        root.addView(theme)
        // [BARU] Card transparency is controlled on the notifications tab.
        theme.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,v:android.view.View?,position:Int,id:Long){p.edit().putString("smart_notification_theme",listOf("dark","light","system")[position]).apply();changed()}
            override fun onNothingSelected(parent:AdapterView<*>?){}
        }
        root.addView(Switch(a).apply{minHeight=(48*a.resources.displayMetrics.density).toInt();showText=false;text=if(StudioLocale.ms(a))"Getaran halus notifikasi baharu" else "Subtle haptic for new notifications";isChecked=p.getBoolean("smart_notification_haptic",true);setOnCheckedChangeListener{_,v->p.edit().putBoolean("smart_notification_haptic",v).apply();changed()}})
        root.addView(Switch(a).apply{minHeight=(48*a.resources.displayMetrics.density).toInt();showText=false;text=a.getString(R.string.studio_text_166);isChecked=p.getBoolean("smart_notification_group",true);setOnCheckedChangeListener{_,v->p.edit().putBoolean("smart_notification_group",v).apply();changed()}})
        AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_167)).setView(root).setPositiveButton(a.getString(R.string.studio_text_146),null).show()
    }
}
internal class SmartWidgetRenderer(private val c:Context,private val surface:PremiumCardMaterial){
    companion object {
        private const val PLAYER_RADIUS=22f
        private const val GRID_GAP=6f
        private val namedTiles=setOf("prayer","hijri","screen_time") // [BARU]
        private val wideIds=setOf("glass_rect","glass_inline","signature")
        private fun gridColumns(usable:Float,density:Float)=if(usable>=280f*density)4 else if(usable>=205f*density)3 else 2
        private fun gridWeight(c:Context,id:String)=if(WidgetLook.chosen(c)!=WidgetLook.CLASSIC&&id!=SmartWidgets.FIXED_PHOTO)(if(if(id==NamedBatteryPolicy.ID)NamedBattery.wide(c) else WidgetArtPolicy.wide(id))2 else 1)
            else if(id in wideIds||id in listOf("calendar","music","focus")||(if(id==NamedBatteryPolicy.ID)NamedBattery.wide(c) else SmartWidgets.shape(c,id) in listOf("Capsule","Wide","Medium","Feature")))2 else 1
        // [BARU] Width to height of the photo capsule, so the crop editor matches the lock screen.
        private const val TALL_RATIO=.6f
        fun photoTileAspect(c:Context,w:Float):Float {
            val density=c.resources.displayMetrics.density
            val usable=w-2f*LockLayout.current(c).sideMarginDp*density
            val columns=gridColumns(usable,density)
            val gap=GRID_GAP*density
            val cell=(usable-gap*(columns-1))/columns
            val row=WidgetArtPolicy.rowDp(WidgetLook.chosen(c))*density
            if(SmartWidgets.tall(c,SmartWidgets.FIXED_PHOTO))return (cell/(2f*row+gap)).coerceIn(.3f,TALL_RATIO)
            return ((2f*cell+gap)/row).coerceIn(1.5f,6f)
        }
        // [BARU] Full height of the widget rows, so the clock can start right below them.
        fun gridHeight(c:Context,w:Float,ids:List<String>):Float {
            val density=c.resources.displayMetrics.density
            val layout=LockLayout.current(c)
            val rows=if(ids.any{SmartWidgets.tall(c,it)})CompactWidgetPolicy.TALL_ROWS else CompactWidgetPolicy.visibleRows(ids,gridColumns(w-2f*layout.sideMarginDp*density,density)){gridWeight(c,it)}.size
            return if(rows==0)0f else (rows*WidgetArtPolicy.rowDp(WidgetLook.chosen(c))+(rows-1)*GRID_GAP)*density
        }
    }
    // [BARU] The opened music player needs its old place below the clock.
    val playerOpen:Boolean get()=expandedPlayer
    /** Set by the host when the opened player has room to be the upright card. */
    var uprightPlayer=false
    private val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text=TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val art by lazy(LazyThreadSafetyMode.NONE){WidgetArt(c)}
    private val hits=mutableListOf<Pair<RectF,String>>()
    private val steps=SmartStepObserver(c)
    private val compass=QiblaCompass(c){onCompassFrame?.invoke()} // [BARU]
    /** Set by the lock screen to redraw when the phone turns while the qibla widget is shown. */
    var onCompassFrame:(()->Unit)?=null
    private fun qibla(canvas:Canvas,r:RectF,ink:Int,accent:Int,write:(String,Float,Float)->Unit){
        val bearing=PrayerTimes.table(c)?.bearing?:return
        val radius=min(r.width()*.32f,r.height()*.33f)
        QiblaCompass.draw(canvas,r.centerX(),r.top+r.height()*.42f,radius,bearing,compass.heading,ink,accent,p)
        write((if(StudioLocale.ms(c))"Kiblat" else "Qibla")+" ${bearing.roundToInt()}°"+if(compass.heading!=null&&!compass.reliable)" ?" else "",r.centerX(),r.top+r.height()*.94f)
    }
    private var page=0
    private var lastGridIds=emptyList<String>() // [BARU] Reset a stale page after selection changes.
    // [BARU] Show a newly active music session, but allow paging to other widgets.
    private var mediaVisible=false
    // [BARU] The compact player shares the existing session and permission checks.
    private var expandedPlayer=false
    private var compactPlayer=false
    // [BARU] Let the host suppress a second charging surface in the same frame.
    private var statusBarVisible=false
    fun mediaBarVisible()=compactPlayer||statusBarVisible
    private val capsule=RectF()
    private val playPath=Path()
    private fun capsuleBounds(w:Float,h:Float,authY:Float):Boolean {
        val layout=LockLayout.current(c)
        val span=layout.nowBarWidth(w,h,dp(1f),authY)
        if(span<=0f)return false
        val vertical=layout.nowBarVertical(h,dp(1f),authY)?:return false
        val cy=vertical.first;val half=vertical.second/2f
        capsule.set((w-span)/2f,cy-half,(w+span)/2f,cy+half)
        return true
    }

    // The Now Bar follows the wallpaper colours when that switch is on.
    private fun barFill(usual:Int)=WallpaperPalette.now?.let{it.card and 0xf0ffffff.toInt()}?:usual
    private fun barInk()=WallpaperPalette.now?.ink?:Color.WHITE
    private fun barTint(usual:Int)=WallpaperPalette.now?.accent?:usual
    private fun barTrack(usual:Int)=WallpaperPalette.now?.let{it.ink and 0x33ffffff}?:usual
    /** Draws the Now Bar's shape. On glass, small coloured text turns into plain ink to stay readable. */
    private fun barSurface(canvas:Canvas,usual:Int){
        barGlass=LiquidCardGlass.control(c,canvas,barPicture,barScreenW,barScreenH,capsule,capsule.height()/2f)
        p.reset();p.isAntiAlias=true
        if(barGlass)return
        p.color=barFill(usual)
        canvas.drawRoundRect(capsule,capsule.height()/2f,capsule.height()/2f,p)
    }
    /** The contents grow with the capsule; a low one keeps them at their usual size. */
    private fun bp(v:Float)=dp(v)*(capsule.height()/dp(48f)).coerceIn(1f,1.2f)
    private fun barLabel(canvas:Canvas,s:String,x:Float,y:Float,size:Float,color:Int,maxWidth:Float,center:Boolean=false)=
        label(canvas,s,x,y,bp(size)/dp(1f),color,maxWidth,center)
    private var barGlass=false
    private var barPicture:Bitmap?=null
    private var barScreenW=0f
    private var barScreenH=0f
    private fun barBackdrop(bg:Bitmap?,w:Float,h:Float){barPicture=bg;barScreenW=w;barScreenH=h}
    private fun barDetail(tint:Int)=if(barGlass)LiquidCardGlass.quiet(WallpaperPalette.now?.light?:false) else tint
    // [BARU] Keep the center label independent of the play/pause touch target.
    private fun drawPlayer(canvas:Canvas,title:String,playing:Boolean,canToggle:Boolean,live:Boolean,progress:Float?=null,artist:String="",art:Bitmap?=null,album:AlbumColours?=null){ // [BARU] Real progress in the compact player.
        val cy=capsule.centerY()
        val end=capsule.right-if(canToggle)bp(48f) else bp(12f)
        val dancing=rhythmOn()
        barSurface(canvas,0xf01a202c.toInt())
        album?.let{albumFill(canvas,capsule,capsule.height()/2f,it)}
        val accent=album?.accent?:barTint(0xffa5d4ff.toInt())
        if(dancing)rhythmWave(canvas,capsule,capsule.height()/2f,capsule.height()*.62f,accent,album)
        p.color=accent
        // [BARU] Actual cover art in the compact Now Bar.
        if(art!=null&&!art.isRecycled){
            val rect=RectF(capsule.left+bp(7f),cy-bp(15f),capsule.left+bp(37f),cy+bp(15f))
            canvas.save()
            canvas.clipPath(Path().apply{addRoundRect(rect,bp(7f),bp(7f),Path.Direction.CW)})
            p.isFilterBitmap=true
            canvas.drawBitmap(art,null,rect,p)
            canvas.restore()
        }else if(dancing)rhythmBars(canvas,capsule.left+bp(14f),cy,bp(20f),4,bp(4.5f),bp(2.6f),accent)
        else for(i in 0..3){
            val x=capsule.left+bp(15f+i*4f)
            val half=bp(if(!playing)2f else when(i){1->9f;2->6f;else->4f})
            canvas.drawRoundRect(x,cy-half,x+bp(2.5f),cy+half,bp(1f),bp(1f),p)
        }
        val start=capsule.left+bp(if(art!=null)43f else 38f)
        // The bars beside the title stand in for the ones that the cover replaces.
        val beside=dancing&&art!=null&&end-start>bp(90f)
        val room=end-start-if(beside)bp(27f) else 0f
        if(beside)rhythmBars(canvas,end-bp(24f),cy-bp(3f),bp(18f),4,bp(5f),bp(2.8f),accent)
        barLabel(canvas,title,start,cy+bp(if(artist.isNotBlank()) -5f else if(progress!=null)1f else 5f),14f,if(album!=null)AlbumColours.INK else barInk(),room)
        if(artist.isNotBlank())barLabel(canvas,artist,start,cy+bp(7f),10f,if(album!=null)AlbumColours.QUIET else barDetail(accent),room) // [BARU] Real artist subtitle.
        // [BARU] Progress appears only if the session supplies position and duration.
        if(progress!=null&&end-start>bp(12f)){
            val y=cy+bp(if(artist.isNotBlank()) 13f else 9f);val right=end-bp(5f)
            p.color=if(album!=null)AlbumColours.TRACK else barTrack(0xff394b60.toInt())
            canvas.drawRoundRect(start,y,right,y+bp(2f),bp(1f),bp(1f),p)
            p.color=accent
            canvas.drawRoundRect(start,y,start+(right-start)*progress,y+bp(2f),bp(1f),bp(1f),p)
        }
        p.color=accent
        if(live)hits.add(RectF(capsule.left,capsule.top,end,capsule.bottom) to "now_expand")
        if(!canToggle)return
        val x=capsule.right-bp(24f)
        canvas.drawCircle(x,cy,bp(17f),p)
        p.color=album?.onAccent?:WallpaperPalette.now?.card?:0xff102036.toInt()
        if(playing){
            for(i in -1..1 step 2)canvas.drawRoundRect(x+bp(i*4f-1.6f),cy-bp(6f),x+bp(i*4f+1.6f),cy+bp(6f),bp(1f),bp(1f),p)
        }else{
            playPath.rewind()
            playPath.moveTo(x-bp(4f),cy-bp(7f))
            playPath.lineTo(x+bp(7f),cy)
            playPath.lineTo(x-bp(4f),cy+bp(7f))
            playPath.close()
            canvas.drawPath(playPath,p)
        }
        if(live)hits.add(RectF(end,capsule.top,capsule.right,capsule.bottom) to "media_play")
    }

    // [BARU] Live activities, not guessed app state. No private notification text is displayed.
    private data class BarItem(val id:String,val title:String,val detail:String="",val color:Int=0xffb8d6fa.toInt(),val glyph:String="",val progress:Float=-1f)
    private var barIndex=0
    private var barArea=RectF()
    private var barCount=0
    private var barSwipe=false
    private var lastBarSystemAt=-1000L
    private var barAlarm:Long?=null
    private var barDnd:Int?=null
    fun beginBarGesture(x:Float,y:Float):Boolean{barSwipe=barCount>1&&barArea.contains(x,y);return barSwipe}
    fun finishWidgetSwipe(delta:Int){if(barSwipe)cycleBar(delta) else swipe(delta);barSwipe=false}
    fun cycleBar(delta:Int){barIndex+=delta}
    private fun barItems(media:Boolean,entries:List<LockNotificationService.Companion.Entry>):List<BarItem>{
        val prefs=DepthStore.prefs(c)
        val ms=StudioLocale.ms(c)
        fun t(m:String,e:String)=if(ms)m else e
        fun enabled(id:String)=prefs.getBoolean("now_activity_"+id,true)
        val now=System.currentTimeMillis()
        fun duration(end:Long):String{val sec=((end-now)/1000L).coerceAtLeast(0);return "%02d:%02d".format(java.util.Locale.ROOT,sec/60,sec%60)}
        val items=mutableListOf<BarItem>()
        fun add(id:String,title:String,detail:String="",color:Int=0xffb8d6fa.toInt(),glyph:String="",progress:Float=-1f){if(enabled(id)&&items.none{it.id==id})items.add(BarItem(id,title,detail,color,glyph,progress))}
        for(entry in entries.filter{it.ongoing&&!it.redacted}){
            if(NavigationNowPolicy.isNavigation(entry.packageName,entry.activityCategory,entry.title,entry.body)){
                val route=NavigationNowPolicy.guidance(entry.title,entry.body)
                add("navigation",route?.instruction?:t("Navigasi","Navigation"),route?.detail?.ifBlank{t("Navigasi aktif","Navigation active")}?:t("Sedang aktif","Active"),0xffa5d4ff.toInt(),route?.arrow.orEmpty())
                continue
            }
            when(entry.activityCategory){
                "call"->add("call",t("Panggilan","Call"),t("Sedang aktif","Active"),0xff8fe3ac.toInt())
                "stopwatch","timer"->add("external_timer",t("Pemasa","Timer"),t("Sedang aktif","Active"),0xffffc078.toInt())
                "recording"->add("recording",t("Rakaman","Recording"),t("Sedang aktif","Active"),0xffff9f9f.toInt())
                // [BARU] Only the app and its own progress; the notification's text stays out of the bar.
                else->if(entry.progress in 0f..1f)add("progress",entry.app,"${(entry.progress*100).roundToInt()}%",0xffa5d4ff.toInt(),progress=entry.progress)
            }
        }
        val focus=prefs.getLong("smart_focus_end",0L)
        val countdown=prefs.getLong("smart_countdown_end",0L)
        if(focus>now)add("focus",t("Fokus","Focus"),duration(focus),0xffffc078.toInt())
        if(countdown>now)add("countdown",t("Kira detik","Countdown"),duration(countdown),0xffffc078.toInt())
        val percent=barPercent()
        if(StudioV16.preferCharging(c)&&percent>=0)add("charging",t("Mengecas","Charging"),"$percent%",0xff8fe3ac.toInt())
        if(media)add("media",t("Muzik","Music"))
        if(percent>=0)add("charging",t("Mengecas","Charging"),"$percent%",0xff8fe3ac.toInt())
        val elapsed=SystemClock.elapsedRealtime()
        if(elapsed-lastBarSystemAt>=1000L){
            lastBarSystemAt=elapsed
            barAlarm=runCatching{c.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.triggerTime}.getOrNull()
            barDnd=runCatching{c.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter}.getOrNull()
        }
        val alarm=barAlarm
        PrayerTimes.near(c)?.let{add("prayer",it.first,it.second,0xffb9e6c9.toInt(),"☾")} // [BARU]
        if(alarm!=null&&alarm in now..(now+3600000L))add("alarm",t("Penggera","Alarm"),android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date(alarm)))
        val dnd=barDnd
        if(dnd!=null&&dnd in 2..4)add("dnd",t("Jangan ganggu","Do not disturb"),t("Aktif","Active"),0xffc7b4fb.toInt())
        if(items.isEmpty()&&prefs.getBoolean("now_bar_always",false))items.add(BarItem("idle","Now Bar",t("Tiada aktiviti","No active activities"),0xffaab5c4.toInt()))
        return NowBarActivities.sort(items,prefs.getString(NowBarActivities.ORDER,null)){it.id} // [BARU]
    }
    private fun drawStatus(canvas:Canvas,item:BarItem,live:Boolean){
        val tint=barTint(item.color)
        barSurface(canvas,0xef1b222b.toInt())
        p.color=tint
        if(item.glyph.isNotBlank()&&item.glyph!="•")barLabel(canvas,item.glyph,capsule.left+bp(19f),capsule.centerY()+bp(7f),23f,tint,bp(32f),true)
        else canvas.drawCircle(capsule.left+bp(18f),capsule.centerY(),bp(5f),p)
        val x=capsule.left+bp(if(item.id=="navigation")36f else 30f);val width=(capsule.right-x-bp(if(item.id in listOf("focus","countdown"))48f else 20f)).coerceAtLeast(bp(20f))
        barLabel(canvas,item.title,x,capsule.centerY()-bp(2f),12f,barInk(),width)
        barLabel(canvas,item.detail,x,capsule.centerY()+bp(13f),11f,barDetail(tint),width)
        if(item.progress in 0f..1f){ // [BARU]
            val left=capsule.left+bp(24f);val room=capsule.width()-bp(48f);val y=capsule.bottom-bp(7f)
            p.color=barTrack(0x33ffffff);canvas.drawRoundRect(left,y,left+room,y+bp(2.5f),bp(2f),bp(2f),p)
            p.color=tint;canvas.drawRoundRect(left,y,left+room*item.progress,y+bp(2.5f),bp(2f),bp(2f),p)
        }
        if(barCount>1&&item.id !in listOf("focus","countdown"))barLabel(canvas,"›",capsule.right-bp(13f),capsule.centerY()+bp(5f),17f,barInk(),bp(20f),true)
        if(live&&item.id in listOf("focus","countdown")){
            val action=RectF(capsule.right-bp(44f),capsule.top,capsule.right,capsule.bottom)
            p.color=barTrack(0x33ffffff);canvas.drawCircle(action.centerX(),action.centerY(),bp(15f),p)
            barLabel(canvas,if(item.id=="focus")"Ⅱ" else "■",action.centerX(),action.centerY()+bp(5f),14f,barInk(),action.width(),true)
            hits.add(action to if(item.id=="focus")"focus_start" else "countdown_stop")
        }
        if(live&&barCount>1)hits.add(RectF(capsule) to "now_cycle")
    }

    // [BARU] A preview never reads live metadata or registers touch actions.
    private var previewBatteryAt=-1500L // [BARU] Avoid a battery query on every frame.
    private var previewPercent=-1
    private var lastPrivateMedia=false // [BARU] Invalidate metadata cache only when privacy actually changes.
    internal fun barPercent():Int { // [BARU] Share cached charging state with chrome.
        val now=SystemClock.elapsedRealtime()
        if(NowBarPolicy.shouldRefresh(previewBatteryAt,now,1500L)){
            previewBatteryAt=now;previewPercent=SmartWidgets.chargingPercent(c)
        }
        return previewPercent
    }
    private fun mediaProgress(frame:SmartWidgets.MediaFrame):Float? {
        val state=frame.playbackState?:return null
        val duration=frame.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION)?:0L
        val pos=NowBarPolicy.position(state.position,state.state==PlaybackState.STATE_PLAYING,
            state.lastPositionUpdateTime,SystemClock.elapsedRealtime(),state.playbackSpeed,duration)
        return StudioV16Policy.progress(pos,duration)
    }
    // [BARU] Marked as a sample, so it can't be mistaken for something that is really happening.
    private fun sampleBar(canvas:Canvas,id:String){
        val ms=StudioLocale.ms(c)
        val sample=StudioLocale.t(c,"Sample")
        barCount=1
        when(id){
            "media"->drawPlayer(canvas,(if(ms)"Muzik" else "Music")+" · "+sample,true,true,false,.4f)
            "call"->drawStatus(canvas,BarItem(id,if(ms)"Panggilan" else "Call",sample,0xff8fe3ac.toInt()),false)
            "charging"->drawStatus(canvas,BarItem(id,if(ms)"Mengecas" else "Charging","64% · "+sample,0xff8fe3ac.toInt()),false)
            else->drawStatus(canvas,BarItem(id,if(ms)"Belok kanan" else "Turn right","200 m · "+sample,0xffa5d4ff.toInt(),"↱"),false)
        }
    }
    fun previewBar(canvas:Canvas,w:Float,h:Float,authY:Float,bg:Bitmap?=null){
        barBackdrop(bg,w,h)
        val prefs=DepthStore.prefs(c)
        if(!prefs.getBoolean("now_bar",true)||!capsuleBounds(w,h,authY))return
        if(PreviewScene.now.bar.isNotEmpty()){sampleBar(canvas,PreviewScene.now.bar);return} // [BARU]
        // [BARU] Permission alone is not a playing session. Match the live Now Bar
        // priority without exposing metadata or registering preview touch targets.
        val previewMedia=liveMedia()
        val items=barItems(previewMedia?.playbackState?.state==PlaybackState.STATE_PLAYING,emptyList())
        if(items.isEmpty())return
        barCount=items.size
        val chosen=items[Math.floorMod(barIndex,items.size)]
        if(chosen.id=="media"){
            rhythm.update(true,false,SystemClock.elapsedRealtime()) // A still pose in the editor.
            val actions=previewMedia?.playbackState?.actions?:0L
            drawPlayer(canvas,chosen.title,true,actions and (PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE)!=0L,false,previewMedia?.let{mediaProgress(it)},
                album=album(SmartWidgets.track(c,previewMedia).art)) // Only its colours, so the switch has a visible effect here too.
        }else drawStatus(canvas,chosen,false)

    }

    fun drawCharging(canvas:Canvas,w:Float,h:Float,authY:Float,percent:Int,progress:Float,bg:Bitmap?=null):Boolean {
        if(compactPlayer || statusBarVisible || !DepthStore.prefs(c).getBoolean("now_activity_charging",true) || percent !in 0..100 || !capsuleBounds(w,h,authY))return false
        barBackdrop(bg,w,h)
        barSurface(canvas,0xf0182c24.toInt())
        val cx=capsule.centerX()
        val cy=capsule.centerY()
        val ink=barTint(0xff9cf5bb.toInt())
        val status=if(percent==100){if(StudioLocale.ms(c))"Penuh" else "Full"}
            else if(StudioLocale.ms(c))"Mengecas" else "Charging"
        barLabel(canvas,"$status  $percent%",cx,cy+bp(1f),14f,if(barGlass)barInk() else ink,capsule.width()-bp(20f),true)
        val left=capsule.left+bp(22f)
        val width=capsule.width()-bp(44f)
        p.color=barTrack(0xff425b4c.toInt())
        canvas.drawRoundRect(left,cy+bp(9f),left+width,cy+bp(12f),bp(2f),bp(2f),p)
        p.color=ink
        canvas.drawRoundRect(left,cy+bp(9f),left+width*progress*percent/100f,cy+bp(12f),bp(2f),bp(2f),p)
        return true
    }
    // [BARU] Pause via this widget retains only that session for 30 seconds.
    // Old paused sessions never cause a widget to appear on their own.
    private var pausedToken:android.media.session.MediaSession.Token?=null
    private var pauseUntil=0L
    private var drawnMedia:SmartWidgets.MediaFrame?=null // [BARU] Keep the state shown to the user.
    private var lastMediaToken:android.media.session.MediaSession.Token?=null
    private var lastMediaState:Int?=null
    private var mediaHidden=emptySet<String>() // [BARU]
    private var mediaPreferred=""
    private var mediaQueryAt=-750L
    private var mediaQuery:SmartWidgets.MediaFrame?=null
    private fun invalidateMediaQuery(){mediaQueryAt=-750L;mediaQuery=null}
    private fun liveMedia():SmartWidgets.MediaFrame?{
        val now=SystemClock.elapsedRealtime()
        val prefs=DepthStore.prefs(c)
        if(!prefs.getBoolean("smart_music_allowed",false)){
            pausedToken=null;pauseUntil=0L;invalidateMediaQuery();return null
        }
        // [BARU] A 750 ms cache reduces Binder discovery from every animation frame
        // to at most twice per second while keeping playback changes responsive.
        if(pausedToken!=null&&now>=pauseUntil){
            pausedToken=null;pauseUntil=0L;invalidateMediaQuery()
        }
        // [BARU] Privacy and package preference changes invalidate even a fresh cache.
        val hidden=LockAppPrivacy.hidden(prefs)
        val preferred=prefs.getString("smart_media_package","").orEmpty()
        if(hidden!=mediaHidden||preferred!=mediaPreferred){
            mediaHidden=hidden.toSet();mediaPreferred=preferred
            pausedToken=null;pauseUntil=0L;invalidateMediaQuery()
        }
        if(!NowBarPolicy.shouldRefresh(mediaQueryAt,now,750L))return mediaQuery?.also{follow(it,now)}
        mediaQueryAt=now
        val m=SmartWidgets.media(c){frame->
            val state=frame.reported?.state?:PlaybackState.STATE_NONE
            frame.sessionToken==pausedToken&&state==PlaybackState.STATE_PAUSED||echo.holds(frame.sessionToken,now)||
                mediaVisible&&frame.sessionToken==lastMediaToken&&PlaybackEcho.inTransit(state)
        }
        if(m==null||m.sessionToken!=pausedToken){pausedToken=null;pauseUntil=0L}
        mediaQuery=m
        watch(m?.controller)
        return m?.also{follow(it,now)}
    }
    private val echo=PlaybackEcho<android.media.session.MediaSession.Token>()
    private fun follow(m:SmartWidgets.MediaFrame,now:Long){m.reported?.let{m.show(echo.shown(m.sessionToken,it.state,now))}}
    /** Called when the music app changes something, so the screen need not wait for its next regular frame. */
    var onMediaChange:(()->Unit)?=null
    private var watched:MediaController?=null
    private val watcher=object:MediaController.Callback(){
        override fun onPlaybackStateChanged(state:PlaybackState?){
            watched?.let{echo.reported(it.sessionToken,state?.state)}
            val old=mediaQuery?.reported
            mediaChanged(old==null||old.state!=state?.state||old.actions!=state.actions)
        }
        override fun onMetadataChanged(metadata:android.media.MediaMetadata?)=mediaChanged(true)
        override fun onSessionDestroyed(){echo.clear();watch(null);mediaChanged(true)}
    }
    private fun mediaChanged(redraw:Boolean){invalidateMediaQuery();lastInfoAt=0L;if(redraw)onMediaChange?.invoke()}
    private fun watch(controller:MediaController?){
        if(controller?.sessionToken==watched?.sessionToken)return
        watched?.let{old->runCatching{old.unregisterCallback(watcher)}}
        watched=controller
        controller?.let{new->runCatching{new.registerCallback(watcher,android.os.Handler(android.os.Looper.getMainLooper()))}}
    }
    private val swipeRect=RectF()
    private val seekRect=RectF()
    fun swipeArea(x:Float,y:Float)=swipeRect.contains(x,y)
    fun swipe(delta:Int){page+=delta;lastInfoAt=0L;compactCache.clear()}
    private var lastInfoAt=0L
    private var lastId=""
    private var lastUnlocked=false
    private var lastMediaAllowed=false
    private var cached:SmartWidgets.Info?=null
    // [BARU] Per-widget cache for the compact row, reset immediately on privacy changes.
    private val compactCache=mutableMapOf<String,Pair<Long,SmartWidgets.Info>>()
    private fun dp(v:Float)=v*c.resources.displayMetrics.density
    // [BARU] Bounded cached wallpaper palette; never read a full bitmap on every frame.
    private var colorSource:Bitmap?=null
    private var colorGeneration=-1 // [BARU] Filtered/edited in-place images can change.
    private var wallpaperHue=0xffb6d6ff.toInt()
    private var wallpaperLight=false
    private fun sampleWidgetColor(bg:Bitmap?){
        val generation=if(bg==null||bg.isRecycled)-1 else bg.generationId
        if(bg===colorSource&&generation==colorGeneration)return
        colorSource=bg;colorGeneration=generation;wallpaperHue=0xffb6d6ff.toInt();wallpaperLight=false
        if(bg==null||bg.isRecycled)return
        runCatching{
            val small=Bitmap.createScaledBitmap(bg,8,8,true)
            val cpu=if(small.config==Bitmap.Config.HARDWARE)small.copy(Bitmap.Config.ARGB_8888,false) else small
            if(cpu!=null){
                val pixels=IntArray(64);cpu.getPixels(pixels,0,8,0,0,8,8)
                var red=0;var green=0;var blue=0;var lum=0f
                for(pixel in pixels){red+=Color.red(pixel);green+=Color.green(pixel);blue+=Color.blue(pixel);lum+=(Color.red(pixel)*.2126f+Color.green(pixel)*.7152f+Color.blue(pixel)*.0722f)/255f}
                wallpaperLight=lum/64f>.53f
                val hsv=FloatArray(3);Color.RGBToHSV(red/64,green/64,blue/64,hsv)
                hsv[1]=hsv[1].coerceIn(.25f,.75f);hsv[2]=.92f
                wallpaperHue=Color.HSVToColor(hsv)
                if(cpu!==small&&cpu!==bg)cpu.recycle()
            }
            if(small!==bg)small.recycle()
        }
    }
    // [BARU] Mean brightness of the centre-cropped wallpaper behind [area], from a small cached copy.
    private var brightnessSource:Bitmap?=null
    private var brightnessGeneration=-1
    private val brightnessGrid=FloatArray(32*64)
    /** Light under the whole tile, so dark words never start on a dark part of the picture. */
    private fun lightUnder(bg:Bitmap?,r:RectF,w:Float,h:Float):Boolean {
        val third=r.width()/3f
        return brightness(bg,r,w,h)>.62f&&(0..2).all{brightness(bg,RectF(r.left+it*third,r.top,r.left+(it+1)*third,r.bottom),w,h)>.5f}
    }
    private fun brightness(bg:Bitmap?,area:RectF,w:Float,h:Float):Float {
        if(bg==null||bg.isRecycled||w<=0f||h<=0f)return 0f
        if(bg!==brightnessSource||bg.generationId!=brightnessGeneration){
            brightnessSource=bg;brightnessGeneration=bg.generationId;brightnessGrid.fill(0f)
            runCatching{
                val small=Bitmap.createScaledBitmap(bg,32,64,true)
                val cpu=if(small.config==Bitmap.Config.HARDWARE)small.copy(Bitmap.Config.ARGB_8888,false) else small
                if(cpu!=null){
                    val pixels=IntArray(32*64);cpu.getPixels(pixels,0,32,0,0,32,64)
                    for(i in pixels.indices)brightnessGrid[i]=(Color.red(pixels[i])*.2126f+Color.green(pixels[i])*.7152f+Color.blue(pixels[i])*.0722f)/255f
                    if(cpu!==small&&cpu!==bg)cpu.recycle()
                }
                if(small!==bg)small.recycle()
            }
        }
        val frame=RectF().also{WallpaperFrame.place(it,bg,WallpaperFrame.of(bg),w,h)}
        fun column(x:Float)=((x-frame.left)/frame.width()*32f).toInt().coerceIn(0,31)
        fun row(y:Float)=((y-frame.top)/frame.height()*64f).toInt().coerceIn(0,63)
        var sum=0f;var count=0
        for(y in row(area.top)..row(area.bottom))for(x in column(area.left)..column(area.right)){sum+=brightnessGrid[y*32+x];count++}
        return if(count==0)0f else sum/count
    }
    private fun colorMode()=DepthStore.prefs(c).getString("widget_color_mode","auto")
    private fun selectedColor(bg:Bitmap?,fallback:Int):Int=WallpaperPalette.now?.accent?:when(colorMode()){
        "manual"->runCatching{Color.parseColor("#"+DepthStore.prefs(c).getString("widget_manual_color","FFFFFF"))}.getOrDefault(Color.WHITE)
        "classic"->fallback
        else->{sampleWidgetColor(bg);wallpaperHue}
    }
    private fun widgetLight(bg:Bitmap?):Boolean{
        WallpaperPalette.now?.let{return it.light}
        // Glass tiles share the theme of the glass cards; text without a tile follows the picture.
        if(LiquidCardGlass.on(c)&&!DepthStore.prefs(c).getBoolean("widgets_transparent",false))return NotificationLooks.shared(c)
        if(colorMode()=="auto"&&bg!=null){sampleWidgetColor(bg);return wallpaperLight}
        return NotificationLooks.shared(c)
    }
    private fun widgetInk(bg:Bitmap?,light:Boolean):Int{
        WallpaperPalette.now?.let{return it.ink}
        val base=if(light)0xff17181c.toInt() else Color.WHITE
        if(colorMode()=="classic")return base
        val chosen=selectedColor(bg,base)
        // Blend towards a legible neutral; accents keep their full selected hue.
        return Color.rgb((Color.red(base)*.70f+Color.red(chosen)*.30f).toInt(),
            (Color.green(base)*.70f+Color.green(chosen)*.30f).toInt(),
            (Color.blue(base)*.70f+Color.blue(chosen)*.30f).toInt())
    }
    // Colours of the cover, read from a small copy once per picture; null while the switch is off.
    private var albumSource:Bitmap?=null
    private var albumRead:AlbumColours?=null
    private fun album(art:Bitmap?):AlbumColours?{
        if(art==null||art.isRecycled||!DepthStore.prefs(c).getBoolean("media_album_tint",true))return null
        if(art===albumSource)return albumRead
        albumSource=art
        albumRead=runCatching{
            val size=AlbumColours.SIZE
            val small=Bitmap.createScaledBitmap(art,size,size,true)
            val cpu=if(small.config==Bitmap.Config.HARDWARE)small.copy(Bitmap.Config.ARGB_8888,false) else small
            val pixels=IntArray(size*size)
            try{cpu.getPixels(pixels,0,size,0,0,size,size)}finally{if(cpu!==small)cpu.recycle();if(small!==art)small.recycle()}
            AlbumColours.of(pixels)
        }.getOrNull()
        return albumRead
    }
    // Dancing bars. The host decides if motion is allowed now and schedules the next frame.
    var rhythmMotion:(()->Boolean)?=null
    var onRhythmFrame:(()->Unit)?=null
    private val rhythm=MusicRhythm()
    private fun rhythmOn()=!SafeMode.reduced&&DepthStore.prefs(c).getBoolean(MusicRhythm.KEY,true)
    private fun rhythmFrame(){if(rhythm.moving)onRhythmFrame?.invoke()}
    /** A few crisp bars around [cy]. */
    private fun rhythmBars(canvas:Canvas,left:Float,cy:Float,height:Float,count:Int,pitch:Float,width:Float,color:Int){
        p.reset();p.isAntiAlias=true;p.color=color
        for(i in 0 until count){
            val half=max(height*rhythm.level(i,count),width)/2f;val x=left+i*pitch
            canvas.drawRoundRect(x,cy-half,x+width,cy+half,width/2f,width/2f,p)
        }
        rhythmFrame()
    }
    private val wavePath=Path()
    private val crestPath=Path()
    /** Glowing waves that travel along the bottom of a surface, behind its text. */
    private fun rhythmWave(canvas:Canvas,area:RectF,radius:Float,height:Float,accent:Int,album:AlbumColours?){
        val rim=dp(1.2f);val inner=RectF(area).apply{inset(rim,rim)}
        val corner=(min(radius,min(area.width(),area.height())/2f)-rim).coerceAtLeast(0f)
        val saved=canvas.save()
        canvas.clipPath(Path().apply{addRoundRect(inner,corner,corner,Path.Direction.CW)})
        waves(canvas,inner,height,accent,album?.glow?:accent,if(album!=null)1f else .45f)
        canvas.restoreToCount(saved)
    }
    private fun waves(canvas:Canvas,area:RectF,height:Float,crest:Int,body:Int,strength:Float){
        val cycles=(area.width()/dp(150f)).coerceIn(1.2f,4f)
        val points=(area.width()/dp(5f)).toInt().coerceIn(24,120)
        fun tone(color:Int,alpha:Float)=color and 0xffffff or ((alpha.coerceIn(0f,1f)*255f).toInt() shl 24)
        for(layer in 0 until MusicRhythm.WAVES){
            wavePath.rewind();crestPath.rewind()
            wavePath.moveTo(area.left,area.bottom)
            var top=area.bottom
            for(i in 0..points){
                val u=i/points.toFloat();val x=area.left+u*area.width()
                val y=area.bottom-height*rhythm.wave(layer,u*cycles)
                top=min(top,y)
                wavePath.lineTo(x,y)
                if(i==0)crestPath.moveTo(x,y) else crestPath.lineTo(x,y)
            }
            wavePath.lineTo(area.right,area.bottom);wavePath.close()
            p.reset();p.isAntiAlias=true;p.isDither=true
            p.color=Color.BLACK
            p.shader=LinearGradient(0f,top,0f,area.bottom,tone(body,.62f*strength),tone(body,.30f*strength),Shader.TileMode.CLAMP)
            canvas.drawPath(wavePath,p)
            // Wide faint strokes under a thin bright one make the crest glow without a blur.
            p.shader=null;p.style=Paint.Style.STROKE;p.strokeJoin=Paint.Join.ROUND
            val light=strength*(.45f+.55f*rhythm.energy)*(1f-layer*.2f)
            for((width,alpha) in crestGlow){
                p.strokeWidth=dp(width);p.color=tone(crest,alpha*light)
                canvas.drawPath(crestPath,p)
            }
        }
        p.reset();p.isAntiAlias=true
        rhythmFrame()
    }
    private val crestGlow=listOf(9f to .07f,6f to .10f,3.5f to .16f,1.3f to .75f)
    /** Colours a finished surface and leaves its bright rim free. */
    private fun albumFill(canvas:Canvas,area:RectF,radius:Float,colours:AlbumColours){
        val rim=dp(1.2f)
        val inner=RectF(area).apply{inset(rim,rim)}
        val corner=(min(radius,min(area.width(),area.height())/2f)-rim).coerceAtLeast(0f)
        p.reset();p.isAntiAlias=true
        p.color=colours.fill and 0xffffff or ((AlbumColours.FILL_ALPHA*255f).toInt() shl 24)
        canvas.drawRoundRect(inner,corner,corner,p)
    }
    fun stop(){expandedPlayer=false;steps.stop();compass.stop();clear();cached=null;compactCache.clear();lastId="";lastInfoAt=0L;mediaVisible=false;pausedToken=null;pauseUntil=0L;lastMediaToken=null;lastMediaState=null;echo.clear();watch(null);invalidateMediaQuery();colorSource=null;colorGeneration=-1;brightnessSource=null;barPicture=null;albumSource=null;albumRead=null} // [BARU] Drop wallpaper and album references on detach.
    fun clear(){compactPlayer=false;statusBarVisible=false;barCount=0;barArea.setEmpty();hits.clear();swipeRect.setEmpty();seekRect.setEmpty();drawnMedia=null}
    fun hit(x:Float,y:Float)=hits.firstOrNull{it.first.contains(x,y)}?.second
    fun action(x:Float,y:Float){
        val key=hit(x,y)?:return
        when(key){
            "now_cycle"->cycleBar(1) // [BARU]
            "now_expand"->{expandedPlayer=!expandedPlayer;page=0}
            "widget_next"->swipe(1)
            "widget_prev"->swipe(-1)
            // [BARU] Bind controls to the displayed session rather than an unrelated player.
            "media_prev","media_next"->drawnMedia?.let{m->
                val now=SystemClock.elapsedRealtime()
                if(SmartWidgets.mediaAction(c,key.removePrefix("media_"),m.sessionToken)){
                    m.playbackState?.let{echo.skip(m.sessionToken,it.state,now)}
                    if(pausedToken!=null)pauseUntil=now+StudioV16.pauseRetention(c)
                }
            }
            "media_play"->drawnMedia?.let{m->
                val playing=m.playbackState?.state==PlaybackState.STATE_PLAYING
                if(SmartWidgets.mediaAction(c,"play",m.sessionToken,m.playbackState?.state)){
                    val now=SystemClock.elapsedRealtime()
                    echo.toggle(m.sessionToken,if(playing)PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING,now)
                    // [BARU] User-selected retention. It also covers a player that does not start after Play.
                    if(StudioV16.pauseRetention(c)>0L){pausedToken=m.sessionToken;pauseUntil=now+StudioV16.pauseRetention(c)}
                    else{pausedToken=null;pauseUntil=0L}
                }
            }
            "media_seek"->drawnMedia?.let{m->
                SmartWidgets.seek(c,((x-seekRect.left)/seekRect.width().coerceAtLeast(1f)).coerceIn(0f,1f),m.sessionToken)
            }
            "focus_start"->SmartWidgets.focusAction(c,"start")
            "focus_reset"->SmartWidgets.focusAction(c,"reset")
            // [BARU] Countdown works without first configuring a duration.
            "countdown_start"->SmartWidgets.startCountdown(c)
            "countdown_stop"->DepthStore.prefs(c).edit().putLong("smart_countdown_end",0L).apply() // [BARU]
        }
        if(key.startsWith("media_"))invalidateMediaQuery() // [BARU] Reflect transport changes on the next frame.
        lastInfoAt=0L;compactCache.clear()
    }
    private fun label(canvas:Canvas,s:String,x:Float,y:Float,size:Float,color:Int,maxWidth:Float,center:Boolean=false){
        text.reset();text.isAntiAlias=true;text.textSize=dp(size);text.color=color;text.typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        text.textAlign=if(center)Paint.Align.CENTER else Paint.Align.LEFT
        canvas.drawText(TextUtils.ellipsize(s,text,maxWidth.coerceAtLeast(0f),TextUtils.TruncateAt.END).toString(),x,y,text)
    }
    /** Previous, play or pause, and next as plain solid shapes; [half] is half their height. */
    private fun transport(canvas:Canvas,key:String,playing:Boolean,cx:Float,cy:Float,half:Float,color:Int){
        p.reset();p.isAntiAlias=true;p.color=color
        val round=half*.16f
        if(key=="media_play"&&playing){
            for(side in -1..1 step 2)canvas.drawRoundRect(cx+side*half*.48f-half*.24f,cy-half,cx+side*half*.48f+half*.24f,cy+half,round,round,p)
            return
        }
        val saved=canvas.save()
        if(key=="media_prev")canvas.scale(-1f,1f,cx,cy)
        val shift=if(key=="media_play")half*.15f else -half*.2f
        playPath.rewind()
        playPath.moveTo(cx+shift-half*.8f,cy-half);playPath.lineTo(cx+shift+half*.85f,cy);playPath.lineTo(cx+shift-half*.8f,cy+half);playPath.close()
        canvas.drawPath(playPath,p)
        if(key!="media_play")canvas.drawRoundRect(cx+half*.72f,cy-half,cx+half*1.02f,cy+half,round,round,p)
        canvas.restoreToCount(saved)
    }
    private fun pictureIn(canvas:Canvas,image:Bitmap,area:RectF,radius:Float){
        val scale=max(area.width()/image.width,area.height()/image.height)
        val iw=image.width*scale;val ih=image.height*scale
        p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
        canvas.save();canvas.clipPath(Path().apply{addRoundRect(area,radius,radius,Path.Direction.CW)})
        canvas.drawBitmap(image,null,RectF(area.centerX()-iw/2,area.centerY()-ih/2,area.centerX()+iw/2,area.centerY()+ih/2),p)
        canvas.restore()
    }
    /** The album picture, or a note on a faint tile when the app gives none. */
    private fun cover(canvas:Canvas,area:RectF,radius:Float,image:Bitmap?,ink:Int){
        p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
        if(image==null||image.isRecycled){
            p.color=ink and 0xffffff or 0x33000000
            canvas.drawRoundRect(area,radius,radius,p)
            label(canvas,"♪",area.centerX(),area.centerY()+area.height()*.14f,area.height()/dp(1f)*.44f,ink,area.width(),true)
            return
        }
        val scale=max(area.width()/image.width,area.height()/image.height)
        val iw=image.width*scale;val ih=image.height*scale
        val saved=canvas.save()
        canvas.clipPath(Path().apply{addRoundRect(area,radius,radius,Path.Direction.CW)})
        canvas.drawBitmap(image,null,RectF(area.centerX()-iw/2,area.centerY()-ih/2,area.centerX()+iw/2,area.centerY()+ih/2),p)
        canvas.restoreToCount(saved)
    }
    /** Previous, play or pause, and next. Skips that the app does not offer are faint, but still tried on a tap. */
    private fun mediaButtons(canvas:Canvas,m:SmartWidgets.MediaFrame?,sample:Boolean,interactive:Boolean,ink:Int,half:Float,place:(Int)->RectF){
        val state=m?.playbackState
        if(state==null&&!sample)return
        val playing=state?.state==PlaybackState.STATE_PLAYING
        for((i,key) in listOf("media_prev","media_play","media_next").withIndex()){
            val offered=sample||when(key){"media_prev"->m?.canPrevious==true;"media_next"->m?.canNext==true
                else->(state?.actions?:0L) and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)!=0L}
            if(!offered&&key=="media_play")continue
            val box=place(i)
            transport(canvas,key,playing,box.centerX(),box.centerY(),half*(if(i==1)1.25f else 1f),if(offered)ink else ink and 0xffffff or 0x66000000)
            if(interactive)hits.add(box to key)
        }
    }
    /** Soft shadow around [area] only, so nothing behind translucent glass gets darker. */
    private fun raise(canvas:Canvas,area:RectF,radius:Float,blurDp:Float,downDp:Float,color:Int){
        val saved=canvas.save()
        canvas.clipOutPath(Path().apply{addRoundRect(area,radius,radius,Path.Direction.CW)})
        p.reset();p.isAntiAlias=true;p.color=Color.BLACK
        p.setShadowLayer(dp(blurDp),0f,dp(downDp),color)
        canvas.drawRoundRect(area,radius,radius,p)
        p.clearShadowLayer()
        canvas.restoreToCount(saved)
    }
    /** The upright player: a large cover, the song, its progress and three buttons above the waves. */
    private fun uprightCard(canvas:Canvas,r:RectF,info:SmartWidgets.Info,ink:Int,muted:Int,accent:Int,dancing:Boolean,
                            m:SmartWidgets.MediaFrame?,sample:Boolean,interactive:Boolean){
        val inset=dp(9f);val controls=dp(41f)
        val timed=info.progress>=0f
        val picture=RectF(r.left+inset,r.top+inset,r.right-inset,r.bottom-controls-dp(if(timed)42f else 36f))
        val corner=dp(if(LockLayout.current(c)==LockLayout.ORBIT)PLAYER_RADIUS else 28f)-inset
        raise(canvas,picture,corner,9f,4f,0xa0000000.toInt())
        cover(canvas,picture,corner,info.art,ink)
        // Light on the upper edge, as on a raised picture.
        p.reset();p.isAntiAlias=true;p.style=Paint.Style.STROKE;p.strokeWidth=dp(1f)
        p.shader=LinearGradient(0f,picture.top,0f,picture.centerY(),0x80ffffff.toInt(),0x00ffffff,Shader.TileMode.CLAMP)
        val edge=dp(.5f)
        canvas.drawRoundRect(RectF(picture).apply{inset(edge,edge)},corner-edge,corner-edge,p)
        p.reset()
        val x=picture.left+dp(3f);val right=picture.right-dp(3f)
        val bars=if(dancing)dp(24f) else 0f
        val base=picture.bottom+dp(18f)
        label(canvas,info.value,x,base,14.5f,ink,right-x-bars)
        label(canvas,info.detail.substringBefore(" · "),x,base+dp(14f),11f,muted,right-x-bars)
        if(dancing)rhythmBars(canvas,right-dp(17f),base+dp(1f),dp(18f),4,dp(4.8f),dp(2.6f),accent)
        if(timed){
            val bar=RectF(x,base+dp(20.5f),right,base+dp(23f))
            p.reset();p.isAntiAlias=true;p.color=0x44ffffff;canvas.drawRoundRect(bar,dp(2f),dp(2f),p)
            p.color=accent;canvas.drawRoundRect(RectF(bar.left,bar.top,bar.left+bar.width()*info.progress,bar.bottom),dp(2f),dp(2f),p)
            if(interactive&&(m?.playbackState?.actions?:0L) and PlaybackState.ACTION_SEEK_TO!=0L){
                seekRect.set(bar.left,bar.top-dp(9f),bar.right,bar.bottom+dp(3f));hits.add(RectF(seekRect) to "media_seek")
            }
        }
        val cell=(r.width()-inset*2f)/3f
        mediaButtons(canvas,m,sample,interactive,ink,dp(7.5f)){i->
            RectF(r.left+inset+i*cell,r.bottom-controls,r.left+inset+(i+1)*cell,r.bottom)}
    }
    /** Phone and connected devices under the user's own names, as rings or as a list. */
    private fun namedBattery(canvas:Canvas,r:RectF,ink:Int,muted:Int,dark:Boolean,
                             write:(String,Float,Float,Float,Int,Float,Boolean)->Unit){
        val items=NamedBattery.items(c)
        fun level(percent:Int)=when{percent<=15->if(dark)0xffb3261e.toInt() else 0xfff57373.toInt();percent<=30->if(dark)0xff9a5b00.toInt() else 0xffffbe65.toInt();else->if(dark)0xff16804c.toInt() else 0xff63dba1.toInt()}
        val track=if(dark)0x4d15171b else 0x557f8796
        fun value(item:NamedBattery.Item)=if(item.percent>=0)"${item.percent}%" else "—"
        fun bolt(cx:Float,cy:Float,size:Float,color:Int){
            p.reset();p.isAntiAlias=true;p.color=color
            canvas.drawPath(Path().apply{
                moveTo(cx+size*.16f,cy-size*.5f);lineTo(cx-size*.34f,cy+size*.08f);lineTo(cx-size*.03f,cy+size*.08f)
                lineTo(cx-size*.16f,cy+size*.5f);lineTo(cx+size*.34f,cy-size*.1f);lineTo(cx+size*.03f,cy-size*.1f);close()
            },p)
        }
        // The device's own kind before its name, centred on cx and cy.
        fun mark(kind:BatteryKind,cx:Float,cy:Float,height:Float){
            fun u(v:Float)=v*height
            p.reset();p.isAntiAlias=true;p.style=Paint.Style.STROKE;p.strokeCap=Paint.Cap.ROUND;p.strokeJoin=Paint.Join.ROUND
            p.strokeWidth=u(.11f);p.color=ink
            p.setShadowLayer(dp(2f),0f,dp(.4f),if(dark)0xb3ffffff.toInt() else 0x99000000.toInt())
            fun box(l:Float,t:Float,r:Float,b:Float,round:Float)=canvas.drawRoundRect(cx+u(l),cy+u(t),cx+u(r),cy+u(b),u(round),u(round),p)
            fun line(x:Float,y:Float,x2:Float,y2:Float)=canvas.drawLine(cx+u(x),cy+u(y),cx+u(x2),cy+u(y2),p)
            fun dot(x:Float,y:Float,r:Float){p.style=Paint.Style.FILL;canvas.drawCircle(cx+u(x),cy+u(y),u(r),p);p.style=Paint.Style.STROKE}
            fun solid(l:Float,t:Float,r:Float,b:Float,round:Float){p.style=Paint.Style.FILL;box(l,t,r,b,round);p.style=Paint.Style.STROKE}
            when(kind){
                BatteryKind.PHONE->{box(-.3f,-.5f,.3f,.5f,.15f);line(-.07f,.31f,.07f,.31f)}
                BatteryKind.BUDS->{
                    p.strokeWidth=u(.15f);for(x in listOf(-.35f,.35f))line(x,-.2f,x,.38f)
                    p.clearShadowLayer();for(x in listOf(-.25f,.25f))dot(x,-.24f,.2f)
                }
                BatteryKind.HEADPHONES->{
                    canvas.drawArc(RectF(cx-u(.38f),cy-u(.44f),cx+u(.38f),cy+u(.32f)),180f,180f,false,p)
                    solid(-.48f,-.06f,-.22f,.42f,.11f);solid(.22f,-.06f,.48f,.42f,.11f)
                }
                BatteryKind.WATCH->{
                    box(-.31f,-.29f,.31f,.29f,.15f);line(-.16f,-.48f,.16f,-.48f);line(-.16f,.48f,.16f,.48f)
                    line(0f,-.12f,0f,.02f);line(0f,.02f,.1f,.07f)
                }
                BatteryKind.SPEAKER->{box(-.3f,-.5f,.3f,.5f,.13f);canvas.drawCircle(cx,cy+u(.14f),u(.14f),p);dot(0f,-.26f,.07f)}
                BatteryKind.CAR->{
                    canvas.drawPath(Path().apply{moveTo(cx-u(.34f),cy-u(.06f));lineTo(cx-u(.22f),cy-u(.36f));lineTo(cx+u(.22f),cy-u(.36f));lineTo(cx+u(.34f),cy-u(.06f))},p)
                    box(-.45f,-.06f,.45f,.28f,.1f);line(-.3f,.38f,-.3f,.42f);line(.3f,.38f,.3f,.42f)
                }
                BatteryKind.KEYBOARD->{box(-.48f,-.3f,.48f,.3f,.1f);for(x in listOf(-.24f,0f,.24f))dot(x,-.08f,.06f);line(-.18f,.12f,.18f,.12f)}
                BatteryKind.MOUSE->{box(-.28f,-.46f,.28f,.46f,.28f);line(0f,-.24f,0f,-.1f)}
                BatteryKind.GAMEPAD->{box(-.48f,-.28f,.48f,.28f,.26f);line(-.31f,0f,-.11f,0f);line(-.21f,-.1f,-.21f,.1f);dot(.17f,.07f,.06f);dot(.29f,-.07f,.06f)}
                BatteryKind.COMPUTER->{box(-.36f,-.34f,.36f,.18f,.08f);line(-.46f,.36f,.46f,.36f)}
                BatteryKind.BLUETOOTH->canvas.drawPath(Path().apply{
                    moveTo(cx-u(.25f),cy-u(.25f));lineTo(cx+u(.25f),cy+u(.25f));lineTo(cx,cy+u(.5f));lineTo(cx,cy-u(.5f))
                    lineTo(cx+u(.25f),cy-u(.25f));lineTo(cx-u(.25f),cy+u(.25f))
                },p)
            }
            p.clearShadowLayer()
        }
        if(NamedBattery.list(c)){
            val pad=dp(14f);val left=r.left+pad;val right=r.right-pad
            val percentWidth=dp(34f)
            // One device has room for its bar below; several share the height, one line each.
            if(items.size==1){
                val item=items[0];val size=min(14f,r.height()/dp(1f)*.25f)
                val shift=if(item.charging)dp(size)*.95f else 0f
                val tall=dp(size)*1.15f;val indent=tall*.6f+dp(size)*.45f
                mark(item.kind,left+tall*.36f,r.top+r.height()*.42f-dp(size)*.35f,tall)
                write(item.name,left+indent,r.top+r.height()*.42f,size,ink,right-left-percentWidth-dp(6f)-shift-indent,false)
                write(value(item),right-percentWidth/2f,r.top+r.height()*.42f,size,ink,percentWidth,true)
                if(item.charging)bolt(right-percentWidth-shift*.55f,r.top+r.height()*.42f-dp(size)*.35f,dp(size)*.85f,level(100))
                bar(canvas,left,right,r.top+r.height()*.68f,min(dp(6f),r.height()*.11f),item.percent,level(item.percent),track)
                return
            }
            val inset=r.height()*.08f;val line=(r.height()-inset*2)/items.size
            val size=min(12f,line/dp(1f)*.62f)
            val nameWidth=(right-left)*.5f
            for((i,item) in items.withIndex()){
                val cy=r.top+inset+line*(i+.5f);val base=cy+dp(size)*.36f
                val tall=dp(size)*1.1f;val indent=tall+dp(size)*.4f
                mark(item.kind,left+tall*.5f,cy,tall)
                write(item.name,left+indent,base,size,ink,nameWidth-dp(6f)-indent,false)
                write(value(item),right-percentWidth/2f+dp(3f),base,size,ink,percentWidth,true)
                val end=right-percentWidth-(if(items.any{it.charging})dp(10f) else dp(2f))
                bar(canvas,left+nameWidth,end,cy,min(dp(5f),line*.3f),item.percent,level(item.percent),track)
                if(item.charging)bolt(end+dp(6f),cy,dp(size)*.8f,level(100))
            }
            return
        }
        val cell=r.width()/items.size
        for((i,item) in items.withIndex()){
            val cx=r.left+cell*(i+.5f);val cy=r.top+r.height()*.40f
            val rad=min(cell*.32f,r.height()*.31f).coerceAtLeast(1f)
            p.reset();p.isAntiAlias=true;p.style=Paint.Style.STROKE;p.strokeCap=Paint.Cap.ROUND;p.strokeWidth=min(dp(3f),rad*.2f);p.color=track
            canvas.drawCircle(cx,cy,rad,p)
            if(item.percent>0){
                p.color=level(item.percent)
                canvas.drawArc(RectF(cx-rad,cy-rad,cx+rad,cy+rad),-90f,3.6f*item.percent,false,p)
            }
            val size=min(12f,rad/dp(1f)*.68f)
            write(value(item),cx,cy+dp(size)*.36f,size,ink,rad*1.7f,true)
            if(item.charging)bolt(cx,cy+rad*.68f,rad*.42f,level(100))
            write(item.name,cx,r.top+r.height()*.93f,min(10f,r.height()/dp(1f)*.2f),muted,cell-dp(6f),true)
        }
    }
    private fun bar(canvas:Canvas,left:Float,right:Float,cy:Float,height:Float,percent:Int,color:Int,track:Int){
        if(right<=left)return
        val box=RectF(left,cy-height/2f,right,cy+height/2f)
        p.reset();p.isAntiAlias=true;p.color=track;canvas.drawRoundRect(box,height/2f,height/2f,p)
        if(percent<=0)return
        box.right=left+max(height,(right-left)*percent.coerceAtMost(100)/100f)
        p.color=color;canvas.drawRoundRect(box,height/2f,height/2f,p)
    }
    // [BARU] Small iOS-inspired cards with real values and differentiated symbols.
    private fun compactRow(canvas:Canvas,w:Float,h:Float,top:Float,limit:Float,bg:Bitmap?,ids:List<String>,
                           sample:Boolean,interactive:Boolean,paged:Boolean,materialOverride:String?,shapeOverride:String?):Float {
        if(ids.isEmpty()||limit-top<dp(48f))return 0f
        val prefs=DepthStore.prefs(c)
        val light=widgetLight(bg)
        val baseInk=widgetInk(bg,light)
        val baseMuted=if(light)0xff475260.toInt() else 0xffc3ccd8.toInt()
        val now=SystemClock.elapsedRealtime()
        val unlocked=LockNotificationService.unlocked(c)
        val allowed=prefs.getBoolean("smart_music_allowed",false)
        if(lastUnlocked!=unlocked||lastMediaAllowed!=allowed){compactCache.clear();cached=null;lastId="";lastUnlocked=unlocked;lastMediaAllowed=allowed}
        val orbit=LockLayout.current(c)==LockLayout.ORBIT // [BARU]
        val height=min(dp(60f),limit-top)
        val gap=dp(if(orbit)10f else 8f)
        val available=w-dp(if(orbit)40f else 32f)-gap*(ids.size-1)
        // [BARU] Compact iOS-style row: circular battery/weather, wider calendar/date.
        val weights=ids.map{if(it==NamedBatteryPolicy.ID)(if(NamedBattery.wide(c))2.4f else 1f) else if((shapeOverride?:SmartWidgets.shape(c,it)) in listOf("Capsule","Wide","Medium","Feature"))1.8f else 1f} // [BARU]
        val unit=min(dp(if(ids.size==1)90f else 68f),available/weights.sum())
        if(unit<dp(36f))return 0f
        val total=unit*weights.sum()+gap*(ids.size-1)
        val left=(w-total)/2f
        var slotLeft=left
        for((index,id) in ids.withIndex()){
            val cell=unit*weights[index]
            val old=compactCache[id]
            val missing=if(sample)null else SmartWidgets.readiness(c,id)
            val masked=StudioV16.maskWidget(c,id)
            val info=if(masked||id=="calendar"&&!sample)SmartWidgets.info(c,id) else if(sample&&id!="photo")StudioExampleData.info(c,id) else if(missing!=null&&id!="photo")SmartWidgets.Info(SmartWidgets.kinds.firstOrNull{it.id==id}?.title?:id,"—",missing) else if(old!=null&&now-old.first<1000L)old.second else SmartWidgets.info(c,id).also{compactCache[id]=now to it}
            val material=materialOverride?:SmartWidgets.material(c,id)
            val shape=shapeOverride?:SmartWidgets.shape(c,id)
            val named=id==NamedBatteryPolicy.ID
            val circle=shape=="Circle"&&!named
            val cardW=if(shape==SmartWidgets.TALL)min(cell,height*TALL_RATIO) else if(circle)min(cell,height) else if(shape=="Square")min(cell,dp(78f)) else cell
            val center=slotLeft+cell/2
            slotLeft+=cell+gap
            val r=RectF(center-cardW/2,top,center+cardW/2,top+height)
            val radius=if(circle)min(r.width(),r.height())/2f else if(shape=="Capsule"||shape==SmartWidgets.TALL||named&&shape=="Circle")min(height,cardW)/2f else dp(prefs.getInt("smart_radius_$id",if(orbit)14 else 18).coerceIn(12,22).toFloat())
            val photoBackground=WidgetPhotoStudio.has(c,id)&&!StudioV16.hidePersonalWidgets(c)
            val ink=if(photoBackground)Color.WHITE else baseInk
            val muted=if(photoBackground)0xffe4eaf0.toInt() else baseMuted
            val accent=selectedColor(bg,prefs.getInt("smart_accent_$id",when(id){"activity"->0xffffa1ad.toInt();"weather","forecast"->0xffa7d8ff.toInt();"alarm","countdown"->0xffe5c494.toInt();else->if(light)0xff4268a8.toInt() else 0xffb6d6ff.toInt()}))
            if(masked){
                label(canvas,info.title,r.centerX(),r.top+height*0.32f,10f,accent,r.width()-dp(6f),true)
                label(canvas,info.detail,r.centerX(),r.top+height*0.72f,10f,ink,r.width()-dp(6f),true)
                continue
            }
            // [BARU] Transparent widgets: no surface, border, blur or shadow.
            if(SmartWidgets.transparent(id)&&!WidgetPhotoStudio.has(c,id)){
                val value=if(id=="glass_circle")android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date()) else SmartWidgets.glassText(c)
                val usable=(r.width()-dp(6f)).coerceAtLeast(1f)
                val soft=if(light)0xbb17181c.toInt() else 0xccffffff.toInt()
                if(id=="glass_circle"){
                    label(canvas,"✦",r.centerX(),r.top+height*0.38f,19f,soft,usable,true)
                    label(canvas,value,r.centerX(),r.top+height*0.70f,11f,ink,usable,true)
                }else if(id=="glass_rect"){
                    val tp=android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=dp(16f);color=ink;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
                    val l=android.text.StaticLayout.Builder.obtain(value,0,value.length,tp,usable.toInt().coerceAtLeast(1)).setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).setIncludePad(false).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
                    val y=r.centerY()-l.height/2f
                    canvas.save();canvas.clipRect(r);canvas.translate(r.left+dp(3f),y);l.draw(canvas);canvas.restore()
                }else label(canvas,value,r.centerX(),r.centerY()+dp(5f),13f,ink,usable,true)
                continue
            }
            surface.draw(canvas,r,material,radius,prefs.getInt("smart_opacity_$id",74).coerceIn(40,100),bg,w,h,false,light)
            canvas.save();canvas.clipPath(Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)})
            val cx=r.centerX()
            // [BARU] Use only the already selected wallpaper when no separate photo was imported.
            val custom=WidgetPhotoStudio.draw(c,canvas,id,r,radius) // [BARU]
            val photoArt=info.art?:if(id=="photo")bg else null
            if(named&&info.progress>=0f)namedBattery(canvas,r,ink,muted,light&&!photoBackground){s,x,y,size,color,room,center->label(canvas,s,x,y,size,color,room,center)}
            else if(custom&&WidgetPhotoStudio.photoOnly(id)){ /* Image fills the entire capsule. */ }else if(id=="photo"&&photoArt!=null&&!photoArt.isRecycled){
                val b=photoArt;val scale=max(r.width()/b.width,r.height()/b.height)
                val bw=b.width*scale;val bh=b.height*scale
                p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
                canvas.drawBitmap(b,null,RectF(cx-bw/2,r.centerY()-bh/2,cx+bw/2,r.centerY()+bh/2),p)
            }else{
                val title=when(id){"weather"->"Weather";"activity"->"Steps";"calendar"->"Calendar";"health"->"Steps summary";"reminder"->"Reminders";"alarm"->"Alarm";"world"->"World";"device"->"Device";"prayer"->"Prayer";"countdown"->"Countdown";"forecast"->"Forecast";"connectivity"->"Network";"signature"->"Signature";"stack"->"Stack";"date"->"Date";else->info.title}
                val titleText=if(StudioLocale.ms(c))when(id){"weather"->"Cuaca";"activity"->"Langkah";"calendar"->"Kalendar";"health"->"Ringkasan langkah";"reminder"->"Peringatan";"alarm"->"Alarm";"world"->"Dunia";"device"->"Peranti";"prayer"->"Solat";"countdown"->"Kira detik";"forecast"->"Ramalan";"connectivity"->"Rangkaian";"signature"->"Tandatangan";"stack"->"Tindanan";"date"->"Tarikh";else->title} else title
                val short=height<dp(64f)
                val usable=(r.width()-dp(if(circle)18f else 12f)).coerceAtLeast(1f)
                if(id=="calendar"){
                    label(canvas,info.value,cx,r.top+height*0.31f,15f,ink,usable,true)
                    label(canvas,info.detail,cx,r.top+height*0.65f,10f,accent,usable,true)
                }else if(id=="qibla"&&info.value!="—"){ // [BARU]
                    qibla(canvas,r,ink,accent){text,x,at->label(canvas,text,x,at,10f,muted,usable,true)}
                }else if(id in namedTiles&&info.value!="—"){ // [BARU]
                    label(canvas,info.title,cx,r.top+height*0.27f,11f,accent,usable,true)
                    label(canvas,info.value,cx,r.top+height*0.60f,if(id=="hijri")22f else 15f,ink,usable,true)
                    label(canvas,info.detail,cx,r.top+height*0.88f,10f,muted,usable,true)
                }else if(id=="date"){
                    val date=java.time.LocalDate.now()
                    label(canvas,date.format(java.time.format.DateTimeFormatter.ofPattern("EEE",java.util.Locale.getDefault())),cx,r.top+dp(15f),10f,accent,usable,true)
                    label(canvas,date.dayOfMonth.toString(),cx,r.top+dp(36f),22f,ink,usable,true)
                }else{
                    val mark=when(id){"weather"->when{info.value.contains("Rain",true)||info.value.contains("Storm",true)->"☂";info.value.contains("Cloud",true)||info.value.contains("Fog",true)->"☁";info.value.contains("Snow",true)->"❄";info.value.contains("Clear",true)->"☀";else->"·"};"rain"->"☂";"uv","feels"->"☀";"wind"->"≋";"humidity"->"♧";"sunrise"->"↗";"sunset"->"↘";"aqi"->"◉";"activity"->"◎";"calendar","date"->"▦";"health"->"♥";"reminder"->"✓";"alarm","world","countdown"->"◷";"prayer"->"☾";"forecast"->"☁";"connectivity"->"⌁";"signature"->"✦";"stack"->"▱";"device"->"▣";else->"•"}
                    // Symbols are decorative; condition text remains the actual provider value.
                    label(canvas,mark,cx,r.top+dp(if(short)15f else 20f),if(short)14f else 17f,accent,usable,true)
                    val value=info.value
                    label(canvas,value,cx,r.top+dp(if(short)34f else 43f),if(value.length>9)11f else if(value.length>5)13f else 18f,ink,usable,true)
                }
                label(canvas,titleText,cx,r.bottom-dp(if(circle)10f else 8f),10f,muted,usable,true)
            }
            canvas.restore()
            // [BARU] Only actionable compact cards register a tap target.
            if(interactive&&id=="countdown")hits.add(RectF(r) to "countdown_start")
        }
        if(interactive&&paged)swipeRect.set(left,top,left+total,top+height)
        return top+height
    }

    // [BARU] Transparent dashboard: no card fill, outline or blur. Every ready
    // widget gets a slot before paging; controls remain bound to their actual source.
    private fun transparentGrid(canvas:Canvas,w:Float,h:Float,top:Float,limit:Float,bg:Bitmap?,ids:List<String>,
                                sample:Boolean,interactive:Boolean,controller:SmartWidgets.MediaFrame?,bare:Boolean=false,tile:Boolean=false):Float {
        if(ids.isEmpty()||limit-top<dp(40f)||w<dp(120f))return 0f
        val prefs=DepthStore.prefs(c)
        val unlocked=LockNotificationService.unlocked(c)
        val allowed=prefs.getBoolean("smart_music_allowed",false)
        if(lastUnlocked!=unlocked||lastMediaAllowed!=allowed){compactCache.clear();cached=null;lastId="";lastUnlocked=unlocked;lastMediaAllowed=allowed}
        val now=SystemClock.elapsedRealtime()
        val profile=LockLayout.current(c) // [BARU] Respect global transparent widgets.
        val gap=dp(if(profile==LockLayout.ORBIT)GRID_GAP else 4f)
        val margin=dp(profile.sideMarginDp)
        val usable=w-margin*2
        val room=limit-top
        val cols=gridColumns(usable,c.resources.displayMetrics.density)
        val personalIds=wideIds
        fun weight(id:String)=gridWeight(c,id)
        // [BARU] Every enabled widget fits in one or two visible rows; never hide on another page.
        val tallId=ids.firstOrNull{SmartWidgets.tall(c,it)}
        val others=if(tallId==null)ids else ids.filterNot{it==tallId}
        val visible=if(tallId==null)CompactWidgetPolicy.visibleRows(ids,cols,::weight) else CompactWidgetPolicy.rowsBesideTall(others,cols,::weight)
        if(visible.isEmpty()&&tallId==null)return 0f
        val rowCount=if(tallId==null)visible.size else CompactWidgetPolicy.TALL_ROWS
        val look=WidgetLook.current(c)
        val styled=look!=WidgetLook.CLASSIC
        val rowHeight=min(dp(WidgetArtPolicy.rowDp(look)),(room-gap*(rowCount-1))/rowCount).coerceAtLeast(1f)
        // Too low for the drawings: the cards keep their style and show the plain text rows.
        val drawn=styled&&(tile||WidgetArtPolicy.drawable(rowHeight/dp(1f)))
        val baseInk=if(colorMode()=="classic"&&WallpaperPalette.now==null)Color.WHITE else widgetInk(bg,widgetLight(bg))
        val palette=WallpaperPalette.now
        val baseMuted=palette?.quiet(palette.light)?:if(colorMode()!="classic"&&widgetLight(bg))0xff363b45.toInt() else 0xffdce2ea.toInt()
        var darkInk=false // [BARU] A bare tile over a light part of the picture.
        val plainTiles=prefs.getBoolean("widgets_transparent",false)
        val lightGround=!styled&&!bare&&widgetLight(bg)
        val lightTile=lightGround&&!plainTiles
        fun onTile(tint:Int)=if(lightGround)PaletteColours.readable(tint,0xffd9dde4.toInt(),4f) else tint
        fun word(value:String,x:Float,y:Float,size:Float,color:Int,maxW:Float,center:Boolean=true){
            text.reset();text.isAntiAlias=true;text.textSize=dp(size);text.color=color
            text.typeface=if(styled)art.face else Typeface.create("sans-serif-medium",Typeface.NORMAL)
            text.textAlign=if(center)Paint.Align.CENTER else Paint.Align.LEFT
            if(lightTile&&color!=Color.WHITE)text.clearShadowLayer() // Dark ink on a light tile.
            else if(darkInk||LiquidGlassPolicy.grey(color)<.45f)text.setShadowLayer(dp(2.5f),0f,0f,0xe6ffffff.toInt()) else text.setShadowLayer(dp(if(bare)3.5f else 2f),0f,dp(0.5f),0xee000000.toInt())
            val measured=text.measureText(value)
            if(measured>maxW&&measured>0f)text.textSize=(text.textSize*maxW/measured).coerceAtLeast(dp(8f))
            canvas.drawText(TextUtils.ellipsize(value,text,maxW.coerceAtLeast(1f),TextUtils.TruncateAt.END).toString(),x,y,text)
            text.clearShadowLayer()
        }
        fun info(id:String):SmartWidgets.Info{
            if(sample&&id!="photo")return StudioExampleData.info(c,id)
            if(id=="music")return SmartWidgets.info(c,id,controller)
            val missing=SmartWidgets.readiness(c,id)
            if(missing!=null&&id!="photo")return SmartWidgets.Info(SmartWidgets.kinds.firstOrNull{it.id==id}?.title?:id,"—",missing)
            val old=compactCache[id]
            return if(old!=null&&now-old.first<1000L)old.second else SmartWidgets.info(c,id).also{compactCache[id]=now to it}
        }
        // [BARU] Beside a vertical capsule the rows use the remaining columns.
        val tallHeight=rowHeight*2f+gap
        val tallWidth=if(tallId==null)0f else min((usable-gap*(cols-1))/cols,tallHeight*TALL_RATIO)
        val rowCols=if(tallId==null)cols else (cols-1).coerceAtLeast(1)
        val rowSpace=if(tallId==null)usable else (usable-gap*(cols-1))/cols*rowCols+gap*(rowCols-1)
        fun wholeRow(row:List<String>)=row.size==1&&(row.first()=="music"||!drawn&&(row.first() in personalIds||row.first()=="focus"))
        fun rowWidth(row:List<String>):Float {
            if(wholeRow(row))return rowSpace
            val cell=((rowSpace-gap*(rowCols-1))/rowCols).let{if(drawn)min(it,rowHeight) else it}
            val units=row.sumOf{weight(it)}
            return min(rowSpace,units*cell+gap*(units-1))
        }
        val rowsWidth=visible.maxOfOrNull(::rowWidth)?:0f
        val groupWidth=if(tallId==null)rowsWidth else tallWidth+(if(visible.isEmpty())0f else gap+rowsWidth)
        val tallFirst=tallId!=null&&ids.first()==tallId
        val rowsLeft=(w-groupWidth)/2f+if(tallFirst)tallWidth+gap else 0f
        if(tallId!=null){
            val x=if(tallFirst)(w-groupWidth)/2f else (w+groupWidth)/2f-tallWidth
            val r=RectF(x,top,x+tallWidth,top+tallHeight)
            val radius=tallWidth/2f
            if(!bare&&!prefs.getBoolean("widgets_transparent",false))
                surface.draw(canvas,r,SmartWidgets.material(c,tallId),radius,prefs.getInt("smart_opacity_$tallId",74),bg,w,h,false,widgetLight(bg))
            if(StudioV16.maskWidget(c,tallId)||!WidgetPhotoStudio.draw(c,canvas,tallId,r,radius)){
                val ms=StudioLocale.ms(c)
                darkInk=bare&&brightness(bg,r,w,h)>.68f
                val ink=if(darkInk)0xff15171b.toInt() else if(bare)Color.WHITE else baseInk
                word(if(StudioV16.maskWidget(c,tallId))"—" else "+",r.centerX(),r.centerY(),20f,ink,tallWidth-dp(8f))
                word(if(ms)"Gambar" else "Photo",r.centerX(),r.centerY()+dp(16f),10f,ink,tallWidth-dp(8f))
            }
        }
        var y=if(tallId!=null&&visible.size==1)top+(tallHeight-rowHeight)/2f else top
        for(row in visible){
            val personalRow=!drawn&&row.size==1&&row.first() in personalIds
            val full=row.size==1&&(row.first()=="music"||!drawn&&row.first()=="focus")
            val units=if(full||personalRow)1 else row.sumOf{weight(it)}
            val total=rowWidth(row)
            val innerRow=(total-gap*(row.size-1)).coerceAtLeast(1f)
            var left=rowsLeft+(rowsWidth-total)/2f
            for(id in row){
                val span=if(full||personalRow)1 else weight(id)
                val slot=innerRow*span/units
                val shape=SmartWidgets.shape(c,id)
                val named=id==NamedBatteryPolicy.ID
                // A lone ring keeps a small tile even when the slot has room for more devices.
                val tileW=if(named)(if(bare||NamedBattery.list(c)||NamedBattery.items(c).size>1)slot else min(slot,rowHeight*1.25f)) else if(id in personalIds||id in listOf("calendar","music","focus")||bare&&!WidgetPhotoStudio.photoOnly(id))slot else if(shape=="Circle"||shape=="Square")min(slot,rowHeight) else slot
                // These fill their slot; every other drawing keeps its own proportions.
                val plainTile=!drawn||id=="music"||id==SmartWidgets.FIXED_PHOTO||named&&NamedBattery.list(c)
                val artW=if(weight(id)==2)WidgetArtPolicy.WIDE else WidgetArtPolicy.UNIT
                val unit=min(slot/artW,rowHeight/WidgetArtPolicy.UNIT)
                val r=if(styled&&plainTile)RectF(left,y,left+slot,y+rowHeight)
                    else if(styled)RectF(left+(slot-artW*unit)/2f,y+(rowHeight-WidgetArtPolicy.UNIT*unit)/2f,left+(slot+artW*unit)/2f,y+(rowHeight+WidgetArtPolicy.UNIT*unit)/2f)
                    else RectF(left+(slot-tileW)/2,y,left+(slot+tileW)/2,y+rowHeight)
                left+=slot+gap
                val masked=StudioV16.maskWidget(c,id)
                val data=if(masked||id=="calendar"&&!sample)SmartWidgets.info(c,id) else info(id)
                val radius=if(styled&&id!=SmartWidgets.FIXED_PHOTO)min(r.height()*.29f,r.height()/2f) else if(shape=="Circle"||shape=="Capsule")min(r.width(),r.height())/2f else min(dp(18f),r.height()/2)
                if(styled&&id!=SmartWidgets.FIXED_PHOTO){
                    val framed=id=="photo"&&!plainTile
                    val photo=!masked&&!framed&&WidgetPhotoStudio.has(c,id)&&!StudioV16.hidePersonalWidgets(c)
                    if(photo)WidgetPhotoStudio.draw(c,canvas,id,r,radius)
                    else art.card(canvas,r,radius,id,look,dp(1f)){surface.draw(canvas,r,SmartWidgets.material(c,id),radius,prefs.getInt("smart_opacity_$id",74),bg,w,h,false,false)}
                    if(!plainTile){
                        val open=!photo&&(look==WidgetLook.LINE||SmartWidgets.transparent(id))
                        val own=if(palette==null&&colorMode()=="manual")selectedColor(bg,Color.WHITE) else null
                        val colours=art.ink(id,if(photo)WidgetLook.LINE else look,open&&lightUnder(bg,r,w,h),own)
                        val missing=masked||(if(sample)SmartWidgets.readiness(c,id)!=null&&id!="photo" else data.value=="—"&&data.detail.isNotBlank())
                        art.draw(canvas,r,id,data,look,colours,WidgetArt.Extra(compass.heading,compass.reliable,unlocked){target,frame->
                            if(WidgetPhotoStudio.draw(c,target,id,frame,3f))true
                            else (data.art?:bg)?.takeUnless{it.isRecycled}?.let{pictureIn(target,it,frame,3f);true}?:false},missing)
                        if(interactive&&!masked)when(id){
                            "focus"->{hits.add(art.focusButton(r,0) to "focus_start");hits.add(art.focusButton(r,1) to "focus_reset")}
                            "countdown"->hits.add(RectF(r) to "countdown_start")
                        }
                        continue
                    }
                }
                var backed=styled&&look!=WidgetLook.LINE
                if((!styled||id==SmartWidgets.FIXED_PHOTO)&&!bare&&!prefs.getBoolean("widgets_transparent",false)&&!SmartWidgets.transparent(id)){
                    surface.draw(canvas,r,SmartWidgets.material(c,id),radius,prefs.getInt("smart_opacity_$id",74),bg,w,h,false,widgetLight(bg))
                    backed=true
                }
                val custom=!masked&&WidgetPhotoStudio.draw(c,canvas,id,r,radius)
                val album=if(id=="music"&&!masked&&!custom&&!bare&&!plainTiles)album(data.art) else null
                album?.let{albumFill(canvas,r,radius,it)}
                // [BARU] Without a tile behind it, the text follows the brightness of the picture under it.
                val open=(bare||look==WidgetLook.LINE)&&!backed&&!custom
                darkInk=open&&brightness(bg,RectF(r.left+r.width()*.2f,r.top,r.right-r.width()*.2f,r.bottom),w,h)>.68f
                val chosen=open&&palette==null&&colorMode()=="manual"
                val styledInk=if(styled&&!custom&&album==null)art.ink(id,look,darkInk,null) else null
                val ink=styledInk?.ink?:if(custom||album!=null)Color.WHITE else if(chosen)baseInk else if(open)(palette?.ink(darkInk)?:if(darkInk)0xff15171b.toInt() else Color.WHITE) else baseInk
                val muted=styledInk?.muted?:if(custom||album!=null)0xffe4eaf0.toInt() else if(open)(palette?.quiet(darkInk)?:if(darkInk)0xff2b3038.toInt() else 0xffe9edf2.toInt()) else baseMuted
                if(custom&&WidgetPhotoStudio.photoOnly(id))continue
                val cx=r.centerX();val inner=(r.width()-dp(5f)).coerceAtLeast(1f)
                val tint=selectedColor(bg,prefs.getInt("smart_accent_$id",when(id){"activity"->0xffa7d8ff.toInt();"weather","forecast"->0xffa7d8ff.toInt();else->0xffe4cda9.toInt()}))
                val accent=styledInk?.accent?:if(album!=null)album.accent else if(open&&palette!=null)palette.accent(darkInk) else if(darkInk&&!chosen)Color.rgb(Color.red(tint)*3/10,Color.green(tint)*3/10,Color.blue(tint)*3/10) else if(custom)tint else onTile(tint)
                val short=rowHeight<dp(55f)
                val valueSize=if(short)12f else 15f
                val title=if(styled&&!SmartWidgets.transparent(id))art.name(id) else when(id){"rain"->if(StudioLocale.ms(c))"Hujan (maks.)" else "Rain (max)";"uv"->"UV max";"wind"->if(StudioLocale.ms(c))"Angin" else "Wind";"humidity"->if(StudioLocale.ms(c))"Kelembapan" else "Humidity";"sunrise"->if(StudioLocale.ms(c))"Matahari terbit" else "Sunrise";"sunset"->if(StudioLocale.ms(c))"Matahari terbenam" else "Sunset";"feels"->if(StudioLocale.ms(c))"Rasa seperti" else "Feels like";"aqi"->"US AQI";"weather"->if(StudioLocale.ms(c))"Cuaca" else "Weather";"activity"->if(StudioLocale.ms(c))"Langkah" else "Steps";"calendar"->if(StudioLocale.ms(c))"Kalendar" else "Calendar";"date"->if(StudioLocale.ms(c))"Tarikh" else "Date";"glass_circle"->if(StudioLocale.ms(c))"Jam" else "Time";"glass_rect","glass_inline"->"";else->StudioLocale.t(c,data.title)}
                canvas.save();canvas.clipRect(r)
                if(masked){
                    word(if(id=="calendar")data.title else StudioLocale.t(c,data.title),cx,r.top+rowHeight*0.30f,10f,accent,inner)
                    word(if(id=="calendar")data.value else data.detail,cx,r.top+rowHeight*0.65f,12f,ink,inner)
                    if(id=="calendar")word(data.detail,cx,r.top+rowHeight*0.94f,10f,muted,inner)
                }else if(named&&data.progress>=0f){
                    namedBattery(canvas,r,ink,muted,darkInk||lightGround&&!custom){s,x,y,size,color,room,center->word(s,x,y,size,color,room,center)}
                }else if(rowHeight<dp(38f)||styled&&id=="calendar"){
                    word(title,cx,r.top+rowHeight*0.37f,10f,accent,inner)
                    word(if(id=="calendar")data.detail else if(styled&&id=="weather")data.value.split("·").map{it.trim()}.joinToString(" · "){WeatherWords.of(c,it)} else data.value,cx,r.top+rowHeight*0.85f,11f,ink,inner)
                }else if(id in personalIds){
                    // [BARU] No brand, decorative icon or secondary caption on personal text.
                    val value=if(id=="signature")data.value else SmartWidgets.glassText(c)
                    val maxText=(inner-dp(16f)).coerceAtLeast(1f)
                    word(value,cx,r.top+rowHeight*0.60f,if(short)14f else 17f,ink,maxText)
                }else if(data.value=="—"&&data.detail.isNotBlank()){
                    word(if(styled)title else data.title,cx,r.top+rowHeight*0.33f,10f,accent,inner)
                    word(data.detail,cx,r.top+rowHeight*0.74f,10f,ink,inner)
                }else if(id=="music"||id=="focus"){
                    val music=id=="music"
                    val state=controller?.playbackState
                    val cmds=if(music)emptyList() else listOf("focus_start" to if(prefs.getLong("smart_focus_end",0L)>System.currentTimeMillis())"Ⅱ" else "▶","focus_reset" to "↺")
                    if(music&&interactive&&!sample)drawnMedia=controller
                    val dancing=music&&(sample||state!=null)&&rhythmOn()
                    if(dancing&&!custom&&(backed||album!=null))rhythmWave(canvas,r,radius,r.height()*.5f,accent,album)
                    val control=min(dp(44f),r.width()*(if(music).14f else .16f))
                    val controls=if(music&&(sample||state!=null))control*3f+dp(4f) else control*cmds.size
                    // The picture needs a session, and a tile that is not shared with another widget.
                    val side=if(music&&(sample||state!=null)&&r.width()>=dp(240f))rowHeight-dp(14f) else 0f
                    if(side>0f)cover(canvas,RectF(r.left+dp(8f),r.centerY()-side/2f,r.left+dp(8f)+side,r.centerY()+side/2f),dp(9f),data.art,ink)
                    val x=r.left+if(side>0f)side+dp(17f) else dp(5f)
                    val tw=(r.right-controls-dp(7f)-x).coerceAtLeast(1f)
                    word(title,x,r.top+rowHeight*0.27f,10f,accent,tw,false)
                    if(dancing){
                        val after=x+text.measureText(title)+dp(7f) // The label just drawn set this paint's size.
                        if(after+dp(19f)<=x+tw)rhythmBars(canvas,after,r.top+rowHeight*.27f-dp(3.5f),dp(11f),4,dp(4f),dp(2.2f),accent)
                    }
                    word(data.value,x,r.top+rowHeight*0.61f,valueSize,ink,tw,false)
                    if(!short)word(data.detail.substringBefore(" · "),x,r.top+rowHeight*0.87f,10f,muted,tw,false)
                    if(music)mediaButtons(canvas,controller,sample,interactive,ink,dp(7f)){i->
                        val start=r.right-controls+i*control;RectF(start,r.top,start+control,r.bottom)}
                    for((i,cmd) in cmds.withIndex()){
                        val box=RectF(r.right-controls+i*control,r.top,r.right-controls+(i+1)*control,r.bottom)
                        word(cmd.second,box.centerX(),box.centerY()+dp(5f),17f,ink,control-dp(3f))
                        if(interactive)hits.add(box to cmd.first)
                    }
                    if(id=="music"&&data.progress>=0f&&state!=null&&state.actions and PlaybackState.ACTION_SEEK_TO!=0L&&tw>dp(32f)){
                        val bar=RectF(x,r.bottom-dp(4f),x+tw,r.bottom-dp(2f))
                        p.reset();p.isAntiAlias=true;p.color=0x55ffffff;canvas.drawRect(bar,p)
                        p.color=accent;canvas.drawRect(RectF(bar.left,bar.top,bar.left+bar.width()*data.progress,bar.bottom),p)
                        if(interactive){seekRect.set(bar.left,r.bottom-dp(10f),bar.right,r.bottom);hits.add(RectF(seekRect) to "media_seek")}
                    }
                }else if(id=="city_analog"){
                    // [BARU] Ticking analog clock using the user's configured world timezone.
                    val zone=runCatching{java.time.ZoneId.of(prefs.getString("smart_world_zone",java.time.ZoneId.systemDefault().id)?:java.time.ZoneId.systemDefault().id)}.getOrDefault(java.time.ZoneId.of("UTC"))
                    val t=java.time.ZonedDateTime.now(zone)
                    val rad=min(r.width()*0.34f,rowHeight*0.35f);val cy=r.top+rowHeight*0.39f
                    p.reset();p.isAntiAlias=true;p.color=ink;p.style=Paint.Style.STROKE;p.strokeWidth=dp(1.2f)
                    canvas.drawCircle(cx,cy,rad,p)
                    for(i in 0..11){
                        val a=i*Math.PI/6;val sn=kotlin.math.sin(a).toFloat();val cs=kotlin.math.cos(a).toFloat()
                        val innerRad=rad*(if(i%3==0)0.76f else 0.86f)
                        canvas.drawLine(cx+sn*innerRad,cy-cs*innerRad,cx+sn*rad*0.93f,cy-cs*rad*0.93f,p)
                    }
                    fun hand(angle:Double,len:Float,width:Float,color:Int){
                        p.color=color;p.strokeWidth=dp(width);p.strokeCap=Paint.Cap.ROUND
                        canvas.drawLine(cx,cy,cx+kotlin.math.sin(angle).toFloat()*len,cy-kotlin.math.cos(angle).toFloat()*len,p)
                    }
                    hand((t.hour%12+t.minute/60.0)*Math.PI/6,rad*0.48f,2f,ink)
                    hand((t.minute+t.second/60.0)*Math.PI/30,rad*0.72f,1.5f,ink)
                    hand(t.second*Math.PI/30,rad*0.79f,0.8f,accent)
                    word(zone.id.substringAfterLast('/').replace('_',' '),cx,r.top+rowHeight*0.94f,10f,muted,inner)
                }else if(id=="qibla"){ // [BARU]
                    qibla(canvas,r,ink,accent){text,x,at->word(text,x,at,10f,muted,inner)}
                }else if(id in namedTiles){ // [BARU] The name is part of the information, so it replaces the symbol.
                    word(data.title,cx,r.top+rowHeight*0.27f,11f,accent,inner)
                    word(data.value,cx,r.top+rowHeight*0.62f,if(short)14f else if(id=="hijri")24f else 16f,ink,inner)
                    word(data.detail,cx,r.top+rowHeight*0.93f,10f,muted,inner)
                }else if(id=="calendar"){
                    word(if(StudioLocale.ms(c))"Acara kalendar" else "Event Calendar",cx,r.top+rowHeight*0.23f,10f,accent,inner)
                    word(data.value,cx,r.top+rowHeight*0.50f,15f,ink,inner)
                    word(data.detail.substringBefore(" • "),cx,r.top+rowHeight*0.73f,10f,muted,inner)
                    if(data.detail.contains(" • "))word(data.detail.substringAfter(" • "),cx,r.top+rowHeight*0.96f,10f,ink,inner)
                }else if(id=="date"){
                    val d=java.time.LocalDate.now()
                    word(d.format(java.time.format.DateTimeFormatter.ofPattern("EEE",java.util.Locale.getDefault())).uppercase(java.util.Locale.getDefault()),cx,r.top+rowHeight*0.26f,11f,accent,inner)
                    word(d.dayOfMonth.toString(),cx,r.top+rowHeight*0.69f,if(short)22f else 30f,ink,inner)
                    word(if(id=="calendar"&&r.width()>=dp(100f)&&data.detail.isNotBlank())data.detail else d.format(java.time.format.DateTimeFormatter.ofPattern("MMM",java.util.Locale.getDefault())),cx,r.top+rowHeight*0.94f,10f,muted,inner)
                }else if(id=="photo"&&(data.art?:bg)!=null){
                    (data.art?:bg)?.takeUnless{it.isRecycled}?.let{art->
                        canvas.save();canvas.clipPath(Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)})
                        p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
                        val scale=max(r.width()/art.width,r.height()/art.height)
                        val aw=art.width*scale;val ah=art.height*scale
                        canvas.drawBitmap(art,null,RectF(cx-aw/2,r.centerY()-ah/2,cx+aw/2,r.centerY()+ah/2),p);canvas.restore()
                    }
                }else{
                    val mark=when(id){"weather"->when{data.value.contains("Rain",true)||data.value.contains("Storm",true)->"☂";data.value.contains("Cloud",true)->"☁";data.value.contains("Clear",true)->"☀";else->"☁"};"rain"->"☂";"uv","feels"->"☀";"wind"->"≋";"humidity"->"♧";"sunrise"->"↗";"sunset"->"↘";"aqi"->"◉";"activity"->"◎";"calendar","date"->"▦";"reminder"->"✓";"alarm","world","countdown"->"◷";"forecast"->"☁";"connectivity"->"⌁";"signature","glass_circle","glass_rect","glass_inline"->"✦";"stack"->"▱";"device"->"▣";else->"•"}
                    val value=when(id){"glass_circle"->android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date());"glass_rect","glass_inline"->SmartWidgets.glassText(c);else->data.value}
                    // Weather shows the temperature large and the condition below it.
                    val weather=if(id=="weather")value.split("·").map{it.trim()}.takeIf{it.size==2} else null
                    word(mark,cx,r.top+rowHeight*0.25f,if(short)12f else 17f,accent,inner)
                    word(weather?.first()?:value,cx,r.top+rowHeight*0.60f,valueSize,ink,inner)
                    word(if(weather!=null)WeatherWords.of(c,weather[1]) else if(id=="world")data.detail.substringAfterLast('/').replace('_',' ') else title,cx,r.top+rowHeight*0.93f,10f,muted,inner)
                    if(interactive&&id=="countdown")hits.add(RectF(r) to "countdown_start")
                }
                canvas.restore()
            }
            y+=rowHeight+gap
        }
        return if(tallId!=null)top+tallHeight else y-gap
    }

    fun draw(canvas:Canvas,w:Float,h:Float,bottomLimit:Float,bg:Bitmap?,interactive:Boolean=true,sampleId:String?=null,sampleTop:Float?=null,sampleMaterial:String?=null,sampleShape:String?=null,sampleIds:List<String>?=null,barAuthY:Float?=null,arrangement:WidgetArrangement?=null):Float {
        clear()
        barBackdrop(bg,w,h)
        val requested=SmartWidgets.selected(c)
        // [BARU] Continue fetching opted-in weather and observing steps even when
        // a card is temporarily hidden, so it can appear without another setup.
        if(interactive&&requested.any{it in SmartWidgets.weatherIds})WidgetAutoData.refreshSaved(c)
        val regular=if(interactive)SmartWidgets.liveSelected(c) else StudioV16.widgetIds(c,requested) // [BARU] Shared preview policy.
        val sample=sampleId!=null||sampleIds!=null
        val controller=if(interactive&&!sample)liveMedia() else null
        val playback=controller?.playbackState // [BARU] Reuse the same state throughout this frame.
        val mediaState=playback?.state
        // [BARU] Auto-show only genuine playing media or a brief user-paused session.
        val mediaActive=controller!=null&&NowBarPolicy.content(
            mediaState==PlaybackState.STATE_PLAYING,
            mediaState==PlaybackState.STATE_PAUSED&&controller.sessionToken==pausedToken,
            -1
        )==NowBarPolicy.Content.MEDIA // [BARU] Shared with editor preview.
        if(!sample&&interactive){
            if(mediaActive!=mediaVisible||(mediaActive&&controller?.sessionToken!=lastMediaToken)){page=0;expandedPlayer=false} // [BARU]
            if(controller?.sessionToken!=lastMediaToken||mediaState!=lastMediaState){cached=null;lastId="";lastInfoAt=0L}
            mediaVisible=mediaActive;lastMediaToken=controller?.sessionToken;lastMediaState=mediaState
        }
        if(sample||interactive)rhythm.update(sample||mediaState==PlaybackState.STATE_PLAYING,!sample&&interactive&&rhythmMotion?.invoke()==true,SystemClock.elapsedRealtime())
        // [BARU] Leave the full player available on demand or when space is tight.
        if(!mediaActive)expandedPlayer=false
        // [BARU] Charging priority uses the same choice as preview; the full media card stays accessible.
        val items=if(barAuthY!=null&&DepthStore.prefs(c).getBoolean("now_bar",true))barItems(mediaActive,LockNotificationService.lockEntries()) else emptyList()
        if(items.isNotEmpty()&&barAuthY!=null&&capsuleBounds(w,h,barAuthY)){
            barCount=items.size;barArea.set(capsule)
            val chosen=items[Math.floorMod(barIndex,items.size)]
            if(chosen.id=="media"&&controller!=null){
                val playing=mediaState==PlaybackState.STATE_PLAYING
                val mask=PlaybackState.ACTION_PLAY_PAUSE or (if(playing)PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY)
                val canToggle=((playback?.actions?:0L) and mask)!=0L
                // [BARU] Prefer real display metadata and fall back to standard session metadata.
                val track=SmartWidgets.track(c,controller)
                drawnMedia=controller;compactPlayer=true
                drawPlayer(canvas,track.title,playing,canToggle,true,mediaProgress(controller),track.artist,track.art,album(track.art))
            }else{
                drawStatus(canvas,chosen,true);statusBarVisible=true
            }
        }
        val ids=sampleIds?.filter{arrangement==null||it in arrangement.middle}?:if(sampleId!=null)listOf(sampleId) else {
            val near=if(arrangement==null)regular else regular.filter{it in arrangement.middle}
            if(mediaActive&&expandedPlayer)listOf("music")+near.filter{it!="music"} else near
        }
        val pm=c.getSystemService(android.os.PowerManager::class.java)
        // [BARU] A visible activity tile can acquire its first real sensor reading.
        compass.update(pm.isInteractive&&!sample&&interactive&&"qibla" in requested) // [BARU]
        steps.update(pm.isInteractive&&((!sample&&interactive&&requested.any{it=="activity"||it=="health"})||
            (sampleId=="activity"&&LockNotificationService.unlocked(c))))
        // The bottom row is drawn first; the rest keep the room below the clock.
        arrangement?.bottom?.let{band->
            // The opened player already shows the music.
            val placed=(sampleIds?:regular).filter{it in band.ids&&!(it=="music"&&expandedPlayer)}
            transparentGrid(canvas,w,h,band.top,band.bottom,bg,placed,sample,interactive,controller,band.strip)
        }
        if(ids.isEmpty()){cached=null;lastId="";return 0f}
        // Parent's existing clock allocation is authoritative. No clock engine change.
        val top=sampleTop?: (FreeClockLayers.accessoryTop(c,w,h,bottomLimit,false)+dp(8f))
        // [BARU] Global transparent mode defaults on; classic cards remain selectable.
        if(!expandedPlayer&&sampleMaterial==null&&sampleShape==null)
            return transparentGrid(canvas,w,h,top,bottomLimit,bg,ids,sample,interactive,controller,tile=sampleId!=null)
        if(bottomLimit-top<dp(48f))return 0f
        // Group compact cards in threes; keep focus and music controls in their own page.
        val pages=mutableListOf<List<String>>()
        val group=mutableListOf<String>()
        fun flush(){if(group.isNotEmpty()){pages.add(group.toList());group.clear()}}
        for(key in ids){if(key in listOf("music","focus","glass_rect","glass_inline")){flush();pages.add(listOf(key))}else{group.add(key);if(group.size==3)flush()}};flush()
        val pageIndex=if(sample)0 else Math.floorMod(page,pages.size)
        // [BARU] Visible page navigation in addition to the existing swipe gesture.
        val footer=if(!sample&&interactive&&pages.size>1&&bottomLimit-top>=dp(72f))dp(24f) else 0f
        val cardLimit=bottomLimit-footer
        val room=cardLimit-top
        var pageCenter=w/2f
        fun finishPage(bottom:Float):Float{
            if(bottom<=0f||footer<=0f)return bottom
            val center=pageCenter
            val y=bottom+footer*0.68f
            val ink=WallpaperPalette.now?.ink?:if(NotificationLooks.shared(c))0xff17181c.toInt() else Color.WHITE
            label(canvas,"‹",center-dp(67f),y,18f,ink,dp(40f),true)
            label(canvas,"${pageIndex+1} / ${pages.size}",center,y,11f,ink,dp(80f),true)
            label(canvas,"›",center+dp(67f),y,18f,ink,dp(40f),true)
            hits.add(RectF(center-dp(94f),bottom,center-dp(40f),bottom+footer) to "widget_prev")
            hits.add(RectF(center+dp(40f),bottom,center+dp(94f),bottom+footer) to "widget_next")
            swipeRect.union(RectF(center-dp(94f),bottom,center+dp(94f),bottom+footer))
            return bottom+footer
        }
        val visible=pages[pageIndex];val id=visible.first()
        if(id!="music"&&WidgetLook.current(c)!=WidgetLook.CLASSIC&&sampleMaterial==null&&sampleShape==null){
            val end=transparentGrid(canvas,w,h,top,cardLimit,bg,visible,sample,interactive,controller)
            if(interactive&&pages.size>1)swipeRect.set(0f,top,w,end)
            return finishPage(end)
        }
        if(id!="music"&&id!="focus")return finishPage(compactRow(canvas,w,h,top,cardLimit,bg,visible,sample,interactive,pages.size>1,sampleMaterial,sampleShape))
        val now=SystemClock.elapsedRealtime()
        val unlocked=LockNotificationService.unlocked(c)
        val allowed=DepthStore.prefs(c).getBoolean("smart_music_allowed",false)
        val privateMedia=StudioV16.privateMedia(c)
        // [BARU] Invalidate private widget caches immediately on lock or opt-out.
        if(!sample&&(id!=lastId||unlocked!=lastUnlocked||allowed!=lastMediaAllowed||(id=="music"&&privateMedia!=lastPrivateMedia)||now-lastInfoAt>=1000L)){
            lastId=id;lastInfoAt=now;lastUnlocked=unlocked;lastMediaAllowed=allowed;lastPrivateMedia=privateMedia;cached=SmartWidgets.info(c,id,if(id=="music")controller else null)
        }
        val info=if(sample)StudioExampleData.info(c,id) else cached?:return 0f
        if(sampleId==null&&!interactive && id in listOf("calendar","reminder","health","music","stack","photo"))return 0f
        val prefs=DepthStore.prefs(c)
        val material=sampleMaterial?:SmartWidgets.material(c,id);val shape=sampleShape?:SmartWidgets.shape(c,id) // [BARU] Media follows bulk material too.
        val album=if(id=="music")album(info.art) else null
        val light=widgetLight(bg);val ink=if(album!=null)AlbumColours.INK else widgetInk(bg,if(id=="music")false else light);val muted=if(album!=null)AlbumColours.QUIET else if(light&&id!="music")0xff475260.toInt() else 0xffc3ccd8.toInt()
        val accent=album?.accent?:selectedColor(bg,prefs.getInt("smart_accent_$id",if(StudioAppearance.light(c))0xff4268a8.toInt() else 0xffdfc393.toInt()))
        val complex=id in listOf("music","focus","calendar","reminder","photo","stack")
        val wanted=when(shape){"Circle"->72f;"Square"->110f;"Capsule"->64f;"Medium"->104f;"Feature"->156f;"Editorial"->184f;else->108f}
        val upright=id=="music"&&expandedPlayer&&uprightPlayer&&room>=dp(PlayerSpot.CARD_MIN_DP)-1f
        val height=min(room,dp(if(upright)PlayerSpot.CARD_DP else if(id=="music")156f else if(id=="focus")108f else wanted))
        val orbit=LockLayout.current(c)==LockLayout.ORBIT // [BARU]
        val usable=w-dp(if(orbit)40f else 30f)
        if(usable<dp(96f))return 0f
        val width=if(upright)min(usable,dp(PlayerSpot.CARD_WIDTH_DP)) else if(id=="music")usable else if(id=="focus")min(usable,dp(248f)) else if(complex)usable else min(usable,dp(when(shape){"Circle"->72f;"Square"->110f;"Capsule"->168f;"Medium"->180f;"Editorial"->112f;else->1000f}))
        val r=RectF((w-width)/2,top,(w+width)/2,top+height)
        if(upright){
            r.offsetTo(PlayerSpot.cardLeft(DepthStore.prefs(c).getString(PlayerSpot.SIDE,"center"),w,(w-usable)/2f,width),top)
            pageCenter=r.centerX()
        }
        val radius=if(shape=="Circle"&&!complex)min(r.width(),r.height())/2 else dp(prefs.getInt("smart_radius_$id",24).coerceIn(8,32).toFloat())
        if(upright)raise(canvas,r,dp(if(orbit)PLAYER_RADIUS else 28f),16f,6f,0x8c000000.toInt())
        surface.draw(canvas,r,material,if(id=="music")dp(if(orbit)PLAYER_RADIUS else 28f) else radius,prefs.getInt("smart_opacity_$id",74).coerceIn(40,100),bg,w,h,false,if(id=="music")false else light)
        val ownPhoto=WidgetPhotoStudio.draw(c,canvas,id,r,radius) // [BARU]
        if(album!=null&&!ownPhoto)albumFill(canvas,r,dp(if(orbit)PLAYER_RADIUS else 28f),album)
        val dancing=id=="music"&&rhythmOn()
        if(dancing&&!ownPhoto)rhythmWave(canvas,r,dp(if(orbit)PLAYER_RADIUS else 28f),height*(if(upright).33f else .42f),accent,album)
        if(interactive&&pages.size>1)swipeRect.set(r)
        if(id=="music"&&interactive&&!sample)drawnMedia=controller
        if(upright){
            uprightCard(canvas,r,info,ink,muted,accent,dancing,controller,sample,interactive)
            return finishPage(r.bottom)
        }
        // [BARU] Keep essential controls usable even in the space left by notifications.
        if((id=="music"&&height<dp(94f))||(id=="focus"&&height<dp(102f))){
            if(id=="music"){
                val side=min(dp(48f),height-dp(16f))
                val art=RectF(r.left+dp(10f),r.centerY()-side/2f,r.left+dp(10f)+side,r.centerY()+side/2f)
                cover(canvas,art,dp(10f),info.art,ink)
                val cell=min(dp(46f),r.width()*.14f)
                val buttons=r.right-dp(6f)-cell*3f
                mediaButtons(canvas,controller,sample,interactive,ink,dp(7.5f)){i->RectF(buttons+i*cell,r.top,buttons+(i+1)*cell,r.bottom)}
                val x=art.right+dp(11f);val room=(buttons-x-dp(6f)).coerceAtLeast(1f)
                val artist=info.detail.substringBefore(" · ")
                val timed=info.progress>=0f
                val base=r.centerY()+dp(if(timed)-7f else -2f)
                label(canvas,info.value,x,if(artist.isBlank())base+dp(5f) else base,15f,ink,room)
                label(canvas,artist,x,base+dp(15f),11f,muted,room)
                if(timed){
                    val bar=RectF(x,base+dp(23f),x+room,base+dp(26f))
                    p.reset();p.isAntiAlias=true;p.color=0x44ffffff;canvas.drawRoundRect(bar,dp(2f),dp(2f),p)
                    p.color=accent;canvas.drawRoundRect(RectF(bar.left,bar.top,bar.left+bar.width()*info.progress,bar.bottom),dp(2f),dp(2f),p)
                    if(interactive&&(playback?.actions?:0L) and PlaybackState.ACTION_SEEK_TO!=0L){seekRect.set(bar.left,bar.top-dp(10f),bar.right,r.bottom);hits.add(RectF(seekRect) to "media_seek")}
                }
                return finishPage(r.bottom)
            }
            val commands=listOf("focus_start" to if(prefs.getLong("smart_focus_end",0L)>System.currentTimeMillis())"Pause" else "Start","focus_reset" to "Reset")
            val controlWidth=dp(52f)*commands.size
            val left=r.left+dp(10f);val maxText=(r.width()-controlWidth-dp(24f)).coerceAtLeast(dp(20f))
            label(canvas,"Focus",left,r.top+dp(16f),11f,muted,maxText)
            label(canvas,info.value,left,r.top+dp(39f),15f,ink,maxText)
            for((i,cmd) in commands.withIndex()){val cell=controlWidth/commands.size;val hit=RectF(r.right-controlWidth+i*cell,r.top,r.right-controlWidth+(i+1)*cell,r.bottom);label(canvas,cmd.second,hit.centerX(),hit.centerY()+dp(5f),13f,ink,cell-dp(4f),true);if(interactive)hits.add(hit to cmd.first)}
            return finishPage(r.bottom)
        }
        if(id=="music"){
            // [BARU] Wide GlassLock-inspired player: actual album art, track, progress and transport.
            val white=ink
            val compact=height<dp(132f)
            val artSize=dp(if(compact)36f else 52f)
            val art=RectF(r.left+dp(14f),r.top+dp(12f),r.left+dp(14f)+artSize,r.top+dp(12f)+artSize)
            cover(canvas,art,dp(10f),info.art,white)
            val tx=art.right+dp(12f);val tw=r.right-tx-dp(if(dancing)46f else 16f)
            label(canvas,info.value,tx,art.top+dp(17f),16f,white,tw)
            label(canvas,info.detail.substringBefore(" · "),tx,art.top+dp(36f),12f,muted,tw)
            if(dancing)rhythmBars(canvas,r.right-dp(38f),art.centerY(),dp(24f),5,dp(5f),dp(3f),accent)
            p.reset();p.isAntiAlias=true
            val state=playback
            if(!compact&&info.progress>=0f){
                val bar=RectF(r.left+dp(15f),r.bottom-dp(65f),r.right-dp(15f),r.bottom-dp(60f))
                p.color=0x44ffffff;canvas.drawRoundRect(bar,dp(3f),dp(3f),p);p.color=accent
                canvas.drawRoundRect(RectF(bar.left,bar.top,bar.left+bar.width()*info.progress,bar.bottom),dp(3f),dp(3f),p)
                label(canvas,info.detail.substringAfter(" · ",""),bar.left,bar.top-dp(5f),10f,muted,bar.width())
                if(interactive&&state!=null&&state.actions and PlaybackState.ACTION_SEEK_TO!=0L){seekRect.set(bar.left,bar.top-dp(10f),bar.right,bar.bottom+dp(7f));hits.add(RectF(seekRect) to "media_seek")}
            }
            mediaButtons(canvas,controller,sampleId!=null,interactive,white,dp(8.5f)){i->
                val x=r.centerX()+(i-1)*dp(68f);RectF(x-dp(30f),r.bottom-dp(50f),x+dp(30f),r.bottom)}
            return finishPage(r.bottom)
        }

        canvas.save();canvas.clipPath(Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)})
        val pad=dp(10f);val inner=r.width()-pad*2
        if(id=="photo"&&info.art!=null){
            val b=info.art;val scale=max(r.width()/b.width,r.height()/b.height);val iw=b.width*scale;val ih=b.height*scale
            p.reset();p.isAntiAlias=true;p.isFilterBitmap=true;canvas.drawBitmap(b,null,RectF(r.centerX()-iw/2,r.centerY()-ih/2,r.centerX()+iw/2,r.centerY()+ih/2),p)
        }else{
            val small=height<dp(85f)||width<dp(120f)
            val title=StudioLocale.t(c,info.title).uppercase(java.util.Locale.getDefault())
            label(canvas,title,r.centerX(),r.top+dp(if(small)14f else 20f),if(small)8f else 10f,muted,inner,true)
            val controls=id=="music"||id=="focus"
            val art=if(id=="music")info.art else null
            val textLeft=if(art!=null&&!small)r.left+dp(57f) else r.left+pad
            val textWidth=(r.right-pad-textLeft).coerceAtLeast(dp(12f))
            if(art!=null&&!small){p.reset();p.isAntiAlias=true;p.isFilterBitmap=true;canvas.drawBitmap(art,null,RectF(r.left+pad,r.top+dp(26f),r.left+dp(48f),r.top+dp(64f)),p)}
            val valueY=r.top+dp(if(small)38f else 45f)
            label(canvas,info.value,textLeft,valueY,if(small)14f else if(controls)16f else 19f,ink,textWidth)
            if(!small)label(canvas,info.detail,textLeft,valueY+dp(16f),10f,muted,textWidth)
            if(info.progress>=0f&&height>=dp(100f)){
                val bar=RectF(r.left+pad,r.bottom-dp(if(controls)39f else 13f),r.right-pad,r.bottom-dp(if(controls)35f else 9f))
                p.reset();p.isAntiAlias=true;p.color=0x448b95a2;canvas.drawRoundRect(bar,dp(2f),dp(2f),p);p.color=accent;bar.right=bar.left+bar.width()*info.progress;canvas.drawRoundRect(bar,dp(2f),dp(2f),p)
            }
            if(controls&&height>=dp(102f)){
                val state=if(id=="music")playback else null // [BARU] No session lookup for focus.
                val cmds=if(id=="music")listOf("media_prev" to "‹", "media_play" to if(state?.state==PlaybackState.STATE_PLAYING)"Ⅱ" else "▶","media_next" to "›") else listOf("focus_start" to if(DepthStore.prefs(c).getLong("smart_focus_end",0L)>System.currentTimeMillis())"Pause" else "Start","focus_reset" to "Reset")
                val active=cmds.filter{(key,_)->if(id!="music")true else when(key){"media_prev"->state!=null&&state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS!=0L;"media_next"->state!=null&&state.actions and PlaybackState.ACTION_SKIP_TO_NEXT!=0L;else->state!=null&&state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)!=0L}}
                for((i,cmd) in active.withIndex()){
                    val cell=inner/active.size;val a=RectF(r.left+pad+i*cell,r.bottom-dp(48f),r.left+pad+(i+1)*cell,r.bottom)
                    label(canvas,cmd.second,a.centerX(),a.bottom-dp(10f),13f,ink,cell-dp(4f),true)
                    if(interactive)hits.add(a to cmd.first)
                }
            }
        }
        canvas.restore()
        return finishPage(r.bottom)
    }
}
