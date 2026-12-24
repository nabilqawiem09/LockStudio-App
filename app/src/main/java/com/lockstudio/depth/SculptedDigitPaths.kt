package com.lockstudio.depth

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min
import com.lockstudio.depth.MultiStyleDepthClockView.ClockStyle as S

// [BARU] Independently designed tall numerical sculptures, not imported glyphs.
// A spine is stretched to its fitted cell FIRST, then stroked at a fixed
// screen-space thickness. This is the inverse of scaling a finished font
// path, which makes horizontal and vertical stroke weights disagree.
internal object SculptedDigitPaths {
    enum class Recipe { FLOW, SLIM, SCULPTED }
    data class Slot(val height:Float,val top:Float)

    fun recipe(style:S):Recipe?=when(style){
        S.SAM_32->Recipe.FLOW
        S.SAM_33->Recipe.SLIM
        S.SAM_34->Recipe.SCULPTED
        else->null
    }

    // Relative top and height in a single starting band. Magazine may replace
    // these lengths with real per-column contours; without a mask the artwork
    // remains intentionally composed instead of pretending to detect a subject.
    fun slot(style:S,index:Int):Slot{
        val i=((index%4)+4)%4
        return when(recipe(style)){
            Recipe.FLOW->when(i){0->Slot(.88f,.02f);1->Slot(1f,0f);2->Slot(.77f,.13f);else->Slot(.94f,.04f)}
            Recipe.SCULPTED->when(i){0->Slot(.73f,.12f);1->Slot(.91f,0f);2->Slot(1f,0f);else->Slot(.81f,.19f)}
            else->Slot(1f,0f)
        }
    }

    fun strokeWidth(style:S,minWidth:Float,minHeight:Float,weight:Int):Float {
        val ratio=when(recipe(style)){Recipe.FLOW->.19f;Recipe.SLIM->.135f;Recipe.SCULPTED->.225f;else->.19f}
        val multiplier=if(weight==0)1f else .70f+(weight.coerceIn(100,900)-100)/800f*.58f
        return min(min(minWidth*ratio*multiplier,minWidth*.34f),minHeight*.18f).coerceAtLeast(.35f)
    }

    fun initial(style:S,ch:Char,index:Int,x:Float,baseline:Float,advance:Float,textSize:Float,weight:Int):Path?{
        if(advance<=0f||textSize<=0f)return null
        val recipe=recipe(style)?:return null
        val s=slot(style,index)
        // Tall native aspect before the common safe-frame fit. The exact
        // screen height is allocated by Standard/Tall/Magazine, not fixed pixels.
        val full=textSize*(when(recipe){Recipe.FLOW->1.82f;Recipe.SLIM->2.12f;Recipe.SCULPTED->1.94f})
        val width=advance*(when(recipe){Recipe.FLOW->.80f;Recipe.SLIM->.71f;Recipe.SCULPTED->.83f})
        val left=x+(advance-width)*.5f
        val top=baseline-full+full*s.top
        val box=RectF(left,top,left+width,top+full*s.height)
        return outline(style,ch,box,strokeWidth(style,width,box.height(),weight))
    }

    fun colon(box:RectF,stroke:Float):Path?{
        if(box.width()<=0f||box.height()<=0f)return null
        val width=min(stroke,box.width()).coerceAtLeast(.35f)
        val height=min(box.height()*.29f,maxOf(width,box.height()*.20f))
        val radius=min(width,height)*.5f
        return Path().apply{
            addRoundRect(RectF(box.centerX()-width*.5f,box.top,box.centerX()+width*.5f,box.top+height),radius,radius,Path.Direction.CW)
            addRoundRect(RectF(box.centerX()-width*.5f,box.bottom-height,box.centerX()+width*.5f,box.bottom),radius,radius,Path.Direction.CW)
        }
    }

