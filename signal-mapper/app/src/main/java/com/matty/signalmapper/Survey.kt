package com.matty.signalmapper

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.floor

/** One reading. [walked] is metres walked so far, used to spread out drift corrections. */
data class Sample(
    val at: Pt, val walked: Float, val time: Long,
    val wifiDbm: Int?, val ssid: String?, val bssid: String?, val wifiMhz: Int?, val wifiMbps: Int?,
    val cellDbm: Int?, val cellType: String?, val operator: String?,
)

data class Corner(val at: Pt, val walked: Float)
data class Room(val name: String, val corners: List<Corner>) {
    val outline get() = corners.map { it.at }
    val area get() = Geometry.area(outline)
}

/** Everything recorded on one walk. Only touched from the main thread, or via [copy]. */
class Survey(val id: String, var name: String, val created: Long, val camera: Boolean) {
    val samples = ArrayList<Sample>()
    val path = ArrayList<Corner>()
    val rooms = ArrayList<Room>()
    val openCorners = ArrayList<Corner>()
    /** Surfaces the camera recognised as walls. */
    var walls: List<Seg> = emptyList()
    /** Solid things the camera saw between knee and head height, on a 5 cm grid. */
    var solids: List<Pt> = emptyList()

    fun copy() = transformed { it }
    fun rotated(a: Double) = transformed { it.rotated(a) }

    /** Turned so the house sits square on the page. */
    fun squaredUp(): Survey {
        val edges = rooms.flatMap { r -> r.outline.indices.map { Seg(r.outline[it], r.outline[(it + 1) % r.outline.size]) } }
        return rotated(Geometry.squareUpAngle(edges.ifEmpty { walls }))
    }

    private fun transformed(f: (Pt) -> Pt) = Survey(id, name, created, camera).also { s ->
        samples.mapTo(s.samples) { it.copy(at = f(it.at)) }
        path.mapTo(s.path) { it.copy(at = f(it.at)) }
        rooms.mapTo(s.rooms) { r -> r.copy(corners = r.corners.map { it.copy(at = f(it.at)) }) }
        openCorners.mapTo(s.openCorners) { it.copy(at = f(it.at)) }
        s.walls = walls.map { Seg(f(it.a), f(it.b)) }
        s.solids = solids.map(f)
    }

    /**
     * Step tracking drifts. When the user says "I'm actually here", spread the error over
     * everything recorded since the last known-good position, in proportion to distance walked.
     */
    fun correctDrift(from: Float, to: Float, dx: Float, dy: Float) {
        fun fix(p: Pt, w: Float): Pt {
            val f = if (to - from < 0.01f) (if (w >= to) 1f else 0f) else ((w - from) / (to - from)).coerceIn(0f, 1f)
            return Pt(p.x + dx * f, p.y + dy * f)
        }
        samples.replaceAll { it.copy(at = fix(it.at, it.walked)) }
        path.replaceAll { it.copy(at = fix(it.at, it.walked)) }
        openCorners.replaceAll { it.copy(at = fix(it.at, it.walked)) }
        rooms.replaceAll { r -> r.copy(corners = r.corners.map { it.copy(at = fix(it.at, it.walked)) }) }
    }

    fun allPoints(): List<Pt> = buildList {
        samples.mapTo(this) { it.at }
        path.mapTo(this) { it.at }
        openCorners.mapTo(this) { it.at }
        rooms.forEach { addAll(it.outline) }
        walls.forEach { add(it.a); add(it.b) }
    }

