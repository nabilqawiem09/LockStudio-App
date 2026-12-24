package com.lockstudio.depth

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// [BARU] Shared settings card system. Presentation only; callers own all actions.
internal object StudioSettingsUi {
    private val gold=0xFFDFC393.toInt()
    private val ink=0xFFF5F2EB.toInt()
    fun dp(c:Context,n:Int)=(n*c.resources.displayMetrics.density+.5f).toInt()
    private fun shape(c:Context,color:Int,r:Int,stroke:Int=0)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(c,r).toFloat()
        if(stroke!=0)setStroke(dp(c,1),stroke)
    }
    fun section(root:LinearLayout,title:String):LinearLayout{
        val c=root.context
        root.addView(TextView(c).apply{
            text=title;textSize=13f;setTextColor(gold);setTypeface(null,Typeface.BOLD)
            setPadding(dp(c,4),dp(c,18),dp(c,4),dp(c,8))
        })
        return LinearLayout(c).apply{
            orientation=LinearLayout.VERTICAL
            background=shape(c,0xFF191B22.toInt(),16,0xFF33343B.toInt())
            setPadding(dp(c,12),dp(c,6),dp(c,12),dp(c,6))
            root.addView(this,LinearLayout.LayoutParams(-1,-2))
        }
    }
    fun row(parent:LinearLayout,title:String,action:()->Unit):Button{
        val c=parent.context
        if(parent.childCount>0)parent.addView(android.view.View(c).apply{setBackgroundColor(0xFF33343B.toInt())},LinearLayout.LayoutParams(-1,dp(c,1)))
        return Button(c).apply{
            text=title+"  ›";contentDescription=title;isAllCaps=false;textSize=15f
            setTextColor(ink);gravity=Gravity.START or Gravity.CENTER_VERTICAL
            minHeight=dp(c,54);minimumHeight=dp(c,54)
            backgroundTintList=null
            background=RippleDrawable(ColorStateList.valueOf(0x26DFC393),null,shape(c,Color.WHITE,12))
            stateListAnimator=null;setPadding(dp(c,5),dp(c,9),dp(c,5),dp(c,9))
            setOnClickListener{performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);action()}
            parent.addView(this,LinearLayout.LayoutParams(-1,-2))
        }
    }
}
