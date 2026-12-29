package com.matty.signalmapper

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.UUID
import java.util.concurrent.Executors

/** Recording screen. */
class WalkActivity : Activity(), TrackerListener {
    private lateinit var survey: Survey
    private lateinit var signals: SignalReader
    private lateinit var map: MapView
    private lateinit var status: TextView
    private lateinit var wifiText: TextView
    private lateinit var mobileText: TextView
    private var camera: CameraTracker? = null
    private var steps: StepTracker? = null

    private val main = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private var here: Pt? = null
    private var tracking = false
    private var walked = 0f
    private var lastGood = 0f // metres walked at the last confirmed position
    private var lastSave = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        signals = SignalReader(this)
        val now = System.currentTimeMillis()
        // Android may rebuild this screen after a long spell in the background: carry on with the same file.
        val id = state?.getString("id")
        val wantCamera = intent.getBooleanExtra("camera", false)

        val glView = if (wantCamera) GLSurfaceView(this) else null
        if (glView != null) try { camera = CameraTracker(this, glView, this) } catch (e: Exception) {
            Toast.makeText(this, "Camera tracking wouldn't start, so using steps instead", Toast.LENGTH_LONG).show()
        }
        // Positions from an earlier tracking session don't line up with a new one, so start a fresh map.
        survey = Survey(UUID.randomUUID().toString(), "My home", now, camera != null)
        if (id != null) Toast.makeText(this, "Your earlier map was saved. This is a new one.", Toast.LENGTH_LONG).show()
        if (camera == null) steps = StepTracker(this, intent.getFloatExtra("step", 0.6f), this)

        map = MapView(this).apply { survey = this@WalkActivity.survey }
        steps?.let { map.onHold = ::imHere }
        status = label("", 14f)
        wifiText = label("", 14f); mobileText = label("", 14f)
        val legend = LegendView(this)
        val fill = LinearLayout.LayoutParams(-1, 0, 1f)
        val root = column()
        camera?.let {
            val cross = label("+", 40f).apply { gravity = Gravity.CENTER; setShadowLayer(6f, 0f, 0f, Palette.PLANE); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            root.addView(FrameLayout(this).apply {
                addView(glView); addView(cross, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }, LinearLayout.LayoutParams(fill))
        }
        root.addView(status)
        root.addView(map, fill)
        root.addView(legend)
        root.addView(layerPicker(Layer.WIFI) { map.layer = it; legend.layer = it })
        root.addView(row(wifiText, mobileText))
        root.addView(row(
            button(if (camera != null) "Mark corner" else "I'm in a corner") { markCorner() },
            button("Close room") { closeRoom() }, button("Undo") { undo() },
        ))
        root.addView(row(button("Finish", true) { finishWalk() }))
        setContentView(root)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("id", survey.id) }

    override fun onResume() {
        super.onResume()
        signals.start(); camera?.resume(); steps?.start()
        main.post(tick)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(tick)
        signals.stop(); camera?.pause(); steps?.stop()
        tracking = false
        save()
    }

    override fun onDestroy() { super.onDestroy(); camera?.close(); saver.shutdown() }

    // ---- tracking ----

    override fun onMoved(at: Pt, facing: Pt) {
        tracking = true
        val last = survey.path.lastOrNull()
        if (last == null || at.dist(last.at) > 0.1f) {
            if (last != null) walked += at.dist(last.at)
            survey.path += Corner(at, walked)
        }
        here = at; map.here = at; map.facing = facing
        map.invalidate()
    }

    override fun onProblem(message: String?) {
        if (message != null) tracking = false
        status.text = message ?: when {
            survey.openCorners.isNotEmpty() -> "${survey.openCorners.size} corners marked. Close the room when you've done them all"
            camera != null -> "Aim the + where a wall corner meets the floor, then tap Mark corner"
            else -> "Point the phone the way you walk. Hold your spot on the map to correct drift"
        }
    }

    override fun onScan(walls: List<Seg>, solids: List<Pt>) { survey.walls = walls; survey.solids = solids }

    // ---- readings ----

    private val tick = object : Runnable {
        override fun run() {
            val p = here
            val s = signals.read(p ?: Pt(0f, 0f), walked)
            wifiText.text = listOfNotNull("WiFi", s.ssid, Layer.bandOf(s.wifiMhz)).joinToString(" · ") + "\n" + Layer.WIFI.describe(s)
            mobileText.text = listOfNotNull("Mobile", s.operator, s.cellType).joinToString(" · ") + "\n" + Layer.MOBILE.describe(s)
            val last = survey.samples.lastOrNull()
            if (tracking && p != null && (last == null || p.dist(last.at) > 0.3f || s.time - last.time > 3000)) {
                survey.samples += s
                map.refreshHeat()
            }
            if (s.time - lastSave > 10_000) save()
            main.postDelayed(this, 400)
        }
    }

    private fun save() {
        if (survey.samples.isEmpty() || saver.isShutdown) return
        lastSave = System.currentTimeMillis()
        val copy = survey.copy(); val store = store()
        saver.execute {
            try { store.save(copy) } catch (e: Exception) {
                main.post { Toast.makeText(this, "Couldn't save. Is the phone's storage full?", Toast.LENGTH_LONG).show() }
            }
        }
    }

    // ---- buttons ----

    private fun markCorner() {
        val c = camera
        val p = if (!tracking) null else if (c != null) c.aim else here
        if (p == null) {
            Toast.makeText(this, if (tracking) "Aim the + at the floor, a bit closer" else "Wait until tracking is ready", Toast.LENGTH_SHORT).show()
            return
        }
        survey.openCorners += Corner(p, walked)
        map.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        onProblem(null); map.invalidate()
    }

    private fun closeRoom() {
        if (survey.openCorners.size < 3) {
            Toast.makeText(this, "Mark at least 3 corners of the room first", Toast.LENGTH_SHORT).show(); return
        }
        askText("Name this room", "Room ${survey.rooms.size + 1}") {
            survey.rooms += Room(it.ifEmpty { "Room ${survey.rooms.size + 1}" }, survey.openCorners.toList())
            survey.openCorners.clear(); map.invalidate()
        }
    }

    /** Removes the last corner; with none left, reopens the last room. */
    private fun undo() {
        if (survey.openCorners.isNotEmpty()) survey.openCorners.removeAt(survey.openCorners.lastIndex)
        else if (survey.rooms.isNotEmpty()) survey.openCorners += survey.rooms.removeAt(survey.rooms.lastIndex).corners
        map.invalidate()
    }

    private fun imHere(p: Pt) {
        val h = here ?: return
        AlertDialog.Builder(this).setTitle("Are you standing here?")
            .setMessage("This moves you to that spot and straightens the walk since your last correction.")
            .setPositiveButton("Yes") { _, _ ->
                survey.correctDrift(lastGood, walked, p.x - h.x, p.y - h.y)
                lastGood = walked
                steps?.moveTo(p)
                map.refreshHeat()
            }.setNegativeButton("No", null).show()
    }

    private fun finishWalk() {
        if (survey.samples.isEmpty()) { finish(); return }
        askText("Name this map", survey.name) {
            if (it.isNotEmpty()) survey.name = it
            save()
            // Same queue as the save, so the results screen always finds the finished file.
            saver.execute { main.post {
                startActivity(Intent(this, ResultActivity::class.java).putExtra("id", survey.id)); finish()
            } }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        AlertDialog.Builder(this).setTitle("Stop mapping?").setMessage("What you've recorded so far is kept.")
            .setPositiveButton("Stop") { _, _ -> finish() }.setNegativeButton("Keep going", null).show()
    }
}
