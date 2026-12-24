package com.lockstudio.depth

import android.content.Context
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// [BARU] Shared settings card system. Presentation only; callers own all actions.
internal object StudioSettingsUi {
    fun dp(c:Context,n:Int)=FlowUi.dp(c,n)
    fun section(root:LinearLayout,title:String):LinearLayout{
        val c=root.context
        root.addView(TextView(c).apply{
            text=title;textSize=15f;setTextColor(FlowUi.ink(c));typeface=FlowUi.medium
            setPadding(dp(c,6),dp(c,20),dp(c,6),dp(c,10))
        })
        return FlowGroup(c).also{root.addView(it,LinearLayout.LayoutParams(-1,-2))}
    }
    fun row(parent:LinearLayout,title:String,action:()->Unit):Button{
        val c=parent.context
        return Button(c).apply{
            FlowUi.rowStyle(this);FlowUi.row(this,title);contentDescription=text.toString()
            setPadding(dp(c,2),dp(c,10),dp(c,2),dp(c,10))
            setOnClickListener{performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);action()}
            parent.addView(this,LinearLayout.LayoutParams(-1,-2))
        }
    }
}
