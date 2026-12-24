package com.lockstudio.depth

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt
import com.lockstudio.depth.MultiStyleDepthClockView.ClockStyle as S

// [BARU] Original numeral alphabets. All strokes are converted to closed ink
// before contour fitting, so the same depth matte clips real artwork, not a
// background card. No third-party artwork, font files or flattened bitmaps.
internal object ArtisticDigitPaths {
    enum class Recipe { BUBBLE, FOLD, INK, CIRCUIT, STENCIL, DRIFT }

    fun recipe(style:S):Recipe?=when(style){
        S.SAM_26->Recipe.BUBBLE
        S.SAM_27->Recipe.FOLD
        S.SAM_28->Recipe.INK
        S.SAM_29->Recipe.CIRCUIT
        S.SAM_30->Recipe.STENCIL
        S.SAM_31->Recipe.DRIFT
        else->null
    }

    fun decimalDigit(ch:Char):Int?=Character.digit(ch,10).takeIf{it in 0..9}

    private data class Key(val recipe:Recipe,val number:Int,val weight:Int)
    // [BARU] Bounded immutable-template cache shared by wallpaper and previews.
    // The caller always receives a new path before its screen-space transform.
    private val cache=object:LinkedHashMap<Key,Path>(96,.75f,true){
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,Path>?):Boolean=size>96
    }

    fun digit(style:S,ch:Char,x:Float,baseline:Float,advance:Float,textSize:Float,weight:Int):Path? {
        val recipe=recipe(style)?:return null
        val number=decimalDigit(ch)?:return null
        if(advance<=0f||textSize<=0f)return null
        val quantized=if(weight==0)0 else ((weight.coerceIn(100,900)/50f).roundToInt()*50).coerceIn(100,900)
        val key=Key(recipe,number,quantized)
        val result=synchronized(cache){Path(cache.getOrPut(key){outline(recipe,number,quantized)})}
        val bounds=RectF()
        result.computeBounds(bounds,true)
        if(bounds.isEmpty)return null
        val sy=textSize*.75f/bounds.height()
        val sx=min(sy,advance*.89f/bounds.width())
        val transform=Matrix()
        transform.setScale(sx,sy)
        transform.postTranslate(x+advance*.5f-bounds.centerX()*sx,baseline-bounds.bottom*sy)
        result.transform(transform)
        return result
    }

    private fun stroke(p:Path,width:Float,cap:Paint.Cap=Paint.Cap.ROUND,join:Paint.Join=Paint.Join.ROUND):Path {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            style=Paint.Style.STROKE
            strokeWidth=width
            strokeCap=cap
            strokeJoin=join
            strokeMiter=2f
        }
        return Path().also{paint.getFillPath(p,it)}
    }

    private fun outline(recipe:Recipe,n:Int,weight:Int):Path {
        val thickness=if(weight==0)1f else .72f+(weight-100)/800f*.56f
        val ink=when(recipe){
            Recipe.BUBBLE->stroke(curved(n),24f*thickness)
            Recipe.FOLD->stroke(angular(n),17f*thickness,Paint.Cap.SQUARE,Paint.Join.BEVEL)
            Recipe.INK->{
                // Thin transitions and hand-selected heavy downstrokes create a real brush contrast.
                val main=stroke(curved(n),9f*thickness)
                val heavy=stroke(brush(n),23f*thickness,Paint.Cap.ROUND,Paint.Join.ROUND)
                if(!main.op(heavy,Path.Op.UNION))main.addPath(heavy)
                main.apply{transform(Matrix().apply{setSkew(-.11f,0f)})}
            }
            Recipe.CIRCUIT->stroke(segmented(angular(n)),12f*thickness,Paint.Cap.BUTT,Paint.Join.BEVEL)
            Recipe.STENCIL->{
                val main=stroke(angular(n),23f*thickness,Paint.Cap.SQUARE,Paint.Join.BEVEL)
                // One diagonal negative-space seam across each digit. Preserve the original glyph if a cut fails.
                val seam=Path().apply{moveTo(-10f,79f);lineTo(115f,51f);lineTo(115f,62f);lineTo(-10f,90f);close()}
                val cut=Path(main)
                if(cut.op(seam,Path.Op.DIFFERENCE)&&!cut.isEmpty)cut else main
            }
            Recipe.DRIFT->{
                val main=stroke(curved(n),21f*thickness,Paint.Cap.ROUND,Paint.Join.ROUND)
                val tails=streetTail(n)
                if(!tails.isEmpty){
                    val flourish=stroke(tails,12f*thickness,Paint.Cap.ROUND,Paint.Join.ROUND)
                    if(!main.op(flourish,Path.Op.UNION))main.addPath(flourish)
                }
                main.apply{transform(Matrix().apply{setSkew(-.23f,0f)})}
            }
        }
        return ink
    }

    // Original smooth skeletons, in a 100 x 150 design cell. All ten are
    // individually drawn; each contour is independently reusable by the fit.
    private fun curved(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(50f,18f);cubicTo(25f,18f,18f,39f,18f,75f);cubicTo(18f,112f,25f,132f,50f,132f);cubicTo(77f,132f,82f,110f,82f,75f);cubicTo(82f,40f,75f,18f,50f,18f);close()}
            1->{moveTo(27f,39f);quadTo(45f,31f,56f,18f);lineTo(56f,132f);moveTo(31f,132f);lineTo(80f,132f)}
            2->{moveTo(20f,40f);cubicTo(25f,10f,78f,12f,80f,44f);cubicTo(82f,70f,49f,85f,22f,114f);quadTo(14f,124f,18f,132f);lineTo(84f,132f)}
            3->{moveTo(22f,29f);cubicTo(42f,10f,80f,16f,79f,45f);cubicTo(78f,63f,63f,72f,47f,73f);cubicTo(73f,73f,85f,91f,80f,111f);cubicTo(75f,138f,36f,141f,19f,122f)}
            4->{moveTo(65f,132f);lineTo(65f,18f);lineTo(18f,92f);quadTo(14f,101f,24f,101f);lineTo(84f,101f)}
            5->{moveTo(81f,18f);lineTo(28f,18f);lineTo(21f,69f);cubicTo(40f,54f,81f,62f,82f,99f);cubicTo(83f,135f,41f,144f,19f,121f)}
            6->{moveTo(78f,25f);cubicTo(47f,1f,19f,32f,18f,80f);cubicTo(16f,112f,28f,132f,51f,132f);cubicTo(73f,132f,83f,117f,81f,96f);cubicTo(79f,73f,64f,65f,48f,69f);quadTo(27f,72f,18f,94f)}
            7->{moveTo(18f,18f);lineTo(83f,18f);cubicTo(55f,60f,43f,93f,36f,132f)}
            8->{moveTo(50f,72f);cubicTo(27f,72f,20f,59f,20f,44f);cubicTo(20f,8f,80f,8f,80f,44f);cubicTo(80f,61f,72f,72f,50f,72f);close();moveTo(50f,72f);cubicTo(25f,72f,17f,85f,17f,102f);cubicTo(17f,143f,83f,143f,83f,102f);cubicTo(83f,85f,75f,72f,50f,72f);close()}
            9->{moveTo(22f,125f);cubicTo(50f,147f,82f,121f,82f,70f);cubicTo(84f,34f,72f,18f,49f,18f);cubicTo(26f,18f,16f,34f,18f,55f);cubicTo(20f,79f,37f,87f,54f,80f);quadTo(73f,74f,82f,55f)}
        }
    }

    private fun angular(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(32f,18f);lineTo(68f,18f);lineTo(84f,35f);lineTo(84f,115f);lineTo(68f,132f);lineTo(32f,132f);lineTo(16f,115f);lineTo(16f,35f);close()}
            1->{moveTo(24f,44f);lineTo(55f,18f);lineTo(55f,132f);moveTo(26f,132f);lineTo(82f,132f)}
            2->{moveTo(17f,39f);lineTo(34f,18f);lineTo(67f,18f);lineTo(83f,38f);lineTo(83f,59f);lineTo(17f,121f);lineTo(17f,132f);lineTo(84f,132f)}
            3->{moveTo(18f,18f);lineTo(68f,18f);lineTo(83f,34f);lineTo(83f,58f);lineTo(64f,74f);lineTo(83f,91f);lineTo(83f,115f);lineTo(67f,132f);lineTo(18f,132f);moveTo(42f,74f);lineTo(64f,74f)}
            4->{moveTo(68f,132f);lineTo(68f,18f);lineTo(16f,94f);lineTo(16f,101f);lineTo(84f,101f)}
            5->{moveTo(83f,18f);lineTo(18f,18f);lineTo(18f,72f);lineTo(68f,72f);lineTo(84f,87f);lineTo(84f,115f);lineTo(67f,132f);lineTo(18f,132f)}
            6->{moveTo(82f,18f);lineTo(42f,18f);lineTo(16f,43f);lineTo(16f,115f);lineTo(33f,132f);lineTo(67f,132f);lineTo(84f,115f);lineTo(84f,87f);lineTo(66f,70f);lineTo(16f,70f)}
            7->{moveTo(17f,18f);lineTo(83f,18f);lineTo(83f,26f);lineTo(36f,132f)}
            8->{moveTo(32f,18f);lineTo(68f,18f);lineTo(82f,34f);lineTo(82f,58f);lineTo(64f,74f);lineTo(36f,74f);lineTo(18f,58f);lineTo(18f,34f);close();moveTo(36f,74f);lineTo(64f,74f);lineTo(84f,92f);lineTo(84f,115f);lineTo(68f,132f);lineTo(32f,132f);lineTo(16f,115f);lineTo(16f,92f);close()}
            9->{moveTo(18f,132f);lineTo(58f,132f);lineTo(84f,107f);lineTo(84f,35f);lineTo(67f,18f);lineTo(33f,18f);lineTo(16f,35f);lineTo(16f,63f);lineTo(34f,80f);lineTo(84f,80f)}
        }
    }

    // Thick ink strokes track the fine skeleton exactly where possible; the
    // surrounding negative space remains open even at larger user weights.
    private fun brush(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(50f,18f);cubicTo(25f,18f,18f,39f,18f,75f);cubicTo(18f,112f,25f,132f,50f,132f)}
            1->{moveTo(56f,18f);lineTo(56f,132f)}
            2->{moveTo(80f,44f);cubicTo(82f,70f,49f,85f,22f,114f)}
            3->{moveTo(79f,45f);cubicTo(78f,63f,63f,72f,47f,73f);moveTo(47f,73f);cubicTo(73f,73f,85f,91f,80f,111f)}
            4->{moveTo(65f,18f);lineTo(65f,132f)}
            5->{moveTo(28f,18f);lineTo(21f,69f);moveTo(82f,99f);cubicTo(83f,135f,41f,144f,19f,121f)}
            6->{moveTo(78f,25f);cubicTo(47f,1f,19f,32f,18f,80f);cubicTo(16f,112f,28f,132f,51f,132f)}
            7->{moveTo(83f,18f);cubicTo(55f,60f,43f,93f,36f,132f)}
            8->{moveTo(50f,72f);cubicTo(27f,72f,20f,59f,20f,44f);moveTo(50f,72f);cubicTo(25f,72f,17f,85f,17f,102f);cubicTo(17f,143f,83f,143f,83f,102f)}
            9->{moveTo(82f,55f);lineTo(82f,70f);cubicTo(82f,121f,50f,147f,22f,125f)}
        }
    }

    private fun streetTail(n:Int):Path=Path().apply{
        // Connected swashes, not detached decorations that can confuse the time.
        when(n){
            0->{moveTo(50f,132f);quadTo(70f,139f,86f,120f)}
            1->{moveTo(57f,132f);quadTo(78f,143f,91f,125f)}
            2->{moveTo(52f,132f);quadTo(79f,144f,93f,124f)}
            3->{moveTo(20f,122f);quadTo(40f,145f,68f,129f)}
            4->{moveTo(65f,112f);quadTo(64f,133f,81f,142f)}
            5->{moveTo(19f,121f);quadTo(42f,145f,68f,129f)}
            6->{moveTo(51f,132f);quadTo(74f,141f,86f,117f)}
            7->{moveTo(40f,114f);quadTo(34f,139f,16f,139f)}
            8->{moveTo(50f,132f);quadTo(68f,143f,87f,124f)}
            9->{moveTo(22f,125f);quadTo(36f,143f,55f,129f)}
        }
    }

    private fun segmented(skeleton:Path):Path {
        val measure=PathMeasure(skeleton,false)
        val result=Path()
        do {
            val length=measure.length
            if(length>0f){
                val count=(length/43f).roundToInt().coerceIn(1,9)
                val step=length/count
                val gap=min(7f,step*.22f)
                for(i in 0 until count){
                    val start=i*step+if(count==1)0f else gap*.5f
                    val end=(i+1)*step-if(count==1)0f else gap*.5f
                    if(end>start)measure.getSegment(start,end,result,true)
                }
            }
        }while(measure.nextContour())
        return result
    }
}
