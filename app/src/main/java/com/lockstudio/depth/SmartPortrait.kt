package com.lockstudio.depth

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.util.concurrent.TimeUnit
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

// [BARU] Image-level semantic labels are suggestions, never proof of identity or age.
internal object SmartPortrait {
    data class Analysis(val kind:String="unknown",val labels:String="")
    fun read(p:SharedPreferences)=Analysis(p.getString("portrait_subject_kind","unknown").orEmpty(),
        p.getString("portrait_subject_labels","").orEmpty())
    fun write(e:SharedPreferences.Editor,a:Analysis)=e.putString("portrait_subject_kind",a.kind)
        .putString("portrait_subject_labels",a.labels)
    fun name(kind:String,ms:Boolean)=when(kind){
        "baby"->if(ms)"Bayi (anggaran AI)" else "Baby (AI estimate)"
        "person"->if(ms)"Manusia" else "Person"
        "animal"->if(ms)"Haiwan" else "Animal"
        "object"->if(ms)"Objek / subjek" else "Object / subject"
        "building"->if(ms)"Bangunan" else "Building"
        "tree"->if(ms)"Pokok / tumbuhan" else "Tree / plant"
        "landscape"->if(ms)"Pemandangan" else "Landscape"
        else->if(ms)"Belum pasti" else "Unknown"
    }
    fun presetName(kind:String)=when(kind){
        "person"->"Cinematic"
        "object"->"Studio"
        "unknown"->"—"
        else->"Natural"
    }
    fun detect(image:Bitmap,subject:Bitmap,scene:String):Analysis{
        val labeler=runCatching{ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build())}.getOrNull()
        val labels=if(labeler==null)emptyList() else try{
            Tasks.await(labeler.process(InputImage.fromBitmap(image,0)),10,TimeUnit.SECONDS)
                .filter{it.confidence>=0.55f}.sortedByDescending{it.confidence}.take(12)
        }catch(_:Exception){emptyList()}finally{runCatching{labeler.close()}}
        val text=labels.joinToString(", "){it.text}
        val keys=labels.map{it.text.lowercase(Locale.ROOT)}.toSet()
        val semantic=scene.lowercase(Locale.ROOT).split(",").map{it.trim()}.toSet()
        fun has(vararg values:String)=values.any{it in keys}
        fun sceneHas(vararg values:String)=values.any{it in semantic}
        val person=has("person","selfie","bride","groom")||sceneHas("person")
        val kind=when{
            labels.any{it.text.equals("Baby",true)&&it.confidence>=0.70f}->"baby"
            person->"person"
            has("dog","cat","bird","horse","fish","duck","turtle","crocodile","butterfly","bull","seal","sphynx","basset hound","pet","mammal","wildlife")||sceneHas("animal")->"animal"
            has("building","skyscraper","castle","cathedral","temple")||sceneHas("building","skyscraper","house","tower","bridge")->"building"
            has("mountain","beach","waterfall","canyon","field","landscape","volcano")||sceneHas("mountain","hill","river","sea","lake","field")->"landscape"
            has("tree","plant","flower","branch","garden")||sceneHas("tree","plant","palm")->"tree"
            SubjectContour.from(subject)!=null->"object"
            else->"unknown"
        }
        return Analysis(kind,text.ifBlank{scene}.take(240))
    }

    // [BARU] Reconstruct only the covered area from nearest background pixels on a small
    // grid. This is bounded 2.5D disocclusion, not generative inpainting or a depth-map model.
    fun spatialBackground(source:Bitmap,subject:Bitmap):Bitmap?{
        if(source.width!=subject.width||source.height!=subject.height)return null
        val scale=minOf(1f,192f/max(source.width,source.height))
        val w=max(1,(source.width*scale).roundToInt());val h=max(1,(source.height*scale).roundToInt())
        val n=w*h
        val small=Bitmap.createScaledBitmap(source,w,h,true)
        val mask=Bitmap.createScaledBitmap(subject,w,h,true)
        val pixels=IntArray(n);val alpha=IntArray(n)
        try{small.getPixels(pixels,0,w,0,0,w,h);mask.getPixels(alpha,0,w,0,0,w,h)}
        finally{if(small!==source)small.recycle();if(mask!==subject)mask.recycle()}
        val covered=BooleanArray(n){Color.alpha(alpha[it])>32}
        val count=covered.count{it}
        if(count<n/100||count>n*42/100)return null
        // Expand the mask to include resampling edges; very large holes are not reliable.
        val hole=covered.copyOf()
        for(y in 0 until h)for(x in 0 until w)if(covered[y*w+x]){
            for(dy in -2..2)for(dx in -2..2){
                val xx=x+dx;val yy=y+dy
                if(xx in 0 until w&&yy in 0 until h)hole[yy*w+xx]=true
            }
        }
        if(hole.count{it}>n/2)return null
        val queue=IntArray(n);val visited=BooleanArray(n);var read=0;var tail=0
        for(i in 0 until n)if(!hole[i]){queue[tail++]=i;visited[i]=true}
        fun fill(from:Int,to:Int){
            if(visited[to])return
            visited[to]=true;pixels[to]=pixels[from];queue[tail++]=to
        }
        while(read<tail){
            val i=queue[read++];val x=i%w;val y=i/w
            if(x>0)fill(i,i-1);if(x+1<w)fill(i,i+1)
            if(y>0)fill(i,i-w);if(y+1<h)fill(i,i+w)
        }
        // Smooth propagation inside the hole only. Preserve all other original pixels.
        repeat(3){
            val copy=pixels.copyOf()
            for(y in 0 until h)for(x in 0 until w){
                val i=y*w+x
                if(!hole[i])continue
                var r=0;var g=0;var b=0;var k=0
                for(dy in -1..1)for(dx in -1..1){
                    val p=copy[(y+dy).coerceIn(0,h-1)*w+(x+dx).coerceIn(0,w-1)]
                    r+=Color.red(p);g+=Color.green(p);b+=Color.blue(p);k++
                }
                pixels[i]=Color.rgb(r/k,g/k,b/k)
            }
        }
        for(i in 0 until n)pixels[i]=if(hole[i])pixels[i] or 0xff000000.toInt() else 0
        val patch=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
        val result=Bitmap.createBitmap(source.width,source.height,Bitmap.Config.ARGB_8888)
        val cv=Canvas(result);val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst=Rect(0,0,result.width,result.height)
        cv.drawBitmap(source,null,dst,p);cv.drawBitmap(patch,null,dst,p);patch.recycle()
        result.prepareToDraw()
        return result
    }
}
