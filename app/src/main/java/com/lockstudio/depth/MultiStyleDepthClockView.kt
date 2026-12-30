package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// [BARU] Shared view for both lockscreen engines and settings preview.
// The renderer retains the original center-cropped three-layer composition.
internal open class MultiStyleDepthClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    // [BARU] The requested replacement collection. Old designs migrate by ID.
    // [BARU] New categories; old styles survive only for compatibility.
    enum class Collection(val title: String) { IOS("iOS"), SAMSUNG("One UI"), HYPER("HyperOS"), EXPRESSIVE("Expressive"), ARTISTIC("Artistic"), PLAYFUL("Playful"), ANALOG("Analog"), ELEGANT("Elegant"), CLASSIC("Classic"), GRAPHIC("Graphic"), DIGITAL("Digital"), WORDS("Words"), GRAFFITI("Graffiti") } // [BARU]
    enum class ClockStyle(val title: String, val collection: Collection, val detail: String) {
        IOS_01("Classic Digital", Collection.IOS, "ROUNDED CLASSIC"),
        IOS_02("Liquid Glass", Collection.IOS, "REFRACTED GLYPHS"),
        IOS_03("Giant Stretch", Collection.IOS, "TALL CONDENSED"),
        IOS_04("Compact Clock", Collection.IOS, "DATE IN ONE ROW"),
        IOS_05("Solid Bold", Collection.IOS, "HEAVY SOLID"),
        IOS_06("Ultra Thin", Collection.IOS, "WIDE TRACKING"),
        IOS_07("Rounded Digital", Collection.IOS, "SOFT TERMINALS"),
        IOS_08("Serif Luxury", Collection.IOS, "ROMAN DATE"),
        IOS_09("Depth Portrait", Collection.IOS, "SUBJECT ADAPTIVE"),
        IOS_10("Spatial Glass", Collection.IOS, "DIRECTIONAL GLASS"),
        // [BARU] Extra iPhone-inspired faces; original gallery remains available.
        IOS_11("Tall Crystal", Collection.IOS, "EXTRA TALL GLASS"),
        IOS_12("Tall Outline", Collection.IOS, "HOLLOW TALL"),
        IOS_13("Tall Gradient", Collection.IOS, "TINTED GRADIENT"),
        IOS_14("Tall Mono", Collection.IOS, "MONOSPACED TALL"),
        IOS_15("Tall Serif", Collection.IOS, "EDITORIAL TALL"),
        IOS_16("Tall Heavy", Collection.IOS, "EXTRA BOLD TALL"),
        SAM_01("Classic Digital", Collection.SAMSUNG, "LEFT DATE"),
        SAM_02("One UI Duo", Collection.SAMSUNG, "TWO ROWS"),
        SAM_03("Adaptive Tall", Collection.SAMSUNG, "CONTOUR FIT"),
        SAM_04("Analog Classic", Collection.SAMSUNG, "NUMERAL DIAL"),
        SAM_05("Analog Minimal", Collection.SAMSUNG, "FOUR INDICES"),
        SAM_06("Luxury Analog", Collection.SAMSUNG, "METALLIC DIAL"),
        SAM_07("Retro LCD", Collection.SAMSUNG, "LCD DISPLAY"),
        SAM_08("Seven Segment", Collection.SAMSUNG, "GEOMETRIC DIGITS"),
        SAM_09("Word Clock", Collection.SAMSUNG, "ENGLISH / MALAY"),
        SAM_10("Outline Clock", Collection.SAMSUNG, "HOLLOW VECTOR"),
        SAM_11("Artistic Clock", Collection.SAMSUNG, "ASYMMETRIC"),
        SAM_12("Animated Clock", Collection.SAMSUNG, "CHANGED DIGIT MOTION"),
        SAM_13("GIF Clock", Collection.SAMSUNG, "LOCAL ANIMATED ART"),
        SAM_14("Weather Clock", Collection.SAMSUNG, "LIVE WEATHER CACHE"),
        SAM_15("Dual Timezone", Collection.SAMSUNG, "TWO ZONES"),
        SAM_16("Custom ClockFace", Collection.SAMSUNG, "EDITABLE ELEMENTS"),
        SAM_17("Editorial Studio", Collection.SAMSUNG, "TITLE AND SIGNATURE"), // [BARU] Original LockStudio editorial face.
        HYP_01("Classic Minimal", Collection.HYPER, "SPACED MINIMAL"),
        HYP_02("Classic Giant", Collection.HYPER, "EDGE TO EDGE"),
        HYP_03("Magazine Cover", Collection.HYPER, "EDITORIAL COVER"),
        HYP_04("Fashion Editorial", Collection.HYPER, "HAUTE TYPOGRAPHY"),
        HYP_05("Cinematic Poster", Collection.HYPER, "LETTERBOX"),
        HYP_06("Rhombus Classic", Collection.HYPER, "DIAMOND STACK"),
        HYP_07("Rhombus Artistic", Collection.HYPER, "DIAGONAL"),
        HYP_08("Vertical Typography", Collection.HYPER, "VERTICAL DIGITS"),
        HYP_09("Signature Clock", Collection.HYPER, "PERSONALISED"),
        HYP_10("Depth Magazine", Collection.HYPER, "MASKED EDITORIAL"),
        HYP_11("Soft Light Glass", Collection.HYPER, "FROSTED PASTEL"),
        HYP_12("Variable Typography", Collection.HYPER, "MIXED TYPE"),
        // [BARU] Independently rendered XMorph-inspired replacement collection.
        XM_01("Swash", Collection.EXPRESSIVE, "Expressive"),
        XM_02("Bubble", Collection.EXPRESSIVE, "Expressive"),
        XM_03("Sticker", Collection.EXPRESSIVE, "Expressive"),
        XM_04("Puff", Collection.EXPRESSIVE, "Expressive"),
        XM_05("Flourish", Collection.EXPRESSIVE, "Expressive"),
        XM_06("Masthead", Collection.EXPRESSIVE, "Expressive"),
        XM_07("Candy", Collection.EXPRESSIVE, "Expressive"),
        XM_08("Die Cut", Collection.EXPRESSIVE, "Expressive"),
        XM_09("Patchwork", Collection.EXPRESSIVE, "Expressive"),
        XM_10("Pop", Collection.EXPRESSIVE, "Expressive"),
        XM_11("Doodle", Collection.ARTISTIC, "Artistic"),
        XM_12("Marker", Collection.ARTISTIC, "Artistic"),
        XM_13("Graffiti", Collection.ARTISTIC, "Artistic"),
        XM_14("Hello", Collection.ARTISTIC, "Artistic"),
        XM_15("Journal", Collection.ARTISTIC, "Artistic"),
        XM_16("Chalkboard", Collection.ARTISTIC, "Artistic"),
        XM_17("Zine", Collection.ARTISTIC, "Artistic"),
        XM_18("Scribble", Collection.ARTISTIC, "Artistic"),
        XM_19("Hand", Collection.ARTISTIC, "Artistic"),
        XM_20("Space", Collection.PLAYFUL, "Playful"),
        XM_21("Garden", Collection.PLAYFUL, "Playful"),
        XM_22("Kitty", Collection.PLAYFUL, "Playful"),
        XM_23("Party", Collection.PLAYFUL, "Playful"),
        XM_24("Daydream", Collection.PLAYFUL, "Playful"),
        XM_25("Comic", Collection.PLAYFUL, "Playful"),
        XM_26("Wavy", Collection.PLAYFUL, "Playful"),
        XM_27("Love Note", Collection.PLAYFUL, "Playful"),
        XM_28("Dial", Collection.ANALOG, "Analog"),
        XM_29("Atelier", Collection.ANALOG, "Analog"),
        XM_30("Sun & Moon", Collection.ANALOG, "Analog"),
        XM_31("Minimal", Collection.ANALOG, "Analog"),
        XM_32("Roman", Collection.ANALOG, "Analog"),
        XM_33("Station", Collection.ANALOG, "Analog"),
        XM_34("Pearl", Collection.ANALOG, "Analog"),
        XM_35("Bauhaus", Collection.ANALOG, "Analog"),
        XM_36("Ring", Collection.ANALOG, "Analog"),
        XM_37("Gilded", Collection.ELEGANT, "Elegant"),
        XM_38("Vogue", Collection.ELEGANT, "Elegant"),
        XM_39("Lumière", Collection.ELEGANT, "Elegant"),
        XM_40("Editorial", Collection.ELEGANT, "Elegant"),
        XM_41("Bodoni", Collection.ELEGANT, "Elegant"),
        XM_42("Playbill", Collection.ELEGANT, "Elegant"),
        XM_43("Couture", Collection.ELEGANT, "Elegant"),
        XM_44("Ivory", Collection.ELEGANT, "Elegant"),
        XM_45("Stacked", Collection.CLASSIC, "Classic"),
        XM_46("Inline", Collection.CLASSIC, "Classic"),
        XM_47("Crystal", Collection.CLASSIC, "Classic"),
        XM_48("Ember", Collection.CLASSIC, "Classic"),
        XM_49("Thread", Collection.CLASSIC, "Classic"),
        XM_50("Layered", Collection.CLASSIC, "Classic"),
        XM_51("Tilt", Collection.CLASSIC, "Classic"),
        XM_52("Classic", Collection.CLASSIC, "Classic"),
        XM_53("Inflate", Collection.CLASSIC, "Classic"),
        XM_54("Narrow", Collection.CLASSIC, "Classic"),
        XM_55("Quad", Collection.CLASSIC, "Classic"),
        XM_56("Glass Quad", Collection.CLASSIC, "Classic"),
        XM_57("Contrast", Collection.CLASSIC, "Classic"),
        XM_58("Big Minute", Collection.CLASSIC, "Classic"),
        XM_59("Weekday", Collection.CLASSIC, "Classic"),
        XM_60("Calendar", Collection.CLASSIC, "Classic"),
        XM_61("Staircase", Collection.GRAPHIC, "Graphic"),
        XM_62("Layer Cake", Collection.GRAPHIC, "Graphic"),
        XM_63("Tilt Duo", Collection.GRAPHIC, "Graphic"),
        XM_64("Column", Collection.GRAPHIC, "Graphic"),
        XM_65("Outline Mix", Collection.GRAPHIC, "Graphic"),
        XM_66("Wide", Collection.GRAPHIC, "Graphic"),
        XM_67("Retro", Collection.GRAPHIC, "Graphic"),
        XM_68("Sidebar", Collection.GRAPHIC, "Graphic"),
        XM_69("Diagonal", Collection.GRAPHIC, "Graphic"),
        XM_70("Terminal", Collection.DIGITAL, "Digital"),
        XM_71("Matrix", Collection.DIGITAL, "Digital"),
        XM_72("Dots", Collection.DIGITAL, "Digital"),
        XM_73("Mono", Collection.DIGITAL, "Digital"),
        XM_74("Readout", Collection.DIGITAL, "Digital"),
        XM_75("HUD", Collection.DIGITAL, "Digital"),
        XM_76("LCD", Collection.DIGITAL, "Digital"),
        XM_77("Pixel", Collection.DIGITAL, "Digital"),
        XM_78("Fluid", Collection.DIGITAL, "Digital"),
        XM_79("Spelled", Collection.WORDS, "Words"),
        XM_80("Fuzzy", Collection.WORDS, "Words"),
        XM_81("Sentence", Collection.WORDS, "Words"),
        XM_82("Shout", Collection.WORDS, "Words"),
        XM_83("Typed", Collection.WORDS, "Words"),
        XM_84("Note", Collection.WORDS, "Words"),
        XM_85("Hybrid", Collection.WORDS, "Words"),
        XM_86("Outline", Collection.WORDS, "Words"),
        // [BARU] Independent live graffiti faces, preserving every existing ID.
        XM_87("Wildstyle", Collection.GRAFFITI, "Graffiti"),
        XM_88("Bubble Graffiti", Collection.GRAFFITI, "Graffiti"),
        XM_89("Drip Graffiti", Collection.GRAFFITI, "Graffiti"),
        XM_90("Street Signature", Collection.GRAFFITI, "Graffiti"),
        XM_91("Chrome Graffiti", Collection.GRAFFITI, "Graffiti"),
        XM_92("Neon Graffiti", Collection.GRAFFITI, "Graffiti"),
        // [BARU] Original adaptive digital editions; appended to preserve existing enum ordinals.
        SAM_18("Atlas Bold", Collection.SAMSUNG, "BOLD CONDENSED • ADAPTIVE"),
        SAM_19("Needle", Collection.SAMSUNG, "HAIRLINE TALL • ADAPTIVE"),
        SAM_20("Editorial Serif", Collection.SAMSUNG, "FINE SERIF • ADAPTIVE"),
        SAM_21("Halo Outline", Collection.SAMSUNG, "HOLLOW INK • ADAPTIVE"),
        SAM_22("Mono Track", Collection.SAMSUNG, "SPACED MONO • ADAPTIVE"),
        SAM_23("Offset Stack", Collection.SAMSUNG, "OFFSET TWO ROWS • ADAPTIVE"),
        SAM_24("Twin Pillar", Collection.SAMSUNG, "SIDE BY SIDE • ADAPTIVE"),
        SAM_25("Cascade", Collection.SAMSUNG, "ASYMMETRIC STACK • ADAPTIVE"),
        // [BARU] Six original hand-drawn numeral alphabets, no third-party font or glyph assets.
        SAM_26("Bubble Pop", Collection.SAMSUNG, "SOFT SCULPTED • ARTISTIC"),
        SAM_27("Razor Fold", Collection.SAMSUNG, "ANGULAR ORIGAMI • ARTISTIC"),
        SAM_28("Ink Flow", Collection.SAMSUNG, "BRUSH CALLIGRAPHY • ARTISTIC"),
        SAM_29("Neon Circuit", Collection.SAMSUNG, "CUT CIRCUIT • ARTISTIC"),
        SAM_30("Stencil Surge", Collection.SAMSUNG, "DIAGONAL STENCIL • ARTISTIC"),
        SAM_31("Street Drift", Collection.SAMSUNG, "SLANTED GRAFFITI • ARTISTIC"),
        // [BARU] Tall monoline sculptures, designed independently for LockStudio.
        SAM_32("Contour Flow", Collection.SAMSUNG, "ORGANIC MONOLINE • ADAPTIVE"),
        SAM_33("Ultra Slim", Collection.SAMSUNG, "TALL NARROW MONOLINE • ADAPTIVE"),
        SAM_34("Sculpted Tall", Collection.SAMSUNG, "ASYMMETRIC MONOLINE SCULPTURE • ADAPTIVE"),
        SAM_35("Meridian", Collection.SAMSUNG, "SHAPED TWO-TIER • ADAPTIVE"); // [BARU] Original LockStudio typography.
        // [BARU] Shared resizing and safe bounds.
        // [BARU] Every adaptive edition, including the sculpted vector digit collection.
        val sculptureEdition:Boolean get()=when(this){ // [BARU] Three dedicated monoline engines.
            SAM_32,SAM_33,SAM_34->true
            else->false
        }
        val artisticEdition:Boolean get()=when(this){
            SAM_26,SAM_27,SAM_28,SAM_29,SAM_30,SAM_31->true
            else->sculptureEdition
        }
        val adaptiveEdition:Boolean get()=when(this){
            SAM_18,SAM_19,SAM_20,SAM_21,SAM_22,SAM_23,SAM_24,SAM_25,SAM_35->true
            else->artisticEdition
        }
        val adjustable:Boolean get()=this==SAM_01||this==SAM_02||this==SAM_03||adaptiveEdition||name.startsWith("IOS_")
        companion object {
            fun restored(value:String?):ClockStyle {
                val face=entries.firstOrNull{it.name==value}?:return SAM_02
                return when {
                    face==IOS_13||face==IOS_03||face==IOS_09->SAM_03
                    face==IOS_12->SAM_10
                    face.name.startsWith("IOS_")->SAM_01
                    // [BARU] Old profiles remain readable but only Studio faces can render.
                    face.collection==Collection.SAMSUNG->face
                    face in setOf(HYP_03,HYP_04,HYP_05,HYP_09,HYP_10)->SAM_17
                    face in setOf(HYP_02,HYP_08)->SAM_03
                    face.collection==Collection.ANALOG->SAM_05
                    face.collection==Collection.WORDS->SAM_09
                    face.collection==Collection.DIGITAL->SAM_08
                    else->SAM_02
                }
            }
            // [BARU] One original modern Studio collection; retain old enum IDs only for migration.
            fun gallery():List<ClockStyle> = listOf(
                SAM_02,SAM_01,SAM_03,SAM_18,SAM_19,SAM_20,SAM_21,SAM_22,SAM_23,SAM_24,SAM_25, // [BARU] Adaptive editions first.
                SAM_26,SAM_27,SAM_28,SAM_29,SAM_30,SAM_31, // [BARU] Original vector-art digits.
                SAM_32,SAM_33,SAM_34,SAM_35, // [BARU] Tall monoline sculptures and Meridian.
                SAM_17,SAM_04,SAM_05,SAM_06,SAM_07,SAM_08,
                SAM_09,SAM_10,SAM_11,SAM_12,SAM_13,SAM_14,SAM_15,SAM_16)
            val mediaAndEditorial=setOf(SAM_13,SAM_15,SAM_17)
        }
    }
    enum class DepthMode(val title: String) {
        // [BARU] Display names only: FOLLOW_SHAPE remains the persisted legacy identifier.
        STANDARD("Standard Depth"), FOLLOW_SHAPE("Adaptive Contour"),
        // [BARU] Straight ultra-tall numerals behind the real foreground silhouette.
        ADAPTIVE_TALL("Adaptive Tall"), AQUATIC("Aquatic Depth")
    }


    internal var layerProvider: () -> DepthStore.Layers? = { null }
    // [BARU] Local gallery style override, independent of saved preferences.
    internal var sampleStyle: ClockStyle? = null
    // [BARU] Unsaved dialog preview, local to this view.
    internal var sampleClockConfig: ClockConfig? = null
    internal var previewNotificationCount:Int?=null // [BARU] Only the editor sets sample count.
    private val depthRenderer = DepthRenderer()
    // [BARU] Handles use the actual rendered box.
    internal fun renderedClockRegion():RectF=if(!depthRenderer.renderedClockBox.isEmpty)RectF(depthRenderer.renderedClockBox) else FreeClockLayers.iosRegion(context,width.toFloat(),height.toFloat(),ClockConfig.read(context),previewNotificationCount)
    // [BARU] One pending clock tick, rather than cancel/repost on every animation frame.
    private var nextClockTick=0L
    private var nextVideoTick=0L
    private var animationTickPending=false // [BARU] Cap only optional clock animation redraws.
    private var animationTickDue=0L
    private val animationTick=Runnable{animationTickPending=false;if(isShown&&windowVisibility==VISIBLE&&clockPower.isInteractive)invalidate()}
    private fun stopFrameCallbacks(){
        removeCallbacks(clockTick);nextClockTick=0L
        removeCallbacks(videoTick);nextVideoTick=0L
        removeCallbacks(animationTick);animationTickPending=false
    }
    private val videoTick=Runnable{nextVideoTick=0L;if(isShown&&clockPower.isInteractive)invalidate()} // [BARU] At most one pending frame.
    private val clockTick=Runnable { nextClockTick=0L;if(isShown&&windowVisibility==VISIBLE&&clockPower.isInteractive)invalidate() } // [BARU]
    private val clockPower by lazy { context.getSystemService(android.os.PowerManager::class.java) }
    internal var sampleTheme: String? = null
    internal var animateClock: Boolean = true
    // [BARU] Sensor lifecycle is tied to this actual visible view.
    private val parallax by lazy { ClockParallax(this) }
    // [BARU] Wake animation leaves wallpaper and authentication fully opaque.
    private var wakeAt=-1L
    // [BARU] Native Activity can be preloaded while the panel is asleep.
    // Start the animation on the first interactive draw, not on early attachment.
    internal fun restartWakeMotion(){wakeAt=-1L;depthRenderer.scene.restart();invalidate()}
    /** Time since the screen came on, or null while the staggered wake animation is off. */
    internal fun wakeSequence():Long?{
        if(sampleStyle!=null||!animateClock||wakeAt<0L||!LockEffects.on(context,LockEffects.WAKE)||
            !IntelligentStudio.motion(context)||LockPerformance.constrained(context))return null
        return android.os.SystemClock.uptimeMillis()-wakeAt
    }
    // [BARU] Media backdrop is ephemeral; never replace saved artwork or its mask.
    internal var allowAlbumBackdrop=false
    internal var allowCinematicPreview=false // [BARU] Explicit preview or active overlay only.
    internal var displayArtwork:DepthStore.Layers?=null;private set
    private var mediaCheckAt=0L
    private var mediaKey=""
    private var mediaSource:String?=null // [BARU] Source of the currently cached artwork.
    private var mediaLayers:DepthStore.Layers?=null
    // [BARU] Drop ownership immediately. Hardware Canvas display lists may still
    // reference the previous image; Android must reclaim it after rendering.
    private fun releaseMediaLayers(){
        val old=mediaLayers?:return
        if(displayArtwork===old)displayArtwork=null
        mediaLayers=null
    }
    private fun albumBackdrop():DepthStore.Layers?{
        val prefs=DepthStore.prefs(context)
        // [BARU] A newly hidden player cannot keep its artwork during the cache interval.
        if(!allowAlbumBackdrop||SafeMode.reduced||StudioV16.privateMedia(context)||!prefs.getBoolean("media_full_art",false)||!clockPower.isInteractive||
            !NowBarPolicy.allowArt(prefs.getBoolean("smart_music_allowed",false),mediaSource,LockAppPrivacy.hidden(prefs))){
            releaseMediaLayers();mediaSource=null;mediaKey="";mediaCheckAt=0L;return null
        }
        val now=android.os.SystemClock.elapsedRealtime()
        if(now-mediaCheckAt<1000L)return mediaLayers
        mediaCheckAt=now
        return runCatching{
            val media=SmartWidgets.media(context)
            val md=media?.metadata
            val art=md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)?:md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
            if(media==null||media.playbackState?.state!=android.media.session.PlaybackState.STATE_PLAYING||art==null||art.isRecycled){mediaKey="";releaseMediaLayers();return@runCatching null}
            mediaSource=media.packageName // [BARU]
            val key=media.packageName+":"+media.sessionToken.toString()+":"+md?.getString(android.media.MediaMetadata.METADATA_KEY_MEDIA_ID)+":"+md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)+":"+art.generationId+":"+art.width+":"+art.height
            if(key==mediaKey&&mediaLayers!=null)return@runCatching mediaLayers
            releaseMediaLayers() // [BARU] The old scaled copy is no longer rendered.
            val scale=minOf(1f,1080f/maxOf(art.width,art.height))
            val width=maxOf(1,(art.width*scale).roundToInt());val height=maxOf(1,(art.height*scale).roundToInt())
            val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            val cv=Canvas(bitmap);cv.drawBitmap(art,null,RectF(0f,0f,width.toFloat(),height.toFloat()),Paint(Paint.FILTER_BITMAP_FLAG))
            cv.drawColor(0x44000000)
            val matte=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            mediaKey=key;DepthStore.Layers(bitmap,matte).also{mediaLayers=it}
        }.getOrElse{mediaKey="";releaseMediaLayers();null}
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow();restartWakeMotion()}
    internal fun actualClockBottom():Float?=depthRenderer.accessoryClockBottom() // [BARU] Shared real ink placement.
    internal fun widgetArrangement()=depthRenderer.widgetArrangement
    internal fun keepWidgetsBelow(below:Boolean){
        if(depthRenderer.widgetsBelowClock!=below){depthRenderer.widgetsBelowClock=below;invalidate()}
    }
    override fun onDetachedFromWindow() { stopFrameCallbacks();parallax.stop();releaseMediaLayers();depthRenderer.release();mediaSource=null;displayArtwork=null;mediaKey="";mediaCheckAt=0L;super.onDetachedFromWindow() } // [BARU]
    override fun onWindowVisibilityChanged(visibility:Int) { super.onWindowVisibilityChanged(visibility); if(visibility!=VISIBLE){parallax.stop();stopFrameCallbacks();wakeAt=-1L}else restartWakeMotion() }
    override fun onVisibilityChanged(changedView:View,visibility:Int) { super.onVisibilityChanged(changedView,visibility); if(isAttachedToWindow){if(!isShown){parallax.stop();stopFrameCallbacks();wakeAt=-1L}else invalidate()} }
    override fun draw(canvas:Canvas){
        val measure=allowAlbumBackdrop&&isShown&&windowVisibility==VISIBLE&&clockPower.isInteractive
        val started=if(measure)System.nanoTime() else 0L
        super.draw(canvas)
        if(measure)LockPerformance.record(System.nanoTime()-started,display?.refreshRate?:60f)
    }
    // [BARU] Clock and chrome animations share one pending adaptive wake-up.
    internal fun requestMotionFrame(){
        if(!isShown||windowVisibility!=VISIBLE||!clockPower.isInteractive)return
        val delay=LockPerformance.animationDelay(context)
        if(delay==0L){
            if(animationTickPending){removeCallbacks(animationTick);animationTickPending=false}
            postInvalidateOnAnimation()
        }else requestFrameIn(delay)
    }
    /** One pending frame at most; an earlier wish replaces a later one. */
    internal fun requestFrameIn(delay:Long){
        if(!isShown||windowVisibility!=VISIBLE||!clockPower.isInteractive)return
        val due=android.os.SystemClock.uptimeMillis()+delay
        if(animationTickPending&&animationTickDue<=due)return
        removeCallbacks(animationTick)
        animationTickPending=true;animationTickDue=due
        postDelayed(animationTick,delay)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val visible=isShown&&windowVisibility==VISIBLE&&clockPower.isInteractive // [BARU]
        val prefs=DepthStore.prefs(context)
        val motion=animateClock&&visible&&IntelligentStudio.motion(context)&&!LockPerformance.constrained(context) // [BARU]
        parallax.update(motion&&sampleStyle==null)
        val nowUptime=android.os.SystemClock.uptimeMillis()
        if(!visible)wakeAt=-1L else if(wakeAt<0L)wakeAt=nowUptime
        val elapsed=if(wakeAt<0L)Long.MAX_VALUE else nowUptime-wakeAt
        val fade=motion&&sampleStyle==null&&prefs.getBoolean("clock_wake_animation",true)&&
            prefs.getBoolean("master_animate",true)&&!prefs.getBoolean("master_low_power",false)&&
            android.animation.ValueAnimator.areAnimatorsEnabled()&&elapsed in 0L until 260L
        val sequence=wakeSequence()?.takeIf{WakeSequence.running(it)}
        val alpha=if(sequence!=null)(255f*WakeSequence.progress(WakeSequence.Stage.CLOCK,sequence)).roundToInt() else if(fade)ScreenMotionPolicy.clockOpacity(elapsed) else 255
        val album=if(visible)albumBackdrop() else {releaseMediaLayers();mediaSource=null;mediaKey="";mediaCheckAt=0L;null} // [BARU] No hidden album cache.
        val cinematicActive=album==null&&motion&&prefs.getBoolean("master_animate",true)&&!prefs.getBoolean("master_low_power",false)&&(allowAlbumBackdrop||allowCinematicPreview)&&CinematicStudio.enabled(context)&&!StudioWall.linked(layerProvider()) // [BARU]
        val cinematic=if(cinematicActive)CinematicStudio.frame(context) else null
        displayArtwork=album?:cinematic?:layerProvider()
        val zooming=motion&&sampleStyle==null&&prefs.getBoolean("wallpaper_wake_zoom",false)&&
            android.animation.ValueAnimator.areAnimatorsEnabled()&&!prefs.getBoolean("master_low_power",false)&&elapsed in 0L..360L
        val zoom=if(zooming)ScreenMotionPolicy.wallpaperZoom(elapsed) else 1f
        depthRenderer.render(canvas,context,displayArtwork,width,height,sampleStyle,sampleTheme,motion,parallax.x,parallax.y,sampleClockConfig,alpha,album!=null,zoom,cinematicMode=cinematic!=null,notificationCountOverride=previewNotificationCount)
        if(visible) {
            val interval=if(StudioV16.seconds(context))1000L else 60000L
            val now=System.currentTimeMillis()
            val due=now-now%interval+interval+30L
            if(nextClockTick!=due){removeCallbacks(clockTick);nextClockTick=due;postDelayed(clockTick,(due-now).coerceAtLeast(1L))}
        }else if(nextClockTick!=0L){removeCallbacks(clockTick);nextClockTick=0L}
        // [BARU] Keep wake/touch responsive; throttle only self-scheduled clock motion.
        val sceneFrame=if(motion)depthRenderer.scene.nextFrame else null
        if(motion&&(depthRenderer.clockAnimating||fade||zooming||sequence!=null||sceneFrame==0L)){
            requestMotionFrame()
        }else if(sceneFrame!=null)requestFrameIn(sceneFrame)
        // [BARU] A pending shared chrome frame remains valid if clock motion ends.
        if(cinematicActive){
            val uptime=android.os.SystemClock.uptimeMillis()
            val due=uptime-uptime%250L+250L
            if(nextVideoTick!=due){removeCallbacks(videoTick);nextVideoTick=due;postDelayed(videoTick,(due-uptime).coerceAtLeast(1L))}
        }else if(nextVideoTick!=0L){removeCallbacks(videoTick);nextVideoTick=0L} // [BARU] No animation callback backlog.
    }

    // Persist normalized controls, preserving legacy clock position/size/color.
    data class AutoFit(val position: Int, val stretch: Int, val curve: Int) {
        fun applyTo(editor: SharedPreferences.Editor): SharedPreferences.Editor =
            editor.putInt("position", position)
                .putInt("clock_stretch", stretch)
                .putInt("clock_curve", curve)
    }

    companion object {
        // [BARU] Migrate removed duplicate presets without clearing settings.
        fun style(prefs: SharedPreferences): ClockStyle = named(prefs.getString("clock_style", ClockStyle.SAM_02.name)) ?: ClockStyle.SAM_02
        /** [BARU] Null for a name that no version of LockStudio has used. */
        fun named(saved: String?): ClockStyle? {
            val migrated = when(saved) {
                "IOS_27_GLASS" -> "IOS_02"
                "IOS_GLASS_OUTLINE" -> "SAM_10"
                "IOS_SERIF" -> "IOS_08"
                "IOS_MONO" -> "SAM_07"
                "IOS_COMPACT" -> "IOS_04"
                "HYPER_OS_MAGAZINE" -> "HYP_03"
                "HYPER_CLASSIC_LEFT" -> "SAM_01"
                "HYPER_RHOMBUS" -> "HYP_06"
                "HYPER_MAGAZINE_VERTICAL" -> "HYP_08"
                "HYPER_EDITORIAL_SPLIT" -> "HYP_07"
                "SAMSUNG_ONE_UI" -> "SAM_01"
                "SAMSUNG_SEGMENT" -> "SAM_08"
                "SAMSUNG_ANALOG" -> "SAM_04"
                "SAMSUNG_CAPSULE" -> "IOS_07"
                "HYPER_WORDS" -> "SAM_09"
                "SAMSUNG_BLOCKS" -> "SAM_16"
                "IOS_SOLID" -> "IOS_05"
                "IOS_TALL" -> "IOS_03"
                "IOS_LIGHT" -> "IOS_06"
                "IOS_ROUNDED" -> "IOS_07"
                "IOS_SERIF_BOLD" -> "IOS_08"
                "IOS_CONDENSED" -> "IOS_03"
                "IOS_HEAVY" -> "IOS_05"
                "HYPER_CLASSIC" -> "HYP_01"
                "HYPER_CLASSIC_BIG" -> "SAM_02"
                "HYPER_RHOMBUS_MINI" -> "HYP_06"
                "HYPER_MAGAZINE_SERIF" -> "HYP_04"
                "HYPER_MAGAZINE_OUTLINE" -> "SAM_10"
                "HYPER_POSTER" -> "HYP_05"
                "HYPER_MINIMAL" -> "HYP_01"
                "SAMSUNG_STRETCH" -> "SAM_03"
                "SAMSUNG_DIGITAL_BOLD" -> "IOS_05"
                "SAMSUNG_DIGITAL_LIGHT" -> "IOS_06"
                "SAMSUNG_STACK" -> "SAM_02"
                "SAMSUNG_STACK_BOLD" -> "SAM_02"
                "SAMSUNG_SERIF" -> "IOS_08"
                "SAMSUNG_MONO" -> "SAM_07"
                "SAMSUNG_ANALOG_MINIMAL" -> "SAM_05"
                "SAMSUNG_ANALOG_ROMAN" -> "SAM_06"
                "SAMSUNG_SPLIT" -> "SAM_11"
                else -> saved
            }
            // [BARU] Keep the selected SAM design.
            return if(ClockStyle.entries.none{it.name==migrated})null else ClockStyle.restored(migrated)
        }
        fun depthMode(prefs: SharedPreferences): DepthMode =
            DepthMode.entries.firstOrNull { it.name == prefs.getString("depth_mode", DepthMode.STANDARD.name) }
                ?: DepthMode.STANDARD

        // Sample the actual ML Kit alpha mask, accounting for the same
        // frame used by DepthRenderer. Do not rescan on every draw.
        // The robust column percentile avoids a stray opaque pixel at the edge.
        fun autoFitToWallpaperSubject(foreground: Bitmap, screenAspect: Float): AutoFit? {
            if (foreground.width < 2 || foreground.height < 2 || foreground.isRecycled) return null
            val software = if (foreground.config == Bitmap.Config.HARDWARE)
                foreground.copy(Bitmap.Config.ARGB_8888, false) ?: return null else foreground
            try {
                val aspect = screenAspect.coerceIn(0.30f, 2.0f)
                val frame = WallpaperFrame.of(foreground)
                val scale = frame.scale(software.width, software.height, aspect, 1f)
                val left = Framing.start(aspect, software.width * scale, frame.x)
                val top = Framing.start(1f, software.height * scale, frame.y)
                val yStep = max(1, software.height / 220)
                val contour = ArrayList<Pair<Float, Float>>()
                for (column in 0..40) {
                    val fraction = 0.12f + column / 40f * 0.76f
                    val x = ((aspect * fraction - left) / scale).roundToInt()
                    if (x !in 0 until software.width) continue
                    val startY = max(0, (-top / scale).toInt())
                    val endY = min(software.height - 1, ((1f - top) / scale).toInt())
                    var consecutive = 0
                    var first = 0
                    for (y in startY..endY step yStep) {
                        if (Color.alpha(software.getPixel(x, y)) > 150) {
                            if (consecutive == 0) first = y
                            consecutive++
                            if (consecutive >= 3) {
                                contour.add(fraction to (top + first * scale).coerceIn(0f, 1f))
                                break
                            }
                        } else consecutive = 0
                    }
                }
                if (contour.size < 4) return null
                val ys = contour.map { it.second }.sorted()
                val subjectTop = ys[(ys.lastIndex * 0.2f).toInt()]
                val middle = contour.filter { abs(it.first - 0.5f) < 0.15f }.map { it.second }
                val sides = contour.filter { abs(it.first - 0.5f) >= 0.15f }.map { it.second }
                // A positive curve raises the center of the clock above a rounded
                // head; negative reverses the arch. Small bounded offsets only.
                val curve = if (middle.isNotEmpty() && sides.isNotEmpty())
                    ((sides.average() - middle.average()) * 100.0).roundToInt().coerceIn(-18, 18)
                else 0
                return AutoFit(
                    ((subjectTop + 0.045f) * 100f).roundToInt().coerceIn(22, 43),
                    ((0.95f + subjectTop * 1.1f) * 100f).roundToInt().coerceIn(95, 155),
                    curve
                )
            } catch (_: Exception) {
                return null
            } finally {
                if (software !== foreground) software.recycle()
            }
        }
    }
}


