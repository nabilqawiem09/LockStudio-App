package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateFormat
import java.time.ZoneId
import java.util.Locale

// [BARU] Validated configuration over the existing compatible preference store.
internal data class ClockConfig(
    val preset: MultiStyleDepthClockView.ClockStyle,
    val theme: String, val font: String, val weight: Int, val width: Float,
    val size: Float, val tracking: Float, val spacing: Float,
    val x: Float, val y: Float, val stretch: Float, val rotation: Float,
    val color: Int, val accent: Int, val adaptiveColor: Boolean, val gradient: Boolean,
    val glassOpacity: Float, val glassBlur: Float, val refraction: Float, val highlight: Float,
    val glass: Boolean, val shadow: Boolean, val depth: Boolean, val depthStrength: Float,
    val showDate: Boolean, val showSeconds: Boolean, val is24: Boolean,
    val primaryZone: ZoneId, val secondaryZone: ZoneId,
    val title: String, val subtitle: String, val edition: String, val signature: String,
    val animation: String, val speed: Float, val motion: Boolean, val lowPower: Boolean,
    val previewCustomTitle:String?=null,
    val dualTone:Boolean=false,val hourColor:Int=Color.WHITE,val minuteColor:Int=0xffdfc393.toInt(),
    val magazineFont:String="preset",val magazineScale:Float=1f,val signatureScale:Float=1f, // [BARU]
    val materialOverride:String?=null, // [BARU] Isolated material preview; never persisted.
    val layout:LockLayout=LockLayout.ORBIT, // [BARU] Shared layout.
    val quiet:Int?=null // Date and small text when the colours come from the wallpaper.
) {
    /** The same clock in the colours of the wallpaper. */
    fun colouredBy(palette:PaletteColours)=copy(theme="auto",adaptiveColor=false,color=palette.clock,accent=palette.clockAccent,
        hourColor=palette.clock,minuteColor=palette.clockAccent,quiet=palette.clockQuiet)
    companion object {
        val fonts=listOf("preset","sans-serif","sans-serif-medium","sans-serif-light",
            "sans-serif-thin","sans-serif-condensed","sans-serif-black","serif","monospace","cursive")
        val motions=listOf("none","fade","spring","flip","roll","morph","shimmer","breathe")
        fun read(context: Context, style: MultiStyleDepthClockView.ClockStyle?=null, themeOverride:String?=null):ClockConfig {
            val p=DepthStore.prefs(context)
            fun str(key:String,default:String,max:Int=80)=p.getString(key,default).orEmpty().take(max)
            fun n(key:String,default:Int,lo:Int,hi:Int)=p.getInt(key,default).coerceIn(lo,hi)
            fun zone(key:String,default:String)=runCatching { ZoneId.of(str(key,default)) }.getOrDefault(ZoneId.systemDefault())
            val preset=style?.let{MultiStyleDepthClockView.ClockStyle.restored(it.name)}?:MultiStyleDepthClockView.style(p) // [BARU] Same rule for previews and committed profiles.
            val format=str("format","system")
            val theme=(themeOverride?:str("clock_theme","auto")).takeIf{it in listOf("dark","light","auto")} ?: "auto"
            return ClockConfig(preset,theme,str("master_font","preset").takeIf{it in fonts}?:"preset",
                n("master_weight",0,0,900), n("master_width",100,50,150)/100f,
                n("size",100,50,150)/100f,n("master_tracking",0,-2,14)/100f,
                n("master_spacing",100,80,150)/100f,
                n("position_x",50,10,90)/100f,n("position",27,12,80)/100f,
                n("clock_stretch",125,60,600)/100f,n("master_rotation",0,-15,15).toFloat(),
                p.getInt("color",Color.WHITE),p.getInt("master_accent",0xffdfc393.toInt()),
                p.getBoolean("master_auto_color",true),p.getBoolean("master_gradient",false),
                n("master_glass",35,10,90)/100f,n("master_blur",16,0,30).toFloat(),
                n("master_refraction",12,0,25)/100f,n("master_highlight",25,0,70)/100f,
                false,p.getBoolean("master_shadow",true), // [BARU] Matte clock faces.
                p.getBoolean("depth",true),n("master_depth",100,0,100)/100f,
                p.getBoolean("date",true),StudioV16.seconds(context), // [BARU] Stop seconds during system Battery Saver.
                if(p.getBoolean("v16_system_clock",false))DateFormat.is24HourFormat(context) else format=="24"||(format=="system"&&DateFormat.is24HourFormat(context)),
                if(p.getBoolean("v16_system_clock",false))ZoneId.systemDefault() else zone("primary_zone",ZoneId.systemDefault().id),zone("secondary_zone","Europe/London"),
                str("magazine_title","THE MAGAZINE",36),str("magazine_subtitle","A MOMENT IN TIME",50),
                str("magazine_edition","01",12),str("signature_text","Your Name",36),
                str("master_motion",if(preset.name.startsWith("XM_"))"morph" else if(preset==MultiStyleDepthClockView.ClockStyle.SAM_12)"roll" else "none").takeIf{it in motions}?:"none",
                n("master_speed",100,50,200)/100f,p.getBoolean("master_animate",true)&&StudioV16.powerMotion(context),p.getBoolean("master_low_power",false)||!StudioV16.powerMotion(context),
                dualTone=p.getBoolean("master_dual_tone",false),hourColor=p.getInt("master_hour_color",Color.WHITE),minuteColor=p.getInt("master_minute_color",0xffdfc393.toInt()),
                magazineFont=str("magazine_font","preset").takeIf{it in fonts}?:"preset",magazineScale=n("magazine_scale",100,60,140)/100f,signatureScale=n("signature_scale",100,60,140)/100f,layout=LockLayout.parse(p.getString(LockLayout.KEY,null)))
        }
    }
}

