package com.lockstudio.depth

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.min

// [BARU] Tall monoline numerals drawn for Aquatic Depth. All measures are in design units
// where an ordinary digit is 185 wide and its stroke is 57; height is free.
internal object AquaticDigits {
    const val STROKE=57f
    private const val DIGIT=185f
    private const val ONE=160f
    private const val DOT=66f
    private const val GAP=36f
    private const val COLON_GAP=16f

    fun advance(c:Char)=when(c){'1'->ONE;':'->DOT;else->DIGIT}
    private fun gap(a:Char,b:Char)=if(a==':'||b==':')COLON_GAP else GAP
    fun width(text:String):Float {
        var total=0f
        for(i in text.indices)total+=advance(text[i])+if(i>0)gap(text[i-1],text[i]) else 0f
        return total
    }

    // Round ends need this much height, so a short box makes the numerals narrower instead of flat.
    fun scale(text:String,box:RectF)=minOf(box.width()/width(text).coerceAtLeast(1f),box.height()/380f)

    // The complete outline of the time, stretched to the box without distorting stroke widths.
    // With a contour every digit reaches down to the subject outline below it.
    fun path(text:String,box:RectF,upperDot:Float=.30f,contour:((Float,Float)->MagazineContourLayout.Floor?)?=null):Path {
        val scale=scale(text,box).coerceAtLeast(.001f)
        // Path.op leaves the holes of 0, 6, 8 and 9 to the even-odd rule, which addPath does not carry over.
        val result=Path().apply{fillType=Path.FillType.EVEN_ODD}
        var x=box.centerX()-width(text)*scale/2f
        for(i in text.indices){
            if(i>0)x+=gap(text[i-1],text[i])*scale
            val advance=advance(text[i])*scale
            val floor=contour?.invoke(x,x+advance)
            val height=if(floor==null)box.height() else (floor.min-box.top).coerceIn(min(380f*scale,box.height()),box.height())
            // The dots stay between the digits beside them, clear of the subject.
            val glyph=glyph(text[i],(if(floor!=null&&text[i]==':')min(height,430f*scale) else height)/scale,upperDot)
            glyph.transform(Matrix().apply{setScale(scale,scale);postTranslate(x,box.top)})
            result.addPath(if(floor==null||text[i]==':')glyph else ContourGlyph.fit(glyph,box.top,floor)?:glyph)
            x+=advance
        }
        return result
    }

