package com.lockstudio.depth

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import kotlin.math.roundToInt

// [BARU] Bounded overlap protection for all clock styles.
internal class DepthReadability{
    private val edge=96 // [BARU] More precise mask sampling.
    /** Shared by all renderers of a wallpaper. */
    private companion object{
        val refinements=PictureCache<Bitmap>()
        val cleaned=PictureCache<Bitmap?>()
    }
    private class Proxy(val bitmap:Bitmap,val alpha:IntArray,val coverage:Float)
    private var first:Proxy?=null
    private var second:Proxy?=null
    // [BARU] A renderer owns derived masks only for its visible lifetime.
    // Clear references rather than recycling bitmaps that may be in a hardware
    // display list submitted by the immediately preceding frame.
    fun release(){
        first=null;second=null
        refinedFocus=null;refinedOriginal=null;refined=null
        cleanSource=null;cleanResult=null
        cachedBitmap=null;cachedCrop.setEmpty();cachedBox.setEmpty();cachedRequested=-1
        fitBitmap=null;fitKey="";fitCrop.setEmpty();fitOriginal.setEmpty();fitResult.setEmpty();hasFit=false
        magazineBitmap=null;magazineProfiles.clear()
        guardBitmap=null;guardKey="";guardResult=false
    }
    private fun proxy(b:Bitmap):Proxy?{
        first?.takeIf{it.bitmap===b}?.let{return it}
        second?.takeIf{it.bitmap===b}?.let{return it}
        return runCatching{
            val small=Bitmap.createScaledBitmap(b,edge,edge,true)
            val pixels=IntArray(edge*edge)
            try{small.getPixels(pixels,0,edge,0,0,edge,edge)}
            finally{if(small!==b)small.recycle()}
            for(i in pixels.indices)pixels[i]=Color.alpha(pixels[i])
            Proxy(b,pixels,pixels.count{it>100}.toFloat()/pixels.size).also{second=first;first=it}
        }.getOrNull()
    }
    fun usableSubject(b:Bitmap):Boolean=proxy(b)?.coverage?.let{it in 0.008f..0.92f}?:false
    // [BARU] Cache refined alpha matte per saved artwork. Semantic focus
    // identifies the person; original ML edges recover accessories close by.
    private var refinedFocus:Bitmap?=null
    private var refinedOriginal:Bitmap?=null
    private var refined:Bitmap?=null
    fun refineSubject(focus:Bitmap?,original:Bitmap):Bitmap{
        if(focus==null||focus.isRecycled||focus.width!=original.width||focus.height!=original.height)return original
        if(refinedFocus===focus&&refinedOriginal===original)return refined?:focus
        refinedFocus=focus;refinedOriginal=original
        return refinements.get(focus,original){mergeSubject(focus,original)}.also{refined=it}
    }
    private fun mergeSubject(focus:Bitmap,original:Bitmap):Bitmap{
        return runCatching{
            val sw=128
            val sh=(128f*focus.height/focus.width).roundToInt().coerceIn(32,320)
            val small=Bitmap.createScaledBitmap(focus,sw,sh,true)
            val px=IntArray(sw*sh)
            try{small.getPixels(px,0,sw,0,0,sw,sh)}finally{if(small!==focus)small.recycle()}
            // [BARU] Compare original instance and semantic masks. A strongly
            // agreeing instance mask may recover whole caps/hair missed by
            // the semantic model, not merely a few pixels around its edge.
            val instance=Bitmap.createScaledBitmap(original,sw,sh,true)
            val ip=IntArray(px.size)
            try{instance.getPixels(ip,0,sw,0,0,sw,sh)}finally{if(instance!==original)instance.recycle()}
            var semanticCount=0;var originalCount=0;var common=0
            for(i in px.indices){
                val a=Color.alpha(px[i])>=128;val b=Color.alpha(ip[i])>=128
                if(a)semanticCount++
                if(b)originalCount++
                if(a&&b)common++
            }
            val reliableUnion=semanticCount>0&&originalCount>0&&
                common.toFloat()/semanticCount>=.65f&&common.toFloat()/originalCount>=.60f&&
                originalCount<=semanticCount*1.60f&&originalCount<px.size*.85f
            val reach=IntArray(px.size)
            // Limit edge recovery to a small neighborhood of semantic focus.
            val radius=4
            for(y in 0 until sh)for(x in 0 until sw){
                var strongest=0
                for(dy in -radius..radius)for(dx in -radius..radius){
                    if(dx*dx+dy*dy>radius*radius)continue
                    val xx=x+dx;val yy=y+dy
                    if(xx !in 0 until sw||yy !in 0 until sh)continue
                    val a=Color.alpha(px[yy*sw+xx])
                    if(a>strongest)strongest=a
                }
                reach[y*sw+x]=(strongest shl 24) or 0xffffff
            }
            val mask=Bitmap.createBitmap(reach,sw,sh,Bitmap.Config.ARGB_8888)
            val result=Bitmap.createBitmap(focus.width,focus.height,Bitmap.Config.ARGB_8888)
            val c=android.graphics.Canvas(result)
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            val rect=RectF(0f,0f,result.width.toFloat(),result.height.toFloat())
            c.drawBitmap(original,null,rect,paint)
            if(!reliableUnion){
                paint.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                c.drawBitmap(mask,null,rect,paint)
                paint.xfermode=null
            }
            c.drawBitmap(focus,null,rect,paint) // [BARU] Recover agreed instance details.
            mask.recycle()
            result.prepareToDraw()
            result
        }.getOrDefault(focus)
    }

