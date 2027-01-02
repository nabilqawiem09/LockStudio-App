package com.lockstudio.depth

// [BARU] Keep legacy IDs readable while using one layout on every surface.
internal enum class LockLayout(val id:String, val sideMarginDp:Float, val cardRadiusDp:Float,
    val accessoryGapDp:Float, val shortcutInsetDp:Float, val shortcutRadiusDp:Float,
    val shortcutY:Float, val cardGapDp:Float) {
    GLASS("glass",12f,22f,8f,43f,27f,.88f,8f),
    ORBIT("orbit",16f,20f,12f,45f,26f,.91f,10f);

    companion object {
        const val KEY="lock_layout"
        const val NOW_BAR_DP=56f
        const val NOW_BAR_WIDTH_DP=272f
        fun parse(value:String?):LockLayout=ORBIT // [BARU] Legacy settings use the same geometry.
        fun current(context:android.content.Context)=parse(DepthStore.prefs(context).getString(KEY,GLASS.id))
    }

    // [BARU] Compact accessories must stay above the authentication target.
    fun accessoryBottom(height:Float,authY:Float,density:Float,clearanceDp:Float=0f,reserveNowBar:Boolean=false):Float {
        // [BARU] One user-selected clearance applied to all live and preview accessory bounds.
        if(!height.isFinite()||!authY.isFinite()||!density.isFinite()||height<=0f||density<=0f)return 0f
        val extra=if(clearanceDp.isFinite())clearanceDp.coerceIn(0f,24f) else 0f
        val bar=if(reserveNowBar)nowBarVertical(height,density,authY) else null
        val above=bar?.takeIf{it.first<authY}?.let{it.first-it.second/2f-8f*density}?:Float.POSITIVE_INFINITY
        return (minOf(height*(if(this==ORBIT).77f else .755f),authY-38f*density,above)-extra*density).coerceAtLeast(0f)
    }

    fun shortcutCenterY(height:Float,density:Float):Float =
        minOf(height*shortcutY,height-71f*density).coerceAtLeast(0f)

    // [BARU] Prefer below authentication; use a compact capsule or reserve a separate row above it when necessary.
    fun nowBarVertical(h:Float,d:Float,authY:Float):Pair<Float,Float>? {
        if(!h.isFinite()||!d.isFinite()||!authY.isFinite()||h<=0f||d<=0f||authY !in 0f..h)return null
        val low=authY+49f*d
        val high=h-20f*d
        val available=high-low
        if(available>=40f*d){
            val height=minOf(NOW_BAR_DP*d,available)
            return shortcutCenterY(h,d).coerceIn(low+height/2f,high-height/2f) to height
        }
        val top=authY-(38f+NOW_BAR_DP)*d
        if(top>=72f*d)return (top+NOW_BAR_DP/2f*d) to NOW_BAR_DP*d
        return null
    }

    // [BARU] Free strip between the fingerprint touch area and the bottom controls. Two rows may shrink a
    // little to fit; null when they would become too small to read.
    fun widgetStrip(h:Float,authY:Float,d:Float,rows:Float,nowBar:Boolean):Pair<Float,Float>? {
        if(!h.isFinite()||!d.isFinite()||!authY.isFinite()||!rows.isFinite()||h<=0f||d<=0f||rows<=0f)return null
        val top=authY+48f*d
        val shortcuts=shortcutCenterY(h,d)-shortcutRadiusDp*d
        val bar=if(nowBar)nowBarVertical(h,d,authY)?.takeIf{it.first>authY}?.let{it.first-it.second/2f} else null
        val bottom=minOf(shortcuts-8f*d,(bar?:shortcuts)-6f*d)
        if(bottom-top<minOf(rows,70f*d))return null
        val height=minOf(rows,bottom-top)
        val start=top+(bottom-top-height)/2f
        return start to start+height
    }

    // [BARU] Reserve both shortcut hit boxes and the full fingerprint touch area.
    fun nowBarWidth(w:Float,h:Float,d:Float,authY:Float):Float {
        if(!d.isFinite()||!w.isFinite()||!h.isFinite()||!authY.isFinite()||d<=0f||w<=0f||h<=0f||authY !in 0f..h)return 0f // [BARU] Reject invalid or offscreen auth geometry.
        if(nowBarVertical(h,d,authY)==null)return 0f
        val room=w-2f*(shortcutInsetDp+shortcutRadiusDp+8f)*d
        return if(room>=144f*d)minOf(room,NOW_BAR_WIDTH_DP*d) else 0f
    }

    // [BARU] Align automatic depth shifts with the same safe edges as the editor.
    fun fitsClockWidth(left:Float,right:Float,width:Float):Boolean =
        width>0f && left<right && left>=width*.055f && right<=width*.945f

    // [BARU] Use the live row budget for the automatic clock and Magazine extension.
    fun clockLimit(height:Float,authY:Float,density:Float,normal:Float,widgets:Boolean,
        notifications:Boolean,dots:Boolean,transparent:Boolean,clearanceDp:Float=0f,notificationCount:Int=2,reserveNowBar:Boolean=false,widgetCount:Int=1,lift:Float=0f,
        style:NotificationStyle=NotificationStyle.CLASSIC,drawnWidgets:Boolean=false):Float { // [BARU]
        if(!widgets&&!notifications&&lift<=0f&&(!reserveNowBar||nowBarVertical(height,density,authY)?.first?.let{it<authY}!=true))return normal
        val bottom=accessoryBottom(height,authY,density,clearanceDp,reserveNowBar)-lift
        val limit=widgetLimit(bottom,density,notifications,dots,transparent,notificationCount,style) // [BARU]
        // A paged card needs a 56 dp body and 24 dp controls, plus the clock gap.
        val widgetRoom=if(widgets)maxOf(CompactWidgetPolicy.rowBudgetDp(widgetCount,drawnWidgets)*density,height*.10f)+accessoryGapDp*density else 0f
        return minOf(normal,(limit-widgetRoom).coerceAtLeast(height*.30f))
    }

    // [BARU] No preview card can overlap the fitted clock, widgets or fingerprint.
    // Null means there is not enough space to display a legible sample.
    fun sampleNotificationTop(clockBottom:Float,widgetBottom:Float,bottom:Float,
        density:Float,dots:Boolean,transparent:Boolean):Float? {
        val minTop=maxOf(clockBottom,widgetBottom)+accessoryGapDp*density
        val minHeight=(if(dots)48f else 76f)*density
        val normalHeight=(if(dots)48f else NotificationCapsule.rowHeightDp(transparent))*density // [BARU]
        if(bottom-minTop<minHeight)return null
        return if(dots)minTop else maxOf(minTop,bottom-normalHeight)
    }

    // [BARU] Share the notification row budget across live and preview surfaces.
    fun widgetLimit(bottom:Float,density:Float,notifications:Boolean,dots:Boolean,
        transparent:Boolean,notificationCount:Int=2,style:NotificationStyle=NotificationStyle.CLASSIC):Float = // [BARU]
        if(!notifications)bottom else (bottom-(if(dots)48f else NotificationStackPolicy.reserveDp(notificationCount,transparent,style))*density-accessoryGapDp*density).coerceAtLeast(0f)
}

