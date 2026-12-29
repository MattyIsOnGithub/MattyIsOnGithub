package com.matty.signalmapper

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

fun sample(x: Float, y: Float, wifi: Int? = -50, mhz: Int? = 5180, cell: Int? = -90, type: String? = "4G", walked: Float = 0f) =
    Sample(Pt(x, y), walked, 1L, wifi, if (wifi == null) null else "Home", null, mhz, 400, cell, type, "Net")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreTest {
    private val square = listOf(Pt(0f, 0f), Pt(4f, 0f), Pt(4f, 3f), Pt(0f, 3f))

    @Test fun roomAreaAndCentre() {
        assertEquals(12f, Geometry.area(square), 1e-4f)
        assertEquals(12f, Geometry.area(square.reversed()), 1e-4f)
        assertEquals(Pt(2f, 1.5f), Geometry.centroid(square))
    }

    @Test fun aimingAtFloor() {
        assertEquals(Pt(1f, -1.4f), Geometry.rayToFloor(1f, 0f, 0f, 0f, -.7071f, -.7071f, -1.4f))
        assertNull(Geometry.rayToFloor(0f, 0f, 0f, 0f, 0.5f, -.8f, -1.4f))
        assertNull(Geometry.rayToFloor(0f, 0f, 0f, 0f, -.11f, -.99f, -1.4f))
    }

    @Test fun squaresUpTiltedHouse() {
        val tilted = square.map { it.rotated(0.3) }
        val walls = tilted.indices.map { Seg(tilted[it], tilted[(it + 1) % 4]) }
        assertEquals(-0.3, Geometry.squareUpAngle(walls), 1e-4)
    }

    @Test fun wallFootprint() {
        val wall = listOf(floatArrayOf(0f, 0f, 2f), floatArrayOf(3f, 0f, 2f), floatArrayOf(3f, 2f, 2f), floatArrayOf(0f, 2f, 2f))
        assertEquals(3f, Geometry.wallFrom(wall, 0f, 1f)!!.length, 1e-4f)
        assertNull(Geometry.wallFrom(wall.map { floatArrayOf(it[0], it[1] * .1f, it[2]) }, 0f, 1f))
    }

    @Test fun countsStepsAndIgnoresStandingStill() {
        val d = StepDetector(); var steps = 0; var t = 1L
        repeat(500) { if (d.onAcceleration(0f, 0f, 9.81f + 0.2f * sin(it * .9f), t)) steps++; t += 20_000_000 }
        assertEquals(0, steps)
        // 20 s of walking at 1.8 steps/s
        repeat(1000) { val a = 2.5f * sin(2 * PI * 1.8 * it * .02).toFloat(); if (d.onAcceleration(0f, 0f, 9.81f + a, t)) steps++; t += 20_000_000 }
        assertTrue("steps=$steps", abs(steps - 36) <= 1)
    }

    @Test fun headingFlatAndUpright() {
        // Flat on its back, top of phone facing north, then the same facing east.
        assertEquals(Pt(0f, -1f), Heading.fromRotationMatrix(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)))
        assertEquals(1f, Heading.fromRotationMatrix(floatArrayOf(0f, 1f, 0f, -1f, 0f, 0f, 0f, 0f, 1f)).x, 1e-4f)
        // Upright, camera facing north: device y = up, device z = south.
        assertEquals(-1f, Heading.fromRotationMatrix(floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)).y, 1e-4f)
    }

    @Test fun driftIsSpreadAlongTheWalk() {
        val s = Survey("a", "a", 0, false)
        listOf(0f, 5f, 10f).forEach { s.samples += sample(it, 0f, walked = it) }
        s.correctDrift(0f, 10f, 0f, 2f)
        assertEquals(listOf(Pt(0f, 0f), Pt(5f, 1f), Pt(10f, 2f)), s.samples.map { it.at })
        s.correctDrift(10f, 10f, 1f, 0f) // correcting again without moving only shifts "here"
        assertEquals(listOf(0f, 5f, 11f), s.samples.map { it.at.x })
    }

    @Test fun saveAndLoad() {
        val dir = File.createTempFile("survey", "").let { it.delete(); it }
        val s = Survey("abc", "Home \"1\"", 5, true)
        s.samples += sample(1.5f, -2f); s.samples += sample(2f, 2f, null, null, null, null)
        s.path += Corner(Pt(1f, 1f), 1f); s.openCorners += Corner(Pt(3f, 1f), 2f)
        s.rooms += Room("Kitchen", square.map { Corner(it, 1f) })
        s.walls = listOf(Seg(Pt(0f, 0f), Pt(1f, 0f))); s.solids = listOf(Pt(.5f, .5f))
        val store = SurveyStore(dir); store.save(s); store.save(s)
        val r = store.list().single()
        assertEquals(s.name, r.name); assertEquals(s.samples, r.samples); assertEquals(s.path, r.path)
        assertEquals(s.rooms, r.rooms); assertEquals(s.openCorners, r.openCorners)
        assertEquals(s.walls, r.walls); assertEquals(s.solids, r.solids)
        store.delete("abc"); assertTrue(store.list().isEmpty())
    }

    @Test fun solidGridHandlesNegativeCoordinates() {
        val g = SolidGrid(); repeat(5) { g.addFrame(listOf(Pt(-1.01f, -2.01f), Pt(-1.01f, -2.01f))) }
        g.addFrame(listOf(Pt(3f, 3f)))
        val p = g.solids().single()
        assertTrue(p.dist(Pt(-1.025f, -2.025f)) < 1e-3)
    }

    @Test fun heatMapFollowsReadings() {
        val m = HeatMapper.build(listOf(sample(0f, 0f, -30), sample(5f, 0f, -90)), Layer.WIFI)!!
        fun at(x: Float, y: Float) = m.pixels[((y - m.top) / m.cell).toInt() * m.width + ((x - m.left) / m.cell).toInt()]
        assertEquals(Palette.ramp(1f) and 0xFFFFFF, at(0f, 0f) and 0xFFFFFF)
        assertEquals(Palette.ramp(0f) and 0xFFFFFF, at(5f, 0f) and 0xFFFFFF)
        assertEquals("nothing invented between far readings", 0, at(2.5f, 0f) ushr 24)
    }

    @Test fun lostSignalIsWorstNotMissing() {
        assertEquals(-90f, Layer.WIFI.value(sample(0f, 0f, null, null)))
        assertEquals(-125f, Layer.MOBILE.value(sample(0f, 0f, cell = null, type = "No service")))
        assertNull(Layer.MOBILE.value(sample(0f, 0f, cell = null, type = null)))
        assertNull(HeatMapper.build(listOf(sample(0f, 0f, cell = null, type = null)), Layer.MOBILE))
    }

    @Test fun categoriesPickTheMajority() {
        val m = HeatMapper.build(listOf(sample(0f, 0f, type = "5G"), sample(.1f, 0f, type = "5G"), sample(0f, .1f)), Layer.MOBILE_TYPE)!!
        val i = ((0f - m.top) / m.cell).toInt() * m.width + ((0f - m.left) / m.cell).toInt()
        assertEquals(Palette.BLUE and 0xFFFFFF, m.pixels[i] and 0xFFFFFF)
    }
}
