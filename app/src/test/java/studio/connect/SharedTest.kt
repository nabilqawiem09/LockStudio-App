package studio.connect

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** [BARU] The same tests are in both apps, so the two copies of Studio Connect cannot drift apart unseen. */
class SharedTest {
    private val a = "11111111-1111-4111-8111-111111111111"
    private val b = "22222222-2222-4222-8222-222222222222"
    private fun links(d: Shared, vararg p: Pair2, lead: Boolean = true) = d.with(Topic.LINKS, d.links(p.toList(), lead), Side.HOME, 10)

    @Test fun `what one app writes the other reads letter for letter`() {
        // Sent by version 1. A later version must go on reading exactly this.
        val sent = """{"switches":{"at":100,"by":"home","v":{"level":"custom","on":{"focus":true,"icons":false},"fps":90,"rest":30,"cool":false}},
            "links":{"at":101,"by":"lock","v":{"pairs":[{"home":"5","lock":"$a"}],"lockLeads":false}},"focus":{"at":102,"by":"home","v":{"side":"home","from":"","to":"5"}},
            "wall":{"at":103,"by":"home","v":{"mode":"linked","picture":"p-1"}},"motion":{"at":104,"by":"lock","v":{"on":true,"style":"glass","time":500,"strength":80,"blur":70,"zoom":10,"ease":"soft"}},
            "look":{"at":105,"by":"home","v":{"dark":false,"accent":255,"material":"liquid","opacity":40,"corner":20}}}"""
        val d = Shared.parse(JSONObject(sent))
        assertEquals(5, d.parts.size); assertEquals(Level.CUSTOM, d.level); assertEquals(90, d.fps); assertEquals(30, d.restAt); assertFalse(d.cool)
        assertTrue(d.on(Share.FOCUS)); assertTrue("A switch nobody mentioned is on", d.on(Share.WALLPAPER))
        assertEquals(listOf(Pair2("5", a)), d.pairs); assertFalse(d.lockLeads); assertEquals(Move(Side.HOME, "", "5"), d.move)
        assertEquals(WallMode.LINKED, d.wall); assertEquals("p-1", d.picture)
        assertEquals(Motion(true, Style.GLASS, 500, 0.8f, 0.7f, 0.1f, Ease.SOFT), d.motion)
        assertEquals(d, Shared.parse(JSONObject(d.toJson().toString())))
    }

    @Test fun `widgets, icons and notifications are no longer shared, and an older version is told so`() {
        val old = JSONObject("""{"switches":{"at":100,"by":"home","v":{"level":"eco","on":{"focus":false,"widgets":true,"icons":true,"notifications":true}}},"look":{"at":105,"by":"home","v":{"dark":false,"material":"liquid","icons":7}}}""")
        assertTrue(Shared.lingers(old)); val d = Shared.parse(old); assertEquals(setOf(Topic.SWITCHES), d.parts.keys)
        val new = d.with(Topic.SWITCHES, d.switches(), Side.LOCK, 1).toJson(); val on = new.getJSONObject("switches").getJSONObject("v").getJSONObject("on")
        for (s in listOf("widgets", "icons", "notifications")) assertFalse(s, on.getBoolean(s)); assertFalse(on.getBoolean("focus")); assertEquals("eco", new.getJSONObject("switches").getJSONObject("v").getString("level"))
        assertTrue("Later than what the other side has, so it is taken over", new.getJSONObject("switches").getLong("at") > 100); assertFalse(Shared.lingers(new))
        assertTrue("It never had a switch to say", Shared.lingers(JSONObject("""{"look":{"at":1}}"""))); assertFalse(Shared.lingers(JSONObject())); assertFalse(Shared.lingers(null))
        assertFalse(Shared.lingers(Shared().let { it.with(Topic.SWITCHES, it.switches(), Side.HOME, 1) }.toJson()))
    }

    @Test fun `rubbish is left out and never thrown back`() {
        val d = Shared.parse(JSONObject("""{"switches":{"at":-5,"by":"home","v":{}},"links":{"at":5,"by":"home","v":{"pairs":[{"home":"../x","lock":"$a"},{"home":"7","lock":"x"},{"home":"7","lock":"$a"},{"home":"8","lock":"$a"}]}},
            "focus":{"at":5,"by":"home","v":{"side":"home","from":"","to":"../../etc"}},"wall":{"at":5,"by":"nobody","v":{}},"motion":{"at":5,"by":"lock","v":{"time":999999,"strength":-4,"style":"boom"}},"look":"text","new":{"at":1}}"""))
        assertEquals(setOf(Topic.LINKS, Topic.MOTION), d.parts.keys); assertEquals(listOf(Pair2("7", a)), d.pairs)
        assertEquals(Motion.MOST, d.motion.time); assertEquals(0f, d.motion.strength); assertEquals(Style.ZOOM, d.motion.style)
        assertEquals(Shared(), Shared.parse(null)); assertEquals("", Shared().with(Topic.WALL, JSONObject().put("picture", "a/../b"), Side.HOME, 1).picture)
    }