    private fun glyph(c:Char,h:Float,upperDot:Float):Path {
        val s=STROKE;val w=DIGIT
        val l=s/2;val r=w-s/2;val t=s/2;val b=h-s/2
        val d=r-l // Diameter of the stroke centre line in the round ends.
        // In water only the top of a numeral shows, so whatever tells it apart must sit above the waves:
        // the waist of 3 and 8, the bowls of 5, 6 and 9 and the bar of 4. Heights are in design units,
        // [clear] above the point where the waves start to cover the glass.
        val wet=upperDot>.4f
        val dry=h*(upperDot-.20f)
        fun up(normal:Float,clear:Float,least:Float)=if(wet)maxOf(minOf(h*normal,dry-clear),least) else h*normal
        val hook=up(.29f,150f,t+d/2+s*.6f)
        val tail=if(wet)h*.845f else h*.72f // Short enough below the water to keep 3, 5 and 9 open.
        val line=Path()
        fun over(top:Float,from:Float,sweep:Float)=line.arcTo(l,top,r,top+d,from,sweep,false)
        when(c){
            ':'->return Path().apply{
                // Aquatic keeps the lower dot on the baseline and hides the upper one in the waves.
                val low=if(upperDot>.4f)h-DOT*.5f else h*.70f
                addOval(0f,low-DOT/2,DOT,low+DOT/2,Path.Direction.CW)
                val high=(h*upperDot).coerceIn(DOT*.5f,low-DOT)
                addOval(0f,high-DOT/2,DOT,high+DOT/2,Path.Direction.CW)
            }
            '1'->return Path().apply{
                // The flag keeps its size however tall the clock is; a stretched one reads as a 4.
                moveTo(ONE-s*.88f,0f);lineTo(ONE,0f);lineTo(ONE,h);lineTo(ONE-s,h);lineTo(ONE-s,s*1.32f)
                lineTo(0f,s*2.75f);lineTo(0f,s*1.55f);close()
            }
            '0'->{line.moveTo(l,t+d/2);over(t,180f,180f);line.lineTo(r,b-d/2);over(b-d,0f,180f);line.close()}
            '2'->{
                val waist=up(.46f,-60f,d+s*1.6f)
                line.moveTo(l,hook);line.lineTo(l,t+d/2);over(t,180f,180f)
                line.lineTo(r,waist*.43f);line.cubicTo(r,waist*.65f,r-d*.10f,waist*.78f,r-d*.25f,waist)
                line.lineTo(l,b);line.lineTo(w,b)
            }
            '3'->{
                val m=up(.475f,105f,d*1.12f+t)
                line.moveTo(l,hook.coerceAtMost(m-s*1.1f));line.lineTo(l,t+d/2);over(t,180f,180f)
                line.lineTo(r,m-d*.62f);line.cubicTo(r,m-d*.12f,r-d*.22f,m,w*.31f,m)
                line.moveTo(w*.31f,m);line.cubicTo(r-d*.22f,m,r,m+d*.12f,r,m+d*.62f)
                line.lineTo(r,b-d/2);over(b-d,0f,180f);line.lineTo(l,tail)
            }
            '4'->{
                val bar=up(.74f,s*1.1f,s*2.6f);val stem=w*.70f
                line.moveTo(w*.44f,0f);line.lineTo(l,bar);line.lineTo(w,bar)
                line.moveTo(stem,if(wet)bar*.56f else h*.40f);line.lineTo(stem,h)
            }
            '5'->{
                val bowl=up(.40f,155f,s*1.9f)
                line.moveTo(w,t);line.lineTo(l,t);line.lineTo(l,maxOf(if(wet)0f else h*.47f,bowl+d/2))
                line.moveTo(l,bowl+d/2);over(bowl,180f,180f)
                line.lineTo(r,b-d/2);over(b-d,0f,180f);line.lineTo(l,tail)
            }
            '6'->{
                val bowl=up(.40f,155f,s*2.6f)
                line.moveTo(r,if(wet)bowl-s*1.05f else h*.27f);line.lineTo(r,t+d/2);over(t,0f,-180f)
                line.lineTo(l,b-d/2);over(b-d,180f,-180f);line.lineTo(r,bowl+d/2);over(bowl,0f,-180f)
            }
            '7'->{line.moveTo(0f,t);line.lineTo(r,t);line.lineTo(w*.34f,h)}
            '8'->{
                val m=up(.475f,115f,t+d)
                line.moveTo(l,t+d/2);over(t,180f,180f);line.lineTo(r,m-d/2);over(m-d,0f,180f);line.close()
                line.moveTo(l,m+d/2);over(m,180f,180f);line.lineTo(r,b-d/2);over(b-d,0f,180f);line.close()
            }
            '9'->{
                val bowl=up(.60f,120f,t+d)
                line.moveTo(l,tail);line.lineTo(l,b-d/2);over(b-d,180f,-180f)
                line.lineTo(r,t+d/2);over(t,0f,-180f);line.lineTo(l,bowl-d/2);over(bowl-d,180f,-180f)
            }
            else->return Path()
        }
        val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            style=Paint.Style.STROKE;strokeWidth=s;strokeCap=Paint.Cap.BUTT;strokeJoin=Paint.Join.MITER;strokeMiter=8f
        }
        val outline=Path();pen.getFillPath(line,outline)
        // Joined strokes overlap; keep one clean outline so the glass rim has no inner seams.
        val clean=Path();clean.op(outline,Path(),Path.Op.UNION)
        // The sharp heel of 2 and 4 may not leave the digit cell.
        val cell=Path().apply{addRect(0f,0f,w,h,Path.Direction.CW)}
        clean.op(cell,Path.Op.INTERSECT)
        return clean
    }
}

