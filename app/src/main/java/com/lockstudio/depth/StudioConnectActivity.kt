package com.lockstudio.depth

import android.content.Context
import android.content.Intent
import java.text.DateFormat
import java.util.Date
import studio.connect.Budget
import studio.connect.Ease
import studio.connect.Level
import studio.connect.Line
import studio.connect.Share
import studio.connect.Status
import studio.connect.Style
import studio.connect.Topic
import studio.connect.WallMode

/** [BARU] What LockStudio shares with the launcher. The launcher has the fuller screen; here is all that is needed to see, change or end it. */
class StudioConnectActivity : StudioPage() {
    private val link get() = StudioLink.get(this)
    private val redraw: () -> Unit = { runOnUiThread { if (hasWindowFocus() && !touching) refresh() } }
    private var touching = false

    override fun onStart() { super.onStart(); link.listeners += redraw; link.check() }
    override fun onStop() { link.listeners -= redraw; super.onStop() }
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
        touching = e.actionMasked != android.view.MotionEvent.ACTION_UP && e.actionMasked != android.view.MotionEvent.ACTION_CANCEL
        return super.dispatchTouchEvent(e)
    }

    override fun build() {
        val doc = link.doc; val s = link.status
        title("Studio Connect", t("LockStudio dan launcher kekal dua aplikasi berasingan. Jika satu dimatikan atau dibuang, yang lain terus berfungsi.",
            "LockStudio and the launcher stay two separate apps. If one is switched off or removed, the other keeps working."))
        val main = section(t("Sambungan", "Connection"))
        row(main, status(this, s), detail(s)) { link.check() }
        toggle(main, t("Benarkan sambungan", "Allow the connection"), link.enabled) { link.connect(it) }
        if (link.safe) row(main, t("Hidupkan semula", "Turn on again"), t("Ditutup selepas dua kegagalan berturut-turut", "Closed after two failures in a row")) { link.connect(true) }

        val level = section(t("Prestasi", "Performance"))
        row(level, t("Profil", "Profile"), level(doc.level)) {
            choose(t("Profil", "Profile"), Level.entries.map { level(it) + "\n" + about(it) }, doc.level.ordinal) { i -> link.change(Topic.SWITCHES) { it.switches(Level.entries[i]) } }
        }
        val why = StudioStrain.budget(this, doc).why
        if (why != Budget.Why.NONE && why != Budget.Why.LEVEL) note(t("Kesan dikurangkan sekarang: ", "Effects are reduced now: ") + reason(why))

        val share = section(t("Apa yang disegerakkan", "What is kept in step"))
        for (x in Share.entries) toggle(share, name(x) + if (x !in doc.level.shares) t(" (rehat dalam Eco)", " (rests in Eco)") else "", doc.wants(x)) { on -> link.change(Topic.SWITCHES) { it.switches(change = mapOf(x to on)) } }
        note(t("Jam, Depth, widget, butang dan notifikasi tidak disambungkan. Semuanya ditetapkan di LockStudio sahaja.", "Clock, depth, widgets, buttons and notifications are not linked. They are set in LockStudio alone."), share) // [BARU]

        val focus = section(t("Mod fokus", "Focus modes"))
        toggle(focus, t("Mod LockStudio turut menukar launcher", "A LockStudio mode also changes the launcher"), doc.lockLeads) { on -> link.change(Topic.LINKS) { it.links(lockLeads = on) } }
        val names = FocusModes.list(this).associate { it.id to it.name }
        val tied = doc.pairs.mapNotNull { names[it.lock] }
        row(focus, t("Mod yang dipadankan", "Matched modes"), if (tied.isEmpty()) t("Belum ada. Padankan dalam launcher: Tetapan, Studio Connect.", "None yet. Match them in the launcher: Settings, Studio Connect.") else tied.joinToString(", ")) { openLauncher() }

        val wall = section(t("Wallpaper", "Wallpaper"))
        row(wall, t("Hubungan wallpaper", "Wallpaper link"), wall(doc.wall)) {
            choose(t("Hubungan wallpaper", "Wallpaper link"), WallMode.entries.map { wall(it) + "\n" + aboutWall(it) }, doc.wall.ordinal) { i -> link.change(Topic.WALL) { it.wall(WallMode.entries[i]) } }
        }

        val m = doc.motion; val motion = section(t("Animasi selepas buka kunci", "Motion after unlocking"))
        fun set(f: (studio.connect.Motion) -> studio.connect.Motion) = link.change(Topic.MOTION) { f(it.motion).toJson() }
        toggle(motion, t("Hidupkan", "On"), m.on) { on -> set { it.copy(on = on) } }
        row(motion, t("Animasi", "Animation"), style(m.style)) { choose(t("Animasi", "Animation"), Style.entries.map(::style), m.style.ordinal) { i -> set { it.copy(style = Style.entries[i]) } } }
        row(motion, t("Rentak", "Pace"), ease(m.ease)) { choose(t("Rentak", "Pace"), Ease.entries.map(::ease), m.ease.ordinal) { i -> set { it.copy(ease = Ease.entries[i]) } } }
        note(t("Tempoh, kekuatan, blur dan zoom boleh dicuba secara langsung dalam launcher. Animasi hanya bermula selepas Android sendiri membuka kunci.",
            "Duration, strength, blur and zoom can be tried live in the launcher. The motion starts only after Android itself has unlocked."), motion)

        val more = section(t("Lanjutan", "Advanced"))
        row(more, t("Buka launcher", "Open the launcher")) { openLauncher() }
        row(more, t("Set semula Studio Connect", "Reset Studio Connect"), t("Tetapan dan mod fokus kedua-dua aplikasi tidak disentuh", "Settings and focus modes of both apps are not touched")) {
            confirm(t("Set semula Studio Connect?", "Reset Studio Connect?"), t("Hanya tetapan perkongsian dan padanan mod dibuang, dalam kedua-dua aplikasi.", "Only what is shared and which modes are matched is cleared, in both apps."), t("Set semula", "Reset")) { link.reset() }
        }
        val lines = link.log.takeLast(12).reversed()
        if (lines.isNotEmpty()) { val f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT); note(lines.joinToString("\n") { f.format(Date(it.at)) + "  " + told(it, names) }, section(t("Sejarah", "History"))) }
    }

    private fun openLauncher() { link.found.pkg.takeIf { it.isNotEmpty() }?.let { packageManager.getLaunchIntentForPackage(it) }?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } ?: say(t("Launcher belum dipasang.", "The launcher is not installed.")) }

    private fun detail(s: Status) = when (s) {
        Status.CONNECTED -> t("Launcher ${link.found.version}. Tekan untuk semak semula.", "Launcher ${link.found.version}. Tap to check again.")
        Status.ABSENT -> t("LockStudio berfungsi seperti biasa tanpanya.", "LockStudio works as usual without it.")
        Status.OLD -> t("Kemas kini launcher (${link.found.version}) untuk menyambung.", "Update the launcher (${link.found.version}) to connect.")
        Status.STRANGER -> t("Aplikasi itu tidak ditandatangani dengan kunci yang betul, jadi tiada apa dikongsi.", "That app is not signed with the right key, so nothing is shared.")
        Status.UNLIKE -> t("Versi kedua-dua aplikasi terlalu berbeza. Kemas kini kedua-duanya.", "The two versions are too different. Update both.")
        else -> t("Tekan untuk cuba semula.", "Tap to try again.")
    }
    private fun level(l: Level) = when (l) { Level.ECO -> "Eco"; Level.BALANCED -> t("Seimbang", "Balanced"); Level.CINEMATIC -> t("Sinematik", "Cinematic"); Level.CUSTOM -> t("Tersuai", "Custom") }
    private fun about(l: Level) = when (l) { Level.ECO -> t("Mod fokus dan konfigurasi sahaja", "Focus and settings only"); Level.BALANCED -> t("Fokus, wallpaper dan animasi yang menyesuaikan diri", "Focus, wallpaper and motion that adapts")
        Level.CINEMATIC -> t("Semua kesan yang telefon mampu", "Every effect the phone can manage"); Level.CUSTOM -> t("Had sendiri, ditetapkan dalam launcher", "Your own limits, set in the launcher") }
    private fun name(s: Share) = when (s) { Share.FOCUS -> t("Mod fokus", "Focus mode"); Share.WALLPAPER -> t("Keadaan wallpaper", "Wallpaper state"); Share.CONTINUITY -> t("Wallpaper bersambung", "Wallpaper continuity"); Share.TRANSITION -> t("Animasi buka kunci", "Unlock transition")
        Share.AUTOMATION -> t("Profil automasi", "Automation profiles") }
    private fun wall(m: WallMode) = when (m) { WallMode.INDEPENDENT -> t("Berasingan", "Independent"); WallMode.LINKED -> t("Dipautkan", "Linked"); WallMode.REACTIVE -> t("Ikut fokus", "Focus reactive") }
    private fun aboutWall(m: WallMode) = when (m) { WallMode.INDEPENDENT -> t("Setiap skrin guna gambarnya sendiri", "Each screen keeps its own picture"); WallMode.LINKED -> t("Lockscreen guna gambar launcher", "The lock screen takes the launcher's picture"); WallMode.REACTIVE -> t("Hanya semasa mod fokus yang ada gambar sendiri", "Only while a focus mode with a picture of its own is on") }
    private fun style(s: Style) = when (s) { Style.ZOOM -> "Cinematic Zoom"; Style.REVEAL -> "Depth Reveal"; Style.FLUID -> "Fluid Morph"; Style.DISSOLVE -> "Soft Dissolve"; Style.GLASS -> "Glass Transition"; Style.PARALLAX -> "Parallax Shift"; Style.OBJECT -> "Object Focus"; Style.AMBIENT -> "Ambient Fade" }
    private fun ease(e: Ease) = when (e) { Ease.SMOOTH -> t("Licin", "Smooth"); Ease.SOFT -> t("Lembut", "Soft"); Ease.SPRING -> t("Pegas", "Spring"); Ease.LINEAR -> t("Sekata", "Even") }
    private fun reason(w: Budget.Why) = when (w) { Budget.Why.HOT -> t("telefon panas", "the phone is hot"); Budget.Why.WARM -> t("telefon suam", "the phone is warm"); Budget.Why.SAVER -> t("penjimat bateri hidup", "battery saver is on"); Budget.Why.BATTERY -> t("bateri rendah", "the battery is low"); Budget.Why.MEMORY -> t("memori terhad", "memory is short"); Budget.Why.STILL -> t("animasi Android dimatikan", "Android's animations are off"); else -> "" }
    private fun told(l: Line, names: Map<String, String>) = when (l.what) {
        "followed" -> t("Ikut launcher: ", "Followed the launcher: ") + (names[l.detail] ?: t("Biasa", "Normal")); "hand" -> t("Dipilih di sini: ", "Chosen here: ") + (names[l.detail] ?: t("Biasa", "Normal")); "self" -> t("Rutin: ", "Routine: ") + (names[l.detail] ?: t("Biasa", "Normal"))
        "clash" -> t("Diubah di dua tempat, yang terbaru dikekalkan: ", "Changed in both, the later one stays: ") + l.detail; "crash" -> t("Aplikasi terhenti semasa segerak", "The app stopped while syncing"); "mended" -> t("Fail tetapan dibaiki", "The settings file was repaired")
        "on" -> t("Disambungkan", "Connected"); "off" -> t("Diputuskan", "Disconnected"); "reset" -> t("Diset semula", "Reset"); "unreachable" -> t("Launcher tidak menjawab: ", "The launcher did not answer: ") + l.detail; "wall" -> t("Wallpaper launcher diambil", "Took the launcher's wallpaper"); "wallback" -> t("Wallpaper asal dikembalikan", "Own wallpaper brought back")
        else -> l.what + if (l.detail.isEmpty()) "" else ": " + l.detail
    }

    companion object {
        internal fun status(c: Context, s: Status): String { fun t(ms: String, en: String) = if (StudioLocale.ms(c)) ms else en
            return when (s) { Status.CONNECTED -> t("Bersambung", "Connected"); Status.ABSENT -> t("Launcher belum dipasang", "The launcher is not installed"); Status.STRANGER -> t("Launcher tidak dikenali", "Unknown launcher"); Status.OLD -> t("Launcher terlalu lama", "The launcher is too old")
                Status.OFF -> t("Dimatikan di sini", "Off here"); Status.OFF_THERE -> t("Dimatikan dalam launcher", "Off in the launcher"); Status.SAFE -> "Safe Mode"; Status.SAFE_THERE -> t("Launcher dalam Safe Mode", "The launcher is in Safe Mode"); Status.UNLIKE -> t("Versi tidak serasi", "Versions do not match")
                Status.RESTING -> t("Launcher tidak menjawab, dicuba lagi kemudian", "No answer, trying again later"); Status.WAITING -> t("Belum bersambung", "Not connected yet") } }
    }
}

/** [BARU] The phone's state for the guards of Studio Connect, taken from what LockStudio already watches. */
internal object StudioStrain {
    fun of(c: Context): studio.connect.Strain {
        val a = c.getSystemService(android.app.ActivityManager::class.java)
        val b = c.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra("level", -1) ?: -1; val scale = b?.getIntExtra("scale", 100)?.coerceAtLeast(1) ?: 100
        return studio.connect.Strain(LockPerformance.thermal(c), LockPerformance.saving(c), if (level < 0) 100 else level * 100 / scale, (b?.getIntExtra("plugged", 0) ?: 0) != 0,
            android.app.ActivityManager.MemoryInfo().also { a.getMemoryInfo(it) }.lowMemory, a.isLowRamDevice, !IntelligentStudio.motion(c))
    }
    fun budget(c: Context, d: studio.connect.Shared) = Budget.of(d, of(c))
}
