package com.matty.signalmapper

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Draws a survey: heat map underneath, floor plan on top. Shared by the screen and image export. */
class MapPainter(private val dp: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()

    class View(val scale: Float, val ox: Float, val oy: Float) {
        fun x(w: Float) = w * scale + ox
        fun y(w: Float) = w * scale + oy
        fun world(sx: Float, sy: Float) = Pt((sx - ox) / scale, (sy - oy) / scale)
    }

    fun fit(points: List<Pt>, area: RectF): View {
        if (points.isEmpty()) return View(60 * dp, area.centerX(), area.centerY())
        val l = points.minOf { it.x }; val r = points.maxOf { it.x }; val t = points.minOf { it.y }; val b = points.maxOf { it.y }
        val s = min(area.width() / max(r - l + 1.6f, 4f), area.height() / max(b - t + 1.6f, 4f))
        return View(s, area.centerX() - (l + r) / 2 * s, area.centerY() - (t + b) / 2 * s)
    }

    fun draw(
        c: Canvas, w: Float, h: Float, v: View, s: Survey, heat: Pair<HeatMap, Bitmap>?, layer: Layer,
        here: Pt? = null, facing: Pt? = null, picked: Sample? = null, extremes: Boolean = false,
    ) {
        c.drawColor(Palette.SURFACE)
        grid(c, w, h, v)
        heat?.let { (m, bmp) ->
            paint.reset(); paint.isFilterBitmap = true
            c.drawBitmap(bmp, null, RectF(v.x(m.left), v.y(m.top), v.x(m.left + m.width * m.cell), v.y(m.top + m.height * m.cell)), paint)
        }
        stroke(0x59FFFFFF, 1f)
        lines(c, v, s.path.map { it.at }, false)
        fill(0x8CEFEFEF.toInt())
        val half = max(0.025f * v.scale, dp * .6f)
        for (p in s.solids) c.drawRect(v.x(p.x) - half, v.y(p.y) - half, v.x(p.x) + half, v.y(p.y) + half, paint)
        stroke(Palette.INK, 3f)
        for (seg in s.walls) c.drawLine(v.x(seg.a.x), v.y(seg.a.y), v.x(seg.b.x), v.y(seg.b.y), paint)
        for (r in s.rooms) { stroke(Palette.INK, 3f); lines(c, v, r.outline, true) }
        if (s.openCorners.isNotEmpty()) {
            stroke(Palette.INK, 2f); paint.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 4 * dp), 0f)
            lines(c, v, s.openCorners.map { it.at }, false); paint.pathEffect = null
            for (k in s.openCorners) dot(c, v.x(k.at.x), v.y(k.at.y), 4f, Palette.INK)
        }
        for (r in s.rooms) {
            val m = Geometry.centroid(r.outline)
            label(c, r.name, v.x(m.x), v.y(m.y), 13f, true)
            label(c, "%.1f m²".format(r.area), v.x(m.x), v.y(m.y) + 15 * dp, 11f, false)
        }
        if (extremes && layer.isStrength) extremes(c, v, s, layer)
        picked?.let { dot(c, v.x(it.at.x), v.y(it.at.y), 6f, layer.value(it)?.let(layer::color) ?: Palette.NONE) }
        if (here != null) me(c, v.x(here.x), v.y(here.y), facing ?: Pt(0f, -1f))
    }

    private fun extremes(c: Canvas, v: View, s: Survey, layer: Layer) {
        val read = s.samples.filter { layer.value(it) != null }
        val best = read.maxByOrNull { layer.value(it)!! } ?: return
        val worst = read.minByOrNull { layer.value(it)!! }!!
        if (best.at.dist(worst.at) < 1f) return
        for ((name, x) in listOf("Best" to best, "Worst" to worst)) {
            dot(c, v.x(x.at.x), v.y(x.at.y), 5f, layer.color(layer.value(x)!!))
            label(c, "$name ${layer.value(x)!!.toInt()}", v.x(x.at.x), v.y(x.at.y) - 10 * dp, 11f, true)
        }
    }

    private fun grid(c: Canvas, w: Float, h: Float, v: View) {
        stroke(Palette.GRID, .7f)
        val a = v.world(0f, 0f); val b = v.world(w, h)
        val step = if (v.scale > 14 * dp) 1f else 5f
        var x = ceil(a.x / step) * step
        while (x <= b.x) { c.drawLine(v.x(x), 0f, v.x(x), h, paint); x += step }
        var y = ceil(a.y / step) * step
        while (y <= b.y) { c.drawLine(0f, v.y(y), w, v.y(y), paint); y += step }
        // Scale bar
        val len = listOf(10f, 5f, 2f, 1f).firstOrNull { it * v.scale < w * .35f } ?: 1f
        stroke(Palette.INK2, 2f)
        c.drawLine(12 * dp, h - 12 * dp, 12 * dp + len * v.scale, h - 12 * dp, paint)
        text(c, "${len.toInt()} m", 12 * dp, h - 17 * dp, 11f, Palette.INK2)
    }

    /** Colour key. Returns nothing; draws inside [r]. */
    fun legend(c: Canvas, r: RectF, layer: Layer) {
        if (layer.isStrength) {
            val bar = RectF(r.left, r.top, r.right, r.top + 10 * dp)
            paint.reset(); paint.isAntiAlias = true
            paint.shader = LinearGradient(bar.left, 0f, bar.right, 0f, IntArray(7) { Palette.ramp(it / 6f) }, null, Shader.TileMode.CLAMP)
            c.drawRoundRect(bar, 4 * dp, 4 * dp, paint); paint.shader = null
            val y = bar.bottom + 14 * dp
            text(c, "Weak ${layer.low} dBm", r.left, y, 11f, Palette.INK2)
            text(c, "Strong ${layer.high} dBm", r.right, y, 11f, Palette.INK2, Paint.Align.RIGHT)
        } else {
            var x = r.left
            for (k in layer.categories) {
                fill(k.color); c.drawRoundRect(x, r.top + 3 * dp, x + 12 * dp, r.top + 15 * dp, 3 * dp, 3 * dp, paint)
                x += 17 * dp
                text(c, k.label, x, r.top + 13 * dp, 12f, Palette.INK2)
                x += paint.measureText(k.label) + 14 * dp
            }
        }
    }

    fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, bold: Boolean = false) {
        fill(color); paint.textSize = size * dp; paint.textAlign = align
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        c.drawText(s, x, y, paint)
    }

    /** Text with a dark halo so it stays readable on any heat colour. */
    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, bold: Boolean) {
        paint.reset(); paint.isAntiAlias = true; paint.textSize = size * dp; paint.textAlign = Paint.Align.CENTER
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 4 * dp; paint.strokeJoin = Paint.Join.ROUND; paint.color = Palette.SURFACE
        c.drawText(s, x, y, paint)
        paint.style = Paint.Style.FILL; paint.color = Palette.INK
        c.drawText(s, x, y, paint)
    }

    private fun me(c: Canvas, x: Float, y: Float, f: Pt) {
        path.reset()
        path.moveTo(x + f.x * 18 * dp, y + f.y * 18 * dp)
        path.lineTo(x - f.y * 8 * dp, y + f.x * 8 * dp); path.lineTo(x + f.y * 8 * dp, y - f.x * 8 * dp); path.close()
        fill(Palette.INK); c.drawPath(path, paint)
        dot(c, x, y, 7f, Palette.INK)
    }

    private fun dot(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        fill(Palette.SURFACE); c.drawCircle(x, y, (r + 3.5f) * dp, paint)
        fill(Palette.INK); c.drawCircle(x, y, (r + 1.5f) * dp, paint)
        fill(color); c.drawCircle(x, y, r * dp, paint)
    }

    private fun lines(c: Canvas, v: View, p: List<Pt>, close: Boolean) {
        if (p.size < 2) return
        path.reset(); path.moveTo(v.x(p[0].x), v.y(p[0].y))
        for (i in 1 until p.size) path.lineTo(v.x(p[i].x), v.y(p[i].y))
        if (close) path.close()
        c.drawPath(path, paint)
    }
    private fun stroke(color: Int, w: Float) {
        paint.reset(); paint.isAntiAlias = true; paint.style = Paint.Style.STROKE; paint.color = color; paint.strokeWidth = w * dp
        paint.strokeJoin = Paint.Join.ROUND; paint.strokeCap = Paint.Cap.ROUND
    }
    private fun fill(color: Int) { paint.reset(); paint.isAntiAlias = true; paint.color = color }

    companion object {
        fun bitmap(m: HeatMap): Bitmap = Bitmap.createBitmap(m.pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}

/** Zoomable live map. */
class MapView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val painter = MapPainter(dp)
    private var view: MapPainter.View? = null
    private var userMoved = false
    private var heat: Pair<HeatMap, Bitmap>? = null
    private var building = false; private var stale = false

    var survey = Survey("", "", 0, false)
        set(v) { field = v; refreshHeat() }
    var layer = Layer.WIFI
        set(v) { field = v; heat = null; refreshHeat() }
    var here: Pt? = null
    var facing: Pt? = null
    var picked: Sample? = null
    var showExtremes = false
    var onTap: ((Pt) -> Unit)? = null
    var onHold: ((Pt) -> Unit)? = null

    /** Rebuilds the heat map off the main thread; calls made meanwhile collapse into one more rebuild. */
    fun refreshHeat() {
        invalidate()
        if (building) { stale = true; return }
        building = true; stale = false
        val samples = survey.samples.toList(); val l = layer; val owner = survey
        worker.execute {
            val m = HeatMapper.build(samples, l)?.let { it to MapPainter.bitmap(it) }
            Handler(Looper.getMainLooper()).post {
                building = false
                if (l == layer && owner === survey) heat = m
                invalidate()
                if (stale) refreshHeat()
            }
        }
    }

    private fun current(): MapPainter.View {
        val v = view
        if (v != null && userMoved) return v
        val pad = 12 * dp
        val pts = survey.allPoints() + listOfNotNull(here)
        return painter.fit(pts, RectF(pad, pad, max(width - pad, pad + 1), max(height - pad, pad + 1))).also { view = it }
    }

    override fun onDraw(c: Canvas) =
        painter.draw(c, width.toFloat(), height.toFloat(), current(), survey, heat, layer, here, facing, picked, showExtremes)

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val v = current(); val s = (v.scale * d.scaleFactor).coerceIn(4 * dp, 400 * dp); val k = s / v.scale
            userMoved = true
            view = MapPainter.View(s, d.focusX - (d.focusX - v.ox) * k, d.focusY - (d.focusY - v.oy) * k)
            invalidate(); return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            val v = current(); userMoved = true
            view = MapPainter.View(v.scale, v.ox - dx, v.oy - dy); invalidate(); return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { performClick(); onTap?.invoke(current().world(e.x, e.y)); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { userMoved = false; invalidate(); return true }
        override fun onLongPress(e: MotionEvent) { if (!scaler.isInProgress) onHold?.invoke(current().world(e.x, e.y)) }
    })
    @Suppress("ClickableViewAccessibility") // performClick is called from onSingleTapConfirmed
    override fun onTouchEvent(e: MotionEvent): Boolean { scaler.onTouchEvent(e); gestures.onTouchEvent(e); return true }

    companion object { private val worker = Executors.newSingleThreadExecutor() }
}

class LegendView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val painter = MapPainter(dp)
    var layer = Layer.WIFI
        set(v) { field = v; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (32 * dp).toInt())
    override fun onDraw(c: Canvas) = painter.legend(c, RectF(16 * dp, 4 * dp, width - 16 * dp, height.toFloat()), layer)
}