// [BARU] Clear or frosted glass numerals for every depth mode. In Aquatic Depth they stand in the
// water: one part above the surface, one below it.
internal class AquaticClock {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix=Matrix()
    private var ink=Path()
    private var inkText=""
    private val inkBox=RectF()
    private var inkDot=0f
    private var inkProfile:MagazineContourLayout?=null
    val outline:Path get()=ink
    private var source:Bitmap?=null
    private var frost:Bitmap?=null
    private var frostTexture:BitmapShader?=null
    private var texture:BitmapShader?=null
    private val above=ColorMatrixColorFilter(tone(1f,.84f,16f,28f,44f))
    private val aboveEdge=ColorMatrixColorFilter(tone(.95f,.86f,40f,50f,64f))
    private val below=ColorMatrixColorFilter(tone(1f,.86f,8f,34f,58f))
    private val frosted=ColorMatrixColorFilter(tone(.90f,.58f,92f,95f,100f))
    private val frostedBelow=ColorMatrixColorFilter(tone(1f,.62f,36f,92f,122f))
    private val belowEdge=ColorMatrixColorFilter(tone(1f,.90f,22f,62f,88f))

    private fun tone(saturation:Float,gain:Float,r:Float,g:Float,b:Float)=ColorMatrix().apply{
        setSaturation(saturation)
        postConcat(ColorMatrix(floatArrayOf(gain,0f,0f,0f,r, 0f,gain,0f,0f,g, 0f,0f,gain,0f,b, 0f,0f,0f,1f,0f)))
    }

    fun release(){source=null;texture=null;frost=null;frostTexture=null;inkText="";inkProfile=null;ink=Path()}

