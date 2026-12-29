package com.lockstudio.depth

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

// [BARU] Which files and settings belong in a backup, and how settings keep their type.
internal object BackupFormat {
    const val SCHEMA = 1
    const val INDEX = "backup.json"
    const val MAX_FILE = 300L * 1024 * 1024
    const val MAX_TOTAL = 1024L * 1024 * 1024
    private const val ID = "[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"
    private const val LAYER = "((background|foreground|scene|portrait|spatial|focus|human|edited_mask)\\.png|(photo|sharp|lit)\\.jpg)"
    private val single = Regex("depth_layers\\.bin|cinematic_frames\\.bin|master_clock\\.gif|" +
        "smart_widget_photo\\.png|clock_layer_image\\.png|widget_image_[a-z0-9_]{1,40}\\.jpg")
    private val profile = Regex("wallpaper_profiles/$ID/($LAYER|profile\\.json)")
    private val focus = Regex("${FocusModes.FOLDER}/$ID/($LAYER|profile\\.json)")
    private val active = Regex("active/$LAYER")

    // State of this phone and this install, which must not travel with a backup.
    private val local = setOf("bank_shield_paused_by_us", "access_guard_known", "access_guard_user_off",
        "access_guard_attempts", "boot_recovery_last_event", "wallpaper_export_pending", "widget_image_pending", "battery_named_asked",
        "smart_step_day", "smart_step_raw", "smart_step_observed")

    fun file(name: String) = single.matches(name) || profile.matches(name) || focus.matches(name) || active.matches(name)
    fun setting(key: String) = key !in local && key.length in 1..100

    fun encode(all: Map<String, *>): JSONArray {
        val out = JSONArray()
        for ((key, value) in all.toSortedMap()) {
            if (!setting(key)) continue
            val item = JSONObject().put("k", key)
            when (value) {
                is String -> item.put("t", "s").put("v", value)
                is Boolean -> item.put("t", "b").put("v", value)
                is Int -> item.put("t", "i").put("v", value)
                is Long -> item.put("t", "l").put("v", value.toString())
                is Float -> item.put("t", "f").put("v", value.toString())
                is Set<*> -> item.put("t", "a").put("v", JSONArray(value.filterIsInstance<String>().sorted()))
                else -> continue
            }
            out.put(item)
        }
        return out
    }

    fun decode(items: JSONArray): Map<String, Any> {
        require(items.length() <= 5000)
        val out = linkedMapOf<String, Any>()
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val key = item.getString("k")
            if (!setting(key)) continue
            out[key] = when (item.getString("t")) {
                "s" -> item.getString("v")
                "b" -> item.getBoolean("v")
                "i" -> item.getInt("v")
                "l" -> item.getString("v").toLong()
                "f" -> item.getString("v").toFloat().also { require(it.isFinite()) }
                "a" -> item.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                else -> throw IllegalArgumentException("Unknown setting type")
            }
        }
        return out
    }

    // Marks tied to the wallpaper's old revision follow it to the new one.
    fun revise(settings: Map<String, Any>, now: Long): Map<String, Any> {
        val old = settings["revision"]
        return settings.mapValues { (key, value) ->
            if (key == "revision" || (key.endsWith("_revision") && value is Long && value == old)) now else value
        } + ("revision" to now)
    }
}

// [BARU] Everything the user made in LockStudio, in one file that survives an uninstall.
internal object FullBackup {
    fun write(c: Context, output: OutputStream) {
        val index = JSONObject().put("schema", BackupFormat.SCHEMA).put("app", c.packageName)
            .put("settings", BackupFormat.encode(DepthStore.prefs(c).all))
            .put("created", System.currentTimeMillis()).put("version", c.packageManager.getPackageInfo(c.packageName, 0).versionName) // [BARU]
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(BackupFormat.INDEX))
            zip.write(index.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            fun add(name: String, file: File) {
                if (!file.isFile || !BackupFormat.file(name)) return
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            DepthStore.withActiveLayers(c) { dir -> dir?.listFiles()?.forEach { add("active/" + it.name, it) } }
            c.filesDir.listFiles()?.forEach { add(it.name, it) }
            for (folder in listOf("wallpaper_profiles", FocusModes.FOLDER)) File(c.filesDir, folder).listFiles()?.forEach { dir ->
                dir.listFiles()?.forEach { add(folder + "/" + dir.name + "/" + it.name, it) }
            }
        }
    }

    /** [BARU] A backup that was read completely and checked, but not used yet. [close] deletes the copy. */
    class Opened(val stage: File, val settings: Map<String, Any>, val names: Set<String>, val created: Long, val version: String) {
        val layers = File(stage, "active")
        val parts = (settings.keys.map(BackupPart::of) + names.filter { it != BackupFormat.INDEX }.map(BackupPart::ofFile)).toSet()
        fun close() { stage.deleteRecursively() }
    }

