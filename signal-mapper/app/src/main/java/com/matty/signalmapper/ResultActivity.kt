package com.matty.signalmapper

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Bundle
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlin.concurrent.thread

/** Finished map: switch heat maps, tap for a reading, share a picture. */
class ResultActivity : Activity() {
    private lateinit var original: Survey
    private lateinit var shown: Survey
    private lateinit var map: MapView
    private lateinit var title: TextView
    private lateinit var detail: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val s = intent.getStringExtra("id")?.let { store().load(it) }
        if (s == null) { Toast.makeText(this, "Couldn't open that map", Toast.LENGTH_LONG).show(); finish(); return }
        original = s; shown = s.squaredUp()
        title = label(s.name, 22f); detail = label("", 14f, Palette.INK2)
        val legend = LegendView(this)
        map = MapView(this).apply {
            survey = shown; showExtremes = true
            onTap = { p ->
                picked = shown.samples.minByOrNull { it.at.dist(p) }?.takeIf { it.at.dist(p) < 1.5f }
                describe(); invalidate()
            }
        }
        val root = column(title, detail)
        root.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(legend)
        root.addView(layerPicker(Layer.WIFI) { map.layer = it; legend.layer = it; describe() })
        root.addView(row(button("Share picture", true) { share() }, button("Rename") { rename() }, button("Delete") { delete() }))
        setContentView(root)
        describe()
    }

    private fun describe() { detail.text = map.picked?.let(::reading) ?: summary(shown, map.layer) }

    private fun reading(s: Sample) = listOf(
        listOfNotNull("WiFi", s.ssid, Layer.bandOf(s.wifiMhz), Layer.WIFI.describe(s), s.wifiMbps?.let { "$it Mbps link" }),
        listOfNotNull("Mobile", s.operator, s.cellType.takeIf { s.cellDbm != null }, Layer.MOBILE.describe(s)),
    ).joinToString("\n") { it.joinToString(" · ") }

    private fun share() {
        val picture = export(shown, map.layer)
        thread {
            val uri = try { save(picture) } catch (e: Exception) { null }
            runOnUiThread {
                if (uri == null) Toast.makeText(this, "Couldn't save the picture", Toast.LENGTH_LONG).show()
                else startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Saved to Pictures. Share it?"))
            }
        }
    }

    private fun save(b: Bitmap): android.net.Uri {
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "signal-map-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Signal Mapper")
        }) ?: throw IOException("no gallery")
        contentResolver.openOutputStream(uri)!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return uri
    }

    private fun rename() = askText("Rename map", original.name) {
        if (it.isNotEmpty()) { original.name = it; shown.name = it; title.text = it; store().save(original) }
    }

    private fun delete() {
        AlertDialog.Builder(this).setTitle("Delete this map?").setMessage("This can't be undone.")
            .setPositiveButton("Delete") { _, _ -> store().delete(original.id); finish() }
            .setNegativeButton("Cancel", null).show()
    }

    companion object {
        fun summary(s: Survey, layer: Layer): String {
            val v = s.samples.mapNotNull(layer::value)
            if (v.isEmpty()) return "No readings for this one"
            if (layer.isStrength) return "Average ${v.average().toInt()} dBm (${layer.quality(v.average().toInt())}), " +
                "from ${v.min().toInt()} to ${v.max().toInt()} · ${v.size} readings"
            return v.groupingBy { it.toInt() }.eachCount().entries.sortedByDescending { it.value }
                .joinToString(" · ") { "${layer.categories[it.key].label} ${Math.round(it.value * 100f / v.size)}%" }
        }

        fun export(s: Survey, layer: Layer): Bitmap {
            val dp = 3f; val w = 1200; val h = 1500
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out); val p = MapPainter(dp)
            c.drawColor(Palette.PLANE)
            p.text(c, "${s.name}: ${layer.title}", 48f, 80f, 20f, Palette.INK, bold = true)
            p.text(c, summary(s, layer), 48f, 130f, 12f, Palette.INK2)
            val heat = HeatMapper.build(s.samples, layer)?.let { it to MapPainter.bitmap(it) }
            c.save(); c.translate(0f, 165f); c.clipRect(0f, 0f, w.toFloat(), 1220f)
            p.draw(c, w.toFloat(), 1220f, p.fit(s.allPoints(), RectF(36f, 36f, w - 36f, 1184f)), s, heat, layer, extremes = true)
            c.restore()
            p.legend(c, RectF(48f, 1410f, w - 48f, h.toFloat()), layer)
            return out
        }
    }
}
