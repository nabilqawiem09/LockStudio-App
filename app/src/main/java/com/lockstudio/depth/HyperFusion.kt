package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Canvas // [BARU]
import android.graphics.drawable.GradientDrawable // [BARU]
import android.view.Gravity // [BARU]
import android.view.View // [BARU]
import android.view.HapticFeedbackConstants // [BARU]
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// [BARU] Original configuration and materials inspired by separate clock and wallpaper settings.
internal object HyperFusion {
    fun policy(p:SharedPreferences):String=p.getString("hyper_depth_policy",null)
        ?.takeIf{it in listOf("hybrid","auto","strict")}
        ?:if(p.getBoolean("depth_readable_fallback",true))"hybrid" else "strict"

    // Small proxy only. Coordinates follow the actual wallpaper crop and fitted clock.
    fun luma(proxy:Bitmap?,crop:RectF?,clock:RectF,w:Float,h:Float):Float?{
        if(proxy==null||proxy.isRecycled||w<=0f||h<=0f||clock.isEmpty)return null
        val r=crop?:RectF(0f,0f,w,h)
        if(r.width()<=0f||r.height()<=0f)return null
        return runCatching{
            val samples=ArrayList<Float>(15)
            for(x in 0..4)for(y in 0..2){
                val px=(clock.left+clock.width()*(x+.5f)/5f-r.left)/r.width()
                val py=(clock.top+clock.height()*(y+.5f)/3f-r.top)/r.height()
                val c=proxy.getPixel((px*proxy.width).toInt().coerceIn(0,proxy.width-1),(py*proxy.height).toInt().coerceIn(0,proxy.height-1))
                samples.add((Color.red(c)*.2126f+Color.green(c)*.7152f+Color.blue(c)*.0722f)/255f)
            }
            samples.sort();samples[samples.size/2]
        }.getOrNull()
    }
    // [BARU] One set of supported face and ink choices for preview and Apply.
    data class Preset(val name:String,val style:String,val material:String,val weight:Int,val accent:Int){
        val gradient:Boolean get()=material=="gradient"
    }
    val presets=listOf(
        Preset("Chrome Monument","SAM_01","metallic",800,0xffbcc8dd.toInt()),
        Preset("Aurora Duo","SAM_02","gradient",500,0xffb7dcff.toInt()),
        Preset("Editorial Halo","SAM_01","outline",400,0xffdfc393.toInt()),
        Preset("Satin Outline","SAM_10","outline",650,0xffb9c8de.toInt()), // [BARU] Studio-only shapes.
        Preset("Asymmetric Ink","SAM_11","solid",600,0xffb5d8f2.toInt()), // [BARU]
        Preset("Crystal Portrait","SAM_03","gradient",600,0xffc9d8ee.toInt())
    )
    // [BARU] Preview uses a private configuration; applying remains an explicit action.
    private class MaterialPreview(
        a:Activity, private val item:Preset, private val artwork:DepthStore.Layers?
    ):View(a){
        private val renderer=DepthRenderer()
        private val style=MultiStyleDepthClockView.ClockStyle.valueOf(item.style)
        private val config=ClockConfig.read(a,style).copy(
            weight=item.weight,accent=item.accent,materialOverride=item.material,
            gradient=item.gradient,dualTone=false) // [BARU] Ignore previous ink settings.
        init{
            contentDescription=item.name+" • "+IntelligentStudio.t(a,"Pratonton jam","Clock preview")
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            if(width<=0||height<=0)return
            val metrics=context.resources.displayMetrics
            val w=360f*metrics.density
            val h=w*(metrics.heightPixels.toFloat()/metrics.widthPixels.coerceAtLeast(1)).coerceIn(1.65f,2.5f)
            val scale=minOf(width/w,height/h)
            canvas.drawColor(0xff10131b.toInt())
            canvas.save()
            try{
                canvas.translate((width-w*scale)/2f,(height-h*scale)/2f)
                canvas.scale(scale,scale);canvas.clipRect(0f,0f,w,h)
                renderer.render(canvas,context,artwork,w.toInt(),h.toInt(),
                    sampleStyle=style,animateClock=false,sampleClockConfig=config)
            }finally{canvas.restore()}
        }
    }