// [BARU] Use a single gradient across stacked hours and minutes, excluding the date.
internal object ClockGradient {
    // [BARU] A semantic hour/minute pair shares one allocation-space gradient.
    // This prevents the colour ramp restarting on the second glyph, including
    // offset, side-by-side and Magazine/Adaptive Tall clock faces.
    data class Span(val top:Float,val bottom:Float)
    fun dateBand(showDate:Boolean,height:Float,width:Float)=
        if(showDate&&height.isFinite()&&width.isFinite())minOf(height.coerceAtLeast(0f)*.21f,width.coerceAtLeast(0f)*.067f) else 0f

    fun span(sharedPair:Boolean,showDate:Boolean,safeTop:Float,safeBottom:Float,width:Float,
             glyphTop:Float,glyphBottom:Float):Span {
        if(!sharedPair||!safeTop.isFinite()||!safeBottom.isFinite()||safeBottom<=safeTop)
            return Span(glyphTop,glyphBottom)
        val top=safeTop+dateBand(showDate,safeBottom-safeTop,width)
        return if(top.isFinite()&&top<safeBottom)Span(top,safeBottom) else Span(glyphTop,glyphBottom)
    }

    fun endColor(explicit:Boolean,chosen:Int,base:Int,accent:Int,primary:Int)=
        if(explicit)chosen else if(base==accent)primary else accent
    // [BARU] An explicitly selected gradient must not be hidden by a stale Dual Tone switch.
    fun useDualTone(enabled:Boolean,explicitGradient:Boolean)=enabled&&!explicitGradient
}

