package com.matty.signalmapper

import android.app.Activity
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.Surface
import com.google.ar.core.*
import com.google.ar.core.exceptions.CameraNotAvailableException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot

/** Follows the phone through the house with ARCore and picks out walls as it goes. */
class CameraTracker(private val activity: Activity, private val view: GLSurfaceView, private val out: TrackerListener) : GLSurfaceView.Renderer {
    private val session = Session(activity).apply {
        configure(Config(this).apply {
            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            focusMode = Config.FocusMode.AUTO
            lightEstimationMode = Config.LightEstimationMode.DISABLED
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        })
    }
    private val solids = SolidGrid()
    private var width = 1; private var height = 1
    private var texture = 0; private var program = 0
    private var lastScan = 0L; private var lastPose = 0L; private var lastCloud = 0L
    @Volatile private var failed = false

    /** Floor spot under the crosshair, or null if it isn't pointing at the floor. */
    @Volatile var aim: Pt? = null
        private set

    init {
        view.preserveEGLContextOnPause = true
        view.setEGLContextClientVersion(2)
        view.setRenderer(this)
        view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }

    fun resume() {
        try { session.resume(); failed = false } catch (_: CameraNotAvailableException) {
            failed = true
            out.onProblem("Camera is in use by another app. Close it, then come back here")
        }
        view.onResume()
    }

    // GL thread first, so it can't touch a paused session.
    fun pause() { view.onPause(); session.pause(); aim = null }
    fun close() = session.close()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0); texture = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for ((k, v) in listOf(
            GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
            GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
        )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, v)
        program = GLES20.glCreateProgram()
        for ((type, src) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
            val sh = GLES20.glCreateShader(type)
            GLES20.glShaderSource(sh, src); GLES20.glCompileShader(sh); GLES20.glAttachShader(program, sh)
        }
        GLES20.glLinkProgram(program)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h
        GLES20.glViewport(0, 0, w, h)
        @Suppress("DEPRECATION")
        session.setDisplayGeometry(activity.windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_0, w, h)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (failed) return
        val frame = try {
            session.setCameraTextureName(texture)
            session.update()
        } catch (_: Exception) { return } // camera went away mid-frame; pause/resume deals with it
        drawCamera(frame)
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) {
            aim = null
            val msg = when (camera.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark to track. Turn a light on"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast. Slow down"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Too plain to track. Point at furniture or an edge"
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Camera is in use by another app"
                else -> "Finding your position. Move the phone gently side to side"
            }
            report { out.onProblem(msg) }
            return
        }
        track(frame, camera)
    }

    private fun track(frame: Frame, camera: Camera) {
        val pose = camera.displayOrientedPose
        val back = pose.zAxis; val up = pose.yAxis
        val now = System.currentTimeMillis()
        val planes = session.getAllTrackables(Plane::class.java)
            .filter { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
        // Floor is the lowest decent-sized flat surface at a believable depth; otherwise assume chest height.
        val floor = planes.filter { it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.extentX * it.extentZ > 0.25f }
            .map { it.centerPose.ty() }.filter { pose.ty() - it in 0.8f..2.1f }.minOrNull() ?: (pose.ty() - 1.35f)
        aim = Geometry.rayToFloor(pose.tx(), pose.ty(), pose.tz(), -back[0], -back[1], -back[2], floor)

        if (now - lastPose > 100) {
            lastPose = now
            val fx = up[0] - back[0]; val fz = up[2] - back[2]; val l = hypot(fx, fz).coerceAtLeast(1e-3f)
            val at = Pt(pose.tx(), pose.tz())
            view.post { out.onProblem(null); out.onMoved(at, Pt(fx / l, fz / l)) }
        }
        if (now - lastCloud > 200) {
            lastCloud = now
            frame.acquirePointCloud().use { cloud ->
                val b = cloud.points; val pts = ArrayList<Pt>()
                while (b.remaining() >= 4) {
                    val x = b.get(); val y = b.get(); val z = b.get(); val confidence = b.get()
                    if (confidence > 0.3f && y - floor in 0.5f..2.0f && hypot(x - pose.tx(), z - pose.tz()) < 4f) pts += Pt(x, z)
                }
                solids.addFrame(pts)
            }
        }
        if (now - lastScan > 1000) {
            lastScan = now
            val walls = planes.filter { it.type == Plane.Type.VERTICAL }.mapNotNull { p ->
                val poly = p.polygon; val c = p.centerPose; val pts = ArrayList<FloatArray>()
                while (poly.remaining() >= 2) pts += c.transformPoint(floatArrayOf(poly.get(), 0f, poly.get()))
                Geometry.wallFrom(pts, c.yAxis[0], c.yAxis[2])
            }
            val seen = solids.solids()
            view.post { out.onScan(walls, seen) }
        }
    }

    private fun report(block: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - lastPose > 100) { lastPose = now; view.post(block) }
    }

    private val quad = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv = floats(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)

    private fun drawCamera(frame: Frame) {
        if (frame.timestamp == 0L) return
        quad.rewind(); uv.rewind()
        frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv)
        quad.rewind(); uv.rewind()
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        for ((name, buf) in listOf("pos" to quad, "uv" to uv)) {
            val a = GLES20.glGetAttribLocation(program, name)
            GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, buf)
            GLES20.glEnableVertexAttribArray(a)
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private companion object {
        fun floats(vararg v: Float): FloatBuffer =
            ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(v).also { it.rewind() }
        const val VERTEX = "attribute vec4 pos; attribute vec2 uv; varying vec2 v; void main() { gl_Position = pos; v = uv; }"
        const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES tex; void main() { gl_FragColor = texture2D(tex, v); }"
    }
}
