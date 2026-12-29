package com.lockstudio.depth

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.ImageView
import android.widget.TextView
import android.view.View
import kotlin.math.*

// [BARU] One card design for the live Canvas lockscreen and XML notification center.
// Dark style matches the supplied XML; the existing light theme remains supported.
internal object IosNotificationCard {
    fun source(c:Context,n:LockNotificationService.Companion.Entry)=n.app.trim().takeUnless{it==n.packageName}.orEmpty().ifBlank{
        if(StudioLocale.ms(c))"Aplikasi" else "App" // [BARU] Never show raw package IDs.
    }
    fun heading(c:Context,n:LockNotificationService.Companion.Entry)=
        if(n.redacted)if(StudioLocale.ms(c))"Buka kunci untuk baca" else "Unlock to read" // [BARU] A direct, authenticated read action.
        else (if(n.chatIdentity!=null&&n.conversationTitle.isNotBlank())n.conversationTitle else n.title).ifBlank{source(c,n)}
    fun body(c:Context,n:LockNotificationService.Companion.Entry):String{
        val body=n.body.ifBlank{c.getString(R.string.studio_text_203)}
        return if(!n.redacted&&n.conversationTitle.isNotBlank()&&n.latestSender.isNotBlank()&&n.latestSender!=n.conversationTitle)
            "${n.latestSender}: $body" else body
    }
    fun time(c:Context,n:LockNotificationService.Companion.Entry):String{
        val m=((System.currentTimeMillis()-n.postTime)/60000L).coerceAtLeast(0L)
        return if(m<1)c.getString(R.string.studio_text_207) else if(m<60)"${m}m" else if(m<1440)"${m/60}h" else "${m/1440}d"
    }
    // [BARU] Shared conversation model: never merge two different chat identities.
    fun conversations(raw:List<LockNotificationService.Companion.Entry>):List<LockNotificationService.Companion.Entry>{
        val chatGroups=raw.filter{it.chatIdentity!=null}.groupBy{it.chatIdentity}
        val seen=mutableSetOf<String>()
        return raw.sortedByDescending{it.postTime}.mapNotNull{entry->
            val id=entry.chatIdentity?:return@mapNotNull entry
            if(!seen.add(id))return@mapNotNull null
            val members=chatGroups[id].orEmpty()
            if(entry.redacted||members.size<=1)return@mapNotNull entry
            val messages=members.filterNot{it.redacted}.sortedBy{it.postTime}.flatMap{n->
                if(n.chatMessages.isNotEmpty())n.chatMessages
                else if(n.body.isNotBlank())listOf(LockNotificationService.Companion.ChatMessage(n.latestSender,n.body.take(2000),n.postTime))
                else emptyList()
            }.distinct().sortedBy{it.timestamp}.takeLast(25)
            entry.copy(chatMessages=messages)
        }
    }
    fun primary(light:Boolean)=WallpaperPalette.now?.ink(light)?:if(light)0xff17171b.toInt() else Color.WHITE
    fun secondary(light:Boolean)=WallpaperPalette.now?.quiet(light)?:if(light)0xff505056.toInt() else 0xb3ffffff.toInt()
    fun bodyColor(light:Boolean)=WallpaperPalette.now?.ink(light)?:if(light)0xff36363b.toInt() else 0xe6ffffff.toInt()
    fun timeColor(light:Boolean)=WallpaperPalette.now?.quiet(light)?:if(light)0xff626268.toInt() else 0x80ffffff.toInt()
    // [BARU] Frosted oval uses the cached real wallpaper, not a fake blur or opaque panel.
    // [BARU] Expanded readers use a stronger tint; missing wallpaper retains the matte fallback.
    fun readerRowColor(light:Boolean)=if(light)0x48ffffff else 0x48101925
    /** One row, bubble or button on an expanded card. */
    fun readerRow(c:Context,canvas:Canvas,r:RectF,radius:Float,light:Boolean){
        if(LiquidCardGlass.cards(c))LiquidCardGlass.row(c,canvas,r,radius,light)
        else canvas.drawRoundRect(r,radius,radius,Paint(Paint.ANTI_ALIAS_FLAG).apply{color=readerRowColor(light)})
    }
    fun capsuleFill(light:Boolean)=WallpaperPalette.now?.let{it.card(light) and 0xf0ffffff.toInt()}?:if(light)0xf3f2f4f8.toInt() else 0xe3222936.toInt()
    fun surface(c:Context,canvas:Canvas,r:RectF,expanded:Boolean=false,
                optics:OpticalBackdrop?=null,wallpaper:Bitmap?=null,screenW:Float=0f,screenH:Float=0f){
        if(r.width()<=0f||r.height()<=0f)return
        val d=c.resources.displayMetrics.density
        val light=NotificationLooks.light(c)
        val p=Paint(Paint.ANTI_ALIAS_FLAG)
        val radius=NotificationCapsule.radius(r.width(),r.height(),d,expanded)
        if(optics!=null&&LiquidCardGlass.cards(c)&&LiquidCardGlass.card(c,canvas,wallpaper,screenW,screenH,r,radius,expanded,light))return
        val frosted=optics?.draw(canvas,wallpaper,screenW,screenH,r,radius,22f*d,0f,
            saturation=1.10f,rim=0f,reduced=true)==true // [BARU] No costly refraction; reuse bounded blur cache.
        // [BARU] One shared wallpaper blur with readable expanded-message contrast.
        val palette=WallpaperPalette.now
        p.color=if(frosted&&palette!=null)palette.card(light) and 0xffffff or ((if(expanded)0xe6 else 0xcc) shl 24)
        else if(frosted){
            if(expanded)if(light)0xdfeef2fa.toInt() else 0xd0171d29.toInt()
            else if(light)0xbfeef2fa.toInt() else 0xaa171d29.toInt()
        }else capsuleFill(light)
        canvas.drawRoundRect(r,radius,radius,p)
        if(frosted){
            p.style=Paint.Style.STROKE;p.strokeWidth=d*.75f;p.color=if(light)0x70ffffff else 0x40ffffff
            val edge=RectF(r).apply{inset(p.strokeWidth/2,p.strokeWidth/2)}
            if(!edge.isEmpty)canvas.drawRoundRect(edge,(radius-p.strokeWidth/2).coerceAtLeast(0f),(radius-p.strokeWidth/2).coerceAtLeast(0f),p)
        }
    }
    // [BARU] Bare, contrast-protected text keeps its original tappable bounds.
    fun summary(c:Context,canvas:Canvas,r:RectF,label:String,wallpaper:Bitmap?=null,screenW:Float=0f,screenH:Float=0f){
        if(r.width()<=0f||r.height()<=0f)return
        val d=c.resources.displayMetrics.density
        val p=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{
            color=Color.WHITE;textSize=12f*d;textAlign=Paint.Align.CENTER;typeface=Typeface.DEFAULT_BOLD
            setShadowLayer(2f*d,0f,.75f*d,0xee000000.toInt())
        }
        val value=TextUtils.ellipsize(label,p,(r.width()-12f*d).coerceAtLeast(1f),TextUtils.TruncateAt.END)
        // A small pill keeps the line readable over faces and busy pictures.
        val half=min(r.width(),p.measureText(value.toString())+24f*d)/2f
        val tall=min(r.height(),24f*d)/2f
        val pill=RectF(r.centerX()-half,r.centerY()-tall,r.centerX()+half,r.centerY()+tall)
        if(!NotificationStyle.transparent(c)&&LiquidCardGlass.cards(c)&&
            LiquidCardGlass.card(c,canvas,wallpaper,screenW,screenH,pill,tall,false,NotificationLooks.light(c))){
            p.clearShadowLayer();p.color=primary(NotificationLooks.light(c))
        }
        canvas.drawText(value.toString(),r.centerX(),r.centerY()-(p.ascent()+p.descent())/2f,p)
    }
    fun bind(c:Context,view:View,n:LockNotificationService.Companion.Entry){
        val light=NotificationLooks.solid(c)
        // [BARU] Use measured bounds, including large font / display sizes.
        val d=c.resources.displayMetrics.density
        val capsule=GradientDrawable().apply{cornerRadius=42f*d;setColor(capsuleFill(light))}
        view.background=capsule
        view.addOnLayoutChangeListener{_,l,t,r,b,_,_,_,_->
            capsule.cornerRadius=NotificationCapsule.radius((r-l).toFloat(),(b-t).toFloat(),d)
        }
        val icon=view.findViewById<ImageView>(R.id.ivAppIcon)
        if(n.appIcon!=null&&!n.appIcon.isRecycled)icon.setImageBitmap(n.appIcon)
        else icon.setImageResource(android.R.drawable.sym_def_app_icon)
        view.findViewById<TextView>(R.id.tvAppName).apply{text=source(c,n);setTextColor(secondary(light))}
        view.findViewById<TextView>(R.id.tvTime).apply{text=time(c,n);setTextColor(timeColor(light))}
        view.findViewById<TextView>(R.id.tvTitle).apply{text=heading(c,n);setTextColor(primary(light))}
        view.findViewById<TextView>(R.id.tvText).apply{text=body(c,n);setTextColor(bodyColor(light))}
    }
    // [BARU] Responsive compact version: 38dp icon, 14dp padding, 12dp gap,
    // 12sp source, 11sp time, 15sp title and up to two 14sp body lines.
    // Read More is an explicit additional footer, not an invented notification.
    fun draw(c:Context,canvas:Canvas,r:RectF,app:String,title:String,body:String,time:String,
             icon:Bitmap?,footer:String="",extraCount:Int=0,drawSurface:Boolean=true,surfaceAlreadyDrawn:Boolean=false,
             expandedHeader:Boolean=false,expandable:Boolean=false,
             optics:OpticalBackdrop?=null,wallpaper:Bitmap?=null,screenW:Float=0f,screenH:Float=0f){ // [BARU]
        if(r.width()<=0f||r.height()<=0f)return
        val density=c.resources.displayMetrics.density
        val light=(drawSurface||surfaceAlreadyDrawn)&&NotificationLooks.light(c) // [BARU]
        fun dp(v:Float)=v*density
        val glass=(drawSurface||surfaceAlreadyDrawn)&&LiquidCardGlass.cards(c)
        val quiet=if(glass)LiquidCardGlass.quiet(light) else secondary(light)
        if(drawSurface)surface(c,canvas,r,expandedHeader,optics,wallpaper,screenW,screenH) // [BARU]
        val p=TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun line(s:String,x:Float,baseline:Float,sp:Float,color:Int,width:Float,bold:Boolean=false){
            p.textSize=dp(sp);p.color=color;p.typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.textAlign=Paint.Align.LEFT
            if(!drawSurface&&!surfaceAlreadyDrawn)p.setShadowLayer(dp(2f),0f,dp(0.5f),0xee000000.toInt()) else p.clearShadowLayer()
            canvas.drawText(TextUtils.ellipsize(s,p,width.coerceAtLeast(1f),TextUtils.TruncateAt.END).toString(),x,baseline,p)
            p.clearShadowLayer()
        }
        canvas.save()
        if(!expandedHeader)canvas.clipRoundRectCompat(r,NotificationCapsule.radius(r.width(),r.height(),density)) // [BARU]
        val small=r.height()<dp(90f)
        val dense=!expandedHeader&&r.height()<dp(64f) // [BARU] Two legible lines on short notification rows.
        val pad=dp(if(expandedHeader||dense)12f else 18f) // [BARU] Give the oval ends breathing room.
        val iconSize=min(dp(if(expandedHeader||dense)30f else 38f),(r.height()-dp(16f)).coerceAtLeast(1f))
        val ix=r.left+pad;val iy=if(expandedHeader)r.top+pad else r.centerY()-iconSize/2
        val ir=RectF(ix,iy,ix+iconSize,iy+iconSize)
        if(icon!=null&&!icon.isRecycled){
            p.reset();p.isAntiAlias=true;p.isFilterBitmap=true
            canvas.save();canvas.clipPath(Path().apply{addRoundRect(ir,dp(9f),dp(9f),Path.Direction.CW)})
            canvas.drawBitmap(icon,null,ir,p);canvas.restore()
        }else{
            p.color=if(light)0xffd9dde3.toInt() else 0xff45454d.toInt()
            canvas.drawRoundRect(ir,dp(9f),dp(9f),p)
            p.textSize=dp(17f);p.typeface=Typeface.DEFAULT_BOLD;p.color=primary(light);p.textAlign=Paint.Align.CENTER
            canvas.drawText(app.take(1).uppercase(java.util.Locale.getDefault()),ir.centerX(),ir.centerY()-(p.ascent()+p.descent())/2,p)
            p.textAlign=Paint.Align.LEFT
        }
        val x=ir.right+dp(if(expandedHeader)9f else 12f)
        val right=r.right-pad
        val width=(right-x).coerceAtLeast(1f)
        // [BARU] Center the three readable lines in the compact pill; avoid
        // clipping them where the round ends taper. Preserve expanded header.
        val y=if(expandedHeader)r.top+pad+dp(11f) else if(dense)r.centerY()-dp(3f) else max(r.top+dp(14f),r.centerY()-dp(17f)) // [BARU]
        p.textSize=dp(11f);p.typeface=Typeface.DEFAULT
        val stampWidth=min(width*0.36f,p.measureText(time)+dp(2f)) // [BARU]
        line(app,x,y,12f,quiet,width-stampWidth-dp(6f),true)
        line(time,right-stampWidth,y,11f,if(glass)quiet else timeColor(light),stampWidth)
        val titleY=y+dp(if(small)16f else 18f)
        // [BARU] Group count stays inside the oval, never below the app icon.
        // [BARU] The compact chip announces that tapping expands the conversation.
        val countLabel=when{
            extraCount>0&&expandable->"+$extraCount  ⌄"
            extraCount>0->"+$extraCount"
            expandable->"⌄"
            else->""
        }
        p.textSize=dp(11f);p.typeface=Typeface.DEFAULT_BOLD
        val countWidth=if(countLabel.isNotEmpty())min(width*.35f,p.measureText(countLabel)+dp(5f)) else 0f
        line(title,x,titleY,if(dense)13f else 15f,primary(light),width-countWidth-dp(if(countWidth>0f)4f else 0f),true)
        if(countWidth>0f)line(countLabel,right-countWidth,titleY,11f,quiet,countWidth,true)
        if(!expandedHeader){ // [BARU] A compact capsule shows a single message preview; tap for details.
            if(!dense&&body.isNotBlank())line(body,x,titleY+dp(16f),13f,bodyColor(light),width) // [BARU] Tap dense rows for body/details.
            canvas.restore();return
        }
        val showFooter=footer.isNotBlank()&&r.height()>=dp(92f) // [BARU] Leave room for the message.
        val footerY=r.bottom-dp(8f)
        val bodyTop=titleY+dp(2f)
        val bodyBottom=if(showFooter)footerY-dp(13f) else r.bottom-pad
        val room=bodyBottom-bodyTop
        if(room>=dp(14f)){
            val bp=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=dp(14f);color=bodyColor(light);typeface=Typeface.DEFAULT;if(!drawSurface&&!surfaceAlreadyDrawn)setShadowLayer(dp(2f),0f,dp(0.5f),0xee000000.toInt())}
            val count=if(room>=dp(35f))2 else 1
            if(count==1){
                line(body,x,bodyTop+dp(13f),14f,bodyColor(light),width)
            }else{ // [BARU] Only multi-line content needs StaticLayout.
            val l=StaticLayout.Builder.obtain(body,0,body.length,bp,width.toInt().coerceAtLeast(1))
                .setIncludePad(false).setMaxLines(count).setEllipsize(TextUtils.TruncateAt.END).build()
            canvas.save();canvas.clipRect(x,bodyTop,right,bodyBottom);canvas.translate(x,bodyTop);l.draw(canvas);canvas.restore()
            }
        }
        if(showFooter)line(footer,x,footerY,11f,quiet,width,true)
        canvas.restore()
    }
    // [BARU] Both previews use the same compact stack budget as the lockscreen.
    fun drawSampleStack(c:Context,canvas:Canvas,left:Float,right:Float,topLimit:Float,bottom:Float,transparent:Boolean,
                        optics:OpticalBackdrop?=null,wallpaper:Bitmap?=null,screenW:Float=0f,screenH:Float=0f,headBottom:Float=0f){ // [BARU]
        val d=c.resources.displayMetrics.density
        if(NotificationStyles.preview(c,canvas,left,right,topLimit,bottom,headBottom,NotificationStyles.Backdrop(optics,wallpaper,screenW,screenH)))return
        val tints=if(NotificationStyle.current(c)==NotificationStyle.TINT)NotificationStyles.samples(c).map{it.colour} else null
        val sampleCount=PreviewScene.now.cards.coerceAtLeast(1) // [BARU] Match the three-card live maximum.
        val plan=NotificationStackPolicy.plan((bottom-topLimit)/d,sampleCount,transparent)
        val ms=StudioLocale.ms(c)
        val top=bottom-plan.heightDp*d
        val header=RectF(left,if(plan.rows==0)bottom-NotificationStackPolicy.summaryDp*d else top,right,if(plan.rows==0)bottom else top+(plan.headerDp-3f)*d)
        val single=sampleCount==1&&plan.rows>0 // [BARU] One card has no summary above it.
        if(header.top<48f*d||header.height()<=0f&&!single)return
        if(NotificationFoldPolicy.folds(plan.rows,header.top,headBottom)){
            NotificationFold.draw(c,canvas,NotificationFold.card(left,right,bottom,d),0f,StudioLocale.t(c,"Live preview"),
                StudioLocale.t(c,"Example message • not a real notification"),List(sampleCount){null to "LockStudio"},sampleCount,transparent,optics,wallpaper,screenW,screenH,tints?.first())
            return
        }
        val hidden=sampleCount-plan.rows // [BARU] No background behind the summary.
        val title=if(ms)"$sampleCount notifikasi" else "$sampleCount notifications"
        val hint=if(hidden>0)if(ms)" · +$hidden lagi ›" else " · +$hidden more ›" else if(ms)" · Lihat semua ›" else " · View all ›"
        if(!single)summary(c,canvas,header,title+hint,wallpaper,screenW,screenH) // [BARU] Same text-only summary as live.
        var y=top+plan.headerDp*d
        for(i in 0 until plan.rows){
            val r=RectF(left,y,right,y+plan.rowDp*d)
            if(!transparent)surface(c,canvas,r,false,optics,wallpaper,screenW,screenH)
            tints?.let{NotificationStyles.tint(c,canvas,r,NotificationCapsule.radius(r.width(),r.height(),d),it[i],NotificationLooks.light(c))}
            draw(c,canvas,r,"LockStudio · "+StudioLocale.t(c,"Sample"),
                when(i){0->StudioLocale.t(c,"Live preview");1->if(ms)"Contoh notifikasi kedua" else "Second sample notification";else->if(ms)"Contoh notifikasi ketiga" else "Third sample notification"},
                StudioLocale.t(c,"Example message • not a real notification"),when(i){0->"2m";1->"5m";else->"8m"},null,drawSurface=false,surfaceAlreadyDrawn=!transparent,
                optics=optics,wallpaper=wallpaper,screenW=screenW,screenH=screenH) // [BARU]
            y+=(plan.rowDp+plan.gapDp)*d
        }
    }
    private fun Canvas.clipRoundRectCompat(r:RectF,radius:Float){
        clipPath(Path().apply{addRoundRect(r,radius,radius,Path.Direction.CW)})
    }
}