// [BARU] Optical is a reversible material choice, never a geometry preset.
internal object OpticalGlassControl {
    private const val MATERIAL="master_material"
    private const val PREVIOUS="optical_previous_material"
    private val nonOptical=setOf("preset","solid","glass","outline","gradient","frosted","diffusion","metallic","ribbon")+ClockMaterials.added // [BARU]
    private fun presetOptical(p:SharedPreferences)=MultiStyleDepthClockView.style(p)==MultiStyleDepthClockView.ClockStyle.IOS_13&&p.getBoolean("glass_clock",true)
    fun active(material:String,presetUsesOptical:Boolean)=material=="optical"||(material=="preset"&&presetUsesOptical)
    fun enabled(p:SharedPreferences)=active(p.getString(MATERIAL,"preset").orEmpty(),presetOptical(p))
    fun restored(previous:String?,presetUsesOptical:Boolean):String {
        val candidate=previous?.takeIf{it in nonOptical}?:"preset"
        return if(active(candidate,presetUsesOptical))"solid" else candidate
    }
    fun setEnabled(p:SharedPreferences,on:Boolean){
        val current=p.getString(MATERIAL,"preset").orEmpty()
        val edit=p.edit()
        if(on){
            if(current!="optical")edit.putString(PREVIOUS,current.takeIf{it in nonOptical}?:"preset")
            edit.putString(MATERIAL,"optical")
        }else if(enabled(p)){
            edit.putString(MATERIAL,restored(p.getString(PREVIOUS,null),presetOptical(p))).remove(PREVIOUS)
        }
        edit.apply()
    }
    fun select(p:SharedPreferences,material:String){
        if(material=="optical"){setEnabled(p,true);return}
        if(material in nonOptical)p.edit().putBoolean("master_gradient",material=="gradient").putBoolean("master_dual_tone",false).putString(MATERIAL,material).remove(PREVIOUS).apply()
    }
}

