package com.lockstudio.depth

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.accessibility.AccessibilityManager

// [BARU] Standard Android post-unlock recovery. No root, Shizuku, ADB,
// foreground watchdog, permission modification or background Activity launch.
class BootRecoveryReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==BootRecovery.RETURN)return // Starting the process was the whole purpose.
        if(intent.action==BootRecovery.ROUTINE){RoutineEngine.check(0L);return} // [BARU]
        if(intent.action==BootRecovery.WATCH){LockGuard.watch(context);return}
        if(intent.action!=Intent.ACTION_BOOT_COMPLETED&&intent.action!=Intent.ACTION_MY_PACKAGE_REPLACED)return
        BootRecovery.recover(context,recordEvent=true)
        // [BARU] Restart the Bank Shield watcher and restore any paused accessibility.
        runCatching{ BankShield.onBoot(context) }
    }
}

internal object BootRecovery{
    const val RETURN="com.lockstudio.depth.RETURN"
    /** After each crash Android waits four times longer before it starts the services again, soon more than
     *  a minute. It also starts them whenever the process starts, so a one-time alarm brings them back. */
    fun returnSoon(c:Context){
        // An app that crashes while starting would only crash again; there the longer waits are right.
        if(SystemClock.elapsedRealtime()-android.os.Process.getStartElapsedRealtime()<3000L)return
        alarm(c,RETURN,android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,5000L)
    }
    const val WATCH="com.lockstudio.depth.WATCH"
    /** A process that Android ends cannot ask to come back, and after a crash or a freeze Android can leave it
     *  stopped for minutes. This alarm is already waiting then. It never wakes the phone: if it is due while
     *  the phone sleeps, it comes at the next wake. Each call replaces the previous alarm. */
    fun watch(c:Context,delay:Long)=alarm(c,WATCH,android.app.AlarmManager.ELAPSED_REALTIME,delay)
    fun stopWatch(c:Context)=c.getSystemService(android.app.AlarmManager::class.java).cancel(pending(c,WATCH))
    const val ROUTINE="com.lockstudio.depth.ROUTINE" // [BARU]
    /** The next time window of a routine. It never wakes the phone. */
    fun routine(c:Context,delay:Long)=alarm(c,ROUTINE,android.app.AlarmManager.ELAPSED_REALTIME,delay)
    fun cancelRoutine(c:Context)=c.getSystemService(android.app.AlarmManager::class.java).cancel(pending(c,ROUTINE))
    private fun pending(c:Context,action:String)=android.app.PendingIntent.getBroadcast(c,0,
        Intent(action,null,c,BootRecoveryReceiver::class.java),android.app.PendingIntent.FLAG_IMMUTABLE)
    private fun alarm(c:Context,action:String,type:Int,delay:Long)=
        c.getSystemService(android.app.AlarmManager::class.java).set(type,SystemClock.elapsedRealtime()+delay,pending(c,action))
    private var lastAttempt=-30000L
    private val recoveryHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val retryToken=Any() // [BARU] Bounded retries, not a permanent watchdog.
    private fun storageReady(c:Context)=runCatching{
        c.getSystemService(UserManager::class.java).isUserUnlocked
    }.getOrDefault(false)
    private fun accessEnabled(c:Context)=runCatching{
        c.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any{val i=it.resolveInfo.serviceInfo
                i.packageName==c.packageName&&i.name==LockscreenAccessibilityService::class.java.name}
    }.getOrDefault(false)
    private fun notificationGranted(c:Context)=runCatching{
        c.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(c,LockNotificationService::class.java))
    }.getOrDefault(false)

    // [BARU] Android itself binds enabled accessibility and wallpaper services.
    // Only the documented notification-listener rebind API is callable by this app.
    @Synchronized fun recover(context:Context,recordEvent:Boolean=false,manual:Boolean=false){
        val c=context.applicationContext
        if(!storageReady(c))return
        val p=DepthStore.prefs(c)
        if(!manual&&!p.getBoolean("boot_recovery_enabled",true))return
        if(recordEvent)p.edit().putLong("boot_recovery_last_event",System.currentTimeMillis()).apply()
        if(!notificationGranted(c)||LockNotificationService.connected)return
        val now=SystemClock.elapsedRealtime()
        if(now-lastAttempt<15000L)return
        lastAttempt=now
        runCatching{NotificationListenerService.requestRebind(ComponentName(c,LockNotificationService::class.java))}
    }

    // [BARU] Retry only documented notification rebind after a disconnection.
    // Every retry checks user permission, preference and current connection.
    fun notificationDisconnected(context:Context){
        val c=context.applicationContext
        recoveryHandler.removeCallbacksAndMessages(retryToken)
        recover(c)
        for(delay in longArrayOf(16000L,32000L)){
            recoveryHandler.postAtTime({recover(c)},retryToken,SystemClock.uptimeMillis()+delay)
        }
    }
    fun notificationConnected(){recoveryHandler.removeCallbacksAndMessages(retryToken)}

    fun show(a:Activity){
        val ms=StudioLocale.ms(a)
        fun t(m:String,e:String)=if(ms)m else e
        if(!storageReady(a))return
        recover(a,manual=true)
        val p=DepthStore.prefs(a)
        val access=accessEnabled(a)
        val notification=notificationGranted(a)
        val text=buildString{
            append(t("Pemulihan automatik: ","Automatic recovery: "))
            append(if(p.getBoolean("boot_recovery_enabled",true))t("Aktif","On")else t("Mati","Off"))
            append("\n\nAccessibility: ")
            append(when{
                !access->t("Kebenaran belum diberikan","Permission not granted")
                !LockscreenAccessibilityService.recoveryConnected->t("Dibenarkan, servis belum bersambung","Granted, service not connected")
                !p.getBoolean("overlay_enabled",false)->t("Bersambung, lockscreen dimatikan","Connected, lockscreen disabled")
                else->t("Bersambung","Connected")
            })
            append("\nNotification Access: ")
            append(when{
                !notification->t("Kebenaran belum diberikan","Permission not granted")
                LockNotificationService.connected->t("Bersambung","Connected")
                else->t("Dibenarkan, menunggu sambungan","Granted, awaiting connection")
            })
            append("\nWallpaper: ")
            append(if(DepthStore.hasArtwork(a))t("Fail tersimpan dikesan","Saved files detected")else t("Belum dipilih","Not selected"))
            val at=p.getLong("boot_recovery_last_event",0L)
            if(at>0L){
                append("\n");append(t("Isyarat boot / update terakhir: ","Last boot / update signal: "))
                append(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at)))
            }
            append("\n\n");append(t("Selepas restart, masukkan PIN Android dahulu. Kunci dan hidupkan skrin semula. Jika Accessibility tidak bersambung, semak kebenaran dalam tetapan Android. LockStudio tidak boleh mengaktifkan kebenaran sendiri.",
                "After restart, enter the Android PIN first. Turn the screen off and on again. If Accessibility is not connected, check Android settings. LockStudio cannot grant its own permissions."))
        }
        AlertDialog.Builder(a).setTitle(t("Pemulihan servis","Service recovery")).setMessage(text)
            .setPositiveButton(t("Accessibility","Accessibility")){_,_->runCatching{a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))}}
            .setNeutralButton("Notification Access"){_,_->runCatching{a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}}
            .setNegativeButton(android.R.string.ok,null).show()
    }
}