    private fun prepare(time:String,box:RectF,profile:MagazineContourLayout?,bitmap:Bitmap?,frosty:Boolean,dot:Float=.30f){
        if(time!=inkText||dot!=inkDot||box!=inkBox||profile!==inkProfile){
            ink=AquaticDigits.path(time,box,dot,profile?.let{p->{l:Float,r:Float->p.floor(l,r,box.top,box.bottom)}})
            inkText=time;inkDot=dot;inkBox.set(box);inkProfile=profile
        }
        if(bitmap!==source){
            source=bitmap;frost=null;frostTexture=null
            texture=bitmap?.let{BitmapShader(it,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)}
        }
        // Two small resamples give a smooth blur once per wallpaper, without work on the frame path.
        if(frosty&&frost==null&&bitmap!=null)runCatching{
            val height=(24f*bitmap.height/bitmap.width).toInt().coerceIn(12,96)
            val scaled=Bitmap.createScaledBitmap(bitmap,96,height*4,true)
            val readable=if(scaled.config==Bitmap.Config.HARDWARE)scaled.copy(Bitmap.Config.ARGB_8888,false) else scaled
            val tiny=Bitmap.createScaledBitmap(readable,24,height,true)
            frost=Bitmap.createScaledBitmap(tiny,192,height*8,true)
            frostTexture=BitmapShader(frost!!,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
        }
    }

    // Whole numerals, used by Standard, Contour and Tall; the caller applies the foreground mask.
    fun draw(canvas:Canvas,time:String,date:String?,box:RectF,profile:MagazineContourLayout?,
             bitmap:Bitmap?,crop:RectF?,w:Float,h:Float,refraction:Boolean,frosty:Boolean){
        if(box.width()<1f||box.height()<1f)return
        prepare(time,box,profile,bitmap,frosty)
        if(date!=null)drawDate(canvas,date,box,w,h,if(profile!=null)box.centerX() else w/2f)
        glass(canvas,box,AquaticDigits.STROKE*AquaticDigits.scale(time,box),crop,w,h,refraction,false,frosty)
    }

    fun draw(canvas:Canvas,time:String,date:String?,box:RectF,water:AquaticRenderer,entryY:Float,band:Float,
             bitmap:Bitmap?,crop:RectF?,w:Float,h:Float,refraction:Boolean,transparency:Float,frosty:Boolean){
        if(box.width()<1f||box.height()<1f)return
        prepare(time,box,null,bitmap,frosty,((entryY+band*.55f-box.top)/box.height()).coerceIn(.41f,.9f))
        val stroke=AquaticDigits.STROKE*AquaticDigits.scale(time,box)
        if(date!=null)drawDate(canvas,date,box,w,h)
        val surface=canvas.saveLayerAlpha(0f,0f,w,h,255)
        canvas.save();canvas.clipPath(water.entry)
        glass(canvas,box,stroke,crop,w,h,refraction,false,frosty)
        canvas.restore()
        // A wet edge where the surface climbs the glass.
        canvas.save();canvas.clipPath(ink)
        paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE
        paint.color=0x30061a2a;paint.strokeWidth=h*.0060f;canvas.drawPath(water.entry,paint)
        paint.color=0x40d8f0ff;paint.strokeWidth=h*.0012f;canvas.drawPath(water.entry,paint)
        paint.reset()
        canvas.restore()
        water.lap(canvas,bitmap,crop,w,entryY-band*.42f,entryY+band*.12f,band,0f)
        canvas.restoreToCount(surface)
        // The sunken glass still shows faintly through the nearest waves, then the water closes over it.
        val end=entryY+band*.70f
        val ghost=canvas.saveLayerAlpha(0f,0f,w,h,96)
        canvas.save();canvas.clipPath(water.waves)
        glass(canvas,box,stroke,crop,w,h,refraction,true,frosty)
        canvas.restore()
        paint.reset()
        paint.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        paint.shader=LinearGradient(0f,entryY-band*.2f,0f,end,Color.TRANSPARENT,Color.BLACK,Shader.TileMode.CLAMP)
        canvas.drawRect(0f,0f,w,h,paint)
        paint.reset()
        water.lap(canvas,bitmap,crop,w,entryY-band*.2f,end,band,.7f)
        canvas.restoreToCount(ghost)
        val opacity=(255*(1f-transparency*.6f)).toInt().coerceIn(0,255)
        val layer=canvas.saveLayerAlpha(0f,0f,w,h,opacity)
        canvas.clipPath(water.submerged)
        glass(canvas,box,stroke,crop,w,h,refraction,true,frosty)
        canvas.restoreToCount(layer)
    }

    private fun drawDate(canvas:Canvas,date:String,box:RectF,w:Float,h:Float,x:Float=w/2f){
        paint.reset();paint.isAntiAlias=true;paint.color=0xf2ffffff.toInt();paint.textAlign=Paint.Align.CENTER
        paint.typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);paint.textSize=w*.052f
        paint.setShadowLayer(w*.008f,0f,w*.002f,0x66000000)
        canvas.drawText(date,x,(box.top-h*.013f).coerceAtLeast(h*.075f),paint)
        paint.clearShadowLayer()
    }

    // Wallpaper seen through the glass, displaced and slightly smaller than the real scenery.
    private fun lens(picture:Bitmap,shader:BitmapShader,crop:RectF,box:RectF,scale:Float,dx:Float,dy:Float){
        matrix.setScale(crop.width()/picture.width,crop.height()/picture.height)
        matrix.postTranslate(crop.left,crop.top)
        matrix.postScale(scale,scale,box.centerX(),box.centerY())
        matrix.postTranslate(dx,dy)
        shader.setLocalMatrix(matrix)
        paint.shader=shader
    }

