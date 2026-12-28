package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import java.util.Locale

// [BARU] Local appearance checkpoint; never copies credentials, messages or permissions.
internal object IntelligentStudio {
    fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    fun motion(c:Context)=!SafeMode.reduced&&StudioV16.powerMotion(c)&&!DepthStore.prefs(c).getBoolean("studio_reduce_motion",false)&&
        android.animation.ValueAnimator.areAnimatorsEnabled()
    fun checkpoint(c:Context):Boolean=runCatching{
        c.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).edit()
            .putString("clock",ClockPresets.snapshot(DepthStore.prefs(c)))
            .putLong("time",System.currentTimeMillis()).commit()
    }.getOrDefault(false)
    fun restore(c:Context):Boolean{
        val raw=c.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).getString("clock",null)?:return false
        return ClockPresets.restore(DepthStore.prefs(c),raw)
    }
    fun recovery(a:Activity,changed:()->Unit){
        val p=DepthStore.prefs(a)
        val root=LinearLayout(a).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,16))
        }
        val status=TextView(a).apply{textSize=13f;setPadding(0,8,0,8)}
        fun update(){
            val at=a.getSharedPreferences("studio_appearance_checkpoint",Context.MODE_PRIVATE).getLong("time",0)
            status.text=t(a,"Sandaran tetapan jam: ","Clock settings checkpoint: ")+
                if(at==0L)t(a,"Tiada","None")else java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at))
        }
        root.addView(status);update()
        fun notify(ok:Boolean){android.widget.Toast.makeText(a,if(ok)t(a,"Selesai","Done")else t(a,"Tidak berjaya","Not completed"),android.widget.Toast.LENGTH_SHORT).show()}
        val backup=StudioSettingsUi.section(root,t(a,"Sandaran rupa jam","Clock appearance backup"))
        StudioSettingsUi.row(backup,t(a,"Simpan tetapan jam","Save clock settings")){notify(checkpoint(a));update()}
        StudioSettingsUi.row(backup,t(a,"Pulihkan tetapan jam","Restore clock settings")){
            AlertDialog.Builder(a).setMessage(t(a,"Pulihkan tetapan jam sahaja? Gambar, akses dan PIN Android tidak berubah.","Restore clock settings only? Photos, access and Android PIN stay unchanged."))
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->val ok=restore(a);notify(ok);if(ok)changed()}.show()
        }
        StudioSettingsUi.row(backup,t(a,"Backup semua dalam satu fail","Back up everything in one file")){a.startActivity(android.content.Intent(a,BackupActivity::class.java))} // [BARU]
        val repair=StudioSettingsUi.section(root,t(a,"Diagnostik & pemulihan","Diagnostics & recovery"))
        StudioSettingsUi.row(repair,t(a,"Semak dan pulihkan servis","Check and recover services")){BootRecovery.show(a)}
        StudioSettingsUi.row(repair,t(a,"Penjaga lockscreen","Lock screen guard")+"\n"+LockGuard.status(a)){LockGuard.show(a)}
        StudioSettingsUi.row(repair,t(a,"Mod selamat","Safe mode")+"\n"+SafeMode.status(a)){SafeMode.show(a,changed)}
        StudioSettingsUi.row(repair,t(a,"Kongsi laporan masalah","Share a problem report")){LockDiary.show(a)} // [BARU]
        StudioSettingsUi.row(repair,t(a,"Hidupkan semula Accessibility automatik","Switch accessibility back on automatically")){AccessGuard.show(a)} // [BARU]
        StudioSettingsUi.row(repair,t(a,"Laporan prestasi","Performance report")){
            AlertDialog.Builder(a).setMessage(LockPerformance.report(a)).setPositiveButton(android.R.string.ok,null).show()
        }
        StudioSettingsUi.row(repair,t(a,"Matikan LockStudio","Turn LockStudio off")){
            AlertDialog.Builder(a).setMessage(t(a,"Matikan paparan LockStudio sehingga dihidupkan semula dalam System? Skrin kunci Android kekal aktif.","Disable LockStudio until re-enabled in System? Android lockscreen stays active."))
                .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok){_,_->
                    p.edit().putBoolean("overlay_enabled",false).apply();changed();notify(true)
                }.show()
        }
        AlertDialog.Builder(a).setTitle(t(a,"Pusat pemulihan","Recovery center")).setView(ScrollView(a).apply{addView(root)})
            .setPositiveButton(android.R.string.ok,null).show()
    }
    // [BARU] A shortcut hub; preferences are still owned by the original settings.
    fun hub(a:Activity,targets:Map<String,Pair<Int,TextView>>,pages:List<ScrollView>,groups:Map<View,View>,
        navigate:(Int)->Unit,search:()->Unit){
        val root=LinearLayout(a).apply{
            orientation=LinearLayout.VERTICAL
            setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,18))
        }
        root.addView(TextView(a).apply{
            text=t(a,"Semua fungsi pintar, satu tempat. Tekan untuk pergi ke tetapan asal.","All smart features in one place. Tap to open the original setting.")
            textSize=13f;setTextColor(FlowUi.muted(a));setPadding(0,8,0,8)
        })
        val dialog=AlertDialog.Builder(a).setTitle("Intelligent Experience").setView(ScrollView(a).apply{addView(root)})
            .setPositiveButton(android.R.string.ok,null).create()
        fun section(ms:String,en:String)=StudioSettingsUi.section(root,t(a,ms,en))
        fun link(card:LinearLayout,key:String,ms:String,en:String,msPath:String,enPath:String,direct:Boolean=false){
            val (tab,control)=targets[key]?:return
            if(control.visibility!=View.VISIBLE)return // [BARU] Belongs to another depth mode.
            val value=if(control is android.widget.CompoundButton) " · "+if(control.isChecked)"ON" else "OFF" else ""
            StudioSettingsUi.row(card,t(a,ms,en)+value+"\n"+t(a,msPath,enPath)){
                dialog.dismiss()
                if(direct&&control.isEnabled)control.performClick()
                else reveal(pages,groups,navigate,tab,control)
            }.apply{maxLines=3}
        }
        val depth=section("Depth & susunan pintar","Depth & smart layout")
        link(depth,"smart_depth_protection","Perlindungan depth pintar","Smart depth protection","Edit · Depth & AI","Edit · Depth & AI")
        link(depth,"hyper_depth_policy","Polisi depth pintar","Smart depth policy","Edit · Depth & AI","Edit · Depth & AI")
        // [BARU] Open the shared switch with a truthful label for the currently active depth mode.
        val depthMode=MultiStyleDepthClockView.depthMode(DepthStore.prefs(a))
        link(depth,"active_clock_fit",ClockFitPolicy.label(depthMode,true),ClockFitPolicy.label(depthMode,false),"Edit · Depth & AI","Edit · Depth & AI")
        link(depth,"smart_layout","Susunan pintar","Smart layout","Edit · Depth & AI","Edit · Depth & AI")
        val clocks=section("Jam & tipografi","Clocks & typography")
        link(clocks,"fusion_templates","Koleksi material jam","Studio clock materials","Edit · Material jam","Edit · Clock material",true) // [BARU]
        link(clocks,"master_dual_tone","Dua warna jam dan minit","Dual-tone hours & minutes","Edit · Masa & warna","Edit · Time & color")
        link(clocks,"magazine_pro","Magazine Pro","Magazine Pro","Edit · Masa & warna","Edit · Time & color",true)
        val visual=section("Wallpaper & video","Wallpaper & video")
        link(visual,PhotoQuality.KEY,"Kualiti wallpaper","Wallpaper quality","Full HD, 2K atau 4K","Full HD, 2K or 4K",true)
        link(visual,"wallpaper_filters","Penapis wallpaper","Wallpaper Filter Studio","Studio · Wallpaper","Studio · Wallpaper",true)
        link(visual,"cinematic_video","Studio video depth","Cinematic Video Studio","Studio · Wallpaper","Studio · Wallpaper",true)
        link(visual,"focus_modes","Mod fokus","Focus modes","Studio · Wallpaper untuk setiap mod","Studio · A wallpaper for every mode",true)
        link(visual,"profiles","Profil, jadual & sejarah","Profiles, schedule & history","Studio · Profil wallpaper","Studio · Wallpaper profiles",true)
        val widgets=section("Widget & notifikasi","Widgets & notifications")
        link(widgets,NotificationStyle.KEY,"Gaya notifikasi","Notification style","Notifikasi · Mod & paparan","Notifications · Mode & appearance",true)
        link(widgets,"notification_animation_studio","Studio animasi notifikasi","Notification Animation Studio","Notifikasi · Animasi","Notifications · Animation",true)
        link(widgets,"smart_context_priority","Keutamaan widget pintar","Smart widget priority","Widget · Pengurusan widget","Widgets · Manage widgets")
        val motion=section("Animasi & prestasi","Motion & performance")
        link(motion,"studio_reduce_motion","Kurangkan gerakan","Reduce motion","Edit · Animasi jam","Edit · Clock animation")
        link(motion,"adaptive_performance","Prestasi adaptif","Adaptive performance","Sistem · Prestasi & bateri","System · Performance & battery")
        val tools=section("Editor & pemulihan","Editor & recovery")
        link(tools,"editor","Editor langsung & Grid","Live editor & Grid","Studio · Editor (toolbar Grid)","Studio · Editor (Grid toolbar)",true)
        link(tools,"boot_recovery_enabled","Pemulihan selepas restart","Auto Boot Recovery","Sistem · Privasi & pemulihan","System · Privacy & recovery")
        link(tools,"recovery","Sandaran, Safe Mode & diagnostik","Backup, Safe Mode & diagnostics","Sistem · Pusat pemulihan","System · Recovery center",true)
        val finder=section("Carian","Search")
        StudioSettingsUi.row(finder,t(a,"Cari semua tetapan","Find all settings")){dialog.dismiss();search()}
        dialog.show()
    }
    // [BARU] Shared navigation for search and the hub. Never toggles a setting.
    private fun reveal(pages:List<ScrollView>,groups:Map<View,View>,navigate:(Int)->Unit,tab:Int,target:TextView){
        if(tab !in pages.indices)return
        navigate(tab)
        var current:View?=target
        while(current!=null){
            val heading=groups[current]
            if(heading!=null&&current.visibility!=View.VISIBLE)heading.performClick()
            current=current.parent as? View
        }
        pages[tab].post{
            if(!target.isAttachedToWindow)return@post
            val rect=android.graphics.Rect(0,0,target.width,target.height)
            pages[tab].offsetDescendantRectToMyCoords(target,rect)
            pages[tab].smoothScrollTo(0,(rect.top-StudioSettingsUi.dp(target.context,12)).coerceAtLeast(0))
            target.announceForAccessibility(target.text)
        }
    }
    // Search the actual dashboard controls, not a duplicate preferences database.
    fun search(a:Activity,roots:List<LinearLayout>,pages:List<ScrollView>,groups:Map<View,View>,navigate:(Int)->Unit){
        data class Hit(val tab:Int,val control:TextView)
        val hits=mutableListOf<Hit>()
        fun collect(v:View,tab:Int){
            // [BARU] Collapsed groups stay searchable; settings of other depth modes do not.
            if(v.visibility!=View.VISIBLE&&v !in groups&&v !in roots)return
            if(v is Button&&v.text.isNotBlank())hits.add(Hit(tab,v))
            if(v is ViewGroup)for(i in 0 until v.childCount)collect(v.getChildAt(i),tab)
        }
        roots.forEachIndexed{i,root->collect(root,i)}
        val names=if(StudioLocale.ms(a))listOf("Studio","Jam","Edit","Notifikasi","Sistem","Widget")else listOf("Studio","Clocks","Edit","Notifications","System","Widgets")
        val layout=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,12))}
        val input=EditText(a).apply{hint=t(a,"Cari tetapan…","Search settings…");setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT}
        val scroll=ScrollView(a)
        val results=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(results);layout.addView(input);layout.addView(scroll,LinearLayout.LayoutParams(-1,StudioSettingsUi.dp(a,340)))
        val dialog=AlertDialog.Builder(a).setTitle(t(a,"Cari tetapan","Find settings")).setView(layout).setNegativeButton(android.R.string.cancel,null).create()
        fun fill(q:String){
            results.removeAllViews()
            val key=q.trim().lowercase(Locale.ROOT)
            if(key.isEmpty())return
            val found=hits.filter{it.control.text.toString().lowercase(Locale.ROOT).contains(key)}.take(60)
            if(found.isEmpty())results.addView(TextView(a).apply{text=t(a,"Tiada hasil","No results")})
            for(hit in found)StudioSettingsUi.row(results,hit.control.text.toString().replace("\n"," · ")+"\n"+names[hit.tab]){
                dialog.dismiss();reveal(pages,groups,navigate,hit.tab,hit.control)
            }
        }
        input.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){fill(s?.toString().orEmpty())}
            override fun afterTextChanged(s:Editable?){}
        })
        dialog.show()
    }
}
