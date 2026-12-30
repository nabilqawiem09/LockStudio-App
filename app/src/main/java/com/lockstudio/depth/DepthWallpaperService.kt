package com.lockstudio.depth

import android.content.Context
import android.content.Intent // [BARU]
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import android.text.format.DateFormat
import android.util.AtomicFile
import android.util.Log
import android.view.SurfaceHolder
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// [BARU] Both layers are persisted in one atomic file so they cannot mismatch.
internal object DepthStore {
    // [BARU] Optional pre-rendered portrait; original source and AI masks stay intact.
    data class Layers(val background: Bitmap, val foreground: Bitmap, val scene: Bitmap?=null, val portrait:Bitmap?=null, val spatial:Bitmap?=null,val focus:Bitmap?=null,val human:Bitmap?=null,val editedMask:Bitmap?=null,
        /** The picture at the chosen level, only for drawing: its pixels may live in graphics memory. */ val sharp:Bitmap?=null,
        /** Where [sharp] may cover [portrait]. */ val detail:Bitmap?=null) // [BARU] Independent human and edited alpha layers.

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("depth_settings", Context.MODE_PRIVATE)

    private fun file(context: Context) = AtomicFile(File(context.filesDir, "depth_layers.bin"))
    // [BARU] Lightweight presence check for photo widget readiness; never decode
    // a full wallpaper repeatedly during a widget frame.
    fun hasArtwork(context:Context):Boolean=runCatching{
        val directory=activeDirectory(context)
        (directory!=null&&File(directory,"background.png").isFile&&File(directory,"foreground.png").isFile)||
            File(context.filesDir,"depth_layers.bin").isFile
    }.getOrDefault(false)

    // [BARU] Store two real PNG files in one versioned directory. Publish only
    // after both files are durable, so the engine never mixes different images.
    private fun activeFile(context: Context) =
        AtomicFile(File(context.filesDir, "active_depth_layers"))

    fun activeDirectory(context: Context): File? {
        val name = try {
            activeFile(context).openRead().bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        } catch (_: java.io.FileNotFoundException) {
            return null
        }
        require(name.matches(Regex("depth-[a-f0-9-]{36}")))
        return File(context.filesDir, name)
    }

    // The large picture comes from [photo] for a new wallpaper, and otherwise stays the same.
    @Synchronized
    fun save(context: Context, layers: Layers, photo: File? = null, newPicture: Boolean = false) {
        require(layers.background.width == layers.foreground.width &&
            layers.background.height == layers.foreground.height)
        val previous = activeDirectory(context)
        val directory = File(context.filesDir, "depth-" + UUID.randomUUID().toString())
        check(directory.mkdir()) { "Cannot create wallpaper directory" }
        try {
            fun writePng(bitmap: Bitmap, name: String) {
                FileOutputStream(File(directory, name)).use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    output.fd.sync()
                }
            }
            writePng(layers.background, "background.png")
            writePng(layers.foreground, "foreground.png")
            // [BARU] Preserve the original subject mask; scene mask is a separate optional layer.
            layers.scene?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"scene.png")}
            // [BARU] Publish the optional portrait with the same atomic wallpaper generation.
            layers.portrait?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"portrait.png")}
            // [BARU] Spatial background belongs to the same atomic generation.
            layers.spatial?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"spatial.png")}
            layers.focus?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"focus.png")} // [BARU]
            layers.human?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"human.png")}
            layers.editedMask?.let{require(it.width==layers.background.width&&it.height==layers.background.height);writePng(it,"edited_mask.png")}
            (if (newPicture) photo else previous)?.let { from ->
                for (name in PhotoQuality.files) {
                    val file = File(from, name)
                    if (file.isFile) file.inputStream().use { input ->
                        FileOutputStream(File(directory, name)).use { output -> input.copyTo(output); output.fd.sync() }
                    }
                }
            }
            val atomic = activeFile(context)
            val output = atomic.startWrite()
            try {
                output.write(directory.name.toByteArray(Charsets.UTF_8))
                atomic.finishWrite(output)
            } catch (error: Throwable) {
                atomic.failWrite(output)
                throw error
            }
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
        // Another picture starts centred.
        if (newPicture) WallpaperFrame.clear(prefs(context))
        WallpaperFrame.set(layers, WallpaperFrame.read(prefs(context)))
        previous?.takeIf { it != directory }?.deleteRecursively()
    }

    // [BARU] Profiles copy a coherent saved generation, not individual live bitmaps.
    @Synchronized fun copyProfileLayers(context:Context,target:File){
        if(activeDirectory(context)==null)ensurePngLayers(context,requireNotNull(load(context)))
        val source=requireNotNull(activeDirectory(context))
        WallpaperProfiles.fileNames.forEach{name->
            val f=File(source,name)
            if(f.isFile)f.copyTo(File(target,name))
        }
    }
    @Synchronized fun activateProfileLayers(context:Context,source:File){
        val previous=activeDirectory(context)
        val target=File(context.filesDir,"depth-"+UUID.randomUUID().toString())
        check(target.mkdir())
        try{
            for(name in WallpaperProfiles.fileNames){
                val input=File(source,name)
                if(input.isFile)input.inputStream().use{stream->
                    FileOutputStream(File(target,name)).use{output->stream.copyTo(output);output.fd.sync()}
                }
            }
            check(File(target,"background.png").isFile&&File(target,"foreground.png").isFile)
            val atomic=activeFile(context);val out=atomic.startWrite()
            try{out.write(target.name.toByteArray(Charsets.UTF_8));atomic.finishWrite(out)}
            catch(e:Throwable){atomic.failWrite(out);throw e}
        }catch(e:Throwable){target.deleteRecursively();throw e}
        previous?.takeIf{it!=target}?.deleteRecursively()
    }

    // [BARU] Migrate installations that used the older combined PNG container.
    @Synchronized
    fun ensurePngLayers(context: Context, layers: Layers) {
        if (activeDirectory(context) == null) save(context, layers)
    }

    @Synchronized
    private fun saveLegacy(context: Context, layers: Layers) {
        require(layers.background.width == layers.foreground.width &&
            layers.background.height == layers.foreground.height)
        val atomic = file(context)
        val output = atomic.startWrite()
        try {
            val data = DataOutputStream(output)
            data.writeInt(0x44505431)
            for (bitmap in listOf(layers.background, layers.foreground)) {
                val buffer = ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
                val bytes = buffer.toByteArray()
                data.writeInt(bytes.size)
                data.write(bytes)
            }
            data.flush()
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    // [BARU] Read the active PNG pair directly from filesDir, including alpha.
    @Synchronized
    fun load(context: Context): Layers? { // [BARU] Timed for the diagnostics.
        val started = android.os.SystemClock.elapsedRealtime()
        return read(context)?.also { Measured.decode(context, android.os.SystemClock.elapsedRealtime() - started) }
    }
    private fun read(context: Context): Layers? = try {
        val directory = activeDirectory(context)
        if (directory == null) {
            loadLegacy(context)
        } else {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val background = requireNotNull(BitmapFactory.decodeFile(
                File(directory, "background.png").absolutePath, options))
            val foreground = requireNotNull(BitmapFactory.decodeFile(
                File(directory, "foreground.png").absolutePath, options))
            require(background.width == foreground.width && background.height == foreground.height)
            val scene=BitmapFactory.decodeFile(File(directory,"scene.png").absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height}
            // [BARU] Older installations have no portrait file and remain compatible.
            val portraitFile=File(directory,"portrait.png")
            val portrait=if(portraitFile.isFile)BitmapFactory.decodeFile(portraitFile.absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height} else null
            val spatialFile=File(directory,"spatial.png")
            val spatial=if(spatialFile.isFile)BitmapFactory.decodeFile(spatialFile.absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height} else null
            val focus=BitmapFactory.decodeFile(File(directory,"focus.png").absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height}
            val human=BitmapFactory.decodeFile(File(directory,"human.png").absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height}
            val edited=BitmapFactory.decodeFile(File(directory,"edited_mask.png").absolutePath,options)?.takeIf{it.width==background.width&&it.height==background.height}
            val sharp=PhotoQuality.load(directory,background)
            Layers(background, foreground,scene,portrait,spatial,focus,human,edited,sharp,if(sharp!=null)PhotoQuality.detail(background,portrait) else null)
                .also { WallpaperFrame.set(it, WallpaperFrame.read(prefs(context))) }
        }
    } catch (error: Exception) {
        Log.w("DepthStore", "Cannot load PNG wallpaper", error)
        loadLegacy(context)
    }

    // [BARU] For the backup: the layers cannot be replaced while they are being read.
    @Synchronized
    fun <T> withActiveLayers(context: Context, use: (File?) -> T): T = use(activeDirectory(context))

    // [BARU] A quarter of the memory, for when the full picture does not fit.
    @Synchronized
    fun loadReduced(context: Context): Layers? {
        val directory = activeDirectory(context) ?: return null
        val options = BitmapFactory.Options().apply { inSampleSize = 2 }
        val background = BitmapFactory.decodeFile(File(directory, "background.png").path, options) ?: return null
        val foreground = BitmapFactory.decodeFile(File(directory, "foreground.png").path, options)
            ?.takeIf { it.width == background.width && it.height == background.height }
            ?: Bitmap.createBitmap(background.width, background.height, Bitmap.Config.ARGB_8888)
        return Layers(background, foreground).also { WallpaperFrame.set(it, WallpaperFrame.read(prefs(context))) }
    }

    private fun loadLegacy(context: Context): Layers? = try {
        DataInputStream(file(context).openRead()).use { data ->
            check(data.readInt() == 0x44505431)
            fun bitmap(): Bitmap {
                val size = data.readInt()
                require(size in 1..32_000_000)
                val bytes = ByteArray(size)
                data.readFully(bytes)
                return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, size))
            }
            val bg = bitmap()
            val fg = bitmap()
            require(bg.width == fg.width && bg.height == fg.height)
            Layers(bg, fg).also { WallpaperFrame.set(it, WallpaperFrame.read(prefs(context))) }
        }
    } catch (error: Exception) {
        Log.d("DepthStore", "No readable saved wallpaper", error)
        null
    }
}

