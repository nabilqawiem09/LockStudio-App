package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*

// [BARU] One validated preference model for either shortcut side and an installed app.
internal object LockShortcutPolicy {
    val builtins=listOf("phone","torch","camera","calculator","alarm","calendar","music","focus","none")
    fun key(left:Boolean)=if(left)"left_shortcut" else "right_shortcut"
    fun default(left:Boolean)=if(left)"phone" else "camera"
    fun appPackage(id:String):String?=id.takeIf{it.startsWith("app:")}?.substring(4)
        ?.takeIf{it.length in 3..255&&it.matches(Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+"))}
    fun normalize(raw:String?,left:Boolean):String=raw?.takeIf{it in builtins||appPackage(it)!=null}?:default(left)
    fun visible(id:String)=id!="none"
    fun localTorch(id:String)=id=="torch"
    /** Works on the lock screen itself, without unlocking. */
    fun local(id:String)=localTorch(id)||id=="focus"
    fun deviceUnlocked(keyguardLocked:Boolean,deviceLocked:Boolean)=!keyguardLocked&&!deviceLocked // [BARU]
    fun read(c:Context,left:Boolean)=normalize(DepthStore.prefs(c).getString(key(left),default(left)),left)
}

// [BARU] Both slots use one authenticated picker; installed apps retain real identities.
internal object LockShortcutPicker {
    private fun t(c:Context,ms:String,en:String)=if(StudioLocale.ms(c))ms else en
    fun label(c:Context,id:String):String=when(id){
        "phone"->t(c,"Telefon","Phone")
        "torch"->t(c,"Lampu suluh","Flashlight")
        "camera"->t(c,"Kamera","Camera")
        "calculator"->t(c,"Kalkulator","Calculator")
        "alarm"->t(c,"Jam / penggera","Clock / alarm")
        "calendar"->t(c,"Kalendar","Calendar")
        "music"->t(c,"Muzik","Music")
        "focus"->t(c,"Mod fokus","Focus mode")
        "none"->t(c,"Tiada","None")
        else->LockShortcutPolicy.appPackage(id)?.let{pkg->
            runCatching{c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg,0)).toString()}.getOrDefault(pkg)
        }?:t(c,"Tidak tersedia","Unavailable")
    }
    fun show(a:Activity,left:Boolean,changed:()->Unit){
        if(!LockNotificationService.unlocked(a))return
        val current=LockShortcutPolicy.read(a,left)
        val title=if(left)t(a,"Shortcut kiri","Left shortcut") else t(a,"Shortcut kanan","Right shortcut")
        fun save(id:String){if(!LockNotificationService.unlocked(a))return;DepthStore.prefs(a).edit()
            .putString(LockShortcutPolicy.key(left),LockShortcutPolicy.normalize(id,left)).apply();StudioLink.known?.let{StudioWall.follow(a.applicationContext,it)};changed()}
        val ids=LockShortcutPolicy.builtins
        val labels=ids.map{label(a,it)}+t(a,"Pilih aplikasi lain…","Choose another app…")
        val selected=ids.indexOf(current).let{if(it<0)ids.size else it}
        AlertDialog.Builder(a).setTitle(title).setSingleChoiceItems(labels.toTypedArray(),selected){dialog,i->
            dialog.dismiss()
            if(i<ids.size)save(ids[i]) else {
                val query=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps=runCatching{a.packageManager.queryIntentActivities(query,0)
                    .filter{it.activityInfo.packageName!=a.packageName}
                    .distinctBy{it.activityInfo.packageName}
                    .mapNotNull{r->val id="app:"+r.activityInfo.packageName
                        if(LockShortcutPolicy.appPackage(id)==null)null else id to r.loadLabel(a.packageManager).toString()}
                    .sortedBy{it.second.lowercase(java.util.Locale.getDefault())}}.getOrDefault(emptyList())
                if(apps.isEmpty())android.widget.Toast.makeText(a,t(a,"Tiada aplikasi boleh dibuka.","No launchable apps found."),android.widget.Toast.LENGTH_SHORT).show()
                else AlertDialog.Builder(a).setTitle(t(a,"Pilih aplikasi","Choose app"))
                    .setSingleChoiceItems(apps.map{it.second}.toTypedArray(),apps.indexOfFirst{it.first==current}){d,j->
                        d.dismiss();save(apps[j].first)
                    }.setNegativeButton(android.R.string.cancel,null).show()
            }
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
}

// [BARU] Drawing only. No shortcuts, private notifications or authentication
// actions can be invoked by the editor or the dashboard preview.
internal object OrbitChromePreview {
    // [BARU] Installed app icons are decoded once, never on every animation frame.
    private val appIcons=android.util.LruCache<String,Bitmap>(24)
    fun forget()=appIcons.evictAll() // [BARU]
    fun icon(context:Context,canvas:Canvas,key:String,x:Float,cy:Float,density:Float,paint:Paint,selected:Boolean=false){
        fun dp(value:Float)=value*density
        paint.reset();paint.isAntiAlias=true;paint.color=if(selected)WallpaperPalette.now?.card?:Color.WHITE else WallpaperPalette.now?.ink?:Color.WHITE;paint.style=Paint.Style.STROKE
        paint.strokeWidth=dp(2f);paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
        if(!LockShortcutPolicy.visible(key))return // [BARU]
        LockShortcutPolicy.appPackage(key)?.let{pkg->
            val bitmap=appIcons.get(pkg)?:runCatching{
                // [BARU] The launcher's icon while the two are kept in step.
                val drawable=StudioLook.icon(context,pkg)?.let{android.graphics.drawable.BitmapDrawable(context.resources,it)}?:context.packageManager.getApplicationIcon(pkg)
                Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888).also{b->drawable.setBounds(0,0,b.width,b.height);drawable.draw(Canvas(b));appIcons.put(pkg,b)}
            }.getOrNull()
            if(bitmap!=null&&!bitmap.isRecycled){
                paint.reset();paint.isAntiAlias=true;paint.isFilterBitmap=true
                canvas.drawBitmap(bitmap,null,RectF(x-dp(15f),cy-dp(15f),x+dp(15f),cy+dp(15f)),paint)
            }else{
                // [BARU] A missing selected app remains visibly unavailable, never a camera icon.
                canvas.drawRoundRect(RectF(x-dp(9f),cy-dp(9f),x+dp(9f),cy+dp(9f)),dp(3f),dp(3f),paint)
                canvas.drawLine(x-dp(5f),cy-dp(5f),x+dp(5f),cy+dp(5f),paint)
            }
            return
        }
        when(key){
            // [BARU] Same handset silhouette in preview and on the lock screen.
            "phone"->{
                val handset=Path().apply{
                    moveTo(x-dp(10f),cy-dp(10f))
                    rLineTo(dp(6f),0f);rLineTo(dp(2f),dp(6f));rLineTo(-dp(3f),dp(3f))
                    rQuadTo(dp(1f),dp(4f),dp(6f),dp(6f))
                    rLineTo(dp(3f),-dp(3f));rLineTo(dp(6f),dp(2f));rLineTo(0f,dp(6f))
                    quadTo(x-dp(9f),cy+dp(9f),x-dp(10f),cy-dp(10f));close()
                }
                paint.style=Paint.Style.FILL
                canvas.drawPath(handset,paint)
            }
            "torch"->{
        val path = Path().apply {
            moveTo(x-dp(8f), cy-dp(11f)); lineTo(x+dp(8f), cy-dp(11f))
            lineTo(x+dp(4f), cy-dp(3f)); lineTo(x+dp(4f), cy+dp(11f))
            lineTo(x-dp(4f), cy+dp(11f)); lineTo(x-dp(4f), cy-dp(3f)); close()
        }
        canvas.drawPath(path, paint)
        canvas.drawLine(x-dp(4f), cy-dp(3f), x+dp(4f), cy-dp(3f), paint)
            }
            "calculator"->{
                val rect=RectF(x-dp(9f),cy-dp(12f),x+dp(9f),cy+dp(12f))
                canvas.drawRoundRect(rect,dp(3f),dp(3f),paint)
                canvas.drawLine(rect.left,cy-dp(4f),rect.right,cy-dp(4f),paint)
                for(row in 0..1)for(col in 0..1)canvas.drawCircle(x+dp(if(col==0)-4f else 4f),cy+dp(1f+row*6f),dp(.9f),paint)
            }
            "alarm"->{canvas.drawCircle(x,cy,dp(10f),paint);canvas.drawLine(x,cy,x,cy-dp(6f),paint);canvas.drawLine(x,cy,x+dp(5f),cy+dp(2f),paint)}
            "calendar"->{canvas.drawRoundRect(RectF(x-dp(11f),cy-dp(9f),x+dp(11f),cy+dp(10f)),dp(3f),dp(3f),paint);canvas.drawLine(x-dp(11f),cy-dp(3f),x+dp(11f),cy-dp(3f),paint)}
            "focus"->{
                // A crescent: the full circle without the one that covers its upper right.
                val moon=Path().apply{addCircle(x,cy,dp(10f),Path.Direction.CW)}
                moon.op(Path().apply{addCircle(x+dp(5f),cy-dp(4.5f),dp(8.5f),Path.Direction.CW)},Path.Op.DIFFERENCE)
                if(selected)paint.style=Paint.Style.FILL_AND_STROKE
                canvas.drawPath(moon,paint)
            }
            "music"->{canvas.drawLine(x+dp(3f),cy-dp(10f),x+dp(3f),cy+dp(6f),paint);canvas.drawLine(x+dp(3f),cy-dp(10f),x+dp(10f),cy-dp(6f),paint);canvas.drawOval(RectF(x-dp(8f),cy+dp(3f),x+dp(3f),cy+dp(10f)),paint)}
            else->{
                val cam=RectF(x-dp(12f),cy-dp(8f),x+dp(12f),cy+dp(9f))
                canvas.drawRoundRect(cam,dp(4f),dp(4f),paint)
                canvas.drawCircle(x,cy+dp(.5f),dp(4.7f),paint)
                canvas.drawLine(x-dp(4f),cy-dp(11f),x+dp(4f),cy-dp(11f),paint)
            }
        }
        }

    fun shortcuts(context:Context,canvas:Canvas,w:Float,h:Float,paint:Paint,wallpaper:Bitmap?=null){
        val profile=LockLayout.current(context)
        if(profile!=LockLayout.ORBIT)return
        val density=context.resources.displayMetrics.density
        val cy=profile.shortcutCenterY(h,density)
        val radius=profile.shortcutRadiusDp*density
        val inset=profile.shortcutInsetDp*density
        for(left in listOf(true,false)){
            val id=LockShortcutPolicy.read(context,left) // [BARU]
            if(!LockShortcutPolicy.visible(id))continue
            val x=if(left)inset else w-inset
            if(!LiquidCardGlass.control(context,canvas,wallpaper,w,h,RectF(x-radius,cy-radius,x+radius,cy+radius),radius)){
                paint.reset();paint.isAntiAlias=true;paint.color=WallpaperPalette.now?.let{it.card and 0xe0ffffff.toInt()}?:0xc2222936.toInt()
                canvas.drawCircle(x,cy,radius,paint) // [BARU] Same shape as live.
            }
            icon(context,canvas,id,x,cy,density,paint)
        }
    }

    fun dots(canvas:Canvas,w:Float,top:Float,density:Float,paint:Paint){
        for(i in -1..1){
            val x=w/2+i*48*density
            val cy=top+24*density
            paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE
            paint.strokeWidth=1.6f*density;paint.color=Color.WHITE
            canvas.drawRoundRect(RectF(x-8*density,cy-7*density,x+8*density,cy+5*density),4*density,4*density,paint)
            canvas.drawLine(x-3*density,cy+5*density,x-6*density,cy+9*density,paint)
        }
    }
}
