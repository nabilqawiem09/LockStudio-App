package com.lockstudio.depth

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt
import studio.connect.Arrival
import studio.connect.Link
import studio.connect.Share
import studio.connect.Status
import studio.connect.WallMode

/**
 * [BARU] The launcher's picture on the lock screen, while the user keeps the two linked. It lies in a folder of its own and only takes the
 * place of the wallpaper where the lock screen is drawn. LockStudio's wallpaper, looks and their settings are never touched by it, so the
 * link can end at any moment and all is as before.
 */
internal object StudioWall {
    const val KEY = "studio_wall"
    private const val BACK = "back"; private const val FRONT = "front"
    private const val EDGE = 2048; private const val MOST = 4096; private const val BYTES = 24_000_000L
    private val shown = Collections.synchronizedMap(WeakHashMap<Bitmap, Boolean>())
    private val work = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "studio-wall") }.apply { allowCoreThreadTimeOut(true) }

    private fun base(c: Context) = File(c.filesDir, "studio_wall")
    fun id(c: Context) = DepthStore.prefs(c).getString(KEY, "").orEmpty()
    /** Masks, contours and clips made for LockStudio's own wallpaper do not fit these layers. */
    fun linked(layers: DepthStore.Layers?) = layers != null && shown.containsKey(layers.background)

    /** Which picture should be on the lock screen, or empty for LockStudio's own. */
    internal fun wanted(link: Link): String {
        if (!link.running || !link.doc.on(Share.WALLPAPER) || link.doc.wall == WallMode.INDEPENDENT) return ""
        // A launcher that merely does not answer right now has not taken its picture back.
        return if (link.status == Status.ABSENT || link.status == Status.STRANGER || link.status == Status.OFF_THERE || link.status == Status.UNLIKE) "" else link.doc.picture
    }

    fun follow(c: Context, link: Link) { work.execute { runCatching { sync(c, link) }.onFailure { Log.w("StudioWall", "The launcher's picture was not taken over", it) }; runCatching { tidy(c) } } }

    /** [BARU] 17.1.0-beta1 and beta2 could lay the launcher's widget material and icons over LockStudio's own. Nothing reads them any more. */
    private fun tidy(c: Context) {
        val p = DepthStore.prefs(c); if (p.contains("studio_look") || p.contains("studio_icons")) p.edit().remove("studio_look").remove("studio_icons").apply()
        File(c.filesDir, "studio_icons").let { if (it.exists()) it.deleteRecursively() }
    }

    private fun sync(c: Context, link: Link) {
        val want = wanted(link); val now = id(c)
        if (want == now && (want.isEmpty() || File(File(base(c), want), BACK).isFile)) return
        if (want.isNotEmpty() && !File(File(base(c), want), BACK).isFile) {
            // Not while the phone is hot or short of memory. The next word from the launcher asks again.
            if (link.status != Status.CONNECTED || !StudioStrain.budget(c, link.doc).pictures) return
            if (!pull(File(base(c), want), link)) return
        }
        check(DepthStore.prefs(c).edit().putString(KEY, want).commit())
        LockDiary.note(if (want.isEmpty()) "own wallpaper again" else "launcher's wallpaper")
        base(c).listFiles()?.filter { it.name != want }?.forEach { it.deleteRecursively() }
    }

    private fun pull(to: File, link: Link): Boolean {
        val part = File(to.path + ".part"); part.deleteRecursively(); check(part.mkdirs())
        try {
            val back = File(part, BACK); if (!take(link, "wall/back", back)) return false
            size(back)
            val front = File(part, FRONT); if (take(link, "wall/front", front) && size(front) != size(back)) front.delete()
            to.deleteRecursively(); return part.renameTo(to)
        } finally { part.deleteRecursively() }
    }

    internal fun take(link: Link, from: String, to: File, most: Long = BYTES): Boolean {
        val f = link.open(from) ?: return false
        ParcelFileDescriptor.AutoCloseInputStream(f).use { i -> to.outputStream().use { o -> bounded(i, most) { b, n -> o.write(b, 0, n) } } }
        return to.length() > 0
    }

    internal fun bounded(i: InputStream, most: Long, put: (ByteArray, Int) -> Unit) {
        val b = ByteArray(65_536); var all = 0L
        while (true) { val n = i.read(b); if (n < 0) return; all += n; if (all > most) throw IOException("Too large"); put(b, n) }
    }

    /** Reads the size alone, and refuses anything that is not a picture of a sensible size. */
    private fun size(f: File): Pair<Int, Int> {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }; android.graphics.BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth !in 64..MOST || o.outHeight !in 64..MOST) throw IOException("Not a wallpaper")
        return o.outWidth to o.outHeight
    }

    /** The linked picture as the lock screen draws it, or null when LockStudio's own is to be used. Off the main thread. */
    fun layers(c: Context): DepthStore.Layers? {
        val id = id(c); if (id.isEmpty()) return null
        val dir = File(base(c), id); val back = File(dir, BACK); val front = File(dir, FRONT)
        return try {
            val (w, h) = size(back); val k = minOf(1f, EDGE / max(w, h).toFloat()); val tw = (w * k).roundToInt(); val th = (h * k).roundToInt()
            fun read(f: File, whole: Boolean) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> if (whole) d.allocator = ImageDecoder.ALLOCATOR_HARDWARE else { d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSize(tw, th) } }
            val picture = read(back, false)
            // Without a known subject nothing stands in front of the clock.
            val subject = if (front.isFile) read(front, false) else Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            DepthStore.Layers(picture, subject, sharp = if (k < 1f) read(back, true) else null).also { l -> shown[picture] = true; WallpaperFrame.set(l, Framing.CENTRED) }
        } catch (e: Exception) { Log.w("StudioWall", "The launcher's picture cannot be read", e); null }
        catch (e: OutOfMemoryError) { Log.w("StudioWall", "No memory for the launcher's picture"); null }
    }
}

/** [BARU] The step from the lock screen to the home screen. It begins only after Android itself says that the phone is unlocked. */
internal object StudioMotion {
    const val HOLD = 140

    /** Tells the launcher to play, and says whether it will. Otherwise the lock screen leaves in its usual way. */
    fun leave(a: Activity, /** The lock screen's picture has faded already. */ faded: Boolean): Boolean = runCatching {
        val link = StudioLink.known ?: return false
        if (!link.on(Share.TRANSITION) || !link.facts.optBoolean("home")) return false
        if (!DepthStore.prefs(a).getBoolean("master_dissolve", true) || !IntelligentStudio.motion(a) || LockPerformance.constrained(a)) return false
        if (!StudioStrain.budget(a, link.doc).fit(link.doc.motion).on) return false
        val same = link.on(Share.CONTINUITY) && !faded
        link.arrive(Arrival(SystemClock.elapsedRealtime(), if (faded) 0 else HOLD, if (same) StudioWall.id(a) else ""))
        true
    }.getOrDefault(false)
}
