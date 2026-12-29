package com.lockstudio.depth

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import com.lockstudio.depth.MultiStyleDepthClockView.ClockStyle as S

// [BARU] Pure cache invalidation shared with JVM regression tests.
internal object RenderCachePolicy {
    fun changed(sameSource:Boolean,oldGeneration:Int,newGeneration:Int,oldBlur:Float,newBlur:Float)=
        !sameSource||oldGeneration!=newGeneration||oldBlur!=newBlur
}

// [BARU] Keep native font contours and fit only with an affine transform.
// Independent per-column deformation can split counters, joins and crossbars.
internal object MagazineTypography {
    data class Scale(val x:Float,val y:Float)
    fun fit(inkWidth:Float,inkHeight:Float,advance:Float,roomWidth:Float,roomHeight:Float,
            maxTall:Float):Scale {
        val fitW=roomWidth.coerceAtLeast(1f)/max(inkWidth,advance).coerceAtLeast(1f)
        val fitH=roomHeight.coerceAtLeast(1f)/inkHeight.coerceAtLeast(1f)
        val sx=min(fitW,fitH*1.06f)
        val sy=min(fitH,sx*maxTall.coerceIn(1f,1.85f))
        return Scale(sx,sy)
    }
    // [BARU] Move the complete intact run minimally toward a nearby real contour.
    // No distortion, and no motion toward a distant object or empty column.
    fun contourTranslation(height:Float,bottom:Float,subjectTop:Float?):Float {
        if(height<=0f||subjectTop==null||!subjectTop.isFinite())return 0f
        val distance=subjectTop-bottom
        if(abs(distance)>height*.24f)return 0f
        return (distance*.22f).coerceIn(-height*.035f,height*.035f)
    }
    // [BARU] Cap long-height layouts before placing date and the two numerals.
    // [BARU] Target a modest real overlap, not a clock entirely above the subject.
    fun overlapBottom(boundary:Float,top:Float,limit:Float,screenHeight:Float):Float =
        (boundary+screenHeight*.035f).coerceIn(top,limit)
    fun bottomOffset(inkBottom:Float,targetBottom:Float,inset:Float)=targetBottom-inset-inkBottom
    fun duoGap(room:Float,width:Float,spacing:Float):Float=
        min(room*(.052f+(spacing-.8f).coerceIn(0f,.7f)*.13f),width*.085f)
    fun duoRow(room:Float,width:Float,gap:Float):Float=
        min((room-gap).coerceAtLeast(2f)*.5f,width*.60f).coerceAtLeast(1f)
}
// [BARU] All 38 presets share the measured, bounded geometry below. The legacy
// renderer is replaced, but the depth store, wallpaper pipeline and security remain.
// [BARU] How the digits of a face are arranged, so Adaptive Contour can look for the right room.
internal data class ContourShape(val rows:Int,val stacked:Boolean) {
    companion object {
        fun of(style:S)=if(style in listOf(S.SAM_02,S.SAM_23,S.SAM_25,S.SAM_35))ContourShape(2,true) else ContourShape(1,false)
    }
}
internal class MultiStyleClockPainter {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val hardwareGlass=PremiumGlass()
    private val unifiedClockGlass=OpticalBackdrop() // [BARU]
    private val opticalGlass=OpticalClockGlass() // [BARU] Independent optical clock material.
    private val layerPainter=FreeClockLayers.Painter()
    private var lowPowerBefore=false
    private var lowPowerChanged=0L
    private val text=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val path=Path()
    private val bounds=RectF()
    private val fonts=HashMap<String,Typeface>()
    // [BARU] Reuse immutable formatters per locale instead of constructing them each frame.
    private val timeFormats=android.util.LruCache<String,DateTimeFormatter>(16)
    private fun formatter(pattern:String,locale:Locale):DateTimeFormatter{
        val key=pattern+"|"+locale.toLanguageTag()
        return timeFormats.get(key)?:DateTimeFormatter.ofPattern(pattern,locale).also{timeFormats.put(key,it)}
    }
    // [BARU] Compact independently authored layout recipes, one for each replacement face.
    private data class MorphFace(val font:String,val weight:Int,val recipe:String)
    private val morphFaces=listOf(
        MorphFace("serif",400,"D5;H57;M57"),
        MorphFace("sans-serif-medium",700,"D5;H52;M52"),
        MorphFace("sans-serif-medium",700,"D5;12;34"),
        MorphFace("sans-serif-black",900,"T29;D6"),
        MorphFace("serif",600,"E6;T24;D5"),
        MorphFace("serif",400,"H66;M32;D5"),
        MorphFace("sans-serif-medium",700,"T40;D5"),
        MorphFace("sans-serif-medium",800,"D5;12;34"),
        MorphFace("sans-serif-black",800,"1234;D7"),
        MorphFace("sans-serif-black",900,"H45;M45;D5"),
        MorphFace("cursive",400,"~✦;T29;E6;D5"),
        MorphFace("cursive",400,"~★;E6;T28;D5"),
        MorphFace("cursive",700,"H52;M52;E6"),
        MorphFace("cursive",400,"~hello;T39;D6"),
        MorphFace("sans-serif-condensed",700,"H39;M39;E8;D6"),
        MorphFace("cursive",400,"D6;T32;~✎"),
        MorphFace("sans-serif-condensed",900,"~NOW;T32;E5"),
        MorphFace("cursive",400,"E6;T30;~〰;D6"),
        MorphFace("cursive",600,"D5;H67;M67"),
        MorphFace("sans-serif-black",900,"~✦;H40;M40;D6"),
        MorphFace("sans-serif-medium",700,"~✿;T26;E5;~❀"),
        MorphFace("sans-serif-medium",700,"H39;M39;~♡;D6"),
        MorphFace("sans-serif-medium",700,"~✧;T26;D5"),
        MorphFace("cursive",400,"~☁;T35;D6"),
        MorphFace("sans-serif-condensed",900,"~✷;T34;D6"),
        MorphFace("sans-serif-medium",600,"T31;~〰;D6"),
        MorphFace("cursive",600,"E6;~♡;T23;D6"),
        MorphFace("sans-serif-medium",800,"A"),
        MorphFace("serif",400,"A"),
        MorphFace("sans-serif-condensed",600,"A"),
        MorphFace("sans-serif-condensed",300,"A"),
        MorphFace("serif",400,"A"),
        MorphFace("sans-serif-condensed",800,"A"),
        MorphFace("serif",400,"A"),
        MorphFace("sans-serif-condensed",700,"A"),
        MorphFace("sans-serif-medium",800,"A"),
        MorphFace("serif",700,"E4;T30;D5"),
        MorphFace("serif",900,"E15;H33,M33;D5"),
        MorphFace("serif",600,"T22,E6;D5"),
        MorphFace("serif",400,"H53;M53;D5"),
        MorphFace("serif",500,"D5;T31"),
        MorphFace("serif",900,"H41,M20;D6"),
        MorphFace("serif",400,"H52;E3;M52;D5"),
        MorphFace("serif",400,"T43;E4;D4"),
        MorphFace("sans-serif-condensed",600,"D5;H46;M46"),
        MorphFace("sans-serif-condensed",600,"D5;T31"),
        MorphFace("sans-serif-condensed",500,"D5;T33"),
        MorphFace("sans-serif-black",800,"T28;D5"),
        MorphFace("sans-serif-condensed",200,"H65;M65;D5"),
        MorphFace("sans-serif-black",900,"D5;H50;M50"),
        MorphFace("sans-serif-condensed",800,"D5;H43;M43"),
        MorphFace("sans-serif-condensed",400,"H60;M60;D5"),
        MorphFace("sans-serif-medium",900,"D5;H41;M41"),
        MorphFace("sans-serif-condensed",500,"H68;M68;D5"),
        MorphFace("sans-serif-black",900,"12;34;D5"),
        MorphFace("sans-serif-condensed",700,"D5;12;34"),
        MorphFace("sans-serif-condensed",700,"D5;H32,M32"),
        MorphFace("sans-serif-black",800,"H14,D5;M48"),
        MorphFace("sans-serif-condensed",900,"E21;T25;D5"),
        MorphFace("sans-serif-condensed",600,"N31,E8;T18"),
        MorphFace("sans-serif-condensed",600,"12;34;D5"),
        MorphFace("sans-serif-condensed",800,"H81;M41;D5"),
        MorphFace("sans-serif-condensed",800,"H31,M31;D5"),
        MorphFace("sans-serif-condensed",700,"1;2;3;4;D5"),
        MorphFace("sans-serif-black",800,"D5;12;34"),
        MorphFace("sans-serif-condensed",400,"D5;H37;M37"),
        MorphFace("monospace",400,"D5;T23"),
        MorphFace("sans-serif-condensed",800,"H31,E20;M31,N20;D5"),
        MorphFace("sans-serif-condensed",900,"H51;D4;M51"),
        MorphFace("monospace",400,"T29;D5"),
        MorphFace("monospace",800,"D5;H55;M55"),
        MorphFace("monospace",900,"T29;D5"),
        MorphFace("monospace",400,"T23;D5"),
        MorphFace("monospace",500,"~TIME;T21;D5"),
        MorphFace("monospace",700,"T15;D4"),
        MorphFace("monospace",400,"D5;T23"),
        MorphFace("monospace",900,"H50;M50;D6"),
        MorphFace("sans-serif-condensed",300,"D4;T90"),
        MorphFace("sans-serif-condensed",700,"W20;Q13;D5"),
        MorphFace("serif",400,"~ABOUT;W20;D5"),
        MorphFace("sans-serif-condensed",600,"F9;D5"),
        MorphFace("sans-serif-condensed",900,"E4;W22;Q13"),
        MorphFace("monospace",500,"F7;D5"),
        MorphFace("cursive",600,"F13;E7"),
        MorphFace("serif",600,"W17;M30;D5"),
        MorphFace("sans-serif-condensed",800,"W12;Q8;D4")
    )
    private var sampledBitmap:Bitmap?=null
    private var sampledGeneration=-1
    private var frosted:Bitmap?=null
    private var sampleLuma=0.4f
    private var sampledBlur=-1f
    // [BARU] Contrast uses the actual portrait/spatial/filter shown on screen.
    private var lumaSource:Bitmap?=null
    private var lumaGeneration=-1
    private var lumaFilterCached:ColorFilter?=null
    private var displayedLumaProxy:Bitmap?=null
    private var gifRevision=-1L
    private var movie:Movie?=null
    private var gifStarted=0L
    private val gifPlayer=GifFramePlayer()
    private var start=0L
    private var lastDraw=0L
    private var oldTime=""
    private var currentTime=""
    private var changedAt=0L
    var animating=false
        private set

    // [BARU] Release renderer-owned proxies and source references when the
    // preview, wallpaper engine or lockscreen view is detached.
    fun release(){
        sampledBitmap=null;sampledGeneration=-1;frosted=null;sampledBlur=-1f
        lumaSource=null;lumaGeneration=-1;lumaFilterCached=null;displayedLumaProxy=null
        gifRevision=-1L;movie=null;gifPlayer.release()
        readabilityRegion.setEmpty();depthInk.clear();animating=false
    }

