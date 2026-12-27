package com.lockstudio.depth

import android.content.Context
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.animation.ValueAnimator
import kotlin.math.abs
import kotlin.math.max

// [BARU] Hardware glass pipeline. RenderNode is isolated behind the API guard,
// and the original clipped bitmap/gradient path remains the software fallback.
internal class PremiumGlass {
    private var source:Bitmap?=null
    private var cacheKey=""
    private var node:RenderNode?=null
    fun draw(canvas:Canvas,bitmap:Bitmap?,w:Float,h:Float,blur:Float,refraction:Float):Boolean {
        if(Build.VERSION.SDK_INT<31||!canvas.isHardwareAccelerated||bitmap==null||bitmap.isRecycled)return false
        return try {
            val wi=w.toInt().coerceAtLeast(1);val hi=h.toInt().coerceAtLeast(1)
            val key="$wi:$hi:$blur:$refraction"
            if(bitmap!==source||cacheKey!=key||node==null){
                val n=RenderNode("LockStudio glass").apply { setPosition(0,0,wi,hi) }
                val c=n.beginRecording(wi,hi)
                try {
                    val scale=max(w/bitmap.width,h/bitmap.height)
                    val dw=bitmap.width*scale;val dh=bitmap.height*scale
                    c.drawBitmap(bitmap,null,RectF((w-dw)/2,(h-dh)/2,(w+dw)/2,(h+dh)/2),Paint(Paint.FILTER_BITMAP_FLAG))
                }finally{n.endRecording()}
                var effect:RenderEffect?=if(blur>0f)RenderEffect.createBlurEffect(blur.coerceAtLeast(0.1f),blur.coerceAtLeast(0.1f),Shader.TileMode.CLAMP) else null
                if(Build.VERSION.SDK_INT>=33&&refraction>0f){
                    val warp=RuntimeShader("""
                        uniform shader content;
                        uniform float strength;
                        half4 main(float2 p) {
                            float2 offset = float2(sin(p.y * 0.035), cos(p.x * 0.025)) * strength;
                            return content.eval(p + offset);
                        }
                    """.trimIndent())
                    warp.setFloatUniform("strength",refraction*24f)
                    val refract=RenderEffect.createRuntimeShaderEffect(warp,"content")
                    effect=if(effect!=null)RenderEffect.createChainEffect(refract,effect) else refract
                }
                n.setRenderEffect(effect);source=bitmap;cacheKey=key;node=n
            }
            val cached=node?:return false
            canvas.drawRenderNode(cached);true
        }catch(_:Exception){node=null;false}
    }
}

