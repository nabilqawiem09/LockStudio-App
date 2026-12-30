package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import org.json.JSONObject
import studio.connect.Link
import studio.connect.Share
import studio.connect.Status

/**
 * [BARU] The launcher's material, light or dark, and its icons on the lock screen, while the user keeps them in step. Like [StudioWall] it only
 * stands in front of LockStudio's own choices, which stay as they are and are seen again as soon as the link ends.
 */
internal object StudioLook {
    private const val LOOK = "studio_look"; private const val ICONS = "studio_icons"
    /** LockStudio's nearest surface for each of the launcher's materials. */
    private val materials = mapOf("clear" to "Frost", "frost" to "Frost", "liquid" to "Frost", "smoked" to "Smoked", "matte" to "Soft", "solid" to "Deep", "titanium" to "Titanium", "metal" to "Titanium")

    private fun there(link: Link) = link.running && link.status !in setOf(Status.ABSENT, Status.STRANGER, Status.OFF_THERE, Status.UNLIKE)

    /** One widget's material. A widget the user gave another than all the rest keeps it. */
    fun material(p: SharedPreferences, own: String?, all: String): String {
        val linked = p.getString(LOOK, "").orEmpty().substringBefore('|').ifEmpty { return own ?: all }
        return if (own == null || own == all) linked else own
    }
    /** Whether widget cards are light, or null when LockStudio decides. */
    fun light(p: SharedPreferences): Boolean? = p.getString(LOOK, "").orEmpty().substringAfter('|', "").let { if (it.isEmpty()) null else it == "light" }

    /** Off the main thread. */
    fun sync(c: Context, link: Link) {
        val p = DepthStore.prefs(c); val look = link.doc.look
        val want = if (there(link) && link.doc.on(Share.WIDGETS) && look != null) "${materials[look.getString("material")] ?: "Frost"}|${if (look.getBoolean("dark")) "dark" else "light"}" else ""
        if (want != p.getString(LOOK, "").orEmpty()) p.edit().putString(LOOK, want).apply()

        val apps = listOf(true, false).mapNotNull { LockShortcutPolicy.appPackage(LockShortcutPolicy.read(c, it)) }.distinct()
        val asked = if (there(link) && link.doc.on(Share.ICONS) && look != null && apps.isNotEmpty()) "${look.getInt("icons")}|${apps.joinToString("|")}" else ""
        if (asked == p.getString(ICONS, "").orEmpty()) return
        if (asked.isNotEmpty()) {
            if (link.status != Status.CONNECTED) return
            folder(c).mkdirs()
            for (a in apps) {
                val name = link.call("icon", JSONObject().put("app", a))?.optString("name").orEmpty(); if (!Regex("[a-f0-9]{8}").matches(name)) continue
                val to = File(folder(c), "$a~$name"); if (to.isFile) continue
                val part = File(folder(c), "part"); if (!StudioWall.take(link, "icon/$name", part, 2_000_000)) continue
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(part.path, o)
                if (o.outWidth in 16..1024 && o.outHeight in 16..1024 && part.renameTo(to)) folder(c).listFiles()?.filter { it.name.startsWith("$a~") && it != to }?.forEach { it.delete() }
            }
            folder(c).listFiles()?.filter { f -> apps.none { f.name.startsWith("$it~") } }?.forEach { it.delete() }
        } else folder(c).deleteRecursively()
        OrbitChromePreview.forget(); p.edit().putString(ICONS, asked).apply()
    }

    private fun folder(c: Context) = File(c.filesDir, "studio_icons")
    fun icon(c: Context, app: String): Bitmap? = if (DepthStore.prefs(c).getString(ICONS, "").isNullOrEmpty()) null else runCatching { folder(c).listFiles()?.firstOrNull { it.name.startsWith("$app~") }?.let { BitmapFactory.decodeFile(it.path) } }.getOrNull()
}