    // [BARU] Auto masks can contain isolated specks or enclosed pinholes.
    // Clean only the automatic mask; preserve the full-resolution source and
    // explicit manual contours. Cache by bitmap identity, not by clock frame.
    private var cleanSource:Bitmap?=null
    private var cleanResult:Bitmap?=null
    fun cleanAutoMask(source:Bitmap):Bitmap?{
        if(source===cleanSource)return cleanResult
        cleanSource=source
        return cleaned.get(source){clean(source)}.also{cleanResult=it}
    }
    private fun clean(source:Bitmap):Bitmap?{
        if(!usableSubject(source)||source.isRecycled)return null
        return runCatching{
            val scale=minOf(1f,384f/maxOf(source.width,source.height))
            val w=maxOf(1,(source.width*scale).roundToInt())
            val h=maxOf(1,(source.height*scale).roundToInt())
            val small=Bitmap.createScaledBitmap(source,w,h,true)
            val px=IntArray(w*h)
            try{small.getPixels(px,0,w,0,0,w,h)}finally{if(small!==source)small.recycle()}
            val foreground=BooleanArray(px.size){Color.alpha(px[it])>=96}
            val visited=BooleanArray(px.size)
            val queue=IntArray(px.size)
            val gate=IntArray(px.size){Color.WHITE}
            val repair=IntArray(px.size)
            var removed=false;var repaired=false
            // Small relative thresholds keep separate people and scene objects.
            val speckLimit=maxOf(4,(px.size*.00035f).roundToInt())
            val holeLimit=maxOf(4,(px.size*.00022f).roundToInt())
            fun component(start:Int,target:Boolean):Pair<Int,Boolean>{
                var read=0;var tail=0;var border=false
                queue[tail++]=start;visited[start]=true
                fun add(i:Int){if(!visited[i]&&foreground[i]==target){visited[i]=true;queue[tail++]=i}}
                while(read<tail){
                    val i=queue[read++];val x=i%w;val y=i/w
                    if(x==0||x==w-1||y==0||y==h-1)border=true
                    if(x>0)add(i-1);if(x+1<w)add(i+1)
                    if(y>0)add(i-w);if(y+1<h)add(i+w)
                }
                return tail to border
            }
            for(i in px.indices){
                if(visited[i])continue
                val target=foreground[i]
                val (count,border)=component(i,target)
                if(target&&count<=speckLimit){
                    removed=true
                    for(j in 0 until count){
                        val at=queue[j];val x=at%w;val y=at/w
                        for(dy in -1..1)for(dx in -1..1){
                            val xx=x+dx;val yy=y+dy
                            if(xx in 0 until w&&yy in 0 until h){
                                val k=yy*w+xx
                                if(!foreground[k]||k==at)gate[k]=0
                            }
                        }
                    }
                }else if(!target&&!border&&count<=holeLimit){
                    repaired=true
                    for(j in 0 until count)repair[queue[j]]=Color.WHITE
                }
            }
            if(!removed&&!repaired)return@runCatching source
            val out=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
            val cv=android.graphics.Canvas(out)
            val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            val rect=RectF(0f,0f,out.width.toFloat(),out.height.toFloat())
            cv.drawBitmap(source,null,rect,paint)
            if(removed){
                val mask=Bitmap.createBitmap(gate,w,h,Bitmap.Config.ARGB_8888)
                paint.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                cv.drawBitmap(mask,null,rect,paint);paint.xfermode=null;mask.recycle()
            }
            if(repaired){
                val patch=Bitmap.createBitmap(repair,w,h,Bitmap.Config.ARGB_8888)
                cv.drawBitmap(patch,null,rect,paint);patch.recycle()
            }
            out.prepareToDraw()
            if(usableSubject(out))out else null
        }.getOrNull()
    }