// [BARU] Shared standard optical glass. Independent implementation of edge-distance
// refraction; no launcher source, binary resources, depth bevel or RGB splitting.
// A bounded shared wallpaper cache keeps blur off the steady-state drawing path.
internal object OpticalTextureCache {
    private data class Key(val image:Bitmap,val radius:Int,val width:Int,val height:Int)
    private val cache=object:android.util.LruCache<Key,Bitmap>(12*1024*1024){
        override fun sizeOf(key:Key,value:Bitmap)=value.byteCount
    }
    fun get(image:Bitmap,screenScale:Float,blur:Float):Bitmap? {
        if(image.isRecycled||!screenScale.isFinite()||screenScale<=0f)return null
        val resize=kotlin.math.min(1f,640f/kotlin.math.max(image.width,image.height))
        val w=kotlin.math.max(1,kotlin.math.round(image.width*resize).toInt())
        val h=kotlin.math.max(1,kotlin.math.round(image.height*resize).toInt())
        // Two separable box passes approximate a smooth Gaussian. Radius is
        // expressed in actual screen pixels, then converted to texture pixels.
        val radius=kotlin.math.round(blur.coerceAtLeast(0f)*resize/screenScale*.72f).toInt().coerceIn(0,30)
        val key=Key(image,radius,w,h)
        cache.get(key)?.takeUnless{it.isRecycled}?.let{return it}
        return runCatching {
            val scaled=Bitmap.createScaledBitmap(image,w,h,true)
            val readable=if(scaled.config==Bitmap.Config.HARDWARE)scaled.copy(Bitmap.Config.ARGB_8888,false) else scaled
            val src=readable?:return null
            val pixels=IntArray(w*h)
            src.getPixels(pixels,0,w,0,0,w,h)
            if(radius>0){
                val temp=IntArray(pixels.size)
                fun pass(input:IntArray,output:IntArray,horizontal:Boolean){
                    val lines=if(horizontal)h else w
                    val len=if(horizontal)w else h
                    val stride=if(horizontal)1 else w
                    val count=radius*2+1
                    for(line in 0 until lines){
                        val start=if(horizontal)line*w else line
                        var r=0;var g=0;var b=0
                        for(t in -radius..radius){
                            val v=input[start+t.coerceIn(0,len-1)*stride]
                            r+=Color.red(v);g+=Color.green(v);b+=Color.blue(v)
                        }
                        for(x in 0 until len){
                            output[start+x*stride]=Color.rgb(r/count,g/count,b/count)
                            val drop=input[start+(x-radius).coerceIn(0,len-1)*stride]
                            val add=input[start+(x+radius+1).coerceIn(0,len-1)*stride]
                            r+=Color.red(add)-Color.red(drop);g+=Color.green(add)-Color.green(drop);b+=Color.blue(add)-Color.blue(drop)
                        }
                    }
                }
                repeat(2){pass(pixels,temp,true);pass(temp,pixels,false)}
            }
            Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888).also{it.prepareToDraw();cache.put(key,it)}
        }.getOrNull()
    }
}
internal class OpticalBackdrop {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val transform=Matrix()
    private val dest=RectF()
    private var runtime:RuntimeShader?=null
    private var shaderFailed=false
    // [BARU] Rounded-rectangle signed distance and a smooth edge-local displacement.
    // The flat central region is not warped. All RGB channels use the same sample.
    private val edgeProgram="""
        uniform shader photo;
        uniform float2 center;
        uniform float2 halfBox;
        uniform float radius;
        uniform float edgeBand;
        uniform float bend;
        uniform float saturation;
        uniform float rimWidth;
        uniform float rimAmount;
        float boundary(float2 q) {
            float2 d=abs(q)-halfBox+float2(radius);
            return length(max(d,float2(0.0)))+min(max(d.x,d.y),0.0)-radius;
        }
        half4 main(float2 p) {
            float2 q=p-center;
            float dist=boundary(q);
            float t=clamp(1.0+dist/max(edgeBand,1.0),0.0,1.0);
            float fall=t*t*(3.0-2.0*t);
            float2 n=float2(boundary(q+float2(0.75,0.0))-boundary(q-float2(0.75,0.0)),
                            boundary(q+float2(0.0,0.75))-boundary(q-float2(0.0,0.75)));
            n=n/max(length(n),0.001);
            half4 sample=photo.eval(p-n*bend*fall);
            half3 rgb=sample.rgb;
            half gray=dot(rgb,half3(0.2126,0.7152,0.0722));
            rgb=clamp(mix(half3(gray),rgb,half(saturation)),0.0,1.0);
            float lit=0.30+0.70*max(0.0,dot(n,float2(-0.7071,-0.7071)));
            float rim=(1.0-smoothstep(0.0,max(rimWidth,0.1),abs(dist+0.6)))*lit*rimAmount;
            rgb=mix(rgb,half3(1.0),half(clamp(rim,0.0,0.65)));
            return half4(rgb,sample.a);
        }
    """.trimIndent()
    // [BARU] For arbitrary clock glyphs use the same texture/blur pipeline, but
    // preserve the true glyph path. A rounded-card distance field must not be
    // mistaken for the boundary of individual numerals.
    fun draw(c:Canvas,image:Bitmap?,w:Float,h:Float,box:RectF,radius:Float,
             blur:Float,bend:Float,saturation:Float=1.25f,rim:Float=.26f,
             actualCrop:RectF?=null,glyph:Boolean=false,reduced:Boolean=false):Boolean{ // [BARU]
        if(image==null||image.isRecycled||box.isEmpty||w<=0f||h<=0f)return false
        if(actualCrop!=null&&!actualCrop.isEmpty)dest.set(actualCrop)
        else{
            val scale=kotlin.math.max(w/image.width,h/image.height)
            val dw=image.width*scale;val dh=image.height*scale
            dest.set((w-dw)/2f,(h-dh)/2f,(w+dw)/2f,(h+dh)/2f)
        }
        val tex=OpticalTextureCache.get(image,kotlin.math.max(dest.width()/image.width,dest.height()/image.height),blur)?:return false
        val photo=BitmapShader(tex,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
        transform.setScale(dest.width()/tex.width,dest.height()/tex.height)
        transform.postTranslate(dest.left,dest.top)
        if(glyph&&bend>0f&&!reduced){
            val factor=1f+(bend/kotlin.math.max(1f,box.height())).coerceIn(0f,.08f)
            transform.postScale(factor,factor,box.centerX(),box.centerY())
        }
        photo.setLocalMatrix(transform)
        paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true
        val saved=c.save()
        try{
            if(!glyph){
                val rad=radius.coerceIn(0f,kotlin.math.min(box.width(),box.height())/2f)
                c.clipPath(Path().apply{addRoundRect(box,rad,rad,Path.Direction.CW)})
                if(Build.VERSION.SDK_INT>=33&&c.isHardwareAccelerated&&!shaderFailed&&!reduced){
                    try{
                        val shader=runtime?:RuntimeShader(edgeProgram).also{runtime=it}
                        shader.setInputShader("photo",photo)
                        shader.setFloatUniform("center",box.centerX(),box.centerY())
                        shader.setFloatUniform("halfBox",box.width()/2f,box.height()/2f)
                        shader.setFloatUniform("radius",rad)
                        shader.setFloatUniform("edgeBand",kotlin.math.min(kotlin.math.min(box.width(),box.height())*.36f,kotlin.math.max(1f,rad*.8f)))
                        shader.setFloatUniform("bend",bend.coerceIn(0f,rad*.7f))
                        shader.setFloatUniform("saturation",saturation.coerceIn(1f,1.8f))
                        shader.setFloatUniform("rimWidth",kotlin.math.max(1f,rad*.075f))
                        shader.setFloatUniform("rimAmount",rim.coerceIn(0f,.5f))
                        paint.shader=shader;c.drawRect(box,paint);paint.shader=null;return true
                    }catch(e:Exception){shaderFailed=true;runtime=null;android.util.Log.w("LockStudioOptics","AGSL unavailable; using frosted texture",e)}
                }
            }
            // Software/older Android fallback and glyph path: same smooth
            // wallpaper texture with saturation, without unsupported refraction.
            paint.shader=photo
            paint.colorFilter=ColorMatrixColorFilter(ColorMatrix().apply{setSaturation(saturation.coerceIn(1f,1.8f))})
            c.drawRect(box,paint)
            return true
        }finally{paint.shader=null;paint.colorFilter=null;c.restoreToCount(saved)}
    }
}

// [BARU] Low-rate smoothed gravity sensor; register only on visible interactive
// views, never gallery thumbnails or the system's real AOD.
internal class ClockParallax(private val view:View):SensorEventListener {
    private val manager=view.context.getSystemService(SensorManager::class.java)
    private val power=view.context.getSystemService(PowerManager::class.java)
    private var active=false
    var x=0f;private set
    var y=0f;private set
    fun update(allowed:Boolean){
        val prefs=DepthStore.prefs(view.context)
        // [BARU] Stop the sensor when reduced motion is enabled.
        val wanted=allowed&&!prefs.getBoolean("studio_reduce_motion",false)&&view.isAttachedToWindow&&view.isShown&&power.isInteractive&&!LockPerformance.constrained(view.context)&&
            ValueAnimator.areAnimatorsEnabled()&&prefs.getBoolean("master_animate",true)&&
            (prefs.getBoolean("master_parallax",false)||prefs.getBoolean("portrait_spatial",false))&&!prefs.getBoolean("master_low_power",false)
        if(wanted==active)return
        if(wanted){
            val sensor=manager.getDefaultSensor(Sensor.TYPE_GRAVITY)?:manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            active=sensor!=null&&manager.registerListener(this,sensor,SensorManager.SENSOR_DELAY_UI)
        }else stop()
    }
    fun stop(){if(active)manager.unregisterListener(this);active=false;x=0f;y=0f}
    override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int){}
    override fun onSensorChanged(event:SensorEvent){
        if(!active||!view.isAttachedToWindow||!view.isShown||view.windowVisibility!=View.VISIBLE||!power.isInteractive||LockPerformance.constrained(view.context)){stop();return} // [BARU]
        val p=DepthStore.prefs(view.context)
        if(!(p.getBoolean("master_parallax",false)||p.getBoolean("portrait_spatial",false))||p.getBoolean("master_low_power",false)){stop();view.invalidate();return}
        val strength=p.getInt("master_parallax_strength",55).coerceIn(0,100)/100f
        val maxPx=12f*view.resources.displayMetrics.density*strength
        val nx=(event.values[0]/9.81f).coerceIn(-1f,1f)*maxPx
        val ny=(event.values[1]/9.81f).coerceIn(-1f,1f)*maxPx
        val a=x*0.82f+nx*0.18f;val b=y*0.82f+ny*0.18f
        if(abs(a-x)+abs(b-y)>0.12f*view.resources.displayMetrics.density){x=a;y=b;view.postInvalidateOnAnimation()}
    }
}


