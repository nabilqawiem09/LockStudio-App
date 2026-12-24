package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// [BARU] Separate mask source from clock/depth mode. Auto retains the v8.2
// selection policy; explicit sources never silently switch to another AI mask.
internal object DepthMaskStudio {
    private const val KEY="depth_mask_source"
    private val modes=listOf("auto","human","scenery","custom")
    fun mode(p:SharedPreferences,l:DepthStore.Layers?):String{
        val saved=p.getString(KEY,"auto").orEmpty()
        return when(saved){
            "human"->if(l?.human!=null)"human" else "auto"
            "scenery"->if(l?.scene!=null)"scenery" else "auto"
            "custom"->if(l?.editedMask!=null)"custom" else "auto"
            else->"auto"
        }
    }

    fun resolve(p:SharedPreferences,l:DepthStore.Layers?,reader:DepthReadability,source:String=mode(p,l),spatial:Boolean=false):Bitmap?{
        if(l==null)return null
        when(source){
            "human"->return l.human
            "scenery"->return l.scene
            "custom"->return l.editedMask
        }
        val kind=p.getString("portrait_subject_kind","unknown")
        val labels=p.getString("scene_depth_labels","").orEmpty()
        val portrait=kind=="person"||kind=="baby"||kind=="animal"||labels.contains("Person",true)||labels.contains("Animal",true)
        val isolated=reader.refineSubject(l.focus?:l.human,l.foreground) // [BARU] Retain human-only matte if focus is absent.
        val usable=isolated.takeIf{reader.usableSubject(it)}
        val scene=l.scene?.takeIf{reader.usableSubject(it)}
        return when{
            // [BARU] In Aquatic only a person or an animal may stand in front of the clock.
            // Off by default: a scene matte often holds the shore or the lake and cuts the numerals.
            MultiStyleDepthClockView.depthMode(p)==MultiStyleDepthClockView.DepthMode.AQUATIC->
                if(portrait&&p.getBoolean(AquaticPolicy.SUBJECT,false))usable?:l.human?.takeIf{reader.usableSubject(it)} else null
            // [BARU] Portrait auto never substitutes an entire scenery layer
            // for a failed person mask: it could put the wall in front of time.
            l.focus!=null||portrait->usable?:l.human?.takeIf{reader.usableSubject(it)}?:l.focus?.takeIf{reader.usableSubject(it)}
            spatial->usable?:scene?:isolated
            MultiStyleDepthClockView.depthMode(p)==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL->scene?:usable?:isolated
            else->usable?:scene?:isolated
        }
    }

    // [BARU] The editor shows the actual cleaned alpha used by the renderer.
    // Explicit masks are preserved pixel for pixel; only Auto may be refined.
    fun prepare(raw:Bitmap?,reader:DepthReadability,source:String,smart:Boolean):Bitmap? =
        if(smart&&source=="auto"&&raw!=null)
            reader.cleanAutoMask(raw)?:raw.takeIf{reader.usableSubject(it)}
        else raw

