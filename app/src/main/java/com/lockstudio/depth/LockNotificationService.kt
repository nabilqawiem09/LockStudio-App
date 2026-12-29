package com.lockstudio.depth

import android.app.Notification
import android.app.admin.DevicePolicyManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.app.KeyguardManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

// [BARU] Apply per-app lockscreen privacy before reading media state or sending alerts.
internal object LockAppPrivacy {
    fun hidden(p:SharedPreferences)=p.getStringSet("hidden_notification_apps",emptySet()).orEmpty()
    fun visible(pkg:String,hidden:Set<String>)=pkg.isNotBlank()&&pkg !in hidden

    inline fun <T:Any> player(sessions:List<T>,hidden:Set<String>,preferred:String?,
        source:(T)->String,state:(T)->Int,retained:(T)->Boolean):T? {
        var playing:T?=null
        var paused:T?=null
        for(session in sessions){
            val pkg=source(session)
            if(!visible(pkg,hidden))continue
            // [BARU] Once playing, only a preferred source could outrank it.
            if(playing!=null&&pkg!=preferred)continue
            when(state(session)){
                android.media.session.PlaybackState.STATE_PLAYING -> {
                    if(preferred.isNullOrBlank()||pkg==preferred)return session
                    if(playing==null)playing=session
                }
                android.media.session.PlaybackState.STATE_PAUSED ->
                    if(paused==null&&retained(session))paused=session
            }
        }
        return playing?:paused
    }
}

// [BARU] One fail-closed privacy policy for the listener and the user-facing status.
internal object LockPreviewPrivacy {
    enum class State(val mode:Int){BLOCKED(0),SYSTEM_HIDDEN(1),APP_HIDDEN(1),ALLOWED(2)}
    const val DEFAULT_OPT_IN=true // [BARU] One UI-style previews still obey Android and channel privacy.
    const val NO_RANKING_OVERRIDE=Int.MIN_VALUE // [BARU] API 28-30 have no per-ranking override API.
    fun rankingOverride(sdk:Int,value:Int)=if(sdk>=31)value else NO_RANKING_OVERRIDE // [BARU]
    fun state(show:Boolean,allow:Boolean,blockAll:Boolean,blockPrivate:Boolean,optIn:Boolean):State=when{
        !show||blockAll->State.BLOCKED
        !allow||blockPrivate->State.SYSTEM_HIDDEN
        !optIn->State.APP_HIDDEN
        else->State.ALLOWED
    }
    fun read(c:Context):State=try{
        val disabled=c.getSystemService(DevicePolicyManager::class.java).getKeyguardDisabledFeatures(null)
        state(Settings.Secure.getInt(c.contentResolver,"lock_screen_show_notifications",0)==1,
            Settings.Secure.getInt(c.contentResolver,"lock_screen_allow_private_notifications",0)==1,
            disabled and DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS!=0,
            disabled and DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS!=0,
            DepthStore.prefs(c).getBoolean("lock_notification_previews",DEFAULT_OPT_IN)) // [BARU]
    }catch(_:Exception){State.BLOCKED}
    // [BARU] Report the earliest effective privacy gate. A weaker app option
    // must never mask an Android or device-policy restriction.
    enum class Blocker { ANDROID_BLOCKED, SYSTEM_PRIVATE, APP_PREVIEW, STRICT_IDENTITY, NONE }
    fun blocker(state:State,strict:Boolean):Blocker=when(state){
        State.BLOCKED->Blocker.ANDROID_BLOCKED
        State.SYSTEM_HIDDEN->Blocker.SYSTEM_PRIVATE
        State.APP_HIDDEN->Blocker.APP_PREVIEW
        State.ALLOWED->if(strict)Blocker.STRICT_IDENTITY else Blocker.NONE
    }
    fun status(c:Context):String{
        fun t(ms:String,en:String)=if(StudioLocale.ms(c))ms else en
        return when(blocker(read(c),StudioV16.strictNotifications(c))){
            Blocker.ANDROID_BLOCKED->t("Android menyekat notifikasi skrin kunci.","Android blocks lockscreen notifications.")
            Blocker.SYSTEM_PRIVATE->t("Android menyembunyikan kandungan sensitif. Buka tetapan sistem untuk memilih paparan.","Android hides sensitive content. Open system settings to choose visibility.")
            Blocker.APP_PREVIEW->t("Preview kandungan LockStudio dimatikan. Hidupkan pilihan di atas jika mahu melihat mesej sebelum unlock.","LockStudio content previews are off. Enable the option above to see messages before unlock.")
            Blocker.STRICT_IDENTITY->t("Identiti aplikasi sahaja aktif. Matikan pilihan itu untuk melihat kandungan yang dibenarkan.","App identity only is active. Turn it off to see permitted content.")
            Blocker.NONE->t("Preview dibenarkan. Notifikasi rahsia dan saluran yang disembunyikan kekal dilindungi.","Previews permitted. Secret notifications and hidden channels remain protected.")
        }
    }
}