// [BARU] Schedule optional effects together; direct gestures never wait for this.
internal fun requestStudioAnimationFrame(view:View){
    if(view is MultiStyleDepthClockView)view.requestMotionFrame() else view.postInvalidateOnAnimation()
}

/** For slow decoration: the next frame comes after [delay], unless something else draws earlier. */
internal fun requestStudioFrameIn(view:View,delay:Long){
    if(view is MultiStyleDepthClockView)view.requestFrameIn(delay) else view.postInvalidateDelayed(delay)
}

// [BARU] Power and thermal budget shared by clock, glass and chrome.
// [BARU] Pure, testable CPU pacing policy. Never changes device refresh rate.
internal class FrameBudget {
    private var slow=0
    var paced=false
        private set
    fun record(ms:Double,refreshHz:Float){
        if(!ms.isFinite()||ms<0.0)return // [BARU] Ignore invalid samples.
        val hz=if(refreshHz.isFinite()&&refreshHz>0f)refreshHz.coerceIn(30f,120f) else 60f
        val budget=1000.0/hz
        slow=(slow+if(ms>budget*1.08)2 else if(ms<budget*.60)-1 else 0).coerceIn(0,24)
        if(slow>=12)paced=true else if(slow<=3)paced=false
    }
    fun delay(adaptive:Boolean):Long=if(adaptive&&paced)33L else 0L
}