// [BARU] The compact notification is a true adaptive stadium shape. Expanded
// readers retain a bounded radius so their controls never fall into curved ends.
internal object NotificationCapsule {
    fun rowHeightDp(transparent:Boolean)=if(transparent)78f else 84f
    fun radius(width:Float,height:Float,density:Float,expanded:Boolean=false):Float {
        // [BARU] Reject invalid display geometry before it reaches Canvas.
        if(!width.isFinite()||!height.isFinite()||!density.isFinite()||
            width<=0f||height<=0f||density<=0f)return 0f
        val half=minOf(width,height)/2f
        return if(expanded)minOf(half,28f*density) else half
    }
}

// [BARU] Never silently hide alerts behind an unlabelled carousel. Fit up to
// three independent cards, with a tappable count for everything that cannot fit.
internal object NotificationStackPolicy {
    const val compactRowDp=64f
    const val denseRowDp=48f // [BARU] Preserve a two-line identity when vertical space is tight.
    const val gapDp=6f
    const val headerDp=28f
    const val summaryDp=44f
    const val previewCount=3 // [BARU] Preview reserves the full visible stack maximum.
    const val maxLiveEntries=50 // [BARU] Same bounded reader capacity for card and dot modes.
    // [BARU] Explicit sample rows must not read real personal notifications.
    fun resolveCount(enabled:Boolean,overrideCount:Int?,liveCount:()->Int):Int =
        if(!enabled)0 else (overrideCount?:liveCount()).coerceAtLeast(0)
    // [BARU] The reader works only with an already privacy-filtered snapshot.
    fun matchesReaderScope(scope:String?,identity:String):Boolean=scope==null||scope==identity
    fun <T> readerEntries(entries:List<T>,scope:String?,identity:(T)->String):List<T> =
        if(scope==null)entries else entries.filter{matchesReaderScope(scope,identity(it))}
    // [BARU] A protected group can expand to redacted rows. Only a specific
    // protected notification requires native authentication to read its content.
    fun requiresReadUnlock(redacted:Boolean,group:Boolean):Boolean=redacted&&!group
    data class Plan(val rows:Int,val rowDp:Float,val headerDp:Float,val gapDp:Float,val heightDp:Float)
    // [BARU] One conversation may update several notification entries. Auto Fit
    // reserves the same number of cards the live renderer will actually draw.
    fun displayCount(chatIdentities:List<String?>,appIdentities:List<String> = emptyList(),groupApps:Boolean=false):Int {
        // [BARU] Use the same identity as the visible stack: chats stay independent,
        // while ordinary alerts share one row per app only when grouping is enabled.
        return chatIdentities.indices.map{i->
            chatIdentities[i]?.takeIf{it.isNotBlank()}?.let{"chat:$it"}
                ?:if(groupApps)appIdentities.getOrNull(i)?.takeIf{it.isNotBlank()}?.let{"app:$it"}?:"entry:$i"
                else "entry:$i"
        }.distinct().size
    }
    // [BARU] On tall displays, reserve all three supported rows before allocating widgets.
    // This prevents the third real alert from being hidden behind “+more”.
    fun reserveDp(count:Int,transparent:Boolean,style:NotificationStyle=NotificationStyle.CLASSIC):Float=NotificationStylePolicy.reserveDp(style,count)?:when{
        count<=0->0f
        count==1->NotificationCapsule.rowHeightDp(transparent)
        count==2->2*compactRowDp+gapDp+headerDp
        else->3*compactRowDp+2*gapDp+headerDp
    }
    // [BARU] What full-height cards need on top of [reserveDp].
    fun fullRowsExtraDp(count:Int,transparent:Boolean,style:NotificationStyle=NotificationStyle.CLASSIC):Float =
        if(count<=1||NotificationStylePolicy.reserveDp(style,count)!=null)0f else minOf(count,previewCount)*(NotificationCapsule.rowHeightDp(transparent)-compactRowDp)
    fun plan(availableDp:Float,count:Int,transparent:Boolean,totalCount:Int=count):Plan {
        if(!availableDp.isFinite()||availableDp<=0f||count<=0)return Plan(0,0f,0f,0f,0f)
        val header=if(totalCount>1)headerDp else 0f
        val rows=((availableDp-header+gapDp)/(denseRowDp+gapDp)).toInt().coerceIn(0,minOf(previewCount,count))
        if(rows==0)return Plan(0,0f,minOf(summaryDp,availableDp),0f,minOf(summaryDp,availableDp))
        val row=minOf(NotificationCapsule.rowHeightDp(transparent),(availableDp-header-(rows-1)*gapDp)/rows)
        return Plan(rows,row,header,gapDp,header+rows*row+(rows-1)*gapDp)
    }
}

