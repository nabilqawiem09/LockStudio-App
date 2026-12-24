package com.lockstudio.depth

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.roundToInt

// [BARU] Non-destructive portrait pipeline: all blur work happens off the rendering thread.
internal object PortraitStudio {
    data class Settings(val enabled:Boolean=true,val strength:Int=55,val height:Int=45,
                        val smooth:Int=70,val protect:Boolean=true,val auto:Boolean=true,
                        val spatial:Boolean=false,val smartPreset:Boolean=false,val autoDepth:Boolean=false)
    fun settings(p:SharedPreferences)=Settings(
        p.getBoolean("portrait_enabled",false),
        p.getInt("portrait_strength",55).coerceIn(0,100),
        p.getInt("portrait_height",45).coerceIn(10,90),
        p.getInt("portrait_smooth",70).coerceIn(0,100),
        p.getBoolean("portrait_protect",true),p.getBoolean("portrait_auto",true),
        p.getBoolean("portrait_spatial",false),p.getBoolean("portrait_smart_preset",false),p.getBoolean("portrait_auto_depth",false))

    fun write(e:SharedPreferences.Editor,s:Settings)=e
        .putBoolean("portrait_enabled",s.enabled).putInt("portrait_strength",s.strength)
        .putInt("portrait_height",s.height).putInt("portrait_smooth",s.smooth)
        .putBoolean("portrait_protect",s.protect).putBoolean("portrait_auto",s.auto)
        .putBoolean("portrait_spatial",s.spatial).putBoolean("portrait_smart_preset",s.smartPreset)
        .putBoolean("portrait_auto_depth",s.autoDepth)

    // [BARU] Automatic preset respects all independently chosen effect switches.
    fun suggested(s:Settings,kind:String)=when(kind){
        "baby"->s.copy(strength=28,height=35,smooth=90,protect=true)
        "person"->s.copy(strength=70,height=50,smooth=80,protect=true)
        "animal"->s.copy(strength=48,height=40,smooth=85,protect=true)
        "object"->s.copy(strength=85,height=55,smooth=70,protect=true)
        "building","tree","landscape"->s.copy(strength=35,height=35,smooth=85,protect=true)
        else->s
    }
    fun applyDepth(e:SharedPreferences.Editor,s:Settings,layers:DepthStore.Layers,kind:String):Boolean{
        // [BARU] Tell the importer whether this edit switches to Adaptive Tall.
        if(!s.autoDepth||SubjectContour.from(layers.scene?:layers.foreground)==null)return false
        e.putBoolean("depth",true).putString("depth_mode","ADAPTIVE_TALL")
        if(kind in setOf("landscape","tree","building")){
            e.putString("clock_style","IOS_13").putInt("clock_stretch",450)
                .putInt("position",12).putInt("position_x",50)
        }
        return true // [BARU]
    }

    private fun smaller(source:Bitmap,maxEdge:Int):Bitmap{
        val scale=minOf(1f,maxEdge.toFloat()/max(source.width,source.height))
        return Bitmap.createScaledBitmap(source,max(1,(source.width*scale).roundToInt()),
            max(1,(source.height*scale).roundToInt()),true)
    }

    // [BARU] Two separable sliding-window box passes, repeated for a softer blur.
    // Runtime is linear in pixel count, even at maximum blur strength.
    private fun box(input:IntArray,out:IntArray,w:Int,h:Int,r:Int,horizontal:Boolean){
        val lines=if(horizontal)h else w
        val length=if(horizontal)w else h
        val stride=if(horizontal)1 else w
        val n=2*r+1
        for(line in 0 until lines){
            val base=if(horizontal)line*w else line
            var red=0;var green=0;var blue=0
            for(k in -r..r){
                val p=input[base+k.coerceIn(0,length-1)*stride]
                red+=Color.red(p);green+=Color.green(p);blue+=Color.blue(p)
            }
            for(i in 0 until length){
                out[base+i*stride]=Color.rgb(red/n,green/n,blue/n)
                val remove=input[base+(i-r).coerceIn(0,length-1)*stride]
                val add=input[base+(i+r+1).coerceIn(0,length-1)*stride]
                red+=Color.red(add)-Color.red(remove)
                green+=Color.green(add)-Color.green(remove)
                blue+=Color.blue(add)-Color.blue(remove)
            }
        }
    }