    private var cachedBitmap:Bitmap?=null
    private val cachedCrop=RectF()
    private val cachedBox=RectF()
    private var cachedRequested=-1
    private var cachedAlpha=255
    private inline fun measure(box:RectF,requested:Int,alphaAt:(Float,Float)->Int):Int{
        if(requested<=0||box.width()<1f||box.height()<1f)return requested
        var total=0f;var worst=0f;var bottom=0f
        // Sample separate numeric columns and lower digit stems.
        for(col in 0 until 5){
            var sum=0f
            for(x in 0 until 6)for(y in 0 until 16){
                val sx=box.left+box.width()*(col+(x+0.5f)/6f)/5f
                val sy=box.top+box.height()*(y+0.5f)/16f
                val a=alphaAt(sx,sy)/255f
                sum+=a;if(y>=8)bottom+=a
            }
            total+=sum;worst=maxOf(worst,sum/96f)
        }
        val cap=when{
            worst>=0.70f||total/480f>=0.50f||bottom/240f>=0.75f->82
            worst>=0.43f||total/480f>=0.30f||bottom/240f>=0.52f->128
            worst>=0.28f||total/480f>=0.18f||bottom/240f>=0.36f->185
            else->255
        }
        return minOf(requested,cap)
    }
    fun safeAlpha(b:Bitmap,crop:RectF,box:RectF,requested:Int):Int{
        if(crop.isEmpty||box.isEmpty)return requested
        if(cachedBitmap===b&&cachedCrop==crop&&cachedBox==box&&cachedRequested==requested)return cachedAlpha
        val p=proxy(b)
        val result=if(p==null)minOf(requested,128) else measure(box,requested){x,y->
            val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
            if(u<0f||u>1f||v<0f||v>1f)0 else
                p.alpha[(v*(edge-1)).roundToInt()*edge+(u*(edge-1)).roundToInt()]
        }
        cachedBitmap=b;cachedCrop.set(crop);cachedBox.set(box);cachedRequested=requested;cachedAlpha=result
        return result
    }
    // [BARU] Layout cache is independent of the retired automatic opacity cap.
    private var fitBitmap:Bitmap?=null
    private var fitKey=""
    private val fitCrop=RectF()
    private val fitOriginal=RectF()
    private val fitResult=RectF()
    private var fitScreenW=0f
    private var fitScreenH=0f
    private var hasFit=false

    private fun cachedFit(b:Bitmap?,key:String,crop:RectF,original:RectF,w:Float,h:Float):Boolean=
        hasFit&&fitBitmap===b&&fitKey==key&&fitCrop==crop&&fitOriginal==original&&fitScreenW==w&&fitScreenH==h

    private fun saveFit(b:Bitmap?,key:String,crop:RectF,original:RectF,w:Float,h:Float,result:RectF):RectF{
        fitBitmap=b;fitKey=key;fitCrop.set(crop);fitOriginal.set(original)
        fitScreenW=w;fitScreenH=h;fitResult.set(result);hasFit=true
        return fitResult
    }

    // The date band is mostly empty ink; sample below it. Check each digit
    // column separately, leaving a modest overlap at the bottom where possible.
    private inline fun score(box:RectF,alphaAt:(Float,Float)->Int):Float{
        var average=0f;var worst=0f;var topCoverage=0f
        for(col in 0 until 4){
            var coverage=0f
            for(x in 0 until 6)for(y in 0 until 12){
                val sx=box.left+box.width()*(col+(x+0.5f)/6f)/4f
                val sy=box.top+box.height()*(0.15f+0.83f*(y+0.5f)/12f)
                val a=alphaAt(sx,sy)/255f
                coverage+=a
                if(y<6)topCoverage+=a
            }
            val fraction=coverage/72f
            average+=fraction/4f;worst=maxOf(worst,fraction)
        }
        return maxOf(average/0.25f,worst/0.42f,(topCoverage/144f)/0.20f)
    }