// [BARU] Frosted Conversation reserves only the space needed, with a scrollable ceiling.
internal object FrostedReaderPolicy {
    const val headerDp=58f
    const val rowDp=72f
    const val gapDp=5f
    const val bottomDp=8f
    fun stackHeight(available:Float,count:Int):Float {
        if(!available.isFinite()||available<116f||count<=0)return 0f
        return minOf(available,headerDp+bottomDp+count*rowDp+(count-1)*gapDp)
    }
    fun messageHeight(available:Float,body:Float,fullPhoto:Boolean):Float {
        if(!available.isFinite()||available<160f)return 0f
        if(fullPhoto||!body.isFinite())return available
        return minOf(available,maxOf(160f,body.coerceAtLeast(0f)+140f))
    }
}

// [BARU] Keep independent manual choices for tall and regular clocks.
internal object ClockFitPolicy {
    fun key(tall:Boolean) = if(tall) "adaptive_auto_height" else "clock_autofit"

    // [BARU] Only legacy standard faces need a persistent fit at photo import.
    // Adjustable faces fit at draw time. Magazine and Tall own their geometry.
    fun fitOnImport(enabled:Boolean, mode:MultiStyleDepthClockView.DepthMode,
        adjustable:Boolean, portraitTall:Boolean) =
        enabled && mode==MultiStyleDepthClockView.DepthMode.STANDARD && !adjustable && !portraitTall

