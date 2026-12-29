package com.matty.signalmapper

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableException
import java.text.DateFormat
import java.util.Date

class HomeActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var mode: TextView
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private var startWhenReady = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        list = column()
        mode = label("", 13f, Palette.INK2)
        val body = column(
            label("Signal Mapper", 28f),
            label("Walk around at an easy pace. The app draws your floor plan and records WiFi and mobile signal as you go.", 15f, Palette.INK2),
            row(button("Start a new map", true) { begin(true) }),
            row(button("Start without the camera") { begin(false) }),
            mode,
            row(button("Set step length") { stepLength() }),
            label("Your maps", 18f), list,
        )
        body.setPadding(0, px(20), 0, px(20))
        setContentView(ScrollView(this).apply { addView(body) })
    }

    override fun onResume() {
        super.onResume()
        showMode()
        list.removeAllViews()
        val all = store().list()
        if (all.isEmpty()) list.addView(label("None yet.", 14f, Palette.INK2))
        for (s in all) {
            val rooms = if (s.rooms.size == 1) "1 room" else "${s.rooms.size} rooms"
            list.addView(row(button("${s.name}\n${DateFormat.getDateInstance().format(Date(s.created))} · $rooms · ${s.samples.size} readings") {
                startActivity(Intent(this, ResultActivity::class.java).putExtra("id", s.id))
            }))
        }
        if (startWhenReady) { startWhenReady = false; begin(true) } // back from installing Google's AR service
    }

    private fun showMode() {
        val a = ArCoreApk.getInstance().checkAvailability(this)
        if (a.isTransient) Handler(Looper.getMainLooper()).postDelayed({ if (!isDestroyed) showMode() }, 300)
        mode.text = when {
            a.isTransient -> "Checking whether this phone supports camera tracking…"
            a.isSupported -> "This phone supports camera tracking."
            a != ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE ->
                "Couldn't check for camera tracking. Go online and reopen the app to try again. For now, maps use steps and the gyroscope."
            else -> "No camera tracking on this phone, so maps use steps and the gyroscope. They will be rougher."
        }
    }

    private fun begin(wantCamera: Boolean) {
        val ar = ArCoreApk.getInstance()
        if (wantCamera && ar.checkAvailability(this).isTransient) {
            Toast.makeText(this, "Still checking for camera tracking. Try again in a moment", Toast.LENGTH_SHORT).show()
            return
        }
        var camera = wantCamera && ar.checkAvailability(this).isSupported
        val needed = listOfNotNull(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CAMERA.takeIf { camera },
        ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) {
            // Android 12+ requires coarse to be requested alongside fine.
            requestPermissions((needed + Manifest.permission.ACCESS_COARSE_LOCATION).toTypedArray(), if (wantCamera) 1 else 2)
            return
        }
        if (!getSystemService(LocationManager::class.java).isLocationEnabled) {
            AlertDialog.Builder(this).setTitle("Turn on Location")
                .setMessage("Android hides WiFi names and mobile cell readings while Location is off. This app doesn't record where you are.")
                .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                .setNegativeButton("Cancel", null).show()
            return
        }
        if (camera) try {
            if (ar.requestInstall(this, true) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) { startWhenReady = true; return }
        } catch (e: UnavailableException) {
            camera = false
            Toast.makeText(this, "Google's AR service isn't available, so using steps instead", Toast.LENGTH_LONG).show()
        }
        startActivity(Intent(this, WalkActivity::class.java).putExtra("camera", camera)
            .putExtra("step", prefs.getFloat("step", 0.6f)))
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (names.isEmpty()) return // interrupted
        val missing = names.indices.filter { results[it] != PackageManager.PERMISSION_GRANTED }.map { names[it] }
        if (missing.isEmpty()) return begin(code == 1)
        AlertDialog.Builder(this).setTitle("Permission needed")
            .setMessage("Precise location and phone access let the app read signal strength. The camera tracks where you walk; you can start without it.")
            .setPositiveButton("Open settings") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }.setNegativeButton("Cancel", null).show()
    }

    private fun stepLength() = askText("Step length in metres (used without the camera)", prefs.getFloat("step", 0.6f).toString(), true) {
        val v = it.replace(',', '.').toFloatOrNull()
        if (v != null && v in 0.2f..1.2f) prefs.edit().putFloat("step", v).apply()
        else Toast.makeText(this, "Enter a length between 0.2 and 1.2", Toast.LENGTH_LONG).show()
    }
}
