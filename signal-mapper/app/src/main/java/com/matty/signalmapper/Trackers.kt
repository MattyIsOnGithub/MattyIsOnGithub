package com.matty.signalmapper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Where the phone is. Everything is delivered on the main thread. */
interface TrackerListener {
    fun onMoved(at: Pt, facing: Pt)
    /** Null when tracking is healthy, otherwise what the user should do about it. */
    fun onProblem(message: String?)
    fun onScan(walls: List<Seg>, solids: List<Pt>) {}
}

/** Step counter plus gyroscope, for phones without camera tracking. */
class StepTracker(context: Context, private val stepLength: Float, private val out: TrackerListener) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accel = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    // The game vector ignores the compass, which steel and wiring in a house throw off.
    private val rotation = sensors.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val detector = StepDetector()
    private val matrix = FloatArray(9)
    private var facing = Pt(0f, -1f)
    private var at = Pt(0f, 0f)

    fun start() {
        if (accel == null || rotation == null) { out.onProblem("This phone has no motion sensors to track with"); return }
        sensors.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
        sensors.registerListener(this, rotation, SensorManager.SENSOR_DELAY_GAME)
        out.onProblem(null); out.onMoved(at, facing)
    }
    fun stop() = sensors.unregisterListener(this)
    fun moveTo(p: Pt) { at = p; out.onMoved(at, facing) }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor == accel) {
            if (detector.onAcceleration(e.values[0], e.values[1], e.values[2], e.timestamp)) {
                at = Pt(at.x + facing.x * stepLength, at.y + facing.y * stepLength)
                out.onMoved(at, facing)
            }
        } else {
            SensorManager.getRotationMatrixFromVector(matrix, e.values)
            val f = Heading.fromRotationMatrix(matrix)
            if (f.dist(facing) > 0.05f) { facing = f; out.onMoved(at, facing) }
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
