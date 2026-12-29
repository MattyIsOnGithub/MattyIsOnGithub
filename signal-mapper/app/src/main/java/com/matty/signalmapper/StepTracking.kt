package com.matty.signalmapper

import kotlin.math.hypot
import kotlin.math.sqrt

/** Spots footsteps as peaks in total acceleration. */
class StepDetector {
    private var gravity = 9.81f
    private var smooth = 0f
    private var armed = true
    private var lastStep = Long.MIN_VALUE / 2
    private var lastTime = 0L

    fun onAcceleration(x: Float, y: Float, z: Float, nanos: Long): Boolean {
        val dt = if (lastTime == 0L) 0.02f else ((nanos - lastTime) / 1e9f).coerceIn(0.001f, 0.1f)
        lastTime = nanos
        val mag = sqrt(x * x + y * y + z * z)
        gravity += (mag - gravity) * (dt / (1f + dt))
        smooth += (mag - gravity - smooth) * (dt / (0.05f + dt))
        if (smooth < 0f) armed = true
        if (armed && smooth > 0.9f && nanos - lastStep > 300_000_000L) {
            armed = false; lastStep = nanos
            return true
        }
        return false
    }
}

object Heading {
    /**
     * Direction the user faces, as a unit vector on the plan, from Android's row-major
     * device-to-world matrix (x east, y north, z up). Blending "top of phone" and "back of phone"
     * works whether it's held flat or upright.
     */
    fun fromRotationMatrix(r: FloatArray): Pt {
        val e = r[1] - r[2]; val n = r[4] - r[5]
        val l = hypot(e, n)
        return if (l < 1e-3f) Pt(0f, -1f) else Pt(e / l, -n / l)
    }
}
