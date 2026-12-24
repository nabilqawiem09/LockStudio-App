package com.lockstudio.depth

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast

// [BARU] One entry point for all implemented optional widget permissions.
// No automatic system consent, no broad storage access, no unrelated privileges.
internal object WidgetAccess {
    const val RUNTIME_REQUEST=1430
    const val LISTENER_REQUEST=1431
    private fun runtime():List<String> = listOf(Manifest.permission.READ_CALENDAR,Manifest.permission.ACCESS_COARSE_LOCATION)+
        if(Build.VERSION.SDK_INT>=29)listOf(Manifest.permission.ACTIVITY_RECOGNITION) else emptyList()
    private fun has(a:Activity,p:String)=a.checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    private fun listener(a:Activity)=a.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(a,LockNotificationService::class.java))
    private fun text(a:Activity,ms:String,en:String)=if(StudioLocale.ms(a))ms else en
    fun title(a:Activity)=text(a,"BENARKAN SEMUA WIDGET","ALLOW ALL WIDGETS")
    fun status(a:Activity):String{
        val total=runtime().size+1
        val count=runtime().count{has(a,it)}+if(listener(a))1 else 0
        // [BARU] Report individual grants rather than implying every widget has data.
        val ready=runtime().all{has(a,it)}&&listener(a)
        val missing=mutableListOf<String>()
        if(!has(a,Manifest.permission.READ_CALENDAR))missing.add(text(a,"Kalendar","Calendar"))
        if(!has(a,Manifest.permission.ACCESS_COARSE_LOCATION))missing.add(text(a,"Lokasi","Location"))
        if(Build.VERSION.SDK_INT>=29&&!has(a,Manifest.permission.ACTIVITY_RECOGNITION))missing.add(text(a,"Langkah","Steps"))
        if(!listener(a))missing.add(text(a,"Media","Media"))
        return if(ready)text(a,"Akses Android lengkap ($count/$total) • Data ikut sumber sebenar","Android access granted ($count/$total) • Data depends on its source")
            else text(a,"Akses $count/$total • Belum dibenarkan: ","Access $count/$total • Missing: ")+missing.joinToString(", ")
    }
    fun start(a:Activity){
        if(a.isFinishing||a.isDestroyed||!LockNotificationService.unlocked(a))return
        // [BARU] Already granted and opted in: no repeated setup dialog.
        // [BARU] After the first explicit weather consent, request only missing Android grants.
        if(DepthStore.prefs(a).getBoolean("smart_auto_weather",false)){requestMissing(a);return}
        AlertDialog.Builder(a).setTitle(title(a))
            .setMessage(text(a,
                "Benarkan kalendar, sensor langkah, lokasi anggaran dan Notification Access untuk muzik sekali sahaja. Cuaca dikemas kini automatik: koordinat anggaran (atau lokasi manual yang disimpan) dihantar kepada Open-Meteo. Tiada akses lokasi latar belakang. Widget pilihan kekal seperti asal; foto boleh menggunakan wallpaper semasa. Widget tanpa data memaparkan status sehingga sumber tersedia.",
                "Grant calendar, step sensor, approximate location and Notification Access for music once. Weather refreshes automatically: approximate coordinates (or saved manual coordinates) are sent to Open-Meteo. No background location access. Selected widgets are preserved; photos can use the current wallpaper. Widgets without a supported real source are hidden automatically."))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(text(a,"Teruskan","Continue")){_,_->
                // [BARU] Explicit consent to automatic weather network refresh.
                DepthStore.prefs(a).edit().putBoolean("smart_auto_weather",true).apply()
                requestMissing(a)
            }.show()
    }
    // [BARU] No configuration dialog once opted in; system consent is still required.
    private fun requestMissing(a:Activity){
        val missing=runtime().filterNot{has(a,it)}
        if(missing.isNotEmpty())a.requestPermissions(missing.toTypedArray(),RUNTIME_REQUEST)
        else next(a)
    }
    fun onPermissions(a:Activity,requestCode:Int):Boolean{
        if(requestCode!=RUNTIME_REQUEST)return false
        if(!a.isFinishing&&!a.isDestroyed&&LockNotificationService.unlocked(a))next(a)
        return true
    }
    private fun next(a:Activity){
        if(listener(a)){finish(a);return}
        try{a.startActivityForResult(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),LISTENER_REQUEST)}
        catch(_:Exception){finish(a)}
    }
    fun onResult(a:Activity,requestCode:Int):Boolean{
        if(requestCode!=LISTENER_REQUEST)return false
        if(!a.isFinishing&&!a.isDestroyed)finish(a)
        return true
    }
    private fun finish(a:Activity){
        if(listener(a))DepthStore.prefs(a).edit().putBoolean("smart_music_allowed",true).apply()
        // [BARU] Populate data immediately; no second widget configuration screen.
        WidgetAutoData.refreshFromStudio(a,forceLocation=true)
        val all=runtime().all{has(a,it)}&&listener(a)
        val message=if(all)text(a,"Semua akses widget yang disokong dibenarkan.","All supported widget permissions granted.")
            else status(a)+"\n"+text(a,"Akses yang ditolak kekal dimatikan. Ubah dalam tetapan Android jika perlu.","Denied access stays off. Change it in Android settings if needed.")
        Toast.makeText(a,message,Toast.LENGTH_LONG).show()
    }
}