    // [BARU] Six real rendered thumbnails and a larger wallpaper/depth preview before Apply.
    fun show(a:Activity,artwork:DepthStore.Layers?=null,changed:()->Unit){
        val p=DepthStore.prefs(a)
        fun dp(n:Int)=StudioSettingsUi.dp(a,n)
        fun tr(ms:String,en:String)=IntelligentStudio.t(a,ms,en)
        fun label(value:String,size:Float)=TextView(a).apply{
            text=value;textSize=size;setTextColor(0xfff5f2eb.toInt())
        }
        fun surface(selected:Boolean)=GradientDrawable().apply{
            setColor(0xff191b22.toInt());cornerRadius=dp(14).toFloat()
            setStroke(dp(if(selected)2 else 1),if(selected)0xffdfc393.toInt() else 0xff33343b.toInt())
        }
        val root=LinearLayout(a).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(16))
        }
        root.addView(label(tr("Lihat keenam-enam rupa jam. Tekan kad untuk pratonton wallpaper sebenar sebelum guna.",
            "Compare all six clock looks. Tap a card to preview your wallpaper before applying."),13f))
        val dialog=AlertDialog.Builder(a).setTitle(tr("Material jam Studio","Studio clock materials"))
            .setView(ScrollView(a).apply{addView(root)})
            .setNegativeButton(android.R.string.cancel,null).create()
        val collection=StudioSettingsUi.section(root,tr("Koleksi material","Material collection"))
        for(pair in presets.chunked(2)){
            val row=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.TOP}
            collection.addView(row,LinearLayout.LayoutParams(-1,-2))
            for(item in pair){
                val active=MultiStyleDepthClockView.style(p).name==item.style&&p.getString("master_material",null)==item.material&&
                    !p.getBoolean("master_dual_tone",false)&&p.getBoolean("master_gradient",false)==item.gradient&&
                    p.getInt("master_weight",0)==item.weight&&p.getInt("master_accent",0xffdfc393.toInt())==item.accent // [BARU]
                val tile=LinearLayout(a).apply{
                    orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL
                    background=surface(active);setPadding(dp(5),dp(5),dp(5),dp(9))
                    isClickable=true;isFocusable=true
                    contentDescription=item.name+" • "+tr("Buka pratonton","Open preview")
                }
                row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(4),dp(3),dp(4))})
                tile.addView(MaterialPreview(a,item,null),LinearLayout.LayoutParams(-1,dp(158)))
                tile.addView(label(item.name,13f).apply{gravity=Gravity.CENTER;minHeight=dp(42)},LinearLayout.LayoutParams(-1,-2))
                tile.addView(label(if(active)tr("Sedang digunakan","Applied") else tr("Pratonton ›","Preview ›"),11f).apply{
                    gravity=Gravity.CENTER;setTextColor(0xffdfc393.toInt())
                })
                tile.setOnClickListener{
                    it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val detail=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(10))}
                    detail.addView(label(if(artwork!=null)tr("Wallpaper dan depth effect semasa","Current wallpaper and depth effect")
                        else tr("Latar contoh — tiada wallpaper tersimpan","Sample background — no saved wallpaper"),12f))
                    val previewHeight=(a.resources.displayMetrics.heightPixels/a.resources.displayMetrics.density*.52f).toInt().coerceIn(180,420)
                    detail.addView(MaterialPreview(a,item,artwork),LinearLayout.LayoutParams(-1,dp(previewHeight)).apply{topMargin=dp(8)})
                    detail.addView(label(tr("Tetapan kekal sehingga anda tekan Guna.","Settings stay unchanged until you tap Apply."),12f).apply{setPadding(0,dp(8),0,0)})
                    AlertDialog.Builder(a).setTitle(item.name).setView(detail)
                        .setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(tr("Guna","Apply")){_,_->
                            p.edit().putString("clock_style",item.style).putString("master_material",item.material)
                                .putBoolean("master_gradient",item.gradient).putBoolean("master_dual_tone",false) // [BARU]
                                .remove("optical_previous_material")
                                .putInt("master_weight",item.weight).putInt("master_accent",item.accent).apply()
                            dialog.dismiss();changed()
                        }.show()
                }
            }
        }
        dialog.show()
    }
}
