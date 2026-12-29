package com.lockstudio.depth

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout

/** [BARU] Changes single digits of the clock, with the real clock above the controls. */
class DigitEditorActivity : StudioPage() {
    private var place = 0
    private var layers: DepthStore.Layers? = null
    private var live: MultiStyleDepthClockView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LockNotificationService.unlocked(this)) { finish(); return }
        place = savedInstanceState?.getInt("place") ?: 0
        val app = applicationContext
        work({ DepthStore.load(app) }) { layers = it.getOrNull(); live?.invalidate() }
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("place", place) }

    private val mode get() = MultiStyleDepthClockView.depthMode(prefs)
    private fun looks() = DigitLooks.read(prefs, mode) ?: List(DigitLooks.PLACES) { DigitLook() }
    private fun change(edit: (DigitLook) -> DigitLook) {
        DigitLooks.write(prefs, mode, looks().mapIndexed { i, d -> if (i == place) edit(d) else d })
        live?.invalidate()
    }
    private fun names() = listOf(t("Jam 1", "Hour 1"), t("Jam 2", "Hour 2"), t("Minit 1", "Minute 1"), t("Minit 2", "Minute 2"))

    override fun build() {
        title(t("Setiap angka", "Single digits"), t("Perubahan ini milik mod ", "These changes belong to the mode ") + StudioLocale.t(this, mode.title) + ".")
        if (GlassNumerals.active(prefs) != null) {
            note(t("Angka kaca sedang digunakan dan dilukis sebagai satu bongkah, jadi angka tidak boleh diubah satu-satu. Tukar \"Jam kaca\" kepada gaya jam dahulu.",
                "The glass digits are on. They are drawn as one block, so single digits can't be changed. Set \"Glass clock\" to the clock style first."))
        }
        val height = (resources.displayMetrics.heightPixels * .42f).toInt()
        val view = object : MultiStyleDepthClockView(this@DigitEditorActivity) {}.apply {
            previewNotificationCount = 0
            layerProvider = { layers }
            contentDescription = this@DigitEditorActivity.t("Pratonton", "Preview")
        }
        live = view
        root.addView(StudioScreenFrame(this@DigitEditorActivity).apply { addView(view) }, LinearLayout.LayoutParams(-1, height).apply { topMargin = dp(8); bottomMargin = dp(8) })

        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        names().forEachIndexed { i, name ->
            row.addView(Button(this).apply {
                text = name; isAllCaps = false; textSize = 12f; minWidth = 0; minimumWidth = 0
                isSelected = i == place
                if (i == place) { background = FlowUi.pill(context, FlowUi.accent(context), 18); setTextColor(FlowUi.onAccent(context)) }
                setOnClickListener { place = i; refresh() }
            }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        }
        root.addView(row)

        val now = looks()[place]
        section(t("Bentuk", "Shape")).let { box ->
            slider(box, t("Kiri dan kanan", "Left and right"), -300, 300, now.x) { v -> change { it.copy(x = v) } }
            slider(box, t("Atas dan bawah", "Up and down"), -500, 500, now.y) { v -> change { it.copy(y = v) } }
            slider(box, t("Tinggi", "Height"), 50, 180, now.height, "%") { v -> change { it.copy(height = v) } }
            slider(box, t("Lebar", "Width"), 50, 180, now.width, "%") { v -> change { it.copy(width = v) } }
            slider(box, t("Ketebalan", "Thickness"), 0, 100, now.bold) { v -> change { it.copy(bold = v) } }
            slider(box, t("Putaran", "Rotation"), -45, 45, now.turn, "°") { v -> change { it.copy(turn = v) } }
        }
        section(t("Warna dan material", "Colour and material")).let { box ->
            row(box, t("Warna", "Colour"), if (now.color == 0) t("Ikut warna jam", "Same as the clock") else StudioColours.label(now.color, StudioLocale.ms(this))) {
                StudioColours.choose(this, now.color) { c -> change { it.copy(color = c) }; refresh() }
            }
            val materials = listOf("", "solid", "outline") + ClockMaterials.added
            fun label(id: String) = if (id.isEmpty()) t("Ikut material jam", "Same as the clock") else ClockMaterials.label(id, StudioLocale.ms(this))
            row(box, "Material", label(now.material)) {
                choose("Material", materials.map(::label), materials.indexOf(now.material)) { i -> change { it.copy(material = materials[i]) }; refresh() }
            }
            slider(box, t("Kelegapan", "Opacity"), 15, 100, now.opacity, "%") { v -> change { it.copy(opacity = v) } }
        }
        section("Reset").let { box ->
            row(box, t("Reset angka ini", "Reset this digit")) { change { DigitLook() }; refresh() }
            row(box, t("Reset semua angka dalam mod ini", "Reset all digits of this mode")) { DigitLooks.reset(prefs, mode); refresh() }
        }
        note(t("Berfungsi pada jam digital berangka. Jam analog, segmen, perkataan dan lapisan bebas tidak berubah. Dengan format 12 jam, waktu seperti 9:05 bermula pada Jam 2.",
            "Works on clocks with digits. Analogue, segment, word and free-layer clocks do not change. In 12-hour format, a time such as 9:05 starts at Hour 2."))
    }
}
