package com.lockstudio.depth

import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import kotlin.math.*

// [BARU] Stretches one digit from the shared top line down to the subject outline. Only the upright
// parts grow: bars, bowls and corners keep the thickness of the typeface, and the lower edge takes
// the shape of the outline.
internal object ContourGlyph {
    private const val ROWS=72

    /** How much of the extra height each part of the digit takes, from 0 at its top to 1 at its
     * bottom. [longestRun] is the widest piece of ink in each row, from top to bottom, and [lean]
     * how far the sides move across in that row, so round ends stay round. */
    fun growth(longestRun:FloatArray,lean:FloatArray=FloatArray(longestRun.size)):FloatArray {
        val ink=longestRun.filter{it>0f}.sorted()
        val stem=if(ink.isEmpty())1f else ink[(ink.size*.2f).toInt()]
        val weight=FloatArray(longestRun.size){i->
            val run=longestRun[i]
            if(run<=0f)1f else (stem*1.2f/run).coerceAtMost(1f).pow(4).div(1f+(5f*lean[i]).pow(2)).coerceAtLeast(.004f)
        }
        val result=FloatArray(weight.size+1)
        for(i in weight.indices){
            var sum=0f;var n=0
            for(k in max(0,i-2)..min(weight.size-1,i+2)){sum+=weight[k];n++}
            result[i+1]=result[i]+sum/n
        }
        val total=result.last()
        for(i in result.indices)result[i]/=total
        return result
    }

    /** Fits [glyph] between [top] and [floor]. Its width and place across do not change. */
    fun fit(glyph:Path,top:Float,floor:MagazineContourLayout.Floor):Path? {
        val box=RectF();glyph.computeBounds(box,true)
        val room=floor.min-top
        if(box.width()<1f||box.height()<1f||room<box.height()*.3f)return null
        val scale=min(1f,room/box.height())
        val base=Path(glyph)
        base.transform(Matrix().apply{setScale(1f,scale,0f,box.top);postTranslate(0f,top-box.top)})
        val height=box.height()*scale
        // The sides of a digit stay smooth because every long line is divided first.
        var outlines=outlines(base,max(1.5f,height/90f))
        if(outlines.isEmpty())return null
        val evenOdd=glyph.fillType==Path.FillType.EVEN_ODD
        val left=FloatArray(ROWS);val right=FloatArray(ROWS)
        val runs=runs(outlines,top,height,evenOdd,left,right)
        val growth=growth(runs,lean(left,right,height/ROWS))
        // Digits are joined into one winding path, where a hole must run against its outline.
        if(evenOdd)outlines=outlines.map{line->
            val hole=outlines.count{it!==line&&contains(it,line[0],line[1])}%2!=0
            if((area(line)<0f)==hole)line else reversed(line)
        }
        val result=Path()
        for(points in outlines){
            for(i in points.indices step 2){
                val x=points[i];val y=points[i+1]
                val p=((y-top)/height*(growth.size-1)).coerceIn(0f,(growth.size-1).toFloat())
                val k=p.toInt().coerceAtMost(growth.size-2)
                val share=growth[k]+(growth[k+1]-growth[k])*(p-k)
                val to=y+(floor.at(x)-top-height).coerceAtLeast(0f)*share
                if(i==0)result.moveTo(x,to) else result.lineTo(x,to)
            }
            result.close()
        }
        return result
    }

    // Closed outlines as points: exact corners, curves within a fraction of a pixel.
    private fun outlines(path:Path,step:Float):List<FloatArray> {
        val result=ArrayList<FloatArray>()
        val measure=PathMeasure(path,false)
        do{
            val length=measure.length
            if(length<=0f)continue
            val part=Path()
            if(!measure.getSegment(0f,length,part,true))continue
            val flat=part.approximate(.15f)
            val points=ArrayList<Float>(flat.size)
            for(i in 0 until flat.size-3 step 3){
                val x=flat[i+1];val y=flat[i+2];val nx=flat[i+4];val ny=flat[i+5]
                val pieces=ceil(hypot(nx-x,ny-y)/step).toInt().coerceIn(1,400)
                for(k in 0 until pieces){points.add(x+(nx-x)*k/pieces);points.add(y+(ny-y)*k/pieces)}
            }
            // An outline that was closed implicitly still needs its last side divided.
            if(flat.size>=6){
                val x=flat[flat.size-2];val y=flat[flat.size-1];val nx=flat[1];val ny=flat[2]
                val pieces=ceil(hypot(nx-x,ny-y)/step).toInt().coerceIn(1,400)
                for(k in 0 until pieces){points.add(x+(nx-x)*k/pieces);points.add(y+(ny-y)*k/pieces)}
            }
            if(points.size>=6)result.add(points.toFloatArray())
        }while(measure.nextContour())
        return result
    }

    private fun area(line:FloatArray):Float {
        var sum=0f
        for(i in line.indices step 2){val j=(i+2)%line.size;sum+=line[i]*line[j+1]-line[j]*line[i+1]}
        return sum
    }
    private fun reversed(line:FloatArray)=FloatArray(line.size){line[line.size-2-it/2*2+it%2]}
    private fun contains(line:FloatArray,x:Float,y:Float):Boolean {
        var inside=false
        for(i in line.indices step 2){
            val j=(i+2)%line.size
            if((line[i+1]<=y)!=(line[j+1]<=y)&&x<line[i]+(line[j]-line[i])*(y-line[i+1])/(line[j+1]-line[i+1]))inside=!inside
        }
        return inside
    }

    private fun lean(left:FloatArray,right:FloatArray,step:Float)=FloatArray(left.size){i->
        val a=max(0,i-1);val b=min(left.size-1,i+1)
        max(abs(left[b]-left[a]),abs(right[b]-right[a]))/(step*(b-a))
    }

    private fun runs(outlines:List<FloatArray>,top:Float,height:Float,evenOdd:Boolean,left:FloatArray,right:FloatArray):FloatArray {
        val result=FloatArray(ROWS)
        val crossings=ArrayList<Pair<Float,Int>>()
        for(row in 0 until ROWS){
            val y=top+height*(row+.5f)/ROWS
            crossings.clear()
            for(points in outlines)for(i in points.indices step 2){
                val j=(i+2)%points.size
                val y0=points[i+1];val y1=points[j+1]
                if((y0<=y)==(y1<=y))continue
                crossings.add(points[i]+(points[j]-points[i])*(y-y0)/(y1-y0) to if(y1>y0)1 else -1)
            }
            crossings.sortBy{it.first}
            if(crossings.isNotEmpty()){left[row]=crossings.first().first;right[row]=crossings.last().first}
            var winding=0;var start=0f;var inside=false
            for((x,direction) in crossings){
                winding+=if(evenOdd)1 else direction
                val now=if(evenOdd)winding%2!=0 else winding!=0
                if(now&&!inside)start=x
                if(!now&&inside)result[row]=max(result[row],x-start)
                inside=now
            }
        }
        return result
    }
}
