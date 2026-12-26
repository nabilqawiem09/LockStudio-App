package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.PowerManager
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

// [BARU] Original LockStudio upgrade policies. Independent of Android APIs for JVM tests.
internal object StudioV16Policy {
    private val privateWidgets=setOf("calendar","reminder","signature","photo","photo_fixed","stack","glass_rect","glass_inline")
    fun notificationDots(manual:Boolean,adaptive:Boolean,widthDp:Int,heightDp:Int):Boolean =
        manual || (adaptive && widthDp>0 && heightDp>0 && (widthDp<350 || heightDp<650))
    // Never override the operating system's right to suppress notifications.
    fun notificationPolicy(systemPolicy:Int,appOnly:Boolean):Int =
        if(systemPolicy !in 1..2) 0 else if(appOnly) 3 else systemPolicy
    fun widgetIds(ids:List<String>,hidePersonal:Boolean):List<String> =
        ids // [BARU] Keep slots visible; mask data rather than dropping the card.
    fun maskWidget(id:String,hidePersonal:Boolean)=hidePersonal&&id in privateWidgets
    fun depthOffset(value:Float,margin:Float,intensity:Int):Float {
        if(!value.isFinite()||!margin.isFinite()||margin<=0f)return 0f
        return (value.coerceIn(-2f*margin,2f*margin)*intensity.coerceIn(0,100)/100f)
            .coerceIn(-2f*margin,2f*margin)
    }
    fun progress(position:Long,duration:Long):Float? =
        if(position<0L||duration<=0L)null else (position.toDouble()/duration).coerceIn(0.0,1.0).toFloat()
    fun pauseRetention(seconds:Int)=seconds.coerceIn(0,60)*1000L
    // [BARU] One finite clock budget for classic cards, transparent widgets and previews.
    fun widgetClockLimit(height:Float,normal:Float,count:Int):Float {
        if(!height.isFinite()||!normal.isFinite()||height<=0f||normal<=0f)return 0f
        val safeNormal=normal.coerceAtMost(height)
        if(count<=0)return safeNormal
        val fraction=when{count>=13->.25f;count>=9->.29f;count>=5->.34f;count>=3->.37f;else->.43f}
        return minOf(safeNormal,height*fraction)
    }
    // [BARU] A conversation or stack must open the reader, never launch from its header.
    fun notificationTapExpands(chat:Boolean,messageCount:Int,stackCount:Int)=
        chat||messageCount>1||stackCount>1
    // [BARU] Only notification-supplied lines; preserve order and repeated messages.
    fun notificationInboxLines(lines:List<String>):List<String> =
        lines.filter{it.isNotBlank()}.takeLast(25).map{if(it.length>2000)it.take(2000)+"…" else it}
    fun canAnimate(followSaver:Boolean,saver:Boolean)=!followSaver||!saver
    fun seconds(requested:Boolean,followSaver:Boolean,saver:Boolean)=requested&&canAnimate(followSaver,saver)
}

// [BARU] Shared live/editor preferences, with no permission grants or keyguard changes.
internal object StudioV16 {
    fun dots(c:Context):Boolean {
        val p=DepthStore.prefs(c)
        val config=c.resources.configuration
        return StudioV16Policy.notificationDots(p.getBoolean("notification_dot_mode",false),
            p.getBoolean("v16_adaptive_density",true),config.screenWidthDp,config.screenHeightDp)
    }
    fun strictNotifications(c:Context)=DepthStore.prefs(c).getBoolean("v16_private_notifications",false)
    fun hidePersonalWidgets(c:Context)=DepthStore.prefs(c).getBoolean("v16_private_widgets",false)
    fun widgetIds(c:Context,ids:List<String>)=StudioV16Policy.widgetIds(ids,hidePersonalWidgets(c))
    // [BARU] Calendar has its own explicit lockscreen title consent.
    fun maskWidget(c:Context,id:String)=id!="calendar"&&StudioV16Policy.maskWidget(id,hidePersonalWidgets(c))
    fun preferCharging(c:Context)=DepthStore.prefs(c).getBoolean("v16_charge_priority",false)
    fun privateMedia(c:Context)=DepthStore.prefs(c).getBoolean("v16_private_media",false)
    fun clearance(c:Context)=DepthStore.prefs(c).getInt("v16_accessory_clearance",0).coerceIn(0,24).toFloat()
    fun depthMotion(c:Context)=DepthStore.prefs(c).getInt("v16_depth_motion",100).coerceIn(0,100)
    fun pauseRetention(c:Context)=StudioV16Policy.pauseRetention(DepthStore.prefs(c).getInt("v16_pause_seconds",30))
    private fun saver(c:Context)=c.getSystemService(PowerManager::class.java)?.isPowerSaveMode==true
    fun powerMotion(c:Context)=StudioV16Policy.canAnimate(DepthStore.prefs(c).getBoolean("v16_respect_saver",true),saver(c))
    fun seconds(c:Context)=StudioV16Policy.seconds(DepthStore.prefs(c).getBoolean("master_seconds",false),
        DepthStore.prefs(c).getBoolean("v16_respect_saver",true),saver(c))
    private fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en

