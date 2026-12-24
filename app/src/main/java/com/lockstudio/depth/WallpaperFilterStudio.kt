package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

// [BARU] RGB-only reversible filters. The original wallpaper and every mask stay unchanged.
internal object WallpaperFilterStudio {
    private val ids=listOf("original","cinema","warm","cool","mono","vintage","vivid","noir")
    private val names=listOf("Original","Cinema","Golden Hour","Arctic","Monochrome","Vintage","Vivid","Noir")
    private val matrices=mapOf(
        "cinema" to floatArrayOf(1.10f,.03f,0f,0f,-8f, 0f,.94f,.03f,0f,-3f, 0f,.05f,.89f,0f,9f, 0f,0f,0f,1f,0f),
        "warm" to floatArrayOf(1.06f,0f,0f,0f,9f, 0f,1f,0f,0f,1f, 0f,0f,.86f,0f,-4f, 0f,0f,0f,1f,0f),
        "cool" to floatArrayOf(.90f,0f,0f,0f,0f, 0f,1f,0f,0f,3f, 0f,0f,1.10f,0f,8f, 0f,0f,0f,1f,0f),
        "mono" to ColorMatrix().apply{setSaturation(0f)}.array.copyOf(),
        "vintage" to floatArrayOf(.48f,.63f,.13f,0f,8f, .35f,.54f,.12f,0f,4f, .27f,.41f,.10f,0f,0f, 0f,0f,0f,1f,0f),
        "vivid" to ColorMatrix().apply{setSaturation(1.45f)}.array.copyOf(),
        "noir" to floatArrayOf(.255f,.858f,.087f,0f,-30f, .255f,.858f,.087f,0f,-30f, .255f,.858f,.087f,0f,-30f, 0f,0f,0f,1f,0f)
    )
    private val identity=ColorMatrix().array.copyOf()
    private var cachedKey=""
    private var cachedFilter:ColorMatrixColorFilter?=null
    @Synchronized fun filter(p:SharedPreferences):ColorMatrixColorFilter?{
        val id=p.getString("wallpaper_filter","original")?:"original"
        val strength=p.getInt("wallpaper_filter_strength",100).coerceIn(0,100)
        val key="$id:$strength"
        if(cachedKey!=key){cachedKey=key;cachedFilter=create(id,strength)}
        return cachedFilter
    }
    private fun create(id:String,strength:Int):ColorMatrixColorFilter?{
        val target=matrices[id]?:return null
        val f=strength.coerceIn(0,100)/100f
        if(f==0f)return null
        return ColorMatrixColorFilter(FloatArray(20){i->identity[i]+(target[i]-identity[i])*f})
    }
    fun show(a:Activity,layers:DepthStore.Layers?,changed:()->Unit){
        if(layers==null){Toast.makeText(a,IntelligentStudio.t(a,"Pilih wallpaper dahulu","Choose a wallpaper first"),Toast.LENGTH_SHORT).show();return}
        val p=DepthStore.prefs(a)
        var chosen=ids.indexOf(p.getString("wallpaper_filter","original")).coerceAtLeast(0)
        var strength=p.getInt("wallpaper_filter_strength",100).coerceIn(0,100)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,16))}
        val image=ImageView(a).apply{
            scaleType=ImageView.ScaleType.CENTER_CROP
            background=FlowUi.shape(a,FlowUi.surface(a),22);clipToOutline=true
            setImageBitmap(if(p.getBoolean("portrait_enabled",false))layers.portrait?:layers.background else layers.background)
        }
        root.addView(image,LinearLayout.LayoutParams(-1,StudioSettingsUi.dp(a,255)))
        val before=Switch(a).apply{text=IntelligentStudio.t(a,"Lihat gambar asal","Show original")}
        root.addView(before)
        val choice=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,names);setSelection(chosen)}
        root.addView(choice)
        val caption=TextView(a)
        root.addView(caption)
        val bar=SeekBar(a).apply{max=100;progress=strength}
        root.addView(bar)
        fun update(){
            caption.text=IntelligentStudio.t(a,"Kekuatan","Strength")+" · "+strength+"%"
            image.colorFilter=if(before.isChecked)null else create(ids[chosen],strength)
        }
        before.setOnCheckedChangeListener{_,_->update()}
        choice.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){chosen=position.coerceIn(ids.indices);update()}
            override fun onNothingSelected(parent:AdapterView<*>?){}
        }
        bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(seekBar:SeekBar?,progress:Int,fromUser:Boolean){strength=progress;update()}
            override fun onStartTrackingTouch(seekBar:SeekBar?){}
            override fun onStopTrackingTouch(seekBar:SeekBar?){}
        })
        update()
        AlertDialog.Builder(a).setTitle("Wallpaper Filter Studio").setView(ScrollView(a).apply{addView(root)})
            .setNegativeButton(android.R.string.cancel,null)
            .setNeutralButton(IntelligentStudio.t(a,"Set semula","Reset")){_,_->p.edit().remove("wallpaper_filter").remove("wallpaper_filter_strength").apply();changed()}
            .setPositiveButton(IntelligentStudio.t(a,"Guna","Apply")){_,_->p.edit().putString("wallpaper_filter",ids[chosen]).putInt("wallpaper_filter_strength",strength).apply();changed()}.show()
    }
    // The history references existing saved profiles only. It does not duplicate photos.
    @Synchronized fun history(c:Context):List<Pair<String,Long>> = runCatching{
        val a=JSONArray(DepthStore.prefs(c).getString("wallpaper_profile_history","[]"))
        (0 until minOf(a.length(),24)).mapNotNull{i->a.optJSONObject(i)?.let{it.optString("id") to it.optLong("at")}}
            .filter{it.first.matches(Regex("[a-f0-9-]{36}"))&&it.second>0}
    }.getOrDefault(emptyList())
    @Synchronized fun record(c:Context,id:String){
        val recent=listOf(id to System.currentTimeMillis())+history(c).filter{it.first!=id}
        val arr=JSONArray()
        for((key,at) in recent.take(24))arr.put(JSONObject().put("id",key).put("at",at))
        DepthStore.prefs(c).edit().putString("wallpaper_profile_history",arr.toString()).apply()
    }
}