    fun outline(style:S,ch:Char,box:RectF,stroke:Float,rotation:Float=0f):Path?{
        val recipe=recipe(style)?:return null
        val digit=ArtisticDigitPaths.decimalDigit(ch)?:return null
        if(box.width()<=1f||box.height()<=1f)return null
        val sw=min(stroke,min(box.width(),box.height())*.36f).coerceAtLeast(.35f)
        val spine=when(recipe){Recipe.FLOW->flow(digit);Recipe.SLIM->slim(digit);Recipe.SCULPTED->sculpted(digit)}
        val bounds=RectF()
        spine.computeBounds(bounds,true)
        // A vertical 1 may have effectively zero native width; center it
        // rather than dividing by zero or inventing a wide artificial foot.
        val left=box.left+sw*.5f
        val right=box.right-sw*.5f
        val top=box.top+sw*.5f
        val bottom=box.bottom-sw*.5f
        val targetWidth=(right-left).coerceAtLeast(.1f)
        val targetHeight=(bottom-top).coerceAtLeast(.1f)
        val sx=if(bounds.width()>0.001f)targetWidth/bounds.width() else 1f
        val sy=targetHeight/bounds.height().coerceAtLeast(.1f)
        val transform=Matrix()
        transform.setScale(sx,sy)
        transform.postTranslate(box.centerX()-bounds.centerX()*sx,box.centerY()-bounds.centerY()*sy)
        spine.transform(transform)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            this.style=Paint.Style.STROKE
            strokeWidth=sw
            strokeCap=Paint.Cap.ROUND
            strokeJoin=Paint.Join.ROUND
        }
        val ink=Path()
        if(!paint.getFillPath(spine,ink)||ink.isEmpty)return null
        // Manual curvature is a whole-glyph rotation; shrink uniformly only
        // when rotation would exceed the reserved cell. Never clip its joins.
        if(kotlin.math.abs(rotation)>.001f){
            transform.setRotate(rotation,box.centerX(),box.centerY());ink.transform(transform)
            ink.computeBounds(bounds,true)
            val fit=min(1f,min(box.width()/bounds.width().coerceAtLeast(1f),box.height()/bounds.height().coerceAtLeast(1f)))
            if(fit<1f){transform.setScale(fit,fit,bounds.centerX(),bounds.centerY());ink.transform(transform)}
            ink.computeBounds(bounds,true)
            ink.offset(box.centerX()-bounds.centerX(),box.centerY()-bounds.centerY())
        }
        return ink
    }

    // Flow: softly irregular arches, open sweeping terminals, long spines.
    // Each independent drawing is designed in a 100 x 160 cell.
    private fun flow(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(50f,12f);cubicTo(22f,12f,19f,37f,19f,59f);lineTo(19f,111f);cubicTo(19f,141f,30f,150f,51f,150f);cubicTo(75f,150f,81f,128f,81f,104f);lineTo(81f,54f);cubicTo(81f,24f,70f,12f,50f,12f);close()}
            1->{moveTo(24f,42f);cubicTo(51f,39f,63f,23f,64f,12f);lineTo(64f,150f)}
            2->{moveTo(22f,45f);cubicTo(21f,3f,82f,1f,81f,45f);cubicTo(79f,78f,34f,99f,23f,126f);quadTo(17f,139f,21f,150f);lineTo(84f,150f)}
            3->{moveTo(20f,24f);cubicTo(40f,4f,81f,10f,81f,44f);quadTo(80f,70f,43f,76f);cubicTo(82f,76f,89f,100f,79f,129f);quadTo(64f,159f,22f,142f)}
            4->{moveTo(66f,12f);cubicTo(62f,39f,33f,63f,19f,94f);quadTo(15f,103f,25f,105f);lineTo(85f,105f);moveTo(66f,68f);lineTo(66f,150f)}
            5->{moveTo(80f,12f);lineTo(25f,12f);lineTo(20f,69f);cubicTo(51f,53f,84f,71f,84f,110f);cubicTo(84f,149f,41f,164f,21f,141f)}
            6->{moveTo(78f,27f);cubicTo(46f,1f,18f,31f,18f,82f);lineTo(18f,107f);cubicTo(18f,158f,83f,164f,83f,109f);cubicTo(83f,65f,31f,60f,18f,90f)}
            7->{moveTo(19f,12f);lineTo(84f,12f);quadTo(86f,20f,76f,35f);cubicTo(52f,72f,39f,109f,39f,150f)}
            8->{moveTo(50f,79f);cubicTo(28f,77f,19f,62f,19f,44f);cubicTo(19f,1f,81f,1f,81f,44f);cubicTo(81f,62f,71f,77f,50f,79f);close();moveTo(50f,79f);cubicTo(25f,81f,17f,95f,17f,115f);cubicTo(17f,163f,83f,163f,83f,115f);cubicTo(83f,95f,74f,81f,50f,79f);close()}
            9->{moveTo(22f,139f);cubicTo(55f,164f,82f,132f,82f,87f);lineTo(82f,55f);cubicTo(82f,5f,17f,0f,17f,54f);cubicTo(17f,97f,68f,102f,82f,70f)}
        }
    }

    // Slim: simple rounded single-line numerals with long vertical stems,
    // and a more architectural visual balance than Flow's organic curves.
    private fun slim(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(50f,10f);quadTo(21f,10f,21f,34f);lineTo(21f,128f);quadTo(21f,152f,50f,152f);quadTo(79f,152f,79f,128f);lineTo(79f,34f);quadTo(79f,10f,50f,10f);close()}
            1->{moveTo(29f,34f);lineTo(58f,10f);lineTo(58f,152f)}
            2->{moveTo(20f,35f);quadTo(20f,10f,50f,10f);quadTo(81f,10f,81f,35f);lineTo(81f,49f);quadTo(81f,62f,69f,78f);lineTo(20f,142f);lineTo(20f,152f);lineTo(82f,152f)}
            3->{moveTo(21f,12f);lineTo(56f,12f);quadTo(82f,12f,82f,38f);lineTo(82f,55f);quadTo(82f,80f,54f,80f);lineTo(37f,80f);moveTo(54f,80f);quadTo(82f,80f,82f,107f);lineTo(82f,126f);quadTo(82f,152f,56f,152f);lineTo(21f,152f)}
            4->{moveTo(66f,12f);lineTo(18f,101f);lineTo(85f,101f);moveTo(67f,63f);lineTo(67f,152f)}
            5->{moveTo(80f,12f);lineTo(21f,12f);lineTo(21f,78f);lineTo(55f,78f);quadTo(82f,78f,82f,106f);lineTo(82f,127f);quadTo(82f,152f,55f,152f);lineTo(21f,152f)}
            6->{moveTo(76f,12f);lineTo(48f,12f);quadTo(18f,12f,18f,39f);lineTo(18f,127f);quadTo(18f,152f,49f,152f);quadTo(80f,152f,80f,127f);lineTo(80f,105f);quadTo(80f,79f,49f,79f);lineTo(18f,79f)}
            7->{moveTo(19f,12f);lineTo(81f,12f);lineTo(35f,152f)}
            8->{moveTo(50f,80f);quadTo(19f,80f,19f,54f);lineTo(19f,36f);quadTo(19f,10f,50f,10f);quadTo(81f,10f,81f,36f);lineTo(81f,54f);quadTo(81f,80f,50f,80f);close();moveTo(50f,80f);quadTo(17f,80f,17f,105f);lineTo(17f,128f);quadTo(17f,152f,50f,152f);quadTo(83f,152f,83f,128f);lineTo(83f,105f);quadTo(83f,80f,50f,80f);close()}
            9->{moveTo(24f,152f);lineTo(52f,152f);quadTo(82f,152f,82f,126f);lineTo(82f,36f);quadTo(82f,10f,51f,10f);quadTo(20f,10f,20f,36f);lineTo(20f,58f);quadTo(20f,83f,51f,83f);lineTo(82f,83f)}
        }
    }

    // Sculpted: asymmetric inner folds and long cutaway spines. Rounded
    // joins soften the corners and the baseline profile sets distinct heights.
    private fun sculpted(n:Int):Path=Path().apply{
        when(n){
            0->{moveTo(44f,12f);quadTo(20f,15f,20f,43f);lineTo(20f,127f);quadTo(20f,152f,44f,152f);lineTo(57f,152f);quadTo(82f,152f,82f,125f);lineTo(82f,53f);quadTo(82f,38f,71f,26f);lineTo(58f,12f);close()}
            1->{moveTo(22f,40f);lineTo(56f,12f);lineTo(66f,12f);lineTo(66f,152f);lineTo(41f,152f)}
            2->{moveTo(18f,35f);quadTo(18f,12f,44f,12f);lineTo(60f,12f);quadTo(83f,12f,83f,37f);lineTo(83f,50f);lineTo(18f,126f);lineTo(18f,152f);lineTo(85f,152f)}
            3->{moveTo(19f,12f);lineTo(60f,12f);quadTo(82f,12f,82f,39f);lineTo(82f,48f);lineTo(48f,76f);lineTo(63f,76f);quadTo(83f,76f,83f,106f);lineTo(83f,125f);quadTo(83f,152f,59f,152f);lineTo(19f,152f)}
            4->{moveTo(69f,12f);lineTo(18f,93f);lineTo(18f,106f);lineTo(87f,106f);moveTo(66f,53f);lineTo(66f,152f)}
            5->{moveTo(84f,12f);lineTo(21f,12f);lineTo(21f,73f);lineTo(53f,73f);lineTo(82f,99f);lineTo(82f,127f);quadTo(82f,152f,55f,152f);lineTo(19f,152f)}
            6->{moveTo(83f,12f);lineTo(53f,12f);lineTo(18f,46f);lineTo(18f,124f);quadTo(18f,152f,48f,152f);quadTo(83f,152f,83f,125f);lineTo(83f,102f);lineTo(56f,76f);lineTo(18f,76f)}
            7->{moveTo(18f,12f);lineTo(83f,12f);lineTo(83f,29f);lineTo(48f,87f);lineTo(36f,123f);lineTo(36f,152f)}
            8->{moveTo(50f,76f);lineTo(20f,51f);lineTo(20f,36f);quadTo(20f,12f,50f,12f);quadTo(80f,12f,80f,36f);lineTo(80f,51f);lineTo(50f,76f);close();moveTo(50f,76f);lineTo(18f,101f);lineTo(18f,128f);quadTo(18f,152f,50f,152f);quadTo(82f,152f,82f,128f);lineTo(82f,101f);lineTo(50f,76f);close()}
            9->{moveTo(19f,152f);lineTo(51f,152f);lineTo(83f,117f);lineTo(83f,39f);quadTo(83f,12f,52f,12f);quadTo(17f,12f,17f,39f);lineTo(17f,62f);lineTo(45f,86f);lineTo(83f,86f)}
        }
    }
}
