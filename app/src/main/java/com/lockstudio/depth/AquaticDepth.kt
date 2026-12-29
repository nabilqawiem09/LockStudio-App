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
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// [BARU] Aquatic settings and pure geometry, shared with presets, profiles and JVM tests.
internal object AquaticPolicy {
    const val AUTO_LINE="aquatic_auto_waterline"
    const val REFRACTION="aquatic_refraction"
    const val RIPPLE="aquatic_ripple"
    const val LINE="aquatic_waterline"
    const val BAND="aquatic_band"
    const val TRANSPARENCY="aquatic_transparency"
    const val SUBJECT="aquatic_subject"
    const val BAND_DEFAULT=6
    // [BARU] V17
    const val SPEED="aquatic_wave_speed"
    const val WAVES="aquatic_wave_height"
    const val SHEEN="aquatic_reflection"
    const val AUTO_DOTS="aquatic_notification_dots"
    val v17=setOf(SPEED,WAVES,SHEEN)
    /** The time of one full wave, in milliseconds; 100 keeps the earlier 6 seconds. */
    fun period(speed:Int)=600000L/speed.coerceIn(25,300)
    val booleanKeys=setOf(ClockFitPolicy.key(MultiStyleDepthClockView.DepthMode.AQUATIC),AUTO_LINE,REFRACTION,RIPPLE,SUBJECT,AUTO_DOTS)
    val intKeys=setOf(LINE,BAND,TRANSPARENCY)+v17

    // Centre the clock on the water, but never leave the space reserved above widgets and cards.
    fun fitTop(water:Float,height:Float,top:Float,limit:Float):Float =
        (water-height/2f).coerceIn(top,(limit-height).coerceAtLeast(top))

    // Tall enough to stand in the water with its feet showing below the front edge.
    fun fitBox(water:Float,w:Float,h:Float,characters:Int):FloatArray {
        val half=w*(if(characters>4).82f else .77f)/2f
        val top=h*.135f
        val bottom=(water+h*.085f).coerceIn(top+h*.22f,h*.62f)
        return floatArrayOf(w/2f-half,top,w/2f+half,bottom)
    }

    fun rowBrightness(pixels:IntArray,w:Int,h:Int)=FloatArray(h){y->
        var sum=0f
        for(x in 0 until w){val c=pixels[y*w+x];sum+=.30f*((c shr 16) and 255)+.59f*((c shr 8) and 255)+.11f*(c and 255)}
        sum/w/255f
    }

    /**
     * Over-under pictures show the water twice: the far surface, then its front edge above the
     * underwater scene. Follows that front edge column by column, as fractions of the height.
     * Null when there is no water on both sides of a continuous edge.
     */
    fun frontEdge(pixels:IntArray,w:Int,h:Int):FloatArray?{
        if(w<16||h<96||pixels.size<w*h)return null
        val sums=Array(3){FloatArray((h+1)*w)}
        for(x in 0 until w)for(y in 0 until h){
            val color=pixels[y*w+x]
            for(c in 0..2)sums[c][(y+1)*w+x]=sums[c][y*w+x]+((color shr (16-8*c)) and 255)/255f
        }
        fun mean(c:Int,x:Int,from:Int,to:Int)=(sums[c][to*w+x]-sums[c][from*w+x])/(to-from)
        fun cool(x:Int,from:Int,to:Int)=min(mean(1,x,from,to),mean(2,x,from,to))-mean(0,x,from,to)
        val k=h/70;val reach=h/21;val span=h/34
        val low=h/5;val high=h*3/4
        val energy=FloatArray(w*h)
        for(y in low-span until high+span)for(x in 0 until w){
            var sum=0f
            for(c in 0..2)sum+=abs(mean(c,x,y-k,y)-mean(c,x,y,y+k))
            energy[y*w+x]=sum/3f
        }
        var best=.12f;var found:IntArray?=null
        val rows=span*2+1
        val total=Array(w){FloatArray(rows)};val from=Array(w){IntArray(rows)}
        for(center in low..high step (h/100).coerceAtLeast(1)){
            val top=center-span
            for(i in 0 until rows)total[0][i]=energy[(top+i)*w]
            for(x in 1 until w)for(i in 0 until rows){
                var value=total[x-1][i];var origin=i
                for(j in intArrayOf(i-1,i+1))if(j in 0 until rows&&total[x-1][j]-.02f>value){value=total[x-1][j]-.02f;origin=j}
                total[x][i]=value+energy[(top+i)*w+x];from[x][i]=origin
            }
            var i=(0 until rows).maxByOrNull{total[w-1][it]}?:continue
            val path=IntArray(w)
            for(x in w-1 downTo 0){path[x]=top+i;i=from[x][i]}
            var strength=0f;var covered=0;var above=0f;var below=0f
            for(x in 0 until w){
                val y=path[x];val e=energy[y*w+x]
                strength+=e;if(e>.04f)covered++
                above+=cool(x,y-reach,y-1);below+=cool(x,y+1,y+reach)
            }
            strength/=w;above/=w;below/=w
            val coverage=covered/w.toFloat()
            if(above<.08f||below<above+.02f||coverage<.8f)continue
            val score=strength*coverage+1.5f*(below-above)
            if(score>best){best=score;found=path}
        }
        return found?.let{p->FloatArray(w){x->
            var sum=0;var n=0
            for(j in (x-1).coerceAtLeast(0)..(x+1).coerceAtMost(w-1)){sum+=p[j];n++}
            sum/n.toFloat()/h
        }}
    }

