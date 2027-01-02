package com.lockstudio.depth

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.*
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

// [BARU] Independent widget registry; never changes clock styles or settings.
// [BARU] Shared rules for the lock screen, editor and media controls.
internal object NowBarPolicy {
    // [BARU] A stale Pause tap must never resume a player paused elsewhere.
    fun canToggle(displayed:Int?,current:Int)=displayed==current&&
        (current==PlaybackState.STATE_PLAYING||current==PlaybackState.STATE_PAUSED)

    // [BARU] Recheck app visibility before reusing an album image.
    fun allowArt(enabled:Boolean,source:String?,hidden:Set<String>)=
        enabled && (source==null||LockAppPrivacy.visible(source,hidden))
    fun chargingPercent(plugged:Boolean,status:Int,level:Int,scale:Int):Int {
        if(!plugged || scale<=0 || level !in 0..scale)return -1
        if(status!=BatteryManager.BATTERY_STATUS_CHARGING && status!=BatteryManager.BATTERY_STATUS_FULL)return -1
        return (level*100L/scale).toInt()
    }

    // [BARU] Preview and live lockscreen choose the same single Now Bar source.
    enum class Content { MEDIA, CHARGING, NONE }
    fun content(mediaPlaying:Boolean,retainedPause:Boolean,chargingPercent:Int,preferCharging:Boolean=false):Content=when {
        preferCharging&&chargingPercent in 0..100->Content.CHARGING // [BARU] Explicit user priority.
        mediaPlaying||retainedPause->Content.MEDIA
        chargingPercent in 0..100->Content.CHARGING
        else->Content.NONE
    }
    // [BARU] The live surface must match preview's single-source decision.
    fun allowChargingSurface(mediaBarVisible:Boolean)=!mediaBarVisible

    // [BARU] Bound expensive session discovery while handling elapsed-time rollback safely.
    fun shouldRefresh(last:Long,now:Long,interval:Long)=
        last<0L||now<last||interval<=0L||now-last>=interval

    fun seekTarget(sameSession:Boolean,canSeek:Boolean,duration:Long,fraction:Float):Long? {
        if(!sameSession || !canSeek || duration<=0L || !fraction.isFinite())return null
        return (duration*fraction.coerceIn(0f,1f).toDouble()).toLong().coerceIn(0L,duration)
    }

    fun position(base:Long,playing:Boolean,updated:Long,now:Long,speed:Float,duration:Long):Long {
        if(base<0L || duration<=0L)return -1L
        if(!playing || updated<=0L || updated>=now || !speed.isFinite())return minOf(base,duration)
        return (base+(now-updated)*speed.toDouble()).toLong().coerceIn(0L,duration)
    }
}

