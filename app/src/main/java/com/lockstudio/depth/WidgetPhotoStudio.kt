package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.util.AtomicFile
import android.util.LruCache
import android.view.View
import android.widget.*
import java.io.File
import kotlin.math.*

// [BARU] Original per-widget image editor. Images stay private to LockStudio.
internal object WidgetPhotoStudio {
    const val REQUEST=9272
    private val cache=object:LruCache<String,Pair<Long,Bitmap>>(12*1024*1024){
        override fun sizeOf(key:String,value:Pair<Long,Bitmap>)=value.second.allocationByteCount
    }
    private fun prefs(c:Context)=DepthStore.prefs(c)
    private fun file(c:Context,id:String)=File(c.filesDir,"widget_image_"+id+".jpg")
    private fun valid(id:String)=SmartWidgets.kinds.any{it.id==id}
    private fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    // [BARU] These cards show only the picture: no shade and no text on top.
    fun photoOnly(id:String)=id=="photo"||id==SmartWidgets.FIXED_PHOTO
    fun has(c:Context,id:String)=valid(id)&&file(c,id).isFile
    private fun bitmap(c:Context,id:String):Bitmap? {
        if(!has(c,id))return null
        val f=file(c,id);val stamp=f.lastModified()
        cache.get(id)?.takeIf{it.first==stamp}?.let{return it.second}
        return BitmapFactory.decodeFile(f.path)?.also{cache.put(id,stamp to it)}
    }
    private data class Crop(val zoom:Float=1f,val x:Float=0f,val y:Float=0f,val rotation:Int=0)
    private fun crop(c:Context,id:String)=Crop(prefs(c).getInt("image_zoom_"+id,100).coerceIn(100,400)/100f,
        prefs(c).getInt("image_x_"+id,0).coerceIn(-100,100)/100f,prefs(c).getInt("image_y_"+id,0).coerceIn(-100,100)/100f,
        prefs(c).getInt("image_rotation_"+id,0).coerceIn(0,3))
    private fun paint(c:Canvas,b:Bitmap,r:RectF,radius:Float,crop:Crop,shade:Boolean){
        if(r.isEmpty||b.isRecycled)return
        val turned=crop.rotation%2!=0
        val bw=if(turned)b.height.toFloat() else b.width.toFloat()
        val bh=if(turned)b.width.toFloat() else b.height.toFloat()
        val scale=max(r.width()/bw,r.height()/bh)*crop.zoom
        val dx=(bw*scale-r.width()).coerceAtLeast(0f)*crop.x/2
        val dy=(bh*scale-r.height()).coerceAtLeast(0f)*crop.y/2
        val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.save();c.clipPath(Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)})
        c.save();c.translate(r.centerX()+dx,r.centerY()+dy);c.rotate(crop.rotation*90f);c.scale(scale,scale)
        c.drawBitmap(b,-b.width/2f,-b.height/2f,p);c.restore()
        if(shade){p.color=0x88000000.toInt();c.drawRect(r,p)}
        c.restore()
    }
    fun draw(context:Context,canvas:Canvas,id:String,r:RectF,radius:Float):Boolean {
        if(StudioV16.hidePersonalWidgets(context))return false
        val b=bitmap(context,id)?:return false
        paint(canvas,b,r,radius,crop(context,id),!photoOnly(id))
        return true
    }
    fun choose(a:Activity,id:String,changed:()->Unit){
        if(!valid(id)||!LockNotificationService.unlocked(a))return
        val choices=arrayOf(t(a,"Pilih gambar","Choose image"),t(a,"Laraskan crop","Adjust crop"),t(a,"Buang gambar","Remove image"))+
            if(id==SmartWidgets.FIXED_PHOTO)arrayOf(t(a,"Bentuk: mendatar atau menegak","Shape: horizontal or vertical")) else emptyArray()
        AlertDialog.Builder(a).setTitle(t(a,"Gambar widget","Widget image")).setItems(choices){_,i->
            when(i){
                0->pick(a,id)
                1->{val b=bitmap(a,id);if(b!=null)edit(a,id,b,false,changed) else Toast.makeText(a,t(a,"Pilih gambar dahulu","Choose an image first"),Toast.LENGTH_SHORT).show()}
                3->chooseWidgetAppearance(a,id,true,changed)
                2->{file(a,id).delete();cache.remove(id);if(id==SmartWidgets.FIXED_PHOTO)SmartWidgets.setEnabled(a,id,false);changed()}
            }
        }.show()
    }
    // [BARU] Open the gallery directly; saving the crop also turns the widget on.
    fun pick(a:Activity,id:String){
        if(!valid(id)||!LockNotificationService.unlocked(a))return
        prefs(a).edit().putString("widget_image_pending",id).apply()
        runCatching{a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="image/*";addCategory(Intent.CATEGORY_OPENABLE)},REQUEST)}
            .onFailure{Toast.makeText(a,t(a,"Galeri tidak tersedia","Gallery unavailable"),Toast.LENGTH_SHORT).show()}
    }
    fun result(a:Activity,request:Int,result:Int,data:Intent?,changed:()->Unit):Boolean{
        if(request!=REQUEST)return false
        val id=prefs(a).getString("widget_image_pending","").orEmpty()
        prefs(a).edit().remove("widget_image_pending").apply()
        val uri=data?.data
        if(result!=Activity.RESULT_OK||uri==null||!valid(id))return true
        val app=a.applicationContext
        Thread {
            val b=runCatching{ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver,uri)){d,info,_->
                val factor=min(1f,1000f/max(info.size.width,info.size.height))
                d.setTargetSize(max(1,(info.size.width*factor).roundToInt()),max(1,(info.size.height*factor).roundToInt()))
                d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            }}.getOrNull()
            a.runOnUiThread{if(!a.isDestroyed&&!a.isFinishing){if(b!=null)edit(a,id,b,true,changed) else Toast.makeText(a,t(a,"Gagal baca gambar","Cannot read image"),Toast.LENGTH_SHORT).show()}}
        }.start()
        return true
    }
    private fun edit(a:Activity,id:String,b:Bitmap,importing:Boolean,changed:()->Unit){
        var current=if(importing)Crop() else crop(a,id)
        val p=prefs(a)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(24,12,24,12)}
        val shape=SmartWidgets.shape(a,id)
        // [BARU] The photo capsule is cropped at the size it really has on the lock screen.
        val aspect=if(id==SmartWidgets.FIXED_PHOTO)SmartWidgetRenderer.photoTileAspect(a,studioScreenSize(a).x.toFloat())
            else if(shape in listOf("Capsule","Wide","Medium","Feature"))2.3f else 1f
        val preview=object:View(a){
            override fun onDraw(c:Canvas){
                val w=min(width*.95f,height*.8f*aspect);val h=if(id==SmartWidgets.FIXED_PHOTO)w/aspect else height*.8f
                val r=RectF((width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2)
                paint(c,b,r,if(shape in listOf("Capsule","Circle",SmartWidgets.TALL))min(w,h)/2 else h*.24f,current,!photoOnly(id))
            }
        }
        root.addView(preview,LinearLayout.LayoutParams(-1,(144*a.resources.displayMetrics.density).toInt()))
        fun slider(title:String,maxValue:Int,value:Int,update:(Int)->Unit){
            val label=TextView(a).apply{text=title};root.addView(label)
            root.addView(SeekBar(a).apply{max=maxValue;progress=value;setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar?,progress:Int,fromUser:Boolean){update(progress);preview.invalidate()}
                override fun onStartTrackingTouch(v:SeekBar?){}
                override fun onStopTrackingTouch(v:SeekBar?){}
            })})
        }
        slider("Zoom",300,((current.zoom-1)*100).roundToInt()){current=current.copy(zoom=1+it/100f)}
        slider(t(a,"Kedudukan mendatar","Horizontal crop"),200,((current.x+1)*100).roundToInt()){current=current.copy(x=it/100f-1)}
        slider(t(a,"Kedudukan menegak","Vertical crop"),200,((current.y+1)*100).roundToInt()){current=current.copy(y=it/100f-1)}
        root.addView(Button(a).apply{text=t(a,"Putar 90°","Rotate 90°");setOnClickListener{current=current.copy(rotation=(current.rotation+1)%4);preview.invalidate()}})
        AlertDialog.Builder(a).setTitle(t(a,"Edit gambar widget","Edit widget photo")).setView(ScrollView(a).apply{addView(root)})
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->
                val ok=runCatching{
                    if(importing){
                        val atomic=AtomicFile(file(a,id));val out=atomic.startWrite()
                        try{check(b.compress(Bitmap.CompressFormat.JPEG,90,out));atomic.finishWrite(out)}catch(e:Throwable){atomic.failWrite(out);throw e}
                        cache.remove(id)
                    }
                    p.edit().putInt("image_zoom_"+id,(current.zoom*100).roundToInt()).putInt("image_x_"+id,(current.x*100).roundToInt())
                        .putInt("image_y_"+id,(current.y*100).roundToInt()).putInt("image_rotation_"+id,current.rotation).apply()
                    SmartWidgets.setEnabled(a,id,true)
                }.isSuccess
                if(ok)changed() else Toast.makeText(a,t(a,"Gagal simpan","Save failed"),Toast.LENGTH_SHORT).show()
            }.show()
    }
}
