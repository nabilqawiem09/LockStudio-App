package com.lockstudio.depth

import android.content.SharedPreferences
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] The user's own changes to one digit of the time. Places are 0 to 3, for HH:mm. */
internal data class DigitLook(
    /** Shift in thousandths of the screen width. */
    val x: Int = 0,
    val y: Int = 0,
    /** Percent. */
    val width: Int = 100,
    val height: Int = 100,
    val turn: Int = 0,
    /** Extra thickness, 0 to 100. */
    val bold: Int = 0,
    /** 0 keeps the colour of the clock. */
    val color: Int = 0,
    val opacity: Int = 100,
    /** Empty keeps the material of the clock. */
    val material: String = "",
) {
    val plain get() = this == DigitLook()
    /** Has to be painted apart from the other digits. */
    val ownInk get() = color != 0 || opacity < 100 || material.isNotEmpty()

    fun bounded() = DigitLook(x.coerceIn(-300, 300), y.coerceIn(-500, 500), width.coerceIn(50, 180), height.coerceIn(50, 180),
        turn.coerceIn(-45, 45), bold.coerceIn(0, 100), if (color == 0) 0 else color or 0xff000000.toInt(), opacity.coerceIn(15, 100),
        material.takeIf { it in ClockMaterials.added || it == "solid" || it == "outline" } ?: "")
}

internal object DigitLooks {
    const val KEY = "master_digits"
    const val PLACES = 4

    /** One set of four for each depth mode. A mode without changes has none. */
    fun decode(raw: String?): Map<String, List<DigitLook>> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return runCatching { parse(raw) }.getOrDefault(emptyMap())
    }

    /** Throws on anything that is not a valid set, for imported presets. */
    fun parse(raw: String): Map<String, List<DigitLook>> {
        require(raw.length <= 6000)
        val json = JSONObject(raw)
        return json.keys().asSequence().associateWith { mode ->
            require(MultiStyleDepthClockView.DepthMode.entries.any { it.name == mode })
            val items = json.getJSONArray(mode)
            require(items.length() == PLACES)
            (0 until PLACES).map { i ->
                val o = items.getJSONObject(i)
                DigitLook(o.optInt("x"), o.optInt("y"), o.optInt("w", 100), o.optInt("h", 100), o.optInt("r"), o.optInt("b"),
                    o.optInt("c"), o.optInt("o", 100), o.optString("m")).bounded()
            }
        }.filterValues { list -> list.any { !it.plain } }
    }

    fun encode(all: Map<String, List<DigitLook>>): String = JSONObject().apply {
        all.filterValues { list -> list.any { !it.plain } }.forEach { (mode, list) ->
            put(mode, JSONArray().apply {
                list.forEach { d ->
                    put(JSONObject().apply {
                        if (d.x != 0) put("x", d.x)
                        if (d.y != 0) put("y", d.y)
                        if (d.width != 100) put("w", d.width)
                        if (d.height != 100) put("h", d.height)
                        if (d.turn != 0) put("r", d.turn)
                        if (d.bold != 0) put("b", d.bold)
                        if (d.color != 0) put("c", d.color)
                        if (d.opacity != 100) put("o", d.opacity)
                        if (d.material.isNotEmpty()) put("m", d.material)
                    })
                }
            })
        }
    }.toString()

    // The setting is read for every frame but changes only in the editor.
    private var raw: String? = null
    private var decoded: Map<String, List<DigitLook>> = emptyMap()
    @Synchronized private fun all(p: SharedPreferences): Map<String, List<DigitLook>> {
        val now = p.getString(KEY, null)
        if (now != raw) { decoded = decode(now); raw = now }
        return decoded
    }

    fun read(p: SharedPreferences, mode: MultiStyleDepthClockView.DepthMode): List<DigitLook>? = all(p)[mode.name]
    fun write(p: SharedPreferences, mode: MultiStyleDepthClockView.DepthMode, looks: List<DigitLook>) {
        val next = encode(all(p) + (mode.name to looks.map { it.bounded() }))
        p.edit().apply { if (next == "{}") remove(KEY) else putString(KEY, next) }.apply()
    }
    fun reset(p: SharedPreferences, mode: MultiStyleDepthClockView.DepthMode) = write(p, mode, List(PLACES) { DigitLook() })

    /** The place of the digit number [index] in the hours or minutes; one-digit hours take the second place. */
    fun place(minutes: Boolean, index: Int, hourDigits: Int): Int = (if (minutes) 2 + index else index + (2 - hourDigits).coerceIn(0, 1)).let { if (minutes) it.coerceAtMost(3) else it.coerceAtMost(1) }

    /** Moves, sizes, turns and thickens one digit about its own centre. [w] is the width of the screen. */
    fun shape(part: Path, look: DigitLook, w: Float) {
        val box = RectF()
        part.computeBounds(box, true)
        if (box.isEmpty) return
        if (look.bold > 0) {
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND
                strokeWidth = minOf(box.width(), box.height()) * .0016f * look.bold
            }
            val thick = Path()
            if (pen.getFillPath(part, thick)) part.set(thick)
        }
        part.transform(Matrix().apply {
            setScale(look.width / 100f, look.height / 100f, box.centerX(), box.centerY())
            postRotate(look.turn.toFloat(), box.centerX(), box.centerY())
            postTranslate(look.x * w / 1000f, look.y * w / 1000f)
        })
    }
}