    /**
     * Finds the shoreline or horizon of an ARGB thumbnail, as a fraction of its height.
     * A row qualifies when it is a wide horizontal edge above cool (blue or green) water,
     * or when the picture below it mirrors the picture above it. Null means "not sure".
     */
    fun detect(pixels:IntArray,w:Int,h:Int):Float?{
        if(w<16||h<48||pixels.size<w*h)return null
        val x0=w/8;val x1=w-w/8;val columns=x1-x0
        fun channel(x:Int,y:Int,shift:Int)=((pixels[y*w+x] shr shift) and 255)/255f
        fun luma(x:Int,y:Int)=.299f*channel(x,y,16)+.587f*channel(x,y,8)+.114f*channel(x,y,0)
        val cool=FloatArray(h){y->
            var sum=0f
            for(x in x0 until x1)sum+=min(channel(x,y,8),channel(x,y,0))-channel(x,y,16)
            sum/columns
        }
        var best=0f;var line:Float?=null
        for(y in h*26/100..h*77/100){
            var edge=0f;var changed=0
            for(x in x0 until x1){
                var difference=0f
                for(shift in intArrayOf(16,8,0)){
                    var above=0f;var below=0f
                    for(i in 0 until 3){above+=channel(x,y-1-i,shift);below+=channel(x,y+i,shift)}
                    difference+=abs(above-below)/9f
                }
                edge+=difference
                if(difference>.05f)changed++
            }
            edge/=columns
            val coherence=changed/columns.toFloat()
            val wideEdge=edge>.05f&&coherence>=.7f
            val depth=min(h-y,h/8)
            val water=(y until y+depth).all{cool[it]>.04f}
            val mirror=mirror(y,min(min(y,h-y),h/6),x0,x1,::luma)
            if(!((wideEdge&&water)||(wideEdge&&mirror>.5f)||mirror>.8f))continue
            // A visible shoreline above water outranks a reflection without one.
            val score=(if(wideEdge&&water)1f else 0f)+edge*coherence+.5f*mirror.coerceAtLeast(0f)
            if(score>best){best=score;line=y/h.toFloat()}
        }
        return line
    }

