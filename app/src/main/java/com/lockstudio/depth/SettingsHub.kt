package com.lockstudio.depth

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

/** [BARU] The eight places every setting belongs to. */
internal enum class SettingsCategory(private val ms: String, private val en: String, private val msAbout: String, private val enAbout: String) {
    APPEARANCE("Studio Rupa", "Appearance Studio", "Jam, warna, material dan tema", "Clock, colours, materials and theme"),
    DEPTH("Studio Depth", "Depth Studio", "Mod depth, Aquatic dan mask", "Depth modes, Aquatic and masks"),
    WALLPAPER("Studio Wallpaper", "Wallpaper Studio", "Gambar, video, penapis dan kualiti", "Picture, video, filters and quality"),
    WIDGETS("Widget & Aktiviti Langsung", "Widget & Live Activities", "Widget, waktu solat dan Now Bar", "Widgets, prayer times and the Now Bar"),
    NOTIFICATIONS("Studio Notifikasi", "Notification Studio", "Gaya, susunan dan privasi", "Style, order and privacy"),
    AUTOMATION("Automasi Pintar", "Smart Automation", "Mod fokus, rutin dan jadual", "Focus modes, routines and schedules"),
    LOCKSCREEN("Sistem Lockscreen", "Lockscreen System", "Enjin, kesan, bunyi dan shortcut", "Engine, effects, sounds and shortcuts"),
    SYSTEM("Pengurusan Sistem", "System Management", "Diagnostik, backup, kebenaran dan prestasi", "Diagnostics, backup, permissions and performance");

    fun label(malay: Boolean) = if (malay) ms else en
    fun about(malay: Boolean) = if (malay) msAbout else enAbout

    companion object {
        /** Controls that stand on a page of another category. */
        private val moved = mapOf("focus_modes" to AUTOMATION, "profiles" to AUTOMATION, "gestures" to LOCKSCREEN, "recovery" to SYSTEM)
        fun of(key: String?, place: SettingsCategory) = moved[key] ?: place
    }
}

/** Where a group of the dashboard belongs. Advanced groups are left out of the basic view, never out of the search. */
internal class SettingsPlace(val category: SettingsCategory, val title: String, val advanced: Boolean, val tiles: Boolean = false)

/** The remembered favourites and last used settings. */
internal object SettingsMemory {
    private const val BREAK = "\n"
    const val RECENT = "settings_recent"
    const val FAVOURITES = "settings_favourites"
    const val ADVANCED = "settings_advanced"
    fun read(saved: String?) = saved.orEmpty().split(BREAK).filter { it.isNotBlank() }
    fun write(ids: List<String>) = ids.joinToString(BREAK)
    fun used(ids: List<String>, id: String, room: Int = 6) = (listOf(id) + (ids - id)).take(room)
    fun toggled(ids: List<String>, id: String, room: Int = 24) = if (id in ids) ids - id else (ids + id).takeLast(room)
}

/**
 * Finds the original controls of the dashboard and the screens they open. It never copies a setting:
 * every row leads to the one control that owns it.
 */