    @Test fun `both sides reach the same answer whoever asks`() {
        val one = links(Shared(), Pair2("5", a)); val seen = one.parts.mapValues { it.value.at }
        val home = one.with(Topic.WALL, one.wall(WallMode.LINKED), Side.HOME, 50).with(Topic.MOTION, Motion(time = 300).toJson(), Side.HOME, 51)
        val lock = one.with(Topic.MOTION, Motion(time = 900).toJson(), Side.LOCK, 60)
        val x = home.merge(lock, seen); val y = lock.merge(home, seen)
        assertEquals(x.doc, y.doc); assertEquals(900, x.doc.motion.time); assertEquals(WallMode.LINKED, y.doc.wall)
        assertEquals(setOf(Topic.MOTION), x.clashes); assertEquals(x.clashes, y.clashes); assertEquals(setOf(Topic.MOTION), x.taken); assertEquals(setOf(Topic.WALL), y.taken)
        assertTrue("Nothing is left to say", x.doc.merge(y.doc, seen).taken.isEmpty())
        // At the same moment the launcher's word stays, on both sides.
        val p = one.with(Topic.WALL, one.wall(WallMode.LINKED), Side.HOME, 70); val q = one.with(Topic.WALL, one.wall(WallMode.REACTIVE), Side.LOCK, 70)
        assertEquals(WallMode.LINKED, p.merge(q, seen).doc.wall); assertEquals(WallMode.LINKED, q.merge(p, seen).doc.wall)
    }

    @Test fun `a clock set back does not lose a change`() {
        val d = Shared().with(Topic.WALL, Shared().wall(WallMode.LINKED), Side.HOME, 9_000); val e = d.with(Topic.WALL, d.wall(WallMode.REACTIVE), Side.LOCK, 10)
        assertEquals(WallMode.REACTIVE, d.merge(e, emptyMap()).doc.wall)
    }

    @Test fun `a mode is followed only where it is tied`() {
        val d = links(Shared(), Pair2("5", a), Pair2("6", b))
        assertEquals(a, d.follow(Move(Side.HOME, "", "5"), Side.LOCK, "")); assertEquals("6", d.follow(Move(Side.LOCK, "", b), Side.HOME, ""))
        assertNull("Already there", d.follow(Move(Side.HOME, "", "5"), Side.LOCK, a))
        assertEquals("", d.follow(Move(Side.HOME, "5", ""), Side.LOCK, a))
        assertEquals("A mode without a partner lets go of the last one", "", d.follow(Move(Side.HOME, "5", "9"), Side.LOCK, a))
        assertNull("A look the user chose there by hand stays", d.follow(Move(Side.HOME, "5", ""), Side.LOCK, b))
        assertNull(d.follow(Move(Side.HOME, "", "9"), Side.LOCK, b)); assertNull("Its own word is no news", d.follow(Move(Side.HOME, "", "5"), Side.HOME, ""))
        assertNull(links(d, Pair2("5", a), lead = false).follow(Move(Side.LOCK, "", a), Side.HOME, ""))
    }

    @Test fun `a new tie takes the place of old ones`() {
        val d = links(Shared(), Pair2("5", a), Pair2("6", b)); val e = d.with(Topic.LINKS, d.linked("5", b), Side.HOME, 20)
        assertEquals(listOf(Pair2("5", b)), e.pairs); assertEquals(emptyList<Pair2>(), e.with(Topic.LINKS, e.linked("5", null), Side.HOME, 30).pairs)
    }

    @Test fun `versions meet where both can`() { assertEquals(1, Protocol.common(1, 1)); assertEquals(1, Protocol.common(7, 1)); assertNull(Protocol.common(7, 5)); assertNull(Protocol.common(0, 0)) }