    // [BARU] Measured clock ink bounds for depth protection.
    val readabilityRegion=RectF()
    val depthInk=ArrayList<Path>(8) // [BARU] Exact numeric ink for depth guard.
    private val glyphFitMatrix=Matrix()
    private val depthTransform=Matrix() // [BARU] Match global clock transforms for ink guard.
    private val inkScratch=RectF()
    // [BARU] Magazine uses the original Android glyph path. Do not flatten or
    // reconstruct contours: preserve the font's original joins and counters.
    fun draw(canvas:Canvas, context:Context,w:Float,h:Float,sampleStyle:S?=null,
             contour:SubjectContour?=null,background:Bitmap?=null,themeOverride:String?=null,animate:Boolean=false,parallaxX:Float=0f,parallaxY:Float=0f,sampleClockConfig:ClockConfig?=null, fittedClock:RectF?=null,
             opticalBackground:Bitmap?=background,opticalCrop:RectF?=null,foregroundCrop:RectF?=null,
             magazineProfile:MagazineContourLayout?=null,lumaFilter:ColorFilter?=null,notificationCountOverride:Int?=null) { // [BARU]
        animating=false
        readabilityRegion.setEmpty();depthInk.clear() // [BARU]
        if(w<=0f||h<=0f) return
        val cfg=sampleClockConfig?:ClockConfig.read(context,sampleStyle,themeOverride)
        val prefs=DepthStore.prefs(context)
        val style=cfg.preset
        val now=ZonedDateTime.now(cfg.primaryZone)
        val fmt=if(cfg.is24)"HH:mm" else "h:mm"
        val time=now.format(formatter(fmt,Locale.getDefault()))
        val date=now.format(formatter("EEE, d MMMM",Locale.getDefault()))
        val hours=time.substringBefore(':')
        val minutes=time.substringAfter(':')
        val ms=SystemClock.uptimeMillis()
        if(cfg.lowPower!=lowPowerBefore){lowPowerBefore=cfg.lowPower;lowPowerChanged=ms}
        if(ms-lastDraw>2500L||start==0L) start=ms
        lastDraw=ms
        if(time!=currentTime){oldTime=currentTime;currentTime=time;changedAt=ms}
        val motion=animate&&cfg.motion&&!cfg.lowPower&&ValueAnimator.areAnimatorsEnabled()
        val motionName=cfg.animation
        val wake=((ms-start)*cfg.speed/450f).coerceIn(0f,1f)
        val change=((ms-changedAt)*cfg.speed/420f).coerceIn(0f,1f)
        if(motion && ((motionName in listOf("fade","spring","shimmer")&&wake<1f) ||
            (motionName in listOf("flip","roll","morph")&&change<1f&&oldTime.isNotEmpty()) ||
            motionName=="breathe")) animating=true

        // Sample a bounded wallpaper proxy once per image; no full-resolution per-frame reads.
        val backgroundGeneration=if(background==null||background.isRecycled)-1 else background.generationId
        if(RenderCachePolicy.changed(background===sampledBitmap,sampledGeneration,backgroundGeneration,sampledBlur,cfg.glassBlur)){
            sampledBitmap=background;sampledGeneration=backgroundGeneration
            sampledBlur=cfg.glassBlur;frosted=null;sampleLuma=0.4f
            if(background!=null&&!background.isRecycled) try {
                val source=if(background.config==Bitmap.Config.HARDWARE) background.copy(Bitmap.Config.ARGB_8888,false) else background
                if(source!=null){
                    val bw=(120f-cfg.glassBlur*3f).roundToInt().coerceIn(24,120)
                    val bh=(bw.toFloat()*source.height/source.width).roundToInt().coerceIn(24,300)
                    frosted=Bitmap.createScaledBitmap(source,bw,bh,true)
                    if(source!==background&&source!==frosted) source.recycle()
                    val proxy=frosted
                    if(proxy!=null){
                        val c=proxy.getPixel(proxy.width/2,(proxy.height*0.25f).toInt().coerceIn(0,proxy.height-1))
                        sampleLuma=(Color.red(c)*0.2126f+Color.green(c)*0.7152f+Color.blue(c)*0.0722f)/255f
                    }
                }
            } catch(_:Exception){frosted=null}
        }
        // [BARU] Cache a separate, tiny filtered proxy for color decisions.
        // This never changes the saved wallpaper, foreground matte or clock material.
        val analysisSource=opticalBackground?:background
        val generation=if(analysisSource==null||analysisSource.isRecycled)-1 else analysisSource.generationId
        if(analysisSource!==lumaSource||generation!=lumaGeneration||lumaFilter!==lumaFilterCached){
            lumaSource=analysisSource;lumaGeneration=generation;lumaFilterCached=lumaFilter
            displayedLumaProxy=null
            if(analysisSource!=null&&!analysisSource.isRecycled)runCatching{
                val cpu=if(analysisSource.config==Bitmap.Config.HARDWARE)analysisSource.copy(Bitmap.Config.ARGB_8888,false) else analysisSource
                if(cpu!=null)try{
                    val proxy=Bitmap.createBitmap(48,96,Bitmap.Config.ARGB_8888)
                    Canvas(proxy).drawBitmap(cpu,null,RectF(0f,0f,48f,96f),Paint(Paint.FILTER_BITMAP_FLAG).apply{colorFilter=lumaFilter})
                    displayedLumaProxy=proxy
                }finally{if(cpu!==analysisSource)cpu.recycle()}
            }
        }
        // [BARU] Sample the displayed clock area instead of one fixed wallpaper point.
        val localLuma=HyperFusion.luma(displayedLumaProxy?:frosted, opticalCrop, fittedClock?:RectF(w*.12f,h*(cfg.y-.12f).coerceAtLeast(.08f),w*.88f,h*(cfg.y+.12f).coerceAtMost(.75f)),w,h)?:sampleLuma
        val captionProxy=displayedLumaProxy?:frosted
        val light=when(cfg.theme){"light"->true;"dark"->false;else->if(background!=null)localLuma>0.52f else StudioAppearance.light(context)}
        val primary=if(cfg.adaptiveColor || cfg.theme!="auto") if(light)0xff17181c.toInt() else 0xfff5f5f7.toInt() else cfg.color
        val secondary=cfg.quiet?:if(light)0xff575b65.toInt() else 0xffc8cbd5.toInt()
        val accent=if(cfg.theme=="light")0xff4268a8.toInt() else cfg.accent
        // [BARU] Resolve once per frame so every glyph gets the same material.
        val selectedMaterial=if(cfg.gradient)"gradient" else when(val v=cfg.materialOverride?:prefs.getString("master_material","preset")){
            "outline","solid","metallic","ribbon","gradient",in ClockMaterials.added->v // [BARU]
            else->"preset"
        }
        val digitLooks=if(cfg.materialOverride==null)DigitLooks.read(prefs,MultiStyleDepthClockView.depthMode(prefs)) else null // [BARU]
        val digitsSeen=IntArray(3) // [BARU] Faces that draw the time digit by digit are counted per role.
        val clockOpacity=if(cfg.materialOverride==null)prefs.getInt("clock_opacity",100).coerceIn(20,100) else 100 // [BARU]
        val follow=cfg.depth&&MultiStyleDepthClockView.depthMode(prefs)==MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE
        // [BARU] Manual geometry is never silently re-fitted. Only Magazine Auto Fit
        // uses independent native glyph outlines and the real screen-space matte.
        val magazineAuto=follow&&prefs.getBoolean("magazine_auto_fit",true)&&magazineProfile!=null
        val shared=if(magazineAuto&&fittedClock!=null)magazineProfile?.clear else null // [BARU] Lowest line that all digits can reach.
        val adaptiveTall=MultiStyleDepthClockView.depthMode(prefs)==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL
        // [BARU] Use the same measured region as the lockscreen widget allocation.
        val morph=style.name.startsWith("XM_")
        val graffiti=style.collection==MultiStyleDepthClockView.Collection.GRAFFITI // [BARU]
        val ios=style.adjustable // [BARU]
        val morphBox=if(morph)fittedClock?:(if(adaptiveTall&&style.collection!=MultiStyleDepthClockView.Collection.ANALOG)FreeClockLayers.iosRegion(context,w,h,cfg,notificationCountOverride) else FreeClockLayers.morphRegion(context,w,h,cfg,notificationCountOverride)) else if(ios)fittedClock?:FreeClockLayers.iosRegion(context,w,h,cfg,notificationCountOverride) else null // [BARU] XM also honors auto fit.
        val safeTop=morphBox?.top?:h*0.095f
        val safeBottom=morphBox?.bottom?:FreeClockLayers.region(context,w,h,cfg,notificationCountOverride).bottom
        val left=morphBox?.left?:w*0.055f; val right=morphBox?.right?:w*0.945f
        val maxWidth=right-left
        val cx=morphBox?.centerX()?:ClockBalance.center(w*cfg.x,w).coerceIn(left+w*0.12f,right-w*0.12f)
        val wide=morphBox?.width()?:min(maxWidth,2f*min(cx-left,right-cx)).coerceAtLeast(w*0.20f)
        val maxH=(safeBottom-safeTop).coerceAtLeast(if(morphBox!=null)1f else h*0.1f) // [BARU] Respect the exact fitted height.
        val center=morphBox?.centerY()?:(h*cfg.y).coerceIn(safeTop+maxH*0.34f,safeBottom-maxH*0.34f)
        val subject=contour?.screenHeight(cx/w,w,h,foregroundCrop)
        val adjusted=if(!morph&&!follow&&(style==S.SAM_03||style==S.IOS_09)&&subject!=null) // [BARU] Magazine uses its own allocation.
            min(center,(subject*h+maxH*0.12f).coerceIn(safeTop+maxH*0.28f,safeBottom-maxH*0.28f)) else center
        val region=RectF(cx-wide/2f,safeTop,cx+wide/2f,safeBottom)
        // [BARU] No extra clipping allowance is needed for per-column stretching.
        // The mask supplies the depth effect while the original clock stays intact.
        val size=cfg.size
        val density=context.resources.displayMetrics.density
        val contrastScrim=(light&&localLuma<0.44f)||(!light&&localLuma>0.65f) // [BARU] Use actual fitted-clock luma.
        if(contrastScrim&&background!=null){
            paint.reset();paint.isAntiAlias=true
            paint.shader=LinearGradient(0f,safeTop-maxH*0.14f,0f,safeBottom+maxH*0.14f,
                intArrayOf(Color.TRANSPARENT,if(light)0x99ffffff.toInt() else 0x99000000.toInt(),Color.TRANSPARENT),
                null,Shader.TileMode.CLAMP)
            canvas.drawRect(0f,(safeTop-maxH*0.14f).coerceAtLeast(0f),w,safeBottom+maxH*0.14f,paint);paint.shader=null
        }
        canvas.save()
        // [BARU] Digits the user moved may leave the usual clock box, but never the screen.
        if(cfg.materialOverride==null&&DigitLooks.read(prefs,MultiStyleDepthClockView.depthMode(prefs))!=null)canvas.clipRect(0f,0f,w,h)
        else canvas.clipRect(left,safeTop,right,safeBottom) // [BARU] Keep the real clock inside its allocation.
        // [BARU] Subtle sensor offset and minute-based pixel shifting for the optional dim mode.
        depthTransform.reset()
        val phase=(System.currentTimeMillis()/60000L%9L).toInt()
        val depthX=if(cfg.lowPower)(phase%3-1)*density else parallaxX.coerceIn(-w*0.02f,w*0.02f)
        val depthY=if(cfg.lowPower)(phase/3-1)*density else parallaxY.coerceIn(-maxH*0.04f,maxH*0.04f)
        canvas.translate(depthX,depthY);depthTransform.setTranslate(depthX,depthY)
        if(cfg.rotation!=0f){canvas.rotate(cfg.rotation,cx,adjusted);depthTransform.preRotate(cfg.rotation,cx,adjusted)} // [BARU]
        // [BARU] Optional 3D perspective, using Android Camera/Matrix rather than SystemUI hooks.
        if(style.name.startsWith("XM_")){
            val tx=prefs.getInt("xmorph_tilt_x",0).coerceIn(-35,35).toFloat()
            val ty=prefs.getInt("xmorph_tilt_y",0).coerceIn(-35,35).toFloat()
            if(tx!=0f||ty!=0f){
                val camera=android.graphics.Camera()
                val matrix=Matrix()
                camera.save();camera.setLocation(0f,0f,-16f)
                camera.rotateX(tx);camera.rotateY(ty);camera.getMatrix(matrix);camera.restore()
                matrix.preTranslate(-cx,-adjusted);matrix.postTranslate(cx,adjusted)
                canvas.concat(matrix);depthTransform.preConcat(matrix) // [BARU]
            }
        }
        if(motion&&motionName=="spring"&&wake<1f){
            val spring=1f-0.08f*exp(-6f*wake)*cos(10f*wake)
            canvas.scale(spring,spring,cx,adjusted);depthTransform.preScale(spring,spring,cx,adjusted) // [BARU]
        }
        val dimProgress=((ms-lowPowerChanged)/300f).coerceIn(0f,1f)
        val dimMotion=animate&&ValueAnimator.areAnimatorsEnabled()&&lowPowerChanged>0L&&dimProgress<1f
        if(dimMotion)animating=true
        val alpha=if(cfg.lowPower)if(dimMotion)1f-0.45f*dimProgress else 0.55f else if(dimMotion)0.55f+0.45f*dimProgress else if(motion&&motionName=="fade")wake else if(motion&&motionName=="breathe")
            0.87f+0.13f*cos(ms/2400.0*2.0*Math.PI).toFloat() else 1f
        val layer=if(alpha<0.999f)canvas.saveLayerAlpha(region,(alpha*255).toInt().coerceIn(0,255)) else -1
        fun typeface(f:String,weight:Int):Typeface {
            val name=if(cfg.font=="preset") f else cfg.font
            val bold=if(cfg.weight==0)weight else cfg.weight
            val key="$name:$bold"
            return fonts.getOrPut(key){Typeface.create(Typeface.create(name,Typeface.NORMAL),bold.coerceIn(100,900),false)}
        }
        fun setupText(font:String,weight:Int,color:Int,px:Float,width:Float=1f) {
            text.reset(); text.isAntiAlias=true;text.isSubpixelText=true;text.typeface=typeface(font,weight)
            if(ios)text.fontFeatureSettings="'tnum' 1" // [BARU]
            text.textSize=px.coerceAtLeast(1f);text.textScaleX=(width*(if(ios)1f else cfg.width)).coerceIn(0.55f,1.3f)
            text.color=color;text.textAlign=Paint.Align.LEFT
        }
        fun caption(value:String,x:Float,y:Float,maxW:Float=wide,px:Float=w*0.035f,color:Int=secondary,font:String="sans-serif-medium",weight:Int=500){
            setupText(font,weight,color,px)
            val m=text.measureText(value);if(m>maxW&&m>0f)text.textSize*=maxW/m
            val b=y-(text.ascent()+text.descent())/2f
            val tw=text.measureText(value)
            // The date may lie on a darker or brighter part of the picture than the digits.
            if(color==secondary&&background!=null&&cfg.theme=="auto"&&captionProxy!=null)
                HyperFusion.luma(captionProxy,opticalCrop,RectF(x-tw/2f,b+text.ascent(),x+tw/2f,b+text.descent()),w,h)?.let{ground->
                    val tone=CaptionInk.on(color,ground)
                    text.color=tone
                    if(tone!=color)text.setShadowLayer(px*.22f,0f,0f,if(ground>.5f)0x99ffffff.toInt() else 0x99000000.toInt())
                }
            canvas.drawText(value,x-tw/2f,b,text)
            text.clearShadowLayer()
            inkScratch.set(x-tw/2f,b+text.ascent(),x+tw/2f,b+text.descent())
            readabilityRegion.union(inkScratch) // [BARU]
        }
        fun fillRect(rect:RectF,color:Int,r:Float=0f){paint.reset();paint.isAntiAlias=true;paint.color=color;canvas.drawRoundRect(rect,r,r,paint)}
        fun line(x1:Float,y1:Float,x2:Float,y2:Float,color:Int,thick:Float){paint.reset();paint.isAntiAlias=true;paint.color=color;paint.strokeWidth=thick;paint.strokeCap=Paint.Cap.ROUND;canvas.drawLine(x1,y1,x2,y2,paint)}
        fun glyph(value:String,x:Float,y:Float,mw:Float,mh:Float,font:String="sans-serif",weight:Int=500,
                  px:Float=w*0.28f,col:Int=primary,width:Float=1f,vertical:Float=1f,material:Int=0,
                  tracking:Float=0f,alignLeft:Boolean=false,followGlyphs:Boolean=false,toneRole:Int=0,anchorBottom:Boolean=false,
                  contourBottom:Float?=null) { // [BARU] A last row may reach further down than its own cell.
            if(value.isEmpty()||mw<=1f||mh<=1f)return
            setupText(font,weight,col,px*(if(morph)1f else size),width)
            // [BARU] New faces never use negative tracking that merges adjacent glyph outlines.
            val spacing=(tracking+cfg.tracking).coerceIn(if(follow||adaptiveTall||style==S.SAM_03||style.name.startsWith("XM_"))0.025f else -0.02f,0.16f)*text.textSize // [BARU] Keep the glyphs apart.
            val widthMeasured=text.measureText(value)+max(0,value.length-1)*spacing
            if(widthMeasured<=0f)return
            val fit=min(1f,mw/widthMeasured)
            text.textSize*=fit
            val gap=spacing*fit
            val total=text.measureText(value)+max(0,value.length-1)*gap
            path.reset()
            val splitTone=cfg.dualTone&&!graffiti&&value==time // [BARU]
            val minuteInk=if(splitTone)Path() else null
            // [BARU] Every numeric run preserves its native vector contour.
            val numericRun=value.any{it.isDigit()}&&value.all{it.isDigit()||it==':'}
            val sculpture=style.sculptureEdition&&numericRun // [BARU] Monoline outlines rebuilt after each fit.
            val vectorArt=style.artisticEdition&&numericRun // [BARU] Dedicated clock-only custom numerals.
            val preserveShape=numericRun&&(follow||adaptiveTall||style==S.SAM_03||style.adaptiveEdition) // [BARU] Keep native digit shapes in Standard too.
            // [BARU] One intact native path per digit, with its semantic colour role.
            val ownDigits=digitLooks!=null&&numericRun&&(value==time||toneRole in 1..2) // [BARU]
            val contourParts=if((magazineAuto&&numericRun)||sculpture||ownDigits)mutableListOf<Triple<Char,Boolean,Path>>() else null // [BARU] Sculptures retain per-digit final bounds in all three modes.
            var sculptureSlot=0
            path.fillType=Path.FillType.WINDING
            var afterColon=false
            // [BARU] Two independent circular colon dots, even for a very tall clock.
            val splitColon=preserveShape&&value.count{it==':'}==1
            var colonX=0f
            var xx=if(alignLeft)x-mw/2f else x-total/2f
            // Whole glyph-run if no tracking/contour, otherwise individually measured advances.
            // [BARU] The manual curve is applied even without a detected subject.
            val curve=prefs.getInt("clock_curve",0).coerceIn(-20,20)/20f // [BARU] Tall respects the manual curve.
            if(!vectorArt&&contourParts==null&&!splitTone&&!splitColon&&abs(gap)<0.01f&&!followGlyphs&&abs(curve)<0.001f) text.getTextPath(value,0,value.length,xx,0f,path)
            else for(ch in value){
                val str=ch.toString()
                val advance=text.measureText(str)
                val subjectOffset=if(!preserveShape&&followGlyphs&&subject!=null) ((contour?.screenHeight((xx+advance/2f)/w,w,h,foregroundCrop)?:subject)-subject)*h*0.50f else 0f
                val normalized=((xx+advance/2f-x)/(mw*0.5f).coerceAtLeast(1f)).coerceIn(-1f,1f)
                // [BARU] Respect the manual curve slider without tearing a numeral.
                val arc=curve*(if(preserveShape)text.textSize*.075f else mh*.24f)*normalized*normalized // [BARU] Subtle intact baseline.
                if(ch==':')afterColon=true
                if(splitColon&&ch==':'){colonX=xx+advance/2f;xx+=advance+gap;continue}
                val baseline=(subjectOffset+arc).coerceIn(-mh*0.28f,mh*0.28f)
                // [BARU] Sculpted outlines are complete closed ink paths before fitting, not an overlay.
                val artwork=when{
                    sculpture&&ch.isDigit()->SculptedDigitPaths.initial(style,ch,sculptureSlot++,xx,baseline,advance,text.textSize,cfg.weight)
                    vectorArt&&ch.isDigit()->ArtisticDigitPaths.digit(style,ch,xx,baseline,advance,text.textSize,cfg.weight)
                    else->null
                } // [BARU] Sculpture-specific normalized monoline geometry.
                val part=artwork?:Path().apply{text.getTextPath(str,0,str.length,xx,baseline,this)}
                // [BARU] The tangent visibly bends two-digit rows too, where a
                // symmetric baseline offset alone would cancel after centering.
                if(!sculpture&&(morph||preserveShape)&&value.length>1&&abs(curve)>0.001f){ // [BARU] Sculptures apply rotation after rebuilding their stroke.
                    // [BARU] Rotate the complete glyph only: visible manual curve without splitting its contour.
                    val bend=Matrix();bend.setRotate(curve*normalized*(if(preserveShape)7f else 10f),xx+advance/2f,0f);part.transform(bend)
                }
                if(afterColon&&ch.isDigit())minuteInk?.addPath(part) // [BARU]
                if(!part.isEmpty)contourParts?.add(Triple(ch,afterColon&&ch.isDigit(),part)) // [BARU]
                // [BARU] Native winding paths with positive tracking preserve bowls, stems
                // and joins (8, 4, 6, 9). No PathMeasure polyline replacement.
                if(preserveShape)path.addPath(part)
                else if(path.isEmpty)path.set(part) else if(!path.op(part,Path.Op.UNION))path.addPath(part)
                xx+=advance+gap
            }
            // [BARU] Distinct graffiti silhouettes; modify before measuring and fitting.
            if(graffiti){
                val skew=when(style){S.XM_87->-.24f;S.XM_89->-.13f;S.XM_90->-.20f;S.XM_91->-.16f;S.XM_92->-.11f;else->0f}
                if(skew!=0f){val slant=Matrix();slant.setSkew(skew,0f);path.transform(slant);contourParts?.forEach{it.third.transform(slant)}} // [BARU]
                if(style==S.XM_88){
                    val rounding=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.style=Paint.Style.FILL_AND_STROKE;strokeJoin=Paint.Join.ROUND;strokeWidth=text.textSize*.052f}
                    val rounded=Path();if(rounding.getFillPath(path,rounded))path.set(rounded)
                    contourParts?.forEach{part->val roundedPart=Path();if(rounding.getFillPath(part.third,roundedPart))part.third.set(roundedPart)} // [BARU]
                }
            }
            path.computeBounds(bounds,true)
            if(bounds.isEmpty)return
            // [BARU] Fit ink bounds on both axes, including italic overhang and glass stroke.
            val isMorph=style.name.startsWith("XM_")
            val inset=max(1f,w*(if(isMorph)0.008f else 0.002f))
            val safeW=(mw-inset*2).coerceAtLeast(1f)
            val safeH=(mh-inset*2).coerceAtLeast(1f)
            // [BARU] Use one bounded affine transform, never fill an arbitrarily tall
            // box by independently stretching the height of a narrow font.
            val aspect=when{
                follow&&style==S.SAM_03->1.48f
                follow->1.12f
                adaptiveTall->1.78f
                style.adaptiveEdition->1.07f // [BARU] Natural proportions in Standard Depth.
                else->1.58f
            }
            val fitted=if(preserveShape)MagazineTypography.fit(bounds.width(),bounds.height(),total,safeW,safeH,aspect) else null
            val sy=fitted?.y?:if(ios||graffiti||(morph&&adaptiveTall&&style.collection!=MultiStyleDepthClockView.Collection.ANALOG))safeH/bounds.height().coerceAtLeast(1f) else min((vertical*(if(morph)1f else cfg.stretch/1.25f)).coerceIn(0.75f,1.85f),safeH/bounds.height().coerceAtLeast(1f))
            val sx=fitted?.x?:if(ios||graffiti)safeW/bounds.width().coerceAtLeast(1f) else min(1f,safeW/bounds.width().coerceAtLeast(1f))
            // [BARU] Re-anchor scaled ink for every face, not just iOS/XMorph.
            glyphFitMatrix.setScale(sx,sy);path.transform(glyphFitMatrix);minuteInk?.transform(glyphFitMatrix)
            contourParts?.forEach{it.third.transform(glyphFitMatrix)} // [BARU]
            path.computeBounds(bounds,true)
            val offsetX=if(alignLeft&&!ios&&!isMorph)x-mw/2f+inset-bounds.left else x-bounds.centerX()
            // [BARU] Anchor to the lower edge after native aspect fitting. A tall
            // box may be much taller than intact digits; never leave ink at its top.
            val baseOffset=if(anchorBottom)MagazineTypography.bottomOffset(bounds.bottom,y+mh/2f,inset) else y-bounds.centerY()
            val offsetY=baseOffset // [BARU] No whole-run centre-contour translation.
            val runCenterY=bounds.centerY()+offsetY
            val runHeight=bounds.height()
            minuteInk?.offset(offsetX,offsetY)
            path.offset(offsetX,offsetY)
            contourParts?.forEach{it.third.offset(offsetX,offsetY)} // [BARU]
            if(splitColon){
                val radius=min(safeW*.018f,runHeight*.045f).coerceAtLeast(.5f)
                val dotX=colonX*sx+offsetX
                val dots=Path().apply{
                    addCircle(dotX,runCenterY-runHeight*.19f,radius,Path.Direction.CW)
                    addCircle(dotX,runCenterY+runHeight*.19f,radius,Path.Direction.CW)
                }
                path.addPath(dots)
                contourParts?.add(Triple(':',false,dots)) // [BARU] Colon remains circular.
            }
            path.computeBounds(bounds,true)
            // [BARU] Keep the complete final glyph run within the clock allocation.
            val roomW=(right-left-2*inset).coerceAtLeast(1f)
            val roomH=(safeBottom-safeTop-2*inset).coerceAtLeast(1f)
            val finalScale=min(1f,min(roomW/bounds.width().coerceAtLeast(1f),roomH/bounds.height().coerceAtLeast(1f)))
            if(finalScale<1f){
                glyphFitMatrix.setScale(finalScale,finalScale,bounds.centerX(),bounds.centerY())
                path.transform(glyphFitMatrix);minuteInk?.transform(glyphFitMatrix)
                contourParts?.forEach{it.third.transform(glyphFitMatrix)} // [BARU]
                path.computeBounds(bounds,true)
            }
            val dx=when{bounds.left<left+inset->left+inset-bounds.left;bounds.right>right-inset->right-inset-bounds.right;else->0f}
            val rolling=style==S.SAM_12&&motion&&motionName=="roll"&&change<1f
            val dy=if(rolling)0f else when{bounds.top<safeTop+inset->safeTop+inset-bounds.top;bounds.bottom>safeBottom-inset->safeBottom-inset-bounds.bottom;else->0f}
            path.offset(dx,dy);minuteInk?.offset(dx,dy);path.computeBounds(bounds,true)
            // [BARU] Fit each entire digit to its own available wallpaper column.
            // This preserves counters/joins and all existing material paths,
            // unlike a per-pixel warp or the old single-height approximation.
            if(sculpture)contourParts?.forEach{it.third.offset(dx,dy)} // [BARU] Shared final screen coordinates even without a foreground profile.
            val floors=HashMap<Path,MagazineContourLayout.Floor>() // [BARU]
            if(magazineAuto&&contourParts!=null&&magazineProfile!=null&&contourParts.isNotEmpty()&&!rolling){
                if(!sculpture)contourParts.forEach{it.third.offset(dx,dy)}
                val rowTop=max(safeTop+inset,y-mh*.5f+inset)
                val rowBottom=min(safeBottom,contourBottom?:y+mh*.5f)-inset
                val inkBounds=RectF()
                val fittedDigits=mutableListOf<Pair<Float,Float>>() // Centre across, and height.
                var changed=false
                // [BARU] One top line for the whole row; every digit then fills its own room below it.
                val digitWidth=contourParts.filter{it.first.isDigit()}.maxOfOrNull{it.third.computeBounds(inkBounds,true);inkBounds.width()}?.coerceAtLeast(mw/value.length*.85f)?:0f
                val lowest=min(rowBottom,rowTop+digitWidth*MagazineContourLayout.MOST)
                for((ch,_,part) in contourParts){
                    if(!ch.isDigit())continue
                    part.computeBounds(inkBounds,true)
                    if(inkBounds.isEmpty)continue
                    val floor=magazineProfile.floor(inkBounds.left,inkBounds.right,rowTop,lowest)?:continue
                    if(sculpture){
                        // The stroke is redrawn below at this height, then led down to the outline.
                        val room=max(floor.min-rowTop,inkBounds.height()*.3f)
                        glyphFitMatrix.setScale(1f,room/inkBounds.height(),0f,inkBounds.top)
                        glyphFitMatrix.postTranslate(0f,rowTop-inkBounds.top)
                        part.transform(glyphFitMatrix)
                        floors[part]=floor
                    }else{
                        val fitted=ContourGlyph.fit(part,rowTop,floor)
                        if(fitted!=null)part.set(fitted) else part.offset(0f,rowTop-inkBounds.top)
                    }
                    part.computeBounds(inkBounds,true)
                    changed=true
                    fittedDigits.add(inkBounds.centerX() to inkBounds.height())
                }
                if(changed){
                    path.reset();minuteInk?.reset()
                    for((ch,isMinute,part) in contourParts){
                        if(ch==':'&&fittedDigits.isNotEmpty()){
                            part.computeBounds(inkBounds,true)
                            val beside=listOfNotNull(fittedDigits.filter{it.first<inkBounds.centerX()}.maxByOrNull{it.first},
                                fittedDigits.filter{it.first>inkBounds.centerX()}.minByOrNull{it.first}).minOf{it.second}
                            val under=magazineProfile.floor(inkBounds.left,inkBounds.right,rowTop,lowest)?.min?:lowest
                            // Level with the shorter neighbour, and always above the subject.
                            val middle=min(rowTop+beside*.5f,under-inkBounds.height()*.5f).coerceAtLeast(rowTop+inkBounds.height()*.5f)
                            part.offset(0f,middle-inkBounds.centerY())
                        }
                        path.addPath(part)
                        if(isMinute)minuteInk?.addPath(part)
                    }
                    path.computeBounds(bounds,true)
                }
            }
            // [BARU] Re-stroke each sculpture spine at its independently fitted screen-space size.
            // No affine stretch of the stroke itself: width stays uniform across all digits,
            // even when one digit stops at an earlier contour than its neighbours.
            if(sculpture&&contourParts!=null){
                val digitBoxes=contourParts.filter{it.first.isDigit()}.map{part->
                    RectF().also{part.third.computeBounds(it,true)}
                }.filter{!it.isEmpty}
                if(digitBoxes.isNotEmpty()){
                    val stroke=SculptedDigitPaths.strokeWidth(style,digitBoxes.minOf{it.width()},digitBoxes.minOf{it.height()},cfg.weight)
                    path.reset();minuteInk?.reset()
                    val cell=RectF()
                    for((ch,isMinute,part) in contourParts){
                        part.computeBounds(cell,true)
                        val normalized=((cell.centerX()-x)/(mw*.5f).coerceAtLeast(1f)).coerceIn(-1f,1f)
                        val rebuilt=if(ch==':')SculptedDigitPaths.colon(cell,stroke)
                            else SculptedDigitPaths.outline(style,ch,cell,stroke,curve*normalized*7f)
                        val ink=(rebuilt?:part).let{shape->floors[part]?.let{ContourGlyph.fit(shape,cell.top,it)}?:shape}
                        path.addPath(ink)
                        if(isMinute)minuteInk?.addPath(ink)
                        if(ownDigits)part.set(ink) // [BARU]
                    }
                    path.computeBounds(bounds,true)
                }
            }
            // [BARU] The user's own changes to single digits come after every automatic fit, so the fit
            // never takes them back. The depth mask below sees the changed shapes.
            val apart=if(ownDigits&&contourParts!=null)mutableListOf<Pair<DigitLook,Path>>() else null
            if(apart!=null&&contourParts!=null&&digitLooks!=null){
                if(!sculpture&&!(magazineAuto&&!rolling&&magazineProfile!=null))contourParts.forEach{it.third.offset(dx,dy)}
                path.reset();path.fillType=Path.FillType.WINDING;minuteInk?.reset()
                for((ch,isMinute,part) in contourParts){
                    if(ch.isDigit()){
                        val minutes=isMinute||toneRole==2
                        val role=if(minutes)2 else 1
                        val look=digitLooks[DigitLooks.place(minutes,digitsSeen[role]++,if(toneRole==1&&value.length==2)2 else hours.length)]
                        if(!look.plain)DigitLooks.shape(part,look,w)
                        if(look.ownInk){apart.add(look to part);continue}
                    }
                    path.addPath(part)
                    if(isMinute)minuteInk?.addPath(part)
                }
                path.computeBounds(bounds,true)
                apart.forEach{(_,part)->val box=RectF();part.computeBounds(box,true);if(bounds.isEmpty)bounds.set(box) else bounds.union(box)}
            }
            // [BARU] The renderer still uses the real foreground alpha mask for depth occlusion.
            // [BARU] Paint drips attach to real glyph pixels instead of floating below text.
            if(graffiti&&style==S.XM_89&&!cfg.lowPower){
                val b=RectF(bounds)
                val clip=Region(b.left.toInt()-2,b.top.toInt()-2,b.right.toInt()+3,b.bottom.toInt()+3)
                val inkRegion=Region();inkRegion.setPath(path,clip)
                val drops=Path()
                for(j in 0..8){
                    val xx=b.left+b.width()*(j+.52f)/9f
                    var yy=b.bottom.toInt()
                    while(yy>b.top.toInt()&&!inkRegion.contains(xx.toInt(),yy))yy--
                    if(yy<=b.top.toInt()||yy<b.centerY())continue
                    val len=min(b.height()*(.12f+(j%4)*.075f),(safeBottom-yy-w*.008f).coerceAtLeast(0f))
                    val rr=max(1f,b.height()*(.012f+(j%3)*.005f))
                    if(len>rr*2f)drops.addRoundRect(RectF(xx-rr,yy-rr,xx+rr,yy+len),rr,rr,Path.Direction.CW)
                }
                path.op(drops,Path.Op.UNION);path.computeBounds(bounds,true)
            }
            readabilityRegion.union(bounds)
            if(value.any{it.isDigit()})depthInk.add(Path(path).apply{apart?.forEach{addPath(it.second)};transform(depthTransform)}) // [BARU]
            val fade=if(clockOpacity<100)canvas.saveLayerAlpha(null,clockOpacity*255/100) else -1 // [BARU]
            paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true;paint.color=col
            if(cfg.shadow&&!cfg.lowPower)paint.setShadowLayer(w*(if(follow).003f else .005f),0f,w*(if(follow).0015f else .003f),if(follow)0x2c000000 else 0x44000000) // [BARU] Refined editorial shadow.
            // [BARU] User-selected material overrides a face's default, without changing old presets.
            // [BARU] Explicit gradient wins over old saved lens preferences.
            val appliedMaterial=if(selectedMaterial=="outline"||(selectedMaterial=="preset"&&material==4))4 else 0
            // [BARU] Graffiti outlines, offset shadows and paint/metal/neon fills.
            // Only the artwork is decorated; Android still supplies the current time.
            val graffitiPreset=graffiti&&selectedMaterial=="preset"&&!cfg.lowPower
            val edge=max(1f,min(bounds.height()*.045f,w*.010f))
            val vivid=if(cfg.accent==0xffdfc393.toInt())when(style){
                S.XM_87->0xfff2389b.toInt();S.XM_88->0xffa65bfa.toInt();S.XM_89->0xffb9ec37.toInt()
                S.XM_90->0xffb57aff.toInt();S.XM_92->0xff26ddff.toInt();else->accent
            }else cfg.accent
            fun graffitiStroke(color:Int,thickness:Float,join:Paint.Join=Paint.Join.ROUND){
                paint.reset();paint.isAntiAlias=true;paint.color=color;paint.style=Paint.Style.STROKE
                paint.strokeJoin=join;paint.strokeCap=Paint.Cap.ROUND;paint.strokeWidth=thickness
                canvas.drawPath(path,paint);paint.style=Paint.Style.FILL
            }
            if(graffiti&&!cfg.lowPower){
                when(style){
                    S.XM_87->{canvas.save();canvas.translate(edge*.95f,edge*1.35f);graffitiStroke(vivid,edge*3.1f,Paint.Join.BEVEL);canvas.restore();graffitiStroke(0xff11111a.toInt(),edge*2.4f,Paint.Join.BEVEL)}
                    S.XM_88->{canvas.save();canvas.translate(edge*.6f,edge*1.5f);graffitiStroke(0xff14121e.toInt(),edge*3.2f);canvas.restore();graffitiStroke(0xff191422.toInt(),edge*2.3f)}
                    S.XM_89->graffitiStroke(if(light)0x77444444 else 0x88000000.toInt(),edge*.8f)
                    S.XM_90->graffitiStroke(if(light)0x44ffffff else 0x77000000,edge*.65f)
                    S.XM_91->graffitiStroke(0xff181c28.toInt(),edge*2.0f)
                    S.XM_92->{graffitiStroke(0x22ff36c8,edge*5f);graffitiStroke(0x55ff36c8,edge*3.4f);graffitiStroke(vivid,edge*1.7f)}
                    else->Unit
                }
                paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true;paint.color=col
            }
            apart?.forEach{(look,part)-> // [BARU]
                val ink=if(look.color!=0)look.color else if(cfg.dualTone&&toneRole==2)cfg.minuteColor else if(cfg.dualTone)cfg.hourColor else col
                val box=RectF();part.computeBounds(box,true)
                val layer=if(look.opacity<100)canvas.saveLayerAlpha(null,look.opacity*255/100) else -1
                paint.color=ink
                when{
                    cfg.lowPower->canvas.drawPath(part,paint)
                    look.material=="outline"->{paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND;paint.strokeWidth=max(1f,w*0.0035f);canvas.drawPath(part,paint);paint.style=Paint.Style.FILL}
                    !ClockMaterials.draw(canvas,part,box,look.material.ifEmpty{selectedMaterial},ink,light,w,paint)->canvas.drawPath(part,paint)
                }
                if(layer!=-1)canvas.restoreToCount(layer)
            }
            if(apart!=null&&apart.isNotEmpty()){paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true;paint.color=col}
            when {
                // [BARU] The drawn materials follow the two colours too.
                !cfg.lowPower&&cfg.dualTone&&!graffiti&&selectedMaterial in ClockMaterials.added&&(splitTone||toneRole in 1..2) -> {
                    val minutesOnly=minuteInk?.takeIf{!it.isEmpty}
                    val rest=Path(path).apply{minutesOnly?.let{op(it,Path.Op.DIFFERENCE)}}
                    val box=RectF();rest.computeBounds(box,true)
                    ClockMaterials.draw(canvas,rest,box,selectedMaterial,if(toneRole==2)cfg.minuteColor else cfg.hourColor,light,w,paint)
                    minutesOnly?.let{it.computeBounds(box,true);ClockMaterials.draw(canvas,it,box,selectedMaterial,cfg.minuteColor,light,w,paint)}
                }
                // [BARU] Explicit semantic hour/minute color, not a guessed value match.
                ClockGradient.useDualTone(cfg.dualTone,selectedMaterial=="gradient")&&!graffiti&&(splitTone||toneRole in 1..2) -> { // [BARU]
                    paint.shader=null;paint.color=if(toneRole==2)cfg.minuteColor else cfg.hourColor
                    canvas.drawPath(path,paint)
                    minuteInk?.let{paint.clearShadowLayer();paint.color=cfg.minuteColor;canvas.drawPath(it,paint)}
                }
                // [BARU] Original vector materials, no Xiaomi shaders or artwork.
                selectedMaterial=="metallic"&&!cfg.lowPower -> {
                    paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
                        intArrayOf(0xfff7f8fc.toInt(),0xff8d96a5.toInt(),0xff333c4a.toInt(),0xffe8f2ff.toInt(),0xff657283.toInt(),0xfff8fafc.toInt()),
                        floatArrayOf(0f,.18f,.37f,.53f,.79f,1f),Shader.TileMode.CLAMP)
                    canvas.drawPath(path,paint);paint.shader=null
                }
                selectedMaterial=="ribbon"&&!cfg.lowPower -> {
                    paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
                        intArrayOf(col,accent,0xffec78b5.toInt(),col),floatArrayOf(0f,.36f,.72f,1f),Shader.TileMode.CLAMP)
                    canvas.drawPath(path,paint);paint.shader=null
                }
                !cfg.lowPower&&ClockMaterials.draw(canvas,path,bounds,selectedMaterial,col,light,w,paint) -> Unit // [BARU]
                selectedMaterial=="diffusion"&&!cfg.lowPower -> {
                    opticalGlass.draw(canvas,path,bounds,opticalBackground,opticalCrop,w,h,
                        max(12f,cfg.glassBlur),cfg.glassOpacity,cfg.refraction*.35f,cfg.highlight*.75f,col,light,.5f)
                    paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
                    paint.strokeWidth=max(.7f,w*.0015f);paint.color=if(light)0x60404a56 else 0x90ffffff.toInt()
                    canvas.drawPath(path,paint)
                }
                graffitiPreset -> {
                    val top=bounds.top;val bottom=bounds.bottom
                    when(style){
                        S.XM_87->paint.shader=LinearGradient(bounds.left,top,bounds.right,bottom,intArrayOf(col,0xffb9bfcf.toInt(),col),floatArrayOf(0f,.58f,1f),Shader.TileMode.CLAMP)
                        S.XM_88->paint.shader=LinearGradient(0f,top,0f,bottom,intArrayOf(Color.WHITE,vivid,0xff563590.toInt(),vivid),floatArrayOf(0f,.25f,.76f,1f),Shader.TileMode.CLAMP)
                        S.XM_91->paint.shader=LinearGradient(bounds.left,top,bounds.right,bottom,intArrayOf(0xfff8fbff.toInt(),0xff929bac.toInt(),0xff202633.toInt(),0xffecf7ff.toInt(),0xff626c82.toInt(),0xff151b2a.toInt(),0xfff1f6ff.toInt()),floatArrayOf(0f,.17f,.32f,.48f,.58f,.78f,1f),Shader.TileMode.CLAMP)
                        S.XM_92->paint.shader=LinearGradient(bounds.left,top,bounds.right,bottom,0xffff54d9.toInt(),vivid,Shader.TileMode.CLAMP)
                        else->paint.color=col
                    }
                    if(style==S.XM_92){paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND;paint.strokeWidth=edge*.78f}
                    canvas.drawPath(path,paint);paint.shader=null;paint.style=Paint.Style.FILL
                    if(style==S.XM_88||style==S.XM_91||style==S.XM_87){
                        canvas.save();canvas.clipPath(path)
                        paint.shader=LinearGradient(0f,top,0f,top+bounds.height()*.39f,0x90ffffff.toInt(),Color.TRANSPARENT,Shader.TileMode.CLAMP)
                        canvas.drawRect(bounds,paint);paint.shader=null;canvas.restore()
                    }
                    if(style in listOf(S.XM_87,S.XM_89,S.XM_90)){
                        // Stable texture: no changing noise while reading the clock.
                        val rng=java.util.Random(1213L+style.ordinal)
                        canvas.save();canvas.clipPath(path)
                        paint.color=if(light)0x24ffffff else 0x330b1018
                        repeat(165){
                            val xx=bounds.left+rng.nextFloat()*bounds.width()
                            val yy=top+rng.nextFloat()*bounds.height()
                            canvas.drawCircle(xx,yy,max(.6f,edge*(.08f+rng.nextFloat()*.28f)),paint)
                        }
                        canvas.restore()
                    }
                }
                appliedMaterial==6&&!cfg.lowPower -> {
                    // [BARU] Standard frosted glyph material; no lens/chromatic distortion.
                    opticalGlass.draw(canvas,path,bounds,opticalBackground,opticalCrop,w,h,
                        max(18f,cfg.glassBlur),cfg.glassOpacity,0f,cfg.highlight*.45f,col,light,.5f)
                }
                // [BARU] The clock silhouette is never blurred. Only the
                // sampled wallpaper inside the glyphs is optically softened.
                appliedMaterial==5&&(cfg.glass||selectedMaterial=="optical")&&!cfg.lowPower -> {
                    opticalGlass.draw(canvas,path,bounds,opticalBackground,opticalCrop,w,h,
                        cfg.glassBlur,cfg.glassOpacity,cfg.refraction,cfg.highlight,col,light,
                        if(motion&&motionName=="shimmer")wake else .5f)
                }
                appliedMaterial in 1..3&&(cfg.glass||selectedMaterial=="glass")&&!cfg.lowPower -> {
                    paint.clearShadowLayer()
                    val bmp=if(cfg.glassBlur<=0f) background else frosted
                    canvas.save();canvas.clipPath(path)
                    // [BARU] Reuse optical blur on the true glyph path, without applying rectangular card distortion to numerals.
                    val hw=unifiedClockGlass.draw(canvas,opticalBackground,w,h,bounds,0f,cfg.glassBlur*density,
                        cfg.refraction.coerceIn(0f,.25f)*bounds.height()*.16f,1.2f,0f,opticalCrop,glyph=true)
                        ||hardwareGlass.draw(canvas,background,w,h,cfg.glassBlur*density,cfg.refraction)
                    if(!hw&&bmp!=null) {
                        val frame=RectF().also{WallpaperFrame.place(it,bmp,WallpaperFrame.of(background),w,h)}
                        val scale=frame.width()/bmp.width
                        val shader=BitmapShader(bmp,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
                        val m=Matrix();m.setScale(scale,scale)
                        m.postTranslate(frame.left+w*cfg.refraction*0.035f,frame.top)
                        shader.setLocalMatrix(m);paint.shader=shader
                        canvas.drawRect(bounds,paint);paint.shader=null
                    }
                    val opacity=if(appliedMaterial==3)max(0.55f,cfg.glassOpacity) else cfg.glassOpacity
                    val rgb=col and 0xffffff
                    val a=(opacity*255).toInt().coerceIn(0,255)
                    paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
                        intArrayOf(rgb or ((a+60).coerceAtMost(255) shl 24),rgb or (a shl 24),
                            (if(appliedMaterial==3)0xffd6dbff.toInt() else col) and 0xffffff or ((a+30).coerceAtMost(255) shl 24)),
                        null,Shader.TileMode.CLAMP)
                    canvas.drawRect(bounds,paint);paint.shader=null
                    val shine=if(motion&&motionName=="shimmer")wake else if(appliedMaterial==2)0.68f else 0.25f
                    val yy=bounds.top+bounds.height()*shine
                    paint.shader=LinearGradient(0f,yy-bounds.height()*0.18f,0f,yy+bounds.height()*0.18f,
                        intArrayOf(Color.TRANSPARENT,((cfg.highlight*255).toInt() shl 24) or 0xffffff,Color.TRANSPARENT),
                        null,Shader.TileMode.CLAMP)
                    canvas.drawRect(bounds,paint);paint.shader=null
                    canvas.restore()
                    paint.style=Paint.Style.STROKE;paint.strokeWidth=(w*0.0013f).coerceAtLeast(0.65f)
                    paint.strokeJoin=Paint.Join.ROUND;paint.color=if(light)0x663b4652 else 0x88ffffff.toInt()
                    canvas.drawPath(path,paint)
                }
                appliedMaterial==4 -> {
                    paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
                    paint.strokeWidth=max(1f,w*0.0035f);canvas.drawPath(path,paint)
                }
                else -> {
                    // [BARU] Honor the chosen end color even under a forced light theme.
                    val explicit=selectedMaterial=="gradient"
                    if((explicit||(selectedMaterial=="preset"&&style==S.IOS_13))&&!cfg.lowPower){
                        // [BARU] Every semantic hour/minute pair uses one shared ramp,
                        // including offset and side-by-side faces—not only stacked adaptive presets.
                        val span=ClockGradient.span(toneRole in 1..2,cfg.showDate,safeTop,safeBottom,w,bounds.top,bounds.bottom)
                        val endColor=ClockGradient.endColor(explicit,cfg.accent,col,accent,primary)
                        if(span.bottom>span.top)paint.shader=LinearGradient(0f,span.top,0f,span.bottom,col,endColor,Shader.TileMode.CLAMP)
                    }
                    canvas.drawPath(path,paint)
                }
            }
            // [BARU] Finite spray reveal on wake; respect animation and low-power settings.
            if(graffiti&&!cfg.lowPower&&style in listOf(S.XM_87,S.XM_89,S.XM_90,S.XM_92)){
                val spray=if(motion)wake else 1f
                if(motion&&spray<1f)animating=true
                val random=java.util.Random(8341L+style.ordinal)
                paint.reset();paint.isAntiAlias=true;paint.color=vivid
                for(j in 0 until 44){
                    val xx=bounds.left+(random.nextFloat()*1.16f-.08f)*bounds.width()
                    val yy=bounds.top+(random.nextFloat()*1.3f-.15f)*bounds.height()
                    val rr=max(.8f,edge*(.12f+random.nextFloat()*.46f))
                    if(j/44f<=spray&&(xx<bounds.left||xx>bounds.right||yy<bounds.top||yy>bounds.bottom)){
                        paint.alpha=(95f+random.nextFloat()*135f).toInt()
                        canvas.drawCircle(xx,yy,rr,paint)
                    }
                }
            }
            if(fade!=-1)canvas.restoreToCount(fade) // [BARU]
            paint.shader=null;paint.clearShadowLayer();paint.style=Paint.Style.FILL;paint.alpha=255
        }
        fun digital(font:String="sans-serif",weight:Int=500,px:Float=w*0.30f,
                    width:Float=1f,vertical:Float=1f,material:Int=0,tracking:Float=0f,
                    dateBelow:Boolean=false,y:Float=adjusted,leftAligned:Boolean=false) {
            val d=if(cfg.showDate)maxH*0.16f else 0f
            val yy=y.coerceIn(safeTop+maxH*0.40f,safeBottom-maxH*0.40f)
            val gy=yy+(if(dateBelow)-d else d)*0.35f
            val gh=maxH*(if(cfg.showDate)0.62f else 0.83f)
            glyph(time,cx,gy,wide,gh,font,weight,px,primary,width,vertical,material,tracking,leftAligned,follow)
            if(cfg.showDate)caption(date,cx,gy+(if(dateBelow)1 else -1)*(gh/2f+d*0.38f),wide,w*0.033f)
        }
        fun analog(kind:Int,centerX:Float=cx,centerY:Float=adjusted,radius:Float=min(wide*0.42f,maxH*0.38f)*size.coerceAtMost(1f)) {
            val r=radius.coerceAtMost(min(min(centerY-safeTop,safeBottom-centerY),min(centerX-left,right-centerX))).coerceAtLeast(2f)
            paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE
            paint.color=if(kind==2)accent else primary;paint.strokeWidth=max(1f,r*if(kind==2)0.055f else 0.015f)
            if(kind!=1)canvas.drawCircle(centerX,centerY,r,paint)
            if(kind==2) {paint.strokeWidth=max(1f,r*0.012f);canvas.drawCircle(centerX,centerY,r*0.9f,paint)}
            for(i in 0 until 60){
                if(kind==1&&i%15!=0)continue
                val theta=Math.toRadians(i*6.0-90)
                val co=cos(theta).toFloat();val si=sin(theta).toFloat()
                val inner=r*(if(i%5==0)0.81f else 0.94f)
                line(centerX+co*inner,centerY+si*inner,centerX+co*r*0.98f,centerY+si*r*0.98f,
                    if(kind==2)accent else primary,max(1f,r*if(i%5==0)0.025f else 0.009f))
                if(kind==0&&i%5==0)caption(if(i==0)"12" else (i/5).toString(),centerX+co*r*0.65f,
                    centerY+si*r*0.65f,r*0.30f,r*0.18f,primary)
                if(kind==3&&i%15==0)caption(listOf("XII","III","VI","IX")[i/15],centerX+co*r*0.68f,
                    centerY+si*r*0.68f,r*0.38f,r*0.17f,primary,"serif")
            }
            val sec=now.second+if(motion&&cfg.showSeconds)now.nano/1e9 else 0.0
            fun hand(angle:Double,len:Float,thick:Float,color:Int){
                val rad=Math.toRadians(angle-90.0)
                line(centerX,centerY,centerX+cos(rad).toFloat()*r*len,centerY+sin(rad).toFloat()*r*len,color,max(1f,r*thick))
            }
            hand((now.hour%12)*30.0+now.minute*0.5+sec/120,0.5f,0.055f,primary)
            hand(now.minute*6.0+sec*0.1,0.75f,0.032f,primary)
            if(cfg.showSeconds){hand(sec*6,0.86f,0.012f,accent);if(motion)animating=true}
            paint.reset();paint.isAntiAlias=true;paint.color=accent;canvas.drawCircle(centerX,centerY,r*0.045f,paint)
            if(kind==2&&cfg.showDate)caption(now.dayOfMonth.toString(),centerX+r*0.45f,centerY+r*0.26f,r*0.32f,r*0.16f,primary)
        }
        fun segments(lcd:Boolean){
            val s=time+(if(cfg.showSeconds)":"+now.second.toString().padStart(2,'0') else "")
            val digits=s.count{it.isDigit()}.coerceAtLeast(1)
            val gap=wide*0.025f
            val dw=min((wide-gap*(s.length+1))/(digits+0.55f),w*0.155f*size).coerceAtLeast(2f)
            val dh=min(dw*1.75f*cfg.stretch/1.25f,maxH*0.58f)
            val thick=max(1f,min(dw,dh)*0.12f)
            val total=s.sumOf{if(it==':')(dw*0.28f+gap).toDouble() else (dw+gap).toDouble()}.toFloat()-gap
            val yy=adjusted.coerceIn(safeTop+dh*0.62f,safeBottom-dh*0.62f)
            if(lcd)fillRect(RectF(cx-total/2f-gap*1.5f,yy-dh*0.8f,cx+total/2f+gap*1.5f,yy+dh*0.86f),0xffa6b49a.toInt(),w*0.018f)
            val active=if(lcd)0xff263629.toInt() else primary
            var x=cx-total/2f
            val masks=intArrayOf(63,6,91,79,102,109,125,7,127,111)
            for(ch in s) {
                if(ch==':'){paint.reset();paint.isAntiAlias=true;paint.color=active
                    canvas.drawCircle(x+dw*0.14f,yy-dh*0.19f,thick/2f,paint);canvas.drawCircle(x+dw*0.14f,yy+dh*0.19f,thick/2f,paint);x+=dw*0.28f+gap;continue}
                val n=ch.digitToIntOrNull()?:continue
                val l=x+thick/2;val r=x+dw-thick/2;val t=yy-dh/2;val m=yy;val b=yy+dh/2
                val lines=arrayOf(floatArrayOf(l+thick,t,r-thick,t),floatArrayOf(r,t+thick,r,m-thick),floatArrayOf(r,m+thick,r,b-thick),floatArrayOf(l+thick,b,r-thick,b),floatArrayOf(l,m+thick,l,b-thick),floatArrayOf(l,t+thick,l,m-thick),floatArrayOf(l+thick,m,r-thick,m))
                for(i in lines.indices){val q=lines[i];val on=masks[n] and (1 shl i)!=0
                    if(on||lcd)line(q[0],q[1],q[2],q[3],if(on)active else 0x26334335,thick)}
                x+=dw+gap
            }
            if(cfg.showDate)caption(if(lcd)now.format(formatter("EEE dd  a",Locale.getDefault())) else date,cx,
                (yy+dh*0.66f).coerceAtMost(safeBottom-w*0.018f),wide,w*0.029f,if(lcd)active else secondary,"monospace")
        }
        fun stacked(diagonal:Boolean=false,diamond:Boolean=false,font:String="sans-serif-condensed"){
            val row=maxH*0.36f
            val shift=if(diagonal)wide*0.20f else 0f
            val y=adjusted.coerceIn(safeTop+maxH*0.43f,safeBottom-maxH*0.43f)
            glyph(hours,cx-shift,y-row*0.64f*cfg.spacing,wide*0.68f,row,font,800,w*0.48f,primary,0.92f,toneRole=1)
            glyph(minutes,cx+shift,y+row*0.64f*cfg.spacing,wide*0.68f,row,font,if(diagonal)400 else 800,w*0.48f,accent,0.92f,toneRole=2)
            if(diamond){val d=row*0.11f;val p=Path().apply{moveTo(cx,y-d);lineTo(cx+d,y);lineTo(cx,y+d);lineTo(cx-d,y);close()};paint.reset();paint.isAntiAlias=true;paint.color=accent;canvas.drawPath(p,paint)}
        }
        fun editorial(kind:Int) {
            val title=when(kind){1->if(cfg.title=="THE MAGAZINE")"ÉLÉGANCE" else cfg.title;2->if(cfg.title=="THE MAGAZINE")"MIDNIGHT" else cfg.title;else->cfg.title}
            val f=if(kind==0||kind==1||kind==3)"serif" else "sans-serif-condensed"
            val headY=safeTop+maxH*0.10f
            if(kind==2)fillRect(RectF(left,safeTop,right,safeTop+maxH*0.18f),0x77000000,w*0.01f)
            caption(title,cx,headY,wide,min(w*.056f*cfg.magazineScale,maxH*.11f),if(kind==2)Color.WHITE else primary,if(cfg.magazineFont!="preset")cfg.magazineFont else if(kind==0||kind==1||kind==3)"serif" else "sans-serif-black",700)
            if(kind==0||kind==3)caption("VOL. "+cfg.edition+"  /  "+now.format(formatter("MMM yyyy",Locale.getDefault())).uppercase(Locale.getDefault()),cx,
                safeTop+maxH*0.23f,wide,w*0.027f,secondary)
            glyph(time,cx,safeTop+maxH*0.52f,wide,maxH*0.46f,f,if(kind==1)400 else 900,w*0.47f,primary,0.91f,1.35f,followGlyphs=kind==3||follow)
            caption(cfg.subtitle,cx,safeBottom-maxH*0.16f,wide,w*0.031f,secondary,"sans-serif-medium",500)
            if(kind==0||kind==3)caption(cfg.signature,cx,safeBottom-maxH*.055f,wide,min(w*.026f*cfg.signatureScale,maxH*.075f),accent,if(cfg.magazineFont=="preset")"serif" else cfg.magazineFont,400)
            if(kind==1)line(cx-wide*0.12f,safeBottom-maxH*0.24f,cx+wide*0.12f,safeBottom-maxH*0.24f,accent,1f)
        }
        // [BARU] The replacement faces use the same bounded depth, color, font and motion pipeline.
        fun morphFace(index:Int){
            val face=morphFaces.getOrNull(index-1)?:return
            if(face.recipe=="A"){
                // [BARU] Reserve dedicated date space and avoid superimposed dial numerals.
                val kind=when(index){28,31,36->1;29,34->2;32->3;else->0}
                val dialTop=safeTop+maxH*0.06f
                val dialBottom=safeBottom-maxH*(if(cfg.showDate)0.23f else 0.06f)
                val r=min(wide*0.39f,(dialBottom-dialTop)*0.43f)
                val cy=adjusted.coerceIn(dialTop+r,dialBottom-r)
                analog(kind,cx,cy,r)
                if(index==30)caption(if(now.hour in 6..17)"☀" else "☾",cx,cy-r*0.50f,r*0.32f,r*0.18f,accent)
                if(cfg.showDate)caption(date,cx,safeBottom-maxH*0.105f,wide,min(w*0.032f,maxH*0.09f))
                return
            }
            val locale=context.resources.configuration.locales[0]
            val localMs=locale.language=="ms"
            val weekday=now.format(formatter("EEEE",locale))
            val day=now.dayOfMonth.toString()
            val hour=hours.padStart(2,'0')
            val digits=hour+minutes.padStart(2,'0')
            val words=if(localMs)listOf("sifar","satu","dua","tiga","empat","lima","enam","tujuh","lapan","sembilan","sepuluh","sebelas","dua belas","tiga belas","empat belas","lima belas","enam belas","tujuh belas","lapan belas","sembilan belas") else listOf("zero","one","two","three","four","five","six","seven","eight","nine","ten","eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen")
            fun word(n:Int):String{
                if(n<20)return words[n.coerceAtLeast(0)]
                val tens=if(localMs)listOf("","","dua puluh","tiga puluh","empat puluh","lima puluh") else listOf("","","twenty","thirty","forty","fifty")
                return tens[(n/10).coerceIn(0,5)]+if(n%10==0)"" else " "+words[n%10]
            }
            data class Item(val value:String,val units:Float,val decorative:Boolean,val datePart:Boolean,val digit:Boolean,val toneRole:Int=0)
            fun token(s:String):List<Item>{
                if(s.isEmpty())return emptyList()
                if(s.startsWith("~")){
                    val raw=s.drop(1)
                    val display=when(raw){"hello"->if(localMs)"hai" else "hello";"NOW"->if(localMs)"SEKARANG" else "NOW";"TIME"->if(localMs)"MASA" else "TIME";"ABOUT"->if(localMs)"SEKITAR" else "ABOUT";else->raw}
                    return listOf(Item(display,10f,true,false,false))
                }
                if(s.all{it in '1'..'4'})return s.map{Item(digits[it-'1'].toString(),44f,false,false,true,if(it<='2')1 else 2)}
                val type=s[0]
                val unit=s.drop(1).toFloatOrNull()?:20f
                val datePart=type in "DEN"
                if(datePart&&!cfg.showDate)return emptyList()
                val value=when(type){'T'->time;'H'->hours;'M'->minutes;'D'->date;'E'->weekday;'N'->day;'W'->word(now.hour.let{if(cfg.is24)it else (it%12).let{h->if(h==0)12 else h}});'Q'->word(now.minute);'F'->word(if(cfg.is24)now.hour else if(now.hour%12==0)12 else now.hour%12)+" "+word(now.minute);else->s}
                return listOf(Item(value,unit,false,datePart,type in "THM",when(type){'H'->1;'M'->2;else->0}))
            }
            // [BARU] Seconds own a measured row rather than overlapping another glyph.
            val baseRows=face.recipe.split(';').map{row->row.split(',').flatMap{token(it)}}.filter{it.isNotEmpty()}
            val rows=if(cfg.showSeconds)baseRows+listOf(listOf(Item(now.second.toString().padStart(2,'0'),8f,false,true,false))) else baseRows
            if(rows.isEmpty())return
            val weights=rows.map{row->row.maxOf{it.units}.coerceAtLeast(6f)}
            // [BARU] Explicit gutters, stable row heights and isolated clipping cells.
            val used=maxH*(if(prefs.getBoolean("xmorph_compact",false))0.56f else if(magazineAuto)0.96f else 0.84f) // [BARU]
            val gap=min(maxH*0.035f*cfg.spacing,used/(rows.size.coerceAtLeast(1)*5f))
            val sum=weights.sum().coerceAtLeast(1f)
            val availableHeight=(used-gap*(rows.size-1)).coerceAtLeast(1f)
            val heights=weights.map{availableHeight*it/sum}
            val y0=if(magazineAuto)safeBottom-used else (adjusted-used/2).coerceIn(safeTop,safeBottom-used) // [BARU]
            var y=y0
            // [BARU] Glass switch affects every digital face except explicitly outline designs.
            val material=when(index){3,8,16,25,65,71,72,77,86->4;47,56->1;else->if(cfg.glass)1 else 0}
            for((ri,row) in rows.withIndex()){
                val rh=heights[ri];val yy=y+rh/2f
                val widths=row.map{it.units*if(it.value.length>2)min(2.3f,it.value.length/2f) else 1f}
                val total=widths.sum().coerceAtLeast(1f)
                val gutter=if(row.size>1)wide*0.028f else 0f
                val rowWidth=(wide*0.94f-gutter*(row.size-1)).coerceAtLeast(1f)
                var x=cx-wide*0.47f
                for((i,it) in row.withIndex()){
                    val ww=rowWidth*widths[i]/total
                    val xx=x+ww/2f
                    val col=if((index in listOf(7,9,10,50,55,57,65,68)&&((i+ri)%2==1))||it.decorative)accent else if(it.datePart)secondary else primary
                    val font=if(it.decorative)"sans-serif" else face.font
                    val weight=if(it.datePart)500 else face.weight
                    canvas.save()
                    // Prevent rotated or outlined glyphs from painting into a neighbouring cell.
                    canvas.clipRect(x,y,x+ww,y+rh)
                    if(index in listOf(51,63,69)&&it.digit)canvas.rotate(if(ri%2==0)-3f else 3f,xx,yy)
                    // Scale-through transition for changing glyphs; not a claim of the original Xposed morph engine.
                    if(motion&&motionName in listOf("morph","roll","flip")&&change<1f&&oldTime.isNotEmpty()&&it.digit){
                        val sy=0.72f+0.28f*change;canvas.scale(1f,sy,xx,yy)
                        animating=true
                    }
                    val arc=prefs.getInt("clock_curve",0).coerceIn(-20,20)/20f
                    val cellX=((xx-cx)/(wide*0.5f).coerceAtLeast(1f)).coerceIn(-1f,1f)
                    // [BARU] Independent digit cells inherit the actual foreground contour.
                    val curveY=if(it.digit&&row.size>1)arc*rh*0.13f*cellX*cellX else 0f // [BARU] Actual digit fitting replaces centre-column offset.
                    if(it.digit&&row.size>1)canvas.rotate(arc*cellX*8f,xx,yy)
                    if(it.datePart||it.decorative)caption(it.value,xx,yy,ww*0.88f,min(rh*0.57f,w*0.052f),col,font,weight)
                    else glyph(it.value,xx,yy+curveY,ww*0.88f,rh*(if(magazineAuto&&it.digit).88f else .70f),font,weight,max(w*0.10f,rh*1.30f),col,1f,1f,material,followGlyphs=follow,toneRole=it.toneRole) // [BARU]
                    canvas.restore();x+=ww+gutter
                }
                y+=rh+gap
            }
        }
        when(style) {
            // [BARU] Six real-time graffiti faces, with date and seconds in reserved bands.
            S.XM_87,S.XM_88,S.XM_89,S.XM_90,S.XM_91,S.XM_92 -> {
                val dateH=if(cfg.showDate)min(maxH*.15f,w*.057f) else 0f
                val secondsH=if(cfg.showSeconds)min(maxH*.12f,w*.045f) else 0f
                val available=(maxH-dateH-secondsH).coerceAtLeast(1f)
                val yy=safeTop+dateH+available*(if(style==S.XM_89).43f else .50f)
                val font=when(style){S.XM_87->"sans-serif-black";S.XM_88->"sans-serif-black";S.XM_89->"sans-serif-condensed";S.XM_90->"cursive";S.XM_91->"serif";else->"sans-serif-medium"}
                val weight=when(style){S.XM_90->700;S.XM_92->600;else->900}
                if(cfg.showDate)caption(date,cx,safeTop+dateH*.5f,wide*.94f,min(dateH*.65f,w*.032f))
                val inkHeight=available*(if(style==S.XM_89).57f else .68f)
                glyph(time,cx,yy,wide*.83f,inkHeight,font,weight,max(w*.3f,inkHeight*1.4f),primary,
                    1f,1f,0,tracking=if(style==S.XM_88).025f else .014f)
                if(cfg.showSeconds)caption(now.second.toString().padStart(2,'0'),cx,safeBottom-secondsH*.5f,wide*.8f,min(secondsH*.65f,w*.025f))
            }
            // [BARU] Portrait clock faces use the exact independently resized ink box.
            S.IOS_01,S.IOS_02,S.IOS_03,S.IOS_04,S.IOS_05,S.IOS_06,S.IOS_07,S.IOS_08,
            S.IOS_09,S.IOS_10,S.IOS_11,S.IOS_12,S.IOS_13,S.IOS_14,S.IOS_15,S.IOS_16 -> {
                val orbit=cfg.layout==LockLayout.ORBIT // [BARU] Distinct default typography without changing fitted geometry.
                val font=when{
                    orbit&&style in listOf(S.IOS_01,S.IOS_04,S.IOS_07)->"sans-serif-medium"
                    orbit&&style==S.IOS_13->"sans-serif-condensed"
                    adaptiveTall&&style==S.IOS_13->"sans-serif-light"
                    style in listOf(S.IOS_08,S.IOS_15)->"serif"
                    style==S.IOS_14->"monospace"
                    style==S.IOS_06->"sans-serif-thin"
                    style in listOf(S.IOS_05,S.IOS_16)->"sans-serif-black"
                    style in listOf(S.IOS_01,S.IOS_07)->"sans-serif-medium"
                    else->"sans-serif-condensed"
                }
                val weight=when{orbit&&style in listOf(S.IOS_01,S.IOS_04,S.IOS_07,S.IOS_13)->550;style==S.IOS_06->100;style in listOf(S.IOS_08,S.IOS_15)->400;style in listOf(S.IOS_05,S.IOS_16)->900;style==S.IOS_01->500;else->650} // [BARU] Custom font and weight still win.
                val material=when(style){S.IOS_02,S.IOS_11->1;S.IOS_10->2;S.IOS_12->4;S.IOS_13->5;else->0} // [BARU] Tall preset uses optical glass by default.
                val tall=style in listOf(S.IOS_03,S.IOS_09,S.IOS_10,S.IOS_11,S.IOS_12,S.IOS_13,S.IOS_14,S.IOS_15,S.IOS_16)
                val dateBand=if(cfg.showDate)min(maxH*0.24f,w*0.075f) else 0f
                val faceHeight=(maxH-dateBand).coerceAtLeast(1f)
                // [BARU] Orbit places the date below its compact clock; tall and magazine retain their reserved band.
                val bottomDate=orbit&&!adaptiveTall&&!follow&&!tall
                if(cfg.showDate)caption(date,cx,if(bottomDate)safeBottom-dateBand*0.5f else safeTop+dateBand*0.5f,wide*0.94f,min(w*0.035f,dateBand*0.66f))
                val inkHeight=faceHeight*(if(adaptiveTall||tall||magazineAuto)0.94f else if(style==S.IOS_04)0.43f else 0.68f) // [BARU]
                val inkWidth=wide*(if(style==S.IOS_04)0.65f else if(style==S.IOS_06)0.94f else 0.97f)
                glyph(time,cx,safeTop+(if(bottomDate)0f else dateBand)+faceHeight*0.5f,inkWidth,inkHeight,font,weight,w*0.38f, // [BARU]
                    primary,1f,1f,material,if(style==S.IOS_06)0.075f else 0.015f,followGlyphs=follow&&!adaptiveTall)
            }
            // [BARU] Reserve date and spacing inside the fitted clock rectangle.
            S.SAM_01,S.SAM_02,S.SAM_03 -> {
                val band=ClockGradient.dateBand(cfg.showDate,maxH,w) // [BARU]
                val creative=follow||adaptiveTall // [BARU] Date follows actual ink, not the oversized resize rectangle.
                if(cfg.showDate&&!creative)caption(date,cx,safeTop+band*.5f,wide*.94f,min(w*.038f,band*.65f))
                val room=(maxH-band).coerceAtLeast(1f)
                val start=safeTop+band
                if(style==S.SAM_02){
                    val gap=if(creative)MagazineTypography.duoGap(shared?.let{it-start}?:room,wide,cfg.spacing) else room*(.035f+(cfg.spacing-.8f)*.13f)
                    // [BARU] Contour splits the room that every digit has; the minutes then reach down to the subject.
                    val row=if(shared!=null)(shared-start-gap)*.5f else if(creative)MagazineTypography.duoRow(room,wide,gap) else (room-gap)*.5f
                    val rowStart=if(shared!=null)start else if(creative)safeBottom-(2f*row+gap) else start // [BARU] Stack ends at selected depth edge.
                    val span=if(shared!=null)wide*.96f else min(wide*.96f,row*(if(follow)1.77f else 1.54f))
                    val weight=if(follow)620 else 700 // [BARU] User-selected weight still wins.
                    val tracking=if(follow).035f else 0f
                    glyph(hours.padStart(2,'0'),cx,rowStart+row*.5f,span,row,"sans-serif",weight,w*.48f,primary,tracking=tracking,toneRole=1,anchorBottom=creative)
                    glyph(minutes,cx,rowStart+row+gap+row*.5f,span,row,"sans-serif",weight,w*.48f,primary,tracking=tracking,toneRole=2,anchorBottom=creative,contourBottom=shared?.let{safeBottom})
                }else{
                    val tall=style==S.SAM_03
                    val height=if(adaptiveTall||tall||magazineAuto)room else min(room,wide*.39f) // [BARU] Magazine can use the entire contour band.
                    val defaultFont=if(follow)"sans-serif-medium" else if(tall)"sans-serif-condensed" else "sans-serif"
                    val defaultWeight=if(follow)650 else if(tall)750 else 600
                    glyph(time,cx,if(creative)safeBottom-height*.5f else start+room*.5f,wide*.97f,height,defaultFont,
                        defaultWeight,w*.4f,primary,tracking=if(follow).035f else 0f,anchorBottom=creative) // [BARU] Natural digits meet foreground.
                }
                if(creative&&cfg.showDate){
                    val inkTop=if(readabilityRegion.isEmpty)start else readabilityRegion.top
                    caption(date,cx,max(safeTop+band*.5f,inkTop-band*.5f),wide*.94f,min(w*.038f,band*.65f))
                }
            }
            // [BARU] Original eight digital faces share numeric-path contour fitting, Tall allocation,
            // foreground occlusion, safe date band, custom colour/font/gradient and preview renderer.
            S.SAM_18,S.SAM_19,S.SAM_20,S.SAM_21,S.SAM_22,S.SAM_23,S.SAM_24,S.SAM_25,
            S.SAM_26,S.SAM_27,S.SAM_28,S.SAM_29,S.SAM_30,S.SAM_31,
            S.SAM_32,S.SAM_33,S.SAM_34,S.SAM_35 -> { // [BARU] Meridian also inherits all three depth modes.
                val creative=follow||adaptiveTall
                val band=ClockGradient.dateBand(cfg.showDate,maxH,w)
                val room=(maxH-band).coerceAtLeast(1f)
                val top=safeTop+band
                if(cfg.showDate&&!creative)caption(date,cx,safeTop+band*.5f,wide*.94f,min(w*.038f,band*.65f))
                when(style){
                    // [BARU] Meridian: large monospaced hour tier, narrow right-aligned minute tier.
                    // Paths use the same gradient, dual-tone and contour fitting code as existing faces.
                    S.SAM_35 -> {
                        val gap=MagazineTypography.duoGap(shared?.let{it-top}?:room,wide,cfg.spacing)
                        val used=if(shared!=null)(shared-top-gap).coerceAtLeast(2f) else min((room-gap).coerceAtLeast(2f),wide*1.18f)
                        val upper=used*.66f
                        val lower=used-upper
                        val start=if(shared!=null)top else if(creative)safeBottom-used-gap else top+(room-used-gap)*.5f
                        glyph(hours.padStart(2,'0'),cx-wide*.035f,start+upper*.5f,wide*.87f,upper,
                            "sans-serif-condensed",900,w*.58f,primary,tracking=.012f,toneRole=1,anchorBottom=creative)
                        glyph(minutes,cx+wide*.20f,start+upper+gap+lower*.5f,wide*.51f,lower,
                            "monospace",500,w*.38f,accent,tracking=.10f,toneRole=2,anchorBottom=creative,contourBottom=shared?.let{safeBottom})
                    }
                    S.SAM_23,S.SAM_25 -> {
                        // Offset Stack: equal-size staggered rows. Cascade: dominant serif hour above a lighter minute.
                        val cascade=style==S.SAM_25
                        val gap=MagazineTypography.duoGap(shared?.let{it-top}?:room,wide,cfg.spacing)
                        val used=if(shared!=null)(shared-top-gap).coerceAtLeast(2f) else min((room-gap).coerceAtLeast(2f),wide*(if(cascade)1.04f else 1.14f))
                        val upper=used*(if(cascade).60f else .50f)
                        val lower=used-upper
                        val start=if(shared!=null)top else if(creative)safeBottom-used-gap else top+(room-used-gap)*.5f
                        val firstX=if(cascade)cx-wide*.035f else cx-wide*.095f
                        val secondX=if(cascade)cx+wide*.175f else cx+wide*.095f
                        val firstWidth=wide*(if(cascade).89f else .77f)
                        val secondWidth=wide*(if(cascade).58f else .77f)
                        glyph(hours.padStart(2,'0'),firstX,start+upper*.5f,firstWidth,upper,
                            if(cascade)"serif" else "sans-serif-black",if(cascade)700 else 850,w*.48f,primary,
                            tracking=.028f,toneRole=1,anchorBottom=creative)
                        glyph(minutes,secondX,start+upper+gap+lower*.5f,secondWidth,lower,
                            if(cascade)"sans-serif-light" else "sans-serif-black",if(cascade)350 else 850,w*.48f,primary,
                            tracking=.028f,toneRole=2,anchorBottom=creative,contourBottom=shared?.let{safeBottom})
                    }
                    S.SAM_24 -> {
                        // Twin Pillar: two clearly separated columns, sampled against one real contour row.
                        val height=if(creative)room else min(room,wide*.60f)
                        val cy=if(creative)safeBottom-height*.5f else top+room*.5f
                        val span=wide*.43f
                        glyph(hours.padStart(2,'0'),cx-wide*.25f,cy,span,height,"sans-serif-condensed",850,w*.46f,
                            primary,tracking=.035f,toneRole=1,anchorBottom=creative)
                        glyph(minutes,cx+wide*.25f,cy,span,height,"sans-serif-condensed",450,w*.46f,
                            primary,tracking=.035f,toneRole=2,anchorBottom=creative)
                    }
                    else -> {
                        // Five genuinely distinct one-row typographies, not duplicated time labels.
                        val font=when(style){
                            S.SAM_32,S.SAM_33,S.SAM_34->"sans-serif-condensed" // [BARU] Narrow tabular cells for the monoline sculpted clocks.
                            S.SAM_26,S.SAM_27,S.SAM_28,S.SAM_29,S.SAM_30,S.SAM_31->"sans-serif-medium" // [BARU] Tabular metrics; artwork is independent of font outlines.
                            S.SAM_18->"sans-serif-condensed"
                            S.SAM_19->"sans-serif-thin"
                            S.SAM_20->"serif"
                            S.SAM_22->"monospace"
                            else->"sans-serif-black"
                        }
                        val weight=when(style){S.SAM_18->900;S.SAM_19->100;S.SAM_20->500;S.SAM_21->850;else->500}
                        val span=wide*(when(style){
                            S.SAM_32->.86f
                            S.SAM_33->.76f
                            S.SAM_34->.92f
                            S.SAM_19->.84f
                            S.SAM_22->.93f
                            else->.97f
                        })
                        val height=if(creative)room else min(room,wide*(when(style){
                            S.SAM_32->.75f
                            S.SAM_33->.88f
                            S.SAM_34->.80f
                            S.SAM_19->.47f
                            else->.38f
                        })) // [BARU] Native tall proportions remain tall in Standard Depth.
                        val cy=if(creative)safeBottom-height*.5f else top+room*.5f
                        glyph(time,cx,cy,span,height,font,weight,w*.44f,primary,
                            material=if(style==S.SAM_21)4 else 0,
                            tracking=if(style.sculptureEdition).038f else if(style==S.SAM_22).085f else if(style.artisticEdition).055f else if(style==S.SAM_19).045f else .026f, // [BARU] Keep artwork distinct at narrow widths.
                            anchorBottom=creative)
                    }
                }
                if(creative&&cfg.showDate){
                    val inkTop=if(readabilityRegion.isEmpty)top else readabilityRegion.top
                    caption(date,cx,max(safeTop+band*.5f,inkTop-band*.5f),wide*.94f,min(w*.038f,band*.65f))
                }
            }
            S.SAM_04 -> analog(0)
            S.SAM_05 -> analog(1)
            S.SAM_06 -> analog(2)
            S.SAM_07 -> segments(true)
            S.SAM_08 -> segments(false)
            S.SAM_09 -> {
                val malay=Locale.getDefault().language=="ms"
                val en=arrayOf("ZERO","ONE","TWO","THREE","FOUR","FIVE","SIX","SEVEN","EIGHT","NINE","TEN","ELEVEN","TWELVE","THIRTEEN","FOURTEEN","FIFTEEN","SIXTEEN","SEVENTEEN","EIGHTEEN","NINETEEN")
                val msWords=arrayOf("KOSONG","SATU","DUA","TIGA","EMPAT","LIMA","ENAM","TUJUH","LAPAN","SEMBILAN","SEPULUH","SEBELAS")
                fun words(n:Int):String=if(malay){when{n<12->msWords[n];n<20->msWords[n-10]+" BELAS";else->msWords[n/10]+" PULUH"+if(n%10==0)"" else " "+msWords[n%10]}}
                    else if(n<20)en[n] else arrayOf("","","TWENTY","THIRTY","FORTY","FIFTY")[n/10]+if(n%10==0)"" else " "+en[n%10]
                val hr=if(cfg.is24)now.hour else (now.hour%12).let{if(it==0)12 else it}
                caption(if(malay)"PUKUL" else "IT'S",cx,safeTop+maxH*0.13f,wide,w*0.036f,accent)
                glyph(words(hr),cx,safeTop+maxH*0.40f,wide,maxH*0.29f,"serif",700,w*0.16f)
                glyph(words(now.minute),cx,safeTop+maxH*0.73f,wide,maxH*0.23f,"sans-serif-light",300,w*0.12f,col=secondary)
            }
            S.SAM_10 -> digital("sans-serif-condensed",700,w*0.35f,material=4,dateBelow=true)
            S.SAM_11 -> {
                glyph(hours,cx-wide*0.26f,adjusted-maxH*0.10f,wide*0.43f,maxH*0.53f,"sans-serif-black",900,w*0.37f,toneRole=1)
                glyph(minutes,cx+wide*0.26f,adjusted+maxH*0.10f,wide*0.43f,maxH*0.43f,"serif",400,w*0.30f,accent,toneRole=2)
                paint.reset();paint.isAntiAlias=true;paint.color=accent;canvas.drawCircle(cx,adjusted,w*0.013f,paint)
            }
            S.SAM_12 -> {
                val count=time.length
                val cell=wide/count
                for(i in time.indices){
                    val ch=time[i].toString();val previous=oldTime.getOrNull(i)?.toString()
                    val x=cx-wide/2f+cell*(i+0.5f)
                    canvas.save();canvas.clipRect(x-cell/2f,adjusted-maxH*0.40f,x+cell/2f,adjusted+maxH*0.40f)
                    val changing=motion&&change<1f&&previous!=null&&previous!=ch&&oldTime.length==count
                    if(changing&&motionName=="roll") {
                        glyph(previous!!,x,adjusted-change*maxH*0.7f,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f)
                        glyph(ch,x,adjusted+(1f-change)*maxH*0.7f,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f)
                    } else if(changing&&motionName=="flip"){
                        canvas.scale(1f,max(0.05f,abs(cos(change*Math.PI).toFloat())),x,adjusted)
                        glyph(if(change<0.5f)previous!! else ch,x,adjusted,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f)
                    } else if(changing&&motionName=="morph"){
                        val a=canvas.saveLayerAlpha(RectF(x-cell/2,adjusted-maxH/2,x+cell/2,adjusted+maxH/2),((1f-change)*255).toInt())
                        glyph(previous!!,x,adjusted,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f);canvas.restoreToCount(a)
                        val b=canvas.saveLayerAlpha(RectF(x-cell/2,adjusted-maxH/2,x+cell/2,adjusted+maxH/2),(change*255).toInt())
                        glyph(ch,x,adjusted,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f);canvas.restoreToCount(b)
                    } else glyph(ch,x,adjusted,cell*0.96f,maxH*0.65f,"sans-serif-condensed",700,w*0.28f)
                    canvas.restore()
                }
            }
            S.SAM_13 -> {
                val key=MasterClockExtras.gifKey(context)
                val imported=key.startsWith("file:")
                val play=motion&&prefs.getBoolean("gif_play",true)
                // [BARU] Built-in transparent animation surrounds the real clock.
                val bounds=if(imported)RectF(cx-wide*0.36f,safeTop,cx+wide*0.36f,safeTop+maxH*0.50f)
                    else RectF(cx-wide*0.49f,safeTop,cx+wide*0.49f,safeBottom)
                if(gifPlayer.draw(canvas,context,key,bounds,play)&&play)animating=true
                if(imported)glyph(time,cx,safeTop+maxH*0.75f,wide,maxH*0.42f,"sans-serif-medium",600,w*0.25f)
                else {
                    if(cfg.showDate)caption(date,cx,safeTop+maxH*0.12f,wide,w*0.032f,secondary)
                    glyph(time,cx,safeTop+maxH*0.56f,wide*0.86f,maxH*0.44f,"sans-serif-medium",600,w*0.25f)
                }
            }
            S.SAM_14 -> {
                glyph(time,cx,safeTop+maxH*0.36f,wide,maxH*0.48f,"sans-serif-medium",600,w*0.31f)
                val weather=MasterClockExtras.weatherLabel(prefs)
                caption(weather,cx,safeTop+maxH*0.74f,wide,w*0.055f,accent)
                caption("OPEN-METEO",cx,safeBottom-maxH*0.07f,wide,w*0.022f,secondary)
            }
            S.SAM_15 -> {
                val other=now.withZoneSameInstant(cfg.secondaryZone)
                val format=formatter(fmt,Locale.getDefault())
                caption(cfg.primaryZone.id.substringAfterLast('/').replace('_',' '),cx,safeTop+maxH*0.08f,wide,w*0.030f,secondary)
                glyph(time,cx,safeTop+maxH*0.31f,wide,maxH*0.33f,"sans-serif-medium",600,w*0.24f)
                caption(cfg.secondaryZone.id.substringAfterLast('/').replace('_',' '),cx,safeTop+maxH*0.56f,wide,w*0.03f,secondary)
                glyph(other.format(format),cx,safeTop+maxH*0.80f,wide,maxH*0.31f,"sans-serif-light",400,w*0.21f,accent)
            }
            S.SAM_16 -> {
                // [BARU] Free-layer presets override the legacy built-in arrangement only when explicitly created.
                val layers=FreeClockLayers.read(prefs)
                if(layers.isNotEmpty()){
                    layerPainter.draw(canvas,context,layers,FreeClockLayers.region(context,w,h,notificationCountOverride=notificationCountOverride),now,cfg,primary,accent)
                    if(motion&&layerPainter.animated)animating=true
                }
                else {
                val customAnalog=prefs.getBoolean("custom_analog",false)
                val customScale=prefs.getInt("custom_scale",100).coerceIn(55,120)/100f
                val y=safeTop+maxH*0.40f
                canvas.save();canvas.rotate(prefs.getInt("custom_rotation",0).coerceIn(-15,15).toFloat(),cx,y)
                if(customAnalog)analog(1,cx,y,maxH*0.29f*customScale) else glyph(time,cx,y,wide,maxH*0.46f,"sans-serif-medium",600,w*0.29f*customScale)
                canvas.restore()
                val parts=mutableListOf<String>()
                if(prefs.getBoolean("custom_date",true))parts.add(date)
                if(prefs.getBoolean("custom_battery",true)){val b=StudioAppearance.battery(context).first;if(b>=0)parts.add("$b%")}
                if(prefs.getBoolean("custom_zone",false))parts.add(now.withZoneSameInstant(cfg.secondaryZone).format(formatter(fmt,Locale.getDefault())))
                if(cfg.previewCustomTitle!=null||prefs.getBoolean("custom_text",true))caption((cfg.previewCustomTitle?:prefs.getString("custom_title","MY CLOCK").orEmpty()).take(40),cx,safeTop+maxH*0.74f,wide,w*0.04f,accent)
                caption(parts.joinToString("  ·  "),cx,safeTop+maxH*0.91f,wide,w*0.029f,secondary)
                }
            }
            // [BARU] Original editorial face; keep all magazine text fields without a HyperOS template.
            S.SAM_17 -> {
                val titleFont=if(cfg.magazineFont=="preset")"sans-serif-medium" else cfg.magazineFont
                caption(cfg.title,cx,safeTop+maxH*.09f,wide*.90f,min(w*.048f*cfg.magazineScale,maxH*.12f),primary,titleFont,600)
                val edition=if(cfg.showDate)date+"  ·  "+cfg.edition else cfg.edition
                caption(edition,cx,safeTop+maxH*.21f,wide*.90f,min(w*.026f,maxH*.07f),secondary)
                glyph(time,cx,safeTop+maxH*.49f,wide*.94f,maxH*.40f,"sans-serif-medium",600,w*.40f,primary,tracking=.023f)
                line(cx-wide*.12f,safeTop+maxH*.76f,cx+wide*.12f,safeTop+maxH*.76f,accent,max(1f,w*.0015f))
                caption(cfg.subtitle,cx,safeTop+maxH*.84f,wide*.90f,min(w*.029f,maxH*.07f),secondary)
                caption(cfg.signature,cx,safeTop+maxH*.95f,wide*.90f,min(w*.028f*cfg.signatureScale,maxH*.075f),accent,titleFont,400)
            }
            S.HYP_01 -> digital("sans-serif-light",300,w*0.25f,tracking=0.07f,dateBelow=true)
            S.HYP_02 -> digital("sans-serif-black",900,w*0.52f,0.90f,1.05f,dateBelow=true)
            S.HYP_03 -> editorial(0)
            S.HYP_04 -> editorial(1)
            S.HYP_05 -> editorial(2)
            S.HYP_06 -> stacked(diamond=true)
            S.HYP_07 -> stacked(diagonal=true,diamond=true,font="serif")
            S.HYP_08 -> {
                val digits=time.filter{it.isDigit()};val step=maxH*0.88f/digits.length.coerceAtLeast(1)
                for(i in digits.indices)glyph(digits[i].toString(),cx,safeTop+step*(i+0.65f),wide*0.5f,step*0.82f,"sans-serif-condensed",800,w*0.23f,toneRole=if(i<hours.length)1 else 2)
            }
            S.HYP_09 -> {
                glyph(time,cx,safeTop+maxH*0.36f,wide,maxH*0.48f,"serif",400,w*0.33f)
                caption(cfg.signature,cx,safeTop+maxH*0.71f,wide,min(w*.075f*cfg.signatureScale,maxH*.14f),accent,if(cfg.magazineFont=="preset")"cursive" else cfg.magazineFont,500)
                caption(cfg.subtitle,cx,safeTop+maxH*0.91f,wide,w*0.029f,secondary)
            }
            S.HYP_10 -> editorial(3)
            S.HYP_11 -> digital("sans-serif-medium",600,w*0.34f,1f,1.12f,3)
            S.HYP_12 -> {
                glyph(hours,cx-wide*0.25f,adjusted,wide*0.45f,maxH*0.73f,"sans-serif-condensed",800,w*0.39f,primary,0.83f,1.4f,toneRole=1)
                glyph(minutes,cx+wide*0.25f,adjusted,wide*0.45f,maxH*0.48f,"serif",400,w*0.27f,accent,toneRole=2)
                if(cfg.showDate)caption(date,cx,safeBottom-maxH*0.08f,wide,w*0.029f)
            }
            // [BARU] All new presets share the new recipe renderer.
            else -> morphFace(style.name.removePrefix("XM_").toIntOrNull()?:47)
        }
        if(cfg.showSeconds && !style.name.startsWith("XM_") && style !in listOf(S.SAM_04,S.SAM_05,S.SAM_06,S.SAM_07,S.SAM_08))
            caption(now.second.toString().padStart(2,'0'),right-w*0.03f,safeTop+w*0.019f,w*0.1f,w*0.028f,secondary,"monospace")
        if(layer!=-1)canvas.restoreToCount(layer)
        canvas.restore()
    }
}