    private fun effectiveHeight(foreground:Bitmap,s:Settings):Int{
        if(!s.auto)return s.height
        val contour=SubjectContour.from(foreground)?:return s.height
        val aspect=foreground.width.toFloat()/foreground.height
        val tops=(1..9).mapNotNull{contour.heightAt(it/10f,aspect)}.sorted()
        // Use a conservative lower quantile of the detected silhouette, not a guessed face.
        val top=tops.getOrNull(tops.size/4)?:return s.height
        return ((top*100+18).roundToInt()+(s.height-45)).coerceIn(15,80)
    }

    // [BARU] Portrait protection is independent from the clock-depth mask.
    // Union available person/animal and instance mattes; never use the scenic
    // mask or an edited clock-only mask as proof of a person's silhouette.
    private data class Protection(val mask:Bitmap,val firstSubject:Float?)
    private fun protection(layers:DepthStore.Layers):Protection{
        val bg=layers.background
        val scale=minOf(1f,512f/max(bg.width,bg.height))
        val w=max(1,(bg.width*scale).roundToInt());val h=max(1,(bg.height*scale).roundToInt())
        val alpha=IntArray(w*h)
        val pixels=IntArray(w*h)
        for(src in listOfNotNull(layers.foreground,layers.focus,layers.human).distinct()){
            if(src.isRecycled)continue
            val proxy=Bitmap.createScaledBitmap(src,w,h,true)
            try{proxy.getPixels(pixels,0,w,0,0,w,h)}
            finally{if(proxy!==src)proxy.recycle()}
            // An essentially opaque matte is not a valid foreground detector.
            if(pixels.count{Color.alpha(it)>128}>pixels.size*.96f)continue
            for(i in alpha.indices)alpha[i]=max(alpha[i],Color.alpha(pixels[i]))
        }
        // Detect the earliest sustained silhouette, rather than an average of
        // multiple people's head positions. A few isolated specks cannot set it.
        val rowThreshold=max(2,(w*.009f).roundToInt())
        var run=0
        var first:Float?=null
        for(y in 0 until h){
            var count=0
            for(x in 0 until w)if(alpha[y*w+x]>=72)count++
            run=if(count>=rowThreshold)run+1 else 0
            if(run>=3){first=(y-2).toFloat()/max(1,h-1);break}
        }
        // Close enclosed holes in the union (e.g. eyes or patches in clothing).
        val outside=BooleanArray(alpha.size)
        val queue=IntArray(alpha.size)
        var read=0;var tail=0
        fun seed(i:Int){if(!outside[i]&&alpha[i]<96){outside[i]=true;queue[tail++]=i}}
        for(x in 0 until w){seed(x);seed((h-1)*w+x)}
        for(y in 0 until h){seed(y*w);seed(y*w+w-1)}
        while(read<tail){
            val i=queue[read++];val x=i%w;val y=i/w
            if(x>0)seed(i-1);if(x+1<w)seed(i+1)
            if(y>0)seed(i-w);if(y+1<h)seed(i+w)
        }
        val filled=IntArray(alpha.size){i->if(!outside[i])255 else alpha[i]}
        // A small protected margin around hair, hands and anti-aliased edges,
        // followed by a soft falloff. Keep the original RGB, not matte RGB.
        val radius=max(2,(max(w,h)*.018f).roundToInt()).coerceAtMost(10)
        val horizontal=IntArray(alpha.size)
        for(y in 0 until h)for(x in 0 until w){
            var peak=0
            for(dx in -radius..radius){
                val v=filled[y*w+(x+dx).coerceIn(0,w-1)]
                peak=max(peak,(v*(1f-kotlin.math.abs(dx).toFloat()/(radius+1))).roundToInt())
            }
            horizontal[y*w+x]=peak
        }
        for(y in 0 until h)for(x in 0 until w){
            var peak=0
            for(dy in -radius..radius){
                val v=horizontal[(y+dy).coerceIn(0,h-1)*w+x]
                peak=max(peak,(v*(1f-kotlin.math.abs(dy).toFloat()/(radius+1))).roundToInt())
            }
            val a=peak.coerceIn(0,255)
            pixels[y*w+x]=(a shl 24) or 0x00ffffff
        }
        return Protection(Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888),first)
    }

    private fun protectedCompose(layers:DepthStore.Layers,s:Settings):Bitmap{
        val subject=layers.focus?:layers.foreground
        if(!s.protect)return compose(layers.background,subject,s)
        val protection=protection(layers)
        return try{compose(layers.background,subject,s,protection)}
        finally{protection.mask.recycle()}
    }

    // [BARU] Safe Auto Portrait keeps the original sharp subject on one
    // composited photo. Spatial remains selectable in manual portrait mode.
    fun safeFlatPortrait(s:Settings)=s.enabled&&s.protect&&s.auto
    fun prepare(layers:DepthStore.Layers,s:Settings):DepthStore.Layers{
        val subject=layers.focus?:layers.foreground
        val portrait=if(s.enabled&&s.strength>0)protectedCompose(layers,s) else null
        val spatial=if(s.spatial&&(!s.enabled||s.protect)&&!safeFlatPortrait(s))
            runCatching{SmartPortrait.spatialBackground(portrait?:layers.background,subject)}.getOrNull() else null
        return layers.copy(portrait=portrait,spatial=spatial)
    }

    // [BARU] Variable-radius blur: each row gets its own smoothly changing
    // radius rather than mixing a heavily blurred image with a sharp image.
    // Prefix sums keep both passes O(width*height), independent of blur radius.
    private fun gradientPass(input:IntArray,out:IntArray,w:Int,h:Int,radii:FloatArray,horizontal:Boolean){
        val length=if(horizontal)w else h
        val lines=if(horizontal)h else w
        val stride=if(horizontal)1 else w
        val red=IntArray(length+1);val green=IntArray(length+1);val blue=IntArray(length+1)
        for(line in 0 until lines){
            val base=if(horizontal)line*w else line
            red[0]=0;green[0]=0;blue[0]=0
            for(i in 0 until length){
                val c=input[base+i*stride]
                red[i+1]=red[i]+Color.red(c);green[i+1]=green[i]+Color.green(c);blue[i+1]=blue[i]+Color.blue(c)
            }
            for(i in 0 until length){
                val radius=radii[if(horizontal)line else i]
                val r=radius.toInt();val frac=radius-r
                val lo=(i-r).coerceAtLeast(0);val hi=(i+r+1).coerceAtMost(length)
                val lo2=(i-r-1).coerceAtLeast(0);val hi2=(i+r+2).coerceAtMost(length)
                val n=hi-lo
                val n2=hi2-lo2
                fun channel(prefix:IntArray):Int{
                    val a=(prefix[hi]-prefix[lo]).toFloat()/n
                    val b=(prefix[hi2]-prefix[lo2]).toFloat()/n2
                    return (a+(b-a)*frac).roundToInt().coerceIn(0,255)
                }
                out[base+i*stride]=if(radius==0f)input[base+i*stride] else
                    Color.rgb(channel(red),channel(green),channel(blue))
            }
        }
    }

    private fun compose(background:Bitmap,foreground:Bitmap,s:Settings,protection:Protection?=null):Bitmap{
        val w=background.width;val h=background.height
        val a=IntArray(w*h);val b=IntArray(w*h)
        background.getPixels(a,0,w,0,0,w,h)
        val desired=effectiveHeight(foreground,s)/100f
        // [BARU] In automatic protected mode never blur through the earliest
        // detected head/subject band. If no usable mask exists, leave the photo
        // sharp rather than guessing where a face is. Manual mode retains its
        // original height control and still uses the stronger protection mask.
        val height=if(s.auto&&s.protect&&protection!=null)
            minOf(desired,((protection.firstSubject?:0f)-.025f).coerceAtLeast(0f)) else desired
        if(height<=0f)return background.copy(Bitmap.Config.ARGB_8888,false)
            ?:throw IllegalStateException("Portrait allocation failed")
        // At default settings the fade spans almost the entire blur region.
        // Even the least-smooth setting retains a broad, soft transition.
        val feather=(0.58f+0.42f*s.smooth/100f)*height
        val maxRadius=max(w,h)*0.045f*(s.strength/100f)
        val radii=FloatArray(h){y->
            val normalized=y.toFloat()/max(1,h-1)
            val t=((height-normalized)/feather).coerceIn(0f,1f)
            maxRadius*t*t*(3f-2f*t)
        }
        // Two variable-radius passes produce progressively softer optical blur.
        // Rows with radius zero copy their exact original pixels.
        repeat(2){gradientPass(a,b,w,h,radii,true);gradientPass(b,a,w,h,radii,false)}
        val result=Bitmap.createBitmap(a,w,h,Bitmap.Config.ARGB_8888)
        // createBitmap(colors...) is immutable on Android; draw on a mutable copy.
        val mutable=result.copy(Bitmap.Config.ARGB_8888,true)?:throw IllegalStateException("Portrait allocation failed")
        result.recycle()
        if(s.protect){
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if(protection==null)Canvas(mutable).drawBitmap(foreground,null,Rect(0,0,w,h),paint)
            else{
                // [BARU] Restore exact original photo colors and texture using
                // the combined alpha mask. No hard seam or blurry matte RGB.
                val cv=Canvas(mutable)
                val saved=cv.saveLayer(0f,0f,w.toFloat(),h.toFloat(),null)
                cv.drawBitmap(background,0f,0f,paint)
                paint.xfermode=android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                cv.drawBitmap(protection.mask,null,Rect(0,0,w,h),paint)
                paint.xfermode=null;cv.restoreToCount(saved)
            }
        }
        mutable.prepareToDraw()
        return mutable
    }

    fun configure(a:Activity,layers:DepthStore.Layers?,changed:(DepthStore.Layers)->Unit){
        val ms=StudioLocale.ms(a)
        fun t(m:String,e:String)=if(ms)m else e
        fun toast(m:String,e:String)=Toast.makeText(a,t(m,e),Toast.LENGTH_LONG).show()
        if(layers==null){toast("Pilih wallpaper dahulu.","Choose a wallpaper first.");return}
        if(!LockNotificationService.unlocked(a))return
        val p=DepthStore.prefs(a)
        val revision=p.getLong("revision",0L)
        val saved=settings(p)
        var draft=if(saved.enabled)saved else saved.copy(enabled=true)
        var analysis=SmartPortrait.read(p)
        var analyzing=false
        val density=a.resources.displayMetrics.density
        fun dp(v:Int)=(v*density).roundToInt()
        // [BARU] Premium, responsive editor with a fixed header and save bar.
        // Use the system's light/dark preference; no real-time backdrop blur on the UI.
        val dark=(a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)!=Configuration.UI_MODE_NIGHT_NO
        val page=if(dark)0xff0c1017.toInt() else 0xfff5f5f7.toInt()
        val surface=if(dark)0xff171d27.toInt() else Color.WHITE
        val raised=if(dark)0xff252d39.toInt() else 0xffeceef2.toInt()
        val border=if(dark)0xff303947.toInt() else 0xffdfe2e8.toInt()
        val ink=if(dark)0xfff5f3ee.toInt() else 0xff20242b.toInt()
        val muted=if(dark)0xffafb8c6.toInt() else 0xff636b78.toInt()
        val gold=if(dark)0xffdfc393.toInt() else 0xff87602d.toInt()
        val goldFill=0xffdfc393.toInt()
        val onGold=0xff211b13.toInt()
        fun shape(fill:Int,r:Int=18,stroke:Int=0):GradientDrawable=GradientDrawable().apply{
            setColor(fill);cornerRadius=dp(r).toFloat()
            if(stroke!=0)setStroke(dp(1),stroke)
        }
        fun ripple(fill:Int,r:Int=14,stroke:Int=0)=RippleDrawable(
            ColorStateList.valueOf(0x28ffffff),shape(fill,r,stroke),null)
        fun text(value:String,size:Float,color:Int=ink,bold:Boolean=false)=TextView(a).apply{
            text=value;textSize=size;setTextColor(color)
            typeface=Typeface.create(if(bold)"sans-serif-medium" else "sans-serif",Typeface.NORMAL)
            includeFontPadding=false
        }
        fun action(value:String,primary:Boolean=false)=Button(a).apply{
            text=value;isAllCaps=false;textSize=13f;setTextColor(if(primary)onGold else ink)
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            minHeight=dp(48);minimumHeight=dp(48);minWidth=0;minimumWidth=0
            stateListAnimator=null;setPadding(dp(8),dp(9),dp(8),dp(9))
            background=ripple(if(primary)goldFill else raised,15,if(primary)0 else border)
        }
        val shell=LinearLayout(a).apply{
            orientation=LinearLayout.VERTICAL;background=shape(page,26,border)
            clipToOutline=true
        }
        val header=LinearLayout(a).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(18),dp(16),dp(12),dp(14))
        }
        val heading=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
        heading.addView(text(t("STUDIO  /  WALLPAPER","STUDIO  /  WALLPAPER"),10f,gold,true).apply{letterSpacing=.12f})
        heading.addView(text(t("Studio Potret","Portrait Studio"),23f,ink,true),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5)})
        header.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        val cancelTop=action("×").apply{textSize=24f;contentDescription=a.getString(android.R.string.cancel)}
        header.addView(cancelTop,LinearLayout.LayoutParams(dp(48),dp(48)))
        shell.addView(header)
        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),0,dp(14),dp(20))}
        val scroll=ScrollView(a).apply{
            isFillViewport=true;isVerticalScrollBarEnabled=false;clipToPadding=false
            addView(root,FrameLayout.LayoutParams(-1,-2))
        }
        shell.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        fun card(title:String,subtitle:String):LinearLayout{
            val section=LinearLayout(a).apply{
                orientation=LinearLayout.VERTICAL;background=shape(surface,20,border)
                setPadding(dp(14),dp(15),dp(14),dp(12))
            }
            section.addView(text(title,15f,ink,true))
            section.addView(text(subtitle,12f,muted),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5);bottomMargin=dp(10)})
            root.addView(section,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
            return section
        }
        fun rule(parent:LinearLayout){
            parent.addView(View(a).apply{setBackgroundColor(border)},LinearLayout.LayoutParams(-1,dp(1)))
        }
        val photoCard=card(t("Pratonton","Preview"),t("Lihat efek sebelum simpan","See the effect before applying"))
        val imageFrame=FrameLayout(a).apply{background=shape(0xff080a0e.toInt(),16);clipToOutline=true}
        val preview=ImageView(a).apply{
            scaleType=ImageView.ScaleType.FIT_CENTER
            setImageBitmap(layers.portrait?:layers.background)
            contentDescription=t("Pratonton potret","Portrait preview")
        }
        val previewHeight=(a.resources.displayMetrics.heightPixels/density*.31f).roundToInt().coerceIn(180,320)
        imageFrame.addView(preview,FrameLayout.LayoutParams(-1,-1))
        photoCard.addView(imageFrame,LinearLayout.LayoutParams(-1,dp(previewHeight)))
        val status=text(t("Pratonton wallpaper","Wallpaper preview"),12f,muted)
        photoCard.addView(status,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        val compare=action(t("Lihat asal","View original"))
        photoCard.addView(compare,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        val aiCard=card(t("Analisis pintar","Smart analysis"),t("Cadangan berdasarkan foto","Recommendations based on your photo"))
        val detected=text("",15f,ink,true)
        aiCard.addView(detected)
        val detectedDetail=text("",12f,muted)
        aiCard.addView(detectedDetail,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5);bottomMargin=dp(9)})
        fun showDetection(){
            detected.text=SmartPortrait.name(analysis.kind,ms)+"  •  "+SmartPortrait.presetName(analysis.kind)
            detectedDetail.text=if(analysis.labels.isNotBlank())t("Label AI: ","AI labels: ")+analysis.labels else t("Analisis foto untuk mendapatkan cadangan.","Analyze the photo for suggestions.")
        }
        showDetection()
        val executor=Executors.newSingleThreadExecutor()
        var previewJob:Future<*>?=null
        var previewGeneration=0
        var closed=false
        var saving=false
        val handler=Handler(Looper.getMainLooper())
        var shown:Bitmap?=null
        var originalVisible=false
        // [BARU] Original/processed comparison never changes draft settings.
        fun updatePhoto(){
            preview.setImageBitmap(if(originalVisible)layers.background else shown?:layers.portrait?:layers.background)
            compare.text=if(originalVisible)t("Lihat efek","View effect") else t("Lihat asal","View original")
        }
        compare.setOnClickListener{
            if(!saving){originalVisible=!originalVisible;updatePhoto()}
        }
        fun requestPreview(){
            val ticket=++previewGeneration
            val cfg=draft
            previewJob?.cancel(false)
            status.text=t("Memproses pratonton…","Preparing preview…")
            previewJob=executor.submit{
                val result=runCatching{
                    val bg=smaller(layers.background,480)
                    // [BARU] Preview and saved portrait use the identical protection policy.
                    val sources=listOfNotNull(layers.foreground,layers.focus,layers.human).distinct()
                    val scaled=sources.associateWith{Bitmap.createScaledBitmap(it,bg.width,bg.height,true)}
                    try{
                        val small=layers.copy(background=bg,foreground=scaled.getValue(layers.foreground),
                            focus=layers.focus?.let{scaled[it]},human=layers.human?.let{scaled[it]},portrait=null,spatial=null)
                        if(cfg.enabled&&cfg.strength>0)protectedCompose(small,cfg)
                        else bg.copy(Bitmap.Config.ARGB_8888,false)
                    }finally{
                        if(bg!==layers.background)bg.recycle()
                        scaled.forEach{(src,proxy)->if(src!==proxy)proxy.recycle()}
                    }
                }.getOrNull()
                handler.post{
                    if(closed||ticket!=previewGeneration||a.isDestroyed){result?.recycle();return@post}
                    if(result!=null){
                        // Let the old preview be collected after the display list releases it.
                        shown=result;updatePhoto()
                        status.text=if(cfg.enabled)if(cfg.auto&&cfg.protect)t("Auto • utamakan subjek tajam","Auto • subject sharpness first") else t("Kabur atas • bawah kekal jelas","Top blur • lower image stays clear")
                            else t("Efek dimatikan","Effect off")
                    }else status.text=t("Pratonton tidak tersedia","Preview unavailable")
                }
            }
        }
        val controls=mutableListOf<()->Unit>()
        val inputs=mutableListOf<View>(compare)
        var syncing=false
        var activePreset="Custom"
        val presetViews=mutableListOf<Pair<String,Button>>()
        fun refreshPresets(){
            presetViews.forEach{(name,button)->
                val selected=name==activePreset
                button.isSelected=selected
                button.background=ripple(if(selected)goldFill else raised,13,if(selected)0 else border)
                button.setTextColor(if(selected)onGold else ink)
            }
        }
        fun selectMatchingPreset(){
            activePreset=when{
                !draft.enabled||!draft.protect||!draft.auto->"Custom"
                draft.strength==35&&draft.height==35&&draft.smooth==85->"Natural"
                draft.strength==70&&draft.height==50&&draft.smooth==80->"Cinematic"
                draft.strength==90&&draft.height==55&&draft.smooth==65->"Studio"
                else->"Custom"
            };refreshPresets()
        }
        fun toggle(parent:LinearLayout,title:String,description:String,get:()->Boolean,set:(Boolean)->Unit){
            val row=LinearLayout(a).apply{
                orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
                minimumHeight=dp(62);setPadding(0,dp(9),0,dp(9))
            }
            val words=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
            words.addView(text(title,14f,ink,true))
            words.addView(text(description,12f,muted),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
            row.addView(words,LinearLayout.LayoutParams(0,-2,1f))
            val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
            val v=Switch(a).apply{
                isChecked=get();showText=false;contentDescription=title
                thumbTintList=ColorStateList(states,intArrayOf(Color.WHITE,muted))
                trackTintList=ColorStateList(states,intArrayOf(gold,raised))
                minWidth=dp(48);minimumHeight=dp(48)
            }
            row.addView(v,LinearLayout.LayoutParams(-2,dp(48)).apply{marginStart=dp(12)})
            parent.addView(row);inputs.add(v)
            controls.add{v.isChecked=get()}
            v.setOnCheckedChangeListener{_,checked->if(!syncing&&!saving){set(checked);selectMatchingPreset();requestPreview()}}
        }
        fun slider(parent:LinearLayout,title:String,min:Int,max:Int,get:()->Int,set:(Int)->Unit){
            val top=LinearLayout(a).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(12),0,0)}
            top.addView(text(title,14f,ink,true),LinearLayout.LayoutParams(0,-2,1f))
            val value=text(get().toString()+"%",12f,gold,true).apply{
                gravity=Gravity.CENTER;background=shape(raised,9);setPadding(dp(9),dp(5),dp(9),dp(5))
            }
            top.addView(value);parent.addView(top)
            val bar=SeekBar(a).apply{
                this.max=max-min;progress=get()-min;contentDescription=title
                progressTintList=ColorStateList.valueOf(gold)
                progressBackgroundTintList=ColorStateList.valueOf(border)
                thumbTintList=ColorStateList.valueOf(gold)
            }
            parent.addView(bar,LinearLayout.LayoutParams(-1,dp(48)));inputs.add(bar)
            controls.add{bar.progress=get()-min;value.text=get().toString()+"%"}
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(b:SeekBar?,v:Int,fromUser:Boolean){
                    value.text=(v+min).toString()+"%"
                    if(fromUser&&!syncing&&!saving){set(v+min);selectMatchingPreset()}
                }
                override fun onStartTrackingTouch(b:SeekBar?){}
                override fun onStopTrackingTouch(b:SeekBar?){if(!saving)requestPreview()}
            })
        }
        val presets=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL}
        fun preset(name:String,s:Settings){
            val button=action(name).apply{
                textSize=12f
                setOnClickListener{
                    if(saving||analyzing)return@setOnClickListener
                    draft=s.copy(spatial=draft.spatial,smartPreset=draft.smartPreset,autoDepth=draft.autoDepth)
                    syncing=true;controls.forEach{it()};syncing=false;selectMatchingPreset();requestPreview()
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            presetViews.add(name to button);inputs.add(button)
            presets.addView(button,LinearLayout.LayoutParams(0,-2,1f).apply{
                if(presetViews.size>1)marginStart=dp(6)
            })
        }
        preset("Natural",Settings(strength=35,height=35,smooth=85))
        preset("Soft Portrait",Settings(strength=22,height=30,smooth=95)) // [BARU]
        preset("Cinematic",Settings(strength=70,height=50,smooth=80))
        preset("Studio",Settings(strength=90,height=55,smooth=65))
        // Presets live directly below the recommendation rather than among sliders.
        aiCard.addView(presets)
        // [BARU] Analyze old imported images only on explicit request; no lockscreen inference.
        val analyzeButton=action(t("Analisis foto / guna cadangan","Analyze photo / use suggestion")).apply{
            setOnClickListener{
                if(saving||analyzing)return@setOnClickListener
                if(analysis.kind!="unknown"){
                    draft=suggested(draft,analysis.kind);syncing=true;controls.forEach{it()};syncing=false;selectMatchingPreset();requestPreview()
                    return@setOnClickListener
                }
                analyzing=true;isEnabled=false;detected.text=t("Menganalisis foto…","Analyzing photo…")
                executor.submit{
                    val result=SmartPortrait.detect(layers.background,layers.foreground,p.getString("scene_depth_labels","").orEmpty())
                    handler.post{
                        analyzing=false
                        if(!closed&&!a.isDestroyed){
                            analysis=result;showDetection();isEnabled=true
                            draft=suggested(draft,result.kind);syncing=true;controls.forEach{it()};syncing=false;selectMatchingPreset();requestPreview()
                        }
                    }
                }
            }
        }
        inputs.add(analyzeButton)
        aiCard.addView(analyzeButton,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10)})
        val blurCard=card(t("Kabur & peralihan","Blur & gradient"),t("Kabur atas, bahagian bawah kekal jelas","Soft upper blur, clear lower image"))
        toggle(blurCard,t("Kabur atas","Top Blur"),t("Hidupkan efek gradien","Enable the gradient effect"),{draft.enabled},{draft=draft.copy(enabled=it)})
        rule(blurCard)
        slider(blurCard,t("Kekuatan kabur","Blur Strength"),0,100,{draft.strength},{draft=draft.copy(strength=it)})
        slider(blurCard,t("Ketinggian kabur","Blur Height"),10,90,{draft.height},{draft=draft.copy(height=it)})
        slider(blurCard,t("Peralihan lembut","Smooth Gradient"),0,100,{draft.smooth},{draft=draft.copy(smooth=it)})
        val subjectCard=card(t("Subjek & AI","Subject & AI"),t("Kekalkan detail dan sesuaikan efek","Preserve details and adapt the effect"))
        toggle(subjectCard,t("Lindungi subjek","Protect Subject"),t("Kekalkan subjek tajam menggunakan mask AI","Keep the subject sharp using the AI mask"),{draft.protect},{draft=draft.copy(protect=it)})
        rule(subjectCard)
        toggle(subjectCard,t("Potret automatik","Auto Portrait"),t("Berhenti sebelum subjek terawal; lindungi semua wajah yang dikesan","Fade before the earliest subject; protect detected people"),{draft.auto},{draft=draft.copy(auto=it)})
        rule(subjectCard)
        toggle(subjectCard,t("Preset automatik","Auto Preset"),t("Guna cadangan pada foto baharu","Use suggestions for new photos"),{draft.smartPreset},{draft=draft.copy(smartPreset=it)})
        val motionCard=card(t("Kedalaman & gerakan","Depth & motion"),t("Efek berlapis untuk lockscreen","Layered effects for the lockscreen"))
        toggle(motionCard,"Spatial Scene 3D",t("Gerakkan lapisan dalam mod manual. Auto Portrait terlindung guna gambar rata yang tajam.","Move layers in manual mode. Protected Auto Portrait uses a sharp flat image."),{draft.spatial},{draft=draft.copy(spatial=it)})
        rule(motionCard)
        toggle(motionCard,"Auto Depth + Adaptive Tall",t("Sesuaikan kedalaman dan bentuk jam","Adapt depth and clock shape"),{draft.autoDepth},{draft=draft.copy(autoDepth=it)})
        val help=card(t("Tentang efek","About the effects"),t("AI diproses pada peranti","AI is processed on-device"))
        help.addView(text(t("Spatial memerlukan mask yang sesuai. Auto Portrait terlindung, mask tidak sesuai, perlindungan dimatikan atau mod jimat kuasa menggunakan gambar biasa.",
            "Spatial requires a suitable mask. Protected Auto Portrait, unsuitable masks, disabled protection or low-power mode use the normal image."),12f,muted))
        help.addView(text(t("Auto Portrait dengan perlindungan mengutamakan gambar tajam jika mask tidak meyakinkan. Matikan Auto Portrait untuk larasan ketinggian manual. Depth kekal berasingan.",
            "Protected Auto Portrait prioritizes a sharp photo when the mask is unreliable. Turn off Auto Portrait for manual blur height. Depth remains independent."),12f,muted),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8)})
        selectMatchingPreset()
        // [BARU] Fixed footer keeps Apply visible even when the controls scroll.
        val footer=LinearLayout(a).apply{
            orientation=LinearLayout.VERTICAL;background=shape(surface,0);setPadding(dp(14),dp(10),dp(14),dp(14))
        }
        val footerStatus=text(t("Gambar asal tidak diubah","Original photo is preserved"),12f,muted).apply{gravity=Gravity.CENTER}
        footer.addView(footerStatus,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
        val actions=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL}
        val cancel=action(t("Batal","Cancel"))
        val apply=action(t("Guna efek","Apply effects"),true)
        actions.addView(cancel,LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(apply,LinearLayout.LayoutParams(0,-2,2f).apply{marginStart=dp(9)})
        footer.addView(actions);rule(shell);shell.addView(footer)
        val dialog=Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val outer=FrameLayout(a).apply{
            setPadding(dp(10),dp(8),dp(10),dp(8))
            addView(shell,FrameLayout.LayoutParams(-1,-1))
        }
        dialog.setContentView(outer)
        dialog.setCanceledOnTouchOutside(false)
        cancel.setOnClickListener{if(!saving)dialog.dismiss()}
        cancelTop.setOnClickListener{if(!saving)dialog.dismiss()}
        fun enableInputs(enabled:Boolean){
            inputs.forEach{it.isEnabled=enabled}
            cancel.isEnabled=enabled;cancelTop.isEnabled=enabled;apply.isEnabled=enabled
        }
        dialog.setOnDismissListener{
            closed=true;previewGeneration++;previewJob?.cancel(false);executor.shutdown()
            preview.setImageDrawable(null);shown=null
        }
        dialog.show()
        dialog.window?.apply{
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(.65f)
            if(!p.getBoolean("allow_screenshots",true))addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setLayout(-1,-1)
        }
        apply.setOnClickListener{
            if(saving||analyzing)return@setOnClickListener
            if(p.getLong("revision",0L)!=revision){toast("Wallpaper sudah berubah. Buka studio semula.","Wallpaper changed. Reopen Portrait Studio.");dialog.dismiss();return@setOnClickListener}
            saving=true;previewGeneration++;previewJob?.cancel(false)
            dialog.setCancelable(false);dialog.setCanceledOnTouchOutside(false)
            enableInputs(false)
            footerStatus.text=t("Menyimpan potret…","Saving portrait…")
            apply.text=t("Menyimpan…","Saving…")
            val cfg=draft
            val detectedNow=analysis
            val app=a.applicationContext
            executor.submit{
                val outcome=runCatching{
                    val next=prepare(layers,cfg)
                    check(p.getLong("revision",0L)==revision){"Wallpaper changed"}
                    // Save original, masks and derived image together, before publishing preferences.
                    DepthStore.save(app,next)
                    val now=maxOf(System.currentTimeMillis(),revision+1)
                    val edit=write(p.edit(),cfg).putLong("revision",now).putInt("portrait_protection_schema",3) // [BARU]
                    SmartPortrait.write(edit,detectedNow)
                    applyDepth(edit,cfg,next,detectedNow.kind)
                    if(p.getLong("scenic_depth_revision",-1L)==revision)edit.putLong("scenic_depth_revision",now)
                    edit.apply()
                    next
                }
                handler.post{
                    if(closed||a.isDestroyed)return@post
                    outcome.fold(onSuccess={next->
                        changed(next);dialog.dismiss()
                        if(cfg.spatial&&safeFlatPortrait(cfg))toast("Potret disimpan. Auto melindungi subjek daripada kesan Spatial.","Portrait saved. Auto mode protects the subject from Spatial artifacts.")
                        else if(cfg.spatial&&next.spatial==null)toast("Potret disimpan. Spatial tidak sesuai untuk mask foto ini.","Portrait saved. Spatial is unavailable for this photo mask.")
                        else toast("Efek potret disimpan.","Portrait effect saved.")
                    },onFailure={
                        saving=false;dialog.setCancelable(true);dialog.setCanceledOnTouchOutside(false)
                        enableInputs(true)
                        apply.text=t("Guna efek","Apply effects")
                        footerStatus.text=t("Gagal menyimpan. Cuba semula.","Save failed. Try again.")
                    })
                }
            }
        }
        requestPreview()
    }
}