    // Nothing in use is touched until the whole file has been read and checked.
    fun open(c: Context, input: InputStream): Opened {
        c.cacheDir.listFiles()?.filter { it.name.startsWith("restore-") }?.forEach { it.deleteRecursively() }
        val stage = File(c.cacheDir, "restore-" + UUID.randomUUID())
        check(stage.mkdirs())
        try {
            var index: JSONObject? = null
            var total = 0L
            val names = mutableSetOf<String>()
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val isIndex = entry.name == BackupFormat.INDEX
                    require(!entry.isDirectory && (isIndex || BackupFormat.file(entry.name)) && names.add(entry.name))
                    val target = File(stage, entry.name)
                    target.parentFile?.mkdirs()
                    val limit = if (isIndex) 8L * 1024 * 1024 else BackupFormat.MAX_FILE
                    target.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        var count = 0L
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            count += n
                            total += n
                            require(count <= limit && total <= BackupFormat.MAX_TOTAL)
                            out.write(buffer, 0, n)
                        }
                    }
                    if (isIndex) index = JSONObject(target.readText())
                }
            }
            val json = requireNotNull(index) { "Not a LockStudio backup" }
            require(json.getInt("schema") == BackupFormat.SCHEMA && json.getString("app") == c.packageName)
            val settings = BackupFormat.decode(json.getJSONArray("settings"))
            val layers = File(stage, "active")
            if (layers.isDirectory) checkLayers(layers)
            return Opened(stage, settings, names, json.optLong("created"), json.optString("version"))
        } catch (error: Throwable) {
            stage.deleteRecursively()
            throw error
        }
    }

    private fun checkLayers(dir: File) {
        var size: Pair<Int, Int>? = null
        for (name in listOf("background.png", "foreground.png") + dir.list().orEmpty()) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(File(dir, name).path, options)
            if (name in PhotoQuality.files) {
                require(options.outMimeType == "image/jpeg" && options.outWidth in 1..4096 && options.outHeight in 1..4096)
                continue
            }
            require(options.outMimeType == "image/png" && options.outWidth in 1..4096 && options.outHeight in 1..4096)
            val current = options.outWidth to options.outHeight
            require(size == null || size == current)
            size = current
        }
    }

    /** Everything at once. */
    fun restore(c: Context, input: InputStream) {
        val backup = open(c, input)
        try { apply(c, backup, BackupPart.entries.toSet()) } finally { backup.close() }
    }

    /** [BARU] Puts the chosen [parts] in use. If anything fails, everything returns to how it was. */
    fun apply(c: Context, backup: Opened, parts: Set<BackupPart>) {
        val names = backup.names.filter { it != BackupFormat.INDEX && !it.startsWith("active/") && BackupPart.ofFile(it) in parts }
        val old = File(backup.stage, "old")
        for (name in names) File(c.filesDir, name).takeIf { it.isFile }?.copyTo(File(old, name).apply { parentFile?.mkdirs() })
        val useLayers = BackupPart.WALLPAPER in parts && backup.layers.isDirectory
        if (useLayers) DepthStore.withActiveLayers(c) { dir -> dir?.listFiles()?.forEach { it.copyTo(File(old, "active/" + it.name).apply { parentFile?.mkdirs() }) } }
        val p = DepthStore.prefs(c)
        val before = p.all
        var layersChanged = false
        try {
            for (name in names) replace(File(backup.stage, name), File(c.filesDir, name))
            if (useLayers) { DepthStore.activateProfileLayers(c, backup.layers); layersChanged = true }
            val edit = p.edit()
            before.keys.filter { BackupFormat.setting(it) && BackupPart.of(it) in parts }.forEach { edit.remove(it) }
            val wanted = backup.settings.filterKeys { BackupPart.of(it) in parts }
                // The mode in use lives in the settings and wallpaper of all other parts.
                .let { if (parts.containsAll(listOf(BackupPart.WALLPAPER, BackupPart.CLOCK, BackupPart.WIDGETS))) it else it - "focus_mode_active" }
            val now = maxOf(System.currentTimeMillis(), p.getLong("revision", 0L) + 1L)
            for ((key, value) in if (BackupPart.WALLPAPER in parts) BackupFormat.revise(wanted, now) else wanted) edit.put(key, value)
            check(edit.commit()) { "Settings were not saved" }
        } catch (error: Throwable) {
            for (name in names) File(old, name).let { if (it.isFile) replace(it, File(c.filesDir, name)) else File(c.filesDir, name).delete() }
            if (layersChanged && File(old, "active/background.png").isFile) runCatching { DepthStore.activateProfileLayers(c, File(old, "active")) }
            val edit = p.edit()
            (p.all.keys - before.keys).forEach { edit.remove(it) }
            before.forEach { (key, value) -> if (value != null) edit.put(key, value) }
            edit.commit()
            LockDiary.note("restore undone: " + error.javaClass.simpleName)
            throw error
        }
        FocusModes.tidy(c)
        LockDiary.note("backup restored" + if (parts.size < BackupPart.entries.size) ", ${parts.size} parts" else "")
    }

    private fun replace(from: File, target: File) {
        target.parentFile?.mkdirs()
        val atomic = AtomicFile(target)
        val out = atomic.startWrite()
        try {
            from.inputStream().use { it.copyTo(out) }
            atomic.finishWrite(out)
        } catch (error: Throwable) {
            atomic.failWrite(out)
            throw error
        }
    }
}
