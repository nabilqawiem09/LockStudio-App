package com.lockstudio.depth

import kotlin.math.*

/** [BARU] The free-space model of Adaptive Contour. Coordinates are screen pixels, sampled from
 * the exact painted matte (including its crop and manual mask). A transparent column is room,
 * not an invented foreground edge. */
internal class MagazineContourLayout private constructor(
    private val width:Float, private val height:Float,
    private val top:Float, private val limit:Float, private val occupied:BooleanArray
) {
    /** The clock area. Every digit can use the room down to [clear]; some reach [bottom]. */
    data class Frame(val left:Float,val top:Float,val right:Float,val bottom:Float,val clear:Float)
    /** One digit of a row, as fractions of the clock width. */
    data class Cell(val start:Float,val end:Float)

    /** The lowest line a digit may reach, for every x across that digit. */
    class Floor internal constructor(private val left:Float,private val step:Float,private val ys:FloatArray){
        val min:Float=ys.min()
        val max:Float=ys.max()
        fun at(x:Float):Float {
            val p=((x-left)/step).coerceIn(0f,(ys.size-1).toFloat())
            val i=p.toInt().coerceAtMost(ys.size-2)
            return ys[i]+(ys[i+1]-ys[i])*(p-i)
        }
    }

    private val dx=width/COLS
    private val dy=(limit-top)/ROWS
    private val sideGap=width*.014f
    private val gap=height*.010f

    // Two sustained rows make an edge, so isolated alpha noise is ignored.
    private fun edge(col:Int,from:Float):Float {
        val start=floor((from-top)/dy).toInt().coerceIn(0,ROWS-1)
        var run=0
        for(row in start until ROWS){
            if(occupied[row*COLS+col]){
                if(++run>=2)return max(from,top+(row-1)*dy)
            }else run=0
        }
        return limit
    }
    private var edgesFrom=Float.NaN
    private val edges=FloatArray(COLS)
    private fun prepareEdges(from:Float){
        if(edgesFrom==from)return
        for(col in 0 until COLS)edges[col]=edge(col,from)
        edgesFrom=from
    }

    /** The subject outline below [from], kept [gap] away and never steeper than a digit can follow.
     * The result is always on the free side of the outline. */
    fun floor(left:Float,right:Float,from:Float,to:Float):Floor? {
        if(!(right>left)||!(to>from)||!from.isFinite()||!to.isFinite())return null
        prepareEdges(from)
        val step=(right-left)/(SAMPLES-1)
        val raw=FloatArray(SAMPLES){i->
            val x=left+step*i
            val a=((x-sideGap)/dx).toInt().coerceIn(0,COLS-1)
            val b=((x+sideGap)/dx).toInt().coerceIn(0,COLS-1)
            var y=limit
            for(col in a..b){
                val e=edges[col]
                if(e<limit)y=min(y,e-gap)
            }
            y.coerceIn(from,to)
        }
        val rise=SLOPE*step
        for(i in 1 until SAMPLES)raw[i]=min(raw[i],raw[i-1]+rise)
        for(i in SAMPLES-2 downTo 0)raw[i]=min(raw[i],raw[i+1]+rise)
        // The lowest neighbour, then their mean: smooth, and still never past the outline.
        val low=FloatArray(SAMPLES){i->
            var y=raw[i]
            for(k in max(0,i-SMOOTH)..min(SAMPLES-1,i+SMOOTH))y=min(y,raw[k])
            y
        }
        return Floor(left,step,FloatArray(SAMPLES){i->
            var sum=0f;var n=0
            for(k in max(0,i-SMOOTH)..min(SAMPLES-1,i+SMOOTH)){sum+=low[k];n++}
            sum/n
        })
    }

    /** The highest point of [floor] without building it. Smoothing keeps that point where it is. */
    private fun lowest(left:Float,right:Float,from:Float,to:Float):Float {
        if(!(right>left)||!(to>from))return Float.POSITIVE_INFINITY // floor() decides
        prepareEdges(from)
        val a=((left-sideGap)/dx).toInt().coerceIn(0,COLS-1)
        val b=((right+sideGap)/dx).toInt().coerceIn(0,COLS-1)
        var y=limit
        for(col in a..b){val e=edges[col];if(e<limit&&e-gap<y)y=e-gap}
        return y.coerceIn(from,to)
    }

    private var frameKey:List<Any>?=null
    private var cachedFrame:Frame?=null
    /** Room that every digit of the current frame has. */
    val clear:Float? get()=cachedFrame?.clear

    /** Finds where the clock can be largest: its place, width and top line. [header] is the date
     * band above the digits, [shortest] the lowest digit relative to its width. Null when no place leaves every digit readable.
     * [full] looks at every place, for the test of the shortcut. */
    fun frame(cells:List<Cell>,rows:Int,header:Float,shortest:Float=LEAST,full:Boolean=false):Frame? {
        if(cells.isEmpty()||rows<1||!header.isFinite()||header<0f)return null
        val key=listOf(cells,rows,header,shortest,full)
        if(key==frameKey)return cachedFrame
        val margin=width*.055f
        var best:Frame?=null
        var bestScore=Float.NEGATIVE_INFINITY
        for(drop in 0..7){
            val from=top+(limit-top)*.075f*drop
            val start=from+header
            if(limit-start<height*.09f)break
            for(size in 0..10){
                val span=width*(.89f-.05f*size)
                val travel=width-2f*margin-span
                val stops=if(travel<1f)0 else 10
                for(stop in 0..stops){
                    val left=margin+if(stops==0)0f else travel*stop/stops
                    var widest=0f;var room=0f;var clear=limit;var reach=from;var fits=true
                    // Most places are ruled out here: the outline itself takes much longer to work out.
                    var most5=0f;var clearest=limit
                    for(cell in cells){
                        val digit=span*cell.end-span*cell.start
                        val y=lowest(left+span*cell.start,left+span*cell.end,from,limit)
                        if(!full&&y-start<rows*max(digit*shortest,height*.045f)-SPARE){fits=false;break}
                        widest=max(widest,digit);clearest=min(clearest,y)
                        most5+=min(limit-start,rows*digit*MOST)
                    }
                    if(!fits)continue
                    val shift=abs(left+span*.5f-width*.5f)/width
                    if(best!=null&&!full){
                        val digit=min(widest,(clearest+SPARE-start)/(rows*NATURAL))
                        val atMost=digit*most5/(width*height)+.10f*digit*cells.size/width-.05f*(from-top)/height-.02f*shift
                        if(atMost+.0005f<bestScore)continue
                    }
                    widest=0f
                    for(cell in cells){
                        val a=left+span*cell.start;val b=left+span*cell.end
                        val digit=b-a
                        // Room is measured from the top line, so the date above is free too.
                        val floor=floor(a,b,from,limit)
                        val least=rows*max(digit*shortest,height*.045f)
                        if(floor==null||floor.min-start<least){fits=false;break}
                        val most=start+rows*digit*MOST
                        for(k in 0..4)room+=(min(floor.at(a+digit*k/4f),most)-start)/5f
                        widest=max(widest,digit)
                        clear=min(clear,floor.min)
                        reach=max(reach,min(floor.max,most))
                    }
                    if(!fits)continue
                    // Stacked digits get narrower when their rows are low, so wide gaps do not count.
                    val digit=min(widest,(clear-start)/(rows*NATURAL))
                    val score=digit*room/(width*height)+.10f*digit*cells.size/width-.05f*(from-top)/height-.02f*shift
                    if(score>bestScore){
                        bestScore=score
                        best=Frame(left,from,left+span,reach,min(clear,reach))
                    }
                }
            }
        }
        frameKey=key;cachedFrame=best
        return best
    }

    companion object {
        private const val COLS=128
        private const val ROWS=256
        private const val SAMPLES=33
        private const val SMOOTH=4
        /** Room for rounding, in pixels, when a place is ruled out early. */
        private const val SPARE=.05f
        /** Steepest bottom edge, so a digit leans on the outline without losing its shape. */
        private const val SLOPE=1.15f
        /** Shortest and tallest digit, relative to its width. */
        const val LEAST=1.15f
        /** Two rows share the room, and each may leave space beside its digits. */
        const val LEAST_STACKED=.7f
        const val MOST=5.4f
        private const val NATURAL=1.15f

        /** Equal digits with a narrow colon, or two digits when hours and minutes are stacked. */
        fun cells(time:String,stacked:Boolean):List<Cell> {
            if(stacked)return listOf(Cell(.02f,.49f),Cell(.51f,.98f))
            val units=time.map{if(it==':').42f else 1f}
            val total=units.sum().coerceAtLeast(1f)
            var x=0f
            return time.mapIndexedNotNull{i,c->
                val start=x;x+=units[i]
                if(c==':')null else Cell((start+.05f)/total,(x-.05f)/total)
            }
        }

        // [BARU] Sample only the usable clock band. A two-row sustained edge
        // rejects isolated alpha noise without filling transparent gaps.
        // [subject]: the picture has one, so a band without any of it is open room.
        fun sample(w:Float,h:Float,top:Float,limit:Float,subject:Boolean=false,alphaAt:(Float,Float)->Int):MagazineContourLayout?{
            if(!w.isFinite()||!h.isFinite()||!top.isFinite()||!limit.isFinite()||w<=0f||h<=0f||top<0f||limit>h||limit-top<2f)return null // [BARU] Invalid dimensions never sample.
            val occupied=BooleanArray(COLS*ROWS)
            for(row in 0 until ROWS)for(col in 0 until COLS){
                val x=w*(col+.5f)/COLS
                val y=top+(limit-top)*(row+.5f)/ROWS
                occupied[row*COLS+col]=alphaAt(x,y)>=128
            }
            val sustained=(0 until ROWS-1).any{row->
                (0 until COLS).any{col->occupied[row*COLS+col]&&occupied[(row+1)*COLS+col]}
            }
            return if(sustained||subject)MagazineContourLayout(w,h,top,limit,occupied) else null
        }
    }
}