    // Correlation of the rows below y with the flipped rows above it. Column means are removed,
    // so plain vertical shapes such as trunks and walls do not count as a reflection.
    private inline fun mirror(y:Int,rows:Int,x0:Int,x1:Int,luma:(Int,Int)->Float):Float{
        var ab=0f;var aa=0f;var bb=0f;var difference=0f
        for(x in x0 until x1){
            var meanA=0f;var meanB=0f
            for(i in 0 until rows){meanA+=luma(x,y-1-i);meanB+=luma(x,y+i)}
            meanA/=rows;meanB/=rows
            for(i in 0 until rows){
                val a=luma(x,y-1-i)-meanA;val b=luma(x,y+i)-meanB
                ab+=a*b;aa+=a*a;bb+=b*b
                difference+=abs(luma(x,y-1-i)-luma(x,y+i))
            }
        }
        val samples=(x1-x0)*rows
        // Nearly flat areas carry no reflection evidence.
        if(aa/samples<.0004f||bb/samples<.0004f)return 0f
        // A dark band between bright sky and mid-tone water is symmetric but not a reflection.
        if(difference/samples>.15f)return 0f
        return ab/sqrt(aa*bb)
    }
}

// [BARU] Finds the water once per wallpaper and cuts any clock face at its surface. The wallpaper
// itself is never repainted.
internal class AquaticRenderer {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val atop=PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val cutout=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val inside=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    private val washLayer=Paint().apply{xfermode=cutout}
    private val matrix=Matrix()
    /** What one look at the wallpaper found. */
    private class Water(val line:Float?,val edge:FloatArray?,val brightness:FloatArray?)
    private var source:Bitmap?=null
    private var line:Float?=null
    private var edge:FloatArray?=null
    private var brightness:FloatArray?=null // Mean brightness of each picture row.
    private var texture:BitmapShader?=null
    // The water comes closer on the left, so the clock enters it a little lower there.
    private val SLOPE=.35f
    val entry=Path() // Everything above the point where the clock enters the waves.
    val waves=Path() // The surface between the two cut lines.
    val submerged=Path() // Everything below the front edge of the water.

    fun release(){source=null;line=null;edge=null;texture=null;brightness=null}

    companion object{
    private val seen=PictureCache<Water>()

    /** Analyses the wallpaper before the first frame needs it. */
    fun read(bitmap:Bitmap){water(bitmap)}

    private fun pixels(bitmap:Bitmap,w:Int,h:Int):IntArray?{
        val small=runCatching{Bitmap.createScaledBitmap(bitmap,w,h,true)}.getOrNull()?:return null
        val cpu=if(small.config==Bitmap.Config.HARDWARE)small.copy(Bitmap.Config.ARGB_8888,false) else small
        return try{cpu?.let{IntArray(w*h).also{out->it.getPixels(out,0,w,0,0,w,h)}}}
        finally{if(cpu!==small)cpu?.recycle();if(small!==bitmap)small.recycle()}
    }

    // Analyse a small copy once per wallpaper, never per animation frame.
    private fun water(bitmap:Bitmap)=seen.get(bitmap){
        // Halving steps average fine waves; one bilinear jump would only sample them.
        val medium=if(bitmap.width>768&&bitmap.config!=Bitmap.Config.HARDWARE)
            runCatching{Bitmap.createScaledBitmap(bitmap,384,832,true)}.getOrNull()?:bitmap else bitmap
        val proxy=pixels(medium,96,416)
        val edge=proxy?.let{AquaticPolicy.frontEdge(it,96,416)}
        val brightness=proxy?.let{AquaticPolicy.rowBrightness(it,96,416)}
        val line=edge?.let{it.sorted()[it.size/2]}?:pixels(medium,64,96)?.let{AquaticPolicy.detect(it,64,96)}
        if(medium!==bitmap)medium.recycle()
        Water(line,edge,brightness)
    }
    }

    private fun prepare(bitmap:Bitmap){
        if(source===bitmap)return
        val water=water(bitmap)
        source=bitmap;line=water.line;edge=water.edge;brightness=water.brightness
        texture=BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
    }

    fun waterline(prefs:android.content.SharedPreferences,bitmap:Bitmap?,crop:RectF?,h:Float):Float{
        val manual=h*prefs.getInt(AquaticPolicy.LINE,40).coerceIn(15,80)/100f
        if(bitmap==null||crop==null||!prefs.getBoolean(AquaticPolicy.AUTO_LINE,true))return manual
        prepare(bitmap)
        return line?.let{(crop.top+crop.height()*it).coerceIn(h*.15f,h*.8f)}?:manual
    }

