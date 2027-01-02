package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.*
import kotlin.math.*

// [BARU] Live widget previews with explicit readiness; no invented measurements.
internal object StudioExampleData {
    // [BARU] Widget gallery uses the actual source, or an explicit unavailable state.
    // Real user content is only previewed while Android reports the device unlocked.
    fun info(c:Context,id:String):SmartWidgets.Info {
        val title=StudioLocale.t(c,SmartWidgets.kinds.firstOrNull{it.id==id}?.title?:id)
        val missing=SmartWidgets.readiness(c,id)
        if(missing!=null)return SmartWidgets.Info(title,if(StudioLocale.ms(c))"Belum tersedia" else "Not ready",missing)
        return SmartWidgets.info(c,id)
    }
}
// Actual card renderer, isolated from live data and input. A sample is scaled as
// a complete card so that the real corner radius, typography and shape are visible.
internal class StudioWidgetExample(context:Context,private val id:String,private val artwork:()->Bitmap?):View(context){
    private val renderer=SmartWidgetRenderer(context,PremiumCardMaterial(context))
    var materialOverride:String?=null
    var shapeOverride:String?=null
    init{contentDescription=StudioLocale.t(context,SmartWidgets.kinds.firstOrNull{it.id==id}?.title?:id)+" • "+StudioLocale.t(context,"Live preview")}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val d=resources.displayMetrics.density
        // [BARU] Fit the actual compact tile instead of shrinking it in a large empty canvas.
        val wide=id in listOf("music","focus","glass_rect","glass_inline")
        val look=if(materialOverride==null&&shapeOverride==null)WidgetLook.current(context) else WidgetLook.CLASSIC
        // A drawn tile fills its preview: one or two tiles and the lock screen's side margins.
        val drawn=look!=WidgetLook.CLASSIC&&id!="music"
        val w=(if(drawn)194f else if(wide)340f else 150f)*d;val h=(if(drawn)88f else if(id=="music")164f else if(wide)116f else 80f)*d
        val scale=min(width/w,height/h)
        if(scale<=0f)return
        canvas.save();canvas.translate((width-w*scale)/2f,(height-h*scale)/2f);canvas.scale(scale,scale)
        renderer.draw(canvas,w,h,h,artwork(),false,id,4f*d,materialOverride,shapeOverride)
        canvas.restore()
        if(isShown&&context.getSystemService(android.os.PowerManager::class.java).isInteractive)postInvalidateDelayed(2000L)
    }
    override fun onDetachedFromWindow(){renderer.stop();super.onDetachedFromWindow()}
}
// [BARU] Use the actual display pixel size: density-based widgets, depth
// geometry and wallpaper crop must not be computed on an invented 360dp phone.
@Suppress("DEPRECATION")
internal fun studioScreenSize(context:Context):android.graphics.Point{
    val size=android.graphics.Point()
    context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealSize(size)
    if(size.x<=0||size.y<=0)size.set(context.resources.displayMetrics.widthPixels.coerceAtLeast(1),context.resources.displayMetrics.heightPixels.coerceAtLeast(1))
    return size
}

// [BARU] Measure the editable surface at real display dimensions and scale the
// complete surface as a unit. Android transforms touch events into child space.
internal class StudioScreenFrame(context:Context):android.view.ViewGroup(context){
    override fun generateDefaultLayoutParams()=LayoutParams(LayoutParams.WRAP_CONTENT,LayoutParams.WRAP_CONTENT)
    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
        val w=View.MeasureSpec.getSize(widthMeasureSpec)
        val h=View.MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w,h)
        val screen=studioScreenSize(context)
        getChildAt(0)?.measure(View.MeasureSpec.makeMeasureSpec(screen.x,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screen.y,View.MeasureSpec.EXACTLY))
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        val child=getChildAt(0)?:return
        val fit=ScreenMotionPolicy.fit(child.measuredWidth,child.measuredHeight,width,height)?:return
        val left=fit.left.roundToInt();val top=fit.top.roundToInt()
        child.layout(left,top,left+child.measuredWidth,top+child.measuredHeight)
        child.pivotX=0f;child.pivotY=0f;child.scaleX=fit.scale;child.scaleY=fit.scale
    }
}