    fun toJson(): JSONObject {
        fun corners(l: List<Corner>) = JSONArray().also { a -> l.forEach { a.put(num(it.at.x)).put(num(it.at.y)).put(num(it.walked)) } }
        return JSONObject().put("version", 1).put("id", id).put("name", name).put("created", created).put("camera", camera)
            .put("samples", JSONArray().also { a ->
                samples.forEach { s ->
                    a.put(JSONObject().put("x", num(s.at.x)).put("y", num(s.at.y)).put("w", num(s.walked)).put("t", s.time)
                        .putOpt("wifiDbm", s.wifiDbm).putOpt("ssid", s.ssid).putOpt("bssid", s.bssid)
                        .putOpt("wifiMhz", s.wifiMhz).putOpt("wifiMbps", s.wifiMbps)
                        .putOpt("cellDbm", s.cellDbm).putOpt("cellType", s.cellType).putOpt("operator", s.operator))
                }
            })
            .put("path", corners(path)).put("openCorners", corners(openCorners))
            .put("rooms", JSONArray().also { a -> rooms.forEach { a.put(JSONObject().put("name", it.name).put("corners", corners(it.corners))) } })
            .put("walls", JSONArray().also { a -> walls.forEach { a.put(num(it.a.x)).put(num(it.a.y)).put(num(it.b.x)).put(num(it.b.y)) } })
            .put("solids", JSONArray().also { a -> solids.forEach { a.put(num(it.x)).put(num(it.y)) } })
    }

    companion object {
        private fun num(f: Float): Double = Math.round(f * 1000.0) / 1000.0

        fun fromJson(o: JSONObject): Survey {
            fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
            fun corners(a: JSONArray) = floats(a).let { f -> List(f.size / 3) { Corner(Pt(f[it * 3], f[it * 3 + 1]), f[it * 3 + 2]) } }
            fun JSONObject.int(k: String) = if (has(k)) getInt(k) else null
            fun JSONObject.str(k: String) = if (has(k)) getString(k) else null
            val s = Survey(o.getString("id"), o.getString("name"), o.getLong("created"), o.getBoolean("camera"))
            val sa = o.getJSONArray("samples")
            for (i in 0 until sa.length()) sa.getJSONObject(i).run {
                s.samples += Sample(
                    Pt(getDouble("x").toFloat(), getDouble("y").toFloat()), getDouble("w").toFloat(), getLong("t"),
                    int("wifiDbm"), str("ssid"), str("bssid"), int("wifiMhz"), int("wifiMbps"),
                    int("cellDbm"), str("cellType"), str("operator"),
                )
            }
            s.path += corners(o.getJSONArray("path"))
            s.openCorners += corners(o.getJSONArray("openCorners"))
            val ra = o.getJSONArray("rooms")
            for (i in 0 until ra.length()) ra.getJSONObject(i).run { s.rooms += Room(getString("name"), corners(getJSONArray("corners"))) }
            s.walls = floats(o.getJSONArray("walls")).let { f -> List(f.size / 4) { Seg(Pt(f[it * 4], f[it * 4 + 1]), Pt(f[it * 4 + 2], f[it * 4 + 3])) } }
            s.solids = floats(o.getJSONArray("solids")).let { f -> List(f.size / 2) { Pt(f[it * 2], f[it * 2 + 1]) } }
            return s
        }
    }
}

/** Surveys are private JSON files on the phone. */
class SurveyStore(private val dir: File) {
    init { dir.mkdirs() }
    private fun file(id: String) = File(dir, "$id.json")

    /** Writes beside the old copy then swaps, so a crash mid-save can't lose the survey. */
    @Synchronized fun save(s: Survey) {
        val tmp = File(dir, "${s.id}.tmp")
        tmp.writeText(s.toJson().toString())
        check(tmp.renameTo(file(s.id))) { "Could not save survey" }
    }
    fun load(id: String): Survey? = runCatching { Survey.fromJson(JSONObject(file(id).readText())) }.getOrNull()
    fun list(): List<Survey> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { load(it.nameWithoutExtension) }.sortedByDescending { it.created }
    @Synchronized fun delete(id: String) { file(id).delete() }
}

/** Counts how often the camera saw something solid in each 5 cm square. */
class SolidGrid(private val cell: Float = 0.05f, private val minHits: Int = 5) {
    private val hits = HashMap<Long, Int>()
    fun addFrame(points: List<Pt>) {
        points.mapTo(HashSet()) { key(it) }.forEach { hits.merge(it, 1, Int::plus) }
    }
    fun solids(): List<Pt> = hits.filterValues { it >= minHits }.keys.map {
        Pt(((it shr 32).toInt() + 0.5f) * cell, (it.toInt() + 0.5f) * cell)
    }
    private fun key(p: Pt) = (floor(p.x / cell).toLong() shl 32) or (floor(p.y / cell).toInt().toLong() and 0xffffffffL)
}