// [BARU] Live previews follow Android visibility and explicit user consent.
// Original notification actions remain authenticated; never persist or transmit contents.
class LockNotificationService : NotificationListenerService() {
    companion object {
        data class Card(val app: String, val count: Int)
        // [BARU] Current notification messages only; not a verified unread count.
        data class ChatMessage(val sender:String,val body:String,val timestamp:Long)
        data class Entry(val key: String, val app: String, val title: String,
                         val body: String, val canOpen: Boolean, val replyLabel: String?,
                         val postTime: Long = 0L, val image: Bitmap? = null,
                         val redacted: Boolean = false,
                         val packageName:String = "", val appIcon:Bitmap? = null, val clearable:Boolean = false,
                         // [BARU] Defaults preserve existing Entry callers and redacted previews.
                         val conversationTitle:String = "", val chatMessages:List<ChatMessage> = emptyList(),
                         // [BARU] Conversation identity is separate from its display name and action key.
                         val chatIdentity:String? = null, val latestSender:String = "",
                         // [BARU] Real notification glyph and color, independent of the full launcher icon.
                         val dotIcon:Bitmap? = null, val dotColor:Int = 0,
                         val activityCategory:String = "", val ongoing:Boolean = false,
                         val progress:Float = -1f) // [BARU] The app's own progress, 0 to 1.
        @Volatile internal var cards: List<Card> = emptyList()
            private set
        @Volatile internal var connected = false
            private set
        @Volatile private var instance: LockNotificationService? = null
        internal fun unlocked(context: Context): Boolean {
            val km = context.getSystemService(KeyguardManager::class.java)
            val pm = context.getSystemService(PowerManager::class.java)
            return pm.isInteractive && !km.isDeviceLocked && !km.isKeyguardLocked
        }
        // [BARU] Lock-screen previews are separately authorized and policy-filtered.
        // [BARU] Only the selected player's public transport notification may supply fallback metadata.
        internal fun mediaTrack(pkg:String):SmartWidgets.Track? = instance?.let { service ->
            runCatching {
                val sbn=service.eligible(LockAppPrivacy.hidden(service.prefs),true).firstOrNull { it.packageName==pkg && service.isMediaTransport(it.notification) && it.notification.visibility==Notification.VISIBILITY_PUBLIC } ?: return@runCatching null
                val rank=Ranking()
                if(service.currentRanking?.getRanking(sbn.key,rank)!=true)return@runCatching null
                if(service.safeLockscreenVisibility(rank) in listOf(Notification.VISIBILITY_PRIVATE,Notification.VISIBILITY_SECRET) || rank.channel?.lockscreenVisibility in listOf(Notification.VISIBILITY_PRIVATE,Notification.VISIBILITY_SECRET))return@runCatching null
                val n=sbn.notification
                SmartWidgets.Track(n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),service.notificationImage(n))
            }.getOrNull()
        }
        /** The skip button on the app's own media notification, for sessions that do not announce one. */
        internal fun mediaSkip(pkg:String,forward:Boolean):android.app.PendingIntent? = instance?.let { service ->
            runCatching {
                service.eligible(LockAppPrivacy.hidden(service.prefs),true)
                    .firstOrNull { it.packageName==pkg && service.isMediaTransport(it.notification) }
                    ?.notification?.actions?.firstOrNull { SkipWords.matches(it.title?.toString(),forward) }?.actionIntent
            }.getOrNull()
        }
        // [BARU] Only whether a call notification exists; null without notification access.
        internal fun callNotice(): Boolean? = instance?.takeIf { connected }?.let { service ->
            runCatching { service.activeNotifications?.any {
                it.notification.category == android.app.Notification.CATEGORY_CALL } }.getOrNull()
        }
        /** The app that shows a call notification, if any. */
        internal fun callPackage(): String? = instance?.takeIf { connected }?.let { service ->
            runCatching { service.activeNotifications?.firstOrNull {
                it.notification.category == android.app.Notification.CATEGORY_CALL }?.packageName }.getOrNull()
        }
        internal fun lockEntries(): List<Entry> = instance?.readLockEntries().orEmpty()
        // [BARU] App names only; access follows existing Android authentication.
        internal fun notificationApps(context:Context):List<Pair<String,String>>{
            if(!unlocked(context))return emptyList()
            val active=instance?.let{s->runCatching{s.eligible(includeMedia=true).distinctBy{it.packageName}.map{it.packageName to s.appLabel(it.packageName,it)}}.getOrDefault(emptyList())}.orEmpty()
            val hidden=LockAppPrivacy.hidden(DepthStore.prefs(context)) // [BARU] Include media-only apps in the picker.
            return (active+hidden.map{it to it}).distinctBy{it.first}.sortedBy{it.second.lowercase()}
        }
        // [BARU] Explicit swipe dismissal of a currently visible, clearable notification.
        internal fun clearVisible(key:String,postTime:Long):Boolean = instance?.clearFromLockscreen(key,postTime)==true
        internal fun entries(context: Context): List<Entry> =
            if (unlocked(context)) instance?.readEntries().orEmpty() else emptyList()
        internal fun open(context: Context, key: String): Boolean =
            unlocked(context) && instance?.openOriginal(context,key) == true
        // [BARU] Capture the exact source action before authentication, not a guessed chat URI.
        internal fun prepareOpen(key:String?,postTime:Long?):String? =
            if(key==null)null else instance?.prepareOriginal(key,postTime)
        internal fun discardOpen(token:String?){if(token!=null)instance?.openTickets?.remove(token)}
        internal fun openPrepared(context:Context,token:String?):Boolean {
            if(token==null)return false
            if(!unlocked(context)){discardOpen(token);return false}
            return instance?.sendPrepared(context,token)==true
        }
        internal fun showOpenUnavailable(context:Context){
            android.widget.Toast.makeText(context,if(StudioLocale.ms(context))
                "Tindakan asal tidak tersedia. Buka perbualan melalui aplikasi asal."
                else "Original action unavailable. Open the conversation in its source app.",android.widget.Toast.LENGTH_SHORT).show()
        }
        internal fun reply(context: Context, key: String, message: String, expectedPost: Long? = null): Boolean =
            unlocked(context) && instance?.replyOriginal(key, message, expectedPost) == true
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { DepthStore.prefs(this) }
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "glass_notifications" || key == "lock_notification_previews" || key == "notification_dot_mode" || key=="hidden_notification_apps" || key=="v16_private_notifications" || key=="v16_adaptive_density" || key in NotificationRules.keys) // [BARU]
            handler.post { resetMessageImages(); refreshCards() }
    }
    private var previewCache: List<Entry> = emptyList()
    private var previewAt = 0L
    private var previewPolicy = -1
    private var previewsDirty = true
    // [BARU] MessagingStyle images use only Android-granted content URIs.
    private val imageWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private val imageCache=android.util.LruCache<String,Bitmap>(12)
    private val imagePending=mutableSetOf<String>()
    private val imageUnavailable=android.util.LruCache<String,Boolean>(48)
    private var imageGeneration=0
    private fun resetMessageImages(){
        imageGeneration++;imageCache.evictAll();imagePending.clear();imageUnavailable.evictAll()
    }
    private fun messageImage(sbn:StatusBarNotification,messages:List<Notification.MessagingStyle.Message>):Bitmap? {
        val msg=messages.lastOrNull{it.dataMimeType?.startsWith("image/")==true&&it.dataUri!=null}?:return null
        val uri=msg.dataUri?:return null
        if(uri.scheme!="content")return null
        // Do not try to access a chat provider without the source's grant.
        if(checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return null
        val key=sbn.key+":"+sbn.postTime+":"+msg.timestamp
        imageCache.get(key)?.let{return it}
        if(imageUnavailable.get(key)==true||key in imagePending||imagePending.size>=12)return null
        imagePending.add(key);val generation=imageGeneration
        try{imageWorker.execute{
            val b=try{
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver,uri)){decoder,info,_->
                    val width=info.size.width;val height=info.size.height
                    require(width>0&&height>0&&width.toLong()*height<=100_000_000L)
                    val scale=minOf(1f,720f/maxOf(width,height))
                    decoder.setTargetSize((width*scale).toInt().coerceAtLeast(1),(height*scale).toInt().coerceAtLeast(1))
                    decoder.allocator=android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }catch(_:Exception){null}
            handler.post{
                if(generation!=imageGeneration||!connected)return@post
                imagePending.remove(key)
                if(b!=null)imageCache.put(key,b) else imageUnavailable.put(key,true)
                previewsDirty=true
            }
        }}catch(_:java.util.concurrent.RejectedExecutionException){imagePending.remove(key)}
        return null
    }

    override fun onListenerConnected() {
        sourceLabels.evictAll()
        super.onListenerConnected()
        instance = this
        connected = true
        BootRecovery.notificationConnected() // [BARU] Cancel unnecessary reconnect retries.
        prefs.registerOnSharedPreferenceChangeListener(changes)
        // [BARU] Seed existing posts so reconnecting does not play old notifications.
        playedPosts.evictAll()
        runCatching{activeNotifications.orEmpty().forEach{playedPosts.put(it.key,it.postTime)}}
        refreshCards()
    }

    // [BARU] Android 9-11 have no ranking override API. Treat that as “no override”
    // and continue enforcing global policy, channel visibility and notification visibility.
    private fun safeLockscreenVisibility(rank: Ranking): Int =
        if (Build.VERSION.SDK_INT >= 31) LockPreviewPrivacy.rankingOverride(Build.VERSION.SDK_INT,rank.lockscreenVisibilityOverride)
        else LockPreviewPrivacy.NO_RANKING_OVERRIDE

    private val playedPosts=android.util.LruCache<String,Long>(160)
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshCards()
        if(sbn!=null){maybePlayNotification(sbn);runCatching{remember(sbn)}} // [BARU]
    }
    // [BARU] Optional history. What an app marks as secret is never kept, and an app whose text is
    // hidden here leaves only its name and time.
    private fun remember(sbn:StatusBarNotification){
        if(NotificationHistory.days(this)==0||sbn.user!=Process.myUserHandle()||sbn.packageName==packageName||
            !LockAppPrivacy.visible(sbn.packageName,LockAppPrivacy.hidden(prefs)))return
        val n=sbn.notification
        if(n.visibility==Notification.VISIBILITY_SECRET||isMediaTransport(n)||
            n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE)!=0)return
        val rank=Ranking()
        if(currentRanking?.getRanking(sbn.key,rank)!=true||safeLockscreenVisibility(rank)==Notification.VISIBILITY_SECRET||
            rank.channel?.lockscreenVisibility==Notification.VISIBILITY_SECRET)return
        val private=sbn.packageName in NotificationRules.read(prefs).privateApps
        val title=if(private)"" else n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().take(160)
        val body=if(private)"" else (n.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?:n.extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().take(NotificationHistoryPolicy.BODY)
        if(!private&&title.isBlank()&&body.isBlank())return
        NotificationHistory.add(this,PastNotification(sbn.key,sbn.postTime,sbn.packageName,appLabel(sbn.packageName,sbn),title,body))
    }
    // [BARU] Only a fresh, permitted lockscreen alert. No original sound is changed.
    private fun maybePlayNotification(sbn:StatusBarNotification){
        val prior=playedPosts.get(sbn.key)
        playedPosts.put(sbn.key,sbn.postTime)
        if(!LockAppPrivacy.visible(sbn.packageName,LockAppPrivacy.hidden(prefs))||RoutineEngine.notices==2)return // [BARU]
        if(!connected||!prefs.getBoolean("sound_notification",false)||!prefs.getBoolean("overlay_enabled",false)||
            !prefs.getBoolean("glass_notifications",true)||lockPolicy()==0||
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked||sbn.user!=Process.myUserHandle()||
            sbn.packageName==packageName||prior==sbn.postTime||
            (System.currentTimeMillis()-sbn.postTime) !in 0L..4000L)return
        val n=sbn.notification
        if(n.visibility==Notification.VISIBILITY_SECRET||isMediaTransport(n)||
            (n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE))!=0||
            (prior!=null&&(n.flags and Notification.FLAG_ONLY_ALERT_ONCE)!=0))return
        val rank=Ranking()
        val map=currentRanking?:return
        if(!map.getRanking(sbn.key,rank)||!rank.matchesInterruptionFilter()||
            rank.importance<android.app.NotificationManager.IMPORTANCE_DEFAULT||
            safeLockscreenVisibility(rank)==Notification.VISIBILITY_SECRET||
            rank.channel?.lockscreenVisibility==Notification.VISIBILITY_SECRET||
            rank.channel?.sound==null)return
        val isMessage=n.category==Notification.CATEGORY_MESSAGE||
            n.extras?.getString(Notification.EXTRA_TEMPLATE)==Notification.MessagingStyle::class.java.name
        StudioSound.play(this,if(isMessage&&prefs.getBoolean("sound_distinguish_messages",true))"message_receive" else "notification")
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refreshCards()
    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) = refreshCards()

    // [BARU] Media transport is displayed exclusively by SmartWidgetRenderer.
    // Filter our own cards only; never cancel Android's original media notification.
    // Keep ordinary messages and alerts from the same music/video app.
    private fun isMediaTransport(n:Notification):Boolean=runCatching{
        val extras=n.extras
        val template=extras?.getString(Notification.EXTRA_TEMPLATE)
        val session=extras?.containsKey(Notification.EXTRA_MEDIA_SESSION)==true
        val mediaStyle=template==Notification.MediaStyle::class.java.name||
            template==Notification.DecoratedMediaCustomViewStyle::class.java.name
        session||mediaStyle||n.category==Notification.CATEGORY_TRANSPORT
    }.getOrDefault(false)
    // [BARU] Exclude hidden sources before applying the list cap. The unlocked
    // picker can still manage music privacy with notification cards switched off.
    private fun eligible(hidden:Set<String> = emptySet(),includeMedia:Boolean=false): List<StatusBarNotification> {
        if (!connected || (!includeMedia&&!prefs.getBoolean("glass_notifications", true))) return emptyList()
        return try {
            val user=Process.myUserHandle()
            activeNotifications.orEmpty().filter {
                it.user==user && LockAppPrivacy.visible(it.packageName,hidden) &&
                (it.packageName != packageName || NotificationAnimationStudio.isTestPost(it,packageName)) &&
                    it.notification.visibility != Notification.VISIBILITY_SECRET &&
                    it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                    (includeMedia||!isMediaTransport(it.notification))
            }.sortedByDescending { it.postTime }.take(100)
        } catch (_: Exception) { emptyList() }
    }

    // [BARU] Always retain a meaningful source label, even for non-chat apps
    // and apps whose metadata is restricted by Android package visibility.
    private val sourceLabels=android.util.LruCache<String,String>(80)
    // [BARU] Resolve by the OS-provided package identity, never by message text.
    private fun sourceInfo(sbn:StatusBarNotification):android.content.pm.ApplicationInfo?=runCatching{
        @Suppress("DEPRECATION")
        val info=sbn.notification.extras?.getParcelable("android.appInfo") as? android.content.pm.ApplicationInfo
        // [BARU] API 28 cannot verify the posting UID. Keep the package manager fallback.
        if(Build.VERSION.SDK_INT >= 29) {
            info?.takeIf{it.packageName==sbn.packageName&&it.uid==sbn.uid}
        } else null
    }.getOrNull()
    private fun appLabel(pkg:String,sbn:StatusBarNotification?=null):String {
        sourceLabels.get(pkg)?.let{return it}
        val label=runCatching{
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString().trim()
        }.getOrNull()?.takeIf{it.isNotBlank()&&it!=pkg}
            ?:runCatching{
                val app=createPackageContext(pkg,0)
                app.applicationInfo.loadLabel(app.packageManager).toString().trim()
            }.getOrNull()?.takeIf{it.isNotBlank()&&it!=pkg}
            ?:sbn?.let{sourceInfo(it)}?.let{info->runCatching{
                // [BARU] Public SDK resource lookup; avoid hidden createApplicationContext.
                if(info.labelRes!=0)packageManager.getText(pkg,info.labelRes,info)?.toString()?.trim() else null
            }.getOrNull()?.takeIf{it.isNotBlank()&&it!=pkg}}
            ?:when(pkg){
                "com.whatsapp"->"WhatsApp"
                "com.whatsapp.w4b"->"WhatsApp Business"
                "org.telegram.messenger","org.telegram.messenger.web"->"Telegram"
                "com.instagram.barcelona"->"Threads"
                "com.openai.chatgpt"->"ChatGPT"
                "com.facebook.orca"->"Messenger"
                "com.facebook.katana"->"Facebook"
                "com.instagram.android"->"Instagram"
                "com.google.android.gm"->"Gmail"
                "com.google.android.apps.messaging"->"Messages"
                "com.google.android.youtube"->"YouTube"
                "com.google.android.apps.youtube.music"->"YouTube Music"
                "com.google.android.googlequicksearchbox"->"Google"
                "com.google.android.apps.photos"->"Google Photos"
                "com.google.android.calendar"->"Google Calendar"
                "com.android.vending"->"Google Play Store"
                "com.google.android.gms"->"Google Play services"
                "com.android.systemui"->"Android System UI"
                "android"->"Android System"
                "com.android.settings"->"Settings"
                "com.zhiliaoapp.musically","com.ss.android.ugc.trill"->"TikTok"
                "com.twitter.android"->"X"
                "com.spotify.music"->"Spotify"
                "com.discord"->"Discord"
                // [BARU] Exact known package matches, not guessed brands.
                "com.snapchat.android"->"Snapchat"
                "com.google.android.apps.maps"->"Google Maps"
                "com.google.android.dialer"->"Phone"
                "com.google.android.deskclock"->"Clock"
                "com.google.android.apps.docs"->"Google Drive"
                "com.microsoft.office.outlook"->"Outlook"
                "com.google.android.apps.walletnfcrel"->"Google Wallet"
                "com.android.chrome"->"Chrome"
                "com.shopee.my"->"Shopee"
                "com.lazada.android"->"Lazada"
                "com.grabtaxi.passenger"->"Grab"
                "my.com.tngdigital.ewallet"->"Touch 'n Go eWallet"
                "com.netflix.mediaclient"->"Netflix"
                "com.google.android.apps.nbu.files"->"Files by Google"
                else->pkg.ifBlank{"Unknown app"}
            }
        // Cache only human-readable labels; unknown package IDs may resolve later.
        if(label!=pkg)sourceLabels.put(pkg,label)
        // [BARU] Remove line breaks/control characters from the source header only.
        return label.replace(Regex("[\\p{Cc}\\p{Cf}]+")," ").trim().ifBlank{pkg}.take(120)
    }

    private fun refreshCards() {
        if (!connected) return
        previewsDirty = true
        previewCache = emptyList()
        cards = eligible(LockAppPrivacy.hidden(prefs)).groupBy { it.packageName }.entries.take(6)
            .map { (pkg, items) -> Card(appLabel(pkg,items.firstOrNull()), items.size) }
    }

    private fun replyAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { action ->
            val inputs = action.remoteInputs.orEmpty()
            inputs.size == 1 && inputs[0].allowFreeFormInput && !inputs[0].resultKey.isNullOrBlank()
        }

    // [BARU] Read only image payloads that the notification itself supplies.
    // Never open chat files, scrape apps, fetch network URLs or read arbitrary URIs.
    @Suppress("DEPRECATION")
    private fun notificationImage(n: Notification): Bitmap? = try {
        val extras = n.extras
        val picture = extras?.get(Notification.EXTRA_PICTURE) as? Bitmap
        val source = picture ?: if (Build.VERSION.SDK_INT >= 31) {
            val icon = extras?.get(Notification.EXTRA_PICTURE_ICON) as? Icon
            if (icon != null && (icon.type == Icon.TYPE_BITMAP || icon.type == Icon.TYPE_ADAPTIVE_BITMAP)) {
                val drawable = icon.loadDrawable(this)
                if (drawable != null) {
                    val dw = drawable.intrinsicWidth.coerceAtLeast(1)
                    val dh = drawable.intrinsicHeight.coerceAtLeast(1)
                    val factor = minOf(1f, 480f / maxOf(dw, dh))
                    val bitmap = Bitmap.createBitmap((dw*factor).toInt().coerceAtLeast(1),
                        (dh*factor).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, bitmap.width, bitmap.height)
                    drawable.draw(Canvas(bitmap))
                    bitmap
                } else null
            } else null
        } else null
        if (source == null || source.isRecycled) null else {
            val factor = minOf(1f, 480f / maxOf(source.width, source.height))
            if (factor < 1f) Bitmap.createScaledBitmap(source,
                (source.width*factor).toInt().coerceAtLeast(1),
                (source.height*factor).toInt().coerceAtLeast(1), true) else source
        }
    } catch (_: Exception) { null }

    // [BARU] Read a bounded icon from source package metadata, never a remote URI.
    private val iconCache=object:android.util.LruCache<String,Bitmap>(48){}
    // [BARU] Use installed app artwork first; if unavailable, use only the
    // notification's own package-local resource icon, never an arbitrary URI.
    private fun appIcon(pkg:String,sbn:StatusBarNotification?=null):Bitmap?{
        iconCache.get(pkg)?.let{return it}
        fun render(drawable:android.graphics.drawable.Drawable):Bitmap{
            val b=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888)
            drawable.setBounds(0,0,48,48);drawable.draw(Canvas(b));return b
        }
        val installed=runCatching{packageManager.getApplicationIcon(pkg)}.getOrNull()
            ?:runCatching{val ctx=createPackageContext(pkg,Context.CONTEXT_RESTRICTED);ctx.applicationInfo.loadIcon(ctx.packageManager)}.getOrNull()
        if(installed!=null)runCatching{render(installed)}.getOrNull()?.let{iconCache.put(pkg,it);return it}
        return runCatching{
            val icon=sbn?.notification?.smallIcon?:return null
            if(Build.VERSION.SDK_INT>=28&&icon.type==Icon.TYPE_RESOURCE&&icon.resPackage==pkg)
                icon.loadDrawable(this)?.let{render(it)} else null
        }.getOrNull()
    }
    // [BARU] Only load a package-local resource icon (no external URI or message image).
    // Its alpha silhouette is tinted by the lockscreen and has no added frame.
    private val dotIconCache=android.util.LruCache<String,Bitmap>(96)
    private fun dotIcon(sbn:StatusBarNotification):Bitmap?=runCatching{
        val icon=sbn.notification.smallIcon?:return null
        if(Build.VERSION.SDK_INT<28||icon.type!=Icon.TYPE_RESOURCE||icon.resPackage!=sbn.packageName)return null
        val key=sbn.packageName+":"+icon.resId
        dotIconCache.get(key)?.let{return it}
        val drawable=icon.loadDrawable(this)?:return null
        val bitmap=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
        drawable.setBounds(0,0,64,64);drawable.draw(Canvas(bitmap))
        dotIconCache.put(key,bitmap);bitmap
    }.getOrNull()
    // [BARU] Never combine unrelated chats by package or sender name.
    private fun chatIdentity(sbn:StatusBarNotification,redacted:Boolean):String?{
        val n=sbn.notification
        val dedicated=sbn.packageName in setOf("com.whatsapp","com.whatsapp.w4b",
            "org.telegram.messenger","org.telegram.messenger.web","com.facebook.orca",
            "org.thoughtcrime.securesms","com.viber.voip","jp.naver.line.android",
            "com.google.android.apps.messaging","com.discord","com.instagram.android","com.snapchat.android")
        val extras=n.extras
        val messaging=n.category==Notification.CATEGORY_MESSAGE||
            extras?.containsKey(Notification.EXTRA_MESSAGES)==true||
            extras?.getString(Notification.EXTRA_TEMPLATE)==Notification.MessagingStyle::class.java.name
        if(!dedicated&&!messaging)return null
        val shortcut=if(redacted||!messaging)null else n.shortcutId?.takeIf{it.isNotBlank()}
        return if(shortcut!=null)"shortcut:${sbn.packageName.length}:${sbn.packageName}:$shortcut"
            else "entry:${sbn.key}"
    }
    @Suppress("DEPRECATION")
    private fun entry(sbn: StatusBarNotification, display: Notification, redacted: Boolean): Entry {
        val extras = display.extras
        // [BARU] On API 28–29 use the display notification's title and text below.
        // Never unpack a conversation when the lock screen requires redaction.
        val messages: List<Notification.MessagingStyle.Message> = if(redacted || Build.VERSION.SDK_INT < 30) emptyList() else try {
            extras?.getParcelableArray(Notification.EXTRA_MESSAGES)?.let {
                Notification.MessagingStyle.Message.getMessagesFromBundleArray(it)
            }.orEmpty()
        } catch (_: Exception) { emptyList() }
        // [BARU] Never read historical messages or app storage. Preserve the privacy gate.
        val structuredMessages=if(redacted)emptyList() else messages.takeLast(25).mapNotNull{msg->
            val value=msg.text?.toString().orEmpty()
            val body=if(value.isNotBlank())value else if(msg.dataMimeType!=null&&msg.dataUri!=null)
                (if(StudioLocale.ms(this))"Lampiran" else "Attachment") else ""
            if(body.isBlank())null else ChatMessage(
                msg.senderPerson?.name?.toString().orEmpty().take(160),
                if(body.length>2000)body.take(2000)+"…" else body,msg.timestamp)
        }
        // [BARU] Some chat apps use InboxStyle instead of MessagingStyle. Read only
        // the visible notification's own lines; do not invent a sender or message time.
        val identity=chatIdentity(sbn,redacted)
        val chatMessages=if(!redacted&&identity!=null&&structuredMessages.isEmpty()){
            val lines=runCatching{extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.map{it?.toString().orEmpty()}.orEmpty()}.getOrDefault(emptyList())
            StudioV16Policy.notificationInboxLines(lines).map{ChatMessage("",it,0L)}
        }else structuredMessages
        val recent = messages.lastOrNull()
        val sender = recent?.senderPerson?.name?.toString()
        val conversation=extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
        val title = if(conversation.isNotBlank()&&!sender.isNullOrBlank()&&sender!=conversation) "$conversation · $sender"
            else extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf{it.isNotBlank()} ?: sender.orEmpty()
        val body = (recent?.text ?: extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return Entry(sbn.key, appLabel(sbn.packageName,sbn), title.take(160), body.take(8000),
            sbn.notification.contentIntent != null,
            replyAction(sbn.notification)?.title?.toString()?.take(80),
            sbn.postTime, if (redacted) null else notificationImage(display) ?: messageImage(sbn,messages), redacted,sbn.packageName,appIcon(sbn.packageName,sbn),sbn.isClearable,
             if(redacted)"" else conversation.take(160),chatMessages,
             identity,if(redacted)"" else sender.orEmpty().take(160),dotIcon(sbn),sbn.notification.color,if(redacted)"" else display.category.orEmpty(),!redacted&&sbn.isOngoing,
             if(redacted)-1f else NowBarActivities.percent(extras?.getInt(Notification.EXTRA_PROGRESS,-1)?:-1,extras?.getInt(Notification.EXTRA_PROGRESS_MAX,0)?:0,
                 extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE,false)==true)) // [BARU]
    }

    // Check user lockscreen settings, notification visibility and device policy.
    // Unknown/denied settings fail closed. Private content additionally needs
    // explicit opt-in in LockStudio. Work/other user profiles are excluded.
    private fun lockPolicy(): Int=LockPreviewPrivacy.read(this).mode // [BARU] Shared with Settings; same privacy gates.

    private fun readLockEntries(): List<Entry> {
        if (!connected || !prefs.getBoolean("glass_notifications", true)) return emptyList()
        val policy = StudioV16Policy.notificationPolicy(lockPolicy(),StudioV16.strictNotifications(this)) // [BARU] Strict app-only policy has a separate cache.
        if(previewPolicy!=policy)resetMessageImages()
        if (policy == 0) {
            previewCache = emptyList()
            previewPolicy = 0
            return emptyList()
        }
        val now = SystemClock.elapsedRealtime()
        val hidden=LockAppPrivacy.hidden(prefs) // [BARU]
        if (!previewsDirty && previewPolicy == policy && now - previewAt < 1000L) return if(hidden.isEmpty())previewCache else previewCache.filter{LockAppPrivacy.visible(it.packageName,hidden)}
        previewAt = now
        previewPolicy = policy
        previewsDirty = false
        val rules = NotificationRules.read(prefs, RoutineEngine.notices) // [BARU]
        previewCache = try {
            val ranking = currentRanking
            eligible(hidden).asSequence()
                .mapNotNull { sbn ->
                    val rank = Ranking()
                    if (ranking == null || !ranking.getRanking(sbn.key, rank)) return@mapNotNull null
                    val n = sbn.notification
                    val override = safeLockscreenVisibility(rank)
                    val channelVisibility = rank.channel?.lockscreenVisibility
                    if (override == Notification.VISIBILITY_SECRET ||
                        channelVisibility == Notification.VISIBILITY_SECRET ||
                        n.visibility == Notification.VISIBILITY_SECRET) return@mapNotNull null
                    val privateOverride = override == Notification.VISIBILITY_PRIVATE ||
                        channelVisibility == Notification.VISIBILITY_PRIVATE
                    val isPublic = n.visibility == Notification.VISIBILITY_PUBLIC && !privateOverride
                    val allowFull = isPublic || (policy == 2 && !privateOverride)
                    if(policy==3||sbn.packageName in rules.privateApps)Entry(sbn.key,appLabel(sbn.packageName,sbn),"",
                        if(StudioLocale.ms(this))"Kandungan disembunyikan" else "Content hidden",
                        n.contentIntent!=null,null,sbn.postTime,null,true,sbn.packageName,appIcon(sbn.packageName,sbn),sbn.isClearable,
                        chatIdentity=chatIdentity(sbn,true),dotIcon=dotIcon(sbn),dotColor=n.color)
                    else if (allowFull) entry(sbn, n, false)
                    else {
                        // Only use the publisher's explicitly redacted public version.
                        val public = n.publicVersion
                        if (public != null) entry(sbn, public, true)
                        else Entry(sbn.key, appLabel(sbn.packageName,sbn), "", if(StudioLocale.ms(this))"Kandungan disembunyikan" else "Content hidden",
                            n.contentIntent != null, replyAction(n)?.title?.toString()?.take(80),
                            sbn.postTime, null, true,sbn.packageName,appIcon(sbn.packageName,sbn),sbn.isClearable,
                             chatIdentity=chatIdentity(sbn,true),dotIcon=dotIcon(sbn),dotColor=n.color) // [BARU]
                    }
                }.toList().let{all-> // [BARU] Names are known only where Android lets the content show.
                    fun chosen(e:Entry)=NotificationRulesPolicy.important(rules,e.packageName,e.activityCategory,
                        if(e.redacted)emptyList() else listOf(e.latestSender,e.conversationTitle)+if(e.chatIdentity!=null)listOf(e.title) else emptyList())
                    NotificationRulesPolicy.arrange(all,rules,::chosen){it.activityCategory=="call"}
                }.take(NotificationStackPolicy.maxLiveEntries) // [BARU] Card and dot readers expose the same bounded set.
        } catch (_: Exception) { emptyList() }
        return previewCache
    }

    private fun readEntries(): List<Entry> {
        if (!unlocked(this)) return emptyList()
        return eligible().filter { it.user == Process.myUserHandle() }.take(50)
            .map { entry(it, it.notification, false) }
    }

    // [BARU] Recheck the exact entry before canceling; never clear a newer message or
    // an ongoing/non-clearable notification. Android retains control of cancellation.
    private fun cancelExact(key:String,postTime:Long):Boolean {
        val current=eligible(LockAppPrivacy.hidden(prefs)).firstOrNull{it.key==key&&it.postTime==postTime&&it.user==Process.myUserHandle()&&it.isClearable}?:return false
        return try{cancelNotification(current.key);refreshCards();true}catch(_:Exception){false}
    }
    private fun clearFromLockscreen(key:String,postTime:Long):Boolean{
        if(!getSystemService(PowerManager::class.java).isInteractive)return false
        if(readLockEntries().none{it.key==key&&it.postTime==postTime&&it.clearable})return false
        return cancelExact(key,postTime)
    }
    // [BARU] Short-lived single-use tickets hold only the original OS PendingIntent,
    // its source key and post timestamp. No contact guessing or stored message text.
    private data class OpenTicket(val intent:android.app.PendingIntent,val key:String,val postTime:Long,val created:Long)
    private val openTickets=linkedMapOf<String,OpenTicket>()
    private fun prepareOriginal(key:String,postTime:Long?):String?{
        if(!connected||!getSystemService(PowerManager::class.java).isInteractive)return null
        val displayed=readLockEntries().firstOrNull{it.key==key&&(postTime==null||it.postTime==postTime)&&it.canOpen}?:return null
        val item=eligible(LockAppPrivacy.hidden(prefs)).firstOrNull{it.key==key&&it.postTime==displayed.postTime&&it.user==Process.myUserHandle()}?:return null
        val intent=item.notification.contentIntent?:return null
        if(intent.creatorUserHandle!=Process.myUserHandle())return null
        val now=SystemClock.elapsedRealtime()
        openTickets.entries.removeAll{now-it.value.created>120000L}
        while(openTickets.size>=8)openTickets.remove(openTickets.keys.first())
        val token=java.util.UUID.randomUUID().toString()
        openTickets[token]=OpenTicket(intent,key,item.postTime,now)
        return token
    }
    private fun sendPrepared(context:Context,token:String):Boolean{
        val ticket=openTickets.remove(token)?:return false
        if(SystemClock.elapsedRealtime()-ticket.created>120000L)return false
        return sendOriginal(context,ticket)
    }
    private fun sendOriginal(context:Context,ticket:OpenTicket):Boolean{
        // Dispatch from the foreground, authenticated Activity on an explicit user tap.
        // Target SDK 34 needs sender opt-in for activity-launch PendingIntents.
        if(context !is android.app.Activity||context.isFinishing||context.isDestroyed||
            !connected||!prefs.getBoolean("glass_notifications",true)||!unlocked(context)||
            ticket.intent.creatorUserHandle!=Process.myUserHandle())return false
        return try{
            if(Build.VERSION.SDK_INT>=34){
                val opts=android.app.ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                ticket.intent.send(context,0,null,null,null,null,opts.toBundle())
            }else ticket.intent.send()
            // Clear only the selected posting after accepted dispatch, never a new message.
            if(prefs.getBoolean("smart_notification_auto_clear",true))cancelExact(ticket.key,ticket.postTime)
            true
        }catch(_:Exception){false}
    }
    private fun openOriginal(context:Context,key:String):Boolean{
        if(!unlocked(context))return false
        val item=eligible().firstOrNull{it.key==key&&it.user==Process.myUserHandle()}?:return false
        val intent=item.notification.contentIntent?:return false
        return sendOriginal(context,OpenTicket(intent,key,item.postTime,SystemClock.elapsedRealtime()))
    }

    private fun replyOriginal(key: String, message: String, expectedPost: Long?): Boolean {
        if (!unlocked(this) || message.isBlank() || message.length > 2000) return false
        val item = eligible().firstOrNull { it.key == key && it.user == Process.myUserHandle() &&
            (expectedPost == null || it.postTime == expectedPost) } ?: return false
        val n = item.notification
        val action = replyAction(n) ?: return false
        val input = action.remoteInputs?.singleOrNull() ?: return false
        val fill = Intent()
        val results = Bundle().apply { putCharSequence(input.resultKey, message) }
        RemoteInput.addResultsToIntent(arrayOf(input), fill, results)
        RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        return try {
            if (!unlocked(this)) return false
            action.actionIntent.send(this, 0, fill)
            StudioSound.play(this,"message_send")
            true
        } catch (_: Exception) { false }
    }

    override fun onListenerDisconnected() {
        openTickets.clear()
        prefs.unregisterOnSharedPreferenceChangeListener(changes)
        if (instance === this) {
            instance = null
            connected = false
            cards = emptyList()
            previewCache = emptyList()
            previewsDirty = true
        }
        resetMessageImages()
        super.onListenerDisconnected()
        BootRecovery.notificationDisconnected(applicationContext) // [BARU] Grant-checked bounded retries.
    }

    override fun onDestroy() {
        openTickets.clear()
        prefs.unregisterOnSharedPreferenceChangeListener(changes)
        handler.removeCallbacksAndMessages(null)
        if (instance === this) {
            instance = null
            connected = false
            cards = emptyList()
            previewCache = emptyList()
            previewsDirty = true
        }
        resetMessageImages();imageWorker.shutdownNow()
        super.onDestroy()
    }
}
