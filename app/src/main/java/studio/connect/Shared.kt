package studio.connect

import org.json.JSONArray
import org.json.JSONObject

/**
 * [BARU] Studio Connect: the small layer that keeps the launcher and LockStudio in step. The same files are in both apps, and each app
 * keeps its own engines, settings and life. Nothing in this file touches Android, so both apps test it the same way.
 */
object Protocol {
    /** Raised when something new is understood, and [OLDEST] only when an older app could misread what is sent. */
    const val API = 1
    const val OLDEST = 1
    const val MAX_TEXT = 64 * 1024

    /** The version both can speak, or null when there is none. */
    fun common(api: Int, oldest: Int): Int? = minOf(API, api).takeIf { it >= maxOf(OLDEST, oldest) }
}

enum class Side { HOME, LOCK; val other get() = if (this == HOME) LOCK else HOME }

/** What can be kept in step, each with a switch of its own. */
enum class Share(val id: String) {
    FOCUS("focus"), WALLPAPER("wallpaper"), CONTINUITY("continuity"), TRANSITION("transition"),
    WIDGETS("widgets"), ICONS("icons"), NOTIFICATIONS("notifications"), AUTOMATION("automation");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** How much the two may do together. */
enum class Level(val id: String, val shares: Set<Share>) {
    ECO("eco", setOf(Share.FOCUS, Share.AUTOMATION, Share.NOTIFICATIONS)),
    BALANCED("balanced", Share.entries.toSet()),
    CINEMATIC("cinematic", Share.entries.toSet()),
    CUSTOM("custom", Share.entries.toSet());
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: BALANCED }
}

enum class WallMode(val id: String) { INDEPENDENT("independent"), LINKED("linked"), REACTIVE("reactive"); companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: INDEPENDENT } }

/** One launcher mode and the lock screen look that goes with it. */
data class Pair2(val home: String, val lock: String) { fun on(s: Side) = if (s == Side.HOME) home else lock }

/** A change of mode on [side]. Empty means the everyday screen, or the normal lock look. */
data class Move(val side: Side, val from: String, val to: String)

/** The matters both apps agree on. Each is replaced as a whole, so half of a change never arrives. */
enum class Topic(val id: String) {
    SWITCHES("switches"), LINKS("links"), FOCUS("focus"), WALL("wall"), MOTION("motion"), LOOK("look");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** [at] grows with every change on either side: the phone's clock in milliseconds, or one more than the last when that clock was set back. */
data class Part(val at: Long, val by: Side, val value: String) {
    val json: JSONObject get() = JSONObject(value)
    fun beats(o: Part?) = o == null || at > o.at || at == o.at && by == Side.HOME && o.by == Side.LOCK
}

data class Merge(val doc: Shared, /** What came from the other side. */ val taken: Set<Topic>, /** Changed on both sides since the last meeting; the later change stays. */ val clashes: Set<Topic>)

class Shared(val parts: Map<Topic, Part> = emptyMap()) {
    fun with(topic: Topic, value: JSONObject, by: Side, now: Long): Shared {
        val clean = requireNotNull(Clean.of(topic, value)) { "Bad ${topic.id}" }.toString()
        val last = parts.values.maxOfOrNull { it.at } ?: 0
        return Shared(parts + (topic to Part(maxOf(now, last + 1), by, clean)))
    }

    /** The same answer on both sides, whoever asks. [seen] is the time of each topic at the last meeting. */
    fun merge(theirs: Shared, seen: Map<Topic, Long>): Merge {
        val out = parts.toMutableMap(); val taken = mutableSetOf<Topic>(); val clashes = mutableSetOf<Topic>()
        for ((t, p) in theirs.parts) {
            val mine = parts[t]
            if (mine == p) continue
            val met = seen[t] ?: 0
            if (mine != null && mine.by != p.by && mine.at > met && p.at > met && mine.value != p.value) clashes += t
            if (p.beats(mine)) { out[t] = p; if (mine?.value != p.value || t == Topic.FOCUS) taken += t }
        }
        return Merge(Shared(out), taken, clashes)
    }

    private fun json(t: Topic) = parts[t]?.json ?: Clean.of(t, JSONObject())!!

    val level: Level get() = Level.of(json(Topic.SWITCHES).getString("level"))
    /** Whether the user wants [s], whatever the level allows. */
    fun wants(s: Share) = json(Topic.SWITCHES).getJSONObject("on").getBoolean(s.id)
    fun on(s: Share) = wants(s) && s in level.shares
    fun switches(level: Level = this.level, change: Map<Share, Boolean> = emptyMap(), extra: Map<String, Any> = emptyMap()): JSONObject = JSONObject().put("level", level.id)
        .put("on", JSONObject().apply { for (s in Share.entries) put(s.id, change[s] ?: wants(s)) })
        .put("fps", extra["fps"] ?: fps).put("rest", extra["rest"] ?: restAt).put("cool", extra["cool"] ?: cool)
    /** For [Level.CUSTOM]: the most frames a second, the battery percentage to rest at, and whether warmth calms effects early. */
    val fps: Int get() = json(Topic.SWITCHES).getInt("fps")
    val restAt: Int get() = json(Topic.SWITCHES).getInt("rest")
    val cool: Boolean get() = json(Topic.SWITCHES).getBoolean("cool")

