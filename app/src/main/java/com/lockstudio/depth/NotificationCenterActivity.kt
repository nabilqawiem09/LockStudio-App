package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// [BARU] Authenticated notification center. This is never a show-when-locked
// Activity. Replies are user-written and sent via the original RemoteInput.
class NotificationCenterActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var launchReplyHandled = false
    private var last: List<LockNotificationService.Companion.Entry>? = null
    private val expandedKeys=mutableSetOf<String>() // [BARU] Keep the chosen card open across live refreshes.
    private var initialTargetHandled=false
    private lateinit var root: LinearLayout
    private val tick = object : Runnable {
        override fun run() {
            if (!LockNotificationService.unlocked(this@NotificationCenterActivity)) {
                closePrivate()
                return
            }
            if (dialog?.isShowing != true) refresh()
            handler.postDelayed(this, 750L)
        }
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!LockNotificationService.unlocked(this)) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
            setBackgroundColor(if(StudioAppearance.light(this@NotificationCenterActivity)) 0xfff0f2f5.toInt() else 0xff11151d.toInt())
        }
        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    private fun label(parent: LinearLayout, value: String, size: Float, bold: Boolean = false) {
        parent.addView(TextView(this).apply {
            text = value
            textSize = size
            setTextColor(StudioAppearance.ink(this@NotificationCenterActivity))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
        })
    }
    private fun button(parent: LinearLayout, name: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = name
            isAllCaps = false
            setOnClickListener {
                if (LockNotificationService.unlocked(this@NotificationCenterActivity)) action()
                else closePrivate()
            }
        })
    }

    private fun refresh() {
        if (!::root.isInitialized || !LockNotificationService.unlocked(this)) return
        val target = intent.getStringExtra("notification_key")
        val raw=LockNotificationService.entries(this)
        val targetChat=raw.firstOrNull{it.key==target}?.chatIdentity
        val entries=IosNotificationCard.conversations(raw).sortedBy{if(it.key==target||(targetChat!=null&&it.chatIdentity==targetChat))0 else 1}
        if(!initialTargetHandled&&target!=null){
            val selected=entries.firstOrNull{it.key==target||(targetChat!=null&&it.chatIdentity==targetChat)}
            if(selected!=null){expandedKeys.add(selected.chatIdentity?:selected.key);initialTargetHandled=true} // [BARU]
        }
        if (last == entries) return
        last = entries
        root.removeAllViews()
        label(root, StudioLocale.t(this,"Notifikasi LockStudio"), 25f, true)
        label(root, StudioLocale.t(this,"Telefon telah disahkan. Notifikasi aktif daripada aplikasi asal."), 13f)
        if (!LockNotificationService.connected) {
            label(root, StudioLocale.t(this,"Notification Access belum bersambung."), 15f)
            button(root, StudioLocale.t(this,"Buka Notification Access")) {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        } else if (entries.isEmpty()) {
            label(root, StudioLocale.t(this,"Tiada notifikasi aktif."), 15f)
        }
        for (entry in entries) {
            // [BARU] Inflate the supplied XML card in the authenticated center.
            val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            root.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
            val summary=layoutInflater.inflate(R.layout.item_ios_notification,card,false)
            IosNotificationCard.bind(this,summary,entry)
            card.addView(summary)
            // [BARU] The new summary is compact by default; expand only its own conversation.
            val expandedId=entry.chatIdentity?:entry.key // [BARU]
            val details=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=if(expandedId in expandedKeys)android.view.View.VISIBLE else android.view.View.GONE;setPadding(dp(14),0,dp(14),dp(8))}
            val more=Button(this).apply{
                text=if(expandedId in expandedKeys)if(StudioLocale.ms(this@NotificationCenterActivity))"Tutup" else "Close" else if(StudioLocale.ms(this@NotificationCenterActivity))"Baca lanjut" else "Read more"
                isAllCaps=false
                setOnClickListener{
                    if(!LockNotificationService.unlocked(this@NotificationCenterActivity)){closePrivate();return@setOnClickListener}
                    val show=details.visibility!=android.view.View.VISIBLE
                    if(show)expandedKeys.add(expandedId) else expandedKeys.remove(expandedId) // [BARU]
                    details.visibility=if(show)android.view.View.VISIBLE else android.view.View.GONE
                    text=if(StudioLocale.ms(this@NotificationCenterActivity))if(show)"Tutup" else "Baca lanjut" else if(show)"Close" else "Read more"
                }
            }
            card.addView(more);card.addView(details)
            summary.setOnClickListener{more.performClick()} // [BARU] Tap the summary itself to expand.
            if(entry.chatMessages.size>1){
                for(message in entry.chatMessages){
                    val row=LinearLayout(this).apply{
                        orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(6),dp(12),dp(6))
                        background=android.graphics.drawable.GradientDrawable().apply{
                            cornerRadius=dp(14).toFloat()
                            setColor(if(NotificationLooks.light(this@NotificationCenterActivity))0xffe7e7eb.toInt() else 0xff222226.toInt())
                        }
                    }
                    val stamp=if(message.timestamp>0L)android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(message.timestamp)) else ""
                    val light=NotificationLooks.light(this)
                    row.addView(TextView(this).apply{text=message.sender+"  "+stamp;textSize=12f;typeface=Typeface.DEFAULT_BOLD;setTextColor(IosNotificationCard.secondary(light))})
                    row.addView(TextView(this).apply{text=message.body;textSize=14f;setTextColor(IosNotificationCard.primary(light));setPadding(0,dp(4),0,0)})
                    details.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
                }
            }else if(entry.body.isNotBlank())label(details,entry.body,14f)
            // [BARU] Actual notification picture, if the source app supplied one.
            entry.image?.let { bitmap ->
                details.addView(android.widget.ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    contentDescription = "Gambar notifikasi"
                }, LinearLayout.LayoutParams(-1, dp(190)))
            }
            if (entry.canOpen) button(card, StudioLocale.t(this,"Buka")) {
                if (LockNotificationService.open(this, entry.key)) finish()
                else Toast.makeText(this, StudioLocale.t(this,"Notifikasi tidak tersedia. Buka aplikasi asal."), Toast.LENGTH_SHORT).show()
            }
            if (entry.replyLabel != null) button(card, "Balas • " + entry.replyLabel) {
                showReply(entry)
            }
        }
        button(root, StudioLocale.t(this,"Tutup")) { finish() }
        if (!launchReplyHandled && intent.getBooleanExtra("notification_reply", false)) {
            launchReplyHandled = true
            LockNotificationService.entries(this).firstOrNull { it.key == target && it.replyLabel != null }?.let { entry ->
                root.post { if (!isFinishing && LockNotificationService.unlocked(this)) showReply(entry) }
            }
        }
    }

    private fun showReply(entry: LockNotificationService.Companion.Entry) {
        if (!LockNotificationService.unlocked(this)) return
        val input = EditText(this).apply {
            hint = "Tulis balasan"
            maxLines = 5
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(2000))
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Balas • " + entry.title.ifBlank{entry.app})
            .setView(input)
            .setNegativeButton(StudioLocale.t(this,"Batal"), null)
            .setPositiveButton(StudioLocale.t(this,"Hantar")) { _, _ ->
                val message = input.text.toString()
                if (!LockNotificationService.unlocked(this)) closePrivate()
                else if (LockNotificationService.reply(this, entry.key, message, entry.postTime)) {
                    Toast.makeText(this, StudioLocale.t(this,"Balasan diserahkan kepada aplikasi asal."), Toast.LENGTH_SHORT).show()
                    last = null
                    refresh()
                } else Toast.makeText(this, StudioLocale.t(this,"Balasan tidak dapat dihantar. Cuba buka aplikasi asal."), Toast.LENGTH_SHORT).show()
            }.create()
        dialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog?.show()
        dialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun closePrivate() {
        dialog?.dismiss()
        if (::root.isInitialized) root.removeAllViews()
        last = null
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (!LockNotificationService.unlocked(this)) closePrivate()
        else {
            last = null
            handler.removeCallbacks(tick)
            handler.post(tick)
        }
    }
    override fun onPause() {
        handler.removeCallbacks(tick)
        dialog?.dismiss()
        if (::root.isInitialized) root.removeAllViews()
        last = null
        super.onPause()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        dialog?.dismiss()
        dialog = null
        last = null
        super.onDestroy()
    }
}

internal fun openAuthenticatedNotifications(context: Context, key: String? = null, reply: Boolean = false) {
    if (!LockNotificationService.unlocked(context)) return
    context.startActivity(Intent(context, NotificationCenterActivity::class.java)
        .putExtra("notification_key", key)
        .putExtra("notification_reply", reply)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