internal class SettingsHub(private val a: Activity, private val roots: List<LinearLayout>, private val pages: List<ScrollView>, private val groups: Map<View, View>,
                           private val places: Map<View, SettingsPlace>, private val targets: Map<String, Pair<Int, TextView>>, private val navigate: (Int) -> Unit) {
    private class Entry(val id: String, val title: String, val value: String, val category: SettingsCategory, val group: String, val advanced: Boolean, val words: String, val open: () -> Unit)
    private class Screen(val id: String, val category: SettingsCategory, val ms: String, val en: String, val words: String, val type: Class<out Activity>)

    private val ms = StudioLocale.ms(a)
    private fun t(malay: String, english: String) = if (ms) malay else english
    private val prefs = DepthStore.prefs(a)
    private fun ids(key: String) = SettingsMemory.read(prefs.getString(key, null))
    private fun dp(n: Int) = FlowUi.dp(a, n)

    private val screens = listOf(
        Screen("digits", SettingsCategory.APPEARANCE, "Setiap angka jam", "Single clock digits", "digit angka nombor number", DigitEditorActivity::class.java),
        Screen("routines", SettingsCategory.AUTOMATION, "Rutin", "Routines", "automatik automatic jadual schedule masa time mengecas charging wifi bluetooth", RoutinesActivity::class.java),
        Screen("connect", SettingsCategory.AUTOMATION, "Studio Connect", "Studio Connect", "launcher spatial flow sambung connect segerak sync fokus focus transition animasi", StudioConnectActivity::class.java),
        Screen("prayer", SettingsCategory.WIDGETS, "Waktu solat, Hijri dan kiblat", "Prayer times, Hijri and qibla", "jakim zon zone azan subuh fajr kiblat", PrayerActivity::class.java),
        Screen("rules", SettingsCategory.NOTIFICATIONS, "Orang penting, susunan dan sejarah", "Important people, order and history", "peraturan rules priority privasi privacy", NotificationRulesActivity::class.java),
        Screen("gesture_page", SettingsCategory.LOCKSCREEN, "Gesture dan mod poket", "Gestures and pocket mode", "double tap swipe leret tekan", LockGesturesActivity::class.java),
        Screen("diagnostics", SettingsCategory.SYSTEM, "Pusat diagnostik", "Diagnostics center", "fps memori memory cache safe mode selamat repair baiki reset laporan report", DiagnosticsActivity::class.java),
        Screen("backup", SettingsCategory.SYSTEM, "Backup dan pulihkan", "Backup and restore", "sandaran export import", BackupActivity::class.java))
    /** Rows of the dashboard that only open one of [screens]. */
    private val doubles = setOf(DigitLooks.KEY, "notification_rules", "gestures", "recovery")

    private fun entries(): List<Entry> {
        val keys = targets.entries.groupBy({ it.value.second as View }, { it.key })
        val out = screens.map { s -> Entry("s:" + s.id, t(s.ms, s.en), "", s.category, "", false, s.words + " " + s.ms + " " + s.en) { a.startActivity(Intent(a, s.type)) } }.toMutableList()
        // The gallery has filters and page buttons rather than settings.
        out.add(Entry("s:gallery", t("Koleksi jam", "Clock collection"), "", SettingsCategory.APPEARANCE, "", false, "gaya style face muka analog digital") { navigate(1) })
        out.add(Entry("s:widgets", t("Pilih widget", "Choose widgets"), "", SettingsCategory.WIDGETS, "", false, "galeri gallery") { navigate(5) })
        fun add(v: View, tab: Int, text: String, place: SettingsPlace?) {
            val key = keys[v]?.firstOrNull()
            // The gallery tiles repeat the same buttons for every widget.
            if (place == null || key in doubles || key == null && place.tiles) return
            val head = text.substringBefore('\n').trim().removeSuffix("›").trim()
            if (head.isEmpty()) return
            val value = if (v is CompoundButton) t(if (v.isChecked) "Hidup" else "Mati", if (v.isChecked) "On" else "Off") else text.substringAfter('\n', "")
            val category = SettingsCategory.of(key, place.category)
            out.add(Entry(if (key != null) "k:$key" else "t:$tab:$head", head, value, category, if (category == place.category) place.title else "", place.advanced, place.title) { reveal(tab, v) })
        }
        fun collect(v: View, tab: Int, place: SettingsPlace?) {
            // Collapsed groups stay in; settings of other depth modes do not.
            if (v.visibility != View.VISIBLE && v !in groups && v !in roots) return
            val here = places[v] ?: place
            if (v is Button) add(v, tab, v.text.toString(), here)
            else if (v is SeekBar) add(v, tab, v.contentDescription?.toString().orEmpty(), here)
            if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), tab, here)
        }
        roots.forEachIndexed { i, root -> collect(root, i, null) }
        return out.distinctBy { it.id }
    }

    /** Opens the group and scrolls to the control. Never changes a setting. */
    private fun reveal(tab: Int, target: View) {
        if (tab !in pages.indices) return
        navigate(tab)
        var current: View? = target
        while (current != null) {
            val heading = groups[current]
            if (heading != null && current.visibility != View.VISIBLE) heading.performClick()
            current = current.parent as? View
        }
        pages[tab].post {
            if (!target.isAttachedToWindow) return@post
            val rect = android.graphics.Rect(0, 0, target.width, target.height)
            pages[tab].offsetDescendantRectToMyCoords(target, rect)
            pages[tab].smoothScrollTo(0, (rect.top - dp(72)).coerceAtLeast(0))
            // A short glow shows which of many rows was meant.
            target.isPressed = true
            target.postDelayed({ target.isPressed = false }, 700L)
            target.announceForAccessibility((target as? TextView)?.text ?: target.contentDescription ?: "")
        }
    }

    fun show(category: SettingsCategory? = null, typing: Boolean = false) {
        val all = entries()
        var open = category
        lateinit var draw: () -> Unit
        val dialog = object : Dialog(a, a.theme.let { R.style.Theme_LockStudio_Premium }) {
            @Deprecated("Deprecated in Java")
            override fun onBackPressed() { if (open != null && category == null) { open = null; draw() } else dismiss() }
        }
        dialog.context.theme.applyStyle(FlowAccent.style(prefs), true)
        val c = dialog.context
        val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(28)) }
        val scroll = ScrollView(c).apply { fitsSystemWindows = true; setBackgroundColor(FlowUi.background(c)); addView(root) }

        fun row(parent: LinearLayout, e: Entry, path: Boolean) {
            val star = if (e.id in ids(SettingsMemory.FAVOURITES)) "★ " else ""
            val where = if (path) listOf(e.category.label(ms), e.group).filter { it.isNotBlank() }.distinct().joinToString(" · ") else ""
            val b = StudioSettingsUi.row(parent, e.title) {
                prefs.edit().putString(SettingsMemory.RECENT, SettingsMemory.write(SettingsMemory.used(ids(SettingsMemory.RECENT), e.id))).apply()
                dialog.dismiss(); e.open()
            }
            FlowUi.row(b, star + e.title, listOf(e.value, where).filter { it.isNotBlank() }.joinToString("\n"))
            b.contentDescription = b.text.toString()
            b.setOnLongClickListener {
                prefs.edit().putString(SettingsMemory.FAVOURITES, SettingsMemory.write(SettingsMemory.toggled(ids(SettingsMemory.FAVOURITES), e.id))).apply()
                draw(); true
            }
        }
        fun heading(text: String, about: String) {
            root.addView(TextView(c).apply { this.text = text; textSize = 28f; typeface = FlowUi.medium; setTextColor(FlowUi.ink(c)); setPadding(dp(6), dp(8), dp(6), dp(4)) })
            root.addView(TextView(c).apply { this.text = about; textSize = 14f; setTextColor(FlowUi.muted(c)); setPadding(dp(6), dp(2), dp(6), dp(8)) })
        }
        fun home() {
            heading(t("Semua tetapan", "All settings"), t("Tekan lama mana-mana tetapan untuk jadikan kegemaran.", "Touch and hold any setting to make it a favourite."))
            val input = EditText(c).apply { hint = t("Cari tetapan…", "Search settings…"); setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT }
            root.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            root.addView(body, LinearLayout.LayoutParams(-1, -2))
            fun fill(q: String) {
                body.removeAllViews()
                val words = q.trim().lowercase(Locale.ROOT).split(' ').filter { it.isNotEmpty() }
                if (words.isNotEmpty()) {
                    val found = all.filter { e -> val text = (e.title + " " + e.words + " " + e.category.label(ms)).lowercase(Locale.ROOT); words.all { it in text } }
                        .sortedByDescending { it.title.lowercase(Locale.ROOT).contains(words[0]) }.take(60)
                    StudioSettingsUi.section(body, if (found.isEmpty()) t("Tiada hasil", "No results") else t("${found.size} hasil", "${found.size} results")).let { box -> found.forEach { row(box, it, true) } }
                    if (found.isEmpty()) body.addView(TextView(c).apply {
                        text = t("Tetapan untuk satu mod depth hanya keluar bila mod itu dipilih.", "Settings of one depth mode appear only while that mode is chosen.")
                        textSize = 13f; setTextColor(FlowUi.muted(c)); setPadding(dp(6), dp(4), dp(6), 0)
                    })
                    return
                }
                val byId = all.associateBy { it.id }
                fun list(key: String, title: String) = ids(key).mapNotNull { byId[it] }.takeIf { it.isNotEmpty() }?.let { found ->
                    StudioSettingsUi.section(body, title).let { box -> found.forEach { row(box, it, true) } }
                }
                list(SettingsMemory.FAVOURITES, t("Kegemaran", "Favourites"))
                StudioSettingsUi.section(body, t("Kategori", "Categories")).let { box ->
                    for (item in SettingsCategory.entries) FlowUi.row(StudioSettingsUi.row(box, item.label(ms)) { open = item; draw() }, item.label(ms), item.about(ms))
                }
                list(SettingsMemory.RECENT, t("Baru digunakan", "Recently used"))
            }
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { fill(s?.toString().orEmpty()) }
                override fun afterTextChanged(s: Editable?) {}
            })
            fill("")
            if (typing) input.requestFocus()
        }
        fun page(item: SettingsCategory) {
            heading(item.label(ms), item.about(ms))
            val advanced = prefs.getBoolean(SettingsMemory.ADVANCED, false)
            root.addView(android.widget.Switch(c).apply {
                text = t("Tunjuk tetapan lanjutan", "Show advanced settings"); textSize = 15f; setTextColor(FlowUi.ink(c)); showText = false
                minHeight = dp(52); minimumHeight = dp(52); setPadding(dp(6), 0, dp(6), 0); isChecked = advanced
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(SettingsMemory.ADVANCED, on).apply(); draw() }
            })
            val mine = all.filter { it.category == item && (advanced || !it.advanced) }
            for ((group, rows) in mine.groupBy { it.group }) StudioSettingsUi.section(root, group.ifEmpty { t("Skrin", "Screens") }).let { box -> rows.forEach { row(box, it, false) } }
            val hidden = all.count { it.category == item && it.advanced }
            if (!advanced && hidden > 0) root.addView(TextView(c).apply {
                text = t("$hidden tetapan lanjutan disembunyikan.", "$hidden advanced settings are hidden."); textSize = 13f; setTextColor(FlowUi.muted(c)); setPadding(dp(6), dp(14), dp(6), 0)
            })
        }
        draw = {
            root.removeAllViews()
            open?.let(::page) ?: home()
            scroll.scrollTo(0, 0)
        }
        draw()
        dialog.setContentView(scroll)
        dialog.window?.setLayout(-1, -1)
        if (typing) dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }
}