internal object SmartWidgets {
    // [BARU] A plugged-in phone may be idle while Android limits charging.
    fun chargingPercent(c:Context):Int {
        val info=try{c.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))}catch(_:Exception){null}
            ?:return -1
        return NowBarPolicy.chargingPercent(info.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0,
            info.getIntExtra(BatteryManager.EXTRA_STATUS,-1),info.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),
            info.getIntExtra(BatteryManager.EXTRA_SCALE,0))
    }
    data class Kind(val id:String,val title:String)
    // [BARU] One chosen photo that stays until the user changes it; never falls back to the wallpaper.
    const val FIXED_PHOTO="photo_fixed"
    private val registeredKinds=listOf(Kind("weather","Conditions"),Kind(NamedBatteryPolicy.ID,"Named Battery"),Kind("activity","Steps"),
        Kind("calendar","Event Calendar"),Kind("music","Now Playing"),Kind("focus","Focus Timer"),
        Kind("health","Observed Steps Summary"),Kind("photo","Photo Memories"),Kind(FIXED_PHOTO,"Photo Capsule"),Kind("reminder","Reminders"),Kind("alarm","Next Alarm"),
        Kind("world","World Clock"),Kind("device","Device Information"),Kind("prayer","Prayer Times"),Kind("hijri","Hijri Date"),Kind("qibla","Qibla Direction"),Kind("screen_time","Screen Time"),
        Kind("countdown","Countdown"),Kind("forecast","Forecast"),Kind("connectivity","Connectivity"),Kind("signature","Signature"),
        Kind("stack","Smart Stack"),Kind("date","Date"),
        // [BARU] Android-backed iPhone-style widgets.
        Kind("city_analog","City Analog"),Kind("rain","Rain Chance"),Kind("uv","UV Index"),Kind("wind","Wind"),Kind("humidity","Humidity"),Kind("sunrise","Sunrise"),Kind("sunset","Sunset"),Kind("feels","Feels Like"),Kind("aqi","Air Quality (US AQI)"),
        // [BARU] Transparent widgets backed by real time and local user text.
        Kind("glass_circle","Transparent Circular"),Kind("glass_rect","Transparent Rectangular"),Kind("glass_inline","Transparent Inline"))
    // [BARU] Restore the existing registry with explicit source status and dated prayer input.
    private val suspendedIds=emptySet<String>() // [BARU] Restore all existing widgets, with explicit source readiness.
    val weatherIds=setOf("weather","forecast","rain","uv","wind","humidity","sunrise","sunset","feels","aqi")
    val kinds=registeredKinds.filterNot{it.id in suspendedIds}
    val shapes=listOf("Circle","Square","Capsule","Medium","Wide","Feature","Editorial","Stack")
    // [BARU] The photo capsule is always a capsule: lying down or standing over two rows.
    const val TALL="Vertical Capsule"
    fun shapesFor(id:String)=if(id==FIXED_PHOTO)listOf("Capsule",TALL) else shapes
    fun tall(c:Context,id:String)=id==FIXED_PHOTO&&shape(c,id)==TALL
    /** The rows that [ids], the widgets below the clock, need. */
    fun spaceCount(c:Context,ids:List<String>)=CompactWidgetPolicy.spaceCount(ids.size,ids.any{tall(c,it)})
    val materials=listOf("Soft","Deep","Frost")+CardMaterials.added // [BARU] Matte surfaces, no lens effects.
    const val PHOTO_REQUEST=427
    fun selected(c:Context):List<String>{
        val p=DepthStore.prefs(c)
        val stored=if(!p.contains("smart_widget_order"))listOf("battery","date","alarm").filter{p.getBoolean("widget_$it",false)}
            else p.getString("smart_widget_order","").orEmpty().split(",")
        // Settings, wallpaper profiles and backups from before 16.0.30 can still name a removed battery widget.
        val raw=NamedBatteryPolicy.replaceOld(stored).filter{key->kinds.any{it.id==key}}
        val prior=if(!p.getBoolean("smart_widget_limit_migrated",false)&&p.getBoolean("smart_music_allowed",false))raw+"music" else raw
        val ids=CompactWidgetPolicy.cap(prior)
        if(!p.getBoolean("smart_widget_limit_migrated",false)||raw!=ids||stored.any(NamedBatteryPolicy::old))save(c,ids)
        return ids
    }
    fun hasSpace(c:Context,id:String)=id in selected(c)||selected(c).size<CompactWidgetPolicy.MAX_WIDGETS
    fun capacityLabel(c:Context)=if(StudioLocale.ms(c))"${selected(c).size}/${CompactWidgetPolicy.MAX_WIDGETS} widget aktif" else "${selected(c).size}/${CompactWidgetPolicy.MAX_WIDGETS} widgets enabled"
    fun save(c:Context,list:List<String>){
        val p=DepthStore.prefs(c)
        val ids=CompactWidgetPolicy.cap(list.filter{key->kinds.any{it.id==key}})
        // Legacy flags represent only their actual widgets; clock code is untouched.
        // [BARU] Preserve dormant selections for a future verified source.
        val dormant=p.getString("smart_widget_order","").orEmpty().split(",").filter{it in suspendedIds}
        p.edit().putString("smart_widget_order",(ids+dormant).distinct().joinToString(",")).putBoolean("smart_widget_limit_migrated",true)
            .putBoolean("widget_battery",NamedBatteryPolicy.ID in ids).putBoolean("widget_date","date" in ids)
            .putBoolean("widget_alarm","alarm" in ids).apply()
    }
    // [BARU] Append all built-in cards while retaining the user's order and appearance.
    fun addAll(c:Context){
        // [BARU] Fill remaining slots, never replace currently enabled widgets.
        var ids=selected(c)
        for(id in listOf("calendar",NamedBatteryPolicy.ID,"weather","alarm")+catalog(c).map{it.id}.filter{it!="music"})ids=CompactWidgetPolicy.change(ids,id,true)
        save(c,ids)
    }
    // [BARU] Keep selection independent of availability: a selected card reappears
    // automatically when its real source becomes usable. No permission is auto-granted.
    private fun stepSensor(c:Context)=runCatching{
        c.getSystemService(android.hardware.SensorManager::class.java)
            .getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER)!=null
    }.getOrDefault(false)
    fun catalog(c:Context)=kinds
    // [BARU] No permission is needed for the local accessory widgets.
    fun transparent(id:String)=id in listOf("glass_circle","glass_rect","glass_inline")
    fun glassText(c:Context)=DepthStore.prefs(c).getString("transparent_widget_text","").orEmpty().trim().take(80)
        .ifBlank{StudioLocale.t(c,"Stay Focused")}
    fun editGlassText(a:Activity,changed:()->Unit){
        val input=EditText(a).apply{setText(glassText(a));filters=arrayOf(android.text.InputFilter.LengthFilter(80));setSingleLine(true)}
        AlertDialog.Builder(a).setTitle(if(StudioLocale.ms(a))"Teks widget lutsinar" else "Transparent widget text")
            .setView(FlowUi.padded(input)).setPositiveButton(android.R.string.ok){_,_->DepthStore.prefs(a).edit().putString("transparent_widget_text",input.text.toString().trim()).apply();changed()}
            .setNeutralButton(if(StudioLocale.ms(a))"Set semula" else "Reset"){_,_->DepthStore.prefs(a).edit().remove("transparent_widget_text").apply();changed()}
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun weatherAllowed(c:Context):Boolean{
        val p=DepthStore.prefs(c)
        val lat=p.getString("weather_lat","")?.toDoubleOrNull()
        val lon=p.getString("weather_lon","")?.toDoubleOrNull()
        val manual=lat!=null&&lon!=null&&lat in -90.0..90.0&&lon in -180.0..180.0
        return manual||(p.getBoolean("smart_auto_weather",false)&&c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED)
    }
    fun readiness(c:Context,id:String):String?{
        val p=DepthStore.prefs(c)
        fun t(ms:String,en:String)=if(StudioLocale.ms(c))ms else en
        if(id in suspendedIds)return t("Sumber belum disokong","Source not supported")
        return when(id){
            in weatherIds->when{
                !weatherAllowed(c)->t("Perlu akses lokasi / cuaca","Location / weather access needed")
                id=="forecast"&&WidgetAutoData.forecast(p)==null->t("Menunggu ramalan sebenar","Waiting for real forecast")
                id=="weather"&&MasterClockExtras.weatherLabel(p)=="Weather unavailable"->t("Menunggu data cuaca","Waiting for weather data")
                id!="weather"&&id!="forecast"&&WidgetAutoData.metric(c,id)==null->t("Menunggu data sebenar","Waiting for real data")
                else->null
            }
            "activity","health"->when{
                !stepSensor(c)->t("Tiada sensor langkah","No step sensor")
                Build.VERSION.SDK_INT>=29&&c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED->t("Perlu akses langkah","Step access needed")
                SmartStepObserver.value(c)==null->t("Menunggu bacaan sensor","Waiting for sensor reading")
                else->null
            }
            "prayer"->if(PrayerTimes.today(c)==null&&prayerTimes(p).isEmpty())PrayerTimes.missing(c) else null // [BARU]
            "hijri"->if(PrayerTimes.hijri(c)==null)PrayerTimes.missing(c) else null
            "qibla"->if(PrayerTimes.table(c)?.bearing==null)PrayerTimes.missing(c) else null
            "screen_time"->if(!BankShield.hasUsageAccess(c))t("Perlu akses penggunaan","Usage access needed") else if(ScreenTime.today(c)==null)t("Sedang dikira","Calculating") else null
            "calendar"->null // [BARU] Date is always available; events still require permission.
            "music"->when{
                !c.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c,LockNotificationService::class.java))->t("Perlu akses media","Media access needed")
                media(c)==null->t("Menunggu sesi muzik","Waiting for music session")
                else->null
            }
            "photo"->if(!WidgetPhotoStudio.has(c,id)&&photo(c)==null&&!DepthStore.hasArtwork(c))t("Import gambar dahulu","Import a photo first") else null
            FIXED_PHOTO->if(WidgetPhotoStudio.has(c,id))null else t("Pilih gambar dahulu","Choose a photo first")
            NamedBatteryPolicy.ID->if(runCatching{c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 0..100}.getOrDefault(false))null else t("Bacaan bateri belum tersedia","Battery reading unavailable")
            "device"->if(runCatching{StatFs(c.filesDir.path).totalBytes>0L&&c.getSystemService(ActivityManager::class.java)!=null}.getOrDefault(false))null else t("Maklumat peranti belum tersedia","Device information unavailable")
            "connectivity"->if(c.getSystemService(ConnectivityManager::class.java)!=null)null else t("Sumber rangkaian belum tersedia","Network source unavailable")
            "signature"->if(p.getString("smart_signature","").orEmpty().let{it.isBlank()||it=="Your signature"})t("Belum ada teks sendiri","No custom text yet") else null
            "stack"->if(StudioV16.widgetIds(c,selected(c)).none{it!="stack"&&it!="music"&&it!=FIXED_PHOTO&&readiness(c,it)==null})t("Menunggu widget aktif","Waiting for active widgets") else null
            else->null
        }
    }
    // [BARU] Priority is temporary; saved order and enabled state remain untouched.
    private var contextBatteryAt=0L
    private var contextBattery:Pair<Int,Boolean> = -1 to false
    fun liveSelected(c:Context):List<String>{
        val chosen=StudioV16.widgetIds(c,selected(c)) // [BARU] Keep selected slots even when a provider is unavailable.
        if(!DepthStore.prefs(c).getBoolean("smart_context_priority",false))return chosen
        val now=System.currentTimeMillis()
        if(now-contextBatteryAt>5000L){contextBattery=StudioAppearance.battery(c);contextBatteryAt=now}
        val (level,charging)=contextBattery
        if("calendar" in chosen)calendar(c)
        val imminent=nextEventAt in now..(now+3600000L)
        val rainy=if(chosen.any{it=="rain"||it=="weather"||it=="forecast"})
            (WidgetAutoData.metric(c,"rain")?.removeSuffix("%")?.toIntOrNull()?:0)>=70 else false
        return chosen.sortedBy{id->when{
            (level in 0..20||charging)&&id==NamedBatteryPolicy.ID->0
            imminent&&id=="calendar"->1
            rainy&&id in listOf("weather","forecast","rain")->2
            else->3
        }}
    }
    // [BARU] Defaults mirror the supplied layout; explicit user shape selections remain intact.
    fun shape(c:Context,id:String):String {
        val fallback=when(id){"weather","glass_circle"->"Circle";"calendar","date","glass_inline","photo",FIXED_PHOTO->"Capsule";"glass_rect"->"Wide";else->"Square"}
        return DepthStore.prefs(c).getString("smart_shape_$id",fallback).orEmpty().takeIf{it in shapesFor(id)}?:fallback
    }
    // [BARU] A bulk choice also becomes the default for future widgets. Individual
    // customization still works after applying it; explicitly transparent widgets stay text-only.
    fun material(c:Context,id:String):String{
        val p=DepthStore.prefs(c)
        val fallback=p.getString("smart_global_material","Frost").orEmpty().takeIf{it in materials}?:"Frost"
        return p.getString("smart_material_$id",fallback).orEmpty().takeIf{it in materials}?:fallback
    }
    // [BARU] Shared widget toggles use the same real selection store as the renderer.
    fun setEnabled(c:Context,id:String,on:Boolean):Boolean{
        if(id !in kinds.map{it.id})return false
        val ids=selected(c)
        if(on&&id !in ids&&ids.size>=CompactWidgetPolicy.MAX_WIDGETS){
            Toast.makeText(c,if(StudioLocale.ms(c))"4 widget penuh. Matikan satu dahulu." else "4 widget slots full. Disable one first.",Toast.LENGTH_SHORT).show()
            return false
        }
        save(c,CompactWidgetPolicy.change(ids,id,on))
        if(id=="music"&&on)DepthStore.prefs(c).edit().putBoolean("smart_music_allowed",true).apply()
        return true
    }
    fun allMaterialLabel(c:Context):String{
        if(DepthStore.prefs(c).getBoolean("widgets_transparent",false))return if(StudioLocale.ms(c))"Lutsinar" else "Transparent"
        val values=kinds.filterNot{transparent(it.id)}.map{material(c,it.id)}.distinct()
        return when(val value=values.singleOrNull()){"Deep"->"Deep";"Frost"->"Frost";null->if(StudioLocale.ms(c))"Campuran" else "Mixed";else->StudioLocale.t(c,value)}
    }
    fun chooseAllMaterials(a:Activity,changed:()->Unit){
        val ms=StudioLocale.ms(a)
        val p=DepthStore.prefs(a)
        // [BARU] Transparency has its own reversible switch; the material picker
        // changes only the two bulk glass materials and keeps other custom settings.
        val choices=materials.toTypedArray()
        val selected=if(p.getBoolean("widgets_transparent",false))-1 else {
            val values=kinds.filterNot{transparent(it.id)}.map{material(a,it.id)}.distinct()
            values.singleOrNull()?.let{choices.indexOf(it)}?:-1
        }
        AlertDialog.Builder(a)
            .setTitle(if(ms)"Material semua widget" else "All widget materials")
            .setSingleChoiceItems(choices.map{StudioLocale.t(a,it)}.toTypedArray(),selected){dialog,index->
                val edit=p.edit()
                val value=choices[index]
                edit.putBoolean("widgets_transparent",false).putString("smart_global_material",value)
                // Apply to the complete registry, not just visible or enabled cards.
                registeredKinds.filterNot{transparent(it.id)}.forEach{edit.putString("smart_material_${it.id}",value)}
                edit.apply()
                changed()
                dialog.dismiss()
                Toast.makeText(a,if(ms)"Material semua widget dikemas kini" else "All widget materials updated",Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    // [BARU] Playing sessions only by default. A specific paused session may
    // be retained briefly by the renderer after its own Pause button is used.
    // [BARU] Read each binder property at most once per selection. Hidden sources
    // are skipped before either lazy value is requested. Actions select afresh.
    class MediaFrame(val controller:MediaController){
        val sessionToken get()=controller.sessionToken
        val packageName get()=controller.packageName
        /** The session's own report; [playbackState] is what the player shows. */
        val reported by lazy(LazyThreadSafetyMode.NONE){controller.playbackState}
        private var shown:Pair<Int,PlaybackState>?=null
        fun show(state:Int){
            val real=reported?:return
            if(state==real.state)shown=null
            else if(shown?.first!=state)shown=state to standIn(real,state)
        }
        val playbackState get()=shown?.second?:reported
        private fun standIn(real:PlaybackState,state:Int):PlaybackState {
            val now=SystemClock.elapsedRealtime()
            val moving=real.state==PlaybackState.STATE_PLAYING&&real.lastPositionUpdateTime in 1L until now
            val position=if(moving&&real.position>=0L)real.position+((now-real.lastPositionUpdateTime)*real.playbackSpeed).toLong() else real.position
            val toggle=PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE
            return PlaybackState.Builder(real).setState(state,position,0f,now)
                .setActions(if(real.actions and toggle!=0L)real.actions or toggle else real.actions).build()
        }
        /** Whether the app offers to skip; a player at the end of its queue often does not. */
        val canNext by lazy(LazyThreadSafetyMode.NONE){offersSkip(this,true)}
        val canPrevious by lazy(LazyThreadSafetyMode.NONE){offersSkip(this,false)}
        val metadata by lazy(LazyThreadSafetyMode.NONE){runCatching{controller.metadata}.getOrNull()}
    }
    // [BARU] Shared metadata resolution for both music surfaces.
    data class Track(val title:String,val artist:String,val art:Bitmap?)
    fun track(c:Context,m:MediaFrame?):Track {
        if(m==null||StudioV16.privateMedia(c))return Track("Music","",null)
        val md=m.metadata
        val fallback=LockNotificationService.mediaTrack(m.packageName)
        fun first(vararg values:String?)=values.firstOrNull{!it.isNullOrBlank()}?.trim().orEmpty()
        val title=first(md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE),md?.getString(MediaMetadata.METADATA_KEY_TITLE),md?.description?.title?.toString(),fallback?.title,"Music")
        val artist=first(md?.getString(MediaMetadata.METADATA_KEY_ARTIST),md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),md?.description?.subtitle?.toString(),md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),fallback?.artist)
        val art=md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)?:md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)?:md?.getBitmap(MediaMetadata.METADATA_KEY_ART)?:md?.description?.iconBitmap?:fallback?.art
        return Track(title.take(90),artist.take(60),art)
    }
    /** The playing session, or else the first one that is [retained] although it is not playing. */
    fun media(c:Context,retained:(MediaFrame)->Boolean={false}):MediaFrame? {
        if(!DepthStore.prefs(c).getBoolean("smart_music_allowed",false))return null
        // [BARU] The system permission is authoritative; a reconnecting listener must not hide an active session.
        val listener=c.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName(c,LockNotificationService::class.java))
        if(!listener)return null
        return try{
            val all=c.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(c,LockNotificationService::class.java))
            // [BARU] Select a visible player before reading metadata or routing controls.
            val prefs=DepthStore.prefs(c)
            LockAppPrivacy.player(all.map{MediaFrame(it)},LockAppPrivacy.hidden(prefs),prefs.getString("smart_media_package",""),
                {it.packageName},{when{
                    it.reported?.state==PlaybackState.STATE_PLAYING->PlaybackState.STATE_PLAYING
                    retained(it)->PlaybackState.STATE_PAUSED
                    else->PlaybackState.STATE_NONE
                }},{true})
        }catch(_:Exception){null}
    }
    // [BARU] Seek only when the original active session advertises support.
    fun seek(c:Context,fraction:Float,token:android.media.session.MediaSession.Token){
        // [BARU] Resolve once and send to that same controller even if another app starts.
        val m=media(c){it.sessionToken==token}?:return
        val state=m.playbackState?:return
        val duration=m.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?:return
        val target=NowBarPolicy.seekTarget(m.sessionToken==token,
            state.actions and PlaybackState.ACTION_SEEK_TO!=0L,duration,fraction)?:return
        runCatching{m.controller.transportControls.seekTo(target)}
    }
    private fun customSkip(state:PlaybackState?,forward:Boolean)=state?.customActions?.firstOrNull{
        SkipWords.matches(it.action,forward)||SkipWords.matches(it.name?.toString(),forward)}
    private fun offersSkip(m:MediaFrame,forward:Boolean):Boolean {
        val state=m.reported?:return false
        return state.actions and (if(forward)PlaybackState.ACTION_SKIP_TO_NEXT else PlaybackState.ACTION_SKIP_TO_PREVIOUS)!=0L||
            customSkip(state,forward)!=null||LockNotificationService.mediaSkip(m.packageName,forward)!=null
    }
    /** The standard command, else the app's own button, else the standard command anyway: some apps obey it unannounced. */
    private fun skip(m:MediaFrame,forward:Boolean){
        val state=m.reported
        val controls=m.controller.transportControls
        val standard=if(forward)PlaybackState.ACTION_SKIP_TO_NEXT else PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if(state==null||state.actions and standard==0L){
            customSkip(state,forward)?.let{controls.sendCustomAction(it,null);return}
            LockNotificationService.mediaSkip(m.packageName,forward)?.let{if(runCatching{it.send()}.isSuccess)return}
        }
        if(forward)controls.skipToNext() else controls.skipToPrevious()
    }
    // [BARU] Send controls only to the exact displayed, still-authorized media session.
    // [displayed] is the state on screen: a Pause button only ever pauses, a Play button only ever plays.
    fun mediaAction(c:Context,action:String,token:android.media.session.MediaSession.Token,displayed:Int?=null):Boolean{
        val m=media(c){it.sessionToken==token}?:return false
        if(m.sessionToken!=token)return false
        val state=m.reported?:return false
        val controls=m.controller.transportControls
        return try{when(action){
            "prev"->{skip(m,false);true}
            "next"->{skip(m,true);true}
            "play"->{
                val pause=displayed==PlaybackState.STATE_PLAYING
                if(!pause&&displayed!=PlaybackState.STATE_PAUSED)return false
                val direct=state.actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)!=0L
                if(pause&&state.state==PlaybackState.STATE_PAUSED)true // Already paused elsewhere.
                else if(!direct&&state.actions and PlaybackState.ACTION_PLAY_PAUSE==0L)false
                else if(!direct&&NowBarPolicy.canToggle(displayed,state.state)){
                    val key=android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    val down=m.controller.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key))
                    val up=m.controller.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,key))
                    down||up
                }else{if(pause)controls.pause() else controls.play();true}
            }
            else->false
        }}catch(_:Exception){false}
    }
    fun focusRemaining(p:SharedPreferences):Long {
        val end=p.getLong("smart_focus_end",0L)
        return if(end>0L)(end-System.currentTimeMillis()).coerceAtLeast(0L) else p.getLong("smart_focus_left",p.getInt("smart_focus_minutes",25).coerceIn(1,180)*60000L).coerceAtLeast(0L)
    }
    fun focusAction(c:Context,action:String){
        val p=DepthStore.prefs(c);val remain=focusRemaining(p);val duration=p.getInt("smart_focus_minutes",25).coerceIn(1,180)*60000L
        val e=p.edit()
        when(action){
            "reset"->e.putLong("smart_focus_end",0L).putLong("smart_focus_left",duration)
            else->if(p.getLong("smart_focus_end",0L)>System.currentTimeMillis())e.putLong("smart_focus_end",0L).putLong("smart_focus_left",remain)
            else e.putLong("smart_focus_end",System.currentTimeMillis()+if(remain>0)remain else duration)
        };e.apply()
    }
    private fun duration(ms:Long):String {val s=(ms/1000).coerceAtLeast(0);return "%02d:%02d".format(Locale.ROOT,s/60,s%60)}
    private fun time(c:Context,ms:Long)=java.text.SimpleDateFormat(if(DateFormat.is24HourFormat(c))"HH:mm" else "h:mm a",Locale.getDefault()).format(java.util.Date(ms))
    private var calendarAt=0L
    @Volatile private var calendarBusy=false
    // [BARU] Cache time and title separately; sharing permission is not lockscreen consent.
    private data class CalendarEvent(val start:Long,val title:String,val allDay:Boolean)
    @Volatile private var event:CalendarEvent?=null
    @Volatile private var calendarState="loading"
    @Volatile private var nextEventAt=0L
    private fun calendar(c:Context):String{
        fun msg(ms:String,en:String)=if(StudioLocale.ms(c))ms else en
        if(c.checkSelfPermission(Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED){
            calendarAt=0L;event=null;nextEventAt=0L
            return msg("Benarkan akses kalendar","Calendar permission required")
        }
        val now=System.currentTimeMillis()
        if(!calendarBusy&&now-calendarAt>60000L){
            calendarBusy=true;calendarAt=now;val app=c.applicationContext
            Thread{
                try {
                    val builder=CalendarContract.Instances.CONTENT_URI.buildUpon()
                    android.content.ContentUris.appendId(builder,now);android.content.ContentUris.appendId(builder,now+7*86400000L)
                    val found=app.contentResolver.query(builder.build(),arrayOf(CalendarContract.Instances.BEGIN,CalendarContract.Instances.TITLE,CalendarContract.Instances.ALL_DAY),null,null,CalendarContract.Instances.BEGIN+" ASC")
                    if(found==null){event=null;calendarState="unavailable"}else found.use{q->
                        event=if(q.moveToFirst())CalendarEvent(q.getLong(0),(q.getString(1)?:"Event").take(60),q.getInt(2)==1) else null
                        calendarState=if(event==null)"empty" else "ready"
                    }
                    nextEventAt=event?.start?:0L
                }catch(_:Exception){event=null;nextEventAt=0L;calendarState="unavailable"}
                finally{calendarBusy=false}
            }.start()
        }
        val e=event?:return when(calendarState){"empty"->msg("Tiada acara (7 hari)","No events (7 days)");"unavailable"->msg("Kalendar tidak tersedia","Calendar unavailable");else->msg("Memuatkan acara","Loading events")}
        val fmt=java.text.SimpleDateFormat("d MMM",Locale.getDefault())
        if(e.allDay)fmt.timeZone=java.util.TimeZone.getTimeZone("UTC")
        val whenText=fmt.format(java.util.Date(e.start))+" "+if(e.allDay)msg("Sepanjang hari","All day") else time(c,e.start)
        val show=LockNotificationService.unlocked(c)||DepthStore.prefs(c).getBoolean("calendar_lock_titles",false)
        return whenText+" • "+if(show)e.title else msg("Acara kalendar","Calendar event")
    }
    data class Info(val title:String,val value:String,val detail:String="",val progress:Float=-1f,val art:Bitmap?=null)
    private var photoAt=-1L
    private var photo:Bitmap?=null
    private fun photo(c:Context):Bitmap?{
        val f=File(c.filesDir,"smart_widget_photo.png")
        if(f.lastModified()!=photoAt){photoAt=f.lastModified();photo=BitmapFactory.decodeFile(f.path)}
        return photo
    }
    // [BARU] Never reuse yesterday's manually supplied prayer timetable.
    private fun prayerTimes(p:SharedPreferences):List<Pair<String,LocalTime>>{
        if(p.getString("smart_prayer_date","")!=LocalDate.now().toString())return emptyList()
        return p.getString("smart_prayer_schedule","").orEmpty().split(",").mapNotNull{raw->
            val part=raw.trim();val i=part.lastIndexOf(' ')
            if(i<=0)null else runCatching{part.substring(0,i).trim() to LocalTime.parse(part.substring(i+1))}.getOrNull()
        }.sortedBy{it.second}
    }
    fun info(c:Context,id:String,mediaController:MediaFrame?=null):Info {
        val p=DepthStore.prefs(c);val now=System.currentTimeMillis()
        val title=kinds.firstOrNull{it.id==id}?.title?:id
        if(StudioV16.maskWidget(c,id))return Info(title,if(id=="calendar")LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM",Locale.getDefault())) else "—",if(StudioLocale.ms(c))"Kandungan disembunyikan" else "Content hidden")
        return try{when(id){
            "weather","forecast"->{
                // [BARU] Refresh saved coordinates only when automatic weather was explicitly enabled.
                WidgetAutoData.refreshSaved(c)
                val label=MasterClockExtras.weatherLabel(p)
                val ts=p.getLong("weather_cached_at",0L)
                val forecast=WidgetAutoData.forecast(p)
                // [BARU] Never substitute current temperature for a missing forecast.
                Info(title,if(id=="forecast")forecast?:"—" else label,if(ts>0L)"Updated "+time(c,ts) else "Waiting for weather data")
            }
            NamedBatteryPolicy.ID->{
                val b=c.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level=b?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1)?:-1;val scale=b?.getIntExtra(BatteryManager.EXTRA_SCALE,-1)?:-1
                val percent=if(level>=0&&scale>0)(100*level/scale).coerceIn(0,100) else -1
                val status=b?.getIntExtra(BatteryManager.EXTRA_STATUS,-1)?:-1
                val plugged=b?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)?:0
                val source=when(plugged){BatteryManager.BATTERY_PLUGGED_AC->"AC";BatteryManager.BATTERY_PLUGGED_USB->"USB";BatteryManager.BATTERY_PLUGGED_WIRELESS->"Wireless";else->""}
                val temperature=b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Int.MIN_VALUE)?:Int.MIN_VALUE
                val state=when(status){BatteryManager.BATTERY_STATUS_FULL->"Full";BatteryManager.BATTERY_STATUS_CHARGING->"Charging";else->if(percent in 0..15)"Low battery" else "On battery"}
                Info(title,if(percent>=0)"$percent%" else "—",listOf(state,source,if(temperature!=Int.MIN_VALUE)"%.1f°C".format(Locale.ROOT,temperature/10f) else "").filter{it.isNotBlank()}.joinToString(" · "),if(percent>=0)percent/100f else -1f)
            }
            "rain","uv","wind","humidity","sunrise","sunset","feels","aqi"->{WidgetAutoData.refreshSaved(c);Info(title,WidgetAutoData.metric(c,id)?:"—",if(id=="aqi")"CAMS ENSEMBLE / Open-Meteo" else if(id=="rain"||id=="uv")"Daily maximum • Open-Meteo" else "Open-Meteo")}
            "activity"->{val steps=SmartStepObserver.value(c);Info(title,steps?.toString()?:"Unavailable","Observed steps only • not a full-day total",steps?.let{(it/10000f).coerceIn(0f,1f)}?:-1f)}
            "calendar"->Info(title,LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM",Locale.getDefault())),calendar(c)) // [BARU] No permission needed for date.
            "music"->{
                val m=mediaController?:media(c);val md=m?.metadata;val state=m?.playbackState
                val dur=md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?:0L
                // [BARU] Missing timestamps must not add the device's entire uptime.
                val pos=NowBarPolicy.position(state?.position?:-1L,state?.state==PlaybackState.STATE_PLAYING,
                    state?.lastPositionUpdateTime?:0L,SystemClock.elapsedRealtime(),state?.playbackSpeed?:0f,dur)
                if(StudioV16.privateMedia(c))Info(title,
                    if(StudioLocale.ms(c))"Muzik" else "Music",if(pos>=0L)duration(pos)+" / "+duration(dur) else "",
                    StudioV16Policy.progress(pos,dur)?:-1f)
                else { val track=track(c,m); Info(title,track.title,
                    track.artist+(if(pos>=0L)" · "+duration(pos)+" / "+duration(dur) else ""),
                    if(pos>=0L)(pos.toFloat()/dur).coerceIn(0f,1f) else -1f,
                    track.art) }
            }
            "focus"->{val left=focusRemaining(p);val end=p.getLong("smart_focus_end",0L);Info(title,duration(left),if(end>now)"Running" else if(end>0L)"Completed" else "Paused / ready",(left/(p.getInt("smart_focus_minutes",25).coerceIn(1,180)*60000f)).coerceIn(0f,1f))}
            // [BARU] Real observed steps as a limited health snapshot; never fabricate health measurements.
            "health"->{val steps=SmartStepObserver.value(c);Info(title,steps?.let{"$it steps"}?:"No step data","Observed steps only • Health Connect not connected",steps?.let{(it/10000f).coerceIn(0f,1f)}?:-1f)}
            "photo"->Info(title,if(photo(c)!=null||DepthStore.hasArtwork(c))"" else if(StudioLocale.ms(c))"Import gambar" else "Import photo","Local photo or selected wallpaper",art=photo(c))
            FIXED_PHOTO->Info(title,"")
            "reminder"->{val list=tasks(p);val pending=list.firstOrNull{!it.optBoolean("done")};Info(title,if(LockNotificationService.unlocked(c))pending?.optString("text")?:"All done" else "${list.count{!it.optBoolean("done")}} pending","${list.count{it.optBoolean("done")}} / ${list.size} completed")}
            "alarm"->{val alarm=c.getSystemService(AlarmManager::class.java).nextAlarmClock;Info(title,alarm?.let{time(c,it.triggerTime)}?:"No alarm",alarm?.let{PrayerPolicy.wait(((it.triggerTime-now)/60000L).toInt().coerceAtLeast(0),StudioLocale.ms(c))}?:"System alarm")}
            "world","city_analog"->{val z=runCatching{ZoneId.of(p.getString("smart_world_zone",ZoneId.systemDefault().id)?:ZoneId.systemDefault().id)}.getOrDefault(ZoneId.of("UTC"));Info(title,ZonedDateTime.now(z).format(DateTimeFormatter.ofPattern(if(DateFormat.is24HourFormat(c))"HH:mm" else "h:mm a")),z.id.replace('_',' '))}
            "device"->{val stat=StatFs(c.filesDir.path);val am=c.getSystemService(ActivityManager::class.java);val mem=ActivityManager.MemoryInfo();am.getMemoryInfo(mem);val used=if(stat.totalBytes>0)(100-100*stat.availableBytes/stat.totalBytes).toInt() else 0;Info(title,Build.MODEL,"Storage $used% · RAM ${mem.availMem/1048576} MB free",used/100f)}
            // [BARU] JAKIM's times for the chosen zone; a table typed by hand for today still counts without one.
            "prayer"->{val auto=PrayerTimes.next(c)
                if(auto!=null)Info(auto.first,auto.second,PrayerPolicy.wait(auto.third,StudioLocale.ms(c)))
                else{val upcoming=prayerTimes(p);val next=upcoming.firstOrNull{it.second>=LocalTime.now()}
                    val ms=StudioLocale.ms(c)
                    Info(next?.first?:if(ms)"Solat" else "Prayer",next?.let{StudioTime.clock(c,it.second.hour*60+it.second.minute)}?:"—",
                        if(next!=null)(if(ms)"Jadual manual" else "Manual timetable") else if(upcoming.isEmpty())PrayerTimes.missing(c) else if(ms)"Tamat hari ini" else "Ended today")}}
            "hijri"->PrayerTimes.hijri(c)?.let{Info(it.second,it.first.toString(),"${it.third}H")}?:Info(title,"—",PrayerTimes.missing(c))
            "qibla"->PrayerTimes.table(c)?.bearing?.let{Info(if(StudioLocale.ms(c))"Kiblat" else "Qibla","${it.roundToInt()}°")}?:Info(title,"—",PrayerTimes.missing(c))
            "screen_time"->ScreenTime.today(c)?.let{Info(if(StudioLocale.ms(c))"Skrin hidup" else "Screen on",ScreenTimePolicy.text(it,StudioLocale.ms(c)),if(StudioLocale.ms(c))"hari ini" else "today")}
                ?:Info(title,"—",if(StudioLocale.ms(c))"Perlu akses penggunaan" else "Usage access needed")
            // [BARU] Ready-to-use default countdown; the user starts it from the lockscreen.
            "countdown"->{val end=p.getLong("smart_countdown_end",0L);Info(title,if(end>now)duration(end-now) else if(end>0L)"Done" else "25:00",if(end>now)p.getString("smart_countdown_label","Countdown").orEmpty().take(50) else "Tap to start 25 min")}
            "connectivity"->{val cm=c.getSystemService(ConnectivityManager::class.java);val caps=cm.getNetworkCapabilities(cm.activeNetwork);Info(title,when{caps==null->"Offline";caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)->"Wi-Fi";caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)->"Mobile";caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)->"Ethernet";else->"Connected"},if(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true)"Internet available" else "Internet not verified")}
            "signature"->Info(title,p.getString("smart_signature","").orEmpty().take(60),"Personal edition")
            "glass_circle"->Info(StudioLocale.t(c,title),android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date(now)),glassText(c))
            "glass_rect","glass_inline"->Info(StudioLocale.t(c,title),glassText(c),"")
            "stack"->{val ids=liveSelected(c).filter{it!="stack"&&it!="music"&&it!=FIXED_PHOTO&&readiness(c,it)==null};if(ids.isEmpty())Info(title,"Add widgets","Smart Stack") else info(c,ids[((now/15000L)%ids.size).toInt()]).let{it.copy(title="STACK · "+it.title)}}
            "date"->Info(title,LocalDate.now().format(DateTimeFormatter.ofPattern("EEE, d MMM",Locale.getDefault())))
            else->Info(title,"Unavailable")
        }}catch(_:Exception){Info(title,"Unavailable")}
    }
    // [BARU] Start a default timer only on an explicit tap; preserve an existing running timer.
    fun startCountdown(c:Context){val p=DepthStore.prefs(c);val now=System.currentTimeMillis();if(p.getLong("smart_countdown_end",0L)<=now)p.edit().putLong("smart_countdown_end",now+25*60000L).apply()}
    fun tasks(p:SharedPreferences):List<JSONObject> = runCatching{val a=JSONArray(p.getString("smart_tasks","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
    private fun writeTasks(p:SharedPreferences,list:List<JSONObject>){val a=JSONArray();list.take(40).forEach{a.put(it)};p.edit().putString("smart_tasks",a.toString()).apply()}
    fun reminders(a:Activity){
        val p=DepthStore.prefs(a);val list=tasks(p).toMutableList()
        AlertDialog.Builder(a).setTitle("Reminders • local checklist")
            .setMultiChoiceItems(list.map{it.optString("text")}.toTypedArray(),BooleanArray(list.size){list[it].optBoolean("done")}){_,i,checked->list[i].put("done",checked);writeTasks(p,list)}
            .setNeutralButton("Delete"){_,_->AlertDialog.Builder(a).setTitle("Delete reminder").setItems(list.map{it.optString("text")}.toTypedArray()){_,i->list.removeAt(i);writeTasks(p,list)}.show()}
            .setPositiveButton("Add"){_,_->val input=EditText(a).apply{hint="Reminder";filters=arrayOf(android.text.InputFilter.LengthFilter(120))}
                AlertDialog.Builder(a).setTitle("New reminder").setView(FlowUi.padded(input)).setPositiveButton("Save"){_,_->if(input.text.isNotBlank()&&list.size<40){list.add(JSONObject().put("text",input.text.toString()).put("done",false));writeTasks(p,list)}}.show()}
            .setNegativeButton("Done",null).show()
    }
    // [BARU] Dashboard already owns bulk appearance, widget selection and permissions.
    // Standalone editor keeps the complete dialog for live editing.
    fun configure(a:Activity,advancedOnly:Boolean=false,changed:()->Unit){
        val p=DepthStore.prefs(a)
        val availableKinds=catalog(a)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
        val sc=ScrollView(a);sc.addView(root)
        val density=a.resources.displayMetrics.density
        fun dp(v:Int)=(v*density).roundToInt()
        // [BARU] Grouped cards replace the old stack of gray Android buttons.
        root.setPadding(dp(16),dp(4),dp(16),dp(18))
        var card=root
        fun group(ms:String,en:String){card=StudioSettingsUi.section(root,if(StudioLocale.ms(a))ms else en)}
        fun button(title:String,run:()->Unit){StudioSettingsUi.row(card,StudioLocale.t(a,title),run)}
        if(!advancedOnly){
        group("Akses widget","Widget access")
        // [BARU] Permissions first, above all customization controls.
        val accessStatus=TextView(a).apply{text=WidgetAccess.status(a);textSize=12f;setPadding(8,4,8,12)}
        card.addView(Button(a).apply{
            text=WidgetAccess.title(a);setTextColor(FlowUi.onAccent(a))
            background=a.getDrawable(R.drawable.flow_button_accent)
            setOnClickListener{WidgetAccess.start(a)}
        })
        card.addView(accessStatus)
        root.viewTreeObserver.addOnGlobalFocusChangeListener{_,_->accessStatus.text=WidgetAccess.status(a)}
        // [BARU] One tap adds all cards; Android asks only for genuinely missing access.
        button(if(StudioLocale.ms(a))"Isi slot widget kosong" else "Fill empty widget slots"){
            addAll(a);changed();WidgetAccess.start(a)
        }
        group("Material & rupa","Material & appearance")
        val transparency=Switch(a).apply{minHeight=dp(48);showText=false;
            text=if(StudioLocale.ms(a))"Semua widget lutsinar" else "All widgets transparent"
            isChecked=p.getBoolean("widgets_transparent",false)
            setOnCheckedChangeListener{_,v->p.edit().putBoolean("widgets_transparent",v).apply();changed()}
        }
        card.addView(transparency)
        // [BARU] Bulk control before the individual widget chooser.
        button(if(StudioLocale.ms(a))"Material semua widget" else "All widget materials"){
            chooseAllMaterials(a){transparency.isChecked=p.getBoolean("widgets_transparent",false);changed()}
        }
        button("Select / hide widgets"){
            val listRoot=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(6),dp(18),dp(12))}
            for(kind in availableKinds){
                listRoot.addView(Switch(a).apply{
                    text=StudioLocale.t(a,kind.title);minHeight=dp(52);showText=false
                    isChecked=kind.id in selected(a)
                    var syncing=false
                    setOnCheckedChangeListener{_,on->if(!syncing){if(!setEnabled(a,kind.id,on)){syncing=true;isChecked=kind.id in selected(a);syncing=false};changed()}}
                })
            }
            val listScroll=ScrollView(a).apply{addView(listRoot)}
            AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_120)).setView(listScroll)
                .setPositiveButton(a.getString(R.string.studio_text_146),null).show()
        }
        }
        group("Susunan & rupa individu","Order & individual appearance") // [BARU]
        button("Reorder widgets"){val list=selected(a).toMutableList();if(list.isNotEmpty())AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_138)).setItems(list.map{id->StudioLocale.t(a,kinds.first{it.id==id}.title)}.toTypedArray()){_,i->val id=list.removeAt(i);list.add(0,id);save(a,list);changed()}.show()}
        // [BARU] Text-only cards have a dedicated text editor, not surface controls.
        val cardKinds=availableKinds.filterNot{transparent(it.id)}
        button("Shape / material / color"){AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_135)).setItems(cardKinds.map{StudioLocale.t(a,it.title)}.toTypedArray()){_,i->
            val id=cardKinds[i].id
            val opts=arrayOf(a.getString(R.string.studio_text_140),a.getString(R.string.studio_text_141),a.getString(R.string.studio_text_142),a.getString(R.string.studio_text_143),a.getString(R.string.studio_text_144))
            AlertDialog.Builder(a).setTitle(StudioLocale.t(a,cardKinds[i].title)).setItems(opts){_,which->
                when(which){
                    0,1->chooseWidgetAppearance(a,id,which==0,changed)
                    2,4->{val key=if(which==2)"smart_opacity_$id" else "smart_radius_$id";val bar=SeekBar(a).apply{max=if(which==2)60 else 24;progress=(p.getInt(key,if(which==2)92 else 24)-(if(which==2)40 else 8)).coerceIn(0,max)}
                        AlertDialog.Builder(a).setTitle(opts[which]).setView(FlowUi.padded(bar)).setPositiveButton(a.getString(R.string.studio_text_145)){_,_->p.edit().putInt(key,bar.progress+if(which==2)40 else 8).apply();changed()}.show()}
                    3->{val names=arrayOf("Champagne","Cyan","Emerald","Violet","White");val colors=intArrayOf(0xffdfc393.toInt(),0xff68d9f3.toInt(),0xff58dba4.toInt(),0xffb59aff.toInt(),Color.WHITE)
                        AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_143)).setItems(names){_,n->p.edit().putInt("smart_accent_$id",colors[n]).apply();changed()}.show()}
                }
            }.show()
        }.show()}
        group("Cuaca & data","Weather & data")
        button("Weather settings / refresh"){MasterClockExtras.weatherDialog(a,changed)}
        card.addView(TextView(a).apply{setPadding(dp(5),dp(8),dp(5),dp(10));text=if(StudioLocale.ms(a))"Ramalan cuaca: Open-Meteo. AQI model: CAMS ENSEMBLE / Open-Meteo." else "Weather forecasts: Open-Meteo. Modeled AQI: CAMS ENSEMBLE / Open-Meteo.";textSize=12f})
        if("photo" !in suspendedIds)button("Import local photo"){if(!PhotoPicker.open(a,PhotoPicker.IMAGE,PHOTO_REQUEST))Toast.makeText(a,if(StudioLocale.ms(a))"Galeri tidak tersedia" else "Gallery unavailable",Toast.LENGTH_SHORT).show()}
        group("Masa & produktiviti","Time & productivity")
        button("Reminders"){reminders(a)}
        button("Open system alarms"){runCatching{a.startActivity(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))}}
        button("Focus duration"){val vals=arrayOf("25","5","15","45","60");AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_156)).setItems(vals){_,i->p.edit().putInt("smart_focus_minutes",vals[i].toInt()).apply();focusAction(a,"reset");changed()}.show()}
        fun editText(title:String,key:String,def:String){val input=EditText(a).apply{setText(p.getString(key,def));filters=arrayOf(android.text.InputFilter.LengthFilter(240))}
            AlertDialog.Builder(a).setTitle(title).setView(FlowUi.padded(input)).setPositiveButton(a.getString(R.string.studio_text_163)){_,_->p.edit().putString(key,input.text.toString()).apply();changed()}.show()}
        button("World Clock timezone"){editText("ZoneId, e.g. Asia/Kuching","smart_world_zone",ZoneId.systemDefault().id)}
        button(if(StudioLocale.ms(a))"Waktu solat, Hijrah dan kiblat" else "Prayer times, Hijri date and qibla"){a.startActivity(Intent(a,PrayerActivity::class.java))} // [BARU]
        button(if(StudioLocale.ms(a))"Jadual solat hari ini (manual)" else "Prayer timetable for today (manual)"){
            val input=EditText(a).apply{hint="Subuh 05:45, Zohor 13:15";setText(if(p.getString("smart_prayer_date","")==LocalDate.now().toString())p.getString("smart_prayer_schedule","") else "");filters=arrayOf(android.text.InputFilter.LengthFilter(240))}
            AlertDialog.Builder(a).setTitle(if(StudioLocale.ms(a))"Masukkan waktu rasmi hari ini" else "Enter today’s official times").setView(FlowUi.padded(input))
                .setPositiveButton(android.R.string.ok){_,_->p.edit().putString("smart_prayer_schedule",input.text.toString()).putString("smart_prayer_date",LocalDate.now().toString()).apply();changed()}
                .setNegativeButton(android.R.string.cancel,null).show()
        }
        group("Personalisasi","Personalization")
        button(if(StudioLocale.ms(a))"Bateri dengan nama" else "Named battery"){NamedBattery.configure(a,changed)}
        button("Signature"){editText("Signature","smart_signature","Your signature")}
        if(!advancedOnly)button(if(StudioLocale.ms(a))"Teks widget lutsinar" else "Transparent widget text"){editGlassText(a,changed)}
        button("Countdown"){val input=EditText(a).apply{hint=a.getString(R.string.studio_text_156);inputType=android.text.InputType.TYPE_CLASS_NUMBER}
            AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_161)).setView(FlowUi.padded(input)).setPositiveButton(a.getString(R.string.studio_text_162)){_,_->input.text.toString().toIntOrNull()?.coerceIn(1,525600)?.let{p.edit().putLong("smart_countdown_end",System.currentTimeMillis()+it*60000L).apply();changed()}}.show()}
        AlertDialog.Builder(a).setTitle(a.getString(R.string.studio_text_134)).setView(sc).setPositiveButton(a.getString(R.string.studio_text_146),null).show()
    }
    fun importPhoto(a:Activity,data:Intent?,changed:()->Unit){
        val uri=data?.data?:return;val c=a.applicationContext
        Thread{
            val tmp=File(c.filesDir,"smart_widget_photo.tmp")
            val ok=runCatching{
                val b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)){decoder,info,_->
                    val maxDim=max(info.size.width,info.size.height);if(maxDim>900)decoder.setTargetSampleSize(ceil(maxDim/900.0).toInt())
                    decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                }
                tmp.outputStream().use{require(b.compress(Bitmap.CompressFormat.PNG,100,it))};b.recycle()
                require(tmp.renameTo(File(c.filesDir,"smart_widget_photo.png")))
            }.isSuccess;tmp.delete();a.runOnUiThread{if(!a.isDestroyed){Toast.makeText(a,if(ok)"Photo imported" else "Import failed",Toast.LENGTH_SHORT).show();changed()}}
        }.start()
    }
}