    // [BARU] Accessible, transactional controls; cancel leaves the existing configuration unchanged.
    fun show(a:Activity,changed:()->Unit){
        if(!LockNotificationService.unlocked(a))return
        val p=DepthStore.prefs(a)
        val density=a.resources.displayMetrics.density
        fun dp(n:Int)=(n*density).toInt()
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(16))}
        val scroll=ScrollView(a).apply{addView(root)}
        val saves=mutableListOf<(android.content.SharedPreferences.Editor)->Unit>()
        var card=root
        fun heading(ms:String,en:String,detailMs:String,detailEn:String){
            card=StudioSettingsUi.section(root,t(a,ms,en))
            card.addView(FlowUi.bare(TextView(a).apply{text=t(a,detailMs,detailEn);textSize=13f;setTextColor(FlowUi.muted(a));setPadding(0,0,0,dp(10))}))
        }
        fun toggle(ms:String,en:String,key:String,default:Boolean){
            val view=Switch(a).apply{text=t(a,ms,en);isChecked=p.getBoolean(key,default);minimumHeight=dp(48)}
            card.addView(view)
            saves.add{it.putBoolean(key,view.isChecked)}
        }
        fun choice(ms:String,en:String,key:String,values:IntArray,labels:Array<String>,default:Int){
            card.addView(FlowUi.start(TextView(a).apply{text=t(a,ms,en);textSize=15f;setTextColor(FlowUi.ink(a));setPadding(0,dp(12),0,0)}))
            val spinner=Spinner(a)
            spinner.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,labels)
            spinner.setSelection(values.indexOf(p.getInt(key,default)).coerceAtLeast(0))
            card.addView(spinner,LinearLayout.LayoutParams(-1,dp(56)).apply{topMargin=dp(4);bottomMargin=dp(8)})
            saves.add{it.putInt(key,values[spinner.selectedItemPosition.coerceIn(0,values.lastIndex)])}
        }
        heading("Jam Meridian","Meridian clock","Jam Meridian baharu tersedia dalam galeri. Ikut format dan zon masa Android tanpa mengubah zon tersimpan.","Meridian is in the gallery. Follow Android time format and timezone without overwriting saved choices.")
        toggle("Ikut masa sistem","Follow system clock","v16_system_clock",false)
        heading("Now Bar 2.0","Now Bar 2.0","Aktiviti sebenar daripada sistem dan notifikasi yang dibenarkan.","Real system activities and permitted notifications.")
        for((id,names) in listOf("media" to ("Muzik" to "Music"),"charging" to ("Pengecasan" to "Charging"),"focus" to ("Fokus" to "Focus"),"countdown" to ("Kira detik" to "Countdown"),"external_timer" to ("Pemasa aplikasi" to "App timer"),"navigation" to ("Navigasi" to "Navigation"),"call" to ("Panggilan" to "Call"),"recording" to ("Rakaman" to "Recording"),"alarm" to ("Penggera" to "Alarm"),"dnd" to ("Jangan ganggu" to "Do not disturb"))){
            toggle(names.first,names.second,"now_activity_"+id,true)
        }
        toggle("Now Bar sentiasa kelihatan","Always show Now Bar","now_bar_always",false) // [BARU]
        toggle("Utamakan pengecasan","Prioritize charging","v16_charge_priority",false)
        toggle("Sembunyikan tajuk media","Hide media title","v16_private_media",false)
        choice("Simpan kawalan selepas jeda","Keep controls after pause","v16_pause_seconds",intArrayOf(0,15,30,60),
            arrayOf("0 s","15 s","30 s","60 s"),30)
        // [BARU] Notification Studio is the single owner of preview and identity-only privacy controls.
        heading("Studio Depth","Depth Studio","Keamatan gerakan bagi wallpaper Spatial sedia ada. Tidak mengubah topeng atau gambar asal.","Motion intensity for existing Spatial wallpapers. Original image and matte are unchanged.")
        choice("Gerakan lapisan","Layer motion","v16_depth_motion",intArrayOf(0,25,50,75,100),
            arrayOf("0%","25%","50%","75%","100%"),100)
        heading("Widget sebenar","Live widgets","Widget peranti dan sambungan menggunakan data Android sebenar. Sembunyikan kandungan peribadi tanpa memadam pilihan.","Device and connectivity widgets use Android data. Hide personal content without removing selections.")
        toggle("Sembunyikan kandungan widget peribadi","Hide personal widget content","v16_private_widgets",false)
        heading("Sistem & susun atur","System & layout","Pengesahan kekal milik Android. Gerakan dan saat boleh berhenti apabila Battery Saver aktif.","Authentication remains Android's. Motion and seconds can pause in Battery Saver.")
        toggle("Hormati Battery Saver","Respect Battery Saver","v16_respect_saver",true)
        toggle("Ikon notifikasi pada skrin sempit","Notification icons on compact displays","v16_adaptive_density",true)
        choice("Ruang tambahan sebelum pengesahan","Extra clearance above authentication","v16_accessory_clearance",intArrayOf(0,12,24),
            arrayOf("0 dp","12 dp","24 dp"),0)
        AlertDialog.Builder(a).setTitle(t(a,"Studio V16 · kawalan langsung","Studio V16 · live controls"))
            .setView(scroll).setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(t(a,"Simpan","Save")){_,_->p.edit().also{e->saves.forEach{it(e)}}.apply();changed()}
            .show()
    }
}
