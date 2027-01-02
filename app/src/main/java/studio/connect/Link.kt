package studio.connect

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** [BARU] What each app does with its own engines when the two are in step. Everything here is called away from the main thread. */
interface Host {
    val side: Side
    /** The mode that is on, or empty. */
    fun active(): String
    /** Turns on a mode of this app, or with an empty name goes back to the everyday look. */
    fun enter(id: String)
    /** The other side changed [topics]. */
    fun adopted(topics: Set<Topic>, doc: Shared) = Unit
    fun arrived(a: Arrival) = Unit
    /** Small facts for the other side, such as whether this is the phone's home app. */
    fun facts(): JSONObject = JSONObject()
    /** Questions of this app's own kind. Null when it does not know [method]. */
    fun answer(method: String, arg: JSONObject): JSONObject? = null
    /** A file the other side may read. */
    fun file(path: List<String>): File? = null
}

enum class Status { ABSENT, STRANGER, OLD, OFF, OFF_THERE, SAFE, SAFE_THERE, UNLIKE, RESTING, WAITING, CONNECTED }

data class Line(val at: Long, val what: String, val detail: String)

/**
 * [BARU] Keeps [Shared] alike in both apps. It has no service, no timer and no thread of its own at rest: something happens here, the
 * other app is told once, and its answer brings back whatever changed there. A failure on the other side never reaches this app.
 */