// Real clock and wallpaper renderer. Sample notification chrome is synthetic;
// widget previews use authorized live data without acting on it.
internal class StudioScreenPreview(context:Context,private val artwork:()->DepthStore.Layers?):View(context){
    private val clock=DepthRenderer()
    private val material=PremiumCardMaterial(context)
    private val notificationOptics=OpticalBackdrop() // [BARU] Shared frosted notification surface.
    private val widgets=SmartWidgetRenderer(context,material)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    var mode=0
    var exampleId:String?=null
    private val keyguard=context.getSystemService(android.app.KeyguardManager::class.java)
    private var skipped=false
    override fun onWindowVisibilityChanged(visibility:Int){super.onWindowVisibilityChanged(visibility);if(skipped&&visibility==VISIBLE)invalidate()}
    override fun invalidate(){if(!ColdStart.holds(this))super.invalidate()}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        // Android can open the Studio again below the lock screen, where drawing it only delays the lock screen.
        skipped=keyguard.isKeyguardLocked
        if(skipped){if(windowVisibility==VISIBLE)postInvalidateDelayed(500L);return}
        val d=resources.displayMetrics.density
        val screen=studioScreenSize(context)
        val w=screen.x.toFloat();val h=screen.y.toFloat()
        val fit=ScreenMotionPolicy.fit(screen.x,screen.y,width,height)?:return
        val scale=fit.scale
        val p=DepthStore.prefs(context);val layers=artwork()
        fun onScreen(canvas:Canvas,draw:()->Unit){
            canvas.save();canvas.translate((width-w*scale)/2f,(height-h*scale)/2f);canvas.scale(scale,scale);canvas.clipRect(0f,0f,w,h)
            draw()
            canvas.restore()
        }
        ColdStart.draw(canvas,this,layers,{to->onScreen(to){drawClock(to,layers,w,h)}},{to,parts->if(parts>=ColdStartPolicy.WIDGETS)onScreen(to){drawControls(to,layers,w,h,d,p)}})
    }
    private fun drawClock(canvas:Canvas,layers:DepthStore.Layers?,w:Float,h:Float){
        clock.render(canvas,context,layers,w.toInt(),h.toInt(),animateClock=false,notificationCountOverride=PreviewScene.now.cards) // [BARU]
    }
    private fun drawControls(canvas:Canvas,layers:DepthStore.Layers?,w:Float,h:Float,d:Float,p:android.content.SharedPreferences){
        val layout=LockLayout.current(context) // [BARU] Preview reflects the selected visual profile.
        val authY=h*FingerprintLocation.y(context)
        val selected=StudioV16.widgetIds(context,SmartWidgets.selected(context)) // [BARU] Reflect locked private widget visibility.
        val examples=if(mode==5&&exampleId!=null)listOfNotNull(exampleId) else selected
        // One example is shown on its own below the clock.
        val plan=(clock.widgetArrangement?:WidgetPlacement.base(context,w,h)).takeIf{layout==LockLayout.ORBIT&&examples==selected&&mode!=3}
        val end=(if(layout==LockLayout.ORBIT)layout.accessoryBottom(h,authY,d,StudioV16.clearance(context),p.getBoolean("now_bar",true)) else h*.74f)-(plan?.lift?:0f)
        val standardTop=FreeClockLayers.accessoryTop(context,w,h,end,p.getBoolean("glass_notifications",true),PreviewScene.now.cards) // [BARU]
        val inkBottom=clock.accessoryClockBottom() // [BARU] Match the live Magazine's real ink.
        val actualTop=if(layout==LockLayout.ORBIT&&p.getBoolean("smart_layout",true)&&inkBottom!=null)
            max(h*.095f,inkBottom) else standardTop
        val top=actualTop+layout.accessoryGapDp*d // [BARU] Same fitted-clock policy as live chrome.
        var widgetBottom=0f
        if(layout==LockLayout.ORBIT){
            // [BARU] One bounded allocation in both editor and dashboard preview.
            val enabled=p.getBoolean("glass_notifications",true)
            val dots=StudioV16.dots(context) // [BARU] Same compact mode as runtime.
            val transparent=NotificationStyle.transparent(context)
            val reserved=layout.widgetLimit(end,d,enabled,dots,transparent,PreviewScene.now.cards,NotificationStyle.current(context)) // [BARU] Match live three-card reservation.
            // Live keeps the widget rows whole and lets the cards fold, so the preview does too.
            val rows=CompactWidgetPolicy.rowBudgetDp(SmartWidgets.spaceCount(context,plan?.middle?:examples),WidgetLook.chosen(context)!=WidgetLook.CLASSIC)
            val limit=max(reserved,min(top+rows*d,end-(if(enabled)56f*d else 0f)))
            if(examples.isNotEmpty()&&mode!=3)
                widgetBottom=widgets.draw(canvas,w,h,limit,layers?.background,false,sampleTop=top,sampleIds=examples,arrangement=plan)
            if(enabled&&PreviewScene.now.cards>0){ // [BARU] Same stack and overflow count as the editor/live chrome.
                if(dots)layout.sampleNotificationTop(top-layout.accessoryGapDp*d,widgetBottom,end,d,true,transparent)?.let{y->OrbitChromePreview.dots(canvas,w,y,d,paint)}
                else IosNotificationCard.drawSampleStack(context,canvas,layout.sideMarginDp*d,w-layout.sideMarginDp*d,max(top-layout.accessoryGapDp*d,widgetBottom)+layout.accessoryGapDp*d,end,transparent,notificationOptics,layers?.background,w,h,NotificationFold.headBottom(context,layers,w,h)) // [BARU]
            }
            OrbitChromePreview.shortcuts(context,canvas,w,h,paint,layers?.background)
            widgets.previewBar(canvas,w,h,authY,layers?.background) // [BARU]
        }else{
            if(examples.isNotEmpty()&&mode!=3)widgetBottom=widgets.draw(canvas,w,h,end-86*d,layers?.background,false,sampleTop=top,sampleIds=examples)
            if(p.getBoolean("glass_notifications",true)){
                NotificationFrost.backdrop(context,layers?.background,w,h)
                val y=max(top,widgetBottom+8*d).coerceAtLeast(end-116*d)
                if(end-y>=70*d){
                    val r=RectF(16*d,y,w-16*d,end)
                    // Same card painter as live; no private message.
                    IosNotificationCard.draw(context,canvas,r,"WhatsApp · "+StudioLocale.t(context,"Sample"),
                        "Aiman",StudioLocale.t(context,"Example message • not a real notification"),"2m",null,
                        if(StudioLocale.ms(context))"Baca lanjut  ›" else "Read more  ›",drawSurface=!NotificationStyle.transparent(context),
                        optics=notificationOptics,wallpaper=layers?.background,screenW=w,screenH=h) // [BARU]
                }
            }
        }
        paint.reset();paint.isAntiAlias=true;paint.color=0xe6ffffff.toInt()
        val barHalf=if(layout==LockLayout.ORBIT)25*d else 49*d // [BARU] Match actual chrome.
        canvas.drawRoundRect(RectF(w/2-barHalf,h-13*d,w/2+barHalf,h-9*d),3*d,3*d,paint)
    }
    override fun onDetachedFromWindow(){clock.release();widgets.stop();super.onDetachedFromWindow()} // [BARU]
}
// [BARU] Visual picker; changing preview does not write preferences until the user chooses.
internal fun chooseWidgetAppearance(a:Activity,id:String,shape:Boolean,changed:()->Unit){
    val values=if(shape)SmartWidgets.shapesFor(id) else SmartWidgets.materials
    val key=if(shape)"smart_shape_$id" else "smart_material_$id"
    val p=DepthStore.prefs(a)
    val scroll=ScrollView(a);val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(16,8,16,8)};scroll.addView(root)
    val dialog=AlertDialog.Builder(a).setTitle(StudioLocale.t(a,if(shape)"Shape" else "Material")).setView(scroll).setNegativeButton(android.R.string.cancel,null).create()
    val bg=DepthStore.load(a)?.background
    for(value in values){
        val sample=StudioWidgetExample(a,id){bg}.apply{if(shape)shapeOverride=value else materialOverride=value}
        root.addView(sample,LinearLayout.LayoutParams(-1,(112*a.resources.displayMetrics.density).toInt()))
        root.addView(Button(a).apply{isAllCaps=false;text=StudioLocale.t(a,value);setOnClickListener{p.edit().putString(key,value).apply();changed();dialog.dismiss()}})
    }
    dialog.show()
}