    fun configure(a:Activity,artwork:DepthStore.Layers?,changed:(DepthStore.Layers)->Unit){
        val ms=StudioLocale.ms(a)
        fun t(m:String,e:String)=if(ms)m else e
        fun dp(n:Int)=(n*a.resources.displayMetrics.density).roundToInt()
        fun toast(m:String,e:String)=Toast.makeText(a,t(m,e),Toast.LENGTH_SHORT).show()
        if(artwork==null){toast("Pilih wallpaper dahulu","Choose a wallpaper first");return}
        val l=artwork
        val p=DepthStore.prefs(a)
        val revision=p.getLong("revision",0L)
        val reader=DepthReadability()
        val names=arrayOf(t("Auto AI","Auto AI"),t("Manusia sahaja","Human Only"),t("Pemandangan","Scenery"),t("Mask tersuai","Custom Mask"))
        // [BARU] Retain source detail up to the studio's 1600px import resolution.
        val scale=min(1f,1600f/max(l.background.width,l.background.height))
        val bw=max(1,(l.background.width*scale).roundToInt())
        val bh=max(1,(l.background.height*scale).roundToInt())
        val work=Bitmap.createBitmap(bw,bh,Bitmap.Config.ARGB_8888)
        val workCanvas=Canvas(work)
        val rect=RectF(0f,0f,bw.toFloat(),bh.toFloat())
        val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        val copyPaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val undo=java.util.ArrayDeque<Bitmap>()
        // [BARU] Bounded bitmap history for both directions, sized by actual mask memory.
        val redo=java.util.ArrayDeque<Bitmap>()
        val historyLimit=(32L*1024L*1024L/(bw.toLong()*bh*4L)).toInt().coerceIn(2,8)
        var chosen=mode(p,l)
        var dirty=false
        var strokeCount=0 // [BARU] Includes strokes outside the bounded undo history.
        var resetContour=false
        var erase=true
        var diameter=.035f
        var show=true
        var saving=false
        // [BARU] Optional live loupe; enabled by default and remembered between sessions.
        var loupeEnabled=p.getBoolean("depth_editor_loupe",true)
        fun available(key:String)=when(key){"human"->l.human!=null;"scenery"->l.scene!=null;"custom"->l.editedMask!=null;else->true}
        // [BARU] Only completed strokes enter history; pinches never consume Undo.
        fun clearStack(stack:java.util.ArrayDeque<Bitmap>){while(stack.isNotEmpty())stack.removeFirst().recycle()}
        fun clearHistory(){clearStack(undo);clearStack(redo)}
        fun pushHistory(stack:java.util.ArrayDeque<Bitmap>,bitmap:Bitmap){
            stack.addLast(bitmap)
            while(stack.size>historyLimit)stack.removeFirst().recycle()
        }
        fun restore(bitmap:Bitmap){
            work.eraseColor(Color.TRANSPARENT)
            workCanvas.drawBitmap(bitmap,0f,0f,null)
        }
        fun snapshot():Bitmap?=runCatching{work.copy(Bitmap.Config.ARGB_8888,false)}.getOrNull()
        fun load(key:String){
            work.eraseColor(Color.TRANSPARENT)
            val manual=if(key=="auto"&&!resetContour)ScenicDepthMask.path(ScenicDepthMask.key(p)) else null // [BARU] All depth modes.
            if(manual!=null){
                val transformed=Path(manual)
                val matrix=Matrix().apply{setScale(bw.toFloat(),bh.toFloat())}
                transformed.transform(matrix)
                workCanvas.drawPath(transformed,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE})
            }else{
                // Only alpha matters. Normalize to white for a clean overlay.
                copyPaint.colorFilter=PorterDuffColorFilter(Color.WHITE,PorterDuff.Mode.SRC_IN)
                val spatial=key=="auto"&&l.spatial!=null&&p.getBoolean("portrait_spatial",false)
                prepare(resolve(p,l,reader,key,spatial),reader,key,p.getBoolean("smart_depth_protection",true))
                    ?.let{workCanvas.drawBitmap(it,null,rect,copyPaint)} // [BARU] Exact displayed matte.
                copyPaint.colorFilter=null
            }
            clearHistory();strokeCount=0;dirty=false
        }
        load(chosen)

