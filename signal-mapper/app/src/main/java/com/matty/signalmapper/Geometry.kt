package com.matty.signalmapper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A point on the floor plan, in metres. x is right, y is down the page. */
data class Pt(val x: Float, val y: Float) {
    fun dist(o: Pt) = hypot(x - o.x, y - o.y)
    fun rotated(a: Double): Pt {
        val c = cos(a); val s = sin(a)
        return Pt((x * c - y * s).toFloat(), (x * s + y * c).toFloat())
    }
}

data class Seg(val a: Pt, val b: Pt) {
    val length get() = a.dist(b)
}

object Geometry {
    fun area(poly: List<Pt>): Float {
        var sum = 0f
        for (i in poly.indices) {
            val p = poly[i]; val q = poly[(i + 1) % poly.size]
            sum += p.x * q.y - q.x * p.y
        }
        return abs(sum) / 2f
    }

    fun centroid(poly: List<Pt>): Pt {
        var a = 0f; var cx = 0f; var cy = 0f
        val o = poly[0] // work relative to a corner to keep float precision
        for (i in poly.indices) {
            val p = poly[i]; val q = poly[(i + 1) % poly.size]
            val px = p.x - o.x; val py = p.y - o.y; val qx = q.x - o.x; val qy = q.y - o.y
            val k = px * qy - qx * py
            a += k; cx += (px + qx) * k; cy += (py + qy) * k
        }
        if (abs(a) < 1e-4f) {
            return Pt(poly.map { it.x }.average().toFloat(), poly.map { it.y }.average().toFloat())
        }
        return Pt(o.x + cx / (3 * a), o.y + cy / (3 * a))
    }

    /** Where a camera ray meets the floor, or null if it isn't aimed at nearby floor. */
    fun rayToFloor(
        px: Float, py: Float, pz: Float, dx: Float, dy: Float, dz: Float, floorY: Float, maxDist: Float = 8f,
    ): Pt? {
        if (dy > -0.1f) return null
        val t = (floorY - py) / dy
        if (t <= 0f || hypot(dx * t, dz * t) > maxDist) return null
        return Pt(px + dx * t, pz + dz * t)
    }

    /**
     * Rotation that makes most walls horizontal or vertical on the page.
     * Averages directions modulo 90 degrees, weighted by wall length.
     */
    fun squareUpAngle(walls: List<Seg>): Double {
        var s = 0.0; var c = 0.0
        for (w in walls) {
            val a = atan2((w.b.y - w.a.y).toDouble(), (w.b.x - w.a.x).toDouble()) * 4
            s += sin(a) * w.length; c += cos(a) * w.length
        }
        if (hypot(s, c) < 1e-6) return 0.0
        return -atan2(s, c) / 4
    }

    /** Horizontal footprint of a detected vertical surface; null if too small to be a wall. */
    fun wallFrom(world: List<FloatArray>, nx: Float, nz: Float): Seg? {
        val n = hypot(nx, nz)
        if (world.size < 3 || n < 0.5f) return null
        val tx = -nz / n; val tz = nx / n
        val height = world.maxOf { it[1] } - world.minOf { it[1] }
        val lo = world.minByOrNull { it[0] * tx + it[2] * tz }!!
        val hi = world.maxByOrNull { it[0] * tx + it[2] * tz }!!
        val seg = Seg(Pt(lo[0], lo[2]), Pt(hi[0], hi[2]))
        return if (height >= 0.5f && seg.length >= 0.4f) seg else null
    }

    fun degrees(rad: Double) = rad * 180 / PI
}
