package com.lockstudio.depth

import android.graphics.*
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// [BARU] A cached frosted wallpaper texture, subtle refraction and directional
// bevel lighting. The original glyph path remains crisp, with no blur on its
// outline. Works on both hardware and software Canvas without a full-screen layer.
internal class OpticalClockGlass {
    private var source:Bitmap?=null
    private var blurKey=-1
    private var texture:Bitmap?=null
    private var sampler:BitmapShader?=null
    private val matrix=Matrix()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val crop=RectF()
    private val backdrop=OpticalBackdrop() // [BARU] Common optical texture pipeline.

    private fun prepare(image:Bitmap?,blur:Float){
        val key=blur.roundToInt().coerceIn(0,30)
        if(image===source&&key==blurKey)return
        source=image;blurKey=key;texture=null;sampler=null
        if(image==null||image.isRecycled)return
        runCatching{
            // Bounded proxy only: no full resolution blur or AI on the clock.
            val scale=min(1f,256f/max(image.width,image.height))
            val w=max(1,(image.width*scale).roundToInt())
            val h=max(1,(image.height*scale).roundToInt())
            val small=Bitmap.createScaledBitmap(image,w,h,true)
            val pixels=IntArray(w*h)
            try{small.getPixels(pixels,0,w,0,0,w,h)}
            finally{if(small!==image)small.recycle()}
            val temp=IntArray(pixels.size)
            val radius=(key*0.12f).roundToInt().coerceIn(0,4)
            fun pass(input:IntArray,out:IntArray,horizontal:Boolean){
                val lines=if(horizontal)h else w
                val len=if(horizontal)w else h
                val stride=if(horizontal)1 else w
                for(line in 0 until lines){
                    val base=if(horizontal)line*w else line
                    var r=0;var g=0;var b=0
                    for(k in -radius..radius){
                        val p=input[base+k.coerceIn(0,len-1)*stride]
                        r+=Color.red(p);g+=Color.green(p);b+=Color.blue(p)
                    }
                    val n=radius*2+1
                    for(j in 0 until len){
                        out[base+j*stride]=Color.rgb(r/n,g/n,b/n)
                        val old=input[base+(j-radius).coerceIn(0,len-1)*stride]
                        val next=input[base+(j+radius+1).coerceIn(0,len-1)*stride]
                        r+=Color.red(next)-Color.red(old);g+=Color.green(next)-Color.green(old);b+=Color.blue(next)-Color.blue(old)
                    }
                }
            }
            if(radius>0)repeat(2){pass(pixels,temp,true);pass(temp,pixels,false)}
            val result=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
            result.prepareToDraw()
            texture=result;sampler=BitmapShader(result,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
        }
    }

    fun draw(c:Canvas,path:Path,bounds:RectF,image:Bitmap?,actualCrop:RectF?,
             w:Float,h:Float,blur:Float,opacity:Float,refraction:Float,highlight:Float,
             color:Int,light:Boolean,shine:Float){
        if(path.isEmpty||bounds.isEmpty)return
        val rgb=color and 0xffffff
        val saved=c.save()
        c.clipPath(path)
        paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true
        // [BARU] Preserve exact glyph mask and actual depth wallpaper crop.
        val rendered=backdrop.draw(c,image,w,h,bounds,0f,blur*(w/400f).coerceIn(1f,4f),
            refraction.coerceIn(0f,.25f)*bounds.height()*.16f,1.20f,0f,actualCrop,glyph=true)
        if(!rendered)prepare(image,blur)
        val tex=texture;val shader=sampler
        if(rendered){ /* Shared backdrop already drawn inside the glyph path. */ }
        else if(tex!=null&&shader!=null){
            if(actualCrop!=null&&!actualCrop.isEmpty)crop.set(actualCrop)
            else{
                val scale=max(w/tex.width,h/tex.height)
                val dw=tex.width*scale;val dh=tex.height*scale
                crop.set((w-dw)/2f,(h-dh)/2f,(w+dw)/2f,(h+dh)/2f)
            }
            matrix.setScale(crop.width()/tex.width,crop.height()/tex.height)
            matrix.postTranslate(crop.left,crop.top)
            // Refract the actual background slightly toward the glyph center.
            val magnification=1f+refraction.coerceIn(0f,.25f)*.10f
            matrix.postScale(magnification,magnification,bounds.centerX(),bounds.centerY())
            matrix.postTranslate(w*refraction*.009f,-h*refraction*.003f)
            shader.setLocalMatrix(matrix)
            paint.shader=shader
            // Full texture draw (not an alpha cutout through the subject).
            c.drawRect(bounds,paint);paint.shader=null
        }else{
            paint.color=if(light)0xffa4a8b1.toInt() else 0xff58606e.toInt()
            c.drawRect(bounds,paint)
        }
        // Let wallpaper hue dominate while adding a frosted neutral tint.
        val tint=(opacity.coerceIn(.10f,.90f)*145+15).roundToInt().coerceIn(25,165)
        fun argb(a:Int,rgb:Int)=(a.coerceIn(0,255) shl 24) or (rgb and 0xffffff)
        paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
            intArrayOf(argb(tint+36,rgb),argb(tint,rgb),argb(tint+22,rgb)),
            floatArrayOf(0f,.50f,1f),Shader.TileMode.CLAMP)
        c.drawRect(bounds,paint)
        // A broad, low-opacity specular reflection, separate from the rim.
        val reflection=(highlight.coerceIn(0f,.70f)*120).roundToInt()
        val y=bounds.top+bounds.height()*(.30f+.35f*shine.coerceIn(0f,1f))
        paint.shader=LinearGradient(bounds.left,y-bounds.height()*.36f,bounds.right,y+bounds.height()*.36f,
            intArrayOf(Color.TRANSPARENT,argb(reflection,0xffffff),Color.TRANSPARENT),
            floatArrayOf(0f,.55f,1f),Shader.TileMode.CLAMP)
        c.drawRect(bounds,paint)
        // Thick, low-contrast inner bevel and fine directional outer rim.
        // The strokes follow the same complete vector path, including counters.
        val rim=max(.65f,w*.0016f)
        paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
        paint.strokeWidth=rim*4f
        paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
            intArrayOf(0x45ffffff,0x15000000,0x32ffffff),
            floatArrayOf(0f,.50f,1f),Shader.TileMode.CLAMP)
        c.drawPath(path,paint)
        c.restoreToCount(saved)
        paint.strokeWidth=rim
        paint.shader=LinearGradient(bounds.left,bounds.top,bounds.right,bounds.bottom,
            intArrayOf(0x96ffffff.toInt(),0x28ffffff,0x70ffffff,0x42ffffff),
            floatArrayOf(0f,.38f,.72f,1f),Shader.TileMode.CLAMP)
        c.drawPath(path,paint)
        paint.shader=null;paint.style=Paint.Style.FILL
    }
}