        val root=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8))}
        val info=TextView(a).apply{textSize=13f;setPadding(0,0,0,dp(8))}
        root.addView(info)
        fun describe(){
            info.text=t("Warna emas = bahagian yang menutup jam. Padam latar yang tersalah kesan; Pulih/Tambah untuk topi, rambut atau objek yang tertinggal.",
                "Gold = foreground that hides the clock. Erase wrongly detected background; Restore/Add missing hats, hair or objects.")+
                "\n"+t("Sumber: ","Source: ")+(if(dirty)t("Mask tersuai (belum disimpan)","Custom mask (unsaved)") else names[modes.indexOf(chosen)])
        }
        describe()
        // [BARU] One shared transform for photo, mask, cursor and inverse brush coordinates.
        var zoomLabel:TextView?=null
        val preview=object:View(a){
            val imageRect=RectF()
            val ink=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val tint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply{
                colorFilter=PorterDuffColorFilter(0xffffc45c.toInt(),PorterDuff.Mode.SRC_IN);alpha=145
            }
            val cursorPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
            // [BARU] Reuse drawing objects; no screenshot or bitmap allocation per touch frame.
            val loupePaint=Paint(Paint.ANTI_ALIAS_FLAG)
            val loupeClip=Path()
            val loupeImage=RectF()
            var drawing=false
            var gesture=false
            var before:Bitmap?=null
            var lastX=0f;var lastY=0f
            var zoom=1f;var panX=0f;var panY=0f
            var centerX=0f;var centerY=0f;var span=0f
            var cursorX=0f;var cursorY=0f;var cursorVisible=false
            private fun updateRect(){
                if(width<=0||height<=0){imageRect.setEmpty();return}
                val sc=min(width.toFloat()/bw,height.toFloat()/bh)*zoom
                val dw=bw*sc;val dh=bh*sc
                val limitX=max(0f,(dw-width)/2f);val limitY=max(0f,(dh-height)/2f)
                panX=panX.coerceIn(-limitX,limitX);panY=panY.coerceIn(-limitY,limitY)
                val cx=width/2f+panX;val cy=height/2f+panY
                imageRect.set(cx-dw/2f,cy-dh/2f,cx+dw/2f,cy+dh/2f)
            }
            private fun updateZoomLabel(){
                zoomLabel?.text=String.format(java.util.Locale.US,"%.1f×",zoom)
            }
            fun resetZoom(){
                zoom=1f;panX=0f;panY=0f;cursorVisible=false
                updateRect();updateZoomLabel();invalidate()
            }
            fun previewBrush(){
                if(imageRect.isEmpty)return
                if(!cursorVisible||!imageRect.contains(cursorX,cursorY)||cursorX !in 0f..width.toFloat()||cursorY !in 0f..height.toFloat()){
                    cursorX=imageRect.centerX().coerceIn(0f,width.toFloat())
                    cursorY=imageRect.centerY().coerceIn(0f,height.toFloat())
                }
                cursorVisible=true;invalidate()
            }
            // [BARU] Magnify the live source photo and current mask at the exact brush coordinate.
            // Render independently of the preview viewport, so the finger and screen edges
            // never obscure the sampled pixels. This only draws UI; it never edits the mask.
            private fun drawLoupe(c:Canvas){
                if(!loupeEnabled||!show||!drawing||gesture||saving||imageRect.isEmpty)return
                val radius=min(dp(72).toFloat(),min(width,height)*.24f)
                if(radius<dp(20))return
                val margin=min(dp(8).toFloat(),min(width,height)*.04f)
                val edge=radius+margin
                // Place the lens in the diagonally opposite corner, away from the active finger.
                val lx=if(cursorX<width/2f)width-edge else edge
                val ly=if(cursorY<height/2f)height-edge else edge
                val screenScale=imageRect.width()/bw
                val detailScale=max(1.5f,screenScale*3f)
                val sampleX=lastX.coerceIn(0f,bw.toFloat())
                val sampleY=lastY.coerceIn(0f,bh.toFloat())
                loupeImage.set(lx-sampleX*detailScale,ly-sampleY*detailScale,
                    lx+(bw-sampleX)*detailScale,ly+(bh-sampleY)*detailScale)
                loupePaint.style=Paint.Style.FILL
                loupePaint.color=0xd9000000.toInt()
                c.drawCircle(lx,ly+dp(2),radius+dp(3),loupePaint)
                val saved=c.save()
                loupeClip.reset();loupeClip.addCircle(lx,ly,radius,Path.Direction.CW)
                c.clipPath(loupeClip)
                c.drawColor(0xff101318.toInt())
                c.drawBitmap(l.background,null,loupeImage,ink)
                c.drawBitmap(work,null,loupeImage,tint)
                // Exact brush footprint at lens scale; center crosshair remains visible
                // even when a large brush extends outside the lens.
                val brushRadius=diameter*min(bw,bh)*detailScale/2f
                loupePaint.style=Paint.Style.STROKE
                loupePaint.color=Color.BLACK;loupePaint.strokeWidth=dp(3).toFloat()
                c.drawCircle(lx,ly,brushRadius,loupePaint)
                loupePaint.color=Color.WHITE;loupePaint.strokeWidth=max(1f,dp(1).toFloat())
                c.drawCircle(lx,ly,brushRadius,loupePaint)
                val mark=dp(6).toFloat()
                loupePaint.color=Color.BLACK;loupePaint.strokeWidth=dp(3).toFloat()
                c.drawLine(lx-mark,ly,lx+mark,ly,loupePaint)
                c.drawLine(lx,ly-mark,lx,ly+mark,loupePaint)
                loupePaint.color=if(erase)0xffff716b.toInt() else 0xff7df0ab.toInt()
                loupePaint.strokeWidth=max(1f,dp(1).toFloat())
                c.drawLine(lx-mark,ly,lx+mark,ly,loupePaint)
                c.drawLine(lx,ly-mark,lx,ly+mark,loupePaint)
                c.restoreToCount(saved)
                loupePaint.style=Paint.Style.STROKE
                loupePaint.color=Color.BLACK;loupePaint.strokeWidth=dp(4).toFloat()
                c.drawCircle(lx,ly,radius,loupePaint)
                loupePaint.color=Color.WHITE;loupePaint.strokeWidth=dp(1).toFloat()
                c.drawCircle(lx,ly,radius,loupePaint)
                loupePaint.style=Paint.Style.FILL
            }
            override fun onDraw(c:Canvas){
                c.drawColor(0xff101318.toInt())
                updateRect()
                if(imageRect.isEmpty)return
                c.drawBitmap(l.background,null,imageRect,ink)
                if(show)c.drawBitmap(work,null,imageRect,tint)
                if(show&&cursorVisible&&!gesture){
                    val radius=diameter*min(bw,bh)*imageRect.width()/bw/2f
                    // High-contrast outline stays visible against both light and dark photos.
                    cursorPaint.color=Color.BLACK;cursorPaint.strokeWidth=dp(3).toFloat()
                    c.drawCircle(cursorX,cursorY,radius,cursorPaint)
                    cursorPaint.color=Color.WHITE;cursorPaint.strokeWidth=dp(1).toFloat()
                    c.drawCircle(cursorX,cursorY,radius,cursorPaint)
                    cursorPaint.color=if(erase)0xffff716b.toInt() else 0xff7df0ab.toInt()
                    cursorPaint.strokeWidth=dp(1).toFloat()
                    c.drawLine(cursorX-dp(3),cursorY,cursorX+dp(3),cursorY,cursorPaint)
                    c.drawLine(cursorX,cursorY-dp(3),cursorX,cursorY+dp(3),cursorPaint)
                }
                // [BARU] Draw last, above the original cursor and mask preview.
                drawLoupe(c)
            }
            private fun imageX(x:Float)=((x-imageRect.left)/imageRect.width()*bw).coerceIn(0f,bw.toFloat())
            private fun imageY(y:Float)=((y-imageRect.top)/imageRect.height()*bh).coerceIn(0f,bh.toFloat())
            private fun moveBrush(ex:Float,ey:Float){
                val x=imageX(ex);val y=imageY(ey)
                workCanvas.drawLine(lastX,lastY,x,y,brush)
                lastX=x;lastY=y;cursorX=ex;cursorY=ey
            }
            private fun finishStroke(commit:Boolean){
                val previous=before
                before=null
                if(previous!=null){
                    if(commit){
                        clearStack(redo);pushHistory(undo,previous)
                        strokeCount++;dirty=true;describe()
                    }else{
                        restore(previous);previous.recycle()
                    }
                }
                drawing=false;brush.xfermode=null
            }
            private fun baseline(event:MotionEvent,skip:Int=-1){
                val ids=(0 until event.pointerCount).filter{it!=skip}
                if(ids.size<2){span=0f;return}
                val i=ids[0];val j=ids[1]
                val x1=event.getX(i);val y1=event.getY(i)
                val x2=event.getX(j);val y2=event.getY(j)
                centerX=(x1+x2)/2f;centerY=(y1+y2)/2f
                span=kotlin.math.hypot(x2-x1,y2-y1).coerceAtLeast(1f)
            }
            private fun transformGesture(event:MotionEvent){
                if(event.pointerCount<2||imageRect.isEmpty)return
                if(span<=0f){baseline(event);return}
                val x1=event.getX(0);val y1=event.getY(0)
                val x2=event.getX(1);val y2=event.getY(1)
                val cx=(x1+x2)/2f;val cy=(y1+y2)/2f
                val nextSpan=kotlin.math.hypot(x2-x1,y2-y1).coerceAtLeast(1f)
                val oldZoom=zoom
                zoom=(zoom*nextSpan/span).coerceIn(1f,8f)
                val ratio=zoom/oldZoom
                // Keep the image point under the two-finger midpoint stationary.
                panX=cx-width/2f-(centerX-width/2f-panX)*ratio
                panY=cy-height/2f-(centerY-height/2f-panY)*ratio
                centerX=cx;centerY=cy;span=nextSpan
                updateRect();updateZoomLabel();invalidate()
            }
            override fun onTouchEvent(event:MotionEvent):Boolean{
                if(saving)return true
                updateRect()
                if(imageRect.isEmpty)return false
                when(event.actionMasked){
                    MotionEvent.ACTION_DOWN->{
                        parent?.requestDisallowInterceptTouchEvent(true)
                        gesture=false;span=0f
                        if(show&&imageRect.contains(event.x,event.y)){
                            before=snapshot()
                            if(before!=null){
                                drawing=true
                                lastX=imageX(event.x);lastY=imageY(event.y)
                                cursorX=event.x;cursorY=event.y;cursorVisible=true
                                brush.strokeWidth=diameter*min(bw,bh)
                                brush.xfermode=if(erase)PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
                                workCanvas.drawCircle(lastX,lastY,brush.strokeWidth/2f,brush)
                            }
                        }
                        invalidate()
                    }
                    MotionEvent.ACTION_POINTER_DOWN->{
                        // Roll back the first-finger mark when it was actually a pinch.
                        if(drawing)finishStroke(false)
                        gesture=true;cursorVisible=false;baseline(event);invalidate()
                    }
                    MotionEvent.ACTION_MOVE->{
                        if(gesture){transformGesture(event)}
                        else if(drawing&&event.pointerCount==1){
                            for(i in 0 until event.historySize)moveBrush(event.getHistoricalX(i),event.getHistoricalY(i))
                            moveBrush(event.x,event.y);invalidate()
                        }
                    }
                    MotionEvent.ACTION_POINTER_UP->{
                        // Do not resume painting until every finger has lifted.
                        gesture=true;baseline(event,event.actionIndex)
                    }
                    MotionEvent.ACTION_UP->{
                        if(drawing&&!gesture){
                            moveBrush(event.x,event.y);finishStroke(true)
                        }
                        gesture=false;span=0f
                        parent?.requestDisallowInterceptTouchEvent(false);invalidate();performClick()
                    }
                    MotionEvent.ACTION_CANCEL->{
                        if(drawing)finishStroke(false)
                        gesture=false;span=0f;cursorVisible=false
                        parent?.requestDisallowInterceptTouchEvent(false);invalidate()
                    }
                }
                return true
            }
            override fun performClick():Boolean{super.performClick();return true}
        }
        val sourceButton=Button(a).apply{isAllCaps=false;text=t("Sumber mask: ","Mask source: ")+names[modes.indexOf(chosen)]}
        root.addView(sourceButton)
        sourceButton.setOnClickListener{
            if(saving)return@setOnClickListener
            val labels=names.mapIndexed{i,n->if(available(modes[i]))n else n+t(" • tiada mask"," • unavailable")}.toTypedArray()
            AlertDialog.Builder(a).setTitle(t("Pilih sumber mask","Choose mask source"))
                .setSingleChoiceItems(labels,modes.indexOf(chosen)){dialog,i->
                    val key=modes[i]
                    if(!available(key)){
                        toast("Mask tiada. Cuba Auto atau analisis pemandangan semula.","Mask unavailable. Try Auto or rerun scene analysis.")
                    }else{
                        fun switch(){chosen=key;load(key);sourceButton.text=t("Sumber mask: ","Mask source: ")+names[i];describe();preview.invalidate()}
                        dialog.dismiss()
                        if(dirty)AlertDialog.Builder(a).setMessage(t("Buang perubahan yang belum disimpan?","Discard unsaved brush changes?"))
                            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t("Tukar","Switch")){_,_->switch()}.show()
                        else switch()
                    }
                }.setNegativeButton(android.R.string.cancel,null).show()
        }
        root.addView(preview,LinearLayout.LayoutParams(-1,0,1f))
        // [BARU] Two-finger navigation hint, live magnification and one-tap reset.
        val zoomRow=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        zoomRow.addView(TextView(a).apply{text=t("2 jari: zum / gerak","2 fingers: zoom / pan");textSize=11f},LinearLayout.LayoutParams(0,-2,1f))
        zoomLabel=TextView(a).apply{text="1.0×";textSize=13f;setPadding(dp(4),0,dp(4),0)}
        zoomRow.addView(zoomLabel)
        zoomRow.addView(Button(a).apply{isAllCaps=false;textSize=12f;text=t("Reset zum","Reset zoom");setOnClickListener{if(!saving)preview.resetZoom()}})
        root.addView(zoomRow)
        val tools=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER}
        fun tool(text:String,action:()->Unit):Button=Button(a).apply{this.text=text;isAllCaps=false;setOnClickListener{if(!saving)action()};tools.addView(this,LinearLayout.LayoutParams(0,-2,1f))}
        lateinit var eraseButton:Button
        lateinit var addButton:Button
        fun toolState(){eraseButton.isEnabled=!erase;addButton.isEnabled=erase;preview.invalidate()}
        eraseButton=tool(t("Padam","Erase")){erase=true;toolState()}
        addButton=tool(t("Pulih / Tambah","Restore / Add")){erase=false;toolState()}
        // [BARU] Undo and redo preserve exact mask alpha, even at high zoom.
        tool(t("Undo","Undo")){
            if(undo.isNotEmpty()){
                val current=snapshot()?:return@tool
                pushHistory(redo,current)
                val last=undo.removeLast();restore(last);last.recycle()
                strokeCount=(strokeCount-1).coerceAtLeast(0);dirty=strokeCount>0;describe();preview.invalidate()
            }
        }
        tool(t("Redo","Redo")){
            if(redo.isNotEmpty()){
                val current=snapshot()?:return@tool
                pushHistory(undo,current)
                val next=redo.removeLast();restore(next);next.recycle()
                strokeCount++;dirty=true;describe();preview.invalidate()
            }
        }
        toolState();root.addView(tools)
        val sizeLabel=TextView(a).apply{text=t("Saiz berus","Brush size")+" • 3.5%"}
        // [BARU] Compact loupe toggle shares the brush-size row; no extra editor height.
        val brushOptions=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        brushOptions.addView(sizeLabel,LinearLayout.LayoutParams(0,-2,1f))
        brushOptions.addView(CheckBox(a).apply{
            text=t("Kanta","Loupe");textSize=12f;isChecked=loupeEnabled
            contentDescription=t("Kanta pembesar semasa melukis mask","Magnifier while editing mask")
            setOnCheckedChangeListener{_,checked->
                loupeEnabled=checked;p.edit().putBoolean("depth_editor_loupe",checked).apply();preview.invalidate()
            }
        },LinearLayout.LayoutParams(-2,-2))
        root.addView(brushOptions)
        root.addView(SeekBar(a).apply{
            // [BARU] Smaller 0.2% precision brush; retain the original 12% maximum.
            max=118;progress=33
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(bar:SeekBar?,value:Int,fromUser:Boolean){
                    diameter=(value+2)/1000f
                    sizeLabel.text=t("Saiz berus","Brush size")+" • "+String.format(java.util.Locale.US,"%.1f%%",diameter*100)
                    if(fromUser)preview.previewBrush()
                }
                override fun onStartTrackingTouch(bar:SeekBar?){preview.previewBrush()}
                override fun onStopTrackingTouch(bar:SeekBar?){}
            })
        })
        val actions=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(Switch(a).apply{
            text=t("Lihat mask","Show mask");isChecked=true
            setOnCheckedChangeListener{_,checked->show=checked;preview.invalidate()}
        },LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(Button(a).apply{
            text=t("Reset AI","Reset AI");isAllCaps=false
            setOnClickListener{
                if(saving)return@setOnClickListener
                AlertDialog.Builder(a).setMessage(t("Kembali kepada mask AI asal?","Return to the original AI mask?"))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t("Reset","Reset")){_,_->
                        resetContour=true;chosen="auto";load(chosen);sourceButton.text=t("Sumber mask: ","Mask source: ")+names[0];describe();preview.invalidate()
                    }.show()
            }
        })
        root.addView(actions)
        val dialog=AlertDialog.Builder(a).setTitle(t("Studio Mask Depth","Depth Mask Studio")).setView(root)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(t("Simpan & guna","Save & apply"),null).create()
        dialog.setOnDismissListener{clearHistory()} // [BARU] View-owned bitmap is released by GC, never recycled during a draw.
        dialog.show()
        dialog.window?.setLayout(-1,(a.resources.displayMetrics.heightPixels*.91f).toInt())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(saving)return@setOnClickListener
            if(p.getLong("revision",0L)!=revision){toast("Wallpaper berubah. Buka semula studio.","Wallpaper changed. Reopen the studio.");dialog.dismiss();return@setOnClickListener}
            val selected=if(dirty)"custom" else chosen
            // No bitmap rewrite if only changing an existing source.
            if(!dirty){
                val edit=p.edit().putString(KEY,selected).putBoolean("depth",true).putInt("master_depth",100)
                if(resetContour)edit.putBoolean("scenic_depth_use_manual",false)
                edit.apply()
                changed(l);dialog.dismiss();return@setOnClickListener
            }
            val frozen=work.copy(Bitmap.Config.ARGB_8888,false)
            if(frozen==null){toast("Memori tidak mencukupi","Not enough memory");return@setOnClickListener}
            saving=true
            dialog.setCancelable(false)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=false
            sourceButton.isEnabled=false
            info.text=t("Menyimpan mask…","Saving mask…")
            val app=a.applicationContext
            Thread{
                val result=runCatching{
                    val scaled=Bitmap.createScaledBitmap(frozen,l.background.width,l.background.height,true)
                    if(scaled!==frozen)frozen.recycle()
                    // The editor's pixels contain only alpha, not a replacement photo.
                    val next=l.copy(editedMask=scaled)
                    check(p.getLong("revision",0L)==revision){"Wallpaper changed"}
                    DepthStore.save(app,next)
                    val now=maxOf(System.currentTimeMillis(),revision+1)
                    val edit=p.edit().putString(KEY,"custom").putBoolean("depth",true).putInt("master_depth",100).putLong("revision",now)
                    if(p.getLong("scenic_depth_revision",-1L)==revision)edit.putLong("scenic_depth_revision",now)
                    if(resetContour)edit.putBoolean("scenic_depth_use_manual",false)
                    edit.apply();next
                }
                a.runOnUiThread{
                    saving=false
                    if(a.isDestroyed)return@runOnUiThread
                    result.fold(onSuccess={next->
                        changed(next)
                        dialog.dismiss()
                        toast("Mask tersuai disimpan","Custom mask saved")
                    },onFailure={
                        info.text=t("Gagal simpan. Mask lama dikekalkan.","Could not save. Previous mask retained.")
                        dialog.setCancelable(true)
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled=true
                        sourceButton.isEnabled=true
                    })
                }
            }.start()
        }
    }
}
