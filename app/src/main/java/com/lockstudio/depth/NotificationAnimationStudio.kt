package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import kotlin.math.*

// [BARU] Finite decorative lighting shared by real notification arrivals and explicit preview.
internal object NotificationAnimationStudio {
    const val DURATION=2000L // [BARU] Long enough to see the complete light effect.
    const val CARD_DURATION=950L
    private const val TEST_CHANNEL="lockstudio_animation_test"
    private const val TEST_TAG="lockstudio_animation_test"
    private const val TEST_ID=9081
    private val delivered=android.util.LruCache<String,Long>(256)
    @Synchronized fun claimArrival(key:String,post:Long):Boolean{
        if(delivered.get(key)==post)return false
        delivered.put(key,post);return true
    }
    fun motionAllowed(c:Context):Boolean=IntelligentStudio.motion(c)&&c.getSystemService(android.os.PowerManager::class.java).isInteractive&&!LockPerformance.constrained(c)
    fun cardAlpha(effect:String,q:Float):Int=if(effect=="off")255 else (255f*(q*if(effect=="fade")1f else 2f).coerceIn(0f,1f)).toInt()
    fun isTestPost(s:android.service.notification.StatusBarNotification,owner:String)=s.packageName==owner&&s.id==TEST_ID&&s.tag==TEST_TAG&&s.notification.channelId==TEST_CHANNEL
    private val ids=listOf("classic","edge","aurora","pulse","fade","off")
    val lightModes=setOf("edge","aurora","pulse")
    private val labels=listOf("Classic Spring","Edge Light","Aurora Flow","Halo Pulse","Soft Fade","Off")
    private val colors=listOf(0xffdfc393.toInt(),0xffbce9ff.toInt(),0xffb5a6ff.toInt(),0xffeb85ba.toInt(),0xffb9ec37.toInt(),Color.WHITE)
    private val colorNames=listOf("Champagne","Ice Blue","Violet","Rose","Lime","White")
    fun mode(c:Context)=DepthStore.prefs(c).getString("notification_arrival_effect","classic").orEmpty().takeIf{it in ids}?:"classic"
    fun color(c:Context)=DepthStore.prefs(c).getInt("notification_effect_color",colors[0]) or 0xff000000.toInt()
    private fun t(c:Context,m:String,e:String)=IntelligentStudio.t(c,m,e)
    private fun tint(color:Int,alpha:Float)=(color and 0xffffff) or ((alpha.coerceIn(0f,255f).toInt()) shl 24)
    fun draw(c:Canvas,w:Float,h:Float,style:String,col:Int,progress:Float){
        if(style !in lightModes||w<=1||h<=1)return
        val q=progress.coerceIn(0f,1f)
        val envelope=sin(Math.PI*q).toFloat().coerceIn(0f,1f).pow(.65f)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        val edge=max(2f,w*.022f)
        // [BARU] Keep light at the perimeter, away from the fingerprint target.
        val limit=h*.98f
        when(style){
            "edge"->{
                paint.style=Paint.Style.STROKE
                for(i in 3 downTo 1){
                    val stroke=edge*i
                    paint.strokeWidth=stroke;paint.color=tint(col,envelope*if(i==1)245f else 46f)
                    val inset=stroke/2
                    c.drawRoundRect(RectF(inset,inset,w-inset,limit-inset),w*.065f,w*.065f,paint)
                }
            }
            "aurora"->{
                val head=limit*q
                val span=limit*.32f
                for(side in 0..1){
                    val x=if(side==0)0f else w-edge*1.8f
                    paint.shader=LinearGradient(0f,head-span,0f,head+span,
                        intArrayOf(tint(col,0f),tint(col,245f*envelope),tint(0xffd3e8ff.toInt(),160f*envelope),tint(col,0f)),
                        floatArrayOf(0f,.42f,.65f,1f),Shader.TileMode.CLAMP)
                    c.drawRect(x,0f,x+edge*1.8f,limit,paint)
                }
                paint.shader=null
            }
            "pulse"->{
                paint.style=Paint.Style.STROKE
                val cx=w/2;val cy=h*.40f
                for(i in 0..1){
                    val fraction=(q+i*.19f).coerceAtMost(1f)
                    paint.strokeWidth=max(2f,w*.014f);paint.color=tint(col,215f*envelope*(1f-fraction*.35f))
                    c.drawCircle(cx,cy,w*(.14f+.30f*fraction),paint)
                }
            }
        }
    }
    // [BARU] Real Android test post. Explicit user action, silent, auto-expires.
    private fun testReady(a:Activity):Boolean{
        val p=DepthStore.prefs(a)
        fun info(m:String,e:String){android.widget.Toast.makeText(a,t(a,m,e),android.widget.Toast.LENGTH_LONG).show()}
        if(!LockNotificationService.connected){info("Aktifkan Notification Access dahulu.","Enable Notification Access first.");return false}
        if(!p.getBoolean("glass_notifications",true)){info("Hidupkan notifikasi lockscreen dahulu.","Enable lockscreen notifications first.");return false}
        if(!p.getBoolean("overlay_enabled",false)){info("Hidupkan LockStudio lockscreen dahulu.","Enable the LockStudio lockscreen first.");return false}
        if(a.packageName in p.getStringSet("hidden_notification_apps",emptySet()).orEmpty()){info("Benarkan LockStudio dalam privasi aplikasi dahulu.","Unhide LockStudio in per-app privacy first.");return false}
        if(android.os.Build.VERSION.SDK_INT>=33&&a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),9282)
            info("Benarkan notifikasi, kemudian tekan ujian sekali lagi.","Allow notifications, then tap the test again.");return false
        }
        val manager=a.getSystemService(android.app.NotificationManager::class.java)
        if(!manager.areNotificationsEnabled()){info("Notifikasi Android untuk LockStudio dimatikan.","Android notifications for LockStudio are disabled.");return false}
        manager.createNotificationChannel(android.app.NotificationChannel(TEST_CHANNEL,"LockStudio animation test",android.app.NotificationManager.IMPORTANCE_DEFAULT).apply{
            setSound(null,null);enableVibration(false);setShowBadge(false);lockscreenVisibility=android.app.Notification.VISIBILITY_PUBLIC
        })
        if(manager.getNotificationChannel(TEST_CHANNEL)?.importance==android.app.NotificationManager.IMPORTANCE_NONE){
            info("Saluran ujian dimatikan dalam tetapan notifikasi Android.","Test channel is disabled in Android notification settings.");return false
        }
        return true
    }
    private fun scheduleTest(a:Activity){
        val app=a.applicationContext
        val manager=app.getSystemService(android.app.NotificationManager::class.java)
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        manager.cancel(TEST_TAG,TEST_ID)
        handler.postDelayed({
            runCatching{
                val notification=android.app.Notification.Builder(app,TEST_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("LockStudio · "+t(app,"Ujian animasi","Animation test"))
                    .setContentText(t(app,"Notifikasi ujian sebenar","Real test notification"))
                    .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
                    .setAutoCancel(true).setTimeoutAfter(30000L).build()
                manager.notify(TEST_TAG,TEST_ID,notification)
            }
        },10000L)
        android.widget.Toast.makeText(a,t(a,"Kunci telefon, kemudian hidupkan skrin tanpa unlock. Ujian tiba dalam 10 saat.","Lock the phone, then wake the screen without unlocking. Test arrives in 10 seconds."),android.widget.Toast.LENGTH_LONG).show()
    }
    fun show(a:Activity,changed:()->Unit){
        val prefs=DepthStore.prefs(a)
        var effect=ids.indexOf(mode(a)).coerceAtLeast(0)
        var selected=colors.indexOf(color(a)).coerceAtLeast(0)
        var playing=true
        var phase=0.5f
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(StudioSettingsUi.dp(a,16),0,StudioSettingsUi.dp(a,16),StudioSettingsUi.dp(a,16))}
        root.addView(TextView(a).apply{text=t(a,"Pratonton automatik setiap pilihan. Tekan Pause untuk lihat kesan pada mana-mana frame.","Every selection previews automatically. Pause to inspect any frame.");textSize=13f})
        val description=TextView(a).apply{textSize=13f;setTextColor(0xffdfc393.toInt());setPadding(0,8,0,8)}
        val status=TextView(a).apply{textSize=12f;setTextColor(0xffb4b8c2.toInt())}
        val descriptionsMs=listOf("Kad meluncur masuk dengan lantunan.","Cahaya terang mengelilingi tepi skrin.","Cahaya mengalir dari atas ke bawah.","Gelang cahaya mengembang dan pudar.","Kad muncul perlahan tanpa cahaya.","Tiada animasi; kad terus muncul.")
        val descriptionsEn=listOf("Card slides in with a spring.","Bright light outlines the screen.","Light flows down the edges.","Light rings expand and fade.","Card fades in without lighting.","No animation; card appears immediately.")
        val preview=object:View(a){
            private val p=Paint(Paint.ANTI_ALIAS_FLAG)
            private var start=0L
            fun replay(){start=SystemClock.uptimeMillis();invalidate()}
            override fun onAttachedToWindow(){super.onAttachedToWindow();replay()}
            override fun onDraw(c:Canvas){
                super.onDraw(c)
                val h=height.toFloat()-8f
                val w=min(width.toFloat()-8f,h*.48f)
                if(w<=1||h<=1)return
                c.drawColor(0xff101217.toInt())
                c.save();c.translate((width-w)/2,4f);c.clipRect(0f,0f,w,h)
                p.color=0xff080a10.toInt();c.drawRoundRect(RectF(0f,0f,w,h),w*.085f,w*.085f,p)
                val animate=playing&&android.animation.ValueAnimator.areAnimatorsEnabled()
                val elapsed=(SystemClock.uptimeMillis()-start).coerceAtLeast(0L)
                val cycle=elapsed%(DURATION+800L)
                val q=if(animate)(cycle.toFloat()/DURATION).coerceIn(0f,1f) else phase
                val effectId=ids[effect]
                val cardQ=if(animate)(cycle.toFloat()/CARD_DURATION).coerceIn(0f,1f) else q
                p.color=0xffdfc393.toInt();p.textSize=w*.19f;p.textAlign=Paint.Align.CENTER;c.drawText("09:41",w/2,h*.24f,p)
                p.color=0xff9499a4.toInt();p.textSize=w*.044f;c.drawText("LOCKSTUDIO",w/2,h*.29f,p)
                val opacity=cardAlpha(effectId,cardQ)/255f
                val dy=if(effectId=="classic")h*.09f*(1f-android.view.animation.OvershootInterpolator(1.15f).getInterpolation(cardQ)) else 0f
                p.color=tint(0xff343943.toInt(),235f*opacity)
                c.drawRoundRect(RectF(w*.08f,h*.50f+dy,w*.92f,h*.66f+dy),w*.065f,w*.065f,p)
                p.color=tint(Color.WHITE,255f*opacity);p.textSize=w*.045f
                c.drawText(t(a,"Contoh notifikasi","Sample notification"),w/2,h*.565f+dy,p)
                p.textSize=w*.036f;c.drawText(t(a,"Pratonton sahaja","Preview only"),w/2,h*.61f+dy,p)
                NotificationAnimationStudio.draw(c,w,h,effectId,colors[selected],q)
                p.color=0xff666b74.toInt();c.drawRoundRect(RectF(w*.35f,h*.95f,w*.65f,h*.96f),w*.01f,w*.01f,p)
                c.restore()
                if(animate&&effectId!="off"&&isShown&&windowVisibility==VISIBLE)postInvalidateOnAnimation()
            }
        }
        root.addView(preview,LinearLayout.LayoutParams(-1,StudioSettingsUi.dp(a,290)))
        root.addView(description);root.addView(status)
        val group=StudioSettingsUi.section(root,t(a,"Gaya & warna","Style & color"))
        val scrub=android.widget.SeekBar(a).apply{max=100;progress=50;contentDescription=t(a,"Frame animasi","Animation frame")}
        val playback=Button(a).apply{isAllCaps=false}
        fun update(replay:Boolean=true){
            description.text=labels[effect]+" · "+(if(StudioLocale.ms(a))descriptionsMs[effect] else descriptionsEn[effect])
            status.text=when{
                !android.animation.ValueAnimator.areAnimatorsEnabled()->t(a,"Animasi sistem dimatikan. Gunakan slider untuk lihat frame.","System animations are disabled. Use the slider to inspect frames.")
                !IntelligentStudio.motion(a)->t(a,"Reduce Motion aktif: preview sahaja bergerak; lockscreen tidak.","Reduce Motion is active: only the preview animates, not the lockscreen.")
                LockPerformance.constrained(a)->t(a,"Mod prestasi ringan: kesan sebenar dijeda.","Reduced performance mode: live effects are paused.")
                else->t(a,"Preview berulang; kesan sebenar 2 saat.","Looping preview; live light effect lasts 2 seconds.")
            }
            playback.text=if(playing)t(a,"Pause preview","Pause preview") else t(a,"Play preview","Play preview")
            if(replay)preview.replay() else preview.invalidate()
        }
        fun spinner(title:String,choices:List<String>,initial:Int,select:(Int)->Unit){
            group.addView(TextView(a).apply{text=title})
            group.addView(Spinner(a).apply{
                adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,choices);setSelection(initial)
                onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
                    override fun onItemSelected(parent:android.widget.AdapterView<*>?,v:View?,position:Int,id:Long){select(position);playing=true;update()}
                    override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
                }
            })
        }
        spinner(t(a,"Kesan ketibaan","Arrival effect"),labels,effect){effect=it}
        spinner(t(a,"Warna cahaya","Light color"),colorNames,selected){selected=it}
        group.addView(playback);playback.setOnClickListener{playing=!playing;update()}
        group.addView(TextView(a).apply{text=t(a,"Lihat frame secara manual","Inspect animation frame")})
        group.addView(scrub)
        scrub.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(bar:android.widget.SeekBar?,progress:Int,fromUser:Boolean){if(fromUser){playing=false;phase=progress/100f;update(false)}}
            override fun onStartTrackingTouch(bar:android.widget.SeekBar?){}
            override fun onStopTrackingTouch(bar:android.widget.SeekBar?){}
        })
        fun save(){prefs.edit().putString("notification_arrival_effect",ids[effect]).putInt("notification_effect_color",colors[selected]).apply();changed()}
        val test=StudioSettingsUi.section(root,t(a,"Ujian sebenar","Real device test"))
        val dialog=AlertDialog.Builder(a).setTitle("Notification Animation Studio").setView(ScrollView(a).apply{addView(root)})
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t(a,"Guna","Apply")){_,_->save()}.create()
        StudioSettingsUi.row(test,t(a,"Guna & hantar ujian (10 saat)","Apply & send test (10 seconds)")){
            if(!testReady(a))return@row
            save();dialog.dismiss();scheduleTest(a)
        }
        update();dialog.show()
    }
}