    private inline fun fit(original:RectF,h:Float,alphaAt:(Float,Float)->Int):RectF{
        if(original.isEmpty||h<=0f)return RectF(original)
        val initial=score(original,alphaAt)
        if(initial<=1f)return RectF(original)
        val topLimit=h*0.095f
        val minHeight=minOf(original.height(),h*0.09f)
        val candidate=RectF()
        val best=RectF(original)
        var bestRank=initial
        // Prefer keeping the full width and as much user-selected height
        // as possible; move up before shortening. No stored setting changes.
        for(step in 0..16){
            val height=maxOf(minHeight,original.height()*(1f-step*0.055f))
            val maxTop=maxOf(topLimit,original.bottom-height)
            var accepted:RectF?=null
            var acceptedMove=Float.MAX_VALUE
            for(move in 0..8){
                val y=original.top+(topLimit-original.top)*move/8f
                val top=y.coerceIn(topLimit,maxTop)
                candidate.set(original.left,top,original.right,top+height)
                val value=score(candidate,alphaAt)
                val distance=kotlin.math.abs(top-original.top)
                if(value<=1f&&distance<acceptedMove){
                    accepted=RectF(candidate);acceptedMove=distance
                }
                val rank=value+step*0.015f
                if(rank<bestRank){bestRank=rank;best.set(candidate)}
            }
            if(accepted!=null)return accepted
            if(height<=minHeight)break
        }
        // If a foreground fills the available screen, use the best available
        // geometry instead of pretending the subject is transparent.
        return best
    }

    fun fitClock(b:Bitmap,crop:RectF,original:RectF,w:Float,h:Float):RectF{
        if(crop.isEmpty||original.isEmpty)return original
        if(cachedFit(b,"",crop,original,w,h))return fitResult
        val p=proxy(b)?:return original
        val result=fit(original,h){x,y->
            val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
            if(u<0f||u>1f||v<0f||v>1f)0 else
                p.alpha[(v*(edge-1)).roundToInt()*edge+(u*(edge-1)).roundToInt()]
        }
        return saveFit(b,"",crop,original,w,h,result)
    }

    fun fitManual(path:Path,key:String,crop:RectF,original:RectF,w:Float,h:Float):RectF{
        if(crop.isEmpty||original.isEmpty)return original
        if(cachedFit(null,key,crop,original,w,h))return fitResult
        manualClip.set(0,0,w.roundToInt(),h.roundToInt())
        manualRegion.setPath(path,manualClip)
        val result=fit(original,h){x,y->if(manualRegion.contains(x.roundToInt(),y.roundToInt()))255 else 0}
        return saveFit(null,key,crop,original,w,h,result)
    }

    // [BARU] Magazine gets its own cached 2D matte, independent of Adaptive Tall.
    private var magazineBitmap:Bitmap?=null
    private val magazineProfiles=HashMap<String,MagazineContourLayout?>() // [BARU] One per clock area that was tried.
    fun magazineProfile(b:Bitmap?,path:Path?,key:String,crop:RectF,w:Float,h:Float,top:Float,limit:Float):MagazineContourLayout?{
        if(crop.isEmpty||(path==null&&b==null))return null
        val cacheKey="${if(path!=null)"manual" else "bitmap"}:$key:$crop:$w:$h:$top:$limit"
        if(magazineBitmap!==b||magazineProfiles.size>=4){magazineProfiles.clear();magazineBitmap=b}
        if(magazineProfiles.containsKey(cacheKey))return magazineProfiles[cacheKey]
        var magazineResult:MagazineContourLayout?=null
        magazineProfiles[cacheKey]=null
        if(path!=null){
            manualClip.set(0,0,w.roundToInt(),h.roundToInt())
            manualRegion.setPath(path,manualClip)
            magazineResult=MagazineContourLayout.sample(w,h,top,limit,!manualRegion.isEmpty){x,y->
                if(manualRegion.contains(x.roundToInt(),y.roundToInt()))255 else 0
            }
        }else if(b!=null){
            // [BARU] The digits lean on this outline, so it needs a finer matte than the readability checks.
            val size=256
            val alpha=runCatching{
                val small=Bitmap.createScaledBitmap(b,size,size,true)
                val pixels=IntArray(size*size)
                try{small.getPixels(pixels,0,size,0,0,size,size)}
                finally{if(small!==b)small.recycle()}
                IntArray(pixels.size){Color.alpha(pixels[it])}
            }.getOrNull()?:return null
            magazineResult=MagazineContourLayout.sample(w,h,top,limit,alpha.count{it>=128}>=size){x,y->
                val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
                if(u !in 0f..1f||v !in 0f..1f)0 else
                    alpha[(v*size).toInt().coerceAtMost(size-1)*size+(u*size).toInt().coerceAtMost(size-1)]
            }
        }
        magazineProfiles[cacheKey]=magazineResult
        return magazineResult
    }

