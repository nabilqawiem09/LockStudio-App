package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.TextView

// [BARU] Authenticated live customization. This Activity cannot show over Keyguard.
// Changes are saved immediately; back/Done returns to the previous screen.
class StudioEditorActivity : Activity() {
    private val prefs by lazy { DepthStore.prefs(this) }
    private var artwork: DepthStore.Layers? = null
    private lateinit var sample: MultiStyleDepthClockView
    private lateinit var caption: TextView
    private lateinit var chrome: GlassLockChrome
    private lateinit var history:EditorHistory
    private lateinit var undoButton:Button
    private var profile=""
    private val focusMode by lazy{FocusModes.activeId(prefs)}
    private var selectedLayer=-1
    private var layerMode=false
    private var gesture=false
    private var centred=false
    private var scanningScene=false
    private fun remember(merge:Boolean=false){
        val active=prefs.getString("active_wallpaper_profile","").orEmpty()+FocusModes.activeId(prefs)
        // Steps made on another wallpaper profile or focus mode would mix the two layouts.
        if(active!=profile){profile=active;history=EditorHistory(EditorSettings.read(prefs))}
        else history.record(EditorSettings.read(prefs),android.os.SystemClock.elapsedRealtime(),merge)
        undoButton.isEnabled=history.canUndo
        undoButton.alpha=if(history.canUndo)1f else .45f
    }
    private fun step(back:Boolean){
        remember()
        val state=(if(back)history.undo() else history.redo())?:return
        EditorSettings.write(prefs,state)
        selectedLayer=-1
        layerMode=layerMode&&MultiStyleDepthClockView.style(prefs)==MultiStyleDepthClockView.ClockStyle.SAM_16
        refresh()
    }
    private fun askReset(){
        val ms=StudioLocale.ms(this)
        fun t(malay:String,english:String)=if(ms)malay else english
        lateinit var dialog:AlertDialog
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(4),dp(16),dp(4))}
        box.addView(TextView(this).apply{
            text=t("Wallpaper, gambar dan teks anda tidak disentuh. Undur boleh kembalikan semuanya sebelum anda keluar dari skrin ini.",
                "Your wallpaper, photos and text stay. Undo brings everything back until you leave this screen.")
            textSize=13f;setTextColor(FlowUi.muted(this@StudioEditorActivity));setPadding(dp(6),0,dp(6),dp(14))
        })
        val group=FlowGroup(this).also{box.addView(it,LinearLayout.LayoutParams(-1,-2))}
        fun choice(title:String,detail:String,clockOnly:Boolean){
            FlowUi.row(StudioSettingsUi.row(group,title){
                dialog.dismiss()
                remember()
                EditorSettings.reset(prefs,clockOnly)
                layerMode=false;selectedLayer=-1
                refresh()
                android.widget.Toast.makeText(this,t("Sudah direset. Tekan Undur untuk kembalikan.","Reset done. Tap Undo to bring it back."),android.widget.Toast.LENGTH_LONG).show()
            },title,detail)
        }
        choice(t("Jam sahaja","Clock only"),t("Gaya, bentuk, saiz, kedudukan, warna dan depth","Style, shape, size, position, colour and depth"),true)
        choice(t("Semua susun atur","Whole layout"),t("Jam, tema, shortcut dan widget","Clock, theme, shortcuts and widgets"),false)
        dialog=AlertDialog.Builder(this).setTitle(t("Reset kepada asal?","Reset to default?")).setView(box)
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun changeLayer(always:Boolean=false,transform:(FreeClockLayers.Layer)->FreeClockLayers.Layer){
        val list=FreeClockLayers.read(prefs)
        val old=list.getOrNull(selectedLayer)?:return
        if(old.locked&&!always)return // [BARU]
        FreeClockLayers.write(prefs,FreeClockLayers.replace(list,selectedLayer,transform(old)))
        refresh()
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()

    // [BARU] Editor follows the same screenshot setting as the decorative lockscreen.
    private fun applyScreenshotPolicy(){
        if(prefs.getBoolean("allow_screenshots",true))window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        if(!LockNotificationService.unlocked(this)) { finish(); return }
        applyScreenshotPolicy()
        FlowUi.apply(this)
        SmartWidgets.selected(this) // Moves settings of older versions before the first step is recorded.
        profile=prefs.getString("active_wallpaper_profile","").orEmpty()
        focusMode
        history=lastNonConfigurationInstance as? EditorHistory?:EditorHistory(EditorSettings.read(prefs))
        artwork=DepthStore.load(this)
        chrome=GlassLockChrome(this)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            FlowUi.page(this@StudioEditorActivity,this); setPadding(dp(12),dp(8),dp(12),dp(12))
        }
        val header=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text=this@StudioEditorActivity.getString(R.string.studio_text_168); textSize=15f; maxLines=1; setPadding(dp(6),0,dp(6),0)
            setTextColor(FlowUi.ink(this@StudioEditorActivity)); typeface=FlowUi.medium
        },LinearLayout.LayoutParams(0,-2,1f))
        header.addView(Button(this).apply { text=this@StudioEditorActivity.getString(R.string.studio_text_147); isAllCaps=false; setOnClickListener { finish() } })
        header.addView(Button(this).apply{
            text="V16";isAllCaps=false;contentDescription=if(StudioLocale.ms(this@StudioEditorActivity))"Kawalan Studio V16" else "Studio V16 controls"
            setOnClickListener{StudioV16.show(this@StudioEditorActivity){refresh()}}
        }) // [BARU] Access the same editor settings, not a second settings store.
        root.addView(header)
        caption=TextView(this).apply {
            textSize=12f; setTextColor(FlowUi.muted(this@StudioEditorActivity)); gravity=Gravity.CENTER
            setPadding(0,dp(4),0,dp(8))
        }
        root.addView(caption)
        // [BARU] Capture the actual fitted box once and move by finger displacement.
        val slop=android.view.ViewConfiguration.get(this).scaledTouchSlop
        var resizeClock=false
        var resizeVerticalOnly=false
        var dragSpace:ClockSpace?=null
        var dragged=false
        val origin=android.graphics.RectF()
        var downX=0f
        var downY=0f
        var initialWidth=100
        var initialStretch=125
        var initialX=50
        var initialY=27
        sample=object:MultiStyleDepthClockView(this@StudioEditorActivity) {
            override fun onDetachedFromWindow(){chrome.detach();super.onDetachedFromWindow()} // [BARU]
            override fun onDraw(canvas:Canvas) {
                super.onDraw(canvas)
                // Only safe sample widgets/shortcuts in editor; never personal notification text.
                chrome.drawEditorPreview(canvas,this)
                // [BARU] Optional editing guide; never appears on the real lockscreen.
                if(prefs.getBoolean("studio_editor_grid",false)){
                    val guide=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=(FlowUi.accent(context) and 0xffffff) or 0x55000000;strokeWidth=dp(1).toFloat()}
                    for(i in 1..3){val x=width*i/4f;val y=height*i/4f;canvas.drawLine(x,0f,x,height.toFloat(),guide);canvas.drawLine(0f,y,width.toFloat(),y,guide)}
                }
                if(centred){
                    val guide=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=FlowUi.accent(context);strokeWidth=dp(1).toFloat()}
                    canvas.drawLine(width/2f,0f,width/2f,height.toFloat(),guide)
                }
                if(!layerMode&&GlassNumerals.adjustable(prefs)){
                    val r=renderedClockRegion() // [BARU]
                    val p=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{
                        color=FlowUi.accent(context);style=android.graphics.Paint.Style.STROKE;strokeWidth=dp(1).toFloat()
                    }
                    canvas.drawRoundRect(r,dp(8).toFloat(),dp(8).toFloat(),p)
                    p.style=android.graphics.Paint.Style.FILL
                    canvas.drawCircle(r.right,r.bottom,dp(8).toFloat(),p)
                    // [BARU] Dedicated bottom-center height handle.
                    canvas.drawRoundRect(r.centerX()-dp(18),r.bottom-dp(4),r.centerX()+dp(18),r.bottom+dp(4),dp(4).toFloat(),dp(4).toFloat(),p)
                }
                if(layerMode){val r=FreeClockLayers.region(context,width.toFloat(),height.toFloat(),notificationCountOverride=PreviewScene.now.cards);val list=FreeClockLayers.read(prefs);val item=list.getOrNull(selectedLayer)
                    val p=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=FlowUi.accent(context);style=android.graphics.Paint.Style.STROKE;strokeWidth=2f}
                    canvas.drawLine(r.centerX(),r.top,r.centerX(),r.bottom,p);canvas.drawLine(r.left,r.centerY(),r.right,r.centerY(),p)
                    if(item!=null){val x=r.left+r.width()*item.x;val y=r.top+r.height()*item.y;canvas.drawRect(x-r.width()*item.size/2,y-r.height()*item.size/2,x+r.width()*item.size/2,y+r.height()*item.size/2,p)}
                }
            }
        }.apply {
            previewNotificationCount=PreviewScene.now.cards // [BARU]
            layerProvider={artwork}
            background=GradientDrawable().apply { setColor(Color.BLACK); cornerRadius=dp(30).toFloat() }
            clipToOutline=true
        }
        // [BARU] Full display geometry, scaled to the free editor area.
        val screenFrame=StudioScreenFrame(this).apply{addView(sample)}
        root.addView(screenFrame,LinearLayout.LayoutParams(-1,0,1f))
        val pinch=android.view.ScaleGestureDetector(this,object:android.view.ScaleGestureDetector.SimpleOnScaleGestureListener(){
            override fun onScale(detector:android.view.ScaleGestureDetector):Boolean {
                if(layerMode)changeLayer{it.copy(size=(it.size*detector.scaleFactor).coerceIn(0.08f,0.95f))}
                else {val edit=prefs.edit().putInt("size",(prefs.getInt("size",100)*detector.scaleFactor).toInt().coerceIn(50,150))
                    ClockFitPolicy.disableForManual(prefs,edit,"size");edit.apply();refresh()} // [BARU] Pinch overrides Auto Fit.
                return true
            }
        })
        // [BARU] Select a shortcut directly by tapping its bottom corner in the authenticated editor.
        var shortcutSide:Boolean?=null
        var shortcutDownX=0f;var shortcutDownY=0f;var shortcutCancelled=false // [BARU]
        fun slotAt(v:View,x:Float,y:Float):Boolean?{
            val profile=LockLayout.current(this);val d=resources.displayMetrics.density
            val cy=profile.shortcutCenterY(v.height.toFloat(),d);val radius=profile.shortcutRadiusDp*d
            val inset=profile.shortcutInsetDp*d
            if(kotlin.math.abs(y-cy)>radius)return null
            return when{ kotlin.math.abs(x-inset)<=radius->true
                kotlin.math.abs(x-(v.width-inset))<=radius->false
                else->null }
        }
        fun showCentre(v:View,on:Boolean){
            if(on&&!centred)v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            centred=on
        }
        sample.setOnTouchListener { v,event ->
            if(!LockNotificationService.unlocked(this)) { finish(); return@setOnTouchListener true }
            if(event.actionMasked==MotionEvent.ACTION_DOWN){
                shortcutSide=if(!layerMode)slotAt(v,event.x,event.y) else null
                shortcutDownX=event.x;shortcutDownY=event.y;shortcutCancelled=false
            }
            shortcutSide?.let{left->
                if(event.actionMasked==MotionEvent.ACTION_UP){
                    if(!shortcutCancelled&&slotAt(v,event.x,event.y)==left&&kotlin.math.abs(event.x-shortcutDownX)<=slop&&kotlin.math.abs(event.y-shortcutDownY)<=slop)
                        LockShortcutPicker.show(this,left){refresh()}
                    shortcutSide=null
                }else if(event.actionMasked==MotionEvent.ACTION_CANCEL)shortcutSide=null
                else if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN)shortcutCancelled=true
                return@setOnTouchListener true
            }
            if(event.actionMasked==MotionEvent.ACTION_DOWN){gesture=true
                dragSpace=null;dragged=false;resizeClock=false
                if(!layerMode&&GlassNumerals.adjustable(prefs)){
                    val r=sample.renderedClockRegion()
                    resizeVerticalOnly=kotlin.math.abs(event.x-r.centerX())<=dp(30)&&kotlin.math.abs(event.y-r.bottom)<=dp(24)
                    resizeClock=resizeVerticalOnly||(kotlin.math.abs(event.x-r.right)<=dp(28)&&kotlin.math.abs(event.y-r.bottom)<=dp(28))
                    // [BARU] Preserve the grab offset, including when Auto Fit moved the box.
                    origin.set(r);downX=event.x;downY=event.y
                    val cfg=ClockConfig.read(this)
                    initialWidth=prefs.getInt("master_width",100).coerceIn(50,150)
                    initialStretch=prefs.getInt("clock_stretch",125).coerceIn(60,600)
                    initialX=prefs.getInt("position_x",50).coerceIn(10,90)
                    initialY=prefs.getInt("position",27).coerceIn(12,80)
                    dragSpace=FreeClockLayers.clockSpace(this,v.width.toFloat(),v.height.toFloat(),cfg,manual=true,notificationCountOverride=PreviewScene.now.cards)
                    if(resizeClock)v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
                if(layerMode){val r=FreeClockLayers.region(this,v.width.toFloat(),v.height.toFloat(),notificationCountOverride=PreviewScene.now.cards);val x=(event.x-r.left)/r.width();val y=(event.y-r.top)/r.height()
                    selectedLayer=FreeClockLayers.read(prefs).withIndex().filter{!it.value.hidden}.minByOrNull{(_,l)->(l.x-x)*(l.x-x)+(l.y-y)*(l.y-y)}?.index?:-1}
            }
            // [BARU] A pinch owns the gesture until all fingers lift.
            if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN)dragSpace=null
            pinch.onTouchEvent(event)
            if(!layerMode&&GlassNumerals.adjustable(prefs)){
                val space=dragSpace
                if(space!=null&&event.actionMasked==MotionEvent.ACTION_MOVE&&event.pointerCount==1){
                    val dx=event.x-downX
                    val dy=event.y-downY
                    val motion=if(resizeVerticalOnly)dy*dy else dx*dx+dy*dy
                    if(!dragged&&motion<=slop*slop)return@setOnTouchListener true
                    dragged=true
                    val left=origin.left+if(resizeClock)0f else dx
                    val top=origin.top+if(resizeClock)0f else dy
                    // A clock in the middle grows to both sides, so that resizing leaves it there.
                    val balanced=ClockBalance.near(origin.centerX(),space.w)
                    val targetW=if(!resizeClock||resizeVerticalOnly)origin.width()
                        else if(balanced)minOf(origin.width()+2f*dx,space.w*.89f)
                        else minOf(origin.width()+dx,space.w*.945f-left)
                    val targetH=if(resizeClock)minOf(origin.height()+dy,space.bottom-top) else origin.height()
                    val width=if(kotlin.math.abs(space.width(initialWidth/100f)-targetW)<.5f)initialWidth else space.widthAt(targetW)
                    val stretch=if(kotlin.math.abs(space.height(initialStretch/100f)-targetH)<.5f)initialStretch else space.stretchAt(targetH)
                    val x=if(resizeClock&&balanced)50 else space.xAt(left,space.width(width/100f),initialX)
                    showCentre(v,!resizeClock&&ClockBalance.near(left+space.width(width/100f)/2f,space.w))
                    val y=space.yAt(top,space.height(stretch/100f),initialY)
                    val edit=prefs.edit().putInt("position_x",x).putInt("position",y)
                        .putInt("master_width",width).putInt("clock_stretch",stretch)
                    // [BARU] Drag changes geometry, never the foreground mask.
                    ClockFitPolicy.disableForManual(prefs,edit,"position")
                    edit.apply();refresh()
                }
                if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL){
                    dragSpace=null;gesture=false;centred=false;remember()
                    if(event.actionMasked==MotionEvent.ACTION_UP){
                        if(dragged&&resizeClock)v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        else if(!dragged)v.performClick()
                    }
                }
                return@setOnTouchListener true
            }
            if(!pinch.isInProgress&&event.pointerCount==1&&(event.actionMasked==MotionEvent.ACTION_DOWN||event.actionMasked==MotionEvent.ACTION_MOVE)){
                if(layerMode){val r=FreeClockLayers.region(this,v.width.toFloat(),v.height.toFloat(),notificationCountOverride=PreviewScene.now.cards)
                    fun snap(f:Float)=((f.coerceIn(0.05f,0.95f)*20f).toInt()/20f).coerceIn(0.05f,0.95f)
                    if(event.actionMasked==MotionEvent.ACTION_MOVE)changeLayer{it.copy(x=snap((event.x-r.left)/r.width()),y=snap((event.y-r.top)/r.height()))} else sample.invalidate()
                } else {
                    val middle=ClockBalance.near(event.x,v.width.toFloat())
                    val x=if(middle)50 else (event.x/v.width.coerceAtLeast(1)*100).toInt().coerceIn(10,90)
                    showCentre(v,middle)
                    val y=(event.y/v.height.coerceAtLeast(1)*100).toInt().coerceIn(12,80)
                    prefs.edit().putInt("position_x",x).putInt("position",y).apply();refresh()
                }
            }
            if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL){gesture=false;centred=false;remember();v.performClick();sample.invalidate()}
            true
        }
        val scroller=HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false }
        val toolbar=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        fun button(title:String,action:()->Unit) {
            // [BARU] Compact pill toolbar.
            toolbar.addView(Button(this).apply {
                text=StudioLocale.t(this@StudioEditorActivity,title);isAllCaps=false;textSize=12f
                minWidth=dp(64)
                setPadding(dp(16),0,dp(16),0)
                setOnClickListener{if(LockNotificationService.unlocked(this@StudioEditorActivity))action() else finish()}
            },LinearLayout.LayoutParams(-2,dp(50)).apply{rightMargin=dp(4)})
        }
        // [BARU] Both disabled and enabled slots are always reachable from the toolbar.
        button(if(StudioLocale.ms(this))"Shortcut kiri" else "Left shortcut"){LockShortcutPicker.show(this,true){refresh()}}
        button(if(StudioLocale.ms(this))"Shortcut kanan" else "Right shortcut"){LockShortcutPicker.show(this,false){refresh()}}
        // [BARU] One lock screen layout across all previews.
        button("Jam") {
            val styles=MultiStyleDepthClockView.ClockStyle.gallery()
            AlertDialog.Builder(this).setTitle(this@StudioEditorActivity.getString(R.string.studio_text_169))
                .setSingleChoiceItems(styles.map { StudioLocale.t(this@StudioEditorActivity,it.title) }.toTypedArray(),
                    styles.indexOf(MultiStyleDepthClockView.style(prefs))) { dialog,index ->
                    layerMode=false // [BARU] Resume clock gestures after layer editing.
                    prefs.edit().putString("clock_style",styles[index].name).apply(); refresh(); dialog.dismiss()
                }.setNegativeButton(StudioLocale.t(this@StudioEditorActivity,"Tutup"),null).show()
        }
        button(if(StudioLocale.ms(this))"Bentuk jam" else "Clock shape"){
            val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8))}
            // [BARU] Keep the editor switch in sync with manual Tall resizing.
            val mode=MultiStyleDepthClockView.depthMode(prefs)
            val fitKey=ClockFitPolicy.key(mode) // [BARU] Each mode retains its own automatic choice.
            val auto=android.widget.Switch(this)
            fun control(ms:String,en:String,key:String,lo:Int,hi:Int,default:Int){
                val title=if(StudioLocale.ms(this@StudioEditorActivity))ms else en
                val label=TextView(this).apply{text=title+": "+prefs.getInt(key,default).coerceIn(lo,hi)+if(key=="master_weight")"" else "%"}
                val bar=android.widget.SeekBar(this).apply{max=hi-lo;progress=prefs.getInt(key,default).coerceIn(lo,hi)-lo}
                box.addView(label);box.addView(bar)
                bar.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(b:android.widget.SeekBar?,p:Int,fromUser:Boolean){
                        label.text=title+": "+(p+lo)+if(key=="master_weight")"" else "%"
                        if(fromUser){
                            val edit=prefs.edit().putInt(key,p+lo)
                            ClockFitPolicy.disableForManual(prefs,edit,key)
                            edit.apply()
                            if(ClockFitPolicy.manualGeometry(key))auto.isChecked=false
                            refresh()
                        }
                    }
                    override fun onStartTrackingTouch(b:android.widget.SeekBar?){gesture=true}
                    override fun onStopTrackingTouch(b:android.widget.SeekBar?){gesture=false;remember();sample.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)}
                })
            }
            run {
                // [BARU] Match the dashboard and identify which independent fit switch is being edited.
                auto.text=ClockFitPolicy.label(mode,StudioLocale.ms(this))
                auto.isChecked=prefs.getBoolean(fitKey,true)
                auto.setOnCheckedChangeListener{_,checked->
                    if(checked!=prefs.getBoolean(fitKey,true)){
                        prefs.edit().putBoolean(fitKey,checked).apply()
                        refresh()
                        if(ClockFitPolicy.prepareSceneOnEnable(checked,mode,artwork?.scene!=null))scanScene() // [BARU]
                    }
                }
                box.addView(auto)
            }
            control("Tinggi","Height","clock_stretch",60,600,125)
            control("Lebar","Width","master_width",50,150,100)
            control("Saiz","Size","size",50,150,100) // [BARU] Explicit manual geometry in the editor.
            control("Kedudukan menegak","Vertical position","position",12,80,27)
            control("Kedudukan mendatar","Horizontal position","position_x",10,90,50)
            control("Ketebalan","Weight","master_weight",0,900,0)
            val group=android.widget.RadioGroup(this).apply{orientation=LinearLayout.VERTICAL}
            for(key in ClockMaterials.all){ // [BARU] One list for the editor and the settings.
                val option=android.widget.RadioButton(this).apply{id=View.generateViewId();text=ClockMaterials.label(key,StudioLocale.ms(this@StudioEditorActivity));tag=key}
                group.addView(option);if(prefs.getString("master_material","preset")==key)group.check(option.id)
            }
            group.setOnCheckedChangeListener{g,id->val key=g.findViewById<android.widget.RadioButton>(id)?.tag as? String
                if(key!=null){OpticalGlassControl.select(prefs,key);refresh();sample.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)}}
            box.addView(group)
            val scroll=android.widget.ScrollView(this).apply{addView(box)}
            AlertDialog.Builder(this).setTitle(if(StudioLocale.ms(this))"Bentuk jam" else "Clock shape").setView(scroll)
                .setPositiveButton(android.R.string.ok,null).show()
        }
        // [BARU] One-tap tall portrait preset, then adjust height with the drag handle.
        button("Adaptive Tall"){
            layerMode=false
            prefs.edit().putString("clock_style","SAM_03").putString("depth_mode","ADAPTIVE_TALL").putBoolean("adaptive_auto_height",true)
                .putBoolean("depth",true).putInt("position",12).putInt("position_x",50).putInt("size",100)
                .putInt("master_width",100).putInt("master_weight",200).putInt("clock_stretch",450)
                .putString("master_font","preset").putInt("master_depth",100).apply()
            refresh();if(artwork?.scene==null)scanScene()
        }
        button(if(StudioLocale.ms(this))"Auto kesan pemandangan" else "Auto Scene Depth"){
            val edit=prefs.edit().putBoolean("depth",true).putString("depth_mode","ADAPTIVE_TALL").putBoolean("adaptive_auto_height",true)
            if(!MultiStyleDepthClockView.style(prefs).adjustable)edit.putString("clock_style","SAM_03")
            if(prefs.getInt("clock_stretch",125)<400)edit.putInt("clock_stretch",450).putInt("position",12)
            edit.apply();refresh();scanScene(true)
        }
        button(if(StudioLocale.ms(this))"Sempadan Depth" else "Depth contour"){ScenicDepthMask.configure(this,artwork){refresh()}}
        // [BARU] Mask paint editor; independent of clock shape and depth mode.
        button(if(StudioLocale.ms(this))"Studio Mask Depth" else "Depth Mask Studio"){
            if(!scanningScene)DepthMaskStudio.configure(this,artwork){updated->artwork=updated;refresh()}
        }
        // [BARU] Editable top-gradient portrait with a real image preview.
        button(if(StudioLocale.ms(this))"Studio Potret" else "Portrait Studio"){
            if(!scanningScene)PortraitStudio.configure(this,artwork){updated->artwork=updated;refresh()}
        }
        button(if(StudioLocale.ms(this))"Setiap angka" else "Single digits"){startActivity(Intent(this,DigitEditorActivity::class.java))} // [BARU]
        button("Depth") {
            val modes=MultiStyleDepthClockView.DepthMode.entries
            AlertDialog.Builder(this).setTitle("Depth Effect").setSingleChoiceItems(
                modes.map { StudioLocale.t(this@StudioEditorActivity,it.title) }.toTypedArray(),modes.indexOf(MultiStyleDepthClockView.depthMode(prefs))) { dialog,i ->
                    val selected=modes[i] // [BARU]
                    prefs.edit().putBoolean("depth",true).putString("depth_mode",selected.name).apply();refresh();dialog.dismiss()
                    if(ClockFitPolicy.prepareSceneOnEnable(prefs.getBoolean(ClockFitPolicy.key(selected),true),selected,artwork?.scene!=null))scanScene() // [BARU]
                }.setNegativeButton(StudioLocale.t(this@StudioEditorActivity,"Tutup"),null).show()
        }
        button("Widget") { SmartWidgets.configure(this) { refresh() } }
        button("Tema") {
            val keys=arrayOf("system","dark","light")
            AlertDialog.Builder(this).setTitle(this@StudioEditorActivity.getString(R.string.studio_text_171))
                .setSingleChoiceItems(arrayOf(StudioLocale.t(this@StudioEditorActivity,"System"),StudioLocale.t(this@StudioEditorActivity,"Dark"),StudioLocale.t(this@StudioEditorActivity,"Light")),keys.indexOf(prefs.getString("chrome_theme","system"))) { dialog,i ->
                    prefs.edit().putString("chrome_theme",keys[i]).putString("clock_theme",if(keys[i]=="system")"auto" else keys[i]).apply(); refresh(); dialog.dismiss()
                }.setNegativeButton(StudioLocale.t(this@StudioEditorActivity,"Tutup"),null).show()
        }
        // [BARU] Advanced Tools no longer exposed in the editor.
        // [BARU] Editorial captions are not a separate depth mode.
        button("Editorial text") { MasterClockExtras.textDialog(this) { refresh() } }
        button("Presets") { MasterClockExtras.presetDialog(this) { refresh() } }
        button("GIF") { MasterClockExtras.gifGallery(this) { refresh() } }
        button("Weather") { MasterClockExtras.weatherDialog(this) { refresh() } }
        button("Redo") { step(false) }
        button(if(StudioLocale.ms(this))"Contoh keadaan" else "Preview situation"){PreviewScene.choose(this){sample.previewNotificationCount=PreviewScene.now.cards;refresh()}} // [BARU]
        button(if(StudioLocale.ms(this))"Grid" else "Grid"){prefs.edit().putBoolean("studio_editor_grid",!prefs.getBoolean("studio_editor_grid",false)).apply();sample.invalidate()} // [BARU]
        button("Sound") { StudioSound.configure(this) }
        button("Layers") { layerMode=true;prefs.edit().putString("clock_style","SAM_16").apply()
            if(FreeClockLayers.read(prefs).isEmpty())FreeClockLayers.write(prefs,listOf(FreeClockLayers.Layer("Digital",size=0.75f)))
            selectedLayer=FreeClockLayers.read(prefs).lastIndex;refresh();layerActions()
        }
        button(this@StudioEditorActivity.getString(R.string.studio_text_181)) { layerMode=true;prefs.edit().putString("clock_style","SAM_16").apply()
            AlertDialog.Builder(this).setTitle(this@StudioEditorActivity.getString(R.string.studio_text_181)).setItems(FreeClockLayers.types.map{FreeClockLayers.typeName(it,StudioLocale.ms(this))}.toTypedArray()){_,i->
                val list=FreeClockLayers.read(prefs).toMutableList();if(list.size<24){list.add(FreeClockLayers.Layer(FreeClockLayers.types[i],text=if(i==3)"MY CLOCK" else ""));FreeClockLayers.write(prefs,list);selectedLayer=list.lastIndex;refresh()}
            }.show()
        }
        button("Saiz") {
            val slider=android.widget.SeekBar(this).apply {
                max=100; progress=prefs.getInt("size",100).coerceIn(50,150)-50
            }
            slider.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:android.widget.SeekBar?,progress:Int,fromUser:Boolean) {
                    if(fromUser) { prefs.edit().putInt("size",progress+50).apply(); refresh() }
                }
                override fun onStartTrackingTouch(bar:android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar:android.widget.SeekBar?) {}
            })
            AlertDialog.Builder(this).setTitle(this@StudioEditorActivity.getString(R.string.studio_text_040)).setView(FlowUi.padded(slider)).setPositiveButton(this@StudioEditorActivity.getString(R.string.studio_text_147),null).show()
        }
        scroller.addView(toolbar); root.addView(scroller)
        // Undo and Reset stay in view; the toolbar above them scrolls.
        val footer=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        fun action(title:String,icon:Int,run:()->Unit)=Button(this).apply{
            text=title;isAllCaps=false;textSize=12f;minWidth=0;minimumWidth=0
            setPadding(dp(14),0,dp(16),0);compoundDrawablePadding=dp(6)
            setCompoundDrawablesRelative(FlowUi.icon(context,icon,FlowUi.ink(context),18),null,null,null)
            setOnClickListener{if(LockNotificationService.unlocked(this@StudioEditorActivity))run() else finish()}
        }
        undoButton=action(StudioLocale.t(this,"Undo"),R.drawable.flow_ic_undo){step(true)}
        footer.addView(undoButton,LinearLayout.LayoutParams(-2,dp(48)))
        footer.addView(TextView(this).apply {
            text=this@StudioEditorActivity.getString(R.string.studio_text_173);setPadding(dp(6),0,dp(6),0)
            setTextColor(FlowUi.muted(this@StudioEditorActivity)); textSize=11f; gravity=Gravity.CENTER
        },LinearLayout.LayoutParams(0,-2,1f))
        footer.addView(action("Reset",R.drawable.flow_ic_refresh){askReset()},LinearLayout.LayoutParams(-2,dp(48)))
        root.addView(footer)
        setContentView(root); refresh()
        if(MultiStyleDepthClockView.depthMode(prefs)==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL&&artwork?.scene==null&&artwork!=null)scanScene()
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(WidgetAccess.onPermissions(this,requestCode))refresh()
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(WidgetAccess.onResult(this,requestCode)){refresh();return}
        if(requestCode==MasterClockExtras.GIF_REQUEST&&resultCode==RESULT_OK) MasterClockExtras.importGif(this,data){refresh()}
        if(requestCode==FreeClockLayers.IMAGE_REQUEST&&resultCode==RESULT_OK)FreeClockLayers.importImage(this,data){refresh()}
        if(requestCode==SmartWidgets.PHOTO_REQUEST&&resultCode==RESULT_OK)SmartWidgets.importPhoto(this,data){refresh()}
    }
    // [BARU] Every layer with its state, and everything that can be done to the chosen one.
    private fun layerActions(){
        val ms=StudioLocale.ms(this)
        fun t(malay:String,english:String)=if(ms)malay else english
        val layers=FreeClockLayers.read(prefs)
        val names=layers.mapIndexed{i,l->"${i+1}. "+FreeClockLayers.title(l,ms)+(if(l.hidden)t("  ·  tersembunyi","  ·  hidden") else "")+(if(l.locked)t("  ·  dikunci","  ·  locked") else "")+(if(l.group>0)t("  ·  kumpulan ","  ·  group ")+l.group else "")}
        AlertDialog.Builder(this).setTitle(StudioLocale.t(this,"ClockFace layers"))
            .setItems((names+t("Keluar dari edit lapisan","Exit layer edit")).toTypedArray()){_,i->
                if(i<layers.size){selectedLayer=i;layerMode=true;sample.invalidate();layerMenu()}
                else{layerMode=false;sample.invalidate()}
            }.show()
    }
    private fun layerMenu(){
        val ms=StudioLocale.ms(this)
        fun t(malay:String,english:String)=if(ms)malay else english
        val item=FreeClockLayers.read(prefs).getOrNull(selectedLayer)?:return
        fun save(change:(MutableList<FreeClockLayers.Layer>)->Unit){val list=FreeClockLayers.read(prefs).toMutableList();change(list);FreeClockLayers.write(prefs,list);refresh()}
        fun ask(title:String,now:String,limit:Int,done:(String)->Unit){
            val input=android.widget.EditText(this).apply{setText(now);filters=arrayOf(android.text.InputFilter.LengthFilter(limit))}
            AlertDialog.Builder(this).setTitle(title).setView(FlowUi.padded(input)).setPositiveButton(android.R.string.ok){_,_->done(input.text.toString().trim())}
                .setNegativeButton(android.R.string.cancel,null).show()
        }
        fun swap(step:Int)=save{list->val target=selectedLayer+step;if(selectedLayer in list.indices&&target in list.indices){java.util.Collections.swap(list,selectedLayer,target);selectedLayer=target}}
        val actions=listOfNotNull<Pair<String,()->Unit>>(
            if(item.locked)null else t("Saiz, putaran dan kelegapan","Size, rotation and opacity") to {layerGeometry()},
            if(item.type=="Text")StudioLocale.t(this,"Edit text") to {ask(StudioLocale.t(this,"Layer text"),item.text,80){text->changeLayer{it.copy(text=text)}}} else null,
            if(item.type=="Image")StudioLocale.t(this,"Import image") to {FreeClockLayers.chooseImage(this)} else null,
            t("Warna","Colour") to {layerColour()},
            t("Tukar nama","Rename") to {ask(t("Nama lapisan","Layer name"),item.name,24){name->changeLayer(true){it.copy(name=name)}}},
            (if(item.hidden)t("Tunjukkan","Show") else t("Sembunyikan","Hide")) to {changeLayer(true){it.copy(hidden=!it.hidden)}},
            (if(item.locked)t("Buka kunci","Unlock") else t("Kunci","Lock")) to {changeLayer(true){it.copy(locked=!it.locked)}},
            t("Kumpulan","Group") to {
                AlertDialog.Builder(this).setTitle(t("Lapisan dalam satu kumpulan bergerak bersama","Layers in one group move together"))
                    .setSingleChoiceItems(arrayOf(t("Tiada","None"),"1","2","3","4"),item.group){dialog,i->dialog.dismiss();changeLayer(true){it.copy(group=i)}}
                    .setNegativeButton(android.R.string.cancel,null).show()
            },
            StudioLocale.t(this,"Duplicate") to {save{list->if(list.size<24){list.add(item.copy(x=(item.x+.05f).coerceAtMost(.95f),locked=false));selectedLayer=list.lastIndex}}},
            StudioLocale.t(this,"Move up") to {swap(1)},
            StudioLocale.t(this,"Move down") to {swap(-1)},
            t("Reset lapisan ini","Reset this layer") to {changeLayer(true){FreeClockLayers.Layer(it.type,text=it.text,name=it.name)}},
            if(item.locked)null else StudioLocale.t(this,"Delete") to {save{list->if(selectedLayer in list.indices)list.removeAt(selectedLayer);selectedLayer=list.lastIndex}})
        AlertDialog.Builder(this).setTitle(FreeClockLayers.title(item,ms)).setItems(actions.map{it.first}.toTypedArray()){_,i->actions[i].second()}
            .setNegativeButton(t("Semua lapisan","All layers")){_,_->layerActions()}.show()
    }
    private fun layerGeometry(){
        val ms=StudioLocale.ms(this)
        val item=FreeClockLayers.read(prefs).getOrNull(selectedLayer)?:return
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8))}
        fun bar(title:String,low:Int,high:Int,now:Int,unit:String,change:(Int)->Unit){
            val label=TextView(this).apply{text="$title  $now$unit"}
            box.addView(label)
            box.addView(android.widget.SeekBar(this).apply{max=high-low;progress=now.coerceIn(low,high)-low;contentDescription=title
                setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
                    override fun onProgressChanged(b:android.widget.SeekBar?,p:Int,fromUser:Boolean){label.text="$title  ${p+low}$unit";if(fromUser)change(p+low)}
                    override fun onStartTrackingTouch(b:android.widget.SeekBar?){gesture=true}
                    override fun onStopTrackingTouch(b:android.widget.SeekBar?){gesture=false;remember()}
                })})
        }
        bar(if(ms)"Saiz" else "Size",8,95,(item.size*100).toInt(),"%"){v->changeLayer{it.copy(size=v/100f)}}
        bar(if(ms)"Putaran" else "Rotation",-180,180,item.rotation.toInt(),"°"){v->changeLayer{it.copy(rotation=v.toFloat())}}
        bar(if(ms)"Kelegapan" else "Opacity",10,100,item.opacity,"%"){v->changeLayer{it.copy(opacity=v)}}
        AlertDialog.Builder(this).setTitle(StudioLocale.t(this,"Layer geometry")).setView(box).setPositiveButton(android.R.string.ok,null).show()
    }
    private fun layerColour(){
        val ms=StudioLocale.ms(this)
        val values=listOf(Color.WHITE)+StudioColours.values
        val labels=listOf(if(ms)"Ikut warna jam" else "Same as the clock")+StudioColours.values.map{StudioColours.label(it,ms)}
        val now=FreeClockLayers.read(prefs).getOrNull(selectedLayer)?.color?:return
        AlertDialog.Builder(this).setTitle(if(ms)"Warna" else "Colour").setSingleChoiceItems(labels.toTypedArray(),values.indexOf(now)){dialog,i->dialog.dismiss();changeLayer(true){it.copy(color=values[i])}}
            .setNegativeButton(android.R.string.cancel,null).show()
    }
    // [BARU] Reanalyze existing wallpaper locally without forcing the user to import again.
    private fun scanScene(explicit:Boolean=false){
        val current=artwork?:return
        if(scanningScene)return
        scanningScene=true
        val revision=prefs.getLong("revision",0L)
        val app=applicationContext
        val ms=StudioLocale.ms(this)
        android.widget.Toast.makeText(this,if(ms)"Mengesan pemandangan…" else "Detecting scene…",android.widget.Toast.LENGTH_SHORT).show()
        Thread{
            val result=AutoSceneDepth.analyze(app,current.background,current.foreground)
            runOnUiThread{
                scanningScene=false
                if(isDestroyed||prefs.getLong("revision",0L)!=revision)return@runOnUiThread
                if(result==null){
                    android.widget.Toast.makeText(this,if(ms)"Mask tidak jelas. Cuba Sempadan Depth." else "No reliable scene mask. Try Depth contour.",android.widget.Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val next=PortraitStudio.prepare(current.copy(scene=result.foreground,focus=result.focused,human=result.human),PortraitStudio.settings(prefs))
                // Saving PNGs may take time; keep the work off the UI thread.
                scanningScene=true
                Thread{
                    val ok=runCatching{
                        if(prefs.getLong("revision",0L)!=revision)return@runCatching false
                        DepthStore.save(app,next);true
                    }.getOrDefault(false)
                    runOnUiThread{
                        scanningScene=false
                        if(isDestroyed||!ok||prefs.getLong("revision",0L)!=revision)return@runOnUiThread
                        artwork=next
                        val now=System.currentTimeMillis()
                        val edit=prefs.edit().putLong("revision",now) /* [BARU] Preserve user mode during scan. */.putString("scene_depth_labels",result.labels.joinToString(", ")).putInt("scene_mask_schema",3)
                        if(prefs.getLong("scenic_depth_revision",-1L)==revision)edit.putLong("scenic_depth_revision",now)
                        if(explicit)edit.putBoolean("scenic_depth_use_manual",false)
                        edit.apply();refresh()
                        android.widget.Toast.makeText(this,result.labels.joinToString(", ").ifBlank{if(ms)"Pemandangan dikesan" else "Scene detected"},android.widget.Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        }.start()
    }
    private fun refresh() {
        if(!gesture)remember(merge=true)
        caption.text=MultiStyleDepthClockView.style(prefs).title+"  /  "+MultiStyleDepthClockView.depthMode(prefs).title+"  /  One UI" // [BARU]
        sample.invalidate()
    }
    @Deprecated("Deprecated in Java")
    override fun onRetainNonConfigurationInstance():Any?=if(::history.isInitialized)history else null
    // Some dialogs save without telling the editor; closing one brings the focus back here.
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus&&::undoButton.isInitialized&&!isFinishing)refresh()
    }
    override fun onResume() {
        super.onResume()
        applyScreenshotPolicy()
        if(!LockNotificationService.unlocked(this)){finish();return}
        if(focusMode!=FocusModes.activeId(prefs)){ // Changed from Quick Settings: another wallpaper and look.
            history=EditorHistory(EditorSettings.read(prefs))
            recreate();return
        }
        // [BARU] Returning from system access settings also refreshes live data.
        WidgetAutoData.refreshFromStudio(this)
        refresh() // [BARU] Refresh caption after returning from all subsidiary settings.
    }
}

internal fun openStudioEditor(context: Context) {
    if(!LockNotificationService.unlocked(context)) return
    context.startActivity(Intent(context,StudioEditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