// [BARU] Step counter observes only while the widget engine is attached.
// No invented distance, active minutes, or full-day totals.
internal class SmartStepObserver(private val c:Context):android.hardware.SensorEventListener {
    private val manager=c.getSystemService(android.hardware.SensorManager::class.java)
    private var active=false
    fun update(wanted:Boolean){
        val permit=Build.VERSION.SDK_INT<29||c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)==PackageManager.PERMISSION_GRANTED
        if(wanted&&permit&&!active){val sensor=manager.getDefaultSensor(android.hardware.Sensor.TYPE_STEP_COUNTER);active=sensor!=null&&manager.registerListener(this,sensor,android.hardware.SensorManager.SENSOR_DELAY_NORMAL)}
        else if(!wanted||!permit)stop()
    }
    fun stop(){if(active)manager.unregisterListener(this);active=false}
    override fun onAccuracyChanged(sensor:android.hardware.Sensor?,accuracy:Int){}
    override fun onSensorChanged(event:android.hardware.SensorEvent){
        val total=event.values.firstOrNull()?.toLong()?:return;val p=DepthStore.prefs(c);val day=LocalDate.now().toString()
        val previous=p.getLong("smart_step_raw",-1L);val same=p.getString("smart_step_day","")==day
        val delta=if(same&&previous>=0&&total>=previous)(total-previous).coerceAtMost(100000L) else 0L
        val observed=if(same)p.getLong("smart_step_observed",0L)+delta else 0L
        p.edit().putString("smart_step_day",day).putLong("smart_step_raw",total).putLong("smart_step_observed",observed).apply()
    }
    companion object {
        // [BARU] Never expose cached steps after permission is revoked.
        fun value(c:Context):Long?{
            if(Build.VERSION.SDK_INT>=29&&c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED)return null
            val p=DepthStore.prefs(c)
            return if(p.getString("smart_step_day","")==LocalDate.now().toString())p.getLong("smart_step_observed",0L) else null
        }
    }
}
