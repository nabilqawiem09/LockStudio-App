package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.InputFilter
import android.widget.EditText

/** [BARU] The ready colours of the editors, and any colour as a hex code. */
internal object StudioColours {
    private val names = linkedMapOf(
        0xfffefefe.toInt() to ("Putih" to "White"), 0xff101114.toInt() to ("Hitam" to "Black"),
        0xffdfc393.toInt() to ("Champagne" to "Champagne"), 0xffbce9ff.toInt() to ("Biru ais" to "Ice blue"),
        0xff6fa8ff.toInt() to ("Biru" to "Blue"), 0xffb5a6ff.toInt() to ("Lavender" to "Lavender"),
        0xffeb85ba.toInt() to ("Merah jambu" to "Pink"), 0xffff7a6b.toInt() to ("Karang" to "Coral"),
        0xffffb85c.toInt() to ("Jingga" to "Amber"), 0xffb9ec37.toInt() to ("Limau" to "Lime"),
        0xff58dba4.toInt() to ("Zamrud" to "Emerald"))
    val values = names.keys.toList()
    fun hex(color: Int) = "#%06X".format(color and 0xffffff)
    fun label(color: Int, ms: Boolean) = names[color]?.let { if (ms) it.first else it.second } ?: hex(color)
    fun parse(text: String): Int? = Regex("#?([0-9a-fA-F]{6})").matchEntire(text.trim())?.let { it.groupValues[1].toInt(16) or 0xff000000.toInt() }

    /** 0 stands for "same as the clock". */
    fun choose(a: Activity, now: Int, done: (Int) -> Unit) {
        val ms = StudioLocale.ms(a)
        val all = listOf(0) + values
        val labels = listOf(if (ms) "Ikut warna jam" else "Same as the clock") + values.map { label(it, ms) } + (if (ms) "Kod warna…" else "Colour code…")
        AlertDialog.Builder(a).setTitle(if (ms) "Warna" else "Colour")
            .setSingleChoiceItems(labels.toTypedArray(), all.indexOf(now).let { if (it < 0) labels.lastIndex else it }) { dialog, i ->
                dialog.dismiss()
                if (i < all.size) done(all[i]) else {
                    val input = EditText(a).apply { setText(if (now == 0) "#" else hex(now)); setSelection(text.length); filters = arrayOf(InputFilter.LengthFilter(7)); hint = "#8FC7FF" }
                    AlertDialog.Builder(a).setTitle(if (ms) "Kod warna" else "Colour code").setView(FlowUi.padded(input))
                        .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                            val color = parse(input.text.toString())
                            if (color != null) done(color)
                            else android.widget.Toast.makeText(a, if (ms) "Guna 6 huruf atau nombor, contoh #8FC7FF" else "Use 6 letters or numbers, such as #8FC7FF", android.widget.Toast.LENGTH_LONG).show()
                        }.show()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
}