    // [BARU] Detect sustained foreground boundaries across the actual clock width.
    // Extend as well as shorten; preserve the original opaque foreground.
    private inline fun autoTall(original:RectF,w:Float,h:Float,limit:Float,alphaAt:(Float,Float)->Int):RectF{
        if(original.isEmpty||h<=0f||limit<=original.top)return RectF(original)
        val tops=ArrayList<Float>(24)
        val step=h/128f
        for(col in 0 until 24){
            val x=original.left+original.width()*(col+0.5f)/24f
            var y=original.top
            var run=0
            var hit=limit
            while(y<limit){
                if(alphaAt(x,y)>=160){
                    run++
                    if(run>=3){hit=y-2*step;break}
                }else run=0
                y+=step
            }
            // Clear columns count as available space, not missing data.
            tops.add(hit)
        }
        tops.sort()
        // [BARU] Earlier sustained boundaries protect high heads/objects.
        val boundary=tops[6]
        // [BARU] A narrow subject (e.g. a person at one side) can cover less
        // than a quarter of the run. Use its sustained edge if present.
        val edge=if(boundary>=limit-step)tops.firstOrNull{it<limit-step}?:return RectF(original) else boundary
        val available=limit-original.top
        val minHeight=minOf(h*.12f,available)
        val desired=MagazineTypography.overlapBottom(edge,original.top,limit,h)-original.top
        // [BARU] Do not shrink/move horizontally just to avoid the exact silhouette
        // requested by Tall or Magazine. Native glyph fit preserves the outlines.
        return RectF(original.left,original.top,original.right,original.top+desired.coerceIn(minHeight,available))
    }

    // [BARU] Keep exact manual height in Standard; only choose
    // a slightly higher legal placement when the user allows auto fit.
    fun placeClock(b:Bitmap,crop:RectF,original:RectF,w:Float,h:Float):RectF{
        if(crop.isEmpty||original.isEmpty)return original
        val key="place"
        if(cachedFit(b,key,crop,original,w,h))return fitResult
        val p=proxy(b)?:return original
        fun alphaAt(x:Float,y:Float):Int{
            val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
            if(u<0f||u>1f||v<0f||v>1f)return 0
            return p.alpha[(v*(edge-1)).roundToInt()*edge+(u*(edge-1)).roundToInt()]
        }
        val best=RectF(original)
        var rank=score(original,::alphaAt)
        for(i in 1..8){
            val top=maxOf(h*.095f,original.top-h*.0075f*i)
            val candidate=RectF(original.left,top,original.right,top+original.height())
            val value=score(candidate,::alphaAt)+i*.04f
            if(value<rank){rank=value;best.set(candidate)}
        }
        return saveFit(b,key,crop,original,w,h,best)
    }

    fun extendClock(b:Bitmap,crop:RectF,original:RectF,w:Float,h:Float,limit:Float,stretch:Float):RectF{
        if(crop.isEmpty||original.isEmpty)return original
        val key="auto:$limit:$stretch"
        if(cachedFit(b,key,crop,original,w,h))return fitResult
        val p=proxy(b)?:return original
        val result=autoTall(original,w,h,limit){x,y->
            val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
            if(u<0f||u>1f||v<0f||v>1f)0 else
                p.alpha[(v*(edge-1)).roundToInt()*edge+(u*(edge-1)).roundToInt()]
        }
        return saveFit(b,key,crop,original,w,h,result)
    }

    fun extendManual(path:Path,key:String,crop:RectF,original:RectF,w:Float,h:Float,limit:Float,stretch:Float):RectF{
        if(crop.isEmpty||original.isEmpty)return original
        val cache="auto:$limit:$stretch:$key"
        if(cachedFit(null,cache,crop,original,w,h))return fitResult
        manualClip.set(0,0,w.roundToInt(),h.roundToInt())
        manualRegion.setPath(path,manualClip)
        val result=autoTall(original,w,h,limit){x,y->if(manualRegion.contains(x.roundToInt(),y.roundToInt()))255 else 0}
        return saveFit(null,cache,crop,original,w,h,result)
    }