    @Test fun `every motion begins and ends exactly on the picture and never jumps`() {
        for (s in Style.entries) for (e in Ease.entries) for (k in listOf(0.1f, 1f)) {
            val m = Motion(style = s, ease = e, time = 1000, strength = k, blur = 1f, zoom = 1f); val from = m.at(0)
            assertEquals("$s", Pose.REST.copy(ui = 0f, uiZoom = from.uiZoom, uiDy = from.uiDy), from); assertEquals(Pose.REST, m.at(1000)); assertEquals(from, m.at(-50))
            var last = from
            for (t in 0L..1000L step 8) { val p = m.at(t)
                assertTrue("$s $e at $t", p.zoom >= 1f && p.front >= 1f && p.blur in 0f..28f && p.dim in 0f..0.5f && p.ui in 0f..1f && p.wave in 0f..1f)
                assertTrue("$s uncovers the edge at $t", abs(p.dx) <= (p.zoom - 1) / 2 + 1e-5f)
                assertTrue("$s $e jumps at $t", abs(p.zoom - last.zoom) < 0.02f && abs(p.front - last.front) < 0.03f && abs(p.ui - last.ui) < 0.08f && abs(p.dx - last.dx) < 0.01f && abs(p.uiZoom - last.uiZoom) < 0.03f)
                last = p
            }
            val end = m.at(999); assertTrue("$s $e ends with a jump", abs(end.ui - 1) < 0.03f && abs(end.uiZoom - 1) < 0.01f && abs(end.zoom - 1) < 0.01f)
        }
        assertEquals(Pose.REST, Motion(on = false).at(0))
    }

    @Test fun `an old arrival does not play`() {
        assertTrue(Arrival(1000, 100, "").fresh(1200)); assertFalse(Arrival(1000, 100, "").fresh(9000)); assertFalse("From before a restart", Arrival(9000, 100, "").fresh(50))
        assertEquals(Arrival(5, 500, "p"), Arrival.of(JSONObject("""{"at":5,"hold":9999,"picture":"p"}""")))
    }

    @Test fun `effects give way to heat, memory and an empty battery, and come back`() {
        fun at(l: Level, s: Strain) = Budget.of(Shared().let { it.with(Topic.SWITCHES, it.switches(l), Side.HOME, 1) }, s)
        assertEquals(Level.BALANCED, Shared().level)
        assertEquals(Budget(true, true, true, 60, Budget.Why.NONE), at(Level.BALANCED, Strain())); assertEquals(120, at(Level.CINEMATIC, Strain()).fps)
        assertEquals(Budget.Why.LEVEL, at(Level.ECO, Strain()).why); assertFalse(at(Level.ECO, Strain()).moves)
        for (l in listOf(Level.BALANCED, Level.CINEMATIC, Level.CUSTOM)) {
            assertEquals(Budget.Why.HOT, at(l, Strain(thermal = 3)).why); assertFalse(at(l, Strain(thermal = 3)).pictures); assertFalse(at(l, Strain(tight = true)).moves)
            assertFalse(at(l, Strain(saver = true)).moves); assertFalse(at(l, Strain(charge = 9)).moves); assertTrue(at(l, Strain(charge = 9, plugged = true)).moves)
            assertFalse(at(l, Strain(still = true)).moves); assertFalse(at(l, Strain(thermal = 2)).blurs)
        }
        val m = Motion(time = 900); assertFalse(at(Level.ECO, Strain()).fit(m).on); assertEquals(m.copy(blur = 0f, time = 400), at(Level.BALANCED, Strain(thermal = 2)).fit(m)); assertEquals(m, at(Level.CINEMATIC, Strain()).fit(m))
    }

    @Test fun `eco keeps only what costs nothing`() {
        val d = Shared().let { it.with(Topic.SWITCHES, it.switches(Level.ECO), Side.HOME, 1) }
        assertEquals(setOf(Share.FOCUS, Share.AUTOMATION), Share.entries.filter { d.on(it) }.toSet()); assertTrue("The user's own choice is kept for later", d.wants(Share.WALLPAPER))
    }

    @Test fun `a silent partner is left in peace longer each time`() {
        val b = Breaker(listOf(100, 1000)); repeat(2) { b.bad(0) }; assertTrue(b.may(0)); b.bad(0); assertFalse(b.may(99)); assertTrue(b.may(100)); b.bad(100); assertFalse(b.may(1000)); assertTrue(b.may(1100)); b.good(); assertTrue(b.may(0))
        val g = Gate(2, 100); assertTrue(g.pass(0) && g.pass(1)); assertFalse(g.pass(50)); assertTrue(g.pass(101))
    }
}
