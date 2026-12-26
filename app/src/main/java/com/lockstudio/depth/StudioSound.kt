package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool // [BARU]
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.*

// [BARU] Each sound has its own volume. Until it is moved it follows the shared volume of older versions.
internal object SoundVolume {
    fun key(event:String)="sound_volume_$event"
    fun of(p:SharedPreferences,event:String)=p.getInt(key(event),p.getInt("sound_volume",60)).coerceIn(0,100)
}

// [BARU] Every sound is original and synthesised by generate_sounds.py at build time.
// Use the identical audio asset for the real event and its Test Sound button.
internal object StudioSound {
    private val handler=Handler(Looper.getMainLooper())
    private var player:MediaPlayer?=null
    // [BARU] Predecode the short lock/unlock clips once, not on the unlock frame.
    private var quickPool:SoundPool?=null
    private val quickIds=mutableMapOf<Int,Int>()
    private val quickReady=mutableSetOf<Int>()
    private var quickStream=0
    fun preload(context:Context){
        val c=context.applicationContext
        if(Looper.myLooper()!=Looper.getMainLooper()){handler.post{preload(c)};return}
        if(quickPool!=null)return
        try{
            val attrs=AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val pool=SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attrs).build()
            quickPool=pool
            pool.setOnLoadCompleteListener{loaded,id,status->
                handler.post{if(quickPool===loaded&&status==0)quickReady.add(id)}
            }
            for(res in intArrayOf(R.raw.tone_lock,R.raw.tone_unlock,R.raw.tone_swipe)){
                val id=pool.load(c,res,1)
                if(id!=0)quickIds[res]=id
            }
        }catch(_:Exception){
            runCatching{quickPool?.release()}
            quickPool=null;quickIds.clear();quickReady.clear();quickStream=0
        }
    }
    // [BARU] A genuine new screen-off permits another unlock, even on quick relock.
    fun beginLockCycle(){lastEvent.remove("unlock")}
    private var lastUnlock=-10000L
    private var lastCharge=-10000L
    // [BARU] Preserve existing unlock and charging preferences.
    private val lastEvent=mutableMapOf<String,Long>()
    private fun preferenceKey(event:String)=when(event){
        "unlock"->"unlock_sound"
        "charge"->"sound_charge"
        "wireless"->"sound_wireless"
        "lock"->"sound_lock"
        "swipe"->"sound_swipe"
        "notification","message_receive"->"sound_notification"
        "message_send"->"sound_message_send"
        else->"sound_unknown"
    }
    private fun enabled(p:SharedPreferences,event:String)=
        p.getBoolean(preferenceKey(event),event in listOf("unlock","lock","swipe")||(event=="wireless"&&p.getBoolean("sound_charge",false)))
    private fun resource(p:SharedPreferences,event:String):Int=when(event){
        "unlock"->R.raw.tone_unlock
        "charge"->if(p.getBoolean("sound_charge_legacy",false))R.raw.tone_charge_chord else R.raw.tone_charge
        "wireless"->R.raw.tone_wireless
        "lock"->R.raw.tone_lock
        "swipe"->R.raw.tone_swipe
        "notification"->R.raw.tone_notification
        "message_receive"->R.raw.tone_message_receive
        "message_send"->R.raw.tone_message_send
        else->0
    }
    private fun allowed(c:Context):Boolean=runCatching{
        val a=c.getSystemService(AudioManager::class.java)
        val n=c.getSystemService(NotificationManager::class.java)
        a.ringerMode==AudioManager.RINGER_MODE_NORMAL&&
            n.currentInterruptionFilter==NotificationManager.INTERRUPTION_FILTER_ALL&&
            a.getStreamVolume(AudioManager.STREAM_SYSTEM)>0
    }.getOrDefault(false)
    private fun stop(){
        // [BARU] Preserve single-sound playback across both audio engines.
        if(quickStream!=0){runCatching{quickPool?.stop(quickStream)};quickStream=0}
        val previous=player
        player=null
        runCatching{previous?.release()}
    }
    fun play(context:Context,event:String,preview:Boolean=false){
        val c=context.applicationContext
        val work=Runnable{
            val prefs=DepthStore.prefs(c)
            val id=resource(prefs,event)
            if(id==0)return@Runnable
            if(!preview){
                if(event=="unlock"&&!LockNotificationService.unlocked(c))return@Runnable
                if(!enabled(prefs,event))return@Runnable
                if(event in listOf("lock","notification","message_receive")&&!prefs.getBoolean("overlay_enabled",false))return@Runnable
            }
            if(!allowed(c))return@Runnable
            val volume=SoundVolume.of(prefs,event)
            if(volume==0)return@Runnable
            val now=SystemClock.elapsedRealtime()
            if(!preview){
                val group=when(event){"notification","message_receive"->"incoming";"charge","wireless"->"charging";else->event}
                val last=lastEvent[group]?:-10000L
                if(now-last<(if(group=="incoming")1000L else 350L))return@Runnable
                lastEvent[group]=now
            }
            stop()
            // [BARU] Direct low-latency playback; existing MediaPlayer remains
            // the fallback when the pool is not ready or a longer sound is selected.
            if(event=="lock"||event=="unlock"||event=="swipe"){
                preload(c)
                val sample=quickIds[id]
                if(sample!=null&&quickReady.contains(sample)){
                    quickStream=runCatching{quickPool?.play(sample,volume/100f,volume/100f,1,0,1f)?:0}.getOrDefault(0)
                    if(quickStream!=0)return@Runnable
                }
            }
            try{
                val attrs=AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                val mp=MediaPlayer.create(c,id,attrs,AudioManager.AUDIO_SESSION_ID_GENERATE)?:return@Runnable
                player=mp
                mp.setVolume(volume/100f,volume/100f)
                mp.setOnCompletionListener{if(player===it)stop()}
                mp.setOnErrorListener{m,_,_->if(player===m)stop();true}
                mp.start()
                handler.postDelayed({if(player===mp)stop()},(mp.duration.toLong()+1000L).coerceIn(2000L,5000L))
            }catch(_:Exception){stop()}
        }
        // [BARU] Avoid an extra main-queue hop for actual lock transitions.
        if((event=="lock"||event=="unlock"||event=="swipe")&&Looper.myLooper()==Looper.getMainLooper())work.run()
        else handler.post(work)
    }

    // [BARU] Compact localized settings with two real test actions.
    fun configure(a:Activity){
        preload(a) // [BARU] Warm samples before a test tap.
        val p=DepthStore.prefs(a)
        fun t(ms:String,en:String)=if(StudioLocale.ms(a))ms else en
        val d=a.resources.displayMetrics.density
        fun dp(v:Int)=(v*d).toInt()
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),dp(12))}
        val scroll=ScrollView(a).apply{addView(root)}
        // [BARU] Same grouped card language as the Widget Studio.
        var card=root
        fun group(ms:String,en:String){card=StudioSettingsUi.section(root,t(ms,en))}
        // [BARU] Hear the new level as soon as the slider is released.
        fun volume(event:String,title:String){
            val name=t("Kelantangan","Volume")
            val start=SoundVolume.of(p,event)
            val value=TextView(a).apply{text="$name: $start%"}
            card.addView(value)
            card.addView(SeekBar(a).apply{
                max=100;progress=start;contentDescription="$name, $title"
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(b:SeekBar?,v:Int,fromUser:Boolean){value.text="$name: $v%";if(fromUser)p.edit().putInt(SoundVolume.key(event),v).apply()}
                    override fun onStartTrackingTouch(b:SeekBar?){}
                    override fun onStopTrackingTouch(b:SeekBar?){play(a,event,true)}
                })
            })
        }
        fun test(event:String,label:String){
            card.addView(Button(a).apply{
                text=label
                isAllCaps=false
                setOnClickListener{
                    if(!allowed(a))Toast.makeText(a,t("Matikan mod senyap / Jangan Ganggu dan naikkan volume sistem.","Disable silent / Do Not Disturb and raise system volume."),Toast.LENGTH_SHORT).show()
                    else if(SoundVolume.of(p,event)==0)Toast.makeText(a,t("Naikkan kelantangan dahulu","Increase volume first"),Toast.LENGTH_SHORT).show()
                    else play(a,event,true)
                }
            })
        }
        fun choice(event:String,title:String,detail:String){
            val key=preferenceKey(event)
            card.addView(Switch(a).apply{minHeight=dp(48);showText=false;
                text=title;textSize=17f;isChecked=enabled(p,event)
                setOnCheckedChangeListener{_,v->p.edit().putBoolean(key,v).apply()}
            })
            card.addView(TextView(a).apply{text=detail;textSize=12f;setPadding(0,0,0,dp(8))})
            volume(event,title)
            test(event,t("Uji","Test")+" "+title)
            card.addView(Space(a),LinearLayout.LayoutParams(1,dp(12)))
        }
        root.addView(TextView(a).apply{text=t("Koleksi bunyi","Sound collection");textSize=19f})
        group("Kunci & buka kunci","Lock & unlock")
        choice("unlock",t("Bunyi buka kunci","Unlock Sound"),t("Hanya selepas pengesahan Android.","Only after Android authentication."))
        choice("lock",t("Bunyi kunci skrin","Lock Sound"),t("Dimainkan apabila skrin dimatikan. Jika berbunyi dua kali, matikan bunyi penguncian skrin dalam tetapan bunyi Android.","Plays when the screen is turned off. If you hear it twice, turn off the screen locking sound in Android sound settings."))
        choice("swipe",t("Bunyi leret","Swipe Sound"),t("Satu titik air lembut apabila mula meleret ke atas.","One soft water drop when an upward swipe starts."))
        group("Pengecasan","Charging")
        card.addView(Switch(a).apply{minHeight=dp(48);showText=false;
            text=t("Guna kord pengecasan","Use charging chord");isChecked=p.getBoolean("sound_charge_legacy",false)
            setOnCheckedChangeListener{_,v->p.edit().putBoolean("sound_charge_legacy",v).apply()}
        })
        choice("charge",t("Pengecasan kabel","Wired Charging"),t("Apabila pengecas kabel disambung.","When a wired charger connects."))
        choice("wireless",t("Pengecasan tanpa wayar","Wireless Charging"),t("Apabila pengecas tanpa wayar disambung.","When a wireless charger connects."))
        group("Notifikasi & mesej","Notifications & messages")
        choice("notification",t("Notifikasi masuk","Incoming Notification"),t("Bunyi tambahan pilihan untuk notifikasi lockscreen yang dibenarkan; Android mungkin turut memainkan bunyi sendiri.","Optional extra sound for permitted lockscreen notifications; Android may also play its own sound."))
        card.addView(Switch(a).apply{minHeight=dp(48);showText=false;
            text=t("Bezakan bunyi mesej masuk","Use separate received-message sound");isChecked=p.getBoolean("sound_distinguish_messages",true)
            setOnCheckedChangeListener{_,v->p.edit().putBoolean("sound_distinguish_messages",v).apply()}
        })
        volume("message_receive",t("Mesej masuk","Receive Message"))
        test("message_receive",t("Uji mesej masuk","Test Receive Message"))
        choice("message_send",t("Balasan dihantar","Send Message"),t("Apabila tindakan balas diterima aplikasi asal, bukan pengesahan mesej sampai.","When the source app accepts the reply action, not delivery confirmation."))
        root.addView(TextView(a).apply{text=t("Bunyi mematuhi mod senyap dan Jangan Ganggu. Bunyi kunci dan pengecasan memerlukan servis LockStudio aktif. Matikan bunyi sistem yang bertindih secara manual jika perlu.","Sounds respect silent and Do Not Disturb modes. Lock and charging sounds require the LockStudio service. Manually disable overlapping system sounds if desired.");textSize=12f})
        AlertDialog.Builder(a).setTitle(t("Studio bunyi","Sound Studio")).setView(scroll)
            .setPositiveButton(android.R.string.ok,null).show()
    }
}