internal object ClockPresets {
    fun favorites(p:SharedPreferences)=p.getStringSet("master_favorites",emptySet()).orEmpty().toSet()
    fun favorite(p:SharedPreferences,id:String) {
        val set=favorites(p).toMutableSet()
        if(!set.add(id)) set.remove(id)
        p.edit().putStringSet("master_favorites",set).apply()
    }
    // Only clock settings are exported/restored. No private notification data.
    // [BARU] Keep the independent regular fit switch in presets, undo and redo.
    private val regularFit=ClockFitPolicy.key(false)
    internal val keys=setOf(DigitLooks.KEY,"clock_opacity",regularFit,"magazine_auto_fit","master_dual_tone","master_hour_color","master_minute_color","magazine_font","magazine_scale","signature_scale","hyper_depth_policy","xmorph_tilt_x","xmorph_tilt_y","xmorph_compact","clock_style","clock_theme","position","position_x","size","clock_stretch","clock_curve","adaptive_auto_height",
        "color","date","format","depth","depth_mode","smart_depth_protection","glass_clock","master_font","master_weight","master_width", // [BARU]
        "master_tracking","master_spacing","master_rotation","master_auto_color","master_gradient","master_accent","master_material","optical_previous_material", // [BARU] Restore toggle history with Undo and presets.
        "master_glass","master_blur","master_refraction","master_highlight","master_shadow","master_depth",
        "master_seconds","primary_zone","secondary_zone","magazine_title","magazine_subtitle","magazine_edition",
        "signature_text","master_motion","master_speed","master_animate","master_low_power","custom_date",
        "custom_analog","custom_battery","custom_text","custom_zone","custom_title","custom_rotation","custom_scale","master_layers","master_parallax","master_parallax_strength","master_dissolve","gif_builtin","gif_play","gif_overlay_enabled","gif_previous_clock",GlassNumerals.KEY)+AquaticPolicy.booleanKeys+AquaticPolicy.intKeys // [BARU]
    fun snapshot(p:SharedPreferences):String {
        val out=org.json.JSONObject()
        for((k,v) in p.all) if(k in keys && (v is String||v is Boolean||v is Int)) out.put(k,v)
        // [BARU] Materialize every implicit Auto Fit default so presets and
        // undo/redo retain Standard, Magazine and Adaptive Tall independently.
        for(mode in MultiStyleDepthClockView.DepthMode.entries){
            val fit=ClockFitPolicy.key(mode)
            out.put(fit,p.getBoolean(fit,true))
        }
        return out.toString()
    }
    // [BARU] Reject wrong preference types and unknown enum values before writing anything.
    private val stringKeys=setOf(DigitLooks.KEY,"magazine_font","hyper_depth_policy","clock_style","clock_theme","format","depth_mode","master_font","primary_zone","secondary_zone",
        "magazine_title","magazine_subtitle","magazine_edition","signature_text","master_motion","custom_title","master_layers","master_material","optical_previous_material","gif_builtin","gif_previous_clock",GlassNumerals.KEY)
    private val booleanKeys=setOf(regularFit,"magazine_auto_fit","master_dual_tone","adaptive_auto_height","xmorph_compact","date","depth","smart_depth_protection","glass_clock","master_auto_color","master_gradient","master_shadow","master_seconds",
        "master_animate","master_low_power","custom_date","custom_analog","custom_battery","custom_text","custom_zone","master_parallax","master_dissolve","gif_play","gif_overlay_enabled")+AquaticPolicy.booleanKeys // [BARU]
    fun restore(p:SharedPreferences,raw:String):Boolean=try {
        require(raw.length<24000) // [BARU] Room for the changes to single digits.
        val json=org.json.JSONObject(raw)
        require(json.keys().asSequence().all { it in keys })
        val e=p.edit()
        for(k in keys) {
            // [BARU] Earlier exports may omit one or more mode-specific fit
            // switches. Preserve those choices instead of silently enabling them.
            if(!json.has(k)) { if(!ClockFitPolicy.preserveWhenMissing(k))e.remove(k); continue }
            val v=json.get(k)
            when {
                k in stringKeys -> {
                    require(v is String && v.length<=(if(k==FreeClockLayers.KEY)12000 else if(k==DigitLooks.KEY)6000 else 100))
                    when(k) {
                        "clock_style","gif_previous_clock" -> require(MultiStyleDepthClockView.ClockStyle.entries.any { it.name==v })
                        "clock_theme" -> require(v in listOf("dark","light","auto"))
                        "format" -> require(v in listOf("system","12","24"))
                        "depth_mode" -> require(MultiStyleDepthClockView.DepthMode.entries.any { it.name==v })
                        "master_font","magazine_font" -> require(v in ClockConfig.fonts)
                        "master_motion" -> require(v in ClockConfig.motions)
                        "master_material" -> require(v in listOf("preset","solid","glass","outline","gradient","optical","frosted","diffusion","metallic","ribbon")+ClockMaterials.added)
                        "optical_previous_material" -> require(v in listOf("preset","solid","glass","outline","gradient","frosted","diffusion","metallic","ribbon")+ClockMaterials.added) // [BARU]
                        "hyper_depth_policy" -> require(v in listOf("hybrid","auto","strict")) // [BARU]
                        GlassNumerals.KEY -> require(v in GlassNumerals.choices) // [BARU]
                        "gif_builtin" -> require(v in MasterClockExtras.gifIds)
                        "primary_zone","secondary_zone" -> ZoneId.of(v)
                        FreeClockLayers.KEY -> FreeClockLayers.decode(v)
                        DigitLooks.KEY -> DigitLooks.parse(v) // [BARU]
                    }
                    e.putString(k,v)
                }
                k in booleanKeys -> { require(v is Boolean);e.putBoolean(k,v) }
                else -> { require(v is Int);e.putInt(k,v) }
            }
        }
        e.apply(); true
    } catch(_:Exception){ false }
    fun save(p:SharedPreferences,name:String) {
        val store=org.json.JSONObject(p.getString("master_presets","{}")?:"{}")
        if(store.length()<40 || store.has(name)) {
            store.put(name.take(40),snapshot(p)); p.edit().putString("master_presets",store.toString()).apply()
        }
    }
    fun saved(p:SharedPreferences):org.json.JSONObject=runCatching {
        org.json.JSONObject(p.getString("master_presets","{}")?:"{}")
    }.getOrDefault(org.json.JSONObject())
}
