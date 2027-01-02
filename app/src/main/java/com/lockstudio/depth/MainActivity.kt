package com.lockstudio.depth

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val prefs by lazy { DepthStore.prefs(this) }
    private val segmenter by lazy {
        SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder().enableForegroundBitmap().build()
        )
    }
    private val renderer = DepthRenderer()
    private val handler = Handler(Looper.getMainLooper())
    private var layers: DepthStore.Layers? = null
    private var loadedRevision=-1L
    private var selected: Bitmap? = null
    private var selectedPhoto: PhotoQuality.Import? = null
    private var qualityRow: TextView? = null
    private var segmenterUsed = false
    private var busy = false
    private lateinit var preview: View
    // [BARU] Synchronize displayed slider values after automatic fitting.
    private val sliderSync = mutableMapOf<String, () -> Unit>()
    // [BARU] Premium dashboard design system and live gallery.
    private val galleryViews = mutableListOf<MultiStyleDepthClockView>()
    private val galleryRefresh = mutableListOf<() -> Unit>()
    // [BARU] Dashboard navigation only; independent of the lockscreen renderer.
    private var activeTab = 0
    // [BARU] Single pinned live preview shared by non-Studio tabs.
    private var tabPreview: StudioScreenPreview? = null
    private var previewHolder: LinearLayout? = null
    private var updateWidgetTiles: (() -> Unit)? = null
    private var widgetAccessStatus: TextView?=null
    // [BARU] Keep duplicate controls and popup changes synchronized without writing
    // preferences a second time from programmatic switch updates.
    private val settingSync=mutableListOf<()->Unit>()
    private var syncingSettings=false
    private fun syncSettings(){
        if(syncingSettings)return
        syncingSettings=true
        try{settingSync.forEach{it()}}finally{syncingSettings=false}
    }
    private val liveSettings=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,_ ->
        if(!isDestroyed) runOnUiThread { if(!isDestroyed){syncSettings();tabPreview?.invalidate();if(::preview.isInitialized)preview.invalidate();if(activeTab==5)updateWidgetTiles?.invoke()} }
    }
    private var selectDashboardTab: ((Int) -> Unit)? = null
    private var lastNotificationRebind = -10000L
    // Read after FlowUi.apply, so they follow the chosen accent.
    private val accent by lazy { FlowUi.accent(this) }
    private val onAccent by lazy { FlowUi.onAccent(this) }
    private val ink by lazy { FlowUi.ink(this) }
    private val muted by lazy { FlowUi.muted(this) }
    private val surface by lazy { FlowUi.surface(this) }

    private fun panel(radius: Int = 24, color: Int = surface, edge: Int = 0) = FlowUi.shape(this, color, radius, edge)

    private fun refreshGallery() {
        // [BARU] Keep hidden gallery previews quiet; refresh when the tab opens.
        if (activeTab != 1) return
        galleryViews.forEach { it.invalidate() }
        galleryRefresh.forEach { it() }
    }

    private fun syncClockSliders() {
        sliderSync.values.forEach { it() }
        preview.invalidate()
        refreshGallery()
    }

    @Suppress("DEPRECATION")
    private fun screenAspect(): Float {
        val size = android.graphics.Point()
        windowManager.defaultDisplay.getRealSize(size)
        return if (size.x > 0 && size.y > 0) size.x.toFloat() / size.y else 0.45f
    }

    private fun fitSavedWallpaper() {
        val current = layers ?: return
        if (busy) return
        // [BARU] Creative modes use the renderer's real alpha-edge fit, not the
        // legacy import scan that deliberately avoids the foreground.
        val mode=MultiStyleDepthClockView.depthMode(prefs)
        if(ClockFitPolicy.extended(mode)){
            if(!ClockFitPolicy.needsSceneAnalysis(mode,current.scene!=null)){
                prefs.edit().putBoolean(ClockFitPolicy.key(mode),true).apply()
                syncSettings();syncClockSliders();tabPreview?.invalidate();preview.invalidate()
                return
            }
            // [BARU] “Fit current wallpaper” must prepare the actual scene matte
            // used by Adaptive Tall instead of only toggling its preference.
            val revision=prefs.getLong("revision",0L)
            val app=applicationContext
            val ms=StudioLocale.ms(this)
            setBusy(true,if(ms)"Menganalisis ruang Adaptive Tall…" else "Analyzing Adaptive Tall space…")
            Thread{
                val result=runCatching{AutoSceneDepth.analyze(app,current.background,current.foreground)}.getOrNull()
                var prepared:DepthStore.Layers?=null
                if(result!=null&&prefs.getLong("revision",0L)==revision){
                    val base=current.copy(scene=result.foreground,focus=result.focused,human=result.human)
                    prepared=PortraitStudio.prepare(base,PortraitStudio.settings(prefs))
                    if(prefs.getLong("revision",0L)==revision)runCatching{DepthStore.save(app,prepared!!)}
                        .onFailure{prepared=null}
                    else prepared=null
                }
                runOnUiThread{
                    if(isDestroyed)return@runOnUiThread
                    val edit=prefs.edit().putBoolean(ClockFitPolicy.key(mode),true)
                    if(prepared!=null&&prefs.getLong("revision",0L)==revision){
                        val now=System.currentTimeMillis()
                        edit.putLong("revision",now).putInt("scene_mask_schema",3)
                            .putString("scene_depth_labels",result!!.labels.joinToString(", "))
                        if(prefs.getLong("scenic_depth_revision",-1L)==revision)edit.putLong("scenic_depth_revision",now)
                        layers=prepared;loadedRevision=now
                    }
                    edit.apply()
                    syncSettings();syncClockSliders();tabPreview?.invalidate();preview.invalidate()
                    setBusy(false,if(prepared!=null){
                        if(ms)"Adaptive Tall dipadankan dengan ruang gambar" else "Adaptive Tall fitted to image space"
                    }else{
                        if(ms)"Scene tidak jelas; Auto Fit menggunakan mask subjek sedia ada" else "Scene unclear; Auto Fit is using the existing subject mask"
                    })
                }
            }.start()
            return
        }
        val aspect = screenAspect()
        val revision=prefs.getLong("revision",0L) // [BARU] Bind this result to the exact wallpaper and mode.
        setBusy(true, this@MainActivity.getString(R.string.studio_text_091))
        Thread {
            val fit = MultiStyleDepthClockView.autoFitToWallpaperSubject(current.foreground, aspect)
            runOnUiThread {
                if (!isDestroyed) {
                    val currentMode=MultiStyleDepthClockView.depthMode(prefs)
                    if (fit != null&&ClockFitPolicy.acceptResult(revision,prefs.getLong("revision",0L),mode,currentMode)) {
                        // [BARU] A successful explicit fit also enables Standard Auto Fit; failed/stale work changes nothing.
                        fit.applyTo(prefs.edit().putBoolean(ClockFitPolicy.key(mode),true)).apply()
                        syncSettings();syncClockSliders()
                        setBusy(false, this@MainActivity.getString(R.string.studio_text_092))
                    } else setBusy(false, this@MainActivity.getString(R.string.studio_text_093))
                }
            }
        }.start()
    }
    private lateinit var status: TextView
    private lateinit var pick: Button
    private lateinit var retry: Button
    private lateinit var applyWallpaper: Button
    // [BARU] Overlay permission and explicit opt-in controls.
    private lateinit var overlayToggle: Switch
    private lateinit var accessibilityStatus: TextView
    private var notificationStatusView: TextView? = null

    private fun refreshNotificationStatus() {
        val component = ComponentName(this, LockNotificationService::class.java)
        val manager = getSystemService(android.app.NotificationManager::class.java)
        val granted = manager.isNotificationListenerAccessGranted(component)
        notificationStatusView?.text = when {
            LockNotificationService.connected -> if(StudioLocale.ms(this))"Akses aktif • ${LockNotificationService.cards.sumOf { it.count }} notifikasi" else "Access active • ${LockNotificationService.cards.sumOf { it.count }} notifications"
            granted -> this@MainActivity.getString(R.string.studio_text_089)
            else -> this@MainActivity.getString(R.string.studio_text_090)
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (granted && !LockNotificationService.connected && now-lastNotificationRebind >= 10000L) {
            lastNotificationRebind = now
            try { android.service.notification.NotificationListenerService.requestRebind(component) }
            catch (_: Exception) {}
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            if (activeTab == 0) preview.invalidate() else tabPreview?.invalidate()
            if (activeTab == 1) refreshGallery()
            if (activeTab == 3) refreshNotificationStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // [BARU] Retire only LockStudio's removed ambient settings; never change native AOD.
        if(prefs.all.keys.any{it.startsWith("ambient_")}){
            val clean=prefs.edit()
            prefs.all.keys.filter{it.startsWith("ambient_")}.forEach{clean.remove(it)}
            clean.apply()
        }
        layers = DepthStore.load(this)
        loadedRevision=prefs.getLong("revision",0L)
        if(ColdStart.pending)layers?.let{artwork->Thread{ColdStart.read(applicationContext,artwork)}.start()}
        // [BARU] Keep the defaults explicit even if the sliders have never been moved.
        val defaults = prefs.edit()
        if (!prefs.contains("position_x")) defaults.putInt("position_x", 50)
        if (!prefs.contains("position")) defaults.putInt("position", 27)
        if (!prefs.contains("size")) defaults.putInt("size", 100)
        defaults.putString("clock_style", MultiStyleDepthClockView.style(prefs).name)
        // [BARU] Migrate old lens choices without resetting saved positions or colors.
        if(prefs.getString("master_material","preset") in listOf("glass","optical","frosted","diffusion"))
            defaults.putString("master_material",if(prefs.getBoolean("master_gradient",false))"gradient" else "preset")
        defaults.apply()
        activeTab = (state?.getInt("dashboard_tab") ?: 0).coerceIn(0,5)
        adjustNext = state?.getBoolean("adjust_next") ?: false
        FlowAccent.follow(prefs, layers?.background)
        shownAccent = FlowAccent.style(prefs)
        FlowUi.apply(this)
        buildUi()
        prefs.registerOnSharedPreferenceChangeListener(liveSettings)
        if(state==null)pickIfAsked()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        setIntent(intent)
        pickIfAsked()
    }
    /** A focus mode asks for its wallpaper here, so it goes through the same steps as any other. */
    private fun pickIfAsked(){
        if(!intent.getBooleanExtra(FocusModes.PICK,false))return
        intent.removeExtra(FocusModes.PICK)
        if(!busy&&!PhotoPicker.open(this,PhotoPicker.IMAGE,100))status.text=getString(R.string.studio_text_018)
    }

    private var shownAccent = 0
    /** Rebuilds the screen when its accent is out of date; waits while a dialog is open or a photo is processed. */
    private fun recolor() {
        if (isDestroyed || isFinishing || busy || !hasWindowFocus()) return
        if (loadedRevision == prefs.getLong("revision", 0L)) FlowAccent.follow(prefs, layers?.background)
        if (FlowAccent.style(prefs) != shownAccent) recreate() else offerAdjust()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) recolor()
    }

    // [BARU] Restore the selected tab across Activity recreation.
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("dashboard_tab", activeTab)
        outState.putBoolean("adjust_next", adjustNext)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Back returns to Studio before leaving the dashboard")
    override fun onBackPressed() {
        if (activeTab != 0) selectDashboardTab?.invoke(0) else super.onBackPressed()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    // [BARU] Gallery, live preview and persistent clock controls.
    private fun buildUi() {
        // [BARU] Five independent pages with a fixed bottom navigation.
        // Each page retains its controls, scroll position and existing callbacks.
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            FlowUi.page(this@MainActivity, this)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(16), dp(10))
        }
        val brand = TextView(this).apply {
            text = "LockStudio"; textSize = 26f; maxLines = 1
            typeface = FlowUi.medium; setTextColor(ink)
        }
        header.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        val version = TextView(this).apply {
            // [BARU] Read the actual installed package version, not a stale label.
            text = "V"+(runCatching{packageManager.getPackageInfo(packageName,0).versionName}.getOrNull()?:"5.6"); textSize = 11f; setTextColor(muted); typeface = FlowUi.medium
            background = FlowUi.pill(this@MainActivity, 0, 12, FlowUi.outline(this@MainActivity))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        header.addView(version)
        // [BARU] Tap the installed version or use the System Access update button.
        version.setOnClickListener{StudioUpdater.show(this)}
        shell.addView(header)
        // [BARU] Always-visible permission action, outside the scroll and preview.
        val widgetAccessBar=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(3),dp(16),dp(5))
            visibility=View.GONE
        }
        widgetAccessBar.addView(Button(this).apply{
            text=WidgetAccess.title(this@MainActivity);isAllCaps=false;textSize=15f
            typeface=FlowUi.medium;setTextColor(onAccent)
            background=this@MainActivity.getDrawable(R.drawable.flow_button_accent)
            setOnClickListener{WidgetAccess.start(this@MainActivity)}
        },LinearLayout.LayoutParams(-1,dp(56)))
        widgetAccessStatus=TextView(this).apply{
            text=WidgetAccess.status(this@MainActivity);textSize=11f;setTextColor(muted)
            setPadding(dp(4),dp(2),dp(4),dp(2))
        }
        widgetAccessBar.addView(widgetAccessStatus)
        shell.addView(widgetAccessBar)
        // [BARU] Live clock on every tab, pinned above scrolling controls.
        val previewPanel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),0,dp(16),dp(4))}
        val previewBar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val previewTitle=TextView(this).apply{text=StudioLocale.t(this@MainActivity,"Live preview");textSize=16f;typeface=FlowUi.medium;setTextColor(ink);setPadding(dp(4),0,0,0)}
        previewBar.addView(previewTitle,LinearLayout.LayoutParams(0,-2,1f))
        fun small(title:String)=Button(this).apply{
            textSize=12f;text=title;setTextColor(ink);minWidth=0;minimumWidth=0
            background=android.graphics.drawable.InsetDrawable(FlowUi.pill(this@MainActivity,0,18,FlowUi.outline(this@MainActivity)),0,dp(7),0,dp(7))
            setPadding(dp(14),0,dp(14),0);minHeight=dp(48);minimumHeight=dp(48)
        }
        fun foldLabel(open:Boolean)=if(StudioLocale.ms(this))if(open)"Sorok" else "Tunjuk" else if(open)"Hide" else "Show"
        val fold=small(foldLabel(true)).apply{contentDescription=StudioLocale.t(this@MainActivity,"Hide preview")}
        val enlarge=small(if(StudioLocale.ms(this))"Besarkan" else "Expand").apply{contentDescription=StudioLocale.t(this@MainActivity,"Expand preview")}
        previewBar.addView(fold,LinearLayout.LayoutParams(-2,-2).apply{marginEnd=dp(6)});previewBar.addView(enlarge);previewPanel.addView(previewBar)
        // [BARU] Full-height, centered preview; no empty side panel.
        val previewBody=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_HORIZONTAL;background=panel(28);setPadding(dp(8),dp(12),dp(8),dp(10))}
        val live=StudioScreenPreview(this){layers}.apply{contentDescription=StudioLocale.t(this@MainActivity,"Live preview");background=panel(18,Color.BLACK,Color.BLACK);clipToOutline=true}
        tabPreview=live
        val ph=minOf(dp(330),(resources.displayMetrics.heightPixels*0.37f).toInt()).coerceAtLeast(dp(115))
        val compactWidgetPreviewHeight=minOf(ph,dp(195))
        previewBody.addView(live,LinearLayout.LayoutParams((ph*screenAspect().coerceIn(0.42f,0.65f)).roundToInt(),ph))
        previewBody.addView(TextView(this).apply{text=StudioLocale.t(this@MainActivity,"Preview with sample data");textSize=11f;gravity=Gravity.CENTER;setTextColor(muted);setPadding(0,dp(5),0,0)},LinearLayout.LayoutParams(-1,-2))
        previewPanel.addView(previewBody)
        previewHolder=previewPanel
        fold.setOnClickListener{val show=previewBody.visibility!=View.VISIBLE;previewBody.visibility=if(show)View.VISIBLE else View.GONE;fold.text=foldLabel(show);fold.contentDescription=StudioLocale.t(this,if(show)"Hide preview" else "Show preview")}
        enlarge.setOnClickListener{
            val frame=android.widget.FrameLayout(this)
            val large=StudioScreenPreview(this){layers}.apply{mode=activeTab;exampleId=tabPreview?.exampleId;contentDescription=StudioLocale.t(this@MainActivity,"Live preview")}
            val aspect=screenAspect().coerceIn(0.42f,0.65f)
            val height=minOf((resources.displayMetrics.heightPixels*0.78f).toInt(),((resources.displayMetrics.widthPixels-dp(40))/aspect).roundToInt()).coerceAtLeast(dp(100))
            val width=(height*aspect).roundToInt()
            frame.addView(large,android.widget.FrameLayout.LayoutParams(width,height,Gravity.CENTER))
            android.app.AlertDialog.Builder(this).setTitle(StudioLocale.t(this,"Live preview")).setView(frame).setPositiveButton(android.R.string.ok,null).show()
        }
        live.setOnClickListener{enlarge.performClick()}
        shell.addView(previewPanel)
        val content = android.widget.FrameLayout(this)
        shell.addView(content, LinearLayout.LayoutParams(-1,0,1f))
        val pages = List(6) {
            ScrollView(this).apply {
                isFillViewport = true; isVerticalScrollBarEnabled = false
                visibility = View.GONE
            }
        }
        val roots = pages.map { page ->
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16),dp(4),dp(16),dp(28))
                page.addView(this,android.widget.FrameLayout.LayoutParams(-1,-2))
                content.addView(page,android.widget.FrameLayout.LayoutParams(-1,-1))
            }
        }
        var root = roots[0]
        // FlowGroup for settings; the hero text at the top lies straight on the page.
        var section:LinearLayout = root
        var sectionBase = root
        val searchGroups=mutableMapOf<View,View>() // [BARU]
        val intelligentTargets=mutableMapOf<String,Pair<Int,TextView>>() // [BARU] References to original controls only.
        // [BARU] Consistent grouped, optionally collapsible settings. All callbacks
        // and preference keys stay on their original controls.
        fun local(ms:String,en:String)=if(StudioLocale.ms(this))ms else en
        // [BARU] Which of the eight categories the next group belongs to.
        val places=mutableMapOf<View,SettingsPlace>()
        var category=SettingsCategory.WALLPAPER
        var advanced=false
        fun place(next:SettingsCategory,rare:Boolean=false){category=next;advanced=rare}
        fun group(title:String,detail:String="",collapsed:Boolean=false,tiles:Boolean=false){
            val body=FlowGroup(this,padded=false).apply{visibility=if(collapsed)View.GONE else View.VISIBLE}
            val heading=TextView(this).apply{
                text=title;textSize=17f;typeface=FlowUi.medium
                setTextColor(ink);minHeight=dp(52);gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(6),dp(8),dp(6),dp(8));isClickable=true;isFocusable=true
                background=FlowUi.touch(this@MainActivity)
            }
            fun mark(open:Boolean){
                heading.setCompoundDrawablesRelative(null,null,
                    FlowUi.icon(this,if(open)R.drawable.flow_ic_expand else R.drawable.flow_ic_chevron,muted),null)
                heading.contentDescription=title+", "+if(open)local("dikembangkan","expanded") else local("diringkaskan","collapsed")
            }
            heading.setOnClickListener{
                val open=body.visibility!=View.VISIBLE
                body.visibility=if(open)View.VISIBLE else View.GONE
                mark(open)
            }
            mark(!collapsed)
            sectionBase.addView(heading,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(if(sectionBase.childCount>1)12 else 0)})
            if(detail.isNotBlank())body.addView(FlowUi.bare(TextView(this).apply{text=detail;textSize=13f;setTextColor(muted);setPadding(dp(6),0,dp(6),dp(10))}))
            sectionBase.addView(body)
            searchGroups[body]=heading // [BARU] Search opens the real collapsed group.
            places[body]=SettingsPlace(category,title,advanced,tiles)
            section=body
        }
        // [BARU] Section routing keeps all the original settings in their own tab.
        fun sectionStart(tab: Int,kicker: String, heading: String, description: String) {
            root = roots[tab]
            root.addView(TextView(this).apply {
                text = kicker.substringAfter("/").trim(); textSize = 11f; letterSpacing = 0.14f
                typeface = FlowUi.medium; setTextColor(accent)
                setPadding(dp(6), dp(26), dp(6), dp(6))
            })
            root.addView(TextView(this).apply {
                text = heading; textSize = 22f
                typeface = FlowUi.medium; setPadding(dp(6), 0, dp(6), 0)
                setTextColor(ink)
            })
            root.addView(TextView(this).apply {
                text = description; textSize = 13f; setTextColor(muted)
                setPadding(dp(6), dp(4), dp(6), dp(12))
            })
            sectionBase=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL} // [BARU] Groups are siblings, never nested by accident.
            root.addView(sectionBase, LinearLayout.LayoutParams(-1, -2))
            section=FlowGroup(this,padded=false)
            if(tab!=1)places[section]=SettingsPlace(category,heading,advanced) // [BARU]
            sectionBase.addView(section, LinearLayout.LayoutParams(-1, -2))
        }

        fun label(value: String, size: Float = 14f): TextView = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(if(size<=12f)muted else ink)
            section.addView(this, LinearLayout.LayoutParams(-1, -2).apply{topMargin=dp(if(size<=12f)4 else 12);bottomMargin=dp(12)})
        }

        label(this@MainActivity.getString(R.string.studio_text_013), 30f).apply {
            typeface = FlowUi.medium; setPadding(dp(6),0,dp(6),0)
        }
        place(SettingsCategory.WALLPAPER)
        sectionStart(0,"01  /  WALLPAPER", this@MainActivity.getString(R.string.studio_text_110), this@MainActivity.getString(R.string.studio_text_014))
        preview = StudioScreenPreview(this){layers}.apply{mode=0;contentDescription=StudioLocale.t(this@MainActivity,"Live preview")}
        val previewWidth = minOf(dp(230), (resources.displayMetrics.widthPixels - dp(72)).coerceAtLeast(dp(120)))
        val phoneFrame = android.widget.FrameLayout(this).apply {
            background = panel(30, FlowUi.raised(this@MainActivity))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        preview.background = panel(26, Color.BLACK, Color.BLACK)
        preview.clipToOutline = true
        phoneFrame.addView(preview, android.widget.FrameLayout.LayoutParams(-1, -1))
        section.addView(phoneFrame, LinearLayout.LayoutParams(previewWidth,
            (previewWidth / screenAspect().coerceIn(0.42f, 0.65f)).roundToInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(18); bottomMargin = dp(10)
        })

        status = label(if (layers == null) this@MainActivity.getString(R.string.studio_text_015)
            else this@MainActivity.getString(R.string.studio_text_016))
        fun button(title: String, icon: Int = 0, action: () -> Unit): Button = Button(this).apply {
            FlowUi.rowStyle(this, icon)
            FlowUi.row(this, title)
            setPadding(dp(16), dp(10), dp(14), dp(10))
            setOnClickListener { action() }
            section.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        pick = button(this@MainActivity.getString(R.string.studio_text_017)) {
            // [BARU] Open the system photo grid and albums, not the document browser.
            // Single image selection; the returned URI is read immediately by the existing
            // decoder and saved to app-private storage by the existing depth pipeline.
            if (!PhotoPicker.open(this, PhotoPicker.IMAGE, 100))
                status.text = this@MainActivity.getString(R.string.studio_text_018)
        }
        // The main action is a filled pill between the preview and the list.
        FlowUi.bare(pick).apply {
            background = this@MainActivity.getDrawable(R.drawable.flow_button_accent)
            setTextColor(onAccent); typeface = FlowUi.medium; gravity = Gravity.CENTER
            setCompoundDrawablesRelative(null, null, null, null)
            (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(10); bottomMargin = dp(10) }
        }
        intelligentTargets["editor"]=0 to button(this@MainActivity.getString(R.string.studio_text_019),R.drawable.flow_ic_pencil) { openStudioEditor(this) } // [BARU]
        // [BARU] Portrait controls are available from Studio as well as Customize.
        button(if(StudioLocale.ms(this))"Studio Potret" else "Portrait Studio",R.drawable.flow_ic_portrait){
            if(!busy)PortraitStudio.configure(this,layers){updated->
                layers=updated;loadedRevision=prefs.getLong("revision",0L);syncClockSliders();tabPreview?.invalidate()
            }
        }
        intelligentTargets["focus_modes"]=0 to button(local("Mod fokus","Focus modes"),R.drawable.flow_ic_focus){
            if(!busy)startActivity(Intent(this,FocusModesActivity::class.java))
        }.also{row->settingSync.add{FlowUi.row(row,local("Mod fokus","Focus modes"),FocusModes.active(this)?.name?:local("Biasa","Normal"))}}
        // [BARU] Saved wallpaper profiles and portable backup.
        intelligentTargets["profiles"]=0 to button(local("Profil wallpaper & backup","Wallpaper profiles & backup")+"  ›",R.drawable.flow_ic_profiles){
            if(!busy)WallpaperProfiles.configure(this){refreshProfileArtwork()}
        }
        intelligentTargets["wallpaper_filters"]=0 to button(local("Studio penapis wallpaper","Wallpaper Filter Studio")+"  ›",R.drawable.flow_ic_filter){
            if(!busy)WallpaperFilterStudio.show(this,layers){preview.invalidate();tabPreview?.invalidate();refreshGallery()}
        } // [BARU]
        intelligentTargets[PhotoQuality.KEY]=0 to button(local("Kualiti wallpaper","Wallpaper quality"),R.drawable.flow_ic_picture){
            if(!busy)choosePhotoQuality()
        }.also{qualityRow=it;showPhotoQuality()}
        intelligentTargets["wallpaper_frame"]=0 to button(WallpaperFrame.title(this),R.drawable.flow_ic_crop){
            if(!busy)adjustWallpaper()
        }.also{row->settingSync.add{FlowUi.row(row,WallpaperFrame.title(this),WallpaperFrame.status(this))}}
        intelligentTargets["cinematic_video"]=0 to button("Cinematic Video Studio  ›",R.drawable.flow_ic_movie){
            if(!busy)CinematicStudio.show(this,layers)
        } // [BARU]
        preview.setOnLongClickListener { openStudioEditor(this); true }
        retry = button(this@MainActivity.getString(R.string.studio_text_020),R.drawable.flow_ic_refresh) { selected?.let { segment(it) } }
        retry.isEnabled = false

        fun toggle(title: String, key: String, default: Boolean, activeKey:()->String={key}):Switch { // [BARU]
            val control=Switch(this).apply {
                minHeight = dp(58);minimumHeight=dp(58)
                text = title
                setPadding(dp(16),dp(8),dp(14),dp(8))
                isChecked = prefs.getBoolean(activeKey(), default) // [BARU] Match the initial mode.
                setOnCheckedChangeListener { _, checked ->
                    val prefKey=activeKey()
                    if(!syncingSettings&&checked!=prefs.getBoolean(prefKey,default)){
                        // [BARU] Resolve mutually exclusive ink modes atomically.
                        val change=prefs.edit().putBoolean(prefKey,checked)
                        if(prefKey=="master_gradient"){
                            change.putString("master_material",if(checked)"gradient" else "solid")
                            if(checked)change.putBoolean("master_dual_tone",false)
                        }
                        if(prefKey=="master_dual_tone"&&checked)
                            change.putBoolean("master_gradient",false).putString("master_material","solid")
                        change.apply()
                        preview.invalidate();refreshGallery();tabPreview?.invalidate();refreshRhythmStatus()
                        if(key=="widgets_transparent")updateWidgetTiles?.invoke()
                    }
                }
            }
            section.addView(control,LinearLayout.LayoutParams(-1,-2))
            settingSync.add{control.isChecked=prefs.getBoolean(activeKey(),default)}
            intelligentTargets[key]=roots.indexOf(root) to control // [BARU]
            return control
        }
        // [BARU] Display the saved selection directly on each navigation row.
        fun choice(title:String,key:String,default:String,keys:List<String>,labels:List<String>,after:()->Unit={}){
            val item=button(title){
                android.app.AlertDialog.Builder(this).setTitle(title)
                    .setSingleChoiceItems(labels.toTypedArray(),keys.indexOf(prefs.getString(key,default))){dialog,index->
                        // [BARU] Keep the material selector and optical switch reversible.
                        if(key=="master_material")OpticalGlassControl.select(prefs,keys[index]) else prefs.edit().putString(key,keys[index]).apply()
                        after();syncSettings();preview.invalidate();tabPreview?.invalidate();refreshGallery();dialog.dismiss() // [BARU] Refresh the selected layout label immediately.
                    }.setNegativeButton(android.R.string.cancel,null).show()
            }
            val sync:()->Unit={val index=keys.indexOf(prefs.getString(key,default)).coerceAtLeast(0);FlowUi.row(item,title,labels[index])}
            settingSync.add(sync);sync()
            intelligentTargets[key]=roots.indexOf(root) to item // [BARU] Original choice row for hub navigation.
        }
        // [BARU] Integer choices retain existing stored types and values.
        fun intChoice(title:String,key:String,default:Int,values:List<Int>,labels:List<String>){
            val item=button(title){
                android.app.AlertDialog.Builder(this).setTitle(title)
                    .setSingleChoiceItems(labels.toTypedArray(),values.indexOf(prefs.getInt(key,default))){dialog,index->
                        prefs.edit().putInt(key,values[index]).apply()
                        syncSettings();preview.invalidate();tabPreview?.invalidate();refreshGallery();dialog.dismiss()
                    }.setNegativeButton(android.R.string.cancel,null).show()
            }
            val sync:()->Unit={FlowUi.row(item,title,labels[values.indexOf(prefs.getInt(key,default)).coerceAtLeast(0)])}
            settingSync.add(sync);sync()
            intelligentTargets[key]=roots.indexOf(root) to item
        }
        // [BARU] Depth and date have one dashboard owner (Edit).
        button(local("Tetapan depth & jam","Depth & clock settings")+"  ›",R.drawable.flow_ic_layers){selectDashboardTab?.invoke(2)}

        fun slider(title: String, key: String, min: Int, max: Int, default: Int) {
            val head=FlowUi.start(LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(14),dp(16),0)})
            val name=TextView(this).apply{text=title;textSize=15f;setTextColor(ink)}
            val caption=TextView(this).apply{textSize=14f;setTextColor(accent);typeface=FlowUi.medium;setPadding(dp(12),0,0,0)}
            head.addView(name,LinearLayout.LayoutParams(0,-2,1f));head.addView(caption)
            section.addView(head)
            fun display(value:Int)=value.toString()+if(key=="master_weight")"" else "%"
            val bar = SeekBar(this).apply {
                contentDescription=title
                this.max = max - min
                progress = prefs.getInt(key, default).coerceIn(min, max) - min
            }
            caption.text = display(bar.progress+min)
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress + min
                    caption.text = display(value)
                    if (fromUser) {
                        // [BARU] Commit manual height and its mode together.
                        val edit=prefs.edit().putInt(key,value)
                        ClockFitPolicy.disableForManual(prefs,edit,key) // [BARU] All direct geometry edits override active Auto Fit.
                        edit.apply()
                        tabPreview?.invalidate()
                        preview.invalidate()
                        refreshGallery()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            section.addView(bar, LinearLayout.LayoutParams(-1, dp(52)).apply{marginStart=dp(16);marginEnd=dp(16);bottomMargin=dp(6)})
            sliderSync[key] = {
                val value = prefs.getInt(key, default).coerceIn(min, max)
                bar.progress = value - min
                val analog=MultiStyleDepthClockView.style(prefs).collection==MultiStyleDepthClockView.Collection.ANALOG
                val applicable=key!="clock_curve"||!analog
                bar.isEnabled=applicable
                caption.text = if(applicable)display(value) else if(StudioLocale.ms(this))"Jam analog" else "Analog clock"
            }
            sliderSync[key]?.invoke()
        }

        // [BARU] 38 real renderer presets, paged two-column gallery, theme and favorites.
        place(SettingsCategory.APPEARANCE)
        sectionStart(1,"02  /  MASTER COLLECTION", this@MainActivity.getString(R.string.studio_text_111), this@MainActivity.getString(R.string.studio_text_024))
        val filters=RadioGroup(this).apply { orientation=RadioGroup.HORIZONTAL }
        var selectedFilter="all"
        // [BARU] Scrollable category strip for the nine replacement collections.
        val categoryScroll=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false}
        // [BARU] A dedicated filter lists only faces supporting all three depth modes.
        for((key,title) in listOf("all" to this@MainActivity.getString(R.string.studio_text_115),
            "adaptive" to (if(StudioLocale.ms(this))"Adaptif" else "Adaptive"),
            "artistic" to (if(StudioLocale.ms(this))"Artistik" else "Artistic"),
            "sculpture" to (if(StudioLocale.ms(this))"Arca Tinggi" else "Tall Sculpture"))+ // [BARU] Original monoline clock filter.
            MultiStyleDepthClockView.ClockStyle.gallery().map{it.collection}.distinct().map{it.name to StudioLocale.t(this,it.title)}) {
            val option=RadioButton(this).apply { id=View.generateViewId();text=title;tag=key;FlowUi.chip(this) }
            filters.addView(option,RadioGroup.LayoutParams(-2,-2).apply{rightMargin=dp(8)})
            if(key=="all")filters.check(option.id)
        }
        categoryScroll.addView(filters);section.addView(FlowUi.bare(categoryScroll),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
        val themes=RadioGroup(this).apply{orientation=RadioGroup.HORIZONTAL}
        for((key,title) in listOf("auto" to this@MainActivity.getString(R.string.studio_text_118),"dark" to this@MainActivity.getString(R.string.studio_text_116),"light" to this@MainActivity.getString(R.string.studio_text_117))){
            val option=RadioButton(this).apply{id=View.generateViewId();text=title;tag=key;FlowUi.chip(this)}
            themes.addView(option,RadioGroup.LayoutParams(0,-2,1f).apply{marginEnd=if(key=="light")0 else dp(8)})
            if(prefs.getString("clock_theme","auto")==key)themes.check(option.id)
        }
        section.addView(FlowUi.bare(themes))
        val favoriteOnly=CheckBox(this).apply{text=this@MainActivity.getString(R.string.studio_text_025);setTextColor(ink);minHeight=dp(48)}
        section.addView(FlowUi.bare(favoriteOnly))
        val collectionHint=label("",13f).also{FlowUi.bare(it);it.setTextColor(muted);it.setPadding(dp(6),0,dp(6),0)}
        val gallery=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        section.addView(FlowUi.bare(gallery))
        val navigation=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        val prev=Button(this).apply{text="‹";isAllCaps=false}
        val next=Button(this).apply{text="›";isAllCaps=false}
        navigation.addView(prev,LinearLayout.LayoutParams(0,-2,1f));navigation.addView(next,LinearLayout.LayoutParams(0,-2,1f));section.addView(FlowUi.bare(navigation),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6);bottomMargin=dp(6)})
        var page=0
        fun showGallery() {
            galleryViews.clear();galleryRefresh.clear();gallery.removeAllViews()
            val favorites=ClockPresets.favorites(prefs)
            val all=MultiStyleDepthClockView.ClockStyle.gallery().filter{
                (selectedFilter=="all"||it.collection.name==selectedFilter||(selectedFilter=="adaptive"&&it.adjustable)||
                    (selectedFilter=="artistic"&&it.artisticEdition)||(selectedFilter=="sculpture"&&it.sculptureEdition))&& // [BARU] Artistic is a filter, not another global theme.
                    (!favoriteOnly.isChecked||it.name in favorites) // [BARU] Filter without changing selected mode.
            }
            val pages=((all.size+5)/6).coerceAtLeast(1)
            page=page.coerceIn(0,pages-1)
            collectionHint.text=if(StudioLocale.ms(this))"${all.size} rekaan · Halaman ${page+1}/$pages" else "${all.size} designs · Page ${page+1}/$pages"
            prev.isEnabled=page>0;next.isEnabled=page<pages-1
            for(pair in all.drop(page*6).take(6).chunked(2)){
                val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
                gallery.addView(row)
                for(style in pair){
                    val tile=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(8),dp(8),dp(10));isClickable=true;isFocusable=true}
                    val sample=MultiStyleDepthClockView(this).apply{sampleStyle=style;layerProvider={layers};animateClock=false;background=panel(18,Color.BLACK);clipToOutline=true}
                    galleryViews.add(sample)
                    // [BARU] Portrait-shaped thumbnails show the full composition more clearly.
                    tile.addView(sample,LinearLayout.LayoutParams(-1,dp(240)))
                    tile.addView(TextView(this).apply{text=StudioLocale.t(this@MainActivity,style.title);textSize=13f;typeface=FlowUi.medium;setTextColor(ink);setPadding(dp(4),dp(8),dp(4),0)})
                    val selection=TextView(this).apply{textSize=11f;setPadding(dp(4),dp(3),dp(4),dp(2))}
                    tile.addView(selection)
                    galleryRefresh.add{
                        val chosen=MultiStyleDepthClockView.style(prefs)==style
                        val fav=style.name in ClockPresets.favorites(prefs)
                        tile.background=panel(24,if(chosen)FlowUi.container(this) else surface)
                        selection.text=(if(fav)"★ " else "")+if(chosen)this@MainActivity.getString(R.string.studio_text_026) else StudioLocale.t(this,style.detail)
                        selection.setTextColor(if(chosen)accent else muted)
                    }
                    tile.setOnClickListener{
                        prefs.edit().putString("clock_style",style.name).apply()
                        sliderSync.values.forEach{it()}
                        preview.invalidate();refreshGallery()
                    }
                    tile.setOnLongClickListener{
                        ClockPresets.favorite(prefs,style.name);showGallery();true
                    }
                    row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
                }
                if(pair.size==1)row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
            }
            refreshGallery()
        }
        showGallery()
        filters.setOnCheckedChangeListener{g,id->selectedFilter=g.findViewById<RadioButton>(id)?.tag as? String?:"all";page=0;showGallery()}
        themes.setOnCheckedChangeListener{g,id->val key=g.findViewById<RadioButton>(id)?.tag as? String
            if(key!=null){prefs.edit().putString("clock_theme",key).putString("chrome_theme",if(key=="auto")"system" else key).apply();preview.invalidate();refreshGallery()}}
        favoriteOnly.setOnCheckedChangeListener{_,_->page=0;showGallery()}
        prev.setOnClickListener{page--;showGallery()};next.setOnClickListener{page++;showGallery()}
        label(this@MainActivity.getString(R.string.studio_text_027),12f)
        // [BARU] Clocks tab ends here. The five extra buttons were removed at user request.
        // Other settings entry points (including weather widget setup) remain intact.
        sectionStart(2,"03  /  CUSTOMISE", this@MainActivity.getString(R.string.studio_text_112), this@MainActivity.getString(R.string.studio_text_034))
        place(SettingsCategory.DEPTH)
        group(local("Depth & AI","Depth & AI"))
        toggle(local("Kesan depth","Depth effect"),"depth",true)
        // [BARU] One primary mode picker; detailed tuning stays available below.
        choice(local("Mod depth","Depth mode"),"depth_mode",MultiStyleDepthClockView.depthMode(prefs).name,
            MultiStyleDepthClockView.DepthMode.entries.map{it.name},
            // [BARU] Use canonical mode titles; keep stored enum names unchanged.
            MultiStyleDepthClockView.DepthMode.entries.map { mode ->
                val detail=when(mode){
                    MultiStyleDepthClockView.DepthMode.STANDARD->local("jam di belakang objek","clock behind subject")
                    MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE->local("angka ikut kontur subjek","digits follow subject contour")
                    MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL->local("jam tinggi ikut ruang","tall clock fits available space")
                    MultiStyleDepthClockView.DepthMode.AQUATIC->local("jam merentasi air","clock crosses water surface")
                }
                "${mode.title} · $detail"
            }){
            // [BARU] Switching modes must preserve manual sizing and advanced settings.
            prefs.edit().putBoolean("depth",true).apply()
            syncSettings();syncClockSliders();tabPreview?.invalidate()
        }
        // [BARU] Glass numerals work in every depth mode, over any clock face.
        choice(local("Jam kaca","Glass clock"),GlassNumerals.KEY,"auto",GlassNumerals.choices,
            listOf(local("Auto · kaca jernih dalam Aquatic sahaja","Auto · clear glass in Aquatic only"),local("Kaca jernih","Clear glass"),
                local("Kaca frost","Frosted glass"),local("Tutup · ikut gaya jam","Off · use the clock face"))){syncClockSliders()}
        // [BARU] Only the settings of the active depth mode stay on screen.
        val depthOn={prefs.getBoolean("depth",true)}
        val depthNow={MultiStyleDepthClockView.depthMode(prefs)}
        val inAquatic={depthOn()&&depthNow()==MultiStyleDepthClockView.DepthMode.AQUATIC}
        val behindSubject={depthOn()&&depthNow()!=MultiStyleDepthClockView.DepthMode.AQUATIC}
        fun showWhen(visible:()->Boolean,build:()->Unit){
            val from=section.childCount
            build()
            val rows=(from until section.childCount).map{section.getChildAt(it)}
            val update={val state=if(visible())View.VISIBLE else View.GONE;rows.forEach{if(it.visibility!=state)it.visibility=state}}
            settingSync.add(update);update()
        }
        showWhen(depthOn){
            val modeTitle=FlowUi.start(TextView(this).apply{textSize=15f;setTextColor(accent);typeface=FlowUi.medium;setPadding(dp(16),dp(14),dp(16),0)})
            section.addView(modeTitle)
            val modeDetail=label("",12f)
            val describe={
                val mode=depthNow()
                modeTitle.text=local("Tetapan ","Settings · ")+mode.title
                modeDetail.text=when(mode){
                    MultiStyleDepthClockView.DepthMode.STANDARD->local("Jam kekal bentuk asal dan duduk di belakang subjek.","The clock keeps its shape and sits behind the subject.")
                    MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE->local("Angka digital ikut kontur subjek. Jam analog kekal bulat. Laras saiz, tinggi atau kedudukan untuk beralih ke manual.","Digital digits follow the subject contour. Analog clocks stay round. Adjust size, height or position to switch to manual.")
                    MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL->local("Angka digital memanjang mengikut ruang. Jam analog kekal bulat. Laras saiz, tinggi atau kedudukan untuk beralih ke manual.","Digital digits extend into the available space. Analog clocks stay round. Adjust size, height or position to switch to manual.")
                    MultiStyleDepthClockView.DepthMode.AQUATIC->local("Jam berdiri di dalam air. Garisan air dikesan sendiri; gerakkan kedudukan air untuk tetapkan sendiri.","The clock stands in the water. The waterline is detected automatically; move the position slider to set it yourself.")
                }
            }
            settingSync.add(describe);describe()
            // [BARU] One switch follows the active depth mode.
            val fitSwitch=toggle("Auto Fit","clock_autofit",true){ClockFitPolicy.key(MultiStyleDepthClockView.depthMode(prefs))}
            settingSync.add {
                val mode=MultiStyleDepthClockView.depthMode(prefs)
                fitSwitch.text=ClockFitPolicy.label(mode,StudioLocale.ms(this@MainActivity))
            }
            // [BARU] The hub and search always reveal the one switch for the active mode.
            intelligentTargets["active_clock_fit"]=roots.indexOf(root) to fitSwitch
            for(mode in MultiStyleDepthClockView.DepthMode.entries)
                intelligentTargets[ClockFitPolicy.key(mode)]=roots.indexOf(root) to fitSwitch
        }
        showWhen(inAquatic){
            toggle(local("Kesan permukaan air automatik","Automatic waterline"),AquaticPolicy.AUTO_LINE,true)
            slider(local("Kedudukan permukaan air","Waterline position"),AquaticPolicy.LINE,15,80,40)
            slider(local("Ketebalan permukaan air","Water surface thickness"),AquaticPolicy.BAND,1,12,AquaticPolicy.BAND_DEFAULT)
            slider(local("Ketelusan jam bawah air","Underwater transparency"),AquaticPolicy.TRANSPARENCY,0,80,35)
            toggle(local("Pembiasan kaca","Glass refraction"),AquaticPolicy.REFRACTION,true)
            toggle(local("Animasi riak air","Animated water ripples"),AquaticPolicy.RIPPLE,true)
            slider(local("Kelajuan ombak","Wave speed"),AquaticPolicy.SPEED,25,300,100) // [BARU]
            slider(local("Tinggi ombak","Wave height"),AquaticPolicy.WAVES,0,300,100)
            slider(local("Pantulan jam pada air","Clock reflection on the water"),AquaticPolicy.SHEEN,0,100,0)
            toggle(local("Notifikasi jadi titik semasa Aquatic","Notification dots while Aquatic is on"),AquaticPolicy.AUTO_DOTS,false)
            button(local("Reset tetapan Aquatic","Reset Aquatic settings")){
                android.app.AlertDialog.Builder(this).setTitle(local("Reset tetapan Aquatic?","Reset Aquatic settings?"))
                    .setMessage(local("Hanya tetapan air kembali kepada asal. Jam dan wallpaper kekal.","Only the water settings return to their defaults. The clock and wallpaper stay."))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Reset"){_,_->
                        val edit=prefs.edit();(AquaticPolicy.booleanKeys+AquaticPolicy.intKeys).forEach{edit.remove(it)};edit.apply();recreate()}.show()
            }
            toggle(local("Orang atau haiwan di hadapan jam","People or animals in front of the clock"),AquaticPolicy.SUBJECT,false)
            label(local("Hidupkan hanya jika ada orang atau haiwan dalam gambar. Jika angka terpotong, matikan.","Turn on only when a person or animal is in the picture. If the digits look cut, turn it off."),12f)
        }
        showWhen(behindSubject){
            // [BARU] On by default, with a manual override for intentional occlusion.
            toggle(if(StudioLocale.ms(this))"Perlindungan depth pintar" else "Smart depth protection","smart_depth_protection",true)
            label(if(StudioLocale.ms(this))"Bersihkan mask AI dan laras jam sebelum depth. Subjek yang dikesan kekal di hadapan jam." else "Clean AI masks and fit the clock before depth. The detected foreground stays in front of the clock.",12f)
            button(local("Laras ikut gambar","Fit current wallpaper")) { fitSavedWallpaper() }
            // [BARU] Inspect and correct the exact foreground used by the clock.
            button(if(StudioLocale.ms(this))"Studio Mask Depth" else "Depth Mask Studio"){
                if(!busy)DepthMaskStudio.configure(this,layers){updated->
                    layers=updated;loadedRevision=prefs.getLong("revision",0L);syncClockSliders();tabPreview?.invalidate()
                }
            }
            slider(local("Kekuatan depth","Depth strength"),"master_depth",0,100,100)
        }
        showWhen({depthOn()&&depthNow()==MultiStyleDepthClockView.DepthMode.STANDARD}){
            // [BARU] Replace the binary fallback switch with one policy selector. Old value is the migration default.
            choice(local("Polisi depth pintar","Smart depth policy"),"hyper_depth_policy",
                if(prefs.getBoolean("depth_readable_fallback",true))"hybrid" else "strict",
                listOf("hybrid","auto","strict"),listOf("Smart Hybrid Depth","Auto Depth","Strict Depth"))
            label(local("Hybrid: cari kedudukan dan lebar dahulu. Auto: utamakan susunan yang mudah dibaca. Strict: kekalkan lapisan subjek. Semua polisi mengekalkan mask depth.","Hybrid: try position and width first. Auto: prioritize readable placement. Strict: keep subject occlusion. Every policy preserves the foreground mask."),12f)
        }
        showWhen(depthOn){
            toggle(local("Susunan pintar","Smart layout"),"smart_layout",true) // [BARU]
            intChoice(local("Gerakan lapisan","Layer motion"),"v16_depth_motion",100,listOf(0,25,50,75,100),listOf("0%","25%","50%","75%","100%"))
        }
        place(SettingsCategory.APPEARANCE)
        group(local("Bentuk & kedudukan jam","Clock shape & position"))
        // [BARU] Explain that position spans the safe clock area, not the full physical screen.
        label(if(StudioLocale.ms(this))"Saiz, tinggi dan kedudukan berubah secara langsung. Kedudukan dihadkan dalam ruang jam supaya tidak menutup widget atau notifikasi. Lengkung untuk jam digital; dial analog kekal bulat." else "Size, height and position update live within the safe clock area, avoiding widgets and notifications. Curve applies to digital clocks; analog dials stay round.",12f)
        slider(this@MainActivity.getString(R.string.studio_text_038), "clock_stretch", 60, 600, 125)
        // [BARU] Independent width, font weight and glass opacity.
        slider(if(StudioLocale.ms(this))"Lebar jam" else "Clock width","master_width",50,150,100)
        showWhen({GlassNumerals.active(prefs)==null}){
            slider(if(StudioLocale.ms(this))"Ketebalan font (0 = asal)" else "Font weight (0 = preset)","master_weight",0,900,0)
        }
        // [BARU] Glass controls are grouped separately below geometry.
        showWhen({GlassNumerals.active(prefs)==null}){
            slider(if(StudioLocale.ms(this))"Lengkung jam" else "Clock curve", "clock_curve", -20, 20, 0)
        }
        slider(this@MainActivity.getString(R.string.studio_text_040), "size", 50, 150, 100)
        slider(this@MainActivity.getString(R.string.studio_text_041), "position", 12, 80, 27)
        // [BARU] Horizontal clock position, stored in the same SharedPreferences.
        slider(this@MainActivity.getString(R.string.studio_text_042), "position_x", 10, 90, 50)
        // [BARU] Reset only geometry; preserve wallpaper, style, colors and permissions.
        button(if(StudioLocale.ms(this))"Set semula kedudukan & saiz" else "Reset position & size"){
            // [BARU] Reset restores neutral geometry without changing the active mode's Auto Fit choice.
            prefs.edit().putInt("clock_stretch",125).putInt("master_width",100).putInt("clock_curve",0).putInt("size",100).putInt("position",27).putInt("position_x",50).apply()
            syncClockSliders();tabPreview?.invalidate()
        }
        group(local("Masa & warna","Time & color"))
        toggle(local("Ikut masa sistem","Follow system clock"),"v16_system_clock",false)
        toggle(local("Papar tarikh","Show date"),"date",true)
        toggle(local("Papar saat","Show seconds"),"master_seconds",false)
        toggle(local("Warna automatik","Automatic color"),"master_auto_color",true)
        toggle(local("Gradien warna jam","Clock color gradient"),"master_gradient",false)
        toggle(local("Dua warna jam dan minit","Dual-tone hours & minutes"),"master_dual_tone",false) // [BARU]
        label(local("Untuk angka digital yang disokong, dua warna menggunakan isian pejal. Matikan untuk kembali kepada material asal.","Supported digital numerals use solid dual colors. Switch off to restore the selected material."),12f)
        fun toneRow(title:String,key:String,default:Int){
            val colors=listOf(Color.WHITE,Color.BLACK,0xffdfc393.toInt(),0xffbce9ff.toInt(),0xffeb85ba.toInt(),0xffb9ec37.toInt())
            val labels=listOf(local("Putih","White"),local("Hitam","Black"),local("Emas","Gold"),local("Biru ais","Ice blue"),local("Merah jambu","Pink"),local("Limau","Lime"))
            val item=button(title){
                android.app.AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels.toTypedArray(),colors.indexOf(prefs.getInt(key,default))){d,i->
                    prefs.edit().putInt(key,colors[i]).apply();d.dismiss();preview.invalidate();tabPreview?.invalidate();refreshGallery()
                }.setNegativeButton(android.R.string.cancel,null).show()
            }
            settingSync.add{val c=prefs.getInt(key,default);FlowUi.row(item,title,labels.getOrNull(colors.indexOf(c))?:String.format("#%06X",c and 0xffffff))}
            intelligentTargets[key]=2 to item
        }
        toneRow(local("Warna akhir gradien","Gradient end color"),"master_accent",0xffdfc393.toInt()) // [BARU]
        toneRow(local("Warna jam","Hour color"),"master_hour_color",Color.WHITE)
        toneRow(local("Warna minit","Minute color"),"master_minute_color",0xffdfc393.toInt())
        toggle(local("Bayang jam","Clock shadow"),"master_shadow",true)
        FlowUi.start(label(this@MainActivity.getString(R.string.studio_text_043),15f))
        val formats = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        for ((value, title) in listOf("system" to this@MainActivity.getString(R.string.studio_text_005), "12" to "12H", "24" to "24H")) {
            val option = RadioButton(this).apply {
                id = View.generateViewId()
                text = title
                tag = value
                FlowUi.chip(this)
            }
            formats.addView(option,RadioGroup.LayoutParams(0,-2,1f).apply{marginEnd=if(value=="24")0 else dp(8)})
            if (prefs.getString("format", "system") == value) formats.check(option.id)
        }
        formats.setOnCheckedChangeListener { group, id ->
            val value = group.findViewById<RadioButton>(id)?.tag as? String
            if (value != null) prefs.edit().putString("format", value).apply()
            preview.invalidate()
                    refreshGallery()
        }
        section.addView(formats,LinearLayout.LayoutParams(-1,-2).apply{marginStart=dp(16);marginEnd=dp(16);bottomMargin=dp(14)})
        FlowUi.start(label(this@MainActivity.getString(R.string.studio_text_044),15f))
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((name, color) in listOf(this@MainActivity.getString(R.string.studio_text_045) to Color.WHITE, this@MainActivity.getString(R.string.studio_text_046) to Color.BLACK,
            this@MainActivity.getString(R.string.studio_text_047) to 0xffffd17e.toInt(), this@MainActivity.getString(R.string.studio_text_048) to 0xffbce9ff.toInt())) {
            colors.addView(Button(this).apply {
                text = name
                textSize = 12f
                setPadding(0,0,0,0)
                setOnClickListener {
                    prefs.edit().putInt("color", color).putBoolean("master_auto_color",false).putString("clock_theme","auto").apply()
                    preview.invalidate()
                    refreshGallery()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        section.addView(colors,LinearLayout.LayoutParams(-1,-2).apply{marginStart=dp(14);marginEnd=dp(14);bottomMargin=dp(10)})
        intelligentTargets["magazine_pro"]=2 to button(local("Teks editorial  ›","Editorial text  ›")){MasterClockExtras.textDialog(this){syncSettings();syncClockSliders();preview.invalidate();tabPreview?.invalidate();refreshGallery()}} // [BARU]
        // [BARU] One material menu for the shared clock renderer.
        group(local("Gaya angka","Numeral style"))
        choice(local("Material jam","Clock material"),"master_material","preset",
            ClockMaterials.all,ClockMaterials.all.map{ClockMaterials.label(it,StudioLocale.ms(this))})
        slider(local("Kelegapan jam","Clock opacity"),"clock_opacity",20,100,100) // [BARU]
        intelligentTargets[DigitLooks.KEY]=2 to button(local("Ubah setiap angka","Edit single digits")){startActivity(Intent(this,DigitEditorActivity::class.java))} // [BARU]
        intelligentTargets["fusion_templates"]=2 to button(local("Koleksi material jam","Studio clock materials")+"  ›"){HyperFusion.show(this,layers){syncSettings();syncClockSliders();preview.invalidate();tabPreview?.invalidate();refreshGallery()}} // [BARU] Real preset bundles, existing renderer. 
        place(SettingsCategory.APPEARANCE,true)
        group(local("Animasi jam","Clock animation"),collapsed=true)
        toggle(local("Animasi jam","Clock animations"),"master_animate",true)
        toggle(local("Gerakan jam 3D","Clock parallax"),"master_parallax",false) // [BARU]
        slider(local("Kekuatan gerakan 3D","3D movement strength"),"master_parallax_strength",0,100,55)
        toggle(local("Kurangkan gerakan","Reduce motion"),"studio_reduce_motion",false) // [BARU]
        toggle(local("Animasi jam ketika bangun","Clock wake animation"),"clock_wake_animation",true)
        toggle(local("Zoom wallpaper ketika bangun","Wallpaper wake zoom"),"wallpaper_wake_zoom",false) // [BARU]
        choice(local("Jenis animasi","Animation type"),"master_motion","none",ClockConfig.motions,ClockConfig.motions.map{it.replaceFirstChar{ch->ch.uppercase()}})
        slider(local("Kelajuan animasi","Animation speed"),"master_speed",50,200,100)
        toggle(local("Mod jimat kuasa jam","Clock low-power mode"),"master_low_power",false)

        // [BARU] Overlay is the primary mode. Enabling the service is a user action.
        place(SettingsCategory.LOCKSCREEN)
        sectionStart(4,"04  /  LOCK ENGINE", "Lockscreen", this@MainActivity.getString(R.string.studio_text_049))
        group(local("Enjin lockscreen","Lockscreen engine"))
        label(this@MainActivity.getString(R.string.studio_text_050), 13f)
        accessibilityStatus = label("")
        overlayToggle = Switch(this).apply {
            text = this@MainActivity.getString(R.string.studio_text_051)
            minHeight=dp(58);minimumHeight=dp(58);setPadding(dp(16),dp(8),dp(14),dp(8))
            isChecked = prefs.getBoolean("overlay_enabled", false)
            setOnCheckedChangeListener { _, checked ->
                if(!syncingSettings&&checked!=prefs.getBoolean("overlay_enabled",false))prefs.edit().putBoolean("overlay_enabled", checked).apply()
                refreshAccessibilityStatus()
            }
        }
        section.addView(overlayToggle)
        settingSync.add{overlayToggle.isChecked=prefs.getBoolean("overlay_enabled",false)}
        // [BARU] Native engine by default, with original overlay mode available.
        toggle(local("Skrin kunci","Lock screen"), "native_engine", true)
        // [BARU] Opt-in media data and permission shortcuts; no automatic grants.
        place(SettingsCategory.LOCKSCREEN)
        sectionStart(2,"04  /  APPEARANCE", this@MainActivity.getString(R.string.studio_text_113), this@MainActivity.getString(R.string.studio_text_052))
        group(local("Kesan lockscreen","Lock screen effects"))
        toggle(local("Notifikasi tak tutup muka","Keep faces clear of notifications"),LockEffects.FOLD,false)
        label(local("Bila kad menutup muka dalam gambar, semua dilipat jadi satu dan senarainya dibuka di bawah muka. Widget Auto pun turun dekat cap jari.","When cards would cover a face in the picture, they fold into one and the list opens below the faces. Auto widgets move near the fingerprint too."),12f)
        toggle(local("Semua warna ikut wallpaper","All colors from the wallpaper"),LockEffects.PALETTE,false)
        label(local("Jam, kad, widget dan butang guna satu set warna dari gambar. Warna pilihan kau kembali bila dimatikan.","Clock, cards, widgets and buttons share one set of colors from the picture. Your own colors return when this is off."),12f)
        toggle(local("Cahaya naik masa mengecas","Rising light while charging"),LockEffects.CHARGE,false)
        toggle(local("Animasi bangun tersusun","Staggered wake animation"),LockEffects.WAKE,false)
        toggle(local("Wallpaper hidup bila unlock","Wallpaper comes alive on unlock"),LockEffects.ALIVE,false)
        val aliveTitle=local("Gambar selepas unlock","Picture after unlocking")
        val alive=button(aliveTitle){if(!busy)AliveUnlock.show(this){syncSettings()}}
        val aliveSync:()->Unit={FlowUi.row(alive,aliveTitle,AliveUnlock.status(this))}
        settingSync.add(aliveSync);aliveSync()
        label(local("Lockscreen bertukar perlahan jadi gambar kedua, contohnya kereta yang sama dengan lampu menyala. Pilih semula gambar ini bila tukar wallpaper.","The lock screen slowly turns into a second picture, such as the same car with its lights on. Choose it again after changing the wallpaper."),12f)
        toggle(local("Cuaca hidup","Live weather"),LockEffects.WEATHER,false)
        label(local("Hujan, ribut, kabus atau salji di belakang orang bila cuaca sebenar begitu. Guna lebih bateri. Perlu data cuaca widget.","Rain, storm, fog or snow behind people when the real weather is like that. Uses more battery. Needs the weather widget data."),12f)
        button(local("Cuba cuaca","Try the weather")+"  ›"){WeatherDemo.choose(this){preview.invalidate();tabPreview?.invalidate()}}
        button(local("Benarkan data cuaca","Allow weather data")+"  ›"){WidgetAccess.start(this)}
        place(SettingsCategory.APPEARANCE)
        group(local("Tema lockscreen","Lockscreen theme"))
        // [BARU] Use the same layout for the editor and lock screen.
        // [BARU] Three theme choices and optional animations/widgets.
        label(this@MainActivity.getString(R.string.studio_text_056), 15f)
        val themeOptions=RadioGroup(this).apply { orientation=RadioGroup.HORIZONTAL }
        for((key,title) in listOf("system" to this@MainActivity.getString(R.string.studio_text_005),"dark" to this@MainActivity.getString(R.string.studio_text_116),"light" to this@MainActivity.getString(R.string.studio_text_117))) {
            val option=RadioButton(this).apply {
                id=View.generateViewId(); text=title; tag=key; FlowUi.chip(this)
            }
            themeOptions.addView(option,RadioGroup.LayoutParams(0,-2,1f).apply{marginEnd=if(key=="light")0 else dp(8)})
            if(prefs.getString("chrome_theme","system")==key) themeOptions.check(option.id)
        }
        themeOptions.setOnCheckedChangeListener { group,id ->
            val key=group.findViewById<RadioButton>(id)?.tag as? String
            if(key!=null) prefs.edit().putString("chrome_theme",key).apply()
        }
        section.addView(themeOptions,LinearLayout.LayoutParams(-1,-2).apply{marginStart=dp(16);marginEnd=dp(16);bottomMargin=dp(14)})
        group(local("Warna aplikasi","App color"))
        choice(local("Warna aksen","Accent color"),FlowAccent.KEY,"auto",FlowAccent.choices,
            listOf(local("Auto ikut wallpaper","Auto from wallpaper"),local("Lavender","Lavender"),local("Merah jambu","Pink"),local("Pic","Peach"),
                local("Emas","Gold"),local("Hijau","Mint"),local("Biru","Blue"))){recolor()}
        label(local("Hanya untuk skrin tetapan ini; jam dan lockscreen tidak berubah. Auto bertukar sekali dengan wallpaper.","For these settings screens only; the clock and lock screen stay the same. Auto changes along with the wallpaper."),12f)
        place(SettingsCategory.LOCKSCREEN)
        group(local("Bunyi","Sounds"))
        // [BARU] Sound Studio owns all sound toggles and test actions.
        button(this@MainActivity.getString(R.string.studio_text_058)+"  ›",R.drawable.flow_ic_sound){StudioSound.configure(this)}
        label(local("Urus semua bunyi kunci, pengecasan dan notifikasi di sini.","Manage all lock, charging and notification sounds here."),12f)
        group(local("Animasi pengecasan","Charging animation"))
        // [BARU] Media still requires the existing opt-in and system permission.
        toggle(this@MainActivity.getString(R.string.studio_text_059), "charge_animation", true)
        group(local("Shortcut lockscreen","Lockscreen shortcuts"))
        // [BARU] Same real choices for both sides, including a selected installed app or None.
        for(left in listOf(true,false)){
            val title=if(left)local("Shortcut kiri","Left shortcut") else local("Shortcut kanan","Right shortcut")
            val item=button(title){LockShortcutPicker.show(this,left){syncSettings();preview.invalidate();tabPreview?.invalidate()}}
            val sync:()->Unit={FlowUi.row(item,title,LockShortcutPicker.label(this,LockShortcutPolicy.read(this,left)))}
            settingSync.add(sync);sync()
            intelligentTargets[LockShortcutPolicy.key(left)]=roots.indexOf(root) to item
        }
        intelligentTargets["gestures"]=roots.indexOf(root) to button(local("Gesture dan mod poket","Gestures and pocket mode")){startActivity(Intent(this,LockGesturesActivity::class.java))} // [BARU]
        toggle(local("Tekan lama untuk shortcut","Long press shortcuts"),"shortcut_long_press",false)
        toggle(local("Getaran shortcut","Shortcut haptics"),"shortcut_haptic",true)
        label(local("Shortcut aplikasi memerlukan pengesahan Android; lampu suluh kekal tersedia tanpa unlock.","App shortcuts require Android authentication; flashlight remains available without unlock."),12f)
        place(SettingsCategory.WIDGETS)
        sectionStart(5,"ONE UI WIDGETS",local("Widget skrin kunci","Lock screen widgets"),StudioLocale.t(this,"Widget gallery and appearance"))
        // [BARU] Global surface-free layout, with the classic widget style retained.
        group(local("Pilih widget","Choose widgets"),local("Maksimum 4 widget serentak. Matikan satu jika slot penuh. Now Bar berasingan.","Maximum 4 simultaneous widgets. Disable one when slots are full. Now Bar is separate."),tiles=true) // [BARU] One media toggle on its own tile.
        val capacity=label(SmartWidgets.capacityLabel(this),14f)
        val widgetRefresh=mutableListOf<()->Unit>()
        widgetRefresh.add{capacity.text=SmartWidgets.capacityLabel(this)}
        fun looksChanged(){tabPreview?.exampleId=null;tabPreview?.invalidate();preview.invalidate();updateWidgetTiles?.invoke()}
        choice(local("Rupa semua widget","Look of all widgets"),WidgetLook.KEY,WidgetLook.CLASSIC.id,WidgetLook.entries.map{it.id},
            listOf(local("Biasa","Classic"),local("Kaca lukisan","Drawn glass"),local("Warna penuh","Full colour"),local("Garis bersih","Clean lines"))){looksChanged()}
        label(local("Kaca lukisan: kad kaca gelap dengan lukisan kecil. Warna penuh: setiap widget ada warna sendiri. Garis bersih: tiada kad. Ketiga-tiganya guna saiz petak sendiri, jadi pilihan bentuk hanya untuk Biasa.","Drawn glass: dark glass cards with small drawings. Full colour: every widget has its own colour. Clean lines: no cards. These three use their own tile sizes, so the shape choice only applies to Classic."),12f)
        fun placesChanged(){tabPreview?.exampleId=null;tabPreview?.invalidate();preview.invalidate();updateWidgetTiles?.invoke()}
        val placeTitle=local("Kedudukan semua widget","Position of all widgets")
        val allPlaces=button(placeTitle){WidgetPlacement.choose(this,null,placeTitle){placesChanged()}}
        widgetRefresh.add{FlowUi.row(allPlaces,placeTitle,WidgetPlacement.summary(this))}
        label(local("Atas: terus di bawah jam. Bawah: dekat cap jari. Setiap widget juga boleh dipilih sendiri di bawah.","Top: right below the clock. Bottom: near the fingerprint. Each widget below also has its own choice."),12f)
        for(pair in SmartWidgets.catalog(this).chunked(2)){
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            section.addView(FlowUi.bare(row))
            for(kind in pair){
                val tile=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;background=panel(24);setPadding(dp(8),dp(10),dp(8),dp(6))}
                val image=StudioWidgetExample(this,kind.id){layers?.background}
                tile.addView(image,LinearLayout.LayoutParams(-1,dp(if(kind.id=="music"||kind.id=="focus")106 else 86)))
                tile.addView(TextView(this).apply{text=StudioLocale.t(this@MainActivity,kind.title);textSize=14f;typeface=FlowUi.medium;setTextColor(ink);setPadding(dp(6),dp(6),0,dp(3))})
                // [BARU] Source status is separate from whether a card is selected.
                val sourceStatus=TextView(this).apply{textSize=11f;setTextColor(muted);setPadding(dp(6),0,dp(6),dp(4))}
                tile.addView(sourceStatus)
                // [BARU] Per-widget photo and crop controls.
                tile.addView(Button(this).apply{text=local("Gambar / crop","Image / crop");textSize=12f
                    setOnClickListener{WidgetPhotoStudio.choose(this@MainActivity,kind.id){preview.invalidate();tabPreview?.invalidate();updateWidgetTiles?.invoke()}}
                })
                if(kind.id in listOf("prayer","hijri","qibla"))tile.addView(Button(this).apply{text=local("Zon / tetapan","Zone / settings");textSize=12f // [BARU]
                    setOnClickListener{startActivity(Intent(this@MainActivity,PrayerActivity::class.java))}
                })
                if(kind.id=="screen_time"&&!BankShield.hasUsageAccess(this))tile.addView(Button(this).apply{text=local("Benarkan akses","Allow access");textSize=12f // [BARU]
                    setOnClickListener{runCatching{startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))}}
                })
                if(kind.id==NamedBatteryPolicy.ID)tile.addView(Button(this).apply{text=local("Nama / gaya","Name / style");textSize=12f
                    setOnClickListener{NamedBattery.configure(this@MainActivity){if(!isDestroyed){preview.invalidate();tabPreview?.invalidate();updateWidgetTiles?.invoke()}}}
                })
                val placeButton=Button(this).apply{textSize=12f
                    setOnClickListener{WidgetPlacement.choose(this@MainActivity,kind.id,StudioLocale.t(this@MainActivity,kind.title)){placesChanged()}}
                }
                tile.addView(placeButton)
                widgetRefresh.add{placeButton.text=local("Kedudukan: ","Position: ")+WidgetPlacement.name(this,WidgetPlacement.of(this,kind.id))}
                // [BARU] A real on/off switch rather than an Add/Remove button.
                val apply=Switch(this).apply{textSize=12f;minHeight=dp(48);minimumHeight=dp(48);switchPadding=dp(6);setPadding(dp(6),0,dp(2),0)
                }
                var tileSync=false
                tile.addView(apply,LinearLayout.LayoutParams(-1,-2))
                widgetRefresh.add{
                    val chosen=kind.id in SmartWidgets.selected(this)
                    val slotFree=SmartWidgets.hasSpace(this,kind.id)
                    val missing=SmartWidgets.readiness(this,kind.id)
                    sourceStatus.text=if(!slotFree)local("Slot penuh • matikan satu","Slots full • disable one") else if(chosen&&StudioV16.maskWidget(this,kind.id))local("Aktif • kandungan disembunyikan","Enabled • content hidden") else missing?:if(StudioLocale.ms(this))"Sumber tersedia" else "Source available"
                    tileSync=true
                    apply.isChecked=chosen
                    apply.isEnabled=slotFree
                    apply.text=if(chosen)local("Aktif","Enabled") else local("Tidak aktif","Disabled")
                    apply.setTextColor(if(chosen)accent else ink)
                    apply.contentDescription=StudioLocale.t(this,kind.title)
                    tileSync=false
                    image.invalidate()
                }
                apply.setOnCheckedChangeListener{_,on->
                    if(!tileSync){
                        // [BARU] The photo capsule needs a picture first, so its switch opens the gallery.
                        if(on&&kind.id==SmartWidgets.FIXED_PHOTO&&!WidgetPhotoStudio.has(this,kind.id))WidgetPhotoStudio.pick(this,kind.id)
                        else SmartWidgets.setEnabled(this,kind.id,on)
                        tabPreview?.exampleId=null;tabPreview?.invalidate();preview.invalidate()
                        widgetRefresh.forEach{it()}
                    }
                }
                image.setOnClickListener{tabPreview?.exampleId=kind.id;tabPreview?.invalidate()}
                row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
            }
            if(pair.size==1)row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
        }
        updateWidgetTiles={widgetRefresh.forEach{it()}}
        updateWidgetTiles?.invoke()
        label(this@MainActivity.getString(R.string.studio_text_064),12f)
        group(local("Material & paparan","Material & appearance"),collapsed=true)
        val allWidgetsTransparent=toggle(local("Semua widget lutsinar","All widgets transparent"),"widgets_transparent",false)
        // [BARU] One visible button changes all widget materials, no per-widget picker.
        fun refreshWidgetMaterials(){
            allWidgetsTransparent.isChecked=prefs.getBoolean("widgets_transparent",false)
            tabPreview?.exampleId=null;tabPreview?.invalidate();preview.invalidate()
            updateWidgetTiles?.invoke()
        }
        // [BARU] Global widget color works in the live renderer and gallery.
        choice(local("Warna widget","Widget color"),"widget_color_mode","auto",
            listOf("auto","manual","classic"),
            listOf(local("Auto ikut wallpaper","Auto wallpaper"),local("Manual","Manual"),local("Warna asal setiap widget","Original per-widget colors"))){refreshWidgetMaterials()}
        choice(local("Pilih warna manual","Manual color"),"widget_manual_color","FFFFFF",
            listOf("FFFFFF","F7C970","78D9FF","83E9B0","C6A9FF","FFA7CF","FF896D","A8BBCD"),
            listOf(local("Putih","White"),local("Emas","Gold"),local("Biru ais","Ice blue"),local("Hijau","Green"),local("Ungu","Violet"),local("Merah jambu","Pink"),local("Jingga","Orange"),local("Perak","Silver"))){
            prefs.edit().putString("widget_color_mode","manual").apply();syncSettings();refreshWidgetMaterials()
        }
        val allMaterial=button(local("Material semua widget","All widget materials")){
            SmartWidgets.chooseAllMaterials(this){refreshWidgetMaterials()}
        }
        settingSync.add{FlowUi.row(allMaterial,local("Material semua widget","All widget materials"),SmartWidgets.allMaterialLabel(this))}
        label(local("Pilih latar lembut atau pekat untuk kad widget.","Choose a soft or deep background for widget cards."),12f)
        label(if(StudioLocale.ms(this))"Widget disusun automatik dalam grid kompak, sehingga empat slot." else "Widgets automatically fit a compact grid of up to four slots.",12f)
        label(if(StudioLocale.ms(this))"Cuaca: Open-Meteo. AQI model: CAMS ENSEMBLE / Open-Meteo. Langkah ialah bacaan sensor sebenar." else "Weather: Open-Meteo. Modeled AQI: CAMS ENSEMBLE / Open-Meteo. Steps use real sensor readings.",12f)
        group(local("Pengurusan widget","Manage widgets"),collapsed=true)
        button(local("Tetapan widget terperinci","Detailed widget settings")+"  ›"){SmartWidgets.configure(this,advancedOnly=true){refreshWidgetMaterials();refreshGallery()}} // [BARU] Do not repeat main widget controls in this dialog.
        toggle(local("Keutamaan widget pintar","Smart widget priority"),"smart_context_priority",false)
        place(SettingsCategory.WIDGETS,true)
        group(local("Kalendar & privasi widget","Calendar & widget privacy"),collapsed=true)
        toggle(local("Sembunyikan kandungan widget peribadi","Hide personal widget content"),"v16_private_widgets",false)
        toggle(local("Papar tajuk acara pada lockscreen","Show event titles on lockscreen"),"calendar_lock_titles",false)
        label(local("Jika diaktifkan, nama acara peribadi boleh dilihat sebelum telefon dibuka. Pilihan ini mengawal tajuk kalendar secara berasingan.","When enabled, event names may be visible before unlocking. This setting controls calendar titles independently."),12f) // [BARU]
        label(local("Utamakan widget yang sudah dipilih ketika bateri rendah, dicas, hujan dijangka atau acara hampir bermula.","Prioritize already selected widgets when battery is low, charging, rain is forecast or an event is approaching."),12f)
        // [BARU] Gallery explains actual source readiness; previews contain no fake measurements.
        label(if(StudioLocale.ms(this))"Pilih widget. Jika data belum tersedia, ruang widget tetap dipaparkan." else "Choose widgets. Selected slots stay visible while waiting for real data.",12f)
        // [BARU] Add all cards without opening their individual configuration screens.
        button(if(StudioLocale.ms(this))"Isi slot widget kosong" else "Fill empty widget slots"){
            SmartWidgets.addAll(this)
            tabPreview?.exampleId=null
            tabPreview?.invalidate()
            preview.invalidate()
            updateWidgetTiles?.invoke()
            WidgetAccess.start(this)
        }
        // [BARU] Edit the actual transparent widget message.
        button(if(StudioLocale.ms(this))"Teks widget lutsinar" else "Transparent widget text"){SmartWidgets.editGlassText(this){tabPreview?.invalidate();updateWidgetTiles?.invoke()}}
        group(local("Muzik & privasi media","Music & media privacy"),collapsed=true)
        toggle(local("Sembunyikan tajuk media","Hide media title"),"v16_private_media",false)
        label(local("Matikan untuk memaparkan tajuk, artis dan gambar album pada widget muzik dan Now Bar.","Turn off to show track title, artist and cover art in both Music Widget and Now Bar."),12f)
        toggle(local("Warna media ikut album","Album-based media tint"),"media_album_tint",true)
        label(local("Now Bar dan widget muzik ikut warna gambar album semasa lagu dimainkan.","The Now Bar and Music widget take the colours of the album cover while a song plays."),12f)
        toggle(local("Kad muzik petak","Square music card"),PlayerSpot.CARD,true)
        choice(local("Tempat kad petak","Square card position"),PlayerSpot.SIDE,"center",listOf("left","center","right"),
            listOf(local("Kiri","Left"),local("Tengah","Centre"),local("Kanan","Right")))
        label(local("Kad yang dibuka dengan mengetik lagu pada Now Bar. Tutup suis ini untuk pemain lebar yang lama. Kalau ruang tak cukup, pemain lebar juga digunakan.","The card that opens when you tap the song in the Now Bar. Switch it off for the earlier wide player, which is also used when there is not enough room."),12f)
        toggle(local("Rentak muzik","Music rhythm"),MusicRhythm.KEY,true)
        label(local("Ombak bercahaya mengalir dalam Now Bar dan widget muzik semasa lagu dimainkan. Hiasan sahaja, tidak mengikut bunyi sebenar. Berhenti semasa jeda, penjimat bateri atau \"Kurangkan gerakan\".","Glowing waves flow in the Now Bar and Music widget while a song plays. Decoration only; it does not follow the real sound. Stops on pause, in battery saver and with \"Reduce motion\"."),12f)
        rhythmStatus=label("",12f);refreshRhythmStatus()
        toggle(local("Album sebagai wallpaper penuh","Full-screen album artwork"),"media_full_art",false)
        label(local("Hanya semasa media aktif. Wallpaper asal dan mask dipulihkan apabila muzik berhenti.","Only during active media. Original wallpaper and mask return when music stops."),12f) // [BARU]
        place(SettingsCategory.WIDGETS)
        group(local("Now Bar","Now Bar"),local("Aktiviti langsung berasingan daripada slot widget.","Live activities are separate from widget slots."),collapsed=true)
        toggle(local("Now Bar · aktiviti langsung","Now Bar · live activities"),"now_bar",true)
        toggle(local("Now Bar sentiasa kelihatan","Always show Now Bar"),"now_bar_always",false) // [BARU]
        label(local("Aktifkan Muzik dalam Widget. Arahan navigasi hanya muncul jika aplikasi peta berkongsi notifikasi arah. Leret Now Bar untuk aktiviti lain.","Enable Music in Widgets. Navigation directions appear when the map app shares them in notifications. Swipe the Now Bar for other activities."),12f)
        toggle(local("Utamakan pengecasan","Prioritize charging"),"v16_charge_priority",false)
        intChoice(local("Simpan kawalan selepas jeda","Keep controls after pause"),"v16_pause_seconds",30,listOf(0,15,30,60),listOf("0 s","15 s","30 s","60 s"))
        group(local("Aktiviti Now Bar","Now Bar activities"),collapsed=true)
        for((id,malay,english) in NowBarActivities.list)toggle(local(malay,english),"now_activity_"+id,true) // [BARU]
        intelligentTargets[NowBarActivities.ORDER]=roots.indexOf(root) to button(local("Susunan aktiviti","Activity order")){NowBarActivities.choose(this,prefs){preview.invalidate();tabPreview?.invalidate()}}
        place(SettingsCategory.NOTIFICATIONS)
        sectionStart(3,"NOTIFICATION STUDIO",this@MainActivity.getString(R.string.studio_text_007),this@MainActivity.getString(R.string.studio_text_066))
        group(local("Mod & paparan","Mode & appearance"))
        toggle(this@MainActivity.getString(R.string.studio_text_068), "glass_notifications", true)
        choice(local("Gaya notifikasi","Notification style"),NotificationStyle.KEY,NotificationStyle.CLASSIC.id,NotificationStyle.entries.map{it.id},
            listOf(local("Kad biasa","Cards"),local("Kaca warna app","App colour glass"),local("Kapsul kecil","Small pills"),local("Garis masa","Timeline")))
        label(local("Kapsul kecil: mesej terbaru satu baris, aplikasi lain tunjuk ikon dan jumlah. Garis masa: semua dalam satu panel ikut masa. Ketik untuk baca, leret ke atas untuk lihat semua.","Small pills: the newest message in one line, other apps as an icon and a count. Timeline: everything in one panel by time. Tap to read, swipe up to see all."),12f)
        // [BARU] Keep classic cards available. Dot mode applies only to the custom lockscreen.
        toggle(if(StudioLocale.ms(this))"Ikon aplikasi sahaja" else "App icons only","notification_dot_mode",false)
        label(if(StudioLocale.ms(this))"Ikon kecil tanpa bingkai. Tekan untuk buka atau tutup kad; leret ikon untuk aplikasi lain. Privasi Android kekal." else "Small frameless icons. Tap to expand or collapse a card; swipe icons for more apps. Android privacy still applies.",12f)
        toggle(local("Kad lutsinar (gaya Kad biasa)","Transparent cards (Cards style)"),"notifications_transparent",false) // [BARU]
        toggle(local("Liquid glass","Liquid glass"),LiquidCardGlass.KEY,true)
        label(local("Notifikasi, widget, butang dan Now Bar jadi kaca jernih yang membengkokkan wallpaper di tepi. Bila dimatikan, semuanya kembali gelap seperti dulu.","Notifications, widgets, buttons and the Now Bar become clear glass that bends the wallpaper at its edge. Turn this off for the earlier, denser look."),12f)
        toggle(local("Frost glass","Frost glass"),NotificationFrost.KEY,false)
        label(local("Kaca jernih yang kabur untuk kad notifikasi, senarai dan mesej yang dibuka; warna wallpaper kekal nampak. Pilih cerah atau gelap pada Tema notifikasi. Widget, butang dan Now Bar tidak berubah.","Clear frosted glass for the notification cards, the list and opened messages; the wallpaper keeps its colours. Choose light or dark under Notification theme. Widgets, buttons and the Now Bar stay as they are."),12f)
        // [BARU] Cards follow the shared matte surface and transparency switch.
        choice(local("Tema notifikasi","Notification theme"),"smart_notification_theme","dark",listOf("dark","light","system"),listOf(local("Gelap","Dark"),local("Cerah","Light"),local("Sistem","System")))
        toggle(local("Kumpulkan notifikasi","Group notifications"),"smart_notification_group",true)
        toggle(local("Ikon notifikasi pada skrin sempit","Notification icons on compact displays"),"v16_adaptive_density",true)
        intelligentTargets["notification_rules"]=3 to button(local("Orang penting, susunan dan sejarah","Important people, order and history")){startActivity(Intent(this,NotificationRulesActivity::class.java))} // [BARU]
        group(local("Animasi notifikasi","Notification animation"))
        intelligentTargets["notification_animation_studio"]=3 to button("Notification Animation Studio  ›",R.drawable.flow_ic_sparkle){
            NotificationAnimationStudio.show(this){syncSettings();tabPreview?.invalidate();preview.invalidate()}
        } // [BARU] Single owner for arrival effects; existing touch/haptic controls remain.
        group(local("Privasi & tindakan","Privacy & actions"))
        // [BARU] Explicit opt-in for private previews; Android privacy still wins.
        toggle(this@MainActivity.getString(R.string.studio_text_069), "lock_notification_previews", LockPreviewPrivacy.DEFAULT_OPT_IN) // [BARU] Follow Android lockscreen visibility by default.
        // [BARU] Explain why privacy is hiding actual content, without changing Android settings.
        toggle(local("Identiti aplikasi sahaja","App identity only"),"v16_private_notifications",false)
        val privacyStatus=label(LockPreviewPrivacy.status(this),13f)
        settingSync.add{privacyStatus.text=LockPreviewPrivacy.status(this)}
        button(local("Buka tetapan notifikasi Android","Open Android notification settings")+"  ›"){
            val page=Intent("android.settings.NOTIFICATION_SETTINGS")
            try{startActivity(page)}catch(_:Exception){startActivity(Intent(Settings.ACTION_SETTINGS))}
        }
        label(local("Pada Pixel: Notifications → Notifications on lock screen → Show sensitive content. Jika kandungan masih dilindungi, tekan kad dan sahkan fingerprint/PIN untuk baca.","On Pixel: Notifications → Notifications on lock screen → Show sensitive content. If content remains protected, tap the card and authenticate to read."),12f)
        toggle(local("Getaran notifikasi baharu","New notification haptics"),"smart_notification_haptic",true)
        toggle(if(StudioLocale.ms(this))"Getaran sentuhan notifikasi" else "Notification touch haptics", "smart_notification_touch_haptic", true)
        toggle(if(StudioLocale.ms(this))"Auto clear selepas buka notifikasi" else "Auto-clear after opening notification", "smart_notification_auto_clear", true)
        label(if(StudioLocale.ms(this))"Leret kad ke kiri atau kanan untuk clear. Notifikasi sistem yang tidak boleh dibuang akan kembali ke tempat asal." else "Swipe a card left or right to clear. Non-clearable system notifications spring back.",12f)
        label(if(StudioLocale.ms(this))"Tekan mesej untuk buka chat asal. Tekan Baca lanjut untuk membaca, melihat gambar atau membalas. Gambar hanya tersedia jika aplikasi berkongsi kandungannya." else "Tap the message to open the original chat. Tap Read more to read, view pictures or reply. Images are available only if shared by the source app.",12f)
        place(SettingsCategory.NOTIFICATIONS,true)
        group(local("Akses Android","Android access"))
        label(this@MainActivity.getString(R.string.studio_text_070), 12f)
        button(this@MainActivity.getString(R.string.studio_text_071)) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            catch (_: Exception) { android.widget.Toast.makeText(this,this@MainActivity.getString(R.string.studio_text_072),android.widget.Toast.LENGTH_SHORT).show() }
        }
        // [BARU] Show actual service connection, not just permission state.
        val notificationStatus = label("")
        notificationStatusView = notificationStatus
        refreshNotificationStatus()
        button(this@MainActivity.getString(R.string.studio_text_073)) {
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (_: Exception) { android.widget.Toast.makeText(this,this@MainActivity.getString(R.string.studio_text_072),android.widget.Toast.LENGTH_SHORT).show() }
        }
        label(this@MainActivity.getString(R.string.studio_text_074), 12f)
        place(SettingsCategory.LOCKSCREEN)
        sectionStart(4,"SYSTEM ACCESS",this@MainActivity.getString(R.string.studio_text_075),this@MainActivity.getString(R.string.studio_text_076))
        group(local("Susun atur sistem","System layout"))
        intChoice(local("Ruang tambahan sebelum pengesahan","Extra clearance above authentication"),"v16_accessory_clearance",0,listOf(0,12,24),listOf("0 dp","12 dp","24 dp"))
        place(SettingsCategory.SYSTEM)
        group(local("Privasi & pemulihan","Privacy & recovery"))
        // [BARU] Allow screenshots only of LockStudio-owned decorative screens.
        toggle(if(StudioLocale.ms(this))"Benarkan tangkapan skrin" else "Allow screenshots","allow_screenshots",true)
        label(if(StudioLocale.ms(this))"Boleh ambil screenshot lockscreen LockStudio untuk laporan masalah. Kandungan notifikasi yang kelihatan mungkin turut dirakam. Skrin pengesahan Android dan dialog balasan kekal dilindungi." else "Capture LockStudio for bug reports. Visible notifications may also be captured. Android authentication and reply dialogs remain protected.",12f)
        // [BARU] User-visible health check; never request or grant access silently.
        toggle(if(StudioLocale.ms(this))"Pemulihan automatik selepas restart" else "Auto Boot Recovery","boot_recovery_enabled",true)
        intelligentTargets["recovery"]=4 to button(if(StudioLocale.ms(this))"Pusat diagnostik & pemulihan" else "Diagnostics & recovery center"){startActivity(Intent(this,DiagnosticsActivity::class.java))}
        button(if(StudioLocale.ms(this))"Semak kemas kini APK" else "Check for app update",R.drawable.flow_ic_update){StudioUpdater.show(this)}
        group(local("Prestasi & bateri","Performance & battery"))
        toggle(local("Hormati Battery Saver","Respect Battery Saver"),"v16_respect_saver",true)
        intelligentTargets[PerformanceProfile.KEY]=4 to button(local("Profil prestasi","Performance profile")){DiagnosticsActivity.chooseProfile(this)} // [BARU]
        place(SettingsCategory.SYSTEM,true)
        group(local("Kebenaran Android","Android permissions"))
        button(this@MainActivity.getString(R.string.studio_text_077),R.drawable.flow_ic_camera) {
            if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 240)
            } else android.widget.Toast.makeText(this,this@MainActivity.getString(R.string.studio_text_078),android.widget.Toast.LENGTH_SHORT).show()
        }
        label(this@MainActivity.getString(R.string.studio_text_079), 12f)
        button(this@MainActivity.getString(R.string.studio_text_080),R.drawable.flow_ic_access) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (error: Exception) {
                android.widget.Toast.makeText(this,this@MainActivity.getString(R.string.studio_text_081),android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        refreshAccessibilityStatus()
        label(this@MainActivity.getString(R.string.studio_text_082), 12f)
        // [BARU] Bank Shield entry point.
        place(SettingsCategory.SYSTEM)
        group(local("Perisai bank","Bank shield"))
        label(local("Auto matikan accessibility bila app bank dibuka, hidupkan balik bila kau keluar — supaya app bank boleh dibuka tanpa kau off manual.",
            "Auto-off accessibility when a banking app opens, back on when you leave — so banking apps open without turning it off by hand."), 12f)
        button(local("Tetapan perisai bank","Bank shield settings"),R.drawable.flow_ic_shield){
            startActivity(Intent(this@MainActivity, BankShieldActivity::class.java))
        }
        // [BARU] Retain the previous live wallpaper feature as an optional fallback.
        place(SettingsCategory.WALLPAPER,true)
        sectionStart(0,"02  /  WALLPAPER MODE", this@MainActivity.getString(R.string.studio_text_114), this@MainActivity.getString(R.string.studio_text_083))
        applyWallpaper = button(this@MainActivity.getString(R.string.studio_text_084),R.drawable.flow_ic_lock) { setAsLockscreen() }
        applyWallpaper.isEnabled = layers != null
        label(this@MainActivity.getString(R.string.studio_text_085), 12f)

        // [BARU] Fixed, accessible bottom tabs, no horizontal scrolling needed.
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6),dp(8),dp(6),dp(8))
            setBackgroundColor(FlowUi.sheet(this@MainActivity))
        }
        val names = listOf("Studio","Jam","Edit","Noti","Sistem","Widget").map{StudioLocale.t(this,it)}
        val titles = listOf("LockStudio",local("Jam","Clocks"),"Edit",local("Notifikasi","Notifications"),local("Sistem","System"),local("Widget","Widgets"))
        val descriptions = listOf("Studio wallpaper","Koleksi jam","Edit dan animasi","Notifikasi dan privasi","Sistem dan kebenaran","Widget Collection").map{StudioLocale.t(this,it)}
        val glyphs = listOf(R.drawable.flow_ic_studio,R.drawable.flow_ic_clock,R.drawable.flow_ic_edit_tab,R.drawable.flow_ic_bell,R.drawable.flow_ic_system,R.drawable.flow_ic_widgets)
        val buttons = mutableListOf<LinearLayout>()
        val icons = mutableListOf<android.widget.ImageView>()
        val captions = mutableListOf<TextView>()
        for (i in names.indices) {
            val item = LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
                minimumHeight=dp(60); isClickable=true; isFocusable=true
                contentDescription=descriptions[i]
                setPadding(dp(2),dp(4),dp(2),dp(4))
            }
            val symbol=android.widget.ImageView(this).apply {
                setImageResource(glyphs[i]);scaleType=android.widget.ImageView.ScaleType.CENTER
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val name=TextView(this).apply {
                text=names[i];textSize=12f;gravity=Gravity.CENTER;maxLines=1;setPadding(0,dp(4),0,0)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(symbol,LinearLayout.LayoutParams(dp(54),dp(32)))
            item.addView(name,LinearLayout.LayoutParams(-1,-2))
            item.setOnClickListener { selectDashboardTab?.invoke(i) }
            nav.addView(item,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=dp(2);marginEnd=dp(2)})
            buttons.add(item);icons.add(symbol);captions.add(name)
        }
        val widgetNav=buttons[5]
        nav.removeView(widgetNav);nav.addView(widgetNav,3)
        window.navigationBarColor=FlowUi.sheet(this)
        shell.addView(nav,LinearLayout.LayoutParams(-1,-2))
        selectDashboardTab = { tab ->
            val from=activeTab
            activeTab=tab.coerceIn(0,pages.lastIndex)
            widgetAccessBar.visibility=if(activeTab==5)View.VISIBLE else View.GONE
            if(activeTab==5)widgetAccessStatus?.text=WidgetAccess.status(this)
            previewHolder?.visibility=if(activeTab==0)View.GONE else View.VISIBLE
            // [BARU] Settings receive more scroll space; full preview is still one tap away.
            val previewHeight=when(activeTab){5->compactWidgetPreviewHeight;2,3,4->minOf(ph,dp(155));else->ph}
            live.layoutParams=LinearLayout.LayoutParams((previewHeight*screenAspect().coerceIn(0.42f,0.65f)).roundToInt(),previewHeight)
            tabPreview?.mode=activeTab;tabPreview?.invalidate()
            for(i in pages.indices) {
                val selected=i==activeTab
                pages[i].visibility=if(selected)View.VISIBLE else View.GONE
                buttons[i].isSelected=selected
                buttons[i].background=FlowUi.touch(this)
                icons[i].background=if(selected)panel(16,accent) else null
                icons[i].setColorFilter(if(selected)onAccent else muted)
                captions[i].setTextColor(if(selected)ink else muted)
                captions[i].typeface=if(selected)FlowUi.medium else Typeface.DEFAULT
            }
            brand.text=if(activeTab==0)"LockStudio" else titles[activeTab]
            if(from!=activeTab&&IntelligentStudio.motion(this))pages[activeTab].apply{
                alpha=0f;translationY=dp(18).toFloat()
                animate().alpha(1f).translationY(0f).setDuration(260L).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            }
            when(activeTab){
                0->preview.invalidate()
                1->refreshGallery()
                2->syncClockSliders()
                3->refreshNotificationStatus()
                4->refreshAccessibilityStatus()
                5->updateWidgetTiles?.invoke()
            }
        }
        fun hub()=SettingsHub(this,roots,pages,searchGroups,places,intelligentTargets){selectDashboardTab?.invoke(it)} // [BARU]
        // [BARU] Find real dashboard controls across all six tabs.
        val search=android.widget.ImageView(this).apply{
            setImageDrawable(FlowUi.icon(this@MainActivity,R.drawable.flow_ic_search,ink,24));scaleType=android.widget.ImageView.ScaleType.CENTER
            background=FlowUi.touch(this@MainActivity)
            contentDescription=local("Cari tetapan","Search settings");isClickable=true;isFocusable=true
            setOnClickListener{hub().show(typing=true)}
        }
        header.addView(search,header.indexOfChild(version),LinearLayout.LayoutParams(dp(48),dp(48)))
        // [BARU] Visible entry point on every dashboard tab; no extra preference store.
        val intelligentEntry=Button(this).apply{
            FlowUi.rowStyle(this,R.drawable.flow_ic_sparkle)
            text=local("Semua tetapan","All settings");typeface=FlowUi.medium
            minHeight=dp(52);minimumHeight=dp(52);setPadding(dp(18),0,dp(16),0)
            background=FlowUi.pill(this@MainActivity,FlowUi.container(this@MainActivity),26)
            setOnClickListener{
                hub().show()
            }
        }
        shell.addView(intelligentEntry,1,LinearLayout.LayoutParams(-1,dp(52)).apply{setMargins(dp(16),0,dp(16),dp(10))})
        setContentView(shell)
        syncSettings()
        selectDashboardTab?.invoke(activeTab)
    }

    // [BARU] Query only enabled service metadata, never screen content.
    private fun refreshAccessibilityStatus() {
        val manager = getSystemService(AccessibilityManager::class.java)
        val enabled = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any {
                val info = it.resolveInfo.serviceInfo
                info.packageName == packageName &&
                    info.name == LockscreenAccessibilityService::class.java.name
            }
        val optedIn = prefs.getBoolean("overlay_enabled", false)
        accessibilityStatus.text = when {
            enabled && optedIn -> this@MainActivity.getString(R.string.studio_text_086)
            enabled -> this@MainActivity.getString(R.string.studio_text_087)
            else -> this@MainActivity.getString(R.string.studio_text_088)
        }
    }

    // [BARU] Launch the system picker only after the stored PNGs and settings are ready.
    private fun setAsLockscreen() {
        val current = layers ?: return
        if (busy) return
        val context = applicationContext
        setBusy(true, this@MainActivity.getString(R.string.studio_text_094))
        Thread {
            try {
                DepthStore.ensurePngLayers(context, current)
                check(DepthStore.prefs(context).edit()
                    .putLong("settings_saved_at", System.currentTimeMillis())
                    .commit()) { this@MainActivity.getString(R.string.studio_text_095) }
                runOnUiThread {
                    if (!isDestroyed) {
                        setBusy(false, this@MainActivity.getString(R.string.studio_text_096))
                        try {
                            startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                                putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                                    ComponentName(this@MainActivity, DepthWallpaperService::class.java))
                            })
                        } catch (error: Exception) {
                            status.text = this@MainActivity.getString(R.string.studio_text_097)
                        }
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isDestroyed) setBusy(false, this@MainActivity.getString(R.string.studio_text_098) +
                        (error.localizedMessage ?: this@MainActivity.getString(R.string.studio_text_101)))
                }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(WidgetAccess.onPermissions(this,requestCode)){updateWidgetTiles?.invoke();preview.invalidate()}
        widgetAccessStatus?.text=WidgetAccess.status(this)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(CinematicStudio.result(this,requestCode,resultCode,data){if(!isDestroyed){preview.invalidate();tabPreview?.invalidate();CinematicStudio.show(this,layers)}})return // [BARU]
        if(WallpaperProfiles.result(this,requestCode,resultCode,data){refreshProfileArtwork()})return // [BARU]
        if(WidgetAccess.onResult(this,requestCode)){widgetAccessStatus?.text=WidgetAccess.status(this);updateWidgetTiles?.invoke();return}
        if(AliveUnlock.result(this,requestCode,resultCode,data){syncSettings()})return
        if(WidgetPhotoStudio.result(this,requestCode,resultCode,data){preview.invalidate();tabPreview?.invalidate();updateWidgetTiles?.invoke()})return // [BARU]
        if(requestCode==SmartWidgets.PHOTO_REQUEST){if(resultCode==RESULT_OK)SmartWidgets.importPhoto(this,data){preview.invalidate()};return}
        if (requestCode == MasterClockExtras.GIF_REQUEST) {
            if (resultCode == RESULT_OK) MasterClockExtras.importGif(this,data) { preview.invalidate();refreshGallery() }
            return
        }
        if (requestCode != 100 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        setBusy(true, this@MainActivity.getString(R.string.studio_text_099))
        selected = null
        Thread {
            try {
                val image = readBitmap(uri)
                val photo = PhotoQuality.import(applicationContext, uri)
                runOnUiThread {
                    if (!isDestroyed) {
                        selected = image
                        selectedPhoto = photo
                        segment(image)
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isDestroyed) setBusy(false, this@MainActivity.getString(R.string.studio_text_100) + (error.localizedMessage ?: this@MainActivity.getString(R.string.studio_text_101)))
                }
            }
        }.start()
    }

    private fun readBitmap(uri: Uri): Bitmap {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val width = info.size.width
            val height = info.size.height
            val scale = minOf(1f, 1600f / max(width, height))
            decoder.setTargetSize(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()))
        }
    }

    // [BARU] ML Kit generates the full-size transparent foreground bitmap.
    private fun segment(bitmap: Bitmap) {
        setBusy(true, this@MainActivity.getString(R.string.studio_text_102))
        try {
            segmenterUsed = true
            segmenter.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    if (!isDestroyed) {
                        val foreground = result.foregroundBitmap
                        if (foreground == null || foreground.width != bitmap.width ||
                            foreground.height != bitmap.height) {
                            persist(DepthStore.Layers(bitmap,Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)),missingSubject=true)
                        } else {
                            persist(DepthStore.Layers(bitmap, foreground))
                        }
                    }
                }
                .addOnFailureListener { error ->
                    if (!isDestroyed) persist(DepthStore.Layers(bitmap,Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)),missingSubject=true)
                }
        } catch (error: Exception) {
            persist(DepthStore.Layers(bitmap,Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)),missingSubject=true)
        }
    }

    // [BARU] A failed AI segmentation must not prevent a landscape wallpaper
    // from being saved for manual Depth contour editing.
    private fun offerManualDepth(bitmap:Bitmap,message:String){
        setBusy(false,message)
        val ms=StudioLocale.ms(this)
        android.app.AlertDialog.Builder(this).setTitle(if(ms)"Foreground tidak dikesan" else "Foreground not detected")
            .setMessage(if(ms)"Simpan wallpaper dan lukis sempadan Depth secara manual dalam editor?" else "Save this wallpaper and trace its foreground in Customize > Depth contour?")
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(if(ms)"Simpan wallpaper" else "Save wallpaper"){_,_->
                prefs.edit().putString("depth_mode","ADAPTIVE_TALL").putBoolean("depth",true).apply()
                persist(DepthStore.Layers(bitmap,Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)),runScene=false)
            }.show()
    }

    private fun persist(newLayers: DepthStore.Layers,missingSubject:Boolean=false,runScene:Boolean=true) {
        setBusy(true, this@MainActivity.getString(R.string.studio_text_106))
        val context = applicationContext
        val photo = selectedPhoto
        val aspect = screenAspect()
        Thread {
            try {
                // [BARU] Run after successful ML Kit segmentation, off the UI thread.
                val settings = DepthStore.prefs(context)
                // [BARU] Semantic layer supplements the original AI subject layer.
                val scene=if(runScene)AutoSceneDepth.analyze(context,newLayers.background,newLayers.foreground) else null
                if(missingSubject&&scene==null){runOnUiThread{if(!isDestroyed)offerManualDepth(newLayers.background,getString(R.string.studio_text_103))};return@Thread}
                val segmented=newLayers.copy(foreground=if(missingSubject)scene?.foreground?:newLayers.foreground else newLayers.foreground,scene=scene?.foreground,focus=scene?.focused,human=scene?.human,sharp=photo?.sharp)
                // [BARU] Apply saved portrait preferences to each newly selected photo off the UI thread.
                val info=SmartPortrait.detect(segmented.background,segmented.foreground,scene?.labels?.joinToString(", ").orEmpty())
                val currentPortrait=PortraitStudio.settings(settings)
                val portraitConfig=if(currentPortrait.smartPreset&&currentPortrait.enabled)PortraitStudio.suggested(currentPortrait,info.kind) else currentPortrait
                val prepared=PortraitStudio.prepare(segmented,portraitConfig)
                DepthStore.save(context, prepared, photo?.directory, newPicture = true)
                val editor = settings.edit().putString("scene_depth_labels",scene?.labels?.joinToString(", ").orEmpty()).putInt("scene_mask_schema",3).putString("depth_mask_source","auto")
                SmartPortrait.write(editor,info)
                editor.putInt("portrait_protection_schema",3) // [BARU]
                PortraitStudio.write(editor,portraitConfig)
                // [BARU] Scan only the final prepared mask and only if the result will be saved.
                val portraitTall=PortraitStudio.applyDepth(editor,portraitConfig,prepared,info.kind)
                val fit=if(ClockFitPolicy.fitOnImport(settings.getBoolean("clock_autofit",true),
                    MultiStyleDepthClockView.depthMode(settings),GlassNumerals.adjustable(settings),portraitTall))
                    MultiStyleDepthClockView.autoFitToWallpaperSubject(prepared.foreground,aspect) else null
                fit?.applyTo(editor)
                editor.remove("active_wallpaper_profile").putBoolean("cinematic_enabled",false).putLong("revision", System.currentTimeMillis()).apply() // [BARU] Imported photos are not an old profile.
                runOnUiThread {
                    if (!isDestroyed) {
                        layers = prepared
                        loadedRevision=prefs.getLong("revision",0L)
                        selected = null
                        syncSettings();syncClockSliders()
                        adjustNext=true
                        setBusy(false, if (fit != null) // [BARU] Report only applied fits.
                            this@MainActivity.getString(R.string.studio_text_107)
                            else this@MainActivity.getString(R.string.studio_text_108),
                            photo?.sharp?.let { " · " + PhotoQuality.level(this@MainActivity).label + " (" + it.width + " × " + it.height + ")" }.orEmpty())
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    if (!isDestroyed) setBusy(false, this@MainActivity.getString(R.string.studio_text_109) + (error.localizedMessage ?: this@MainActivity.getString(R.string.studio_text_101)))
                }
            }
        }.start()
    }

    // [BARU] Refresh after restoring a profile.
    private fun refreshProfileArtwork(){
        val revision=prefs.getLong("revision",0L)
        Thread{
            val next=DepthStore.load(this)
            runOnUiThread{if(!isDestroyed&&revision==prefs.getLong("revision",0L)&&next!=null){
                layers=next;loadedRevision=revision;selected=null;applyWallpaper.isEnabled=!busy
                syncSettings();syncClockSliders();tabPreview?.invalidate();updateWidgetTiles?.invoke();recolor()
            }}
        }.start()
    }
    private fun setBusy(value: Boolean, text: String, detail: String = "") {
        val message = text + detail
        busy = value
        WallpaperProfiles.editingPhoto=value // [BARU] Do not switch while an image is being processed.
        status.text = message
        if(activeTab!=0)android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_SHORT).show()
        pick.isEnabled = !busy
        retry.isEnabled = !busy && selected != null
        applyWallpaper.isEnabled = !busy && layers != null
        if (!busy) recolor()
    }

    private fun adjustWallpaper(){
        WallpaperFrame.show(this,layers){revision->
            loadedRevision=revision
            syncSettings();preview.invalidate();tabPreview?.invalidate();refreshGallery()
        }
    }

    // A new picture is shown at once for cropping. The screen may first be rebuilt in the colours of that picture.
    private var adjustNext=false
    private fun offerAdjust(){
        if(!adjustNext||busy||isDestroyed||isFinishing||!hasWindowFocus())return
        adjustNext=false
        adjustWallpaper()
    }

    private fun showPhotoQuality() {
        val ms = StudioLocale.ms(this)
        qualityRow?.let {
            FlowUi.row(it, if (ms) "Kualiti wallpaper" else "Wallpaper quality",
                PhotoQuality.level(this).label + if (ms) " · automatik untuk setiap wallpaper" else " · applied to every wallpaper")
        }
    }

    private fun choosePhotoQuality() {
        val ms = StudioLocale.ms(this)
        val levels = PhotoQuality.Level.entries
        val best = PhotoQuality.recommended(this)
        val names = levels.map {
            it.label + " · " + it.edge + (if (ms) " piksel" else " pixels") +
                if (it == best) (if (ms) " · sesuai skrin ini" else " · fits this screen") else ""
        }
        android.app.AlertDialog.Builder(this).setTitle(if (ms) "Kualiti wallpaper" else "Wallpaper quality")
            .setSingleChoiceItems(names.toTypedArray(), levels.indexOf(PhotoQuality.level(this))) { dialog, i ->
                dialog.dismiss()
                prefs.edit().putString(PhotoQuality.KEY, levels[i].name).apply()
                showPhotoQuality()
                applyPhotoQuality()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    // Also covers wallpapers and profiles saved before the level was chosen.
    private var applyingQuality = false
    private fun applyPhotoQuality() {
        if (busy || applyingQuality) return
        applyingQuality = true
        val app = applicationContext
        val ms = StudioLocale.ms(this)
        Thread {
            val pending = runCatching { PhotoQuality.pending(app) }.getOrDefault(false)
            runOnUiThread {
                if (isDestroyed || busy || !pending) { applyingQuality = false; return@runOnUiThread }
                val label = PhotoQuality.level(this).label
                setBusy(true, if (ms) "Menukar wallpaper kepada $label…" else "Changing the wallpaper to $label…")
                Thread {
                    val changed = runCatching { PhotoQuality.refresh(app) }.getOrDefault(false)
                    runOnUiThread {
                        applyingQuality = false
                        if (!isDestroyed) {
                            setBusy(false, if (ms) "Kualiti wallpaper: $label" else "Wallpaper quality: $label")
                            if (changed) refreshProfileArtwork()
                        }
                    }
                }.start()
            }
        }.start()
    }

    // [BARU] Rebuild old saved masks once using the new dedicated subject layer.
    private var maskUpgradeAttempted=false
    private fun upgradeSavedMask(){
        val current=layers?:return
        // [BARU] Rebuild an existing portrait from saved original and masks
        // once after upgrade, even when the scene schema is already current.
        val refreshScene=prefs.getInt("scene_mask_schema",0)<3
        val refreshPortrait=prefs.getBoolean("portrait_enabled",false)&&prefs.getInt("portrait_protection_schema",0)<3
        if(busy||maskUpgradeAttempted||(!refreshScene&&!refreshPortrait))return
        maskUpgradeAttempted=true
        val revision=prefs.getLong("revision",0L)
        val app=applicationContext
        val ms=StudioLocale.ms(this)
        setBusy(true,if(ms)"Mengesan semula subjek…" else "Refreshing subject detection…")
        Thread{
            val next=runCatching{
                val result=if(refreshScene)AutoSceneDepth.analyze(app,current.background,current.foreground) else null
                if(result==null&&!refreshPortrait)return@runCatching null
                if(prefs.getLong("revision",0L)!=revision)return@runCatching null
                val base=if(result!=null)current.copy(scene=result.foreground,focus=result.focused,human=result.human) else current
                val prepared=PortraitStudio.prepare(base,PortraitStudio.settings(prefs))
                if(prefs.getLong("revision",0L)!=revision)return@runCatching null
                DepthStore.save(app,prepared)
                val now=System.currentTimeMillis()
                val edit=prefs.edit().putInt("portrait_protection_schema",3).putLong("revision",now)
                if(result!=null)edit.putInt("scene_mask_schema",3).putString("scene_depth_labels",result.labels.joinToString(", "))
                if(prefs.getLong("scenic_depth_revision",-1L)==revision)edit.putLong("scenic_depth_revision",now)
                edit.apply();prepared
            }.getOrNull()
            runOnUiThread{
                if(isDestroyed)return@runOnUiThread
                if(next!=null){layers=next;loadedRevision=prefs.getLong("revision",0L);syncClockSliders();tabPreview?.invalidate()}
                setBusy(false,if(next!=null){if(ms)"Subjek dikemas kini" else "Subject mask refreshed"}else{if(ms)"Mask asal dikekalkan" else "Original mask retained"})
                applyPhotoQuality()
            }
        }.start()
    }

    private var rhythmStatus:TextView?=null
    /** Says what holds the music waves still, so the switch never looks broken. */
    private fun refreshRhythmStatus(){
        val view=rhythmStatus?:return
        fun local(ms:String,en:String)=if(StudioLocale.ms(this))ms else en
        val reason=when(MusicRhythm.still(this)){
            MusicRhythm.Still.SAVER->local("Battery Saver sedang hidup.","Battery Saver is on.")
            MusicRhythm.Still.REDUCED->local("\"Kurangkan gerakan\" sedang hidup dalam LockStudio.","\"Reduce motion\" is on in LockStudio.")
            MusicRhythm.Still.SYSTEM->local("Android telah mematikan animasi (Remove animations, atau skala animasi 0 dalam Developer options).","Android has turned animations off (Remove animations, or an animation scale of 0 in Developer options).")
            MusicRhythm.Still.HOT->local("Telefon terlalu panas.","The phone is too hot.")
            MusicRhythm.Still.SAFE->local("Mod selamat sedang hidup selepas crash berulang.","Safe mode is on after repeated crashes.")
            null->null
        }
        view.text=if(reason==null)"" else local("Ombak tidak bergerak sekarang: ","The waves are not moving now: ")+reason
        view.visibility=if(reason==null)View.GONE else View.VISIBLE
    }
    override fun onResume() {
        super.onResume()
        BootRecovery.recover(this) // [BARU]
        SafeMode.tell(this){preview.invalidate();tabPreview?.invalidate();refreshRhythmStatus()}
        // [BARU] Refresh after a saved-wallpaper scene scan in the editor.
        val latestRevision=prefs.getLong("revision",0L)
        if(loadedRevision!=latestRevision){layers=DepthStore.load(this)?:layers;loadedRevision=latestRevision}
        refreshRhythmStatus()
        widgetAccessStatus?.text=WidgetAccess.status(this)
        // [BARU] Refresh opted-in widget data and selection tiles when Studio becomes active.
        WidgetAutoData.refreshFromStudio(this)
        updateWidgetTiles?.invoke()
        // [BARU] Update status after returning from Android Accessibility settings.
        refreshAccessibilityStatus()
        refreshNotificationStatus()
        syncSettings();sliderSync.values.forEach{it()} // [BARU] Refresh after returning from editors.
        selectDashboardTab?.invoke(activeTab)
        handler.removeCallbacks(tick)
        handler.post(tick)
        upgradeSavedMask() // [BARU]
        applyPhotoQuality()
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        WallpaperProfiles.editingPhoto=false
        handler.removeCallbacks(tick)
        prefs.unregisterOnSharedPreferenceChangeListener(liveSettings)
        if (segmenterUsed) segmenter.close()
        super.onDestroy()
    }
}