    fun band(prefs:android.content.SharedPreferences,h:Float)=h*prefs.getInt(AquaticPolicy.BAND,AquaticPolicy.BAND_DEFAULT).coerceIn(1,12)/100f

    // Build both cut lines: gentle waves behind, the real photographed edge in front.
    fun surface(prefs:android.content.SharedPreferences,crop:RectF?,w:Float,h:Float,water:Float,animating:Boolean){
        val phase=if(animating)AquaticPolicy.period(prefs.getInt(AquaticPolicy.SPEED,100)).let{(android.os.SystemClock.uptimeMillis()%it)/it.toFloat()}*6.283185f else 0f // [BARU]
        val tall=prefs.getInt(AquaticPolicy.WAVES,100).coerceIn(0,300)/100f // [BARU]
        val band=band(prefs,h)
        val real=if(prefs.getBoolean(AquaticPolicy.AUTO_LINE,true))edge else null
        fun front(x:Float):Float{
            if(real==null||crop==null)return water+sin(x/w*19f+phase)*h*.0014f*tall
            val at=((x-crop.left)/crop.width()*real.size-.5f).coerceIn(0f,real.size-1f)
            val i=at.toInt();val next=min(i+1,real.size-1)
            return (crop.top+crop.height()*(real[i]+(real[next]-real[i])*(at-i))).coerceIn(water-h*.04f,water+h*.04f)
        }
        entry.rewind();entry.moveTo(0f,0f);entry.lineTo(w,0f)
        submerged.rewind();submerged.moveTo(0f,h);submerged.lineTo(w,h)
        for(i in 96 downTo 0){
            val x=w*i/96f;val u=i/96f
            val swell=(sin(u*23f+phase)*.05f+sin(u*61f-phase*2f)*.02f+sin(u*131f+phase)*.01f)*tall
            entry.lineTo(x,front(x)-band*(1f+swell+(u-.5f)*SLOPE))
            submerged.lineTo(x,front(x)+h*.0012f)
        }
        entry.close();submerged.close()
        waves.rewind();waves.addRect(0f,0f,w,h,Path.Direction.CW)
        waves.op(entry,Path.Op.DIFFERENCE);waves.op(submerged,Path.Op.DIFFERENCE)
    }

