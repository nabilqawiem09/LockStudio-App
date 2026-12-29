package com.lockstudio.depth

import android.annotation.SuppressLint
import android.graphics.*

/**
 * Passes the first [limit] drawing calls on to [to] and leaves the rest out. A new process then builds the graphics
 * card's programs a few at a time, over several frames; see [ColdStart]. It only forwards, so there is one line for
 * every method of Canvas. Vector icons draw past it and simply come with the first whole frame.
 */
@SuppressLint("NewApi") // Older Android versions never call the newer methods.
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal class StagedCanvas(private val to: Canvas, private val limit: Int) : Canvas() {
    // Canvas asks isHardwareAccelerated() while it is still being made, before [to] is known.
    private var built = false
    init { built = true }

    /** Drawing calls so far, with those left out. */
    var calls = 0
        private set
    /** Something was left out. */
    val cut get() = calls > limit

    private fun next() = ++calls <= limit

    override fun drawPicture(a: Picture) { if (next()) to.drawPicture(a) }
    override fun drawPicture(a: Picture, b: RectF) { if (next()) to.drawPicture(a, b) }
    override fun drawPicture(a: Picture, b: Rect) { if (next()) to.drawPicture(a, b) }
    override fun drawArc(a: RectF, b: Float, c: Float, d: Boolean, e: Paint) { if (next()) to.drawArc(a, b, c, d, e) }
    override fun drawArc(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Boolean, h: Paint) { if (next()) to.drawArc(a, b, c, d, e, f, g, h) }
    override fun drawARGB(a: Int, b: Int, c: Int, d: Int) { if (next()) to.drawARGB(a, b, c, d) }
    override fun drawBitmap(a: Bitmap, b: Float, c: Float, d: Paint?) { if (next()) to.drawBitmap(a, b, c, d) }
    override fun drawBitmap(a: Bitmap, b: Rect?, c: RectF, d: Paint?) { if (next()) to.drawBitmap(a, b, c, d) }
    override fun drawBitmap(a: Bitmap, b: Rect?, c: Rect, d: Paint?) { if (next()) to.drawBitmap(a, b, c, d) }
    override fun drawBitmap(a: IntArray, b: Int, c: Int, d: Float, e: Float, f: Int, g: Int, h: Boolean, i: Paint?) { if (next()) to.drawBitmap(a, b, c, d, e, f, g, h, i) }
    override fun drawBitmap(a: IntArray, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Boolean, i: Paint?) { if (next()) to.drawBitmap(a, b, c, d, e, f, g, h, i) }
    override fun drawBitmap(a: Bitmap, b: Matrix, c: Paint?) { if (next()) to.drawBitmap(a, b, c) }
    override fun drawBitmapMesh(a: Bitmap, b: Int, c: Int, d: FloatArray, e: Int, f: IntArray?, g: Int, h: Paint?) { if (next()) to.drawBitmapMesh(a, b, c, d, e, f, g, h) }
    override fun drawCircle(a: Float, b: Float, c: Float, d: Paint) { if (next()) to.drawCircle(a, b, c, d) }
    override fun drawColor(a: Int) { if (next()) to.drawColor(a) }
    override fun drawColor(a: Long) { if (next()) to.drawColor(a) }
    override fun drawColor(a: Int, b: PorterDuff.Mode) { if (next()) to.drawColor(a, b) }
    override fun drawColor(a: Int, b: BlendMode) { if (next()) to.drawColor(a, b) }
    override fun drawColor(a: Long, b: BlendMode) { if (next()) to.drawColor(a, b) }
    override fun drawLine(a: Float, b: Float, c: Float, d: Float, e: Paint) { if (next()) to.drawLine(a, b, c, d, e) }
    override fun drawLines(a: FloatArray, b: Int, c: Int, d: Paint) { if (next()) to.drawLines(a, b, c, d) }
    override fun drawLines(a: FloatArray, b: Paint) { if (next()) to.drawLines(a, b) }
    override fun drawOval(a: RectF, b: Paint) { if (next()) to.drawOval(a, b) }
    override fun drawOval(a: Float, b: Float, c: Float, d: Float, e: Paint) { if (next()) to.drawOval(a, b, c, d, e) }
    override fun drawPaint(a: Paint) { if (next()) to.drawPaint(a) }
    override fun drawPatch(a: NinePatch, b: Rect, c: Paint?) { if (next()) to.drawPatch(a, b, c) }
    override fun drawPatch(a: NinePatch, b: RectF, c: Paint?) { if (next()) to.drawPatch(a, b, c) }
    override fun drawPath(a: Path, b: Paint) { if (next()) to.drawPath(a, b) }
    override fun drawPoint(a: Float, b: Float, c: Paint) { if (next()) to.drawPoint(a, b, c) }
    override fun drawPoints(a: FloatArray, b: Int, c: Int, d: Paint) { if (next()) to.drawPoints(a, b, c, d) }
    override fun drawPoints(a: FloatArray, b: Paint) { if (next()) to.drawPoints(a, b) }
    override fun drawPosText(a: CharArray, b: Int, c: Int, d: FloatArray, e: Paint) { if (next()) to.drawPosText(a, b, c, d, e) }
    override fun drawPosText(a: String, b: FloatArray, c: Paint) { if (next()) to.drawPosText(a, b, c) }
    override fun drawRect(a: RectF, b: Paint) { if (next()) to.drawRect(a, b) }
    override fun drawRect(a: Rect, b: Paint) { if (next()) to.drawRect(a, b) }
    override fun drawRect(a: Float, b: Float, c: Float, d: Float, e: Paint) { if (next()) to.drawRect(a, b, c, d, e) }
    override fun drawRGB(a: Int, b: Int, c: Int) { if (next()) to.drawRGB(a, b, c) }
    override fun drawRoundRect(a: RectF, b: Float, c: Float, d: Paint) { if (next()) to.drawRoundRect(a, b, c, d) }
    override fun drawRoundRect(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Paint) { if (next()) to.drawRoundRect(a, b, c, d, e, f, g) }
    override fun drawDoubleRoundRect(a: RectF, b: Float, c: Float, d: RectF, e: Float, f: Float, g: Paint) { if (next()) to.drawDoubleRoundRect(a, b, c, d, e, f, g) }
    override fun drawDoubleRoundRect(a: RectF, b: FloatArray, c: RectF, d: FloatArray, e: Paint) { if (next()) to.drawDoubleRoundRect(a, b, c, d, e) }
    override fun drawGlyphs(a: IntArray, b: Int, c: FloatArray, d: Int, e: Int, f: android.graphics.fonts.Font, g: Paint) { if (next()) to.drawGlyphs(a, b, c, d, e, f, g) }
    override fun drawText(a: CharArray, b: Int, c: Int, d: Float, e: Float, f: Paint) { if (next()) to.drawText(a, b, c, d, e, f) }
    override fun drawText(a: String, b: Float, c: Float, d: Paint) { if (next()) to.drawText(a, b, c, d) }
    override fun drawText(a: String, b: Int, c: Int, d: Float, e: Float, f: Paint) { if (next()) to.drawText(a, b, c, d, e, f) }
    override fun drawText(a: CharSequence, b: Int, c: Int, d: Float, e: Float, f: Paint) { if (next()) to.drawText(a, b, c, d, e, f) }
    override fun drawTextOnPath(a: CharArray, b: Int, c: Int, d: Path, e: Float, f: Float, g: Paint) { if (next()) to.drawTextOnPath(a, b, c, d, e, f, g) }
    override fun drawTextOnPath(a: String, b: Path, c: Float, d: Float, e: Paint) { if (next()) to.drawTextOnPath(a, b, c, d, e) }
    override fun drawTextRun(a: CharArray, b: Int, c: Int, d: Int, e: Int, f: Float, g: Float, h: Boolean, i: Paint) { if (next()) to.drawTextRun(a, b, c, d, e, f, g, h, i) }
    override fun drawTextRun(a: CharSequence, b: Int, c: Int, d: Int, e: Int, f: Float, g: Float, h: Boolean, i: Paint) { if (next()) to.drawTextRun(a, b, c, d, e, f, g, h, i) }
    override fun drawTextRun(a: android.graphics.text.MeasuredText, b: Int, c: Int, d: Int, e: Int, f: Float, g: Float, h: Boolean, i: Paint) { if (next()) to.drawTextRun(a, b, c, d, e, f, g, h, i) }
    override fun drawVertices(a: Canvas.VertexMode, b: Int, c: FloatArray, d: Int, e: FloatArray?, f: Int, g: IntArray?, h: Int, i: ShortArray?, j: Int, k: Int, l: Paint) { if (next()) to.drawVertices(a, b, c, d, e, f, g, h, i, j, k, l) }
    override fun drawRenderNode(a: RenderNode) { if (next()) to.drawRenderNode(a) }
    override fun drawMesh(a: Mesh, b: BlendMode?, c: Paint) { if (next()) to.drawMesh(a, b, c) }

    override fun isHardwareAccelerated(): Boolean = built && to.isHardwareAccelerated()
    override fun enableZ() = to.enableZ()
    override fun disableZ() = to.disableZ()
    override fun isOpaque(): Boolean = to.isOpaque()
    override fun getWidth(): Int = to.getWidth()
    override fun getHeight(): Int = to.getHeight()
    override fun getDensity(): Int = to.getDensity()
    override fun setDensity(a: Int) = to.setDensity(a)
    override fun getMaximumBitmapWidth(): Int = to.getMaximumBitmapWidth()
    override fun getMaximumBitmapHeight(): Int = to.getMaximumBitmapHeight()
    override fun save(): Int = to.save()
    override fun saveLayer(a: RectF?, b: Paint?, c: Int): Int = to.saveLayer(a, b, c)
    override fun saveLayer(a: RectF?, b: Paint?): Int = to.saveLayer(a, b)
    override fun saveLayer(a: Float, b: Float, c: Float, d: Float, e: Paint?, f: Int): Int = to.saveLayer(a, b, c, d, e, f)
    override fun saveLayer(a: Float, b: Float, c: Float, d: Float, e: Paint?): Int = to.saveLayer(a, b, c, d, e)
    override fun saveLayerAlpha(a: RectF?, b: Int, c: Int): Int = to.saveLayerAlpha(a, b, c)
    override fun saveLayerAlpha(a: RectF?, b: Int): Int = to.saveLayerAlpha(a, b)
    override fun saveLayerAlpha(a: Float, b: Float, c: Float, d: Float, e: Int, f: Int): Int = to.saveLayerAlpha(a, b, c, d, e, f)
    override fun saveLayerAlpha(a: Float, b: Float, c: Float, d: Float, e: Int): Int = to.saveLayerAlpha(a, b, c, d, e)
    override fun restore() = to.restore()
    override fun getSaveCount(): Int = to.getSaveCount()
    override fun restoreToCount(a: Int) = to.restoreToCount(a)
    override fun translate(a: Float, b: Float) = to.translate(a, b)
    override fun scale(a: Float, b: Float) = to.scale(a, b)
    override fun rotate(a: Float) = to.rotate(a)
    override fun skew(a: Float, b: Float) = to.skew(a, b)
    override fun concat(a: Matrix?) = to.concat(a)
    override fun concat(a: Matrix44?) = to.concat(a)
    override fun setMatrix(a: Matrix?) = to.setMatrix(a)
    override fun getMatrix(a: Matrix) = to.getMatrix(a)
    override fun clipRect(a: RectF, b: Region.Op): Boolean = to.clipRect(a, b)
    override fun clipRect(a: Rect, b: Region.Op): Boolean = to.clipRect(a, b)
    override fun clipRect(a: RectF): Boolean = to.clipRect(a)
    override fun clipOutRect(a: RectF): Boolean = to.clipOutRect(a)
    override fun clipRect(a: Rect): Boolean = to.clipRect(a)
    override fun clipOutRect(a: Rect): Boolean = to.clipOutRect(a)
    override fun clipRect(a: Float, b: Float, c: Float, d: Float, e: Region.Op): Boolean = to.clipRect(a, b, c, d, e)
    override fun clipRect(a: Float, b: Float, c: Float, d: Float): Boolean = to.clipRect(a, b, c, d)
    override fun clipOutRect(a: Float, b: Float, c: Float, d: Float): Boolean = to.clipOutRect(a, b, c, d)
    override fun clipRect(a: Int, b: Int, c: Int, d: Int): Boolean = to.clipRect(a, b, c, d)
    override fun clipOutRect(a: Int, b: Int, c: Int, d: Int): Boolean = to.clipOutRect(a, b, c, d)
    override fun clipPath(a: Path, b: Region.Op): Boolean = to.clipPath(a, b)
    override fun clipPath(a: Path): Boolean = to.clipPath(a)
    override fun clipOutPath(a: Path): Boolean = to.clipOutPath(a)
    override fun clipShader(a: Shader) = to.clipShader(a)
    override fun clipOutShader(a: Shader) = to.clipOutShader(a)
    override fun getDrawFilter(): DrawFilter? = to.getDrawFilter()
    override fun setDrawFilter(a: DrawFilter?) = to.setDrawFilter(a)
    override fun quickReject(a: RectF, b: Canvas.EdgeType): Boolean = to.quickReject(a, b)
    override fun quickReject(a: RectF): Boolean = to.quickReject(a)
    override fun quickReject(a: Path, b: Canvas.EdgeType): Boolean = to.quickReject(a, b)
    override fun quickReject(a: Path): Boolean = to.quickReject(a)
    override fun quickReject(a: Float, b: Float, c: Float, d: Float, e: Canvas.EdgeType): Boolean = to.quickReject(a, b, c, d, e)
    override fun quickReject(a: Float, b: Float, c: Float, d: Float): Boolean = to.quickReject(a, b, c, d)
    override fun getClipBounds(a: Rect): Boolean = to.getClipBounds(a)
}