internal object LockPerformance {
    private var checkedAt=-10000L
    private var limited=false
    private var thermal=0
    private var powerSave=false
    private var averageMs=0.0
    private val frameBudget=FrameBudget() // [BARU]
    private var displayHz=60f
    @Synchronized fun constrained(c:android.content.Context):Boolean{
        if(SafeMode.reduced)return true
        if(!DepthStore.prefs(c).getBoolean("adaptive_performance",true))return false
        refresh(c)
        return limited
    }
    @Synchronized fun thermal(c:android.content.Context):Int{refresh(c);return thermal}
    private fun refresh(c:android.content.Context){
        val now=android.os.SystemClock.elapsedRealtime()
        if(now-checkedAt>=1500L){
            checkedAt=now
            val pm=c.getSystemService(android.os.PowerManager::class.java)
            powerSave=pm.isPowerSaveMode
            thermal=if(android.os.Build.VERSION.SDK_INT>=29)pm.currentThermalStatus else 0
            limited=powerSave||thermal>=android.os.PowerManager.THERMAL_STATUS_MODERATE
        }
    }
    @Synchronized fun record(nanos:Long,refreshHz:Float=60f){
        val ms=nanos/1_000_000.0
        averageMs=if(averageMs==0.0)ms else averageMs*.9+ms*.1
        displayHz=if(refreshHz.isFinite()&&refreshHz>0f)refreshHz.coerceIn(30f,120f) else 60f
        frameBudget.record(ms,displayHz)
    }
    // [BARU] Optional animation pacing, not a measured GPU/display FPS cap.
    @Synchronized fun animationDelay(c:android.content.Context):Long=
        frameBudget.delay(DepthStore.prefs(c).getBoolean("adaptive_performance",true))
    @Synchronized fun report(c:android.content.Context):String{
        refresh(c)
        val reduced=constrained(c)
        val ms=StudioLocale.ms(c)
        val render=if(averageMs>0)java.lang.String.format(java.util.Locale.US,"%.1f ms",averageMs) else "—"
        return (if(ms)"Mod adaptif: " else "Adaptive mode: ")+(if(reduced)if(ms)"Ringan" else "Reduced" else "Normal")+
            "\n"+(if(ms)"Purata masa lukis skrin kunci (CPU): " else "Average lockscreen draw time (CPU): ")+render+
            "\n"+(if(ms)"Status haba Android: " else "Android thermal status: ")+thermal+
            "\n"+(if(ms)"Penjimat bateri sistem: " else "System battery saver: ")+powerSave+
            "\n"+(if(ms)"Kadar segar semula paparan: " else "Display refresh rate: ")+displayHz+" Hz"+
            "\n"+(if(ms)"Jeda animasi pilihan: " else "Optional animation pacing: ")+animationDelay(c)+" ms"+
            "\n"+(if(ms)"Bukan ukuran FPS atau GPU." else "Not an FPS or GPU measurement.")
    }
}