    val pairs: List<Pair2> get() = json(Topic.LINKS).getJSONArray("pairs").objects().map { Pair2(it.getString("home"), it.getString("lock")) }
    /** Whether a mode chosen on the lock screen also changes the home screen. */
    val lockLeads: Boolean get() = json(Topic.LINKS).getBoolean("lockLeads")
    fun links(pairs: List<Pair2> = this.pairs, lockLeads: Boolean = this.lockLeads): JSONObject = JSONObject().put("pairs", JSONArray().apply { pairs.forEach { put(JSONObject().put("home", it.home).put("lock", it.lock)) } }).put("lockLeads", lockLeads)
    /** A mode has one partner, so a new link takes the place of older ones on both sides. */
    fun linked(home: String, lock: String?): JSONObject = links(pairs.filter { it.home != home && it.lock != lock } + listOfNotNull(lock?.let { Pair2(home, it) }))
    fun partner(side: Side, id: String): String? = if (id.isEmpty()) "" else pairs.firstOrNull { it.on(side) == id }?.on(side.other)

    val move: Move? get() = parts[Topic.FOCUS]?.json?.let { Move(if (it.getString("side") == "home") Side.HOME else Side.LOCK, it.getString("from"), it.getString("to")) }

    /** Where [me], now in [active], goes after the other side made [m]; null when it stays. A look the user chose here and never linked is left alone. */
    fun follow(m: Move, me: Side, active: String): String? {
        if (m.side == me || me == Side.HOME && !lockLeads) return null
        val target = partner(m.side, m.to)
        val came = m.from.isNotEmpty() && partner(m.side, m.from) == active
        return when { target == null || target.isEmpty() -> if (came) "" else null; target == active -> null; else -> target }
    }

    val wall: WallMode get() = WallMode.of(json(Topic.WALL).getString("mode"))
    /** Changes whenever the launcher has another picture for the lock screen. */
    val picture: String get() = json(Topic.WALL).getString("picture")
    fun wall(mode: WallMode = wall, picture: String = this.picture): JSONObject = JSONObject().put("mode", mode.id).put("picture", picture)

    val motion: Motion get() = Motion.of(json(Topic.MOTION))
    /** How the launcher looks: `dark`, `material`, and `icons`, a number that changes with them. Null until it has said so. */
    val look: JSONObject? get() = parts[Topic.LOOK]?.json
    fun look(dark: Boolean, material: String, icons: Int): JSONObject = JSONObject().put("dark", dark).put("material", material).put("icons", icons)

    fun toJson(): JSONObject = JSONObject().apply { for ((t, p) in parts) put(t.id, JSONObject().put("at", p.at).put("by", p.by.name.lowercase()).put("v", p.json)) }
    override fun equals(other: Any?) = other is Shared && other.parts == parts
    override fun hashCode() = parts.hashCode()

    companion object {
        /** Whatever does not fit is left out; the rest still counts. */
        fun parse(o: JSONObject?): Shared {
            if (o == null) return Shared()
            return Shared(Topic.entries.mapNotNull { t ->
                val p = o.optJSONObject(t.id) ?: return@mapNotNull null
                val at = p.optLong("at", 0); val by = Side.entries.firstOrNull { it.name.equals(p.optString("by"), true) }
                val v = p.optJSONObject("v")?.let { v -> runCatching { Clean.of(t, v) }.getOrNull() }
                if (at <= 0 || at == Long.MAX_VALUE || by == null || v == null) null else t to Part(at, by, v.toString())
            }.toMap())
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Rebuilds what came in from known fields only, each within its bounds. */
internal object Clean {
    private val HOME_ID = Regex("[1-9][0-9]{0,18}")
    private val LOCK_ID = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    private val PICTURE = Regex("[A-Za-z0-9._-]{0,80}")
    fun id(side: Side, s: String) = (if (side == Side.HOME) HOME_ID else LOCK_ID).matches(s)
    private fun known(side: Side, s: String) = if (s.isEmpty() || id(side, s)) s else null

    fun of(t: Topic, v: JSONObject): JSONObject? = when (t) {
        Topic.SWITCHES -> JSONObject().put("level", Level.of(v.optString("level")).id)
            .put("on", JSONObject().apply { val on = v.optJSONObject("on"); for (s in Share.entries) put(s.id, on?.optBoolean(s.id, true) ?: true) })
            .put("fps", v.optInt("fps", 60).coerceIn(30, 120)).put("rest", v.optInt("rest", 20).coerceIn(5, 80)).put("cool", v.optBoolean("cool", true))
        Topic.LINKS -> JSONObject().put("pairs", JSONArray().apply {
            val seen = mutableSetOf<String>()
            v.optJSONArray("pairs")?.objects().orEmpty().take(200).forEach { p ->
                val h = p.optString("home"); val l = p.optString("lock")
                if (id(Side.HOME, h) && id(Side.LOCK, l) && h !in seen && l !in seen) { seen += h; seen += l; put(JSONObject().put("home", h).put("lock", l)) }
            }
        }).put("lockLeads", v.optBoolean("lockLeads", true))
        Topic.FOCUS -> Side.entries.firstOrNull { it.name.equals(v.optString("side"), true) }?.let { s ->
            val from = known(s, v.optString("from")); val to = known(s, v.optString("to"))
            if (from == null || to == null) null else JSONObject().put("side", s.name.lowercase()).put("from", from).put("to", to)
        }
        Topic.WALL -> JSONObject().put("mode", WallMode.of(v.optString("mode")).id).put("picture", v.optString("picture").takeIf { PICTURE.matches(it) }.orEmpty())
        Topic.MOTION -> Motion.of(v).toJson()
        Topic.LOOK -> JSONObject().put("dark", v.optBoolean("dark", true)).put("material", v.optString("material").takeIf { it in MATERIALS } ?: "frost").put("icons", v.optInt("icons", 0).coerceAtLeast(0))
    }
    val MATERIALS = listOf("clear", "frost", "liquid", "smoked", "matte", "solid", "titanium", "metal")
}
