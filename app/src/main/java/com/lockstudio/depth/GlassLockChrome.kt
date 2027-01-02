package com.lockstudio.depth

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// [BARU] Shared visual chrome for the native Activity and accessibility overlay.
// No system credentials or sensitive notification text are rendered here.
internal class GlassLockChrome(private val context: Context) {
    enum class Action { NONE, AUTH, TORCH, CAMERA, NOTIFICATIONS, NOTIFICATION_CARD, NOTIFICATION_REPLY, NOTIFICATION_OPEN, NOTIFICATION_CLOSE, NOTIFICATION_MORE, NOTIFICATION_PREV, NOTIFICATION_NEXT, NOTIFICATION_LIST_NEXT, NOTIFICATION_LIST_PREV, WIDGET, NOTIFICATION_CARD_OPEN, NOTIFICATION_IMAGE }
    private val prefs = DepthStore.prefs(context)
    private val density = context.resources.displayMetrics.density
    private val layout get()=LockLayout.parse(prefs.getString(LockLayout.KEY,null)) // [BARU]
    // [BARU] New shared material and independent widget layout.
    private val premiumSurface=PremiumCardMaterial(context)
    private val notificationOptics=OpticalBackdrop() // [BARU] Cached wallpaper frost for compact notification ovals.
    private val smartWidgets=SmartWidgetRenderer(context,premiumSurface).apply{
        onMediaChange={host?.invalidate()}
        rhythmMotion={MusicRhythm.still(context)==null&&context.getSystemService(android.os.PowerManager::class.java).isInteractive}
        onRhythmFrame={host?.let{requestStudioFrameIn(it,MusicRhythm.frameDelay(context))}}
        onCompassFrame={host?.let(::requestStudioAnimationFrame)} // [BARU]
    }
    private var widgetBottom=0f
    private var wallpaper:android.graphics.Bitmap?=null
    // [BARU] Tactile feedback for media/widget controls, respecting Android settings.
    fun widgetAction(x:Float,y:Float){if(smartWidgets.hit(x,y)!=null)host?.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);smartWidgets.action(x,y);host?.invalidate()}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val authHit = RectF()
    private val torchHit = RectF()
    private val cameraHit = RectF()
    // [BARU] Notification stack is a touch target.
    private val notificationHit = RectF()
    private val replyHit = RectF()
    private val openHit = RectF()
    private val closeHit = RectF()
    // [BARU] Per-entry open targets and an inline enlarged photo surface.
    private val cardOpenHits=mutableListOf<Pair<RectF,LockNotificationService.Companion.Entry>>()
    private val imageHit=RectF()
    private var photoOnly=false
    // [BARU] Dot mode has separate hit targets and app identity, never fake notification keys.
    private fun dotMode()=StudioV16.dots(context) // [BARU] Shared adaptive compact notification layout.
    private fun appIdentity(n:LockNotificationService.Companion.Entry)=n.packageName.ifBlank{n.app}
    private val dotHits=mutableListOf<Pair<RectF,String>>()
    private val dotPrevHit=RectF()
    private val dotNextHit=RectF()
    private val dotArea=RectF()
    private var dotApp:String?=null
    private var dotEntries:List<LockNotificationService.Companion.Entry> = emptyList()
    private var dotRowTop=-1f
    // [BARU] A real scrollable conversation list is the first expanded level.
    private var stackScroll=0f
    private var stackScrollMax=0f
    private var returnToStack=false
    private var allListOpen=false // [BARU] Scrollable reader, across all apps or one exact group.
    private var listGroup:String?=null // [BARU] Null is the all-app list; a group never reveals other apps.
    private val shortcutOptics=OpticalBackdrop()
    private var headBottom=0f // Lower edge of the faces that the cards should not cover.
    private var surfaceW=0f
    private var surfaceH=0f
    private var dotPage=0
    private var dotPages=1
    private var lastDotMode=false
    private fun clearDotHits(){dotHits.clear();dotPrevHit.setEmpty();dotNextHit.setEmpty();dotArea.setEmpty()}
    private fun resetDotState(){allListOpen=false;listGroup=null;clearDotHits();dotApp=null;dotEntries=emptyList();dotRowTop=-1f;dotPage=0;dotPages=1;stackScroll=0f;stackScrollMax=0f;returnToStack=false} // [BARU]
    private fun selectDotEntry(n:LockNotificationService.Companion.Entry){
        expandedKey=n.key;expandedChatIdentity=n.chatIdentity;expandedEntry=n
        reading=true;readPage=0;scrollOffset=0f;photoOnly=false
    }
    private fun dotColor(n:LockNotificationService.Companion.Entry):Int=
        AppColours.known(n.packageName)?:if(n.dotColor!=0)n.dotColor or (0xff shl 24) else Color.WHITE
    // [BARU] Bare source-app symbols, colored notification dot and 48dp invisible touch targets.
    private fun drawDotRow(canvas:Canvas,apps:List<LockNotificationService.Companion.Entry>,left:Float,right:Float,top:Float,bottom:Float){
        clearDotHits()
        val rowH=dp(48f)
        if(apps.isEmpty()||bottom-top<rowH||right-left<dp(48f))return
        val capacity=((right-left)/dp(48f)).toInt().coerceAtLeast(1)
        val paged=apps.size>capacity&&capacity>=3
        val slots=if(paged)(capacity-2).coerceAtLeast(1) else capacity
        dotPages=((apps.size+slots-1)/slots).coerceAtLeast(1)
        dotPage=dotPage.coerceIn(0,dotPages-1)
        val visible=apps.drop(dotPage*slots).take(slots)
        val cy=top+rowH/2
        val start=(left+right-visible.size*dp(48f))/2
        dotArea.set(left,top,right,top+rowH)
        for((i,n) in visible.withIndex()){
            val cx=start+(i+0.5f)*dp(48f)
            val hit=RectF(cx-dp(24f),top,cx+dp(24f),top+rowH)
            dotHits.add(hit to appIdentity(n))
            val (_,alpha)=entryMotion(n.key)
            val active=dotApp==appIdentity(n)
            val half=dp(if(active)13f else 11.5f)
            val box=RectF(cx-half,cy-half,cx+half,cy+half)
            val color=dotColor(n)
            paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true
            val icon=n.dotIcon?.takeUnless{it.isRecycled}
            if(icon!=null){
                paint.colorFilter=android.graphics.PorterDuffColorFilter(color,android.graphics.PorterDuff.Mode.SRC_IN)
                paint.alpha=alpha
                canvas.drawBitmap(icon,null,box,paint)
                paint.colorFilter=null
            }else{
                val appIcon=n.appIcon?.takeUnless{it.isRecycled}
                if(appIcon!=null){paint.alpha=alpha;canvas.drawBitmap(appIcon,null,box,paint)}
                else label(canvas,n.app.take(1).uppercase(),cx,cy+dp(6f),18f,Color.WHITE,true,dp(24f))
            }
            paint.reset();paint.isAntiAlias=true
            // [BARU] Only the selected icon gets an underline.
            if(active){
                paint.color=color;paint.alpha=alpha
                canvas.drawRoundRect(RectF(cx-dp(5f),cy+dp(17f),cx+dp(5f),cy+dp(19f)),dp(1f),dp(1f),paint)
            }
        }
        if(paged){
            if(dotPage>0){dotPrevHit.set(left,top,left+dp(48f),top+rowH);label(canvas,"‹",dotPrevHit.centerX(),cy+dp(7f),23f,Color.WHITE,true)}
            if(dotPage+1<dotPages){dotNextHit.set(right-dp(48f),top,right,top+rowH);label(canvas,"›",dotNextHit.centerX(),cy+dp(7f),23f,Color.WHITE,true)}
        }
    }
    fun directEntry(x:Float,y:Float)=cardOpenHits.firstOrNull{it.first.contains(x,y)}?.second
    fun togglePhoto(){photoOnly=!photoOnly;scrollOffset=0f;host?.invalidate()}
    // [BARU] Explicit paging for complete readable text, and notification list navigation.
    private val nextHit = RectF()
    private val prevHit = RectF()
    private val moreHit = RectF()
    private var readPage = 0
    private var listPage = 0
    private var totalPages = 1
    private var totalListPages = 1
    private var reading = false
    // [BARU] GlassLock-style app stacks and swipe navigation.
    private val groupKeys=mutableMapOf<String,String>()
    private val contentArea=RectF()
    private val scrollArea=RectF()
    private var scrollOffset=0f
    private var scrollMax=0f
    // [BARU] New arrival motion only. Existing notifications do not replay on every draw.
    private var arrivalsInitialized=false
    private val seenNotifications=mutableMapOf<String,Long>()
    private val arrivals=mutableMapOf<String,Long>()
    private val locallyHidden=mutableMapOf<String,Long>()
    private val arrivalSpring=android.view.animation.OvershootInterpolator(1.15f)
    private var notificationLightAt=-1L // [BARU] One finite, privacy-filtered arrival pulse.
    // [BARU] Notifications may update the same Android key; a fresh postTime is a new arrival.
    private fun observeArrivals(entries:List<LockNotificationService.Companion.Entry>){
        val now=SystemClock.uptimeMillis()
        val wall=System.currentTimeMillis()
        val keys=entries.map{it.key}.toSet()
        seenNotifications.keys.retainAll(keys);arrivals.keys.retainAll(keys);locallyHidden.keys.retainAll(keys)
        val enabled=NotificationAnimationStudio.motionAllowed(context)&&NotificationAnimationStudio.mode(context)!="off"
        var fresh=false
        for(e in entries){
            val recent=wall-e.postTime in 0L..7000L
            val changed=seenNotifications[e.key]!=e.postTime
            if(changed&&recent&&NotificationAnimationStudio.claimArrival(e.key,e.postTime)){
                if(enabled){arrivals[e.key]=now;fresh=true}
                if(prefs.getBoolean("smart_notification_haptic",true)&&context.getSystemService(android.os.PowerManager::class.java).isInteractive)
                    host?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            seenNotifications[e.key]=e.postTime
        }
        arrivalsInitialized=true
        if(fresh)notificationLightAt=now
        if(!enabled||entries.isEmpty())notificationLightAt=-1L
        arrivals.entries.removeAll{now-it.value>=NotificationAnimationStudio.CARD_DURATION||!enabled}
    }
    private fun entryMotion(key:String):Pair<Float,Int>{
        val effect=NotificationAnimationStudio.mode(context)
        if(!NotificationAnimationStudio.motionAllowed(context)||effect=="off")return 0f to 255
        val start=arrivals[key]?:return 0f to 255
        val t=((SystemClock.uptimeMillis()-start)/NotificationAnimationStudio.CARD_DURATION.toFloat()).coerceIn(0f,1f)
        if(t<1f)host?.let{requestStudioAnimationFrame(it)}
        val offset=if(effect=="classic")dp(32f)*(1f-arrivalSpring.getInterpolation(t)) else 0f
        return offset to NotificationAnimationStudio.cardAlpha(effect,t)
    }
    // [BARU] Finger-following swipe, spring-back, pressed scale and card morph.
    private var swipedKey:String?=null
    private var swipeEntry:LockNotificationService.Companion.Entry?=null
    private var swipeX=0f
    private var horizontal=false
    private var swipeAnimator:android.animation.ValueAnimator?=null
    private var pressedKey:String?=null
    private var pressedScale=1f
    private var pressAnimator:android.animation.ValueAnimator?=null
    private var transitionAnimator:android.animation.ValueAnimator?=null
    private var transitionProgress=1f
    private var transitionOrigin:RectF?=null
    private var closingCard=false
    private var listMotionAt=0L
    private fun motionAllowed()=IntelligentStudio.motion(context)&&context.getSystemService(android.os.PowerManager::class.java).isInteractive&&!LockPerformance.constrained(context)
    private fun animatePress(target:Float){
        pressAnimator?.cancel()
        if(!motionAllowed()){pressedScale=target;host?.invalidate();return}
        pressAnimator=android.animation.ValueAnimator.ofFloat(pressedScale,target).apply{
            duration=if(target<1f)90L else 180L
            interpolator=android.view.animation.DecelerateInterpolator()
            addUpdateListener{pressedScale=it.animatedValue as Float;host?.invalidate()}
            start()
        }
    }
    fun beginNotificationSwipe(x:Float,y:Float){
        if(swipeAnimator?.isRunning==true||transitionAnimator?.isRunning==true)return
        swipeEntry=cardHits.firstOrNull{it.first.contains(x,y)}?.second
        swipedKey=swipeEntry?.key
        pressedKey=swipedKey
        swipeX=0f;horizontal=false
        if(pressedKey!=null)animatePress(0.965f)
    }
    fun moveNotificationSwipe(dx:Float,dy:Float){
        if(swipedKey==null||swipeAnimator?.isRunning==true)return
        if(!horizontal&&abs(dx)>dp(10f)&&abs(dx)>abs(dy)*1.35f){
            horizontal=true;animatePress(1f)
        }
        if(horizontal){
            val width=host?.width?.toFloat()?.coerceAtLeast(1f)?:1f
            swipeX=dx.coerceIn(-width,width)
            host?.invalidate()
        }
    }
    private fun settleSwipe(clear:Boolean){
        val entry=swipeEntry
        val start=swipeX
        val end=if(clear)(if(start<0f)-1f else 1f)*(host?.width?.toFloat()?:dp(400f)) else 0f
        fun finish(){
            if(clear&&entry!=null&&LockNotificationService.clearVisible(entry.key,entry.postTime)){
                locallyHidden[entry.key]=entry.postTime
                listMotionAt=SystemClock.uptimeMillis()
                if(prefs.getBoolean("smart_notification_haptic",true))host?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            swipeX=0f;swipedKey=null;swipeEntry=null;horizontal=false;swipeAnimator=null;host?.invalidate()
        }
        if(!motionAllowed()){finish();return}
        swipeAnimator=android.animation.ValueAnimator.ofFloat(start,end).apply{
            duration=if(clear)220L else 280L
            interpolator=if(clear)android.view.animation.AccelerateInterpolator() else android.view.animation.OvershootInterpolator(0.8f)
            addUpdateListener{swipeX=it.animatedValue as Float;host?.invalidate()}
            addListener(object:android.animation.AnimatorListenerAdapter(){
                private var cancelled=false
                override fun onAnimationCancel(animation:android.animation.Animator){cancelled=true}
                override fun onAnimationEnd(animation:android.animation.Animator){if(!cancelled)finish()}
            })
            start()
        }
    }
    // [BARU] Immediate tactile feedback for a validated notification tap.
    // Respect Android's touch-feedback settings, including disabled haptics.
    fun notificationTapFeedback(action:Action){
        if(!prefs.getBoolean("smart_notification_touch_haptic",true))return
        val effect=when(action){
            Action.NOTIFICATION_CARD,Action.NOTIFICATION_MORE,Action.NOTIFICATION_IMAGE,
            Action.NOTIFICATION_CLOSE,Action.NOTIFICATION_PREV,Action.NOTIFICATION_NEXT,
            Action.NOTIFICATION_LIST_PREV,Action.NOTIFICATION_LIST_NEXT->android.view.HapticFeedbackConstants.CLOCK_TICK
            Action.NOTIFICATION_REPLY,Action.NOTIFICATION_OPEN,Action.NOTIFICATION_CARD_OPEN,
            Action.NOTIFICATIONS->android.view.HapticFeedbackConstants.VIRTUAL_KEY
            else->return
        }
        host?.performHapticFeedback(effect)
    }
    fun releaseNotificationPress(){if(pressedKey!=null)animatePress(1f)}
    fun cancelNotificationGesture(){
        releaseNotificationPress()
        if(swipeAnimator?.isRunning!=true&&swipedKey!=null)settleSwipe(false)
    }
    private fun animateCard(opening:Boolean){
        transitionAnimator?.cancel()
        closingCard=!opening
        if(!motionAllowed()||transitionOrigin==null){
            transitionProgress=1f;closingCard=false
            if(!opening)finishCollapse()
            host?.invalidate();return
        }
        transitionProgress=0f
        transitionAnimator=android.animation.ValueAnimator.ofFloat(0f,1f).apply{
            duration=if(opening)if(dotMode())360L else 320L else 250L
            interpolator=if(opening)android.view.animation.OvershootInterpolator(.35f) else android.view.animation.DecelerateInterpolator(1.6f) // [BARU] Gentle spring for both layouts.
            addUpdateListener{transitionProgress=it.animatedValue as Float;host?.invalidate()}
            addListener(object:android.animation.AnimatorListenerAdapter(){
                private var cancelled=false
                override fun onAnimationCancel(animation:android.animation.Animator){cancelled=true}
                override fun onAnimationEnd(animation:android.animation.Animator){
                    if(!cancelled){transitionProgress=1f;transitionAnimator=null;closingCard=false;if(!opening)finishCollapse();host?.invalidate()}
                }
            });start()
        }
    }
    private fun stopNotificationMotion(){
        swipeAnimator?.cancel();pressAnimator?.cancel();transitionAnimator?.cancel()
        swipeAnimator=null;pressAnimator=null;transitionAnimator=null
        swipeX=0f;swipedKey=null;swipeEntry=null;pressedKey=null;pressedScale=1f;horizontal=false
        transitionProgress=1f;transitionOrigin=null;closingCard=false;listMotionAt=0L
    }

    private val ink get() = WallpaperPalette.now?.ink(NotificationLooks.light(context))?:if(NotificationLooks.light(context))0xff17181c.toInt() else 0xfff9f9fc.toInt()
    private val subInk get() = if(LiquidCardGlass.cards(context))LiquidCardGlass.quiet(NotificationLooks.light(context)) else WallpaperPalette.now?.quiet(NotificationLooks.light(context))?:if(NotificationLooks.light(context))0xff454b55.toInt() else 0xffd0d4dc.toInt()
    fun contentGesture(x:Float,y:Float):Int=when {
        dotArea.contains(x,y)->4 // [BARU] Dot swipes only navigate, never dismiss messages or unlock.
        scrollArea.contains(x,y)->3
        contentArea.contains(x,y)->{beginNotificationSwipe(x,y);1}
        smartWidgets.beginBarGesture(x,y)->2 // [BARU]
        smartWidgets.swipeArea(x,y)->2
        else->0
    }
    fun scrollContent(delta:Float){if((allListOpen||(dotMode()&&dotApp!=null))&&expandedKey==null)stackScroll=(stackScroll-delta).coerceIn(0f,stackScrollMax) else scrollOffset=(scrollOffset-delta).coerceIn(0f,scrollMax);host?.invalidate()} // [BARU]
    fun finishSwipe(kind:Int,dx:Float,dy:Float){
        releaseNotificationPress()
        if(kind==1&&expandedKey==null){
            if(horizontal){
                val threshold=min(dp(110f),(host?.width?.toFloat()?:dp(400f))*0.32f)
                settleSwipe(abs(dx)>=threshold&&abs(dx)>abs(dy)*1.35f&&swipeEntry?.clearable==true)
            }else{
                if(abs(dy)>dp(24f)&&abs(dy)>abs(dx))readMore() // [BARU] Swiping is optional; tap the count to see every alert.
                cancelNotificationGesture()
            }
        }
        if(kind==2&&abs(dx)>dp(24f)&&abs(dx)>abs(dy))smartWidgets.finishWidgetSwipe(if(dx<0)1 else -1) // [BARU]
        if(kind==4&&abs(dx)>dp(24f)&&abs(dx)>abs(dy))listPage(if(dx<0)1 else -1) // [BARU]
        host?.invalidate()
    }
    // [BARU] One fingerprint for every depth mode, shared by both engines and hidden until touched.
    private val fingerprintEffects = FingerprintEffects(context)
    /** Shows the hidden icon for a touch on it, or on bare wallpaper ([free]) close to it. */
    fun pressFingerprint(x: Float, y: Float, free: Boolean) {
        if (authHit.isEmpty) return
        val near = free && kotlin.math.hypot(x - authHit.centerX(), y - authHit.centerY()) <= dp(100f)
        if (near || hit(x, y) == Action.AUTH) host?.let { fingerprintEffects.press(it) }
    }
    fun releaseFingerprint() { host?.let { fingerprintEffects.release(it) } }
    private var attachedAt = 0L
    private var chargeAt = 0L
    private var pluggedBefore: Boolean? = null
    private var chargePercent = -1
    private fun resetPager() { nextHit.setEmpty(); prevHit.setEmpty(); moreHit.setEmpty() }
    fun readMore() { if(expandedKey==null){allListOpen=true;listGroup=null;listPage=0;stackScroll=0f;listMotionAt=SystemClock.uptimeMillis()}else{reading=true;scrollOffset=0f};host?.invalidate() } // [BARU]
    fun page(delta: Int) {
        // [BARU] Browse distinct real conversations from this app without merging them.
        if(dotMode()&&dotApp!=null){
            if(transitionAnimator?.isRunning==true)return
            val current=dotEntries.indexOfFirst{sameExpanded(it)}
            if(current>=0)dotEntries.getOrNull(current+delta)?.let{selectDotEntry(it)}
        }else readPage=(readPage+delta).coerceIn(0,max(0,totalPages-1))
        host?.invalidate()
    }
    fun listPage(delta: Int) {
        if(dotMode()){dotPage=(dotPage+delta).coerceIn(0,max(0,dotPages-1));host?.invalidate();return} // [BARU]
        val next=(listPage+delta).coerceIn(0,max(0,totalListPages-1));if(next!=listPage){listPage=next;listMotionAt=SystemClock.uptimeMillis()};host?.invalidate()
    }
    private val cardHits = mutableListOf<Pair<RectF, LockNotificationService.Companion.Entry>>()
    private var expandedKey: String? = null
    // [BARU] Retain the selected conversation when a new message updates its card.
    private var expandedChatIdentity:String?=null
    private var expandedEntry: LockNotificationService.Companion.Entry? = null
    fun selectedNotification(): LockNotificationService.Companion.Entry? = expandedEntry
    // [BARU] Protected notification taps must enter the authenticated reader, not an empty expanded card.
    fun protectedEntry(x:Float,y:Float,key:String?):LockNotificationService.Companion.Entry?=
        cardHits.firstOrNull{it.first.contains(x,y)&&it.second.key==key&&
            NotificationStackPolicy.requiresReadUnlock(it.second.redacted,key!=null&&groupKeys.containsKey(key))}?.second // [BARU] Expand a protected group without exposing its contents.
    fun cardKey(x: Float, y: Float): String? =
        dotHits.firstOrNull{it.first.contains(x,y)}?.second?.let{"dot:$it"}
            ?:cardHits.firstOrNull { it.first.contains(x,y) }?.second?.key // [BARU] Same stable down/up validation in both engines.
    fun expandCard(key: String?) {
        if(key==null||transitionAnimator?.isRunning==true)return
        // [BARU] Tap the selected icon again to collapse, or another icon to switch app.
        if(dotMode()&&key.startsWith("dot:")){
            val app=key.removePrefix("dot:")
            val origin=dotHits.firstOrNull{it.second==app}?.first?:return
            if(dotApp==app){returnToStack=false;animateCard(false);return}
            val latest=IosNotificationCard.conversations(LockNotificationService.lockEntries().filter{locallyHidden[it.key]!=it.postTime})
                .filter{appIdentity(it)==app}
            if(latest.isEmpty())return
            dotApp=app;dotEntries=latest;dotRowTop=origin.top
            expandedKey=null;expandedChatIdentity=null;expandedEntry=null;reading=false;photoOnly=false
            stackScroll=0f;scrollOffset=0f;returnToStack=false
            transitionOrigin=RectF(origin).apply{inset(dp(12f),dp(12f))}
            animateCard(true);host?.invalidate();return
        }
        // [BARU] Enter an exact conversation from the app list, not a guessed chat.
        if(dotMode()&&dotApp!=null){
            val row=cardHits.firstOrNull{it.second.key==key}?:return
            // [BARU] Resolve the same conversation from current, privacy-filtered entries.
            val current=IosNotificationCard.conversations(LockNotificationService.lockEntries().filter{locallyHidden[it.key]!=it.postTime})
                .firstOrNull{appIdentity(it)==dotApp&&(it.key==key||
                    (row.second.chatIdentity!=null&&it.chatIdentity==row.second.chatIdentity))}?:return
            transitionOrigin=RectF(row.first)
            selectDotEntry(current);returnToStack=false;animateCard(true);host?.invalidate();return
        }
        val group=groupKeys[key]
        if(group!=null){
            // [BARU] Open the complete scrollable group, not another capped three-card stack.
            transitionOrigin=cardHits.firstOrNull{it.second.key==key}?.first?.let{RectF(it)}
            allListOpen=true;listGroup=group;stackScroll=0f;stackScrollMax=0f;listPage=0
            expandedKey=null;expandedChatIdentity=null;expandedEntry=null;reading=false;photoOnly=false
            animateCard(true)
        }
        else{
            transitionOrigin=cardHits.firstOrNull{it.second.key==key}?.first?.let{RectF(it)}
            expandedChatIdentity=cardHits.firstOrNull{it.second.key==key}?.second?.chatIdentity
            expandedKey=key;reading=true;readPage=0;scrollOffset=0f;photoOnly=false
            animateCard(true)
        }
        host?.invalidate()
    }
    private fun finishCollapse(){
        expandedKey=null;expandedChatIdentity=null;expandedEntry=null;reading=false;readPage=0;scrollOffset=0f;photoOnly=false;transitionOrigin=null;listMotionAt=SystemClock.uptimeMillis()
        // [BARU] Back from a conversation restores the app list and scroll position.
        if(returnToStack&&dotApp!=null&&dotMode()){returnToStack=false;return}
        if(allListOpen&&!dotMode())return // [BARU] Back from a message restores its group or all-app list.
        listGroup=null;dotApp=null;dotEntries=emptyList();dotRowTop=-1f;stackScroll=0f;stackScrollMax=0f;returnToStack=false
    }
    fun collapseCard(){
        if(allListOpen&&expandedKey==null){allListOpen=false;listGroup=null;stackScroll=0f;stackScrollMax=0f;host?.invalidate();return} // [BARU]
        if((expandedKey!=null||dotApp!=null)&&transitionAnimator?.isRunning!=true){
            returnToStack=dotMode()&&dotApp!=null&&expandedKey!=null
            animateCard(false)
        }
    }
    private var battery = -1
    private var charging = false
    private var song: String? = null
    private var lastPoll = -1000L
    private var lastFrame = 0L
    private var islandWidth = 0f
    private var islandHeight = 0f
    private var vx = 0f
    private var vy = 0f
    private val camera by lazy { context.getSystemService(CameraManager::class.java) }
    private var torchId: String? = null
    private var torchOn = false
    private var torchAvailable = false
    private var registered = false
    private var host: View? = null

    private fun dp(n: Float) = n * density

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchId) {
                torchAvailable = true
                torchOn = enabled
                host?.invalidate()
            }
        }
        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == torchId) {
                torchAvailable = false
                torchOn = false
                host?.invalidate()
            }
        }
    }

    fun attach(view: View) {
        host = view
        attachedAt = SystemClock.uptimeMillis()
        fingerprintEffects.reset()
        stopNotificationMotion()
        resetDotState() // [BARU]
        arrivalsInitialized=false;seenNotifications.clear();arrivals.clear();locallyHidden.clear();swipedKey=null;notificationLightAt=-1L
        pluggedBefore = null
        try {
            torchId = camera.cameraIdList.firstOrNull { id ->
                val c = camera.getCameraCharacteristics(id)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (torchId != null && !registered) {
                camera.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
                registered = true
            }
        } catch (_: Exception) { torchAvailable = false }
    }

    fun detach() {
        if (registered) {
            try { camera.unregisterTorchCallback(torchCallback) } catch (_: Exception) {}
            registered = false
        }
        fingerprintEffects.reset()
        pocket.stop() // [BARU]
        smartWidgets.stop()
        stopNotificationMotion();returnToStack=false;finishCollapse();resetDotState() // [BARU]
        arrivals.clear();seenNotifications.clear();locallyHidden.clear();arrivalsInitialized=false;notificationLightAt=-1L
        wallpaper=null
        host = null
    }

    // [BARU] Both shortcut sides resolve to real actions; no fake launcher.
    fun shortcut(left:Boolean):String=LockShortcutPolicy.read(context,left) // [BARU]
    // [BARU] A fingertip pressed on a sensor rolls further than an ordinary tap.
    fun tapReach(action:Action,slop:Int):Int=if(action==Action.AUTH)max(slop,dp(24f).toInt()) else slop
    fun shortcutAllowed(action:Action,held:Long):Boolean{
        if(action!=Action.TORCH&&action!=Action.CAMERA)return true
        if(prefs.getBoolean("shortcut_long_press",false)&&held<500L)return false
        if(prefs.getBoolean("shortcut_haptic",true))host?.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        return true
    }
    private fun shortcutOn(id:String)=if(id=="focus")FocusModes.active(context)!=null else torchOn&&LockShortcutPolicy.localTorch(id)
    // [BARU] Everything here works without unlocking and shows no private content.
    fun runLocal(id:String){when(id){
        "focus"->FocusModes.next(context)
        "sleep"->LockscreenAccessibilityService.sleepScreen()
        "play_pause","next_track"->{
            val m=SmartWidgets.media(context){true}
            val done=m!=null&&SmartWidgets.mediaAction(context,if(id=="next_track")"next" else "play",m.sessionToken,m.playbackState?.state)
            if(!done)Toast.makeText(context,if(StudioLocale.ms(context))"Tiada muzik sedang dimainkan." else "No music is playing.",Toast.LENGTH_SHORT).show()
        }
        else->toggleTorch()
    }}
    private val pocket=PocketGuard(context){host?.invalidate()}
    fun pocketed()=pocket.blocked
    private fun toggleTorch() {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(context, "Benarkan Kamera dalam tetapan LockStudio dahulu.", Toast.LENGTH_SHORT).show()
            return
        }
        val id = torchId
        if (id == null || !torchAvailable) {
            Toast.makeText(context, "Lampu suluh tidak tersedia.", Toast.LENGTH_SHORT).show()
            return
        }
        try { camera.setTorchMode(id, !torchOn) }
        catch (_: Exception) {
            Toast.makeText(context, "Lampu suluh sedang digunakan atau tidak tersedia.", Toast.LENGTH_SHORT).show()
        }
    }

    fun hit(x: Float, y: Float): Action = when {
        authHit.contains(x, y) -> Action.AUTH
        torchHit.contains(x, y) -> Action.TORCH
        cameraHit.contains(x, y) -> Action.CAMERA
        dotPrevHit.contains(x,y) -> Action.NOTIFICATION_LIST_PREV // [BARU]
        dotNextHit.contains(x,y) -> Action.NOTIFICATION_LIST_NEXT
        dotHits.any{it.first.contains(x,y)} -> Action.NOTIFICATION_CARD
        contentArea.contains(x,y)&&(transitionAnimator?.isRunning==true||swipeAnimator?.isRunning==true) -> Action.NONE
        dotMode()&&expandedKey!=null&&prevHit.contains(x,y) -> Action.NOTIFICATION_PREV
        dotMode()&&expandedKey!=null&&nextHit.contains(x,y) -> Action.NOTIFICATION_NEXT
        imageHit.contains(x,y) -> Action.NOTIFICATION_IMAGE
        replyHit.contains(x, y) -> Action.NOTIFICATION_REPLY
        openHit.contains(x, y) -> Action.NOTIFICATION_OPEN
        closeHit.contains(x, y) -> Action.NOTIFICATION_CLOSE
        moreHit.contains(x,y) -> Action.NOTIFICATION_MORE
        prevHit.contains(x,y) -> if(expandedKey!=null) Action.NOTIFICATION_PREV else Action.NOTIFICATION_LIST_PREV
        nextHit.contains(x,y) -> if(expandedKey!=null) Action.NOTIFICATION_NEXT else Action.NOTIFICATION_LIST_NEXT
        cardOpenHits.any{it.first.contains(x,y)} -> Action.NOTIFICATION_CARD_OPEN
        cardHits.any { it.first.contains(x, y) } -> Action.NOTIFICATION_CARD
        notificationHit.contains(x, y) -> Action.NOTIFICATIONS
        smartWidgets.hit(x,y)!=null -> Action.WIDGET
        else -> Action.NONE
    }

    private fun poll() {
        val now = SystemClock.uptimeMillis()
        if (now - lastPoll < 1000L) return
        lastPoll = now
        try {
            val info = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = info?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = info?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            battery = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
            val status = info?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                (status == BatteryManager.BATTERY_STATUS_FULL &&
                    (info?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
        } catch (_: Exception) { charging = false }
        // Media title is separately opt-in because it can be private.
        song = if (prefs.getBoolean("glass_music_titles", false) && LockNotificationService.connected) {
            try {
                val hidden=LockAppPrivacy.hidden(prefs) // [BARU] Honor the same privacy list for titles.
                val manager = context.getSystemService(MediaSessionManager::class.java)
                manager.getActiveSessions(ComponentName(context, LockNotificationService::class.java))
                    .firstOrNull { LockAppPrivacy.visible(it.packageName,hidden)&&it.playbackState?.state == PlaybackState.STATE_PLAYING }
                    ?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.take(90)
            } catch (_: Exception) { null }
        } else null
    }

    private fun label(canvas: Canvas, value: String, x: Float, y: Float, size: Float,
                      color: Int = Color.WHITE, center: Boolean = false, maxWidth: Float = Float.MAX_VALUE) {
        text.reset()
        text.isAntiAlias = true
        text.color = color
        text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        text.textSize = dp(size)
        text.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        val clipped = TextUtils.ellipsize(value, text, maxWidth.coerceAtLeast(0f), TextUtils.TruncateAt.END)
        canvas.drawText(clipped.toString(), x, y, text)
    }

    private fun capsule(canvas: Canvas, view: View) {
        if (!prefs.getBoolean("glass_island", true)) return
        val w = view.width.toFloat()
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val cutout = view.rootWindowInsets?.displayCutout?.boundingRects
            ?.filter { it.top <= dp(48f) }?.minByOrNull { abs(it.exactCenterX() - (location[0] + w / 2f)) }
        val cx = (cutout?.exactCenterX()?.minus(location[0]) ?: w / 2f).coerceIn(w * 0.3f, w * 0.7f)
        val cy = max(dp(17f), cutout?.exactCenterY()?.minus(location[1]) ?: dp(18f))
        val active = charging || !song.isNullOrBlank()
        val smallW = max(dp(77f), (cutout?.width()?.toFloat() ?: 0f) + dp(22f))
        val smallH = max(dp(23f), (cutout?.height()?.toFloat() ?: 0f) + dp(5f))
        val targetW = min(w * 0.76f, if (active) dp(242f) else smallW)
        val targetH = if (active) max(dp(49f), smallH) else smallH
        val now = SystemClock.uptimeMillis()
        if (islandWidth == 0f) { islandWidth = smallW; islandHeight = smallH }
        val dt = ((now - lastFrame).coerceIn(1L, 32L)).toFloat() / 1000f
        lastFrame = now
        // Damped spring integration; update only while the view is drawn.
        vx += ((targetW - islandWidth) * 170f - vx * 24f) * dt
        vy += ((targetH - islandHeight) * 170f - vy * 24f) * dt
        islandWidth = (islandWidth + vx * dt).coerceIn(smallW * 0.85f, w * 0.88f)
        islandHeight = (islandHeight + vy * dt).coerceAtLeast(smallH * 0.85f)
        val top = max(dp(3f), cy - smallH / 2f)
        val box = RectF(cx - islandWidth / 2f, top, cx + islandWidth / 2f, top + islandHeight)
        paint.reset(); paint.isAntiAlias = true; paint.color = Color.BLACK
        canvas.drawRoundRect(box, islandHeight / 2f, islandHeight / 2f, paint)
        if (active && islandWidth > targetW * 0.8f && islandHeight > dp(40f)) {
            // Put content below the camera hole rather than across it.
            val info = when {
                charging && !song.isNullOrBlank() -> "$battery%  •  $song"
                charging -> (if(StudioLocale.ms(context))"Mengecas" else "Charging")+(if(battery>=0)"  •  $battery%" else "")
                else -> "♪  $song"
            }
            label(canvas, info, cx, box.bottom - dp(9f), 11f,
                if (charging) 0xffa9f5b1.toInt() else Color.WHITE, true, box.width() - dp(24f))
        }
        if (abs(targetW - islandWidth) > 0.4f || abs(targetH - islandHeight) > 0.4f ||
            abs(vx) > 1f || abs(vy) > 1f) requestStudioAnimationFrame(view)
    }

    private fun glass(canvas: Canvas, box: RectF, radius: Float, selected: Boolean = false) {
        if(!selected&&LiquidCardGlass.control(context,canvas,wallpaper,surfaceW,surfaceH,box,radius))return
        // [BARU] Circular shortcut uses one fill; no optical shader allocation.
        if(layout==LockLayout.ORBIT){
            paint.reset();paint.isAntiAlias=true;paint.color=WallpaperPalette.now?.let{if(selected)it.accent else it.card and 0xe0ffffff.toInt()}?:if(selected)0xff64769c.toInt() else 0xc2222936.toInt()
            canvas.drawCircle(box.centerX(),box.centerY(),radius,paint) // [BARU]
            return
        }
        // [BARU] Same flat glass material on camera and flashlight; icon stays crisp.
        val liquid=NotificationLooks.material(context)=="liquid"
        shortcutOptics.draw(canvas,wallpaper,surfaceW,surfaceH,box,radius,dp(if(liquid)8f else 18f),
            if(liquid)dp(9f) else 0f,if(liquid)1.35f else 1.18f,if(liquid).32f else .10f,reduced=LockPerformance.constrained(context))
        paint.reset(); paint.isAntiAlias = true
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(if (selected) 0x99e9f3ff.toInt() else 0x663c4652,
                0x88202730.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1f); paint.color = 0x55ffffff
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    // [BARU] Shared frosted oval, with matte expanded-reader fallback.
    private fun notificationGlass(canvas: Canvas, box: RectF, expanded:Boolean=false) =
        IosNotificationCard.surface(context,canvas,box,expanded,notificationOptics,wallpaper,surfaceW,surfaceH)
    // [BARU] Source, time, heading and conversation aggregation now belong to IosNotificationCard.
    private fun stackIdentity(n:LockNotificationService.Companion.Entry):String=
        n.chatIdentity?.let{"chat:$it"}?:"app:${n.packageName.ifBlank{n.app}}"
    /** A pill opens everything from its app, chats included; the other lists hold one chat or one app's alerts. */
    private fun appScope(n:LockNotificationService.Companion.Entry)="all:"+appIdentity(n)
    private fun scopeIdentity(n:LockNotificationService.Companion.Entry)=if(listGroup?.startsWith("all:")==true)appScope(n) else stackIdentity(n)
    private fun sameExpanded(n:LockNotificationService.Companion.Entry):Boolean{
        val chat=expandedChatIdentity
        return if(chat!=null)n.chatIdentity==chat else n.key==expandedKey
    }
    // [BARU] Scrollable app-specific stack, one row per available conversation.
    private fun drawConversationStack(canvas:Canvas,bounds:RectF,entries:List<LockNotificationService.Companion.Entry> = dotEntries,allApps:Boolean=false){ // [BARU]
        val first=entries.firstOrNull()?:return
        // [BARU] Fit the conversation list instead of leaving an oversized empty panel.
        val height=dp(FrostedReaderPolicy.stackHeight(bounds.height()/density,entries.size))
        if(height<=0f)return
        val top=if(dotMode())bounds.top else bounds.bottom-height
        val box=RectF(bounds.left,top,bounds.right,top+height)
        val ms=StudioLocale.ms(context)
        val light=NotificationLooks.light(context)
        val headerH=dp(FrostedReaderPolicy.headerDp)
        val rowH=dp(FrostedReaderPolicy.rowDp)
        val gap=dp(FrostedReaderPolicy.gapDp)
        contentArea.set(box)
        val origin=transitionOrigin
        val moving=origin!=null&&transitionAnimator?.isRunning==true
        val save=canvas.save()
        if(moving&&origin!=null){
            val t=(if(closingCard)1f-transitionProgress else transitionProgress).coerceIn(0f,1f) // [BARU] Keep the glass inside its reserved geometry.
            fun lerp(a:Float,b:Float)=a+(b-a)*t
            val frame=RectF(lerp(origin.left,box.left),lerp(origin.top,box.top),lerp(origin.right,box.right),lerp(origin.bottom,box.bottom))
            canvas.clipRect(frame);canvas.translate(frame.left,frame.top)
            canvas.scale(frame.width()/box.width(),frame.height()/box.height());canvas.translate(-box.left,-box.top)
            canvas.saveLayerAlpha(box,(255f*(t*1.5f).coerceIn(0f,1f)).toInt())
        }
        notificationGlass(canvas,box,expanded=true) // [BARU]
        val appIcon=first.appIcon?.takeUnless{it.isRecycled}
        val icon=RectF(box.left+dp(13f),top+dp(13f),box.left+dp(39f),top+dp(39f))
        if(!allApps){ // [BARU] The all-app list has a neutral title, not the first app's icon.
            if(appIcon!=null){paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true;canvas.drawBitmap(appIcon,null,icon,paint)}
            else label(canvas,first.app.take(1),icon.centerX(),icon.centerY()+dp(5f),16f,ink,true)
        }
        val tx=box.left+dp(if(allApps)15f else 48f)
        label(canvas,if(allApps)if(ms)"Semua notifikasi" else "All notifications" else IosNotificationCard.source(context,first),tx,top+dp(24f),14f,ink,maxWidth=box.width()-dp(100f))
        val summary=if(ms)"${entries.size} perbualan / notifikasi" else "${entries.size} conversations / notifications"
        label(canvas,summary,tx,top+dp(42f),11f,subInk,maxWidth=box.width()-dp(100f))
        closeHit.set(box.right-dp(44f),top,box.right,top+headerH)
        label(canvas,"⌃",closeHit.centerX(),top+dp(32f),20f,ink,true)
        scrollArea.set(box.left+dp(7f),top+headerH,box.right-dp(7f),box.bottom-dp(FrostedReaderPolicy.bottomDp)) // [BARU]
        val total=entries.size*(rowH+gap)-gap
        stackScrollMax=(total-scrollArea.height()).coerceAtLeast(0f)
        stackScroll=stackScroll.coerceIn(0f,stackScrollMax)
        // Rows fade out where the list continues instead of being cut in half.
        val fade=dp(26f)
        val above=min(fade,stackScroll);val below=min(fade,stackScrollMax-stackScroll)
        val rows=if(above>0f||below>0f)canvas.saveLayer(scrollArea,null) else canvas.save()
        canvas.clipRect(scrollArea)
        for((index,e) in entries.withIndex()){
            val y=scrollArea.top+index*(rowH+gap)-stackScroll
            val row=RectF(scrollArea.left,y,scrollArea.right-dp(3f),y+rowH)
            if(row.bottom<=scrollArea.top||row.top>=scrollArea.bottom)continue
            paint.reset();paint.isAntiAlias=true
            IosNotificationCard.readerRow(context,canvas,row,dp(15f),light)
            val avatar=RectF(row.left+dp(10f),y+dp(16f),row.left+dp(43f),y+dp(49f))
            paint.color=if(light)0xffd2dee5.toInt() else 0xff44576b.toInt()
            canvas.drawOval(avatar,paint)
            val group=!e.redacted&&e.conversationTitle.isNotBlank()&&e.latestSender.isNotBlank()&&e.latestSender!=e.conversationTitle
            val title=IosNotificationCard.heading(context,e)
            val initials=if(e.redacted)"•" else title.trim().split(Regex("\\s+")).filter{it.isNotBlank()}.take(2).joinToString(""){it.take(1)}.uppercase(java.util.Locale.getDefault())
            val sourceIcon=e.appIcon?.takeUnless{it.isRecycled} // [BARU]
            if(allApps&&sourceIcon!=null){paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true;canvas.drawBitmap(sourceIcon,null,avatar,paint)}
            else if(group){
                paint.color=ink;canvas.drawCircle(avatar.centerX()-dp(4f),avatar.centerY()-dp(3f),dp(3.6f),paint)
                canvas.drawCircle(avatar.centerX()+dp(5f),avatar.centerY()-dp(2f),dp(2.8f),paint)
                canvas.drawRoundRect(RectF(avatar.centerX()-dp(10f),avatar.centerY()+dp(2f),avatar.centerX()+dp(1f),avatar.centerY()+dp(8f)),dp(3f),dp(3f),paint)
                canvas.drawRoundRect(RectF(avatar.centerX()+dp(2f),avatar.centerY()+dp(3f),avatar.centerX()+dp(10f),avatar.centerY()+dp(8f)),dp(3f),dp(3f),paint)
            }else label(canvas,initials,avatar.centerX(),avatar.centerY()+dp(5f),13f,ink,true)
            val x=avatar.right+dp(9f)
            val maxW=(row.right-x-dp(52f)).coerceAtLeast(1f)
            label(canvas,title,x,y+dp(24f),14f,ink,maxWidth=maxW)
            label(canvas,IosNotificationCard.body(context,e),x,y+dp(43f),12f,subInk,maxWidth=maxW)
            val kind=if(e.redacted)if(ms)"Tersembunyi" else "Hidden" else if(group)if(ms)"Kumpulan" else "Group" else if(e.chatIdentity!=null)if(ms)"Perbualan" else "Chat" else if(ms)"Notifikasi" else "Notification"
            label(canvas,if(allApps)IosNotificationCard.source(context,e) else kind,x,y+dp(60f),10f,subInk,maxWidth=maxW) // [BARU]
            label(canvas,IosNotificationCard.time(context,e),row.right-dp(23f),y+dp(19f),10f,subInk,true,dp(42f))
            val count=if(e.redacted)0 else e.chatMessages.size
            if(count>1){
                paint.reset();paint.isAntiAlias=true;paint.color=if(light)0xff247453.toInt() else 0xff276d50.toInt()
                val badge=RectF(row.right-dp(42f),y+dp(28f),row.right-dp(7f),y+dp(47f))
                canvas.drawRoundRect(badge,dp(10f),dp(10f),paint)
                label(canvas,count.toString(),badge.centerX(),badge.centerY()+dp(4f),11f,Color.WHITE,true,badge.width())
            }else label(canvas,"›",row.right-dp(23f),y+dp(45f),19f,subInk,true)
            if(!moving){val target=RectF(row);if(target.intersect(scrollArea))cardHits.add(target to e)}
        }
        if(above>0f)fadeEdge(canvas,scrollArea.top,scrollArea.top+above)
        if(below>0f)fadeEdge(canvas,scrollArea.bottom,scrollArea.bottom-below)
        canvas.restoreToCount(rows)
        if(stackScrollMax>0f){
            val track=scrollArea.height()
            val len=(track*track/total).coerceIn(dp(8f),track.coerceAtLeast(dp(8f)))
            val y=scrollArea.top+(track-len)*stackScroll/stackScrollMax
            paint.reset();paint.isAntiAlias=true;paint.color=if(light)0x88717b88.toInt() else 0x88ffffff.toInt() // [BARU]
            canvas.drawRoundRect(RectF(box.right-dp(4f),y,box.right-dp(2f),y+len),dp(1f),dp(1f),paint)
        }
        canvas.restoreToCount(save)
    }
    /** Erases the current layer towards [edge]; [inner] stays opaque. */
    private fun fadeEdge(canvas:Canvas,edge:Float,inner:Float){
        paint.reset()
        paint.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        paint.shader=LinearGradient(0f,edge,0f,inner,0xf0000000.toInt(),0,Shader.TileMode.CLAMP)
        canvas.drawRect(scrollArea.left,min(edge,inner),scrollArea.right,max(edge,inner),paint)
        paint.reset()
    }
    // [BARU] Use the real fitted clock boundary instead of a guessed region.
    private var actualClockBottom:Float?=null
    private var arrangement:WidgetArrangement?=null // The clock and the widgets share one division per frame.
    private var bottomLift=0f // Room taken by a widget row above the fingerprint.
    private fun accessoryStart(w:Float,h:Float,bottom:Float,cards:Boolean,notificationCountOverride:Int?=null):Float{ // [BARU]
        // [BARU] Skip redundant notification and widget reads when the renderer has measured the clock.
        if(prefs.getBoolean("smart_layout",true))actualClockBottom?.let{return max(h*.095f,it)}
        return FreeClockLayers.accessoryTop(context,w,h,bottom,cards,notificationCountOverride)
    }
    private fun cards(canvas: Canvas, w: Float, h: Float, authY: Float, entries:List<LockNotificationService.Companion.Entry>) {
        notificationHit.setEmpty(); replyHit.setEmpty(); openHit.setEmpty(); closeHit.setEmpty()
        resetPager(); cardHits.clear();cardOpenHits.clear();imageHit.setEmpty(); expandedEntry=null;groupKeys.clear();contentArea.setEmpty();scrollArea.setEmpty()
        clearDotHits() // [BARU] Never reuse stale targets across frames or privacy changes.
        surfaceW=w;surfaceH=h
        val dots=dotMode()
        if(dots!=lastDotMode){stopNotificationMotion();returnToStack=false;finishCollapse();resetDotState();listPage=0;lastDotMode=dots}
        if(!prefs.getBoolean("glass_notifications",true)){if(dots||allListOpen||expandedKey!=null){stopNotificationMotion();returnToStack=false;allListOpen=false;finishCollapse();resetDotState()};return} // [BARU]
        observeArrivals(entries)
        val raw=IosNotificationCard.conversations(entries.filter{locallyHidden[it.key]!=it.postTime})
        // [BARU] Keep chat cards separate even with app grouping turned on.
        val groups=raw.groupBy{stackIdentity(it)}
        val all=if(prefs.getBoolean("smart_notification_group",true))groups.values.flatten() else raw
        val listEntries=if(allListOpen)NotificationStackPolicy.readerEntries(all,listGroup){scopeIdentity(it)} else all // [BARU] Recheck scope against current privacy-filtered notifications.
        val left=dp(layout.sideMarginDp); val right=w-left // [BARU]
        val bottom=layout.accessoryBottom(h,authY,density,StudioV16.clearance(context),prefs.getBoolean("now_bar",true))-bottomLift // [BARU]
        val topLimit=max(accessoryStart(w,h,bottom,true)+dp(layout.accessoryGapDp),widgetBottom+dp(if(widgetBottom>0f)layout.accessoryGapDp else 0f))
        val available=bottom-topLimit
        // [BARU] Expanded reading may use additional space above the normal
        // notification region. The authentication row and compact layout stay intact.
        // [BARU] Collapsed dot mode renders only one symbol per app. Keep app
        // icons above the opened reader, and reserve a usable card below them.
        var readerTop=min(topLimit,(bottom-dp(340f)).coerceAtLeast(dp(72f)))
        if(!dots&&!photoOnly)readerTop=NotificationFoldPolicy.readerTop(readerTop,headBottom,bottom,density)
        if(dots){
            val apps=raw.groupBy{appIdentity(it)}.values.map{it.first()}
            val selectedApp=dotApp
            dotEntries=if(selectedApp!=null)raw.filter{appIdentity(it)==selectedApp} else emptyList()
            if(selectedApp!=null){
                if(dotEntries.isEmpty()){stopNotificationMotion();returnToStack=false;finishCollapse()}
                else if(expandedKey!=null&&dotEntries.none{sameExpanded(it)}){
                    stopNotificationMotion();returnToStack=true;finishCollapse()
                }
            }
            val expanded=dotApp!=null
            // [BARU] Never move collapsed dots up over the clock or widget.
            if(!expanded && available<dp(48f))return
            val wanted=if(expanded&&dotRowTop>=0f)dotRowTop else topLimit
            val rowTop=if(expanded)min(wanted,(bottom-dp(268f)).coerceAtLeast(dp(64f)))
                else min(wanted,bottom-dp(48f))
            if(rowTop<dp(48f))return
            drawDotRow(canvas,apps,left,right,rowTop,bottom)
            if(!expanded)return
            readerTop=rowTop+dp(52f)
            if(expandedKey==null){
                drawConversationStack(canvas,RectF(left,readerTop,right,min(bottom,readerTop+dp(340f))))
                return
            }
        }else if(allListOpen&&expandedKey==null){ // [BARU]
            if(listEntries.isEmpty()){allListOpen=false;listGroup=null;stackScroll=0f;stackScrollMax=0f;return}
            drawConversationStack(canvas,RectF(left,readerTop,right,bottom),listEntries.sortedByDescending{it.postTime},listGroup==null)
            return
        }
        val readerHeight=bottom-readerTop
        val width=(right-left-dp(30f)).coerceAtLeast(1f)
        fun thumb(bitmap: android.graphics.Bitmap, rect: RectF) {
            if(bitmap.isRecycled || rect.width()<=0f || rect.height()<=0f) return
            val ratio=min(rect.width()/bitmap.width,rect.height()/bitmap.height)
            val iw=bitmap.width*ratio; val ih=bitmap.height*ratio
            val dst=RectF(rect.centerX()-iw/2f,rect.centerY()-ih/2f,rect.centerX()+iw/2f,rect.centerY()+ih/2f)
            canvas.save(); canvas.clipPath(Path().apply { addRoundRect(rect,dp(12f),dp(12f),Path.Direction.CW) })
            paint.reset(); paint.isAntiAlias=true; paint.isFilterBitmap=true
            canvas.drawBitmap(bitmap,null,dst,paint); canvas.restore()
        }
        fun layout(value:CharSequence, lineWidth:Float, maxLines:Int?=null): android.text.StaticLayout {
            // [BARU] Each layout owns its paint, so header rendering cannot
            // accidentally change the body typeface, color or size.
            val bodyPaint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
                color=IosNotificationCard.bodyColor(NotificationLooks.light(context));textSize=dp(14f);typeface=Typeface.create("sans-serif",Typeface.NORMAL)
            }
            val builder=android.text.StaticLayout.Builder.obtain(value,0,value.length,bodyPaint,lineWidth.toInt().coerceAtLeast(1))
                .setIncludePad(false).setLineSpacing(dp(3f),1f)
            if(maxLines!=null) builder.setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END)
            return builder.build()
        }
        fun drawLayout(l:android.text.StaticLayout,x:Float,y:Float) {
            canvas.save(); canvas.translate(x,y); l.draw(canvas); canvas.restore()
        }
        val item=(if(dots)dotEntries else listEntries).firstOrNull { sameExpanded(it) } // [BARU]
        if(item!=null && readerHeight>=dp(160f)) {
            expandedKey=item.key
            expandedEntry=item
            // [BARU] Measure privacy-filtered content before placing the glass.
            val history=if(item.redacted)emptyList() else item.chatMessages
            val showThread=history.isNotEmpty()&&(item.chatIdentity!=null||history.size>1)
            val ms=StudioLocale.ms(context)
            val safeImage=if(item.redacted)null else item.image
            val showPhoto=photoOnly&&safeImage!=null
            // Keep the complete source identity available without repeating it
            // above every message. Unknown labels still expose their package ID.
            val sourceDetail="" // [BARU] Keep app identity in header only.
            val sourceLayout=if(!showPhoto&&sourceDetail.isNotBlank())layout(sourceDetail,width) else null
            data class MessageRow(val sender:String,val time:String,val body:android.text.StaticLayout,val height:Float)
            val formatter=android.text.format.DateFormat.getTimeFormat(context)
            val dateFormatter=android.text.format.DateFormat.getDateFormat(context)
            val today=java.util.Calendar.getInstance()
            val rows=if(showThread&&!showPhoto)history.map{message->
                val stamp=if(message.timestamp>0L){
                    val whenSent=java.util.Calendar.getInstance().apply{timeInMillis=message.timestamp}
                    val dayDiff=whenSent.get(java.util.Calendar.YEAR)!=today.get(java.util.Calendar.YEAR)||
                        whenSent.get(java.util.Calendar.DAY_OF_YEAR)!=today.get(java.util.Calendar.DAY_OF_YEAR)
                    val date=java.util.Date(message.timestamp)
                    (if(dayDiff)dateFormatter.format(date)+" · " else "")+formatter.format(date)
                }else ""
                val body=layout(message.body,(width-dp(22f)).coerceAtLeast(1f))
                MessageRow(message.sender.ifBlank{if(ms)"Pengirim tidak dinyatakan" else "Sender not supplied"},stamp,body,body.height+dp(40f))
            }else emptyList()
            val plain=if(rows.isEmpty()&&!showPhoto)layout(item.body.ifBlank{context.getString(R.string.studio_text_204)},width) else null
            val messageHeight=rows.fold(0f){total,row->total+row.height+dp(8f)}+(plain?.height?.toFloat()?:0f)
            val sourceHeight=if(sourceLayout!=null)sourceLayout.height+dp(12f) else 0f
            val maxBottom=if(dots)min(bottom,readerTop+dp(340f)) else bottom
            val maxHeight=maxBottom-readerTop
            val desiredBody=messageHeight+sourceHeight+(if(safeImage!=null&&!showPhoto)dp(156f) else 0f)
            val height=dp(FrostedReaderPolicy.messageHeight(maxHeight/density,desiredBody/density,showPhoto))
            val top=if(dots)readerTop else maxBottom-height
            val cardBottom=top+height
            val card=RectF(left,top,right,cardBottom)
            contentArea.set(card)
            // Morph the expanded surface from the tapped card rather than cutting to it.
            val origin=transitionOrigin
            val moving=origin!=null&&transitionAnimator?.isRunning==true
            canvas.save()
            if(moving&&origin!=null){
                val t=(if(closingCard)1f-transitionProgress else transitionProgress).coerceIn(0f,1f) // [BARU] Keep the glass inside its reserved geometry.
                fun lerp(a:Float,b:Float)=a+(b-a)*t
                val frame=RectF(lerp(origin.left,card.left),lerp(origin.top,card.top),lerp(origin.right,card.right),lerp(origin.bottom,card.bottom))
                canvas.clipRect(frame)
                canvas.translate(frame.left,frame.top)
                canvas.scale(frame.width()/card.width(),frame.height()/card.height())
                canvas.translate(-card.left,-card.top)
                if(dots)canvas.saveLayerAlpha(card,(255f*(t*1.5f).coerceIn(0f,1f)).toInt())
            }
            // [BARU] Read More now uses the same iOS card icon, typography and material.
            notificationGlass(canvas,card,expanded=true) // [BARU]
            val roomy=card.height()>=dp(220f)
            val header=RectF(left,top,right-dp(30f),top+dp(62f))
            IosNotificationCard.draw(context,canvas,header,IosNotificationCard.source(context,item),
                IosNotificationCard.heading(context,item),"",IosNotificationCard.time(context,item),
                item.appIcon,drawSurface=false,surfaceAlreadyDrawn=true,expandedHeader=true) // [BARU]
            closeHit.set(left,top,right,header.bottom)
            label(canvas,"⌄",right-dp(20f),top+dp(34f),18f,subInk,true)
            val actionsTop=cardBottom-dp(48f)
            val dotPager=dots&&dotEntries.size>1
            val bodyTop=top+dp(if(roomy||dotPager)86f else 66f) // [BARU]
            val bodyEnd=actionsTop-dp(6f)
            val light=NotificationLooks.light(context)
            val lineColor=if(light)0x24717b88 else 0x33ffffff
            if(roomy||dotPager){
                val detail=if(showThread)if(ms)"${history.size} mesej dalam notifikasi" else "${history.size} messages in notification"
                    else if(ms)"Butiran notifikasi" else "Notification details"
                if(dotPager){
                    val index=dotEntries.indexOfFirst{sameExpanded(it)}.coerceAtLeast(0)
                    val pagerRight=right-dp(10f)
                    if(index>0){prevHit.set(pagerRight-dp(112f),top+dp(58f),pagerRight-dp(76f),top+dp(86f));label(canvas,"‹",prevHit.centerX(),top+dp(77f),21f,subInk,true)}
                    if(index+1<dotEntries.size){nextHit.set(pagerRight-dp(36f),top+dp(58f),pagerRight,top+dp(86f));label(canvas,"›",nextHit.centerX(),top+dp(77f),21f,subInk,true)}
                    label(canvas,"${index+1}/${dotEntries.size}",pagerRight-dp(56f),top+dp(74f),11f,subInk,true,dp(40f))
                    label(canvas,detail,left+dp(15f),top+dp(74f),11f,subInk,maxWidth=(width-dp(120f)).coerceAtLeast(1f))
                }else label(canvas,detail,left+dp(15f),top+dp(74f),11f,subInk,maxWidth=width)
                paint.reset();paint.isAntiAlias=true;paint.color=lineColor;paint.strokeWidth=dp(1f)
                canvas.drawLine(left+dp(15f),bodyTop-dp(6f),right-dp(15f),bodyTop-dp(6f),paint)
            }
            val imgH=if(safeImage!=null)if(showPhoto)(bodyEnd-bodyTop).coerceAtLeast(dp(1f)) else dp(146f) else 0f
            val imageOffset=if(imgH>0f&&!showPhoto)dp(10f) else 0f
            val total=messageHeight+sourceHeight+imgH+imageOffset
            scrollMax=(total-(bodyEnd-bodyTop)).coerceAtLeast(0f)
            scrollOffset=scrollOffset.coerceIn(0f,scrollMax)
            scrollArea.set(left,bodyTop,right,bodyEnd)
            canvas.save();canvas.clipRect(scrollArea)
            var rowY=bodyTop-scrollOffset
            val bubbleLeft=left+dp(15f);val bubbleRight=right-dp(15f)
            for(row in rows){
                val box=RectF(bubbleLeft,rowY,bubbleRight,rowY+row.height)
                if(box.bottom>=bodyTop&&box.top<=bodyEnd){
                    IosNotificationCard.readerRow(context,canvas,box,dp(14f),light) // [BARU] Inner rows do not double-blur wallpaper.
                    val nameX=box.left+dp(11f)
                    val usable=(box.width()-dp(22f)).coerceAtLeast(1f)
                    val timeWidth=if(row.time.isNotBlank())min(dp(112f),usable*0.48f) else 0f
                    label(canvas,row.sender,nameX,box.top+dp(19f),12f,IosNotificationCard.primary(light),
                        maxWidth=(usable-timeWidth-dp(if(timeWidth>0f)6f else 0f)).coerceAtLeast(1f))
                    if(timeWidth>0f)label(canvas,row.time,box.right-dp(11f)-timeWidth/2,box.top+dp(19f),10f,subInk,true,timeWidth)
                    drawLayout(row.body,nameX,box.top+dp(28f))
                }
                rowY+=row.height+dp(8f)
            }
            plain?.let{drawLayout(it,bubbleLeft,rowY);rowY+=it.height}
            safeImage?.let{ // [BARU] Never paint a protected attachment.
                val pic=if(showPhoto)RectF(left+dp(8f),bodyTop,right-dp(8f),bodyEnd)
                    else RectF(bubbleLeft,rowY+imageOffset,bubbleRight,rowY+imageOffset+imgH)
                thumb(it,pic)
                if(!item.redacted){val touch=RectF(pic);if(touch.intersect(scrollArea))imageHit.set(touch)}
                rowY+=imgH+imageOffset
            }
            sourceLayout?.let{
                paint.reset();paint.isAntiAlias=true;paint.color=lineColor;paint.strokeWidth=dp(1f)
                canvas.drawLine(bubbleLeft,rowY+dp(4f),bubbleRight,rowY+dp(4f),paint)
                drawLayout(it,bubbleLeft,rowY+dp(12f))
            }
            canvas.restore()
            paint.reset();paint.isAntiAlias=true;paint.color=lineColor;paint.strokeWidth=dp(1f)
            canvas.drawLine(left+dp(12f),actionsTop,right-dp(12f),actionsTop,paint)
            if(scrollMax>0f){
                val track=bodyEnd-bodyTop
                val len=(track*track/total.coerceAtLeast(1f)).coerceIn(dp(8f),track.coerceAtLeast(dp(8f)))
                val y=bodyTop+(track-len).coerceAtLeast(0f)*scrollOffset/scrollMax
                paint.color=if(light)0x88717b88.toInt() else 0x88ffffff.toInt()
                canvas.drawRoundRect(RectF(right-dp(5f),y,right-dp(3f),y+len),dp(1f),dp(1f),paint)
            }
            // [BARU] Separate rounded footer buttons. Retain the original exact
            // notification actions, authentication and touch feedback.
            val mid=card.centerX()
            fun footerButton(rect:RectF,title:String,primary:Boolean){
                val visual=RectF(rect.left+dp(5f),rect.top+dp(5f),rect.right-dp(5f),rect.bottom-dp(5f))
                val fill=if(primary)if(light)0x220078ff else 0x3377b4ff else if(light)0x14717179 else 0x22ffffff
                if(LiquidCardGlass.cards(context))LiquidCardGlass.row(context,canvas,visual,dp(12f),light,fill)
                else{paint.reset();paint.isAntiAlias=true;paint.color=fill;canvas.drawRoundRect(visual,dp(12f),dp(12f),paint)}
                label(canvas,title,visual.centerX(),visual.centerY()+dp(5f),13f,if(primary&&!(NotificationFrost.on(context)&&LiquidCardGlass.cards(context)))if(light)0xff005bbb.toInt() else 0xffb4d6ff.toInt() else IosNotificationCard.primary(light),true,visual.width()-dp(10f))
            }
            if(item.replyLabel!=null){
                replyHit.set(left+dp(6f),actionsTop,mid,cardBottom)
                footerButton(replyHit,context.getString(R.string.studio_text_199),false)
            }
            openHit.set(if(item.replyLabel!=null)mid else left+dp(6f),actionsTop,right-dp(6f),cardBottom)
            val openLabel=if(item.redacted)if(ms)"Buka kunci untuk baca" else "Unlock to read" // [BARU]
            else if(item.canOpen){
                if(item.chatIdentity!=null)if(ms)"Buka chat" else "Open chat"
                else if(ms)"Buka aplikasi" else "Open app"
            }else context.getString(R.string.studio_text_201)
            footerButton(openHit,openLabel,true)
            if(moving&&dots)canvas.restore() // [BARU] Restore fade layer before the morph transform.
            canvas.restore()
            return
        }
        if(expandedKey!=null){
            transitionAnimator?.cancel();transitionAnimator=null;transitionProgress=1f;closingCard=false;finishCollapse()
            // [BARU] A dismissed message returns to the remaining list without losing its scroll position.
            if(allListOpen&&!dots&&listEntries.isNotEmpty()){
                drawConversationStack(canvas,RectF(left,readerTop,right,bottom),listEntries.sortedByDescending{it.postTime},listGroup==null);return
            }
        }
        if(dots||all.isEmpty())return // [BARU] Never fall back to unsolicited cards in dot mode.
        val grouped=prefs.getBoolean("smart_notification_group",true)
        val visible=if(grouped)groups.values.map{it.first()}.sortedByDescending{it.postTime} else all // [BARU] Groups expand in their dedicated reader.
        val transparent=NotificationStyle.transparent(context)
        val style=NotificationStyle.current(context)
        if(style==NotificationStyle.PILLS||style==NotificationStyle.TIMELINE){
            // Several messages in one chat, or alerts of one grouped app, count together.
            val counts=visible.associate{n->
                val stacked=if(grouped&&n.chatIdentity==null)groups[stackIdentity(n)]?.size?:1 else 1
                if(stacked>1)groupKeys[n.key]=stackIdentity(n)
                n.key to max(stacked,if(n.redacted)1 else n.chatMessages.size)
            }
            val area=RectF(left,topLimit,right,bottom)
            if(if(style==NotificationStyle.PILLS)pillCards(canvas,visible,counts,area) else timelineCards(canvas,visible,counts,area,all.size))return
            groupKeys.clear()
        }
        // [BARU] Multiple cards fit vertically, with a count even when the Tall clock
        // leaves space for only a summary. No unseen page or dismiss-to-reveal behavior.
        val plan=NotificationStackPolicy.plan(available/density,visible.size,transparent,all.size)
        val ms=StudioLocale.ms(context)
        val shown=visible.take(plan.rows)
        val hidden=(all.size-shown.size).coerceAtLeast(0)
        val total=if(ms)"${all.size} notifikasi" else "${all.size} notifications"
        val header=if(hidden>0)if(ms)"$total  ·  +$hidden lagi  ›" else "$total  ·  +$hidden more  ›"
                   else if(ms)"$total  ·  Lihat semua  ›" else "$total  ·  View all  ›"
        totalListPages=1;listPage=0
        // Below the opened player the cards that do not fit fold into one.
        if(smartWidgets.playerOpen&&shown.size<visible.size&&available>=dp(PlayerSpot.CARDS_DP-1f)&&available<dp(plan.heightDp+NotificationStackPolicy.denseRowDp)){
            foldedCard(canvas,visible,all.size,left,right,bottom,transparent)
            return
        }
        if(shown.isEmpty()){
            // Manual clock positions may fill the available area: a labelled,
            // tappable summary still makes every alert discoverable above auth.
            val summary=RectF(left,bottom-dp(NotificationStackPolicy.summaryDp),right,bottom)
            if(summary.top<dp(48f))return
            IosNotificationCard.summary(context,canvas,summary,header,wallpaper,w,h) // [BARU] Text only, original hit area remains.
            contentArea.set(summary);moreHit.set(summary)
            return
        }
        val actualH=dp(plan.rowDp);val gap=dp(plan.gapDp)
        val headerH=dp(plan.headerDp)
        fun count(n:LockNotificationService.Companion.Entry):Int{
            val key=stackIdentity(n);return if(grouped&&n.chatIdentity==null)groups[key]?.size?:1 else 1
        }
        val top=bottom-shown.size*actualH-(shown.size-1)*gap
        contentArea.set(left,top-headerH,right,bottom)
        if(NotificationFoldPolicy.folds(shown.size,top-headerH,headBottom)){
            foldedCard(canvas,visible,all.size,left,right,bottom,transparent)
            return
        }
        if(headerH>0f){
            val summary=RectF(left,top-headerH,right,top-dp(3f))
            IosNotificationCard.summary(context,canvas,summary,header,wallpaper,w,h) // [BARU] Frame-free count and overflow.
            moreHit.set(left,top-headerH,right,top)
        }
        var y=top
        for(n in shown){
            val count=count(n)
            val (arrivalOffset,arrivalOpacity)=entryMotion(n.key)
            val listT=if(motionAllowed()&&listMotionAt>0L)((SystemClock.uptimeMillis()-listMotionAt)/260f).coerceIn(0f,1f) else 1f
            if(listT<1f)host?.let{requestStudioAnimationFrame(it)}
            val offset=arrivalOffset+dp(10f)*(1f-listT)*(1f-listT)
            val shift=if(n.key==swipedKey)swipeX else 0f
            val fade=(1f-abs(shift)/w.coerceAtLeast(1f)*0.85f).coerceIn(0f,1f)
            val opacity=(arrivalOpacity*fade*(0.65f+0.35f*listT)).toInt().coerceIn(0,255)
            val r=RectF(left+shift,y+offset,right+shift,y+actualH+offset)
            // [BARU] Compact adaptive oval with source app icon on the left.
            // Motion is clipped to the available parent region; touches follow the moving card.
            canvas.save();canvas.clipRect(left,topLimit,right,bottom)
            if(n.key==swipedKey&&abs(shift)>dp(8f)&&n.clearable){
                val reveal=RectF(if(shift>0f)left else max(left,right+shift),r.top,if(shift>0f)min(right,left+shift) else right,r.bottom)
                if(reveal.width()>dp(12f)){
                    paint.reset();paint.isAntiAlias=true;paint.color=0xcc8e3038.toInt();val radius=NotificationCapsule.radius(reveal.width(),reveal.height(),density);canvas.drawRoundRect(reveal,radius,radius,paint) // [BARU]
                    if(reveal.width()>dp(48f))label(canvas,if(StudioLocale.ms(context))"Padam" else "Clear",reveal.centerX(),reveal.centerY()+dp(5f),13f,Color.WHITE,true,reveal.width()-dp(8f))
                }
            }
            if(n.key==pressedKey&&pressedScale<1f)canvas.scale(pressedScale,pressedScale,r.centerX(),r.centerY())
            val layer=if(opacity<255)canvas.saveLayerAlpha(RectF(left,topLimit,right,bottom),opacity) else -1
            if(count>1){
                // [BARU] Count badges replace overlapping card tails so the next alert is visible.
                groupKeys[n.key]=stackIdentity(n)
            }
            // [BARU] Entire compact card is rendered by the shared adaptive oval.
            val target=RectF(max(left,r.left),max(r.top,topLimit),min(right,r.right),min(bottom,r.bottom))
            if(target.height()>0f&&target.width()>0f)cardHits.add(target to n)
            val hasFooter=actualH>=dp(92f)&&count==1
            val messageCount=if(n.redacted)0 else n.chatMessages.size
            // [BARU] No part of a chat or grouped card should trigger app launch.
            val expandable=StudioV16Policy.notificationTapExpands(n.chatIdentity!=null,messageCount,count)
            val extraCount=max(count-1,messageCount-1).coerceAtLeast(0)
            val footer=if(!hasFooter)"" else if(messageCount>1){
                if(StudioLocale.ms(context))"Baca $messageCount mesej  ›" else "Read $messageCount messages  ›"
            }else if(StudioLocale.ms(context))"Baca lanjut  ›" else "Read more  ›"
            if(!transparent)notificationGlass(canvas,r) // [BARU]
            if(style==NotificationStyle.TINT)NotificationStyles.tint(context,canvas,r,NotificationCapsule.radius(r.width(),r.height(),density),AppColours.of(n),NotificationLooks.light(context))
            IosNotificationCard.draw(context,canvas,r,IosNotificationCard.source(context,n),
                IosNotificationCard.heading(context,n),IosNotificationCard.body(context,n),
                IosNotificationCard.time(context,n),n.appIcon,footer,extraCount,drawSurface=false,surfaceAlreadyDrawn=!transparent,expandable=expandable) // [BARU]
            if(!n.redacted&&!expandable&&count==1&&n.canOpen){ // [BARU] Protected cards read after authentication, not direct open.
                val openEnd=r.top+min(dp(36f),actualH*.45f)
                val open=RectF(target.left,target.top,target.right,min(target.bottom,openEnd))
                if(open.height()>0f&&open.width()>0f)cardOpenHits.add(open to n)
            }
            if(layer!=-1)canvas.restoreToCount(layer)
            canvas.restore()
            y+=actualH+gap // [BARU]
        }
    }

    /** Draws one pill or row with its arrival, press and swipe; [draw] receives the sideways shift. */
    private fun moved(canvas:Canvas,n:LockNotificationService.Companion.Entry,box:RectF,area:RectF,draw:(Float)->Unit){
        val (arrivalOffset,arrivalOpacity)=entryMotion(n.key)
        val settled=if(motionAllowed()&&listMotionAt>0L)((SystemClock.uptimeMillis()-listMotionAt)/260f).coerceIn(0f,1f) else 1f
        if(settled<1f)host?.let{requestStudioAnimationFrame(it)}
        val shift=if(n.key==swipedKey)swipeX else 0f
        val fade=(1f-abs(shift)/surfaceW.coerceAtLeast(1f)*.85f).coerceIn(0f,1f)
        val opacity=(arrivalOpacity*fade*(.65f+.35f*settled)).toInt().coerceIn(0,255)
        val save=canvas.save()
        canvas.clipRect(area)
        canvas.translate(0f,arrivalOffset+dp(10f)*(1f-settled)*(1f-settled))
        if(n.key==pressedKey&&pressedScale<1f)canvas.scale(pressedScale,pressedScale,box.centerX(),box.centerY())
        if(opacity<255)canvas.saveLayerAlpha(area,opacity)
        draw(shift)
        canvas.restoreToCount(save)
    }
    private fun backdrop()=NotificationStyles.Backdrop(notificationOptics,wallpaper,surfaceW,surfaceH)

    /** The newest message in one line, then a pill with a count for every app. False without room for it. */
    private fun pillCards(canvas:Canvas,visible:List<LockNotificationService.Companion.Entry>,counts:Map<String,Int>,area:RectF):Boolean{
        // The pills are the smallest form already, so they do not shrink further next to a face.
        val rows=NotificationStylePolicy.pillRows(area.height()/density,visible.size)
        if(rows==0)return false
        val newest=visible.first()
        val apps=visible.drop(1).groupBy{appIdentity(it)}.values.toList()
        fun total(entries:List<LockNotificationService.Companion.Entry>)=entries.sumOf{counts[it.key]?:1}
        val alone=rows==1&&apps.isNotEmpty()
        val main=NotificationStyles.item(context,newest,if(alone)total(visible) else counts[newest.key]?:1)
        val chips=apps.map{NotificationStyles.item(context,it.first(),total(it))}
        val pills=NotificationStyles.place(context,main,chips,area.left,area.right,area.bottom,rows)
        val behind=backdrop()
        val reach=dp(4f)
        val lane=RectF(0f,area.top,surfaceW,area.bottom) // A swiped pill leaves over the edge of the screen.
        moved(canvas,newest,pills.main,lane){NotificationStyles.pill(context,canvas,RectF(pills.main).apply{offset(it,0f)},main,behind)}
        cardHits.add(RectF(pills.main).apply{inset(0f,-reach)} to newest)
        // The only line stands for everything, so it opens the whole list.
        if(alone)moreHit.set(pills.main)
        pills.chips.forEachIndexed{i,box->
            val first=apps[i].first()
            if(apps[i].size>1||groupKeys.containsKey(first.key))groupKeys[first.key]=appScope(first)
            moved(canvas,first,box,lane){NotificationStyles.chip(context,canvas,RectF(box).apply{offset(it,0f)},chips[i],behind)}
            cardHits.add(RectF(box).apply{inset(-reach,-reach)} to first)
        }
        pills.more?.let{box->
            NotificationStyles.more(context,canvas,box,chips.size-pills.chips.size,behind)
            moreHit.set(box);moreHit.inset(-reach,-reach)
        }
        contentArea.set(area.left,pills.main.top-reach,area.right,area.bottom)
        return true
    }

    /** All alerts in one panel, newest first, along a line of times. False without room for it. */
    private fun timelineCards(canvas:Canvas,visible:List<LockNotificationService.Companion.Entry>,counts:Map<String,Int>,area:RectF,total:Int):Boolean{
        val plan=NotificationStylePolicy.timeline(area.height()/density,NotificationStylePolicy.room(area.top,headBottom,area.bottom)/density,visible.size)
        if(plan.rows==0){
            // Under the player, one card stands for all of them.
            if(area.height()<dp(PlayerSpot.CARDS_DP-1f))return false
            groupKeys.clear()
            foldedCard(canvas,visible,total,area.left,area.right,area.bottom,false)
            return true
        }
        val panel=RectF(area.left,area.bottom-dp(plan.heightDp),area.right,area.bottom)
        val shown=visible.take(plan.rows)
        val items=shown.map{NotificationStyles.item(context,it,counts[it.key]?:1)}
        val times=NotificationStyles.times(context,items)
        NotificationStyles.timelinePanel(context,canvas,panel,plan,times,backdrop())
        shown.forEachIndexed{i,n->
            val row=NotificationStyles.timelineBox(panel,plan,i,density)
            moved(canvas,n,row,panel){NotificationStyles.timelineRow(context,canvas,RectF(row).apply{offset(it,0f)},items[i],times)}
            cardHits.add(row to n)
        }
        if(plan.footerDp>0f){
            val footer=RectF(panel.left,panel.bottom-dp(plan.footerDp),panel.right,panel.bottom)
            NotificationStyles.timelineFooter(context,canvas,footer,visible.size-plan.rows)
            moreHit.set(footer)
        }
        contentArea.set(panel)
        return true
    }

    /** One card for every notification: tap for the whole list, swipe to clear the newest. */
    private fun foldedCard(canvas:Canvas,visible:List<LockNotificationService.Companion.Entry>,count:Int,left:Float,right:Float,bottom:Float,transparent:Boolean){
        val newest=visible.first()
        val card=NotificationFold.card(left,right,bottom,density)
        val shift=if(newest.key==swipedKey)swipeX else 0f
        val (offset,opacity)=entryMotion(newest.key)
        val fade=(1f-abs(shift)/surfaceW.coerceAtLeast(1f)*.85f).coerceIn(0f,1f)
        val icons=visible.distinctBy{appIdentity(it)}.map{it.appIcon to it.app}
        canvas.save()
        canvas.translate(0f,offset)
        if(newest.key==pressedKey&&pressedScale<1f)canvas.scale(pressedScale,pressedScale,card.centerX(),card.centerY())
        val layer=if(opacity*fade<255f)canvas.saveLayerAlpha(RectF(left,card.top-dp(4f),right,bottom+dp(4f)),(opacity*fade).toInt()) else -1
        NotificationFold.draw(context,canvas,card,shift,IosNotificationCard.heading(context,newest),IosNotificationCard.body(context,newest),
            icons,count,transparent,notificationOptics,wallpaper,surfaceW,surfaceH,
            if(NotificationStyle.current(context)==NotificationStyle.TINT)AppColours.of(newest) else null)
        if(layer!=-1)canvas.restoreToCount(layer)
        canvas.restore()
        contentArea.set(left,card.top,right,bottom)
        cardHits.add(RectF(card) to newest)
        moreHit.set(contentArea)
    }

    // [BARU] Replace legacy widget row with independent, bounded widget cards.
    private fun widgets(canvas:Canvas,w:Float,h:Float,authY:Float,entries:List<LockNotificationService.Companion.Entry>,interactive:Boolean=true){
        widgetBottom=0f
        bottomLift=0f
        smartWidgets.clear()
        // Expanded notification reading gets the full existing card region.
        if((expandedKey!=null||allListOpen||(dotMode()&&dotApp!=null))&&interactive){ // [BARU]
            if(entries.any{if(allListOpen)NotificationStackPolicy.matchesReaderScope(listGroup,scopeIdentity(it)) else if(dotMode()&&dotApp!=null)appIdentity(it)==dotApp else sameExpanded(it)}){smartWidgets.stop();return}
            returnToStack=false;allListOpen=false;listGroup=null;finishCollapse() // [BARU] Clear the whole reader state when its app disappears.
        }
        val cards=interactive&&prefs.getBoolean("glass_notifications",true)&&entries.isNotEmpty() // [BARU]
        val cardCount=NotificationStackPolicy.displayCount(entries.map{it.chatIdentity},entries.map{it.packageName},
            prefs.getBoolean("smart_notification_group",true)) // [BARU] Same grouped row count as cards().
        val plan=arrangement?:WidgetPlacement.base(context,w,h)
        bottomLift=plan.lift
        val bottom=layout.accessoryBottom(h,authY,density,StudioV16.clearance(context),prefs.getBoolean("now_bar",true))-bottomLift // [BARU]
        // [BARU] Reserve the same row and layout gap as both previews.
        val reserved=layout.widgetLimit(bottom,density,cards,dotMode(),NotificationStyle.transparent(context),cardCount,NotificationStyle.current(context))
        val start=accessoryStart(w,h,bottom,false)+dp(layout.accessoryGapDp)
        // The opened player stands below the faces and leaves room for one card; more cards fold into it.
        val playerEnd=bottom-if(cards)dp((if(dotMode())48f else PlayerSpot.CARDS_DP)+layout.accessoryGapDp) else 0f
        val morePages=plan.middle.any{it!="music"}
        val upright=if(smartWidgets.playerOpen&&prefs.getBoolean(PlayerSpot.CARD,true))PlayerSpot.card(start,playerEnd,density,morePages) else null
        smartWidgets.uprightPlayer=upright!=null
        val spot=if(!smartWidgets.playerOpen)null else upright?:PlayerSpot.place(start,playerEnd,
            if(dotMode())0f else headBottom,density,morePages)
        val top=spot?.first?:start
        val widgetCount=SmartWidgets.spaceCount(context,plan.middle)
        val limit=spot?.second?:max(reserved,min(top+dp(CompactWidgetPolicy.rowBudgetDp(widgetCount,WidgetLook.chosen(context)!=WidgetLook.CLASSIC)),bottom-(if(cards)dp(56f) else 0f))) // [BARU] Preserve a widget row before notification overflow.
        val drawn=smartWidgets.draw(canvas,w,h,limit,wallpaper,interactive,sampleTop=top,barAuthY=if(interactive)authY else null,arrangement=plan) // [BARU]
        widgetBottom=drawn
    }

    // [BARU] Static charging status is independent of animation preferences.
    private fun charge(canvas:Canvas,view:View,w:Float,h:Float,authY:Float) {
        val enabled=prefs.getBoolean("now_bar",true)
        val animate=prefs.getBoolean("charge_animation",true)&&!LockPerformance.constrained(context)
        if(!animate&&!enabled)return
        val now=SystemClock.uptimeMillis()
        // [BARU] Media selection and charge drawing share one cached battery sample.
        chargePercent=smartWidgets.barPercent()
        val active=chargePercent>=0
        if(active&&pluggedBefore!=true)chargeAt=now
        if(!active)chargeAt=0L
        pluggedBefore=active
        if(chargePercent<0)return
        // [BARU] NowBarPolicy already selected media for this frame. Do not draw
        // a second charging capsule/animation that the editor preview never shows.
        if(!NowBarPolicy.allowChargingSurface(smartWidgets.mediaBarVisible()))return
        val p=if(animate)((now-chargeAt)/450f).coerceIn(0f,1f) else 1f
        if(enabled&&smartWidgets.drawCharging(canvas,w,h,authY,chargePercent,p,wallpaper)){
            if(p<1f)requestStudioAnimationFrame(view)
            return
        }
        if(!animate||now-chargeAt>2800L)return
        val alpha=if(now-chargeAt>2200L) (2800L-(now-chargeAt))/600f else 1f
        val s=0.85f+0.15f*(1f-(1f-p)*(1f-p))
        val cx=w/2f; val cy=h*0.10f+dp(10f)
        canvas.save(); canvas.scale(s,s,cx,cy)
        val rect=RectF(cx-dp(93f),cy-dp(29f),cx+dp(93f),cy+dp(29f))
        paint.reset(); paint.isAntiAlias=true; paint.color=0xff18261f.toInt(); paint.alpha=(240*alpha).toInt().coerceIn(0,255)
        canvas.drawRoundRect(rect,dp(22f),dp(22f),paint)
        val green=0xff79f29f.toInt()
        label(canvas,"⚡  $chargePercent%",cx,cy-dp(4f),19f,green,true)
        val bar=RectF(cx-dp(65f),cy+dp(8f),cx+dp(65f),cy+dp(15f))
        paint.color=0xff405748.toInt(); canvas.drawRoundRect(bar,dp(4f),dp(4f),paint)
        paint.color=green; bar.right=bar.left+bar.width()*chargePercent/100f*p
        canvas.drawRoundRect(bar,dp(4f),dp(4f),paint)
        canvas.restore(); requestStudioAnimationFrame(view)
    }

    // [BARU] Editor renders only widgets and a decorative sample card.
    fun drawEditorPreview(canvas:Canvas,view:View) {
        val w=view.width.toFloat(); val h=view.height.toFloat()
        if(w<=0f || h<=0f) return
        actualClockBottom=(view as? MultiStyleDepthClockView)?.actualClockBottom()
        (view as? MultiStyleDepthClockView)?.keepWidgetsBelow(smartWidgets.playerOpen)
        arrangement=(view as? MultiStyleDepthClockView)?.widgetArrangement()
        surfaceW=w;surfaceH=h;wallpaper=(view as? MultiStyleDepthClockView)?.layerProvider?.invoke()?.background // [BARU]
        NotificationFrost.backdrop(context,wallpaper,w,h)
        // [BARU] Orbit editor preview matches real bounded accessory geometry.
        if(layout==LockLayout.ORBIT){
            val authY=h*FingerprintLocation.y(context)
            val plan=arrangement?:WidgetPlacement.base(context,w,h)
            val bottom=layout.accessoryBottom(h,authY,density,StudioV16.clearance(context),prefs.getBoolean("now_bar",true))-plan.lift
            val enabled=prefs.getBoolean("glass_notifications",true)
            val transparent=NotificationStyle.transparent(context)
            val dots=dotMode()
            val start=accessoryStart(w,h,bottom,false,PreviewScene.now.cards) // [BARU]
            val reserved=layout.widgetLimit(bottom,density,enabled,dots,transparent,PreviewScene.now.cards,NotificationStyle.current(context))
            val widgetCount=SmartWidgets.spaceCount(context,plan.middle)
            val limit=max(reserved,min(start+dp(layout.accessoryGapDp+CompactWidgetPolicy.rowBudgetDp(widgetCount,WidgetLook.chosen(context)!=WidgetLook.CLASSIC)),bottom-(if(enabled)dp(56f) else 0f))) // [BARU] Same compact row budget as live. Match live three-card reservation.
            widgetBottom=smartWidgets.draw(canvas,w,h,limit,wallpaper,false,sampleTop=start+dp(layout.accessoryGapDp),arrangement=plan)
            val artwork=(view as? MultiStyleDepthClockView)?.let{it.displayArtwork?:it.layerProvider()}
            if(enabled&&PreviewScene.now.cards>0){ // [BARU] Sample stack matches the same live row/overflow policy.
                if(dots)layout.sampleNotificationTop(start,widgetBottom,bottom,density,true,transparent)?.let{top->OrbitChromePreview.dots(canvas,w,top,density,paint)}
                else IosNotificationCard.drawSampleStack(context,canvas,dp(layout.sideMarginDp),w-dp(layout.sideMarginDp),max(start,widgetBottom)+dp(layout.accessoryGapDp),bottom,transparent,notificationOptics,wallpaper,w,h,NotificationFold.headBottom(context,artwork,w,h)) // [BARU]
            }
            OrbitChromePreview.shortcuts(context,canvas,w,h,paint,wallpaper)
            smartWidgets.previewBar(canvas,w,h,authY,wallpaper) // [BARU]
            paint.reset();paint.isAntiAlias=true;paint.color=0xe6ffffff.toInt()
            canvas.drawRoundRect(RectF(w/2-dp(25f),h-dp(13f),w/2+dp(25f),h-dp(9f)),dp(3f),dp(3f),paint)
            return
        }
        widgets(canvas,w,h,h*0.8f,emptyList(),false) // [BARU] Noninteractive widget preview
        val sampleTop=max(h*0.56f,widgetBottom+dp(if(layout==LockLayout.ORBIT)layout.accessoryGapDp else 7f))
        val r=RectF(dp(layout.sideMarginDp),sampleTop,w-dp(layout.sideMarginDp),sampleTop+dp(64f)) // [BARU]
        // [BARU] Editor preview respects the selected mode. No sample notification
        // is injected into the real lockscreen.
        if(dotMode()){
            val center=w/2f
            val cy=r.top+dp(24f)
            for(i in -1..1){
                val x=center+i*dp(34f)
                paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(1.6f);paint.color=Color.WHITE
                val symbol=RectF(x-dp(8f),cy-dp(7f),x+dp(8f),cy+dp(5f))
                canvas.drawRoundRect(symbol,dp(4f),dp(4f),paint)
                canvas.drawLine(x-dp(3f),cy+dp(5f),x-dp(6f),cy+dp(9f),paint)
                paint.style=Paint.Style.FILL;paint.color=when(i){-1->0xff42e579.toInt();0->0xff40b9f6.toInt();else->0xffff695c.toInt()}
                canvas.drawCircle(x+dp(9f),cy-dp(9f),dp(2.6f),paint)
            }
        }else{
            val surface=!NotificationStyle.transparent(context)
            if(surface)notificationGlass(canvas,r) // [BARU]
            IosNotificationCard.draw(context,canvas,r,"LockStudio · "+StudioLocale.t(context,"Sample"),
                StudioLocale.t(context,"Live preview"),StudioLocale.t(context,"Example message • not a real notification"),"2m",null,drawSurface=false,surfaceAlreadyDrawn=surface)
        }
    }

    /** Fades and lifts one part of the screen into place after waking; -1 once it rests. */
    private fun stage(canvas:Canvas,stage:WakeSequence.Stage,elapsed:Long?,w:Float,h:Float):Int{
        val t=WakeSequence.progress(stage,elapsed?:-1L)
        if(t>=1f)return -1
        val count=canvas.saveLayerAlpha(0f,0f,w,h,(255f*t).toInt())
        canvas.translate(0f,dp(22f)*(1f-t))
        return count
    }

    /** The battery level in large figures, only where nothing else needs the room. */
    private fun chargeText(canvas:Canvas,w:Float,authY:Float){
        if(!LockEffects.on(context,LockEffects.CHARGE)||allListOpen||expandedKey!=null)return
        val percent=smartWidgets.barPercent()
        val y=authY-dp(74f)
        if(percent<0||bottomLift>0f||max(widgetBottom,actualClockBottom?:0f)>y-dp(48f))return
        val (level,detail)=SceneEffects.chargeText(context,percent)
        for((value,size,line) in listOf(Triple(level,44f,y),Triple(detail,13f,y+dp(20f)))){
            label(canvas,"",0f,0f,size,Color.WHITE,true)
            text.setShadowLayer(dp(5f),0f,dp(1f),0x99000000.toInt())
            canvas.drawText(value,w/2f,line,text)
            text.clearShadowLayer()
        }
    }

    /** [parts] is the last part to draw while a new process builds up its first lock screen; see [ColdStart]. */
    fun draw(canvas: Canvas, view: View, controls: Boolean = true, parts: Int = ColdStartPolicy.ALL) {
        if (view.width <= 0 || view.height <= 0) return
        // [BARU] Keep the legacy top island disabled.
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        val interactive=context.getSystemService(android.os.PowerManager::class.java).isInteractive
        authHit.setEmpty(); torchHit.setEmpty(); cameraHit.setEmpty(); notificationHit.setEmpty()
        replyHit.setEmpty(); openHit.setEmpty(); closeHit.setEmpty(); cardHits.clear();cardOpenHits.clear();imageHit.setEmpty(); resetPager();contentArea.setEmpty();scrollArea.setEmpty()
        clearDotHits() // [BARU]
        if (!controls) { expandedEntry = null; smartWidgets.stop(); if(dotMode()||allListOpen||expandedKey!=null){stopNotificationMotion();returnToStack=false;allListOpen=false;finishCollapse();resetDotState()}; return }
        val layers=(view as? MultiStyleDepthClockView)?.displayArtwork?: (view as? MultiStyleDepthClockView)?.layerProvider?.invoke()
        wallpaper=if(prefs.getBoolean("portrait_enabled",false))layers?.portrait?:layers?.background else layers?.background
        surfaceW=w;surfaceH=h // [BARU] Set before drawing shortcuts, not only cards.
        NotificationFrost.backdrop(context,wallpaper,w,h)
        headBottom=NotificationFold.headBottom(context,layers,w,h)
        val woke=(view as? MultiStyleDepthClockView)?.wakeSequence()
        actualClockBottom=(view as? MultiStyleDepthClockView)?.actualClockBottom()
        (view as? MultiStyleDepthClockView)?.keepWidgetsBelow(smartWidgets.playerOpen)
        arrangement=(view as? MultiStyleDepthClockView)?.widgetArrangement()
        // [BARU] Dim mode is only a custom presentation, never native AOD.
        if(prefs.getBoolean("master_low_power",false)) { /* Keep authentication and other controls available. */ }
        val cy = layout.shortcutCenterY(h,density) // [BARU] Draw and hit targets share coordinates.
        val r = dp(layout.shortcutRadiusDp)
        val left = dp(layout.shortcutInsetDp)
        val right = w - left
        // [BARU] Both slots accept every action. None removes both surface and hit target.
        val leftId=shortcut(true);val rightId=shortcut(false)
        torchHit.setEmpty();cameraHit.setEmpty()
        val buttons=stage(canvas,WakeSequence.Stage.SHORTCUTS,woke,w,h)
        if(LockShortcutPolicy.visible(leftId)){
            torchHit.set(left-r,cy-r,left+r,cy+r)
            glass(canvas,torchHit,r,shortcutOn(leftId))
            OrbitChromePreview.icon(context,canvas,leftId,left,cy,density,paint,shortcutOn(leftId))
        }
        if(LockShortcutPolicy.visible(rightId)){
            cameraHit.set(right-r,cy-r,right+r,cy+r)
            glass(canvas,cameraHit,r,shortcutOn(rightId))
            OrbitChromePreview.icon(context,canvas,rightId,right,cy,density,paint,shortcutOn(rightId))
        }
        if(buttons!=-1)canvas.restoreToCount(buttons)
        if(parts<ColdStartPolicy.WIDGETS)return
        // [BARU] Anchor the authentication shortcut to full display coordinates,
        // rather than the Activity/overlay content height (which may exclude bars).
        // FingerprintLocation puts it on top of the phone's own sensor.
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val displaySize = android.graphics.Point()
        @Suppress("DEPRECATION")
        val display = view.display
        @Suppress("DEPRECATION")
        if (display != null) display.getRealSize(displaySize)
        val screenW = if (displaySize.x > 0) displaySize.x.toFloat() else w
        val screenH = if (displaySize.y > 0) displaySize.y.toFloat() else h
        val position = FingerprintLocation.y(context)
        val cx = (screenW / 2f - location[0]).coerceIn(dp(60f), max(dp(60f), w - dp(60f)))
        val ay = (screenH * position - location[1]).coerceIn(h * 0.65f, h - dp(60f))
        // [BARU] One privacy-checked notification snapshot per frame.
        val entries=if(prefs.getBoolean("glass_notifications",true))LockNotificationService.lockEntries() else emptyList()
        val tiles=stage(canvas,WakeSequence.Stage.WIDGETS,woke,w,h)
        widgets(canvas,w,h,ay,entries)
        if(tiles!=-1)canvas.restoreToCount(tiles)
        if(parts<ColdStartPolicy.CARDS)return
        val alerts=stage(canvas,WakeSequence.Stage.CARDS,woke,w,h)
        cards(canvas, w, h, ay,entries)
        if(alerts!=-1)canvas.restoreToCount(alerts)
        if(woke!=null&&WakeSequence.running(woke))requestStudioAnimationFrame(view)
        if(parts<ColdStartPolicy.ALL)return
        if(interactive&&entries.isEmpty())chargeText(canvas,w,ay)
        // [BARU] Do not wake the screen, disclose an app identity or draw over authentication.
        val effect=NotificationAnimationStudio.mode(context)
        if(notificationLightAt>=0L&&NotificationAnimationStudio.motionAllowed(context)&&prefs.getBoolean("glass_notifications",true)&&effect in NotificationAnimationStudio.lightModes){
            val elapsed=SystemClock.uptimeMillis()-notificationLightAt
            if(elapsed in 0L until NotificationAnimationStudio.DURATION){
                NotificationAnimationStudio.draw(canvas,w,h,effect,NotificationAnimationStudio.color(context),elapsed.toFloat()/NotificationAnimationStudio.DURATION)
                requestStudioAnimationFrame(view)
            }else notificationLightAt=-1L
        }else notificationLightAt=-1L
        // [BARU] Ornamental icon; Android still controls actual authentication.
        fingerprintEffects.draw(canvas,view,cx,ay)
        // [BARU] The shortcut works while its icon is hidden.
        authHit.set(cx-dp(55f), ay-dp(37f), cx+dp(55f), ay+dp(45f))
        paint.style = Paint.Style.FILL; paint.color = 0xe6ffffff.toInt()
        // [BARU] Original Orbit bottom indicator, not a copy of a system navigation handle.
        val barHalf=dp(if(layout==LockLayout.ORBIT)25f else 49f)
        val bar=RectF(cx-barHalf,h-dp(13f),cx+barHalf,h-dp(9f))
        canvas.drawRoundRect(bar,dp(3f),dp(3f),paint)
        if(interactive)charge(canvas,view,w,h,ay)
        if(interactive){ // [BARU]
            pocket.update()
            if(pocket.blocked){
                canvas.drawColor(0xb3000000.toInt())
                paint.reset();paint.isAntiAlias=true;paint.color=Color.WHITE;paint.textAlign=Paint.Align.CENTER;paint.textSize=dp(16f)
                val ms=StudioLocale.ms(context)
                canvas.drawText(if(ms)"Mod poket" else "Pocket mode",w/2f,h*.5f,paint)
                paint.textSize=dp(13f)
                canvas.drawText(if(ms)"Buka bahagian atas skrin untuk guna" else "Uncover the top of the screen to use it",w/2f,h*.5f+dp(24f),paint)
                paint.textAlign=Paint.Align.LEFT
            }
        }
    }
}

// [BARU] Only launch the regular camera after native keyguard is truly unlocked.
internal fun openAuthenticatedCamera(context: Context,selected:String?=null) { // [BARU] Retain existing camera callers.
    val km = context.getSystemService(android.app.KeyguardManager::class.java)
    if (km.isDeviceLocked || km.isKeyguardLocked) return
    try {
        val id=LockShortcutPolicy.normalize(selected?:LockShortcutPolicy.read(context,false),false)
        if(id=="none"||LockShortcutPolicy.local(id))return // [BARU] Neither is an app launch.
        val action=when(id){
            "phone"->Intent(Intent.ACTION_DIAL) // [BARU] Dialer only after keyguard dismissal.
            "calculator"->Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALCULATOR)
            "calendar"->Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_CALENDAR)
            "music"->Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_MUSIC)
            "alarm"->Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
            "camera"->Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            else->LockShortcutPolicy.appPackage(id)?.let{context.packageManager.getLaunchIntentForPackage(it)} // [BARU]
        }?:throw android.content.ActivityNotFoundException()
        context.startActivity(action.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toast.makeText(context,if(StudioLocale.ms(context))"Aplikasi shortcut tidak tersedia." else "Shortcut app unavailable.",Toast.LENGTH_SHORT).show()
    }
}