// [BARU] One renderer serves the activity preview and the wallpaper engine.
internal class DepthRenderer {
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val detailPaint=Paint(Paint.FILTER_BITMAP_FLAG).apply{xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)}
    // [BARU] Reuse stable graphics objects, including the depth blend operation.
    private val depthCutout=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
    private var emptyGradient:LinearGradient?=null
    private var gradientWidth=0f
    private var gradientHeight=0f
    // [BARU] Clock styles are shared across all display modes.
    private val clockPainter = MultiStyleClockPainter()
    private val gifDecoration=GifFramePlayer()
    private val aquaticWater=AquaticRenderer() // [BARU] One waterline analysis per wallpaper.
    private val glassClock=AquaticClock() // [BARU] Clear or frosted numerals for every depth mode.
    private var glassActive=false
    private var aquaticAnimating=false
    private var gifAnimating=false
    val clockAnimating get() = (clockPainter.animating&&!glassActive)||gifAnimating||aquaticAnimating
    // [BARU] Cache by foreground identity, including failed scans.
    private var contourBitmap: Bitmap? = null
    private var contour: SubjectContour? = null
    private var manualKey=""
    private var manualPath:android.graphics.Path?=null
    // [BARU] Reuse rendering geometry instead of allocating it each frame.
    private val cropRect=RectF()
    private val nearRect=RectF() // [BARU] Reused spatial foreground destination.
    private val layoutCrop=RectF() // [BARU] Stable crop before sensor translation.
    private val contourCrop=RectF() // [BARU] The same crop without the wake zoom.
    val renderedClockBox=RectF() // [BARU] Actual resize-handle geometry.
    private var magazineInkBottom:Float?=null // [BARU] Separate visible-ink geometry from drag/resize state.
    fun accessoryClockBottom():Float?=magazineInkBottom?:renderedClockBox.takeIf{!it.isEmpty}?.bottom
    /** Where the last frame left room for the widgets. */
    var widgetArrangement:WidgetArrangement?=null
        private set
    var widgetsBelowClock=false
    private val layoutMask=android.graphics.Path()
    val scene=SceneEffects() // Charging light and weather behind the subject.
    private val depthReadability=DepthReadability() // [BARU] Cached clock geometry and subject refinement.
    private val maskMatrix=android.graphics.Matrix()
    private val displayMask=android.graphics.Path()
    // [BARU] Retain final layout between clock animation frames.
    private var retryKey=""
    private var retryBitmap:Bitmap?=null
    private val retryBox=RectF()

    // [BARU] Explicit lifecycle boundary for the native lockscreen, studio
    // previews and live-wallpaper engine.
    fun release(){
        clockPainter.release();gifDecoration.release();depthReadability.release();aquaticWater.release();glassClock.release()
        contourBitmap=null;contour=null;manualKey="";manualPath=null
        retryKey="";retryBitmap=null;retryBox.setEmpty()
        renderedClockBox.setEmpty();magazineInkBottom=null;emptyGradient=null
    }

    fun render(canvas: Canvas, context: Context, layers: DepthStore.Layers?) {
        render(canvas, context, layers, canvas.width, canvas.height)
    }

    // [BARU] Render to the overlay's exact view bounds while preserving the
    // existing three-layer framed renderer for the preview and wallpaper.
    fun render(canvas: Canvas, context: Context, layers: DepthStore.Layers?, width: Int, height: Int, sampleStyle: MultiStyleDepthClockView.ClockStyle? = null, sampleTheme: String? = null, animateClock: Boolean = false, parallaxX:Float=0f, parallaxY:Float=0f, sampleClockConfig:ClockConfig?=null,clockAlpha:Int=255,albumMode:Boolean=false,wakeZoom:Float=1f,cinematicMode:Boolean=false,notificationCountOverride:Int?=null,effects:Boolean=true) { // [BARU]
        val w = width.toFloat()
        val h = height.toFloat()
        renderedClockBox.setEmpty();magazineInkBottom=null // [BARU]
        widgetArrangement=null
        if (w <= 0 || h <= 0) return
        // The opened player needs the room below the clock, so the widgets stay there with it.
        if(effects&&sampleStyle==null)WidgetPlacement.keepClear(context,w,h,
            if(albumMode||cinematicMode||widgetsBelowClock)null else NotificationFold.faces(context,layers,w,h))
        widgetArrangement=WidgetPlacement.base(context,w,h)
        val notificationCount=FreeClockLayers.notificationCount(context,notificationCountOverride) // [BARU] Stable geometry per frame.
        val prefs = DepthStore.prefs(context)
        canvas.drawColor(Color.rgb(15, 24, 43))
        var dst: RectF? = null
        // [BARU] Respect manual contour, reduced motion and low-power mode.
        // [BARU] Aquatic picks its own subject; masks painted for other modes would cut its numerals.
        // Safe mode draws the plain face in Standard Depth; the saved choice stays.
        val aquatic=!SafeMode.reduced&&MultiStyleDepthClockView.depthMode(prefs)==MultiStyleDepthClockView.DepthMode.AQUATIC&&prefs.getBoolean("depth",true)&&!albumMode
        val maskSource=if(albumMode||cinematicMode||aquatic)"auto" else DepthMaskStudio.mode(prefs,layers) // [BARU]
        val spatial=layers?.spatial?.takeIf{
            maskSource=="auto"&&prefs.getBoolean("portrait_spatial",false)&&StudioV16.powerMotion(context)&& // [BARU] Same crop in preview.
            !prefs.getBoolean("studio_reduce_motion",false)&&!LockPerformance.constrained(context)&&
            prefs.getBoolean("master_animate",true)&&!prefs.getBoolean("master_low_power",false)&&
            android.animation.ValueAnimator.areAnimatorsEnabled()&&
            (!prefs.getBoolean("portrait_enabled",false)||prefs.getBoolean("portrait_protect",true))&&
            // [BARU] Protected Auto Portrait must never expose reconstructed
            // background patches through an incomplete person matte.
            !PortraitStudio.safeFlatPortrait(PortraitStudio.settings(prefs))&&
            (StudioWall.linked(layers)||ScenicDepthMask.key(prefs).isEmpty()) // [BARU] A saved contour applies in every mode.
        }
        if (layers != null) {
            // [BARU] No blur computation on the frame path.
            val image = if(prefs.getBoolean("portrait_enabled",false))layers.portrait?:layers.background else layers.background
            // [BARU] A bounded overscan avoids exposed screen edges.
            val margin=if(spatial!=null)context.resources.displayMetrics.density*9f else 0f
            WallpaperFrame.place(cropRect,image,WallpaperFrame.of(layers.background),w,h,margin,wakeZoom.coerceIn(1f,1.06f))
            val dw = cropRect.width()
            val dh = cropRect.height()
            dst = cropRect
            layoutCrop.set(cropRect) // [BARU]
            // [BARU] Non-destructive RGB filter; never filter the depth alpha mask.
            imagePaint.colorFilter=if(albumMode)null else WallpaperFilterStudio.filter(prefs)
            try {
            if(spatial!=null){
                nearRect.set(cropRect)
                // [BARU] Bounded two-plane movement with a stationary preview.
                val intensity=StudioV16.depthMotion(context) // [BARU] Bounded independent depth controls.
                val dx=if(animateClock)StudioV16Policy.depthOffset(parallaxX,margin,intensity) else 0f
                val dy=if(animateClock)StudioV16Policy.depthOffset(parallaxY,margin,intensity) else 0f
                nearRect.offset(dx*.42f,dy*.42f)
                cropRect.offset(-dx*.28f,-dy*.28f)
                canvas.drawBitmap(spatial,null,cropRect,imagePaint)
                canvas.drawBitmap(layers.focus?:layers.foreground,null,nearRect,imagePaint)
                dst=nearRect
            }else{
                val sharp=PhotoQuality.drawable(canvas,layers,dw,dh)
                val detail=layers.detail
                if(image===layers.background)canvas.drawBitmap(sharp?:image, null, cropRect, imagePaint)
                else{
                    canvas.drawBitmap(image, null, cropRect, imagePaint)
                    if(sharp!=null&&detail!=null){
                        val layer=canvas.saveLayer(0f,0f,w,h,null)
                        canvas.drawBitmap(sharp,null,cropRect,imagePaint)
                        canvas.drawBitmap(detail,null,cropRect,detailPaint)
                        canvas.restoreToCount(layer)
                    }
                }
            }
            }finally{imagePaint.colorFilter=null}
        } else {
            if(emptyGradient==null||gradientWidth!=w||gradientHeight!=h){
                gradientWidth=w;gradientHeight=h
                emptyGradient=LinearGradient(0f,0f,w,h,intArrayOf(0xff101b36.toInt(),0xff526b89.toInt(),0xffd39b86.toInt()),null,Shader.TileMode.CLAMP)
            }
            imagePaint.shader=emptyGradient
            canvas.drawRect(0f, 0f, w, h, imagePaint)
            imagePaint.shader = null
        }

        // The lock screen effects stay out of style samples, album art, video and the home wallpaper.
        val lockEffects=effects&&sampleStyle==null&&!albumMode&&!cinematicMode
        val sceneSubject=layers?.let{it.human?:it.foreground}
        if(effects)WallpaperPalette.refresh(context,layers?.let{if(prefs.getBoolean("portrait_enabled",false))it.portrait?:it.background else it.background},
            if(albumMode)null else WallpaperFilterStudio.filter(prefs))
        if(lockEffects)scene.behindSubject(canvas,context,w,h,sceneSubject,dst,animateClock)

        // Layer 2: selectable style, position, stretch and contour.
        val mode=MultiStyleDepthClockView.depthMode(prefs).let{if(SafeMode.reduced&&it==MultiStyleDepthClockView.DepthMode.AQUATIC)MultiStyleDepthClockView.DepthMode.STANDARD else it} // [BARU] One mode snapshot for fit and occlusion.
        val follow = prefs.getBoolean("depth", true) && mode == MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE
        val style = sampleStyle ?: MultiStyleDepthClockView.style(prefs)
        val adaptive = style == MultiStyleDepthClockView.ClockStyle.IOS_09 || style == MultiStyleDepthClockView.ClockStyle.SAM_03 || style == MultiStyleDepthClockView.ClockStyle.HYP_10
        aquaticAnimating=aquatic&&animateClock&&prefs.getBoolean(AquaticPolicy.RIPPLE,true)&&!(context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode?:false)&&android.animation.ValueAnimator.areAnimatorsEnabled()
        val sceneMode=mode==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL
        val creativeDepth=ClockFitPolicy.extended(mode) // [BARU] Magazine and Tall share intentional overlap.
        val automatic=prefs.getBoolean(ClockFitPolicy.key(mode),true)
        // [BARU] Editor and all renderers use the identical source-selection policy.
        val smartProtection=prefs.getBoolean("smart_depth_protection",true) // [BARU]
        val rawFg=if(!albumMode&&prefs.getBoolean("depth",true))if(cinematicMode)layers?.foreground else DepthMaskStudio.resolve(prefs,layers,depthReadability,maskSource,spatial!=null) else null
        val fg=DepthMaskStudio.prepare(rawFg,depthReadability,maskSource,smartProtection) // [BARU] Same matte as mask editor.
        if (fg !== contourBitmap) {
            contourBitmap = fg
            contour = fg?.let { SubjectContour.from(it) }
        }
        // [BARU] Optional transparent GIF behind clock and depth foreground.
        gifAnimating=false
        if(!SafeMode.reduced&&prefs.getBoolean("gif_overlay_enabled",false)&&style!=MultiStyleDepthClockView.ClockStyle.SAM_13&&
            !(style==MultiStyleDepthClockView.ClockStyle.SAM_16&&FreeClockLayers.read(prefs).any{it.type=="GIF"})){
            val cfg=sampleClockConfig?:ClockConfig.read(context,sampleStyle,sampleTheme)
            val bounds=FreeClockLayers.region(context,w,h,cfg,notificationCount)
            val play=animateClock&&cfg.motion&&!cfg.lowPower&&prefs.getBoolean("gif_play",true)&&android.animation.ValueAnimator.areAnimatorsEnabled()
            if(bounds.width()>0&&bounds.height()>0){
                canvas.save();canvas.clipRect(bounds)
                gifAnimating=gifDecoration.draw(canvas,context,MasterClockExtras.gifKey(context),bounds,play)&&play
                canvas.restore()
            }
        }
        // [BARU] Fit clock geometry against the same mask that will obscure it.
        val key=if(!albumMode&&!cinematicMode&&!aquatic&&maskSource=="auto"&&!StudioWall.linked(layers))ScenicDepthMask.key(prefs) else "" // [BARU] Shared manual contour.
        if(key!=manualKey){manualKey=key;manualPath=ScenicDepthMask.path(key)}
        val mask=manualPath
        // [BARU] The visible water moves with the picture; the fit uses the stationary crop.
        val water=if(aquatic)aquaticWater.waterline(prefs,layers?.background,dst,h) else 0f
        val fitWater=if(aquatic)aquaticWater.waterline(prefs,layers?.background,if(dst!=null)layoutCrop else null,h) else 0f
        val palette=if(lockEffects&&sampleClockConfig==null)WallpaperPalette.now else null
        val savedConfig=(sampleClockConfig?:ClockConfig.read(context,sampleStyle,sampleTheme)).let{if(palette!=null)it.colouredBy(palette) else it}.let{if(SafeMode.reduced)it.copy(lowPower=true) else it}
        // [BARU] Style thumbnails, album art and video keep their own clock face.
        val glassLook=if(!SafeMode.reduced&&sampleStyle==null&&!albumMode&&!cinematicMode)GlassNumerals.resolve(prefs.getString(GlassNumerals.KEY,"auto"),aquatic) else null
        glassActive=glassLook!=null
        // [BARU] Faces without a clock box follow the water through their normal vertical position.
        val config=if(glassLook==null&&aquatic&&automatic&&!savedConfig.preset.adjustable&&!savedConfig.preset.name.startsWith("XM_"))savedConfig.copy(y=fitWater/h) else savedConfig
        val requested=ClockFitPolicy.maskAlpha(config.depth,if(aquatic)1f else config.depthStrength,layers!=null&&dst!=null&&(mask!=null||fg!=null))
        val depthActive=requested>0 // [BARU] Honor strength and depth switch only; never readability.
        if(depthActive&&mask!=null&&dst!=null){
            maskMatrix.setScale(dst.width(),dst.height())
            maskMatrix.postTranslate(dst.left,dst.top)
            displayMask.set(mask);displayMask.transform(maskMatrix)
            // [BARU] Build the same contour in layout coordinates once for all modes.
            maskMatrix.setScale(layoutCrop.width(),layoutCrop.height())
            maskMatrix.postTranslate(layoutCrop.left,layoutCrop.top)
            layoutMask.set(mask);layoutMask.transform(maskMatrix)
        }
        var fittedClock:RectF?=null
        val iosFace=config.preset.adjustable||glassLook!=null // [BARU]
        val now=java.time.ZonedDateTime.now(config.primaryZone)
        val glassTime=if(glassLook!=null)now.format(java.time.format.DateTimeFormatter.ofPattern(if(config.is24)"HH:mm" else "h:mm",java.util.Locale.ENGLISH)) else ""
        val morphFace=glassLook==null&&config.preset.name.startsWith("XM_")
        val tallDigital=sceneMode&&morphFace&&config.preset.collection!=MultiStyleDepthClockView.Collection.ANALOG // [BARU]
        // [BARU] The Magazine-specific profile uses the real screen-space matte
        // (including manual contours and the near-plane crop), never the far plane.
        val magazineDigital=follow&&automatic&&depthActive&&morphFace&&config.preset.collection!=MultiStyleDepthClockView.Collection.ANALOG
        val contourActive=follow&&automatic&&depthActive&&dst!=null
        val magazineSpace=if(contourActive&&(iosFace||magazineDigital))
            FreeClockLayers.clockSpace(context,w,h,config,notificationCountOverride=notificationCount) else null
        // [BARU] Fit to the resting picture. Parallax and the wake zoom must not reshape the digits.
        val outline=if(!contourActive)null else{
            val zoom=wakeZoom.coerceIn(1f,1.06f)
            contourCrop.set(w/2f+(layoutCrop.left-w/2f)/zoom,h/2f+(layoutCrop.top-h/2f)/zoom,
                w/2f+(layoutCrop.right-w/2f)/zoom,h/2f+(layoutCrop.bottom-h/2f)/zoom)
            if(mask==null)null else android.graphics.Path(mask).apply{
                maskMatrix.setScale(contourCrop.width(),contourCrop.height())
                maskMatrix.postTranslate(contourCrop.left,contourCrop.top)
                transform(maskMatrix)
            }
        }
        fun contourProfile(top:Float,limit:Float)=depthReadability.magazineProfile(fg,outline,key,contourCrop,w,h,top,limit)
        fun contourFrame(profile:MagazineContourLayout?):MagazineContourLayout.Frame? {
            val shape=if(glassLook!=null)ContourShape(1,false) else ContourShape.of(config.preset)
            val time=glassTime.ifEmpty{now.format(java.time.format.DateTimeFormatter.ofPattern(if(config.is24)"HH:mm" else "h:mm",java.util.Locale.ENGLISH))}
            return profile?.frame(MagazineContourLayout.cells(time,shape.stacked),shape.rows,if(config.showDate)w*.08f else 0f,
                when{glassLook!=null->1.6f;shape.stacked->MagazineContourLayout.LEAST_STACKED;else->MagazineContourLayout.LEAST})
        }
        // [BARU] First choice: widgets out of the way, and all the room down to the subject for the digits.
        var magazineProfile:MagazineContourLayout?=null
        var magazineFrame:MagazineContourLayout.Frame?=null
        if(contourActive&&iosFace&&sampleStyle==null&&!widgetsBelowClock&&prefs.getBoolean("smart_layout",true))
            WidgetPlacement.contour(context,w,h).let{place->
                val limit=FreeClockLayers.adaptiveBottom(context,w,h,notificationCountOverride=notificationCount,contour=place)
                val profile=contourProfile(h*.095f,limit)
                val frame=contourFrame(profile)
                if(frame!=null){magazineProfile=profile;magazineFrame=frame;widgetArrangement=place}
            }
        if(contourActive&&magazineFrame==null){
            magazineProfile=contourProfile(h*.095f,magazineSpace?.bottom?:FreeClockLayers.region(context,w,h,config,notificationCount).bottom)
            if(iosFace||magazineDigital)magazineFrame=contourFrame(magazineProfile)
        }
        var drawMagazineProfile=magazineProfile // [BARU] Reject impossible fitted frames without altering the original clock.
        if(iosFace||(smartProtection&&morphFace)||(aquatic&&automatic&&morphFace)||(magazineDigital&&magazineProfile!=null)){
            // [BARU] A single frame uses one snapshot of notification and widget bounds.
            val space=if(magazineProfile!=null&&magazineSpace!=null)magazineSpace else if(iosFace||tallDigital)FreeClockLayers.clockSpace(context,w,h,config,notificationCountOverride=notificationCount) else null
            val original=if(space!=null)FreeClockLayers.clockBox(space,config) else FreeClockLayers.morphRegion(context,w,h,config,notificationCount)
            if(depthActive){
                if(follow&&automatic&&magazineProfile!=null&&(iosFace||magazineDigital)){
                    val frame=magazineFrame
                    if(frame!=null)fittedClock=RectF(frame.left,frame.top,frame.right,frame.bottom)
                    else{
                        drawMagazineProfile=null
                        if(magazineDigital)fittedClock=FreeClockLayers.morphRegion(context,w,h,config,notificationCount)
                    }
                }else if(sceneMode&&(iosFace||tallDigital)&&automatic){ // [BARU] Adaptive Tall retains its original geometry.
                    // [BARU] XM/Graffiti stays inside its reserved widget area.
                    val limit=space?.bottom?:original.bottom // [BARU]
                    // Auto uses a fixed top anchor rather than a stale dragged Y.
                    val anchor=RectF(original.left,h*.095f,original.right,
                        (h*.095f+original.height()).coerceAtMost(limit))
                    if(mask!=null){
                        fittedClock=depthReadability.extendManual(layoutMask,key,layoutCrop,anchor,w,h,limit,config.stretch)
                    }else if(fg!=null){
                        fittedClock=depthReadability.extendClock(fg,layoutCrop,anchor,w,h,limit,config.stretch)
                    }
                }else if(!creativeDepth&&automatic){ // [BARU] Standard may fit against the real matte, including manual contour.
                    fittedClock=when{
                        mask!=null->depthReadability.fitManual(layoutMask,key,layoutCrop,original,w,h)
                        fg!=null&&smartProtection->depthReadability.fitClock(fg,layoutCrop,original,w,h)
                        fg!=null->depthReadability.placeClock(fg,layoutCrop,original,w,h)
                        else->null
                    }
                }
            }
            // [BARU] Aquatic Auto Fit keeps the chosen size and lets the clock cross the water.
            if(aquatic&&automatic&&glassLook!=null){
                val frame=AquaticPolicy.fitBox(fitWater,w,h,glassTime.length)
                fittedClock=RectF(frame[0],frame[1],frame[2],frame[3])
            }else if(aquatic&&automatic){
                val limit=(space?:FreeClockLayers.clockSpace(context,w,h,config,notificationCountOverride=notificationCount)).bottom
                val top=AquaticPolicy.fitTop(fitWater,original.height(),h*.095f,limit)
                fittedClock=RectF(original.left,top,original.right,top+original.height())
            }
            if(fittedClock==null&&space!=null)fittedClock=original // [BARU] Reuse geometry for local color sampling too.
            renderedClockBox.set(fittedClock?:original)
        }
        // [BARU] Draw clock on an isolated layer. Occlusion erases clock pixels
        // only; it never paints sharp scenery back over the gradient wallpaper.
        // [BARU] Only Standard may search for a subject-avoiding readable layout.
        // Magazine/Tall already use the contour fit above; never undo its overlap.
        val autoFit=depthActive&&smartProtection&&(iosFace||morphFace)&&!creativeDepth&&!(aquatic&&glassLook!=null)&&automatic
        val bucket=System.currentTimeMillis()/(if(config.showSeconds)1000L else 60000L)
        val policy=HyperFusion.policy(prefs) // [BARU]
        val fitKey="$key:$layoutCrop:$renderedClockBox:$w:$h:$bucket:${config.hashCode()}:$maskSource:$policy"
        val cachedFit=autoFit&&!follow&&retryBitmap===fg&&retryKey==fitKey&&!retryBox.isEmpty
        if(cachedFit){fittedClock=RectF(retryBox);renderedClockBox.set(retryBox)}
        val clockLayer=if(aquatic||depthActive||clockAlpha<255)canvas.saveLayerAlpha(0f,0f,w,h,clockAlpha.coerceIn(0,255)) else -1 // [BARU]
        // [BARU] Readability is a layout constraint, never a layer-order switch.
        // A candidate is drawn into the isolated clock layer, not the wallpaper.
        // [BARU] Recheck readability only when the clock ink is actually redrawn.
        var readableResult:Boolean?=null
        val glassInk=mutableListOf(glassClock.outline)
        val glassBounds=RectF()
        val clockInk:List<android.graphics.Path> =if(glassLook!=null)glassInk else clockPainter.depthInk
        val clockInkRegion=if(glassLook!=null)glassBounds else clockPainter.readabilityRegion
        fun drawClock(box:RectF?){
            readableResult=null
            if(glassLook!=null){
                val face=box?:return
                val picture=spatial?:layers?.let{if(prefs.getBoolean("portrait_enabled",false))it.portrait?:it.background else it.background}
                val crop=if(layers!=null)cropRect else null
                val date=if(config.showDate)now.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM",context.resources.configuration.locales[0])) else null
                val frosty=glassLook==GlassNumerals.FROST
                val bend=!aquatic||prefs.getBoolean(AquaticPolicy.REFRACTION,true)
                if(aquatic){
                    // The numerals dip behind the waves and reappear, tinted, under the front edge.
                    aquaticWater.surface(prefs,dst,w,h,water,aquaticAnimating)
                    val band=aquaticWater.band(prefs,h)
                    glassClock.draw(canvas,glassTime,date,face,aquaticWater,water-band,band,picture,crop,w,h,bend,
                        prefs.getInt(AquaticPolicy.TRANSPARENCY,35).coerceIn(0,80)/100f,frosty)
                }else{
                    val digits=if(date==null)face else RectF(face.left,face.top+min(w*.075f,face.height()*.3f),face.right,face.bottom)
                    glassClock.draw(canvas,glassTime,date,digits,drawMagazineProfile,picture,crop,w,h,bend,frosty)
                }
                glassInk[0]=glassClock.outline
                glassClock.outline.computeBounds(glassBounds,true)
                return
            }
            clockPainter.draw(canvas, context, w, h, sampleStyle, if(aquatic)null else contour, layers?.background, sampleTheme, animateClock,
                if(prefs.getBoolean("master_parallax",false))parallaxX else 0f,
                if(prefs.getBoolean("master_parallax",false))parallaxY else 0f,config,box,
                spatial?:layers?.let{if(prefs.getBoolean("portrait_enabled",false))it.portrait?:it.background else it.background},
                if(layers!=null)cropRect else null,foregroundCrop=dst,magazineProfile=drawMagazineProfile,lumaFilter=if(albumMode)null else WallpaperFilterStudio.filter(prefs),notificationCountOverride=notificationCount) // [BARU] Pass the exact shared Magazine matte.
        }
        try{
            drawClock(fittedClock)
            // [BARU] Water surface occludes only a narrow band, not the entire lake.
            if(aquatic&&glassLook==null&&clockLayer!=-1){
                aquaticWater.draw(canvas,prefs,layers?.background,dst,w,h,water,aquaticAnimating)
            }
            if(aquatic&&!config.lowPower)aquaticWater.reflect(canvas,prefs,clockInk,w,h,water,aquaticAnimating) // [BARU]
            // [BARU] Keep the editor's saved resize rectangle while widgets follow actual
            // visible numeral bounds (including date and transformed ink).
            if(creativeDepth&&(iosFace||(magazineDigital&&drawMagazineProfile!=null))&&!clockInkRegion.isEmpty){ // [BARU] Reserve real ink for all fitted digital Magazine faces.
                var inkBottom=clockInkRegion.bottom
                val inkBounds=RectF()
                for(ink in clockInk){ink.computeBounds(inkBounds,true);inkBottom=max(inkBottom,inkBounds.bottom)}
                magazineInkBottom=inkBottom.coerceIn(h*.095f,renderedClockBox.bottom.coerceAtLeast(h*.095f))
            }
            val target=dst
            if(depthActive&&clockLayer!=-1&&target!=null){
                fun readable():Boolean{
                    readableResult?.let{return it}
                    val result=when{
                        mask!=null->depthReadability.canOccludeManual(displayMask,clockInk,clockInkRegion,w,h)
                        fg!=null->depthReadability.canOcclude(fg,target,clockInk,clockInkRegion)
                        else->false
                    }
                    readableResult=result
                    return result
                }
                // Only adjust an automatically fitted clock. Explicit manual
                // height/position and existing mask editing remain available.
                if(autoFit&&!follow&&!cachedFit&&!readable()&&!renderedClockBox.isEmpty){ // [BARU] Never refit an entire morphed run.
                    val initial=RectF(renderedClockBox)
                    val topLimit=h*.095f
                    val minHeight=min(initial.height(),h*.09f)
                    // [BARU] Hybrid tries bounded sideways shifts and width reductions
                    // before sacrificing tall clock geometry. Auto/strict retain the legacy fit.
                    val candidates=mutableListOf<RectF>()
                    if(!cinematicMode&&policy=="hybrid"&&maskSource=="auto"&&mask==null){
                        val safeLeft=w*.055f;val safeRight=w*.945f
                        for(scale in listOf(.93f,.84f)){
                            val half=min(initial.width()*scale/2f,(safeRight-safeLeft)/2f)
                            for(offset in listOf(0f,-.065f,.065f)){
                                val cx=(initial.centerX()+w*offset).coerceIn(safeLeft+half,safeRight-half)
                                candidates.add(RectF(cx-half,max(topLimit,initial.top-h*.025f),cx+half,max(topLimit,initial.top-h*.025f)+initial.height()))
                            }
                        }
                    }
                    for(step in 0..(if(cinematicMode)1 else 4)){
                        val height=max(minHeight,initial.height()*(1f-step*.115f))
                        val top=max(topLimit,initial.top-h*.035f*(step+1))
                        candidates.add(RectF(initial.left,top,initial.right,top+height))
                    }
                    // [BARU] Do not leave the final, smallest rejected candidate on screen.
                    // Evaluate in priority order, then redraw the accepted or original geometry exactly once.
                    val selected=ClockFitPolicy.firstReadableOr(RectF(initial),candidates){next->
                        if(next==renderedClockBox||next.width()<1f||next.height()<1f)false else{
                            canvas.drawColor(Color.TRANSPARENT,android.graphics.PorterDuff.Mode.CLEAR)
                            drawClock(next)
                            renderedClockBox.set(next)
                            readable()
                        }
                    }
                    canvas.drawColor(Color.TRANSPARENT,android.graphics.PorterDuff.Mode.CLEAR)
                    drawClock(selected)
                    renderedClockBox.set(selected)
                }
                if(autoFit&&!follow&&!cachedFit&&!renderedClockBox.isEmpty){
                    retryBitmap=fg;retryKey=fitKey;retryBox.set(renderedClockBox)
                }
                // [BARU] Every depth mode applies the valid alpha matte to the
                // isolated clock layer. Readability changes geometry, never occlusion.
                imagePaint.color=Color.WHITE
                imagePaint.alpha=requested
                imagePaint.xfermode=depthCutout
                if(mask!=null)canvas.drawPath(displayMask,imagePaint)
                else if(fg!=null)canvas.drawBitmap(fg,null,target,imagePaint)
            }
        }finally{
            imagePaint.xfermode=null
            imagePaint.alpha=255
            if(clockLayer!=-1)canvas.restoreToCount(clockLayer)
        }
        if(lockEffects)scene.onClock(canvas,context,renderedClockBox,w,h,sceneSubject,dst,animateClock)
    }
}

class DepthWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = DepthEngine()

    private inner class DepthEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val renderer = DepthRenderer()
        private val prefs by lazy { DepthStore.prefs(this@DepthWallpaperService) }
        private var layers: DepthStore.Layers? = null
        private var visible = false
        private var ready = false
        private val tick = Runnable { drawFrame() }
        // [BARU] Settings sliders issue rapid preference updates; coalesce one draw
        // per display frame instead of blocking the wallpaper thread for each key.
        private var settingsDrawPending=false
        private val settingsDraw=Runnable{settingsDrawPending=false;if(visible&&ready)drawFrame()}
        private fun scheduleSettingsDraw(){
            if(visible&&ready&&!settingsDrawPending){settingsDrawPending=true;handler.postDelayed(settingsDraw,16L)}
        }
        private fun cancelSettingsDraw(){handler.removeCallbacks(settingsDraw);settingsDrawPending=false}
        // [BARU] Decode only when the saved revision changes. Never block the
        // wallpaper surface thread on PNG I/O; coalesce overlapping requests.
        private val artworkWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
        private var loadedRevision:Long?=null
        private var loading=false
        private var destroyed=false
        private var hardwareSurface=true // [BARU] Prefer GPU canvas, fall back for incompatible surfaces.
        private fun refreshArtwork(){
            if(destroyed||loading)return
            val revision=prefs.getLong("revision",0L)
            if(loadedRevision==revision)return
            loading=true
            artworkWorker.execute{
                val loaded=runCatching{DepthStore.load(this@DepthWallpaperService)?.also{
                    it.background.prepareToDraw();it.foreground.prepareToDraw()
                }}.getOrElse{Log.w("DepthEngine","Artwork load failed",it);null}
                handler.post{
                    if(!destroyed){
                        loading=false
                        if(prefs.getLong("revision",0L)==revision){
                            layers=loaded
                            loadedRevision=revision
                            if(ready&&visible)drawFrame()
                        }else refreshArtwork()
                    }
                }
            }
        }
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "revision") refreshArtwork()
            else scheduleSettingsDraw()
        }

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            prefs.registerOnSharedPreferenceChangeListener(listener)
            refreshArtwork()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            ready = true
            hardwareSurface=true
            drawFrame()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            ready = true
            drawFrame()
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(tick)
            cancelSettingsDraw()
            if (isVisible) {
                if(layers==null&&!loading)loadedRevision=null // [BARU] Retry a missing image on a later wake.
                refreshArtwork()
                drawFrame()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            ready = false
            handler.removeCallbacks(tick)
            cancelSettingsDraw()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            ready = false
            visible = false
            handler.removeCallbacks(tick)
            cancelSettingsDraw()
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
            destroyed=true // [BARU] Ignore results from a closed engine.
            artworkWorker.shutdownNow()
            layers = null
            renderer.release() // [BARU] Drop cached masks and preview proxies.
            super.onDestroy()
        }

        private fun drawFrame() {
            handler.removeCallbacks(tick)
            cancelSettingsDraw()
            if (!ready) return
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                // [BARU] Keep software fallback for devices/surfaces rejecting hardware drawing.
                canvas=if(hardwareSurface)try{holder.lockHardwareCanvas()}catch(error:Exception){
                    hardwareSurface=false;Log.w("DepthEngine","Hardware canvas unavailable; using software",error);holder.lockCanvas()
                }else holder.lockCanvas()
                canvas?.let { renderer.render(it, this@DepthWallpaperService, layers, it.width, it.height, effects = false) }
            } catch (error: Exception) {
                hardwareSurface=false // [BARU] Retry subsequent frames in software.
                Log.w("DepthEngine", "Wallpaper surface unavailable", error)
            } finally {
                canvas?.let {
                    try { holder.unlockCanvasAndPost(it) }
                    catch (error: Exception) { Log.w("DepthEngine", "Surface closed", error) }
                }
            }
            if (visible && ready) {
                val interval = if (StudioV16.seconds(this@DepthWallpaperService)) 1000L else 60_000L // [BARU] Shared system power policy.
                val delay = interval - System.currentTimeMillis() % interval + 40L
                handler.postDelayed(tick, delay)
            }
        }
    }
}