    // [BARU] Evaluate actual numeric ink rather than wallpaper rectangles.
    // Per-column and whole-glyph checks prevent a single hidden digit.
    private val inkRegion=Region()
    private val inkClip=Region()
    private inline fun inkVisible(ink:List<Path>,box:RectF,alphaAt:(Float,Float)->Int):Boolean{
        if(box.isEmpty)return false
        if(ink.isEmpty())return score(box,alphaAt)<=0.40f // [BARU] Conservative for non-numeric faces.
        var overlap=0;var samples=0
        val bounds=RectF()
        for(path in ink){
            path.computeBounds(bounds,true)
            if(bounds.width()<1f||bounds.height()<1f)continue
            inkClip.set(kotlin.math.floor(bounds.left).toInt()-1,kotlin.math.floor(bounds.top).toInt()-1,
                kotlin.math.ceil(bounds.right).toInt()+1,kotlin.math.ceil(bounds.bottom).toInt()+1)
            inkRegion.setPath(path,inkClip)
            val cols=if(bounds.width()>bounds.height()*1.3f)4 else 1
            for(col in 0 until cols){
                var count=0;var hidden=0;var upperCount=0;var upperHidden=0
                val rowInk=IntArray(32);val rowHidden=IntArray(32)
                for(x in 0 until 22)for(y in 0 until 32){
                    val sx=bounds.left+bounds.width()*(col+(x+.5f)/22f)/cols
                    val sy=bounds.top+bounds.height()*(y+.5f)/32f
                    if(!inkRegion.contains(sx.toInt(),sy.toInt()))continue
                    val covered=alphaAt(sx,sy)>105
                    count++;rowInk[y]++
                    if(covered){hidden++;rowHidden[y]++}
                    if(y<22){upperCount++;if(covered)upperHidden++}
                }
                // [BARU] A true foreground may hide a small lower edge, but
                // must not cross through the upper/middle strokes or erase a
                // complete horizontal band of a digit.
                if(count>=8&&hidden.toFloat()/count>.24f)return false
                if(upperCount>=8&&upperHidden.toFloat()/upperCount>.035f)return false
                for(y in 0 until 26)if(rowInk[y]>=3&&rowHidden[y]*4>=rowInk[y]*3)return false
                samples+=count;overlap+=hidden
            }
        }
        return samples>0&&overlap.toFloat()/samples<=.17f // [BARU] No heavily obscured numeric run.
    }

    private var guardBitmap:Bitmap?=null
    private var guardKey=""
    private var guardResult=false
    fun canOcclude(b:Bitmap,crop:RectF,ink:List<Path>,box:RectF):Boolean{
        val p=proxy(b)?:return false
        val key=guardSignature(crop,ink,box)
        if(guardBitmap===b&&guardKey==key)return guardResult
        val ok=inkVisible(ink,box){x,y->
            val u=(x-crop.left)/crop.width();val v=(y-crop.top)/crop.height()
            if(u<0f||u>1f||v<0f||v>1f)0 else p.alpha[(v*(edge-1)).roundToInt()*edge+(u*(edge-1)).roundToInt()]
        }
        guardBitmap=b;guardKey=key;guardResult=ok
        return ok
    }
    private fun guardSignature(crop:RectF,ink:List<Path>,box:RectF):String{
        // Include the path shape, not merely its bounding rectangle.
        var hash=1
        for(p in ink){
            val pts=p.approximate(1f)
            for(v in pts)hash=31*hash+(v*16f).roundToInt()
        }
        return "$crop:$box:$hash"
    }
    fun canOccludeManual(mask:Path,ink:List<Path>,box:RectF,w:Float,h:Float):Boolean{
        manualClip.set(0,0,w.roundToInt(),h.roundToInt())
        manualRegion.setPath(mask,manualClip)
        return inkVisible(ink,box){x,y->if(manualRegion.contains(x.toInt(),y.toInt()))255 else 0}
    }

    private val manualRegion=Region()
    private val manualClip=Region()
    fun manualAlpha(path:Path,box:RectF,requested:Int,w:Float,h:Float):Int{
        if(w<=0f||h<=0f)return requested
        manualClip.set(0,0,w.roundToInt(),h.roundToInt())
        manualRegion.setPath(path,manualClip)
        return measure(box,requested){x,y->if(manualRegion.contains(x.roundToInt(),y.roundToInt()))255 else 0}
    }
}
