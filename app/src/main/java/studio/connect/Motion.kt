package studio.connect

import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** [BARU] What happens between the lock screen and the home screen. */
enum class Style(val id: String) {
    ZOOM("zoom"), REVEAL("reveal"), FLUID("fluid"), DISSOLVE("dissolve"), GLASS("glass"), PARALLAX("parallax"), OBJECT("object"), AMBIENT("ambient");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: ZOOM }
}

enum class Ease(val id: String) {
    SMOOTH("smooth"), SOFT("soft"), SPRING("spring"), LINEAR("linear");
    fun at(x: Float): Float { val t = x.coerceIn(0f, 1f); return when (this) {
        SMOOTH -> t * t * t * (t * (t * 6 - 15) + 10)
        SOFT -> 1 - (1 - t).pow(3)
        SPRING -> if (t == 1f) 1f else (1 - exp(-6.5 * t) * kotlin.math.cos(1.6 * PI * t)).toFloat()
        LINEAR -> t
    } }
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: SMOOTH }
}

/** Where everything is at one moment. The picture and the lock screen's picture are alike when all of this is at rest. */
data class Pose(
    /** Size of the picture, 1 is at rest. */ val zoom: Float = 1f, /** Size of the subject in front of it. */ val front: Float = 1f,
    /** Sideways and down, as a part of the screen's width. */ val dx: Float = 0f, val dy: Float = 0f,
    /** Blur of the picture in dp. */ val blur: Float = 0f, /** Darkness over the picture. */ val dim: Float = 0f, /** How far a wave bends the picture, 0 to 1. */ val wave: Float = 0f,
    /** Icons and widgets. */ val ui: Float = 1f, val uiZoom: Float = 1f, val uiDy: Float = 0f,
) { val rests get() = this == REST; companion object { val REST = Pose() } }

data class Motion(val on: Boolean = true, val style: Style = Style.ZOOM, /** Milliseconds. */ val time: Int = 620, val strength: Float = 0.6f, val blur: Float = 0.4f, val zoom: Float = 0.5f, val ease: Ease = Ease.SMOOTH) {
    /**
     * The pose after [ms]. It begins and ends at rest for the picture: at the first moment it covers the lock screen's picture exactly,
     * and at the last it covers the wallpaper exactly, so neither end can jump. Only icons and widgets start out of sight.
     */
    fun at(ms: Long): Pose {
        if (!on || ms >= time) return Pose.REST
        val t = (ms.coerceAtLeast(0) / time.toFloat()); val e = ease.at(t)
        // Out and back again, without a corner at either end.
        val swing = sin(PI * Ease.SMOOTH.at(t)).toFloat().coerceAtLeast(0f)
        val late = ease.at((t - 0.25f) / 0.75f); val z = 0.24f * zoom * strength; val b = 28 * blur * strength
        val shown = late.coerceIn(0f, 1f)
        return when (style) {
            Style.ZOOM -> Pose(zoom = 1 + z * swing, front = 1 + z * 1.4f * swing, blur = b * 0.35f * swing, ui = shown, uiZoom = 1 + 0.18f * strength * (1 - late))
            Style.REVEAL -> Pose(zoom = 1 + z * 0.4f * swing, front = 1 + z * 2.4f * swing, blur = b * 0.7f * swing, ui = shown, uiZoom = 0.82f + 0.18f * late)
            Style.FLUID -> Pose(zoom = 1 + z * 0.3f * swing, wave = strength * swing, blur = b * 0.2f * swing, ui = shown, uiDy = 0.05f * strength * (1 - late))
            Style.DISSOLVE -> Pose(ui = e.coerceIn(0f, 1f))
            Style.GLASS -> Pose(blur = b * swing, dim = 0.12f * strength * swing, ui = shown, uiZoom = 1.06f - 0.06f * late)
            Style.PARALLAX -> Pose(zoom = 1 + z * 0.7f * swing, front = 1 + z * swing, dx = 0.05f * strength * swing * zoomRoom(z * 0.7f * swing), ui = shown, uiZoom = 1f, uiDy = 0.12f * strength * (1 - late))
            Style.OBJECT -> Pose(zoom = 1 + z * 0.3f * swing, front = 1 + z * 1.2f * swing, blur = b * swing, ui = shown)
            Style.AMBIENT -> Pose(dim = 0.45f * strength * swing, ui = shown)
        }
    }

    /** A sideways move may never uncover the picture's edge: it uses only what the zoom has given. */
    private fun zoomRoom(over: Float) = (over / 2 / (0.05f * strength).coerceAtLeast(0.001f)).coerceIn(0f, 1f)

    fun toJson(): JSONObject = JSONObject().put("on", on).put("style", style.id).put("time", time).put("strength", pct(strength)).put("blur", pct(blur)).put("zoom", pct(zoom)).put("ease", ease.id)
    private fun pct(f: Float) = Math.round(f * 100)

    companion object {
        const val LEAST = 200; const val MOST = 1600
        fun of(o: JSONObject): Motion { val d = Motion()
            fun part(k: String, usual: Float) = o.optInt(k, Math.round(usual * 100)).coerceIn(0, 100) / 100f
            return Motion(o.optBoolean("on", true), Style.of(o.optString("style")), o.optInt("time", d.time).coerceIn(LEAST, MOST), part("strength", d.strength), part("blur", d.blur), part("zoom", d.zoom), Ease.of(o.optString("ease")))
        }
    }
}

/** What the lock screen tells the home screen after Android itself has unlocked. [at] is SystemClock.elapsedRealtime, the same clock in both apps. */
data class Arrival(val at: Long, /** How long the lock screen still fades over the home screen. */ val hold: Int, /** The picture that was on it, or empty when it is one of its own. */ val picture: String) {
    fun toJson(): JSONObject = JSONObject().put("at", at).put("hold", hold).put("picture", picture)
    /** An old message must not play when the home screen is next opened. */
    fun fresh(now: Long) = now - at in 0..MOST
    companion object {
        const val MOST = 4_000L
        fun of(o: JSONObject) = Arrival(o.optLong("at", 0), o.optInt("hold", 0).coerceIn(0, 500), o.optString("picture").take(80))
    }
}
