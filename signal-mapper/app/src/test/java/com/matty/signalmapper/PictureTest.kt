package com.matty.signalmapper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.Intent
import android.os.Looper
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.log10
import kotlin.math.max

/** Draws a made-up flat with the real rendering code. Pictures land in app/build/pictures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h873dp-xxhdpi")
class PictureTest {
    private fun demo(): Survey {
        val s = Survey("demo", "Demo flat (simulated)", 1, true); val router = Pt(1f, 1f); var w = 0f
        fun room(n: String, l: Float, t: Float, r: Float, b: Float) {
            s.rooms += Room(n, listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b)).map { Corner(it, 0f) })
            var y = t + .6f; var flip = false
            while (y < b - .3f) {
                val xs = generateSequence(l + .6f) { it + .4f }.takeWhile { it < r - .4f }.toList().let { if (flip) it.reversed() else it }
                for (x in xs) {
                    val d = max(Pt(x, y).dist(router), .5f)
                    val wifi = (-38 - 25 * log10(d) - (if (l > 4) 8 else 0) - (if (t > 3) 9 else 0)).toInt()
                    val cell = (-112 + x * 3.2f + y).toInt()
                    s.path += Corner(Pt(x, y), w); w += .4f
                    s.samples += sample(x, y, wifi, if (wifi > -64) 5180 else 2437, cell, if (cell > -95) "5G" else if (cell > -109) "4G" else "3G", w)
                }
                y += .9f; flip = !flip
            }
        }
        room("Living room", 0f, 0f, 5f, 4f); room("Kitchen", 5f, 0f, 9f, 4f); room("Bedroom", 0f, 4f, 4.5f, 8f); room("Bathroom", 4.5f, 4f, 9f, 8f)
        return s.rotated(0.35) // as recorded: not lined up with the page
    }

    private fun write(b: Bitmap, name: String) {
        File("build/pictures").mkdirs()
        File("build/pictures/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun exportsEveryLayer() {
        val s = demo().squaredUp()
        assertEquals(0f, s.rooms[0].outline.let { it[1].y - it[0].y }, .01f)
        for (l in Layer.entries) write(ResultActivity.export(s, l), "export-$l")
    }

    @Test fun screensOpen() {
        val app = RuntimeEnvironment.getApplication()
        app.store().save(demo())
        shadowOf(app).declareActionUnbindable("com.google.android.play.core.install.BIND_INSTALL_SERVICE") // no Play Store here
        val tm = app.getSystemService(TelephonyManager::class.java)
        shadowOf(tm).setTelephonyManagerForSubscriptionId(SubscriptionManager.getDefaultDataSubscriptionId(), tm)
        val intents = mapOf(
            "result" to Robolectric.buildActivity(ResultActivity::class.java, Intent().putExtra("id", "demo")),
            "walk" to Robolectric.buildActivity(WalkActivity::class.java, Intent().putExtra("camera", false)),
            "home" to Robolectric.buildActivity(HomeActivity::class.java),
        )
        for ((name, c) in intents) {
            c.setup(); Thread.sleep(700); shadowOf(Looper.getMainLooper()).idle()
            val v: View = c.get().window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b)); write(b, "screen-$name")
        }
    }
}
