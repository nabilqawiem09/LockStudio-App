package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.util.AtomicFile
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

// [BARU] Bounded silent motion clip; each source frame has its own real subject matte.
// No original video, external downloads, Xiaomi assets or live inference on the draw path.
internal object CinematicStudio {
    const val REQUEST=9261
    private const val MAGIC=0x43494e31
    private const val COUNT=12
    private const val FRAME_MS=250L
    private const val MAX_BYTES=2_000_000
    private val worker=Executors.newSingleThreadExecutor()
    private data class Sequence(val revision:Long,val frames:List<DepthStore.Layers>,val masks:Int)
    @Volatile private var cached:Sequence?=null
    @Volatile private var attempted=-1L
    @Volatile private var importing=false
    private fun file(c:Context)=AtomicFile(File(c.filesDir,"cinematic_frames.bin"))
    private fun p(c:Context)=DepthStore.prefs(c)
    fun enabled(c:Context)=p(c).getBoolean("cinematic_enabled",false)&&p(c).getLong("cinematic_revision",0L)>0L
    private fun t(c:Context,m:String,e:String)=IntelligentStudio.t(c,m,e)
    private fun message(a:Activity,m:String,e:String)=Toast.makeText(a,t(a,m,e),Toast.LENGTH_LONG).show()
    private fun read(c:Context,revision:Long):Sequence{
        return DataInputStream(BufferedInputStream(file(c).openRead())).use{input->
            require(input.readInt()==MAGIC)
            require(input.readInt()==COUNT)
            val masks=input.readInt().also{require(it in 0..COUNT)}
            fun bitmap():Bitmap{
                val size=input.readInt();require(size in 1..MAX_BYTES)
                val bytes=ByteArray(size);input.readFully(bytes)
                val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,size,options)
                require(options.outWidth in 1..480&&options.outHeight in 1..480)
                return requireNotNull(BitmapFactory.decodeByteArray(bytes,0,size))
            }
            val frames=(0 until COUNT).map{
                val bg=bitmap();val fg=bitmap()
                require(bg.width==fg.width&&bg.height==fg.height)
                DepthStore.Layers(bg,fg)
            }
            Sequence(revision,frames,masks)
        }
    }
    fun frame(c:Context):DepthStore.Layers?{
        if(!enabled(c))return null
        val rev=p(c).getLong("cinematic_revision",0)
        val sequence=cached
        if(sequence?.revision==rev)return sequence.frames[((SystemClock.uptimeMillis()/FRAME_MS)%sequence.frames.size).toInt()]
        if(attempted!=rev)synchronized(this){
            if(attempted!=rev){
                attempted=rev
                val app=c.applicationContext
                worker.execute{
                    val loaded=runCatching{read(app,rev)}.getOrNull()
                    if(p(app).getLong("cinematic_revision",0)==rev)cached=loaded
                }
            }
        }
        return null // Static wallpaper until the complete sequence is ready.
    }
    fun show(a:Activity,artwork:DepthStore.Layers?){
        val prefs=p(a)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,16))}
        val info=TextView(a).apply{
            text=t(a,"3 saat pertama video · 4 fps · tanpa audio. AI menjana mask bagi setiap frame. Jika subjek tidak dikesan, jam kekal di hadapan. Mod jimat kuasa dan Reduce motion kembali ke gambar asal.",
                "First 3 seconds · 4 fps · silent. AI generates a matte per frame. When no subject is detected the clock stays in front. Power saving and Reduce motion restore the static image.")
            textSize=13f
        }
        root.addView(info)
        val preview=MultiStyleDepthClockView(a).apply{layerProvider={artwork};allowCinematicPreview=true;animateClock=true}
        root.addView(preview,LinearLayout.LayoutParams(-1,StudioSettingsUi.dp(a,280)))
        val ready=prefs.getLong("cinematic_revision",0L)>0L
        val status=TextView(a).apply{text=if(ready)t(a,"Frame dengan subjek: ","Frames with subject: ")+prefs.getInt("cinematic_masks",0)+"/"+COUNT else t(a,"Tiada klip disimpan","No clip saved")}
        root.addView(status)
        val toggle=Switch(a).apply{
            text=t(a,"Gunakan klip pada lockscreen","Use clip on lockscreen");isChecked=enabled(a);isEnabled=ready
            setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("cinematic_enabled",v).apply();preview.invalidate()}
        }
        root.addView(toggle)
        val card=StudioSettingsUi.section(root,t(a,"Klip sendiri","Your clip"))
        val dialog=AlertDialog.Builder(a).setTitle("Cinematic Video Studio").setView(ScrollView(a).apply{addView(root)}).setPositiveButton(android.R.string.ok,null).create()
        StudioSettingsUi.row(card,t(a,"Import video / haiwan peliharaan","Import video / pet clip")){
            if(importing){message(a,"Import sedang berjalan","Import already running");return@row}
            dialog.dismiss()
            runCatching{a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="video/*";addCategory(Intent.CATEGORY_OPENABLE)},REQUEST)}
                .onFailure{message(a,"Pemilih video tidak tersedia","Video picker unavailable")}
        }
        dialog.show()
    }
    fun result(a:Activity,code:Int,result:Int,data:Intent?,changed:()->Unit):Boolean{
        if(code!=REQUEST)return false
        if(result!=Activity.RESULT_OK)return true
        val uri=data?.data?:return true
        synchronized(this){if(importing)return true;importing=true}
        val progress=ProgressDialog(a).apply{setMessage(t(a,"Menganalisis 12 frame video…","Analyzing 12 video frames…"));setCancelable(false);show()}
        val app=a.applicationContext
        // [BARU] The temporary picker grant is enough; no persistent video permission needed.
        worker.execute{
            val result=runCatching{
                val frames=ArrayList<DepthStore.Layers>(COUNT)
                var masks=0
                val decoder=MediaMetadataRetriever()
                val segmenter=SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
                try{
                    decoder.setDataSource(app,uri)
                    val duration=decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:0L
                    require(duration>=500L){"Video too short or unreadable"}
                    val videoW=decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()?:0
                    val videoH=decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()?:0
                    require(videoW>0&&videoH>0){"Invalid video dimensions"}
                    val rotation=decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?:0
                    val w=if(rotation%180!=0)videoH else videoW
                    val h=if(rotation%180!=0)videoW else videoH
                    val scale=min(1f,480f/max(w,h))
                    val targetW=max(1,(w*scale).roundToInt());val targetH=max(1,(h*scale).roundToInt())
                    for(i in 0 until COUNT){
                        val at=(i*FRAME_MS).coerceAtMost(duration-1)*1000L
                        val decoded=requireNotNull(decoder.getScaledFrameAtTime(at,MediaMetadataRetriever.OPTION_CLOSEST,targetW,targetH)){"Cannot decode video frame"}
                        val bg=if(decoded.config==Bitmap.Config.ARGB_8888)decoded else requireNotNull(decoded.copy(Bitmap.Config.ARGB_8888,false))
                        if(bg!==decoded)decoded.recycle()
                        val subject=runCatching{Tasks.await(segmenter.process(InputImage.fromBitmap(bg,0)),8,TimeUnit.SECONDS).foregroundBitmap}.getOrNull()
                            ?.takeIf{it.width==bg.width&&it.height==bg.height}
                        val valid=subject!=null&&SubjectContour.from(subject)!=null
                        val fg=if(valid)requireNotNull(subject) else Bitmap.createBitmap(bg.width,bg.height,Bitmap.Config.ARGB_8888)
                        if(valid)masks++
                        frames.add(DepthStore.Layers(bg,fg))
                    }
                }finally{runCatching{segmenter.close()};runCatching{decoder.release()}}
                val revision=maxOf(System.currentTimeMillis(),p(app).getLong("cinematic_revision",0L)+1)
                val atomic=file(app);val stream=atomic.startWrite()
                try{
                    val out=DataOutputStream(BufferedOutputStream(stream))
                    out.writeInt(MAGIC);out.writeInt(COUNT);out.writeInt(masks)
                    for(frame in frames)for(b in listOf(frame.background,frame.foreground)){
                        val bytes=ByteArrayOutputStream()
                        check(b.compress(Bitmap.CompressFormat.PNG,100,bytes))
                        val raw=bytes.toByteArray();require(raw.size in 1..MAX_BYTES);out.writeInt(raw.size);out.write(raw)
                    }
                    out.flush();atomic.finishWrite(stream)
                }catch(e:Throwable){atomic.failWrite(stream);throw e}
                cached=Sequence(revision,frames,masks);attempted=revision
                check(p(app).edit().putLong("cinematic_revision",revision).putInt("cinematic_masks",masks).putBoolean("cinematic_enabled",true).commit())
                masks
            }
            importing=false
            a.runOnUiThread{if(!a.isDestroyed&&!a.isFinishing){
                progress.dismiss()
                if(result.isSuccess){message(a,"Klip disimpan. Frame dengan subjek: "+result.getOrThrow()+"/"+COUNT,"Clip saved. Frames with subject: "+result.getOrThrow()+"/"+COUNT);changed()}
                else message(a,"Import gagal. Klip lama dikekalkan.","Import failed. Previous clip retained.")
            }}
        }
        return true
    }
}