class Link(context: Context, val host: Host, private val peer: Peer = Peer.of(host.side.other), private val clock: () -> Long = System::currentTimeMillis,
    private val ask: ((String, JSONObject) -> JSONObject?)? = null) {
    private val c = context.applicationContext
    private val store = Store(File(c.filesDir, "studio_connect"))
    private val breaker = Breaker()
    private val work = ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "studio-connect") }.apply { allowCoreThreadTimeOut(true) }
    private val stuck = AtomicInteger()
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile var doc: Shared; private set
    @Volatile var enabled: Boolean; private set
    /** The apps failed twice while taking over a change, so nothing is shared until the user says so. */
    @Volatile var safe: Boolean; private set
    @Volatile var status = Status.WAITING; private set
    @Volatile var found = Peer.Found(Peer.Seen.NONE); private set
    @Volatile var facts = JSONObject(); private set
    @Volatile var metAt = 0L; private set
    @Volatile var log: List<Line>; private set
    private var seen: Map<Topic, Long>
    private var last: String?
    private var crashes: Int
    private var asked = -HOUR
    private var hushed = false

    init {
        val s = store.read()
        doc = Shared.parse(s.optJSONObject("doc")); enabled = s.optBoolean("enabled", true); crashes = s.optInt("crashes", 0)
        seen = s.optJSONObject("seen")?.let { o -> Topic.entries.filter { o.has(it.id) }.associateWith { o.optLong(it.id) } }.orEmpty()
        last = if (s.has("last")) s.optString("last") else null
        log = s.optJSONArray("log")?.objects().orEmpty().map { Line(it.optLong("at"), it.optString("what"), it.optString("detail")) }.takeLast(MOST_LINES)
        if (store.busy) { crashes++; store.busy = false; log = log + Line(clock(), "crash", "$crashes") }
        safe = s.optBoolean("safe", false) || crashes >= 2
        if (store.mended) log = log + Line(clock(), "mended", "")
        if (crashes > 0 || store.mended) save()
    }

    private fun save() = synchronized(this) {
        store.write(JSONObject().put("schema", Store.SCHEMA).put("doc", doc.toJson()).put("enabled", enabled).put("safe", safe).put("crashes", crashes)
            .put("seen", JSONObject().apply { seen.forEach { (t, n) -> put(t.id, n) } }).apply { last?.let { put("last", it) } }
            .put("log", JSONArray().apply { log.forEach { put(JSONObject().put("at", it.at).put("what", it.what).put("detail", it.detail)) } }))
    }
    private fun note(what: String, detail: String = "") = synchronized(this) { log = (log + Line(clock(), what, detail.take(120))).takeLast(MOST_LINES) }
    private fun tell() = listeners.forEach { runCatching { it() } }
    private fun later(f: () -> Unit) { work.execute { try { f() } catch (e: Exception) { note("error", e.javaClass.simpleName) } } }

    val running get() = enabled && !safe
    fun on(s: Share) = running && status == Status.CONNECTED && doc.on(s)

    // What happens on this side.

    /** Something was opened or the app started: a reason to look, but not more often than every few minutes. */
    fun touch() { val now = SystemClock.elapsedRealtime(); if (now - asked < QUIET) return; asked = now; later { meet() } }
    /** Looks at once, for example when the user opens the settings or an app was installed. */
    fun check() = later { breaker.good(); meet() }

    fun change(topic: Topic, value: (Shared) -> JSONObject) {
        synchronized(this) { doc = doc.with(topic, value(doc), host.side, clock()); save() }
        tell(); later { host.adopted(setOf(topic), doc); meet() }
    }

    /** This app's mode changed. [self] means by a condition and not by the user's hand. A change that came from the other side is known already and stops here. */
    fun moved(self: Boolean = false) = later {
        val now = host.active(); var tell = false
        synchronized(this) {
            val from = last; if (from == now) return@synchronized
            last = now
            if (from != null || now.isNotEmpty()) {
                if (running && doc.on(Share.FOCUS) && (!self || doc.on(Share.AUTOMATION))) {
                    doc = doc.with(Topic.FOCUS, JSONObject().put("side", host.side.name).put("from", from.orEmpty()).put("to", now), host.side, clock()); tell = true
                }
                note(if (self) "self" else "hand", now)
            }
            save()
        }
        if (tell) meet(); tell()
    }

    /** Says once more which mode is on here, after it was tied to another on the other side. */
    fun again() = later {
        val now = host.active(); if (now.isEmpty() || !running || !doc.on(Share.FOCUS)) return@later
        synchronized(this) { doc = doc.with(Topic.FOCUS, JSONObject().put("side", host.side.name).put("from", now).put("to", now), host.side, clock()); save() }; meet()
    }

    fun connect(on: Boolean) {
        synchronized(this) { enabled = on; if (on) { safe = false; crashes = 0 }; note(if (on) "on" else "off"); if (!on) status = Status.OFF; save() }
        breaker.good(); tell(); later { meet() }
    }

    /** Puts every shared setting back and unties all modes. The modes, looks and wallpapers of both apps stay as they are. */
    fun reset() {
        synchronized(this) {
            for (t in Topic.entries) if (t != Topic.FOCUS) Clean.of(t, JSONObject())?.let { doc = doc.with(t, it, host.side, clock()) }
            note("reset"); save()
        }
        tell(); later { host.adopted(Topic.entries.toSet() - Topic.FOCUS, doc); meet() }
    }

    fun export(): String = JSONObject().put("studioConnect", Store.SCHEMA).put("doc", doc.toJson()).toString(1)
    /** Takes the shared settings from a copy. Throws when [text] is not one. */
    fun restore(text: String) {
        require(text.length <= Protocol.MAX_TEXT); val o = JSONObject(text); require(o.optInt("studioConnect", 0) in 1..Store.SCHEMA)
        val from = Shared.parse(o.getJSONObject("doc")).parts.filterKeys { it != Topic.FOCUS }; require(from.isNotEmpty())
        synchronized(this) { store.keep(); for ((t, p) in from) doc = doc.with(t, p.json, host.side, clock()); note("restored"); save() }
        tell(); later { host.adopted(from.keys, doc); meet() }
    }
    /** The settings from just before the last restore, or false when there are none. */
    fun undoRestore(): Boolean {
        val old = Shared.parse(store.kept()?.optJSONObject("doc")).parts.filterKeys { it != Topic.FOCUS }; if (old.isEmpty()) return false
        synchronized(this) { for ((t, p) in old) doc = doc.with(t, p.json, host.side, clock()); note("undone"); save() }
        tell(); later { host.adopted(old.keys, doc); meet() }; return true
    }

    // The way to the other side.

    private fun hello(): JSONObject = JSONObject().put("api", Protocol.API).put("oldest", Protocol.OLDEST).put("state", if (safe) "safe" else if (enabled) "on" else "off").put("facts", host.facts())

    private fun meet() {
        found = peer.find(c)
        status = look(); tell()
    }
    private fun look(): Status {
        if (ask == null) when (found.seen) { Peer.Seen.NONE -> return Status.ABSENT; Peer.Seen.STRANGER -> return Status.STRANGER; Peer.Seen.OLD -> return Status.OLD; Peer.Seen.READY -> Unit }
        if (safe) return Status.SAFE
        if (!enabled) { call("bye", hello()); return Status.OFF }
        if (!breaker.may(SystemClock.elapsedRealtime())) return Status.RESTING
        val sent = doc
        val r = call("sync", hello().put("doc", sent.toJson())) ?: return if (breaker.may(SystemClock.elapsedRealtime())) Status.WAITING else Status.RESTING
        return heard(r)
    }

    /** Takes in what the other side said, as question or as answer. */
    private fun heard(o: JSONObject): Status {
        if (Protocol.common(o.optInt("api", 0), o.optInt("oldest", Int.MAX_VALUE)) == null) return Status.UNLIKE
        facts = o.optJSONObject("facts") ?: JSONObject()
        when (o.optString("state")) { "on" -> Unit; "safe" -> return Status.SAFE_THERE; else -> return Status.OFF_THERE }
        val theirs = Shared.parse(o.optJSONObject("doc"))
        val m = synchronized(this) {
            doc.merge(theirs, seen).also { m ->
                val change = m.doc != doc
                doc = m.doc; m.clashes.forEach { note("clash", it.id) }
                // [BARU] An older version over there stops following the launcher's widgets and icons as soon as it hears this.
                val old = Shared.lingers(o.optJSONObject("doc"))
                if (old) doc = doc.with(Topic.SWITCHES, doc.switches(), host.side, clock())
                if (old && !hushed) { hushed = true; later { meet() } }
                val met = doc.parts.mapValues { it.value.at }
                if (change || old || met != seen) { seen = met; save() }
            }
        }
        metAt = clock()
        if (m.taken.isNotEmpty()) later { take(m.taken) }
        return Status.CONNECTED
    }

    private fun take(topics: Set<Topic>) {
        if (!running) return
        store.busy = true
        try {
            if (Topic.FOCUS in topics && doc.on(Share.FOCUS)) {
                val now = host.active(); val target = doc.move?.let { doc.follow(it, host.side, now) }
                if (target != null) {
                    synchronized(this) { last = target }
                    try { host.enter(target); note("followed", target) } catch (e: Exception) { note("error", e.javaClass.simpleName) }
                    synchronized(this) { last = host.active() }
                }
            }
            host.adopted(topics, doc)
            synchronized(this) { crashes = 0; save() }
        } finally { store.busy = false }
        tell()
    }

    /** Tells the home screen that Android has unlocked. Not queued: a moment later it would be of no use. */
    fun arrive(a: Arrival) { if (status == Status.CONNECTED && running) Thread({ call("arrive", a.toJson()) }, "studio-connect-arrive").start() }

    /** Asks the other app something. Null when it cannot answer. Never on the main thread. */
    fun call(method: String, arg: JSONObject = JSONObject()): JSONObject? {
        ask?.let { return it(method, arg) }
        val pkg = found.pkg.ifEmpty { peer.find(c).also { found = it }.pkg }
        if (pkg.isEmpty() || stuck.get() >= 2) return null
        // Who answers is checked each time, not only once: the app may have been replaced meanwhile.
        if (!peer.trusted(c, pkg)) return null
        val task = FutureTask {
            // An unstable client: should the other process die now, Android leaves this one alone.
            c.contentResolver.acquireUnstableContentProviderClient(peer.authority(pkg))?.use { it.call(method, null, Bundle().apply { putString("j", arg.toString()) })?.getString("j") }
        }
        stuck.incrementAndGet()
        Thread({ try { task.run() } finally { stuck.decrementAndGet() } }, "studio-connect-call").start()
        return try { task.get(WAIT, TimeUnit.MILLISECONDS)?.takeIf { it.length <= Protocol.MAX_TEXT }?.let(::JSONObject).also { if (it != null) breaker.good() else fail("empty") } }
        catch (e: Exception) { fail((e.cause ?: e).javaClass.simpleName); null }
    }
    private fun fail(why: String) { breaker.bad(SystemClock.elapsedRealtime()); if (breaker.failures <= Breaker.TRIES) note("unreachable", why) }

    /** Opens a file of the other app, or null. Never on the main thread. */
    fun open(path: String): ParcelFileDescriptor? {
        val pkg = found.pkg; if (pkg.isEmpty() || !peer.trusted(c, pkg)) return null
        return try { c.contentResolver.acquireUnstableContentProviderClient(peer.authority(pkg))?.use { it.openFile(Uri.parse("content://${peer.authority(pkg)}/$path"), "r") } }
        catch (e: Exception) { null }
    }

    // The way in.

    private val gate = Gate()
    /** Null for a caller that is not the other app or asks too often. */
    fun incoming(caller: String?, uid: Int, method: String, text: String?): JSONObject? {
        if (!peer.calls(c, caller, uid)) throw SecurityException("Studio Connect speaks only with ${peer.name}")
        if (!gate.pass(SystemClock.elapsedRealtime()) || text != null && text.length > Protocol.MAX_TEXT) return null
        return handle(method, runCatching { JSONObject(text ?: "{}") }.getOrNull() ?: return null)
    }

    internal fun handle(method: String, o: JSONObject): JSONObject? {
        when (method) {
            "bye" -> { if (enabled) status = Status.OFF_THERE; tell(); return hello() }
            "sync" -> {
                if (!running) return hello()
                if (ask == null && found.pkg.isEmpty()) found = peer.find(c)
                status = heard(o); breaker.good(); tell()
                return hello().put("doc", doc.toJson())
            }
        }
        if (!running) return null
        if (method == "arrive") { if (doc.on(Share.TRANSITION)) host.arrived(Arrival.of(o)); return JSONObject() }
        return host.answer(method, o)
    }

    fun outgoing(caller: String?, uid: Int, path: List<String>): File? {
        if (!peer.calls(c, caller, uid)) throw SecurityException("Studio Connect speaks only with ${peer.name}")
        return if (!running || !gate.pass(SystemClock.elapsedRealtime()) || path.isEmpty() || path.any { !NAME.matches(it) }) null else host.file(path)
    }

    /** For tests: waits until everything queued so far has been done. */
    internal fun settle() { repeat(4) { FutureTask {}.also { work.execute(it) }.get(10, TimeUnit.SECONDS) } }

    companion object {
        private const val WAIT = 4_000L
        private const val QUIET = 180_000L
        private const val HOUR = 3_600_000L
        const val MOST_LINES = 60
        private val NAME = Regex("[A-Za-z0-9_-]{1,64}")
    }
}

