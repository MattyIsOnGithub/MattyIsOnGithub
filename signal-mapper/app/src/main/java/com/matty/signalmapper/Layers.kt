package com.matty.signalmapper

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

object Palette {
    const val PLANE = 0xFF0B0B0B.toInt()
    const val SURFACE = 0xFF191919.toInt()
    const val INK = 0xFFEFEFEF.toInt()
    const val INK2 = 0xFF9C9C9C.toInt()
    const val GRID = 0xFF303030.toInt()
    const val BLUE = 0xFF338CED.toInt()
    const val ORANGE = 0xFFE76624.toInt()
    const val AQUA = 0xFF00A888.toInt()
    const val NONE = 0xFF6B6B6B.toInt()

    /** One hue, dark (weak) to light (strong), so it reads the same with colour blindness. */
    private val RAMP = intArrayOf(0x0E3D7E, 0x1757AC, 0x2370CD, 0x338CED, 0x6AABF1, 0x9DC8F7, 0xCCE3FD)

    fun ramp(fraction: Float): Int {
        val p = fraction.coerceIn(0f, 1f) * (RAMP.size - 1)
        val i = p.toInt().coerceAtMost(RAMP.size - 2); val f = p - i
        fun ch(shift: Int): Int {
            val a = RAMP[i] shr shift and 255; val b = RAMP[i + 1] shr shift and 255
            return (a + (b - a) * f).roundToInt() shl shift
        }
        return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
    }
}

const val NO_SERVICE = "No service"

data class Category(val label: String, val color: Int)

/** What a heat map can show. Strength layers have a dBm range; the others have categories. */
enum class Layer(val title: String, val low: Int = 0, val high: Int = 0, val categories: List<Category> = emptyList()) {
    WIFI("WiFi strength", -90, -30),
    WIFI_BAND("WiFi band", categories = listOf(
        Category("5 GHz", Palette.BLUE), Category("2.4 GHz", Palette.ORANGE), Category("6 GHz", Palette.AQUA), Category("No WiFi", Palette.NONE))),
    MOBILE("Mobile strength", -125, -70),
    MOBILE_TYPE("Mobile type", categories = listOf(
        Category("5G", Palette.BLUE), Category("4G", Palette.ORANGE), Category("3G/2G", Palette.AQUA), Category(NO_SERVICE, Palette.NONE)));

    val isStrength get() = categories.isEmpty()

    /** dBm for strength layers, category index for the rest, null when nothing was measurable. */
    fun value(s: Sample): Float? = when (this) {
        // Dropping off entirely is the worst reading, not a missing one.
        WIFI -> (s.wifiDbm ?: low).toFloat()
        MOBILE -> s.cellDbm?.toFloat() ?: if (s.cellType == NO_SERVICE) low.toFloat() else null
        WIFI_BAND -> when (bandOf(s.wifiMhz)) { "5 GHz" -> 0f; "2.4 GHz" -> 1f; "6 GHz" -> 2f; else -> 3f }
        MOBILE_TYPE -> when (s.cellType) { "5G" -> 0f; "4G" -> 1f; "3G", "2G" -> 2f; NO_SERVICE -> 3f; else -> null }
    }

    fun color(v: Float): Int =
        if (isStrength) Palette.ramp((v - low) / (high - low)) else categories[v.toInt()].color

    fun describe(s: Sample): String = when (this) {
        WIFI -> s.wifiDbm?.let { "$it dBm · ${quality(it)}" } ?: "No WiFi"
        MOBILE -> s.cellDbm?.let { "$it dBm · ${quality(it)}" } ?: s.cellType ?: "No reading"
        WIFI_BAND -> bandOf(s.wifiMhz) ?: "No WiFi"
        MOBILE_TYPE -> s.cellType ?: "No reading"
    }

    fun quality(dbm: Int): String {
        val steps = if (this == WIFI) intArrayOf(-50, -60, -67, -75) else intArrayOf(-85, -95, -105, -115)
        val names = listOf("Excellent", "Good", "Fair", "Weak", "Very weak")
        return names[steps.indexOfFirst { dbm >= it }.let { if (it < 0) 4 else it }]
    }

    companion object {
        fun bandOf(mhz: Int?) = when (mhz) {
            null -> null
            in 2400..2500 -> "2.4 GHz"
            in 4900..5924 -> "5 GHz"
            in 5925..7125 -> "6 GHz"
            else -> null
        }
    }
}

/** ARGB image of a layer. Pixel (0,0) is at world [left],[top]; each pixel is [cell] metres. */
class HeatMap(val left: Float, val top: Float, val cell: Float, val width: Int, val height: Int, val pixels: IntArray)

object HeatMapper {
    private const val SIGMA = 0.6f
    private const val SOLID = 0.9f  // full colour this close to a reading
    private const val REACH = 1.8f  // fades out by here: don't invent data for unvisited rooms

    fun build(samples: List<Sample>, layer: Layer): HeatMap? {
        val pts = samples.mapNotNull { s -> layer.value(s)?.let { s.at to it } }
        if (pts.isEmpty()) return null
        val left = pts.minOf { it.first.x } - REACH; val top = pts.minOf { it.first.y } - REACH
        val w = pts.maxOf { it.first.x } + REACH - left; val h = pts.maxOf { it.first.y } + REACH - top
        val cell = max(0.1f, max(w, h) / 500f)
        val nx = ceil(w / cell).toInt(); val ny = ceil(h / cell).toInt()
        val channels = if (layer.isStrength) 1 else layer.categories.size
        val sum = FloatArray(nx * ny * channels); val weight = FloatArray(nx * ny)
        val nearest = FloatArray(nx * ny) { Float.MAX_VALUE }
        for ((p, v) in pts) {
            val x0 = ((p.x - REACH - left) / cell).toInt().coerceAtLeast(0); val x1 = ((p.x + REACH - left) / cell).toInt().coerceAtMost(nx - 1)
            val y0 = ((p.y - REACH - top) / cell).toInt().coerceAtLeast(0); val y1 = ((p.y + REACH - top) / cell).toInt().coerceAtMost(ny - 1)
            for (y in y0..y1) for (x in x0..x1) {
                val dx = left + (x + .5f) * cell - p.x; val dy = top + (y + .5f) * cell - p.y
                val d2 = dx * dx + dy * dy
                if (d2 > REACH * REACH) continue
                val i = y * nx + x; val g = exp(-d2 / (2 * SIGMA * SIGMA))
                weight[i] += g
                if (layer.isStrength) sum[i] += g * v else sum[i * channels + v.toInt()] += g
                if (d2 < nearest[i]) nearest[i] = d2
            }
        }
        val out = IntArray(nx * ny) { i ->
            if (weight[i] <= 0f) return@IntArray 0
            val v = if (layer.isStrength) sum[i] / weight[i]
            else (0 until channels).maxByOrNull { sum[i * channels + it] }!!.toFloat()
            val d = kotlin.math.sqrt(nearest[i])
            val alpha = ((REACH - d) / (REACH - SOLID)).coerceIn(0f, 1f)
            (layer.color(v) and 0xFFFFFF) or ((alpha * 235).toInt() shl 24)
        }
        return HeatMap(left, top, cell, nx, ny, out)
    }
}
