package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] Which notifications come first, which are hidden, and which apps never show their text. */
internal data class NotificationRules(
    val mode: String = ALL,
    val priorityApps: Set<String> = emptySet(),
    val people: Set<String> = emptySet(),
    val privateApps: Set<String> = emptySet(),
) {
    val plain get() = mode == ALL && priorityApps.isEmpty() && people.isEmpty()

    companion object {
        const val ALL = "all"
        const val FIRST = "first"
        const val ONLY = "only"
        const val NONE = "none"
        const val MODE_KEY = "notify_mode"
        const val APPS_KEY = "notify_priority_apps"
        const val PEOPLE_KEY = "notify_people"
        const val PRIVATE_KEY = "notify_private_apps"
        val keys = setOf(MODE_KEY, APPS_KEY, PEOPLE_KEY, PRIVATE_KEY)

        /** [routine]: 1 asks for important ones only, 2 for none. It is stricter than the setting, never looser. */
        fun read(p: SharedPreferences, routine: Int = 0): NotificationRules {
            val chosen = p.getString(MODE_KEY, ALL).takeIf { it in setOf(ALL, FIRST, ONLY) } ?: ALL
            return NotificationRules(if (routine == 2) NONE else if (routine == 1) ONLY else chosen,
                p.getStringSet(APPS_KEY, emptySet()).orEmpty(), p.getStringSet(PEOPLE_KEY, emptySet()).orEmpty(),
                p.getStringSet(PRIVATE_KEY, emptySet()).orEmpty())
        }
    }
}

internal object NotificationRulesPolicy {
    const val NAME_LENGTH = 60
    const val MAX_PEOPLE = 30
    private val urgent = setOf("call", "alarm", "navigation")

    fun name(raw: String) = raw.trim().replace(Regex("\\s+"), " ").take(NAME_LENGTH).trim()

    /** [names] are the sender and the conversation, and stay empty where Android hides the content. */
    fun important(rules: NotificationRules, pkg: String, category: String, names: List<String>): Boolean =
        pkg in rules.priorityApps || category in urgent ||
            names.map(::name).any { n -> n.isNotEmpty() && rules.people.any { it.equals(n, ignoreCase = true) } }

    /** [items] come newest first and keep that order within each group. */
    fun <T> arrange(items: List<T>, rules: NotificationRules, important: (T) -> Boolean, call: (T) -> Boolean): List<T> = when (rules.mode) {
        NotificationRules.ONLY -> items.filter(important)
        NotificationRules.FIRST -> items.partition(important).let { it.first + it.second }
        NotificationRules.NONE -> items.filter(call)
        else -> items
    }
}

internal data class PastNotification(val key: String, val at: Long, val pkg: String, val app: String, val title: String, val body: String)

internal object NotificationHistoryPolicy {
    const val LIMIT = 500
    const val BODY = 400

    /** An update of the same notification replaces it, unless its text says something new. */
    fun add(list: List<PastNotification>, item: PastNotification): List<PastNotification> {
        if (list.any { it.key == item.key && it.title == item.title && it.body == item.body }) return list
        return (listOf(item) + list).take(LIMIT)
    }
    fun keep(list: List<PastNotification>, now: Long, days: Int): List<PastNotification> =
        if (days <= 0) emptyList() else list.filter { now - it.at in 0..days * 86_400_000L }
}

/**
 * [BARU] Past notifications, only when the user turns it on. They stay in this app's private folder,
 * outside backups and problem reports, and are shown only in an unlocked screen.
 */
internal object NotificationHistory {
    const val DAYS = "notify_history_days"
    private const val FILE = "notification_history.json"
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private var items: List<PastNotification>? = null
    private var saving = false

    fun days(c: Context) = DepthStore.prefs(c).getInt(DAYS, 0).takeIf { it in setOf(1, 3, 7) } ?: 0
    fun setDays(c: Context, days: Int) {
        DepthStore.prefs(c).edit().putInt(DAYS, days).apply()
        val app = c.applicationContext
        worker.execute { if (days == 0) erase(app) else { items = NotificationHistoryPolicy.keep(load(app), System.currentTimeMillis(), days); save(app) } }
    }
    fun add(c: Context, item: PastNotification) {
        val app = c.applicationContext
        runCatching { worker.execute {
            val days = days(app)
            if (days == 0) return@execute
            val before = load(app)
            val after = NotificationHistoryPolicy.keep(NotificationHistoryPolicy.add(before, item), System.currentTimeMillis(), days)
            if (after == before) return@execute
            items = after
            // A busy chat would otherwise write the file with every message.
            if (!saving) { saving = true; worker.schedule({ saving = false; save(app) }, 4, TimeUnit.SECONDS) }
        } }
    }
    /** Hands the list over on the worker's thread. */
    fun read(c: Context, done: (List<PastNotification>) -> Unit) {
        val app = c.applicationContext
        worker.execute { done(NotificationHistoryPolicy.keep(load(app), System.currentTimeMillis(), days(app))) }
    }
    fun remove(c: Context, match: (PastNotification) -> Boolean, done: () -> Unit) {
        val app = c.applicationContext
        worker.execute { items = load(app).filterNot(match); save(app); done() }
    }

    private fun erase(c: Context) { items = emptyList(); AtomicFile(File(c.filesDir, FILE)).delete() }

    private fun load(c: Context): List<PastNotification> = items ?: runCatching {
        val a = JSONArray(AtomicFile(File(c.filesDir, FILE)).readFully().toString(Charsets.UTF_8))
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            PastNotification(it.getString("key"), it.getLong("at"), it.getString("pkg"), it.getString("app"), it.optString("title"), it.optString("body"))
        }
    }.getOrDefault(emptyList()).also { items = it }

    private fun save(c: Context) {
        val a = JSONArray()
        items.orEmpty().forEach { a.put(JSONObject().put("key", it.key).put("at", it.at).put("pkg", it.pkg).put("app", it.app).put("title", it.title).put("body", it.body)) }
        val file = AtomicFile(File(c.filesDir, FILE))
        val out = runCatching { file.startWrite() }.getOrNull() ?: return
        try { out.write(a.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out) }
    }
}