// [BARU] Small cached alpha contour for the actual cropped foreground.
// Sampling is bounded and performed once per bitmap per renderer, not every frame.
internal class SubjectContour private constructor(private val tops: FloatArray,
                                                   private val sourceAspect: Float) {
    fun heightAt(x: Float, aspect: Float): Float? {
        val dw = max(aspect, sourceAspect)
        val dh = max(1f, aspect / sourceAspect)
        val left = (aspect - dw) / 2f
        val top = (1f - dh) / 2f
        return project(tops,x,aspect,1f,left,top,dw,dh)
    }

    // [BARU] The foreground plane moves independently of the wallpaper during parallax.
    fun screenHeight(x:Float,w:Float,h:Float,crop:RectF?):Float? =
        if(crop==null)heightAt(x,w/h) else project(tops,x,w,h,crop.left,crop.top,crop.width(),crop.height())

    companion object {
        // [BARU] Project a normalized screen column through the actual depth mask destination.
        fun project(tops:FloatArray,x:Float,w:Float,h:Float,left:Float,top:Float,dw:Float,dh:Float):Float? {
            if(tops.isEmpty()||w<=0f||h<=0f||dw<=0f||dh<=0f)return null
            val u=(x.coerceIn(0f,1f)*w-left)/dw
            if(u !in 0f..1f)return null
            val k=u*tops.lastIndex
            val lo=k.toInt()
            val a=tops[lo]
            if(!a.isFinite())return null
            val fraction=k-lo
            val b=if(fraction==0f)a else tops[min(tops.lastIndex,lo+1)]
            if(!b.isFinite())return null
            val y=(top+(a+(b-a)*fraction)*dh)/h
            return if(y.isFinite())y.coerceIn(0f,1f) else null
        }

        fun from(bitmap: Bitmap): SubjectContour? {
            if (bitmap.isRecycled || bitmap.width < 2 || bitmap.height < 2) return null
            val copy = if (bitmap.config == Bitmap.Config.HARDWARE)
                bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null else bitmap
            try {
                val values = FloatArray(65) { Float.NaN }
                val step = max(1, copy.height / 180)
                for (i in values.indices) {
                    val x = (i.toFloat() / values.lastIndex * (copy.width-1)).roundToInt()
                    var run = 0
                    var first = 0
                    for (y in 0 until copy.height step step) {
                        if (Color.alpha(copy.getPixel(x,y)) > 150) {
                            if (run == 0) first = y
                            if (++run >= 3) { values[i] = first.toFloat()/copy.height; break }
                        } else run = 0
                    }
                }
                if (values.count { it.isFinite() } < 5) return null
                // Fill short internal gaps only; absent subject columns stay absent.
                for (i in 1 until values.lastIndex) if (!values[i].isFinite()) {
                    val l = (i-1 downTo max(0,i-3)).firstOrNull { values[it].isFinite() }
                    val r = (i+1..min(values.lastIndex,i+3)).firstOrNull { values[it].isFinite() }
                    if (l != null && r != null) values[i] = values[l] + (values[r]-values[l])*(i-l)/(r-l)
                }
                val smoothed = values.copyOf()
                for (i in 1 until values.lastIndex) if (values[i].isFinite()) {
                    val neighbors = (i-1..i+1).map { values[it] }.filter { it.isFinite() }
                    smoothed[i] = neighbors.average().toFloat()
                }
                return SubjectContour(smoothed, copy.width.toFloat()/copy.height)
            } catch (_: Exception) { return null }
            finally { if (copy !== bitmap) copy.recycle() }
        }
    }
}