/** Keeps the state in one file, and the one before it in case writing is cut short. */
internal class Store(private val dir: File) {
    private val file = File(dir, "state.json"); private val old = File(dir, "state.old.json"); private val mark = File(dir, "busy"); private val copy = File(dir, "before.json")
    var mended = false; private set

    fun read(): JSONObject {
        fun of(f: File) = try { if (f.length() in 2..MOST) migrate(JSONObject(f.readText())) else null } catch (e: Exception) { null }
        of(file)?.let { return it }
        if (!file.exists() && !old.exists()) return JSONObject()
        mended = true
        return of(old) ?: JSONObject()
    }
    /** A file from a newer version is not understood and left aside; older ones would be brought up to date here. */
    private fun migrate(o: JSONObject): JSONObject? = o.takeIf { it.optInt("schema", 0) in 1..SCHEMA }

    fun write(o: JSONObject) {
        dir.mkdirs(); val new = File(dir, "state.new")
        try {
            new.outputStream().use { it.write(o.toString().toByteArray()); it.fd.sync() }
            if (file.exists()) file.renameTo(old)
            new.renameTo(file)
        } catch (e: java.io.IOException) { new.delete() }
    }
    fun keep() { if (file.exists()) file.copyTo(copy, true) }
    fun kept(): JSONObject? = try { JSONObject(copy.readText()) } catch (e: Exception) { null }

    var busy: Boolean
        get() = mark.exists()
        set(v) { try { if (v) { dir.mkdirs(); mark.writeText("1") } else mark.delete() } catch (e: java.io.IOException) { /* The mark only helps to notice a crash. */ } }

    companion object { const val SCHEMA = 1; private const val MOST = 512 * 1024L }
}