// [BARU] A bounded, image-relative manual foreground contour for landscapes,
// architecture, clouds or any subject the on-device segmenter misses.
internal object ScenicDepthMask {
    private const val POINTS="scenic_depth_points"
    private const val REV="scenic_depth_revision"
    fun key(p:SharedPreferences):String=if(p.getBoolean("scenic_depth_use_manual",true)&&p.getLong(REV,-1L)==p.getLong("revision",0L))p.getString(POINTS,"").orEmpty() else ""
    fun decode(s:String):List<Pair<Float,Float>> = runCatching{
        if(s.length>12000)return@runCatching emptyList<Pair<Float,Float>>()
        s.split(';').take(240).mapNotNull{token->
            val a=token.split(',');if(a.size!=2)null else {
                val x=a[0].toFloatOrNull();val y=a[1].toFloatOrNull()
                if(x==null||y==null||!x.isFinite()||!y.isFinite())null else x.coerceIn(0f,1f) to y.coerceIn(0f,1f)
            }
        }
    }.getOrDefault(emptyList())
    fun path(s:String):android.graphics.Path? {
        val points=decode(s)
        if(points.size<3)return null
        return android.graphics.Path().apply{
            moveTo(points[0].first,points[0].second)
            for((x,y) in points.drop(1))lineTo(x,y)
            close()
        }
    }
    fun configure(a:android.app.Activity,artwork:DepthStore.Layers?,changed:()->Unit){
        val ms=StudioLocale.ms(a)
        fun t(m:String,en:String)=if(ms)m else en
        if(artwork==null){android.widget.Toast.makeText(a,t("Pilih wallpaper dahulu","Choose a wallpaper first"),android.widget.Toast.LENGTH_SHORT).show();return}
        val p=DepthStore.prefs(a);val revision=p.getLong("revision",0L)
        val points=decode(key(p)).toMutableList()
        val bitmap=artwork.background
        val root=android.widget.LinearLayout(a).apply{orientation=android.widget.LinearLayout.VERTICAL;setPadding(16,8,16,8)}
        root.addView(android.widget.TextView(a).apply{text=t("Lukis atau tekan titik mengelilingi objek yang perlu berada di hadapan jam. Untuk gunung, ikut puncak dan tutup melalui tepi bawah gambar. Kawasan berwarna ialah foreground.","Trace or tap around the object that should cover the clock. For mountains, follow the ridge and close around the bottom edge. The tinted area is the foreground.");textSize=13f})
        val editor=object:android.view.View(a){
            val ink=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val rect=RectF()
            override fun onDraw(c:Canvas){
                val scale=min(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
                val w=bitmap.width*scale;val h=bitmap.height*scale
                rect.set((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                ink.color=Color.WHITE;ink.style=Paint.Style.FILL;c.drawBitmap(bitmap,null,rect,ink)
                if(points.isNotEmpty()){
                    val line=android.graphics.Path().apply{moveTo(rect.left+points[0].first*rect.width(),rect.top+points[0].second*rect.height())
                        for((x,y) in points.drop(1))lineTo(rect.left+x*rect.width(),rect.top+y*rect.height())
                        if(points.size>=3)close()}
                    if(points.size>=3){ink.color=0x5536caff;c.drawPath(line,ink)}
                    ink.color=0xff82eaff.toInt();ink.style=Paint.Style.STROKE;ink.strokeWidth=3f;c.drawPath(line,ink)
                    ink.style=Paint.Style.FILL;for((x,y) in points)c.drawCircle(rect.left+x*rect.width(),rect.top+y*rect.height(),3f,ink)
                }
            }
            override fun onTouchEvent(event:android.view.MotionEvent):Boolean {
                if(rect.width()<=0f||rect.height()<=0f)return true
                if(event.actionMasked==android.view.MotionEvent.ACTION_DOWN||event.actionMasked==android.view.MotionEvent.ACTION_MOVE){
                    val x=((event.x-rect.left)/rect.width()).coerceIn(0f,1f)
                    val y=((event.y-rect.top)/rect.height()).coerceIn(0f,1f)
                    val last=points.lastOrNull()
                    if(points.size<240&&(last==null||kotlin.math.abs(x-last.first)+kotlin.math.abs(y-last.second)>0.009f)){points.add(x to y);invalidate()}
                }
                return true
            }
        }
        root.addView(editor,android.widget.LinearLayout.LayoutParams(-1,0,1f))
        val controls=android.widget.LinearLayout(a).apply{orientation=android.widget.LinearLayout.HORIZONTAL}
        controls.addView(android.widget.Button(a).apply{text=t("Undur","Undo point");isAllCaps=false;setOnClickListener{if(points.isNotEmpty())points.removeAt(points.lastIndex);editor.invalidate()}},android.widget.LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(android.widget.Button(a).apply{text=t("Kosongkan","Clear trace");isAllCaps=false;setOnClickListener{points.clear();editor.invalidate()}},android.widget.LinearLayout.LayoutParams(0,-2,1f))
        root.addView(controls)
        val dialog=android.app.AlertDialog.Builder(a).setTitle(t("Sempadan Depth","Depth contour")).setView(root)
            .setNegativeButton(android.R.string.cancel,null).setNeutralButton(t("Guna AI","Use AI")){_,_->p.edit().remove(POINTS).remove(REV).apply();changed()}
            .setPositiveButton(t("Guna","Apply"),null).create()
        dialog.show();dialog.window?.setLayout(-1,(a.resources.displayMetrics.heightPixels*0.86f).toInt())
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(points.size<3){android.widget.Toast.makeText(a,t("Perlukan sekurang-kurangnya 3 titik","Trace at least 3 points"),android.widget.Toast.LENGTH_SHORT).show();return@setOnClickListener}
            if(revision!=p.getLong("revision",0L)){dialog.dismiss();return@setOnClickListener}
            p.edit().putString(POINTS,points.joinToString(";"){(x,y)->"$x,$y"}).putLong(REV,revision).putBoolean("scenic_depth_use_manual",true)
                .putBoolean("depth",true).putString("depth_mask_source","auto").putString("depth_mode",MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL.name).apply()
            changed();dialog.dismiss()
        }
    }
}

// [BARU] Offline PP-MobileSeg/ADE20K semantic scene parsing. Runs only during
// image preparation, never on a lockscreen frame. Original ML Kit mask retained.
internal object AutoSceneDepth {
    private const val N=512
    private val scenic=setOf(1,4,6,8,9,11,13,16,17,21,25,26,29,32,34,38,42,46,48,52,54,60,61,66,68,72,76,79,80,83,84,85,87,90,91,93,94,103,104,113,114,128,140)
    private val subjects=setOf(12,20,76,80,83,90,92,102,103,115,116,126,127,149)
    private val names=mapOf(1 to "Building",2 to "Sky",4 to "Tree",9 to "Grass",12 to "Person",13 to "Earth",16 to "Mountain",17 to "Plant",20 to "Car",21 to "Water",25 to "House",26 to "Sea",29 to "Field",34 to "Rock",46 to "Sand",48 to "Skyscraper",60 to "River",61 to "Bridge",68 to "Hill",72 to "Palm",76 to "Boat",80 to "Bus",83 to "Truck",84 to "Tower",90 to "Airplane",94 to "Land",103 to "Ship",126 to "Animal",127 to "Bicycle",128 to "Lake")
    data class Result(val foreground:Bitmap,val labels:List<String>,val focused:Bitmap?=null,val human:Bitmap?=null) // [BARU]
    @Synchronized fun analyze(c:Context,image:Bitmap,subject:Bitmap?):Result? { return try{
        val scaled=Bitmap.createScaledBitmap(image,N,N,true)
        val pixels=IntArray(N*N);scaled.getPixels(pixels,0,N,0,0,N,N)
        if(scaled!==image)scaled.recycle()
        val area=N*N
        val input=java.nio.ByteBuffer.allocateDirect(area*3*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        val mean=floatArrayOf(.485f,.456f,.406f);val sd=floatArrayOf(.229f,.224f,.225f)
        for(ch in 0..2)for(i in pixels.indices)input.put((((pixels[i] shr (16-ch*8)) and 255)/255f-mean[ch])/sd[ch])
        input.rewind()
        val model=c.assets.open("scene_depth.onnx").use{it.readBytes()}
        val env=ai.onnxruntime.OrtEnvironment.getEnvironment()
        val labels=IntArray(area)
        ai.onnxruntime.OrtSession.SessionOptions().use{options->
            options.setIntraOpNumThreads(2)
            env.createSession(model,options).use{session->
                ai.onnxruntime.OnnxTensor.createTensor(env,input,longArrayOf(1,3,N.toLong(),N.toLong())).use{tensor->
                    session.run(mapOf(session.inputNames.first() to tensor)).use{output->
                        val out=output.get(0) as ai.onnxruntime.OnnxTensor
                        val data=out.longBuffer
                        require(data.remaining()==area)
                        for(i in labels.indices)labels[i]=data.get().toInt()
                    }
                }
            }
        }
        val counts=IntArray(150);for(id in labels)if(id in counts.indices)counts[id]++
        val sky=counts[2]>area/30
        val focus=counts[12]+counts[126]+counts[90]>area/120
        val portraitFocus=counts[12]+counts[126]>area/120 // [BARU] Exclude scenery from portraits.
        val alpha=IntArray(area)
        var selected=0
        // Sky remains behind the clock. When a recognizable outdoor scene is present,
        // select landscape surfaces and objects, not the sky itself.
        for(i in labels.indices){
            val id=labels[i]
            val keep=id in subjects||((sky||!focus)&&id in scenic)
            if(keep){alpha[i]=Color.WHITE;selected++}
        }
        // [BARU] Conservative cloud-like region detection within blue-sky pixels.
        // ADE20K has no separate cloud class; do not treat a uniformly gray sky as cloud.
        var blueSky=0;var paleSky=0
        fun blue(v:Int):Boolean=Color.blue(v)-Color.red(v)>35&&Color.blue(v)>Color.green(v)+8
        fun pale(v:Int):Boolean {
            val r=Color.red(v);val g=Color.green(v);val b=Color.blue(v)
            return min(r,min(g,b))>145&&max(r,max(g,b))-min(r,min(g,b))<58
        }
        if(sky)for(i in labels.indices)if(labels[i]==2){if(blue(pixels[i]))blueSky++;if(pale(pixels[i]))paleSky++}
        val cloudLike=blueSky>counts[2]/5&&paleSky>area/500&&paleSky<counts[2]*45/100
        if(cloudLike)for(i in labels.indices)if(labels[i]==2&&pale(pixels[i])){alpha[i]=Color.WHITE;selected++}
        if(selected<area/500||selected>area*94/100)return null
        val mask=Bitmap.createBitmap(alpha,N,N,Bitmap.Config.ARGB_8888)
        val smooth=Bitmap.createScaledBitmap(mask,image.width,image.height,true)
        val result=Bitmap.createBitmap(image.width,image.height,Bitmap.Config.ARGB_8888)
        val cv=Canvas(result);val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        cv.drawBitmap(image,0f,0f,p);p.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        cv.drawBitmap(smooth,0f,0f,p);p.xfermode=null
        // Retain fine subject edges from the original ML Kit mask when available,
        // but avoid a mask that would hide the whole clock.
        if(subject!=null&&SubjectContour.from(subject)!=null){
            val proxy=Bitmap.createScaledBitmap(subject,64,64,true);val px=IntArray(4096);proxy.getPixels(px,0,64,0,0,64,64)
            if(proxy!==subject)proxy.recycle()
            val coverage=px.count{Color.alpha(it)>150}
            if(coverage in 4..3500)cv.drawBitmap(subject,0f,0f,p)
        }
        if(smooth!==mask)smooth.recycle();mask.recycle()
        // [BARU] Dedicated person/animal semantic matte. Preserve the original
        // ML Kit subject separately; never union aquarium/walls into this mask.
        // [BARU] Human-only excludes animals and unrelated scene classes.
        fun subjectMatte(humanOnly:Boolean):Bitmap{
            val personAlpha=IntArray(area){i->if(labels[i]==12||(!humanOnly&&labels[i]==126))Color.WHITE else 0}
            val smallMask=Bitmap.createBitmap(personAlpha,N,N,Bitmap.Config.ARGB_8888)
            val fullMask=Bitmap.createScaledBitmap(smallMask,image.width,image.height,true)
            val matte=Bitmap.createBitmap(image.width,image.height,Bitmap.Config.ARGB_8888)
            val mc=Canvas(matte)
            val mp=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            mc.drawBitmap(image,0f,0f,mp)
            mp.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            mc.drawBitmap(fullMask,0f,0f,mp);mp.xfermode=null
            if(fullMask!==smallMask)fullMask.recycle()
            smallMask.recycle()
            matte.prepareToDraw();return matte // [BARU] Return the completed subject bitmap.
        }
        val focused=if(portraitFocus)subjectMatte(false) else null
        val human=if(counts[12]>area/500){if(focused!=null&&counts[126]==0)focused else subjectMatte(true)}else null
        Result(result,names.entries.filter{counts[it.key]>area/500}.sortedByDescending{counts[it.key]}.map{it.value}+(if(cloudLike)listOf("Cloud-like areas") else emptyList()),focused,human)
    }catch(e:Exception){Log.w("AutoSceneDepth","Scene analysis unavailable",e);null}
     catch(e:OutOfMemoryError){Log.w("AutoSceneDepth","Scene model exceeds available memory",e);null}
     catch(e:LinkageError){Log.w("AutoSceneDepth","Scene runtime unavailable",e);null}
    } // [BARU] Close analyze; the next brace closes AutoSceneDepth.
}


// [BARU] Local wallpaper profiles and portable, bounded single-profile backup.
// The archive never contains OS grants, notification messages or account data.
internal object WallpaperProfiles {
    const val EXPORT=643
    const val IMPORT=644
    private const val PHOTO_BYTES=40000000L
    val layerNames=listOf("background.png","foreground.png","scene.png","portrait.png","spatial.png","focus.png","human.png","edited_mask.png")
    val fileNames=layerNames+PhotoQuality.files
    fun directories(c:Context)=profiles(c)+FocusModes.directories(c)
    private val strings=setOf(DigitLooks.KEY,"wallpaper_filter","magazine_font","hyper_depth_policy","clock_style","clock_theme","format","depth_mode","master_font","master_material","master_motion","primary_zone","secondary_zone","magazine_title","magazine_subtitle","magazine_edition","signature_text","custom_title","master_layers","gif_builtin","gif_previous_clock","depth_mask_source","scenic_depth_points","scene_depth_labels","smart_widget_order","smart_global_material",WidgetPlacement.GLOBAL,"transparent_widget_text","smart_signature",NamedBattery.STYLE,"smart_world_zone","chrome_theme",GlassNumerals.KEY)
    private val bools=setOf("master_dual_tone","date","depth","clock_autofit","magazine_auto_fit","smart_depth_protection","adaptive_auto_height","smart_layout","glass_clock","master_auto_color","master_gradient","master_shadow","master_seconds","master_animate","master_low_power","master_parallax","master_dissolve","custom_date","custom_analog","custom_battery","custom_text","custom_zone","gif_play","gif_overlay_enabled","xmorph_compact","scenic_depth_use_manual","portrait_enabled","portrait_auto","portrait_protect","portrait_spatial","portrait_smart_preset","portrait_auto_depth","widgets_transparent","smart_music_allowed","widget_battery","widget_date","widget_alarm")+AquaticPolicy.booleanKeys // [BARU]
    private val ints=setOf("clock_opacity","wallpaper_filter_strength","master_hour_color","master_minute_color","magazine_scale","signature_scale","position","position_x","size","clock_stretch","clock_curve","color","master_weight","master_width","master_tracking","master_spacing","master_rotation","master_accent","master_glass","master_blur","master_refraction","master_highlight","master_depth","master_speed","master_parallax_strength","xmorph_tilt_x","xmorph_tilt_y","custom_rotation","custom_scale","portrait_strength","portrait_height","portrait_smooth","scene_mask_schema","portrait_protection_schema","smart_focus_minutes")+AquaticPolicy.intKeys // [BARU]
    internal fun type(k:String):Int=when{
        k in strings||k.matches(Regex("smart_(shape|material|place)_[a-z_]+"))->1
        k in bools->2
        k in ints||k in WallpaperFrame.keys||k.matches(Regex("smart_(opacity|radius|accent)_[a-z_]+"))->3
        else->0
    }
    private fun base(c:Context)=File(c.filesDir,"wallpaper_profiles").apply{mkdirs()}
    private fun profiles(c:Context)=base(c).listFiles()?.filter{it.isDirectory&&it.name.matches(Regex("[a-f0-9-]{36}"))&&File(it,"profile.json").isFile}?.sortedBy{it.name}.orEmpty()
    private fun read(dir:File):org.json.JSONObject{
        val file=File(dir,"profile.json")
        require(file.length() in 2L..65536L)
        val root=org.json.JSONObject(file.readText())
        require(root.getInt("schema")==1)
        require(root.getString("name").length in 1..60)
        val settings=root.getJSONObject("settings")
        require(settings.length()<=400)
        for(k in settings.keys()){
            val value=settings.get(k)
            require(when(type(k)){1->value is String&&value.length<=16000;2->value is Boolean;3->value is Int;else->false})
        }
        return root
    }
    private fun validate(dir:File,decode:Boolean=false){
        read(dir)
        var width=0;var height=0
        for(name in layerNames){
            val f=File(dir,name)
            if(!f.isFile){require(name!="background.png"&&name!="foreground.png");continue}
            require(f.length() in 8L..20000000L)
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(f.path,options)
            require(options.outMimeType=="image/png"&&options.outWidth in 1..2048&&options.outHeight in 1..2048)
            if(name=="background.png"){width=options.outWidth;height=options.outHeight}
            require(options.outWidth==width&&options.outHeight==height)
            if(decode){val image=requireNotNull(BitmapFactory.decodeFile(f.path));image.recycle()}
        }
        for(name in PhotoQuality.files){
            val f=File(dir,name)
            if(!f.isFile)continue
            require(f.length() in 8L..PHOTO_BYTES)
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(f.path,options)
            require(options.outMimeType=="image/jpeg"&&options.outWidth in 1..PhotoQuality.MAX_EDGE&&options.outHeight in 1..PhotoQuality.MAX_EDGE)
            require(PhotoQuality.sameShape(options.outWidth,options.outHeight,width,height))
        }
    }
    @Synchronized private fun save(c:Context,name:String):File{
        require(profiles(c).size<12){"12 profile limit"}
        val dir=File(base(c),UUID.randomUUID().toString())
        write(c,dir,name)
        return dir
    }
    /** Copies the look in use into the new folder [dir]. */
    @Synchronized internal fun write(c:Context,dir:File,name:String,extra:(org.json.JSONObject)->Unit={}){
        check(dir.mkdirs())
        try{
            val p=DepthStore.prefs(c);val revision=p.getLong("revision",0L)
            DepthStore.copyProfileLayers(c,dir)
            val settings=org.json.JSONObject()
            for((k,v) in p.all)if((type(k)==1&&v is String)||(type(k)==2&&v is Boolean)||(type(k)==3&&v is Int))settings.put(k,v)
            if(p.getLong("scenic_depth_revision",-1L)!=revision)settings.remove("scenic_depth_points")
            require(p.getLong("revision",0L)==revision){"Wallpaper changed"}
            File(dir,"profile.json").writeText(org.json.JSONObject().put("schema",1).put("name",name.trim().take(60).ifBlank{"Wallpaper"}).put("settings",settings).also(extra).toString())
            validate(dir)
        }catch(e:Throwable){dir.deleteRecursively();throw e}
    }
    /** [focus] adds what a focus mode keeps besides the look, in the same save. */
    @Synchronized internal fun apply(c:Context,dir:File,manual:Boolean,focus:((android.content.SharedPreferences.Editor)->Unit)?=null){
        validate(dir)
        val json=read(dir).getJSONObject("settings")
        val p=DepthStore.prefs(c)
        val now=maxOf(System.currentTimeMillis(),p.getLong("revision",0L)+1L)
        val edit=p.edit()
        (p.all.keys.filter{type(it)>0}+strings+bools+ints).distinct().forEach{edit.remove(it)}
        for(k in json.keys())when(val v=json.get(k)){is String->edit.putString(k,v);is Boolean->edit.putBoolean(k,v);is Int->edit.putInt(k,v)}
        // Never attach the contour of a different wallpaper.
        edit.putLong("scenic_depth_revision",if(json.has("scenic_depth_points"))now else -1L)
        if(!File(dir,"edited_mask.png").isFile&&json.optString("depth_mask_source")=="custom")edit.putString("depth_mask_source","auto")
        DepthStore.activateProfileLayers(c,dir)
        edit.putString("active_wallpaper_profile",dir.name).putBoolean("cinematic_enabled",false).putLong("revision",now)
        if(manual)edit.putString("wallpaper_rotation","off")
        focus?.invoke(edit)
        check(edit.commit())
        // [BARU] Record successful profile changes only; bounded, local history.
        if(focus==null)WallpaperFilterStudio.record(c,dir.name)
    }
    // [BARU] No alarm or background service added; selection happens at screen-off.
    @Volatile var editingPhoto=false
    @Synchronized fun rotateOnLock(c:Context){
        if(editingPhoto)return
        val p=DepthStore.prefs(c);val mode=p.getString("wallpaper_rotation","off")
        if(mode=="off"||FocusModes.active(c)!=null)return // A focus mode keeps its own wallpaper.
        val all=profiles(c);if(all.isEmpty())return
        val active=p.getString("active_wallpaper_profile","")
        val target=when(mode){
            "shuffle"->all.filter{it.name!=active}.randomOrNull()
            "schedule"->{
                val dayOfWeek=java.time.LocalDate.now().dayOfWeek
                val weekend=if(dayOfWeek==java.time.DayOfWeek.SATURDAY||dayOfWeek==java.time.DayOfWeek.SUNDAY)
                    all.firstOrNull{it.name==p.getString("wallpaper_weekend_profile","")} else null
                if(weekend!=null)return if(weekend.name!=active)apply(c,weekend,false) else Unit
                val hour=java.time.LocalTime.now().hour
                val day=p.getInt("wallpaper_day_hour",7).coerceIn(0,23)
                val night=p.getInt("wallpaper_night_hour",19).coerceIn(0,23)
                val isDay=if(day<night)hour in day until night else hour>=day||hour<night
                val id=p.getString(if(isDay)"wallpaper_day_profile" else "wallpaper_night_profile","")
                all.firstOrNull{it.name==id&&it.name!=active}
            }
            else->null
        }
        if(target!=null)apply(c,target,false)
    }
    private fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    private fun message(a:android.app.Activity,ms:String,en:String)=android.widget.Toast.makeText(a,t(a,ms,en),android.widget.Toast.LENGTH_LONG).show()
    private fun task(a:android.app.Activity,work:()->Unit,done:()->Unit){
        val progress=android.app.ProgressDialog(a).apply{setMessage(t(a,"Memproses profil…","Processing profile…"));setCancelable(false);show()}
        Thread{
            val result=runCatching{work()}
            a.runOnUiThread{if(!a.isDestroyed){progress.dismiss();if(result.isSuccess){message(a,"Selesai","Done");done()}else message(a,"Gagal: "+(result.exceptionOrNull()?.message?:""),"Failed: "+(result.exceptionOrNull()?.message?:""))}}
        }.start()
    }
    fun configure(a:android.app.Activity,changed:()->Unit){
        val p=DepthStore.prefs(a)
        val all=profiles(a)
        // [BARU] Grouped premium settings sheet; all profile operations remain unchanged.
        fun dp(v:Int)=(v*a.resources.displayMetrics.density+.5f).toInt()
        val accent=FlowUi.accent(a)
        val ink=FlowUi.ink(a)
        val muted=FlowUi.muted(a)
        fun label(s:String,size:Float,color:Int,bold:Boolean=false)=android.widget.TextView(a).apply{
            text=s;textSize=size;setTextColor(color)
            if(bold)typeface=FlowUi.medium
        }
        val root=android.widget.LinearLayout(a).apply{
            orientation=android.widget.LinearLayout.VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(20))
        }
        var group=root
        fun section(ms:String,en:String){
            root.addView(label(t(a,ms,en),15f,ink,true).apply{setPadding(dp(6),dp(20),0,dp(10))})
            group=FlowGroup(a,padded=false)
            root.addView(group)
        }
        fun text(s:String){root.addView(label(s,13f,muted).apply{setPadding(dp(4),dp(4),dp(4),dp(6))})}
        fun button(ms:String,en:String,action:()->Unit){
            val parts=t(a,ms,en).split(" · ",limit=2)
            val destructive=en=="Delete profile"
            val row=android.widget.LinearLayout(a).apply{
                orientation=android.widget.LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL
                minimumHeight=dp(58);setPadding(dp(14),dp(12),dp(14),dp(12))
                background=FlowUi.touch(a);FlowUi.start(this)
                isClickable=true;isFocusable=true
                setOnClickListener{performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);action()}
            }
            row.addView(label(parts[0],15f,if(destructive)0xFFFFB4AB.toInt() else ink),
                android.widget.LinearLayout.LayoutParams(0,-2,1f))
            if(parts.size==2)row.addView(label(parts[1],13f,accent).apply{
                maxWidth=dp(112);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
                gravity=android.view.Gravity.END;setPadding(dp(8),0,0,0)
            })
            row.addView(label("›",22f,if(destructive)0xFFFFB4AB.toInt() else muted).apply{setPadding(dp(10),0,0,0)})
            group.addView(row)
        }
        fun pick(title:String,action:(File)->Unit){
            if(all.isEmpty()){message(a,"Simpan profil dahulu.","Save a profile first.");return}
            val names=all.map{runCatching{read(it).getString("name")}.getOrDefault(it.name.take(8))}
            android.app.AlertDialog.Builder(a).setTitle(title).setItems(names.toTypedArray()){_,i->action(all[i])}.show()
        }
        val frame=android.widget.LinearLayout(a).apply{
            orientation=android.widget.LinearLayout.VERTICAL
            background=FlowUi.shape(a,FlowUi.sheet(a),30)
        }
        val header=android.widget.LinearLayout(a).apply{
            orientation=android.widget.LinearLayout.VERTICAL;setPadding(dp(22),dp(22),dp(22),dp(8))
            addView(label("WALLPAPER STUDIO",11f,accent,true).apply{letterSpacing=.14f})
            addView(label(t(a,"Profil wallpaper","Wallpaper profiles"),26f,ink,true))
        }
        frame.addView(header)
        frame.addView(android.widget.ScrollView(a).apply{
            isFillViewport=false;isVerticalScrollBarEnabled=false;addView(root)
        },android.widget.LinearLayout.LayoutParams(-1,0,1f))
        val dialog=android.app.Dialog(a)
        val close=android.widget.Button(a).apply{
            text=t(a,"Selesai","Done");textSize=15f;setTextColor(FlowUi.onAccent(a))
            background=a.getDrawable(R.drawable.flow_button_accent);setOnClickListener{dialog.dismiss()}
        }
        frame.addView(close,android.widget.LinearLayout.LayoutParams(-1,dp(56)).apply{setMargins(dp(18),dp(8),dp(18),dp(16))})
        dialog.setContentView(frame)
        text(t(a,"Profil: ","Profiles: ")+all.size+"/12")
        text(t(a,"Simpan foto, mask, jam dan rupa widget. Akses Android kekal berasingan.","Save photo, masks, clock and widget appearance. Android access stays separate."))
        section("Profil saya","My profiles")
        button("Simpan profil semasa","Save current profile"){
            val input=android.widget.EditText(a).apply{hint=t(a,"Nama profil","Profile name");filters=arrayOf(android.text.InputFilter.LengthFilter(60))}
            android.app.AlertDialog.Builder(a).setTitle(t(a,"Profil baharu","New profile")).setView(FlowUi.padded(input)).setPositiveButton(android.R.string.ok){_,_->
                dialog.dismiss();val name=input.text.toString();task(a,{save(a,name)},{configure(a,changed)})
            }.setNegativeButton(android.R.string.cancel,null).show()
        }
        button("Guna profil","Apply profile"){pick(t(a,"Pilih profil","Choose profile")){dir->dialog.dismiss();task(a,{apply(a,dir,true)},changed)}}
        section("Sejarah profil","Profile history")
        button("Profil digunakan baru-baru ini","Recently applied profiles"){
            val recent=WallpaperFilterStudio.history(a).mapNotNull{entry->all.firstOrNull{it.name==entry.first}?.let{it to entry.second}}
            if(recent.isEmpty()){message(a,"Belum ada sejarah profil.","No profile history yet.");return@button}
            val names=recent.map{(dir,at)->runCatching{read(dir).getString("name")}.getOrDefault(dir.name.take(8))+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at))}
            android.app.AlertDialog.Builder(a).setTitle(t(a,"Pulihkan profil tersimpan","Restore saved profile")).setItems(names.toTypedArray()){_,i->
                val dir=recent[i].first
                android.app.AlertDialog.Builder(a).setMessage(t(a,"Guna semula profil ini? Putaran automatik akan dimatikan.","Apply this saved profile again? Automatic rotation will be disabled."))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->dialog.dismiss();task(a,{apply(a,dir,true)},changed)}.show()
            }.show()
        }
        section("Tukar automatik","Automatic rotation")
        val modeLabel=when(p.getString("wallpaper_rotation","off")){
            "shuffle"->t(a,"Rawak","Shuffle")
            "schedule"->t(a,"Jadual","Schedule")
            else->t(a,"Mati","Off")
        }
        button("Mod · "+modeLabel,"Mode · "+modeLabel){
            val modes=arrayOf("off","shuffle","schedule")
            android.app.AlertDialog.Builder(a).setTitle(t(a,"Tukar ketika skrin dikunci","Switch when screen locks")).setSingleChoiceItems(arrayOf(t(a,"Mati","Off"),"Shuffle",t(a,"Jadual siang / malam","Day / night schedule")),modes.indexOf(p.getString("wallpaper_rotation","off"))){d,i->p.edit().putString("wallpaper_rotation",modes[i]).apply();d.dismiss();dialog.dismiss();configure(a,changed)}.show()
        }
        section("Jadual siang / malam","Day / night schedule")
        for((key,ms,en) in listOf(Triple("wallpaper_day_profile","Profil siang","Day profile"),Triple("wallpaper_night_profile","Profil malam","Night profile"))){
            val name=all.firstOrNull{it.name==p.getString(key,"")}?.let{runCatching{read(it).getString("name")}.getOrNull()}?:"—"
            button(ms+" · "+name,en+" · "+name){pick(t(a,ms,en)){dir->p.edit().putString(key,dir.name).apply();dialog.dismiss();configure(a,changed)}}
        }
        for((key,ms,en,def) in listOf(arrayOf("wallpaper_day_hour","Mula siang","Day starts","7"),arrayOf("wallpaper_night_hour","Mula malam","Night starts","19"))){
            val value=p.getInt(key,def.toInt()).coerceIn(0,23)
            button(ms+" · "+value+":00",en+" · "+value+":00"){
                val number=android.widget.NumberPicker(a).apply{minValue=0;maxValue=23;this.value=value}
                android.app.AlertDialog.Builder(a).setTitle(t(a,ms,en)).setView(number).setPositiveButton(android.R.string.ok){_,_->p.edit().putInt(key,number.value).apply();dialog.dismiss();configure(a,changed)}.show()
            }
        }
        section("Hujung minggu","Weekend override")
        val weekendName=all.firstOrNull{it.name==p.getString("wallpaper_weekend_profile","")}?.let{runCatching{read(it).getString("name")}.getOrNull()}?:"—"
        button("Profil hujung minggu · "+weekendName,"Weekend profile · "+weekendName){
            val names=listOf(t(a,"Ikut jadual biasa","Use regular schedule"))+all.map{runCatching{read(it).getString("name")}.getOrDefault(it.name.take(8))}
            android.app.AlertDialog.Builder(a).setTitle(t(a,"Profil hujung minggu","Weekend profile")).setItems(names.toTypedArray()){_,i->
                p.edit().putString("wallpaper_weekend_profile",if(i==0)"" else all[i-1].name).apply();dialog.dismiss();configure(a,changed)
            }.show()
        }
        section("Sandaran & pemulihan","Backup & restore")
        button("Eksport backup profil","Export profile backup"){
            pick(t(a,"Pilih profil backup","Choose backup profile")){dir->
                p.edit().putString("wallpaper_export_pending",dir.name).apply()
                dialog.dismiss();a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/zip";putExtra(Intent.EXTRA_TITLE,"LockStudio-profile.zip")},EXPORT)
            }
        }
        button("Import backup profil","Import profile backup"){
            dialog.dismiss();a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="application/zip"},IMPORT)
        }
        section("Pengurusan profil","Profile management")
        button("Padam profil","Delete profile"){
            pick(t(a,"Pilih profil","Choose profile")){dir->
                android.app.AlertDialog.Builder(a).setMessage(t(a,"Padam salinan profil ini sahaja? Wallpaper aktif tidak dipadam.","Delete only this saved profile? The active wallpaper is kept.")).setPositiveButton(android.R.string.ok){_,_->
                    synchronized(this){dir.deleteRecursively()}
                    dialog.dismiss();configure(a,changed)
                }.setNegativeButton(android.R.string.cancel,null).show()
            }
        }
        dialog.show()
        dialog.window?.apply{
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout((a.resources.displayMetrics.widthPixels-dp(28)).coerceAtLeast(dp(240)),
                (a.resources.displayMetrics.heightPixels*.85f).toInt())
        }
    }
    fun result(a:android.app.Activity,request:Int,result:Int,data:Intent?,changed:()->Unit):Boolean{
        if(request!=EXPORT&&request!=IMPORT)return false
        if(result!=android.app.Activity.RESULT_OK)return true
        val uri=data?.data?:return true
        task(a,{
            synchronized(this){
                if(request==EXPORT){
                    val id=DepthStore.prefs(a).getString("wallpaper_export_pending","")
                    val dir=requireNotNull(profiles(a).firstOrNull{it.name==id});validate(dir)
                    java.util.zip.ZipOutputStream(requireNotNull(a.contentResolver.openOutputStream(uri))).use{zip->
                        for(name in fileNames+listOf("profile.json")){
                            val f=File(dir,name);if(!f.isFile)continue
                            zip.putNextEntry(java.util.zip.ZipEntry(name));f.inputStream().use{it.copyTo(zip)};zip.closeEntry()
                        }
                    }
                }else{
                    require(profiles(a).size<12){"12 profile limit"}
                    val dir=File(base(a),UUID.randomUUID().toString());check(dir.mkdir())
                    try{
                        val allowed=(fileNames+listOf("profile.json")).toSet();val seen=mutableSetOf<String>()
                        var total=0L
                        java.util.zip.ZipInputStream(requireNotNull(a.contentResolver.openInputStream(uri))).use{zip->
                            while(true){
                                val entry=zip.nextEntry?:break
                                require(!entry.isDirectory&&entry.name in allowed&&seen.add(entry.name))
                                val limit=if(entry.name=="profile.json")65536L else if(entry.name in PhotoQuality.files)PHOTO_BYTES else 20000000L
                                File(dir,entry.name).outputStream().use{out->
                                    val buffer=ByteArray(16384);var count=0L
                                    while(true){val n=zip.read(buffer);if(n<0)break;count+=n;total+=n;require(count<=limit&&total<=100000000L+PHOTO_BYTES*PhotoQuality.files.size);out.write(buffer,0,n)}
                                }
                                zip.closeEntry()
                            }
                        }
                        validate(dir,decode=true) // [BARU] Reject unreadable PNG payloads before adding an imported profile.
                    }catch(e:Throwable){dir.deleteRecursively();throw e}
                }
            }
        },{configure(a,changed)})
        return true
    }
}