    /**
     * Let the photographed waves wash over whatever is on the current layer: the darker faces of the
     * waves cover it first, more of them towards [bottom], and nothing is left below it. The heights
     * are for the middle of the screen; both follow the same slope as the entry line.
     */
    fun lap(canvas:Canvas,bitmap:Bitmap?,crop:RectF?,w:Float,top:Float,bottom:Float,band:Float,from:Float){
        if(bitmap==null||crop==null||bottom<=top)return
        prepare(bitmap)
        val shader=texture?:return
        val rows=brightness?:return
        val a=(((top-crop.top)/crop.height())*rows.size).toInt().coerceIn(0,rows.size-1)
        val b=(((bottom-crop.top)/crop.height())*rows.size).toInt().coerceIn(a,rows.size-1)
        val rise=band*SLOPE/w;val reach=(bottom-top)/(1f+rise*rise)
        // Whole pixels, so the layer edge leaves no hairline.
        val first=kotlin.math.floor(top-band*SLOPE);val last=kotlin.math.ceil(bottom+band*SLOPE)
        var level=0f;for(i in a..b)level+=rows[i]
        level/=b-a+1
        val layer=canvas.saveLayer(RectF(0f,first,w,last),washLayer)
        matrix.setScale(crop.width()/bitmap.width,crop.height()/bitmap.height)
        matrix.postTranslate(crop.left,crop.top)
        shader.setLocalMatrix(matrix)
        val gain=7f
        paint.xfermode=null;paint.alpha=255;paint.shader=shader
        paint.colorFilter=ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0f,0f,0f,0f,0f, 0f,0f,0f,0f,0f, 0f,0f,0f,0f,0f,
            -.30f*gain,-.59f*gain,-.11f*gain,0f,(level*gain+.45f)*255f)))
        canvas.drawRect(0f,first,w,last,paint)
        paint.colorFilter=null
        paint.xfermode=inside
        paint.shader=LinearGradient(w/2f,top,w/2f+rise*reach,top+reach,((from*255).toInt() shl 24),Color.BLACK,Shader.TileMode.CLAMP)
        canvas.drawRect(0f,first,w,last,paint)
        paint.xfermode=null
        paint.shader=LinearGradient(w/2f+rise*reach*.55f,top+reach*.55f,w/2f+rise*reach,top+reach,Color.TRANSPARENT,Color.BLACK,Shader.TileMode.CLAMP)
        canvas.drawRect(0f,first,w,last,paint)
        paint.shader=null
        canvas.restoreToCount(layer)
    }

    /** [BARU] A broken, fading mirror image of the clock on the water in front of it. */
    fun reflect(canvas:Canvas,prefs:android.content.SharedPreferences,ink:List<Path>,w:Float,h:Float,water:Float,animating:Boolean){
        val amount=prefs.getInt(AquaticPolicy.SHEEN,0).coerceIn(0,100)
        if(amount==0||ink.isEmpty()||ink.all{it.isEmpty})return
        val phase=if(animating)AquaticPolicy.period(prefs.getInt(AquaticPolicy.SPEED,100)).let{(android.os.SystemClock.uptimeMillis()%it)/it.toFloat()}*6.283185f else 0f
        val mirrored=Path()
        val reach=h*.17f
        matrix.setScale(1f,-.6f,0f,water)
        for(part in ink)mirrored.addPath(part,matrix)
        paint.reset();paint.isAntiAlias=true
        paint.shader=LinearGradient(0f,water,0f,water+reach,(amount*110/100 shl 24) or 0xeaf6ff,0x00eaf6ff,Shader.TileMode.CLAMP)
        canvas.save()
        canvas.clipPath(submerged);ink.forEach{canvas.clipOutPath(it)}
        // Thin rows without gaps, each a little to the side of the last, so that the edges ripple.
        val rows=44;val strip=reach/rows
        for(i in 0 until rows){
            val y=water-h*.04f+strip*i*1.25f
            canvas.save();canvas.clipRect(0f,y,w,y+strip*1.25f)
            canvas.translate((sin(i*.62f+phase)+.5f*sin(i*.23f-phase))*w*.004f*(1f+i*.05f),0f)
            canvas.drawPath(mirrored,paint);canvas.restore()
        }
        canvas.restore();paint.shader=null
    }

    // Colour and cut an ordinary clock face that was already drawn on the isolated layer.
    fun draw(canvas:Canvas,prefs:android.content.SharedPreferences,bitmap:Bitmap?,crop:RectF?,w:Float,h:Float,water:Float,animating:Boolean){
        surface(prefs,crop,w,h,water,animating)
        paint.xfermode=atop
        // Only the submerged part bends the wallpaper; the clock above the water stays solid.
        if(bitmap!=null&&crop!=null&&prefs.getBoolean(AquaticPolicy.REFRACTION,true)){
            prepare(bitmap)
            matrix.setScale(crop.width()/bitmap.width,crop.height()/bitmap.height)
            matrix.postTranslate(crop.left+w*.008f,crop.top)
            texture?.setLocalMatrix(matrix)
            paint.shader=texture;paint.alpha=110
            canvas.drawPath(submerged,paint)
            paint.alpha=255
        }
        paint.shader=LinearGradient(0f,water,0f,h,intArrayOf(0x9949bde9.toInt(),0xbb075a91.toInt()),null,Shader.TileMode.CLAMP)
        canvas.drawPath(submerged,paint)
        paint.shader=null
        paint.xfermode=cutout
        paint.color=Color.BLACK
        paint.alpha=prefs.getInt(AquaticPolicy.TRANSPARENCY,35).coerceIn(0,80)*255/100
        canvas.drawPath(submerged,paint)
        paint.alpha=255
        // The water surface hides everything between the two cut lines.
        canvas.drawPath(waves,paint)
        paint.xfermode=null
    }
}
