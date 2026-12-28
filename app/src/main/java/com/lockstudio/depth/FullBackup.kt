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

    // Nothing in use is touched until the whole file has been read and checked.
    fun restore(c: Context, input: InputStream) {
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
            apply(c, stage, layers, settings, names)
        } finally {
            stage.deleteRecursively()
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

    private fun apply(c: Context, stage: File, layers: File, settings: Map<String, Any>, names: Set<String>) {
        for (name in names) {
            if (name == BackupFormat.INDEX || name.startsWith("active/")) continue
            val target = File(c.filesDir, name)
            target.parentFile?.mkdirs()
            val atomic = AtomicFile(target)
            val out = atomic.startWrite()
            try {
                File(stage, name).inputStream().use { it.copyTo(out) }
                atomic.finishWrite(out)
            } catch (error: Throwable) {
                atomic.failWrite(out)
                throw error
            }
        }
        if (layers.isDirectory) DepthStore.activateProfileLayers(c, layers)
        val p = DepthStore.prefs(c)
        val now = maxOf(System.currentTimeMillis(), p.getLong("revision", 0L) + 1L)
        val existing = p.all
        val edit = p.edit()
        existing.keys.filter { BackupFormat.setting(it) }.forEach { edit.remove(it) }
        for ((key, value) in BackupFormat.revise(settings, now)) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
        check(edit.commit()) { "Settings were not saved" }
        FocusModes.tidy(c)
        LockDiary.note("backup restored")
    }
}