    private fun glass(canvas:Canvas,box:RectF,stroke:Float,crop:RectF?,w:Float,h:Float,refraction:Boolean,under:Boolean,frosty:Boolean){
        val picture=source;val clear=texture;val soft=frost;val softTexture=frostTexture
        // A faint contact shade separates clear glass from bright clouds.
        paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
        paint.strokeWidth=stroke*.16f;paint.color=if(under)0x22001828 else 0x26081420
        canvas.drawPath(ink,paint)
        paint.style=Paint.Style.FILL
        paint.color=Color.BLACK // Shaders are multiplied by the paint alpha.
        paint.isFilterBitmap=true
        if(frosty&&soft!=null&&softTexture!=null&&crop!=null){
            lens(soft,softTexture,crop,box,1f,0f,0f)
            paint.colorFilter=if(under)frostedBelow else frosted
            canvas.drawPath(ink,paint)
        }else if(refraction&&picture!=null&&clear!=null&&crop!=null){
            lens(picture,clear,crop,box,.93f,-w*.035f,if(under)-h*.012f else h*.026f)
            paint.colorFilter=if(under)below else above
            canvas.drawPath(ink,paint)
        }
        paint.colorFilter=null
        paint.shader=if(under)LinearGradient(0f,box.centerY(),0f,box.bottom,0x5a18b4f5,0x5a4aa8e0,Shader.TileMode.CLAMP)
            else LinearGradient(0f,box.top,0f,box.bottom,if(frosty)0x4dffffff else 0x2cf0f8ff,0x268cc4f4,Shader.TileMode.CLAMP)
        canvas.drawPath(ink,paint)
        canvas.save();canvas.clipPath(ink)
        paint.style=Paint.Style.STROKE
        // The rounded edge bends the picture the other way.
        if(refraction&&!frosty&&picture!=null&&clear!=null&&crop!=null){
            lens(picture,clear,crop,box,1.08f,w*.045f,-h*.022f)
            paint.colorFilter=if(under)belowEdge else aboveEdge
            paint.strokeWidth=stroke*.46f;paint.alpha=105
            canvas.drawPath(ink,paint)
            paint.strokeWidth=stroke*.26f;paint.alpha=150
            canvas.drawPath(ink,paint)
            paint.colorFilter=null;paint.alpha=255
        }
        paint.shader=null
        // Bevel: a dark inner lip under a bright glint, each fading towards the middle.
        paint.color=if(under)0x20003a5c else 0x1c0a1a2c
        for(size in floatArrayOf(.38f,.30f,.22f)){paint.strokeWidth=stroke*size;canvas.drawPath(ink,paint)}
        paint.color=if(under)0x306fd6ff else 0x34ffffff
        for(size in floatArrayOf(.18f,.12f,.08f)){paint.strokeWidth=stroke*size;canvas.drawPath(ink,paint)}
        canvas.restore()
        paint.color=Color.BLACK
        paint.strokeWidth=(stroke*.038f).coerceAtLeast(1f)
        paint.shader=if(under)LinearGradient(box.left,box.centerY(),box.right,box.bottom,
            intArrayOf(0xd08fe4ff.toInt(),0x9058c4f4.toInt(),0xe0a8ecff.toInt()),null,Shader.TileMode.CLAMP)
            else LinearGradient(box.left,box.top,box.right,box.bottom,
            intArrayOf(0xf2ffffff.toInt(),0x9ce6f0fa.toInt(),0xe6ffffff.toInt()),null,Shader.TileMode.CLAMP)
        canvas.drawPath(ink,paint)
        paint.reset()
    }
}

// [BARU] One choice decides whether the glass numerals replace the selected clock face.
internal enum class GlassNumerals { CLEAR, FROST;
    companion object {
        const val KEY="glass_numerals"
        val choices=listOf("auto","clear","frost","style")
        // Auto means clear glass in Aquatic Depth and the selected clock face everywhere else.
        fun resolve(choice:String?,aquatic:Boolean):GlassNumerals?=when(choice){
            "clear"->CLEAR
            "frost"->FROST
            "style"->null
            else->if(aquatic)CLEAR else null
        }
        fun active(p:android.content.SharedPreferences):GlassNumerals?=
            resolve(p.getString(KEY,"auto"),p.getBoolean("depth",true)&&MultiStyleDepthClockView.depthMode(p)==MultiStyleDepthClockView.DepthMode.AQUATIC)
        // Glass numerals can always be resized and dragged, whatever clock face is selected.
        fun adjustable(p:android.content.SharedPreferences)=active(p)!=null||MultiStyleDepthClockView.style(p).adjustable
    }
}