    // [BARU] Geometry and automatic fit are independent for each depth mode.
    fun key(mode:MultiStyleDepthClockView.DepthMode)=when(mode){
        MultiStyleDepthClockView.DepthMode.STANDARD->"clock_autofit"
        MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE->"magazine_auto_fit"
        MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL->"adaptive_auto_height"
        MultiStyleDepthClockView.DepthMode.AQUATIC->"aquatic_auto_fit"
    }
    // [BARU] Legacy presets may omit any of the three independent Auto Fit
    // choices. Missing fit keys preserve the current mode choice on restore.
    fun preserveWhenMissing(key:String)=MultiStyleDepthClockView.DepthMode.entries.any{key(it)==key}
    fun extended(mode:MultiStyleDepthClockView.DepthMode)=mode!=MultiStyleDepthClockView.DepthMode.STANDARD
    // [BARU] Adaptive Tall depends on a scene matte. Magazine follows the
    // existing foreground contour and does not need semantic scene analysis.
    fun needsSceneAnalysis(mode:MultiStyleDepthClockView.DepthMode,hasScene:Boolean)=
        mode==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL&&!hasScene
    // [BARU] Editor switches prepare the matte only when automatic Tall fitting is actually enabled.
    fun prepareSceneOnEnable(enabled:Boolean,mode:MultiStyleDepthClockView.DepthMode,hasScene:Boolean)=
        enabled&&needsSceneAnalysis(mode,hasScene)
    // [BARU] Reject stale asynchronous Standard fits after a wallpaper or depth-mode change.
    fun acceptResult(expectedRevision:Long,currentRevision:Long,expectedMode:MultiStyleDepthClockView.DepthMode,
        currentMode:MultiStyleDepthClockView.DepthMode)=expectedRevision==currentRevision&&expectedMode==currentMode
    // [BARU] One mode-aware label is shared by the dashboard, live editor and shortcut hub.
    fun label(mode:MultiStyleDepthClockView.DepthMode,ms:Boolean)=when(mode){
        MultiStyleDepthClockView.DepthMode.STANDARD->if(ms)"Auto Fit · kedudukan jam" else "Auto Fit · clock position"
        MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE->if(ms)"Auto Fit · kontur subjek" else "Auto Fit · subject contour"
        MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL->if(ms)"Auto Fit · ketinggian & ruang" else "Auto Fit · height & space"
        MultiStyleDepthClockView.DepthMode.AQUATIC->if(ms)"Auto Fit · permukaan air" else "Auto Fit · water surface"
    }
    fun manualGeometry(key:String)=key in setOf("clock_stretch","master_width","size","position","position_x")
    fun disableForManual(p:android.content.SharedPreferences,edit:android.content.SharedPreferences.Editor,key:String){
        if(key==AquaticPolicy.LINE)edit.putBoolean(AquaticPolicy.AUTO_LINE,false) // [BARU] A dragged waterline wins.
        if(manualGeometry(key))edit.putBoolean(ClockFitPolicy.key(MultiStyleDepthClockView.depthMode(p)),false)
    }
    // [BARU] Layer opacity is independent of readability, fit and selected mode.
    // The user may control strength or disable depth, never an automatic fallback.
    fun maskAlpha(enabled:Boolean,strength:Float,hasMask:Boolean):Int =
        if(enabled&&hasMask&&strength.isFinite())kotlin.math.round(strength.coerceIn(0f,1f)*255f).toInt() else 0

    // [BARU] Return the first readable candidate, otherwise keep the exact original geometry.
    inline fun <T> firstReadableOr(original:T,candidates:Iterable<T>,readable:(T)->Boolean):T {
        for(candidate in candidates)if(readable(candidate))return candidate
        return original
    }

    fun manualHeight(tall:Boolean, key:String) = tall && key=="clock_stretch"

    fun tall(prefs:android.content.SharedPreferences) =
        MultiStyleDepthClockView.depthMode(prefs)==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL
}
