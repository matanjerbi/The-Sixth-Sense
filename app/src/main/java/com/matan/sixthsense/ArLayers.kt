package com.matan.sixthsense

import android.content.Context
import android.net.wifi.WifiManager
import com.google.ar.core.Pose
import com.matan.sixthsense.core.FieldLines
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

fun ramp(stops: Array<FloatArray>, t: Float): FloatArray {
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = min(x.toInt(), stops.size - 2); val f = x - i
    return FloatArray(3) { stops[i][it] + (stops[i + 1][it] - stops[i][it]) * f }
}

/** Draws the magnetic disturbance left after the Earth's own field is removed. */
class MagnetLayer(private val sensors: Sensors) : ArLayer {
    override val additive = true
    override val dim = 0.5f
    val lines = FieldLines()
    @Volatile var strength = 0f
        private set
    @Volatile var peak = 0f
        private set
    @Volatile var zeroing = true
        private set
    private val base = FloatArray(3)
    private var baseN = 0
    @Volatile private var poly: List<FloatArray> = emptyList()
    @Volatile private var busy = false
    private var built = 0f
    private val exec = Executors.newSingleThreadExecutor()
    private var flatBase: FloatArray? = null

    fun zero() { sensors.lockBias(); baseN = 0; base.fill(0f); lines.clear(); poly = emptyList(); peak = 0f; zeroing = true; flatBase = null }

    override fun sample(sensor: Pose, camera: Pose, tSec: Float) {
        val b = sensors.magnetic ?: return
        val r = sensor.rotateVector(b)
        if (zeroing) {
            for (k in 0..2) base[k] += (r[k] - base[k]) / (baseN + 1)
            if (++baseN >= 45) zeroing = false
            return
        }
        val v = FloatArray(3) { r[it] - base[it] }
        note(sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]))
        if (strength > 5f) lines.add(sensor.translation, v)
        if (!busy && tSec - built > 0.25f && lines.count > 0) {
            busy = true; built = tSec
            exec.execute { poly = lines.build(6f); busy = false }
        }
    }

    override fun demo() {
        zeroing = false
        val rnd = java.util.Random(4)
        repeat(700) {
            val p = FloatArray(3) { (rnd.nextFloat() - 0.5f) * 0.26f }
            val d = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])
            if (d > 0.035f) lines.add(p, FloatArray(3) { k -> (3 * p[1] * p[k] / (d * d) - if (k == 1) 1f else 0f) * 0.02f / (d * d * d) })
        }
        poly = lines.build(6f)
    }

    /** Reading without AR: compares the field's size only. */
    fun sampleFlat() {
        val b = sensors.magnetic ?: return
        val rot = sensors.rotation ?: return
        val w = FloatArray(3) { rot[it * 3] * b[0] + rot[it * 3 + 1] * b[1] + rot[it * 3 + 2] * b[2] }
        val f = flatBase
        if (f == null) { flatBase = w; zeroing = false; return }
        note(sqrt((w[0] - f[0]).pow(2) + (w[1] - f[1]).pow(2) + (w[2] - f[2]).pow(2)))
    }

    private fun note(m: Float) { strength += 0.3f * (m - strength); peak = max(peak, strength) }

    override fun draw(sprites: Mesh, strips: Mesh, cam: FloatArray, tSec: Float) {
        for (l in poly) {
            val n = l.size / 4
            for (i in 0 until n - 1) {
                val m = l[i * 4 + 3]
                val c = colour(m)
                // Light runs along the line, from the north pole to the south pole
                fun a(j: Int): Float {
                    val ends = min(1f, min(j, n - 1 - j) / 4f + 0.15f)
                    val wave = 0.5f + 0.5f * sin(j * 0.55f - tSec * 5f)
                    return ends * (0.3f + 0.7f * wave * wave)
                }
                ArStage.ribbon(strips, l[i * 4], l[i * 4 + 1], l[i * 4 + 2], l[i * 4 + 4], l[i * 4 + 5], l[i * 4 + 6], cam,
                    0.0022f + 0.0025f * level(m), c, a(i), a(i + 1))
            }
        }
        val p = lines.pos; val v = lines.vec
        for (i in 0 until lines.count) {
            val m = sqrt(v[i * 3] * v[i * 3] + v[i * 3 + 1] * v[i * 3 + 1] + v[i * 3 + 2] * v[i * 3 + 2])
            val c = colour(m)
            sprites.put(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], 0.008f + 0.05f * level(m), c[0], c[1], c[2], 0.10f + 0.25f * level(m))
        }
    }

    companion object {
        private val STOPS = arrayOf(floatArrayOf(.20f, .45f, 1f), floatArrayOf(.95f, .35f, .55f), floatArrayOf(1f, .69f, .13f), floatArrayOf(1f, .97f, .85f))
        /** 5 microtesla to 0, about 1500 to 1, on a log scale. */
        fun level(m: Float) = (ln(max(m, 5f) / 5f) / ln(300f)).coerceIn(0f, 1f)
        fun colour(m: Float) = ramp(STOPS, level(m))
    }
}

/** Fog coloured by the Wi-Fi level measured at each place the phone has been. */
class WifiLayer(ctx: Context) : ArLayer {
    override val additive = false
    override val dim = 0.72f
    private val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    @Volatile var rssi: Int? = null
        private set
    @Volatile var ssid = ""
        private set
    @Volatile var linkMbps = 0
        private set
    @Volatile var ghz = 0f
        private set
    @Volatile var cells = 0
        private set
    @Volatile var bestDb = -127
        private set
    @Volatile var worstDb = 0
        private set
    @Volatile var bestDistance = 0f
        private set
    @Volatile var worstDistance = 0f
        private set

    private class Cell(val x: Float, val y: Float, val z: Float, var db: Float, val born: Float)
    private val list = ArrayList<Cell>()
    @Volatile private var clearAsked = false

    fun clear() { clearAsked = true }

    /** Called a few times a second from the interface. */
    @Suppress("DEPRECATION")
    fun poll() {
        val i = wm.connectionInfo
        if (!wm.isWifiEnabled || i == null || i.networkId == -1 && i.rssi <= -127 || i.rssi <= -127) { rssi = null; return }
        rssi = i.rssi; linkMbps = i.linkSpeed; ghz = i.frequency / 1000f
        ssid = i.ssid?.trim('"')?.takeIf { it.isNotEmpty() && !it.startsWith("<") } ?: ""
    }

    override fun sample(sensor: Pose, camera: Pose, tSec: Float) {
        if (clearAsked) { clearAsked = false; list.clear(); cells = 0 }
        val p = sensor.translation
        rssi?.let { r ->
            var near: Cell? = null; var nd = 1e9f
            for (c in list) { val d = dist(c, p); if (d < nd) { nd = d; near = c } }
            if (near == null || nd > 0.32f) { if (list.size < 1500) list.add(Cell(p[0], p[1], p[2], r.toFloat(), tSec)) }
            else near!!.db += 0.04f * (r - near!!.db)
        }
        val best = list.maxByOrNull { it.db }; val worst = list.minByOrNull { it.db }
        if (best != null && worst != null) {
            bestDb = best.db.toInt(); worstDb = worst.db.toInt()
            bestDistance = dist(best, p); worstDistance = dist(worst, p)
        }
        cells = list.size
    }

    override fun demo() {
        for (i in 0 until 60) {
            val x = (i % 10 - 4.5f) * 0.34f; val z = -(i / 10) * 0.4f + 0.5f
            list.add(Cell(x, 0.05f * sin(i * 1.3f), z, -42f - 9f * sqrt((x + 1.4f) * (x + 1.4f) + (z + 0.5f) * (z + 0.5f)) * 1.4f, 0f))
        }
        cells = list.size; rssi = -58
    }

    private fun dist(c: Cell, p: FloatArray) = sqrt((c.x - p[0]).pow(2) + (c.y - p[1]).pow(2) + (c.z - p[2]).pow(2))

    override fun draw(sprites: Mesh, strips: Mesh, cam: FloatArray, tSec: Float) {
        // Far puffs first so the near ones blend over them
        val order = list.sortedByDescending { (it.x - cam[0]).pow(2) + (it.y - cam[1]).pow(2) + (it.z - cam[2]).pow(2) }
        for (c in order) {
            val col = colour(c.db)
            val grow = min(1f, (tSec - c.born) / 1.2f)
            val seed = (c.x * 37.1f + c.z * 91.7f + c.y * 53.3f)
            for (k in 0..3) {
                val q = seed + k * 2.4f
                val ox = 0.16f * sin(q * 3.1f + tSec * 0.21f); val oy = 0.20f * sin(q * 1.7f + tSec * 0.17f); val oz = 0.16f * sin(q * 2.3f - tSec * 0.19f)
                sprites.put(c.x + ox, c.y - 0.12f + oy, c.z + oz, (0.42f + 0.12f * k) * grow, col[0], col[1], col[2], 0.20f)
            }
            sprites.put(c.x, c.y, c.z, 0.03f, col[0], col[1], col[2], 0.9f * grow)
        }
        val best = list.maxByOrNull { it.db } ?: return
        if (list.size < 4) return
        // Column of light on the strongest spot
        val g = colour(best.db)
        ArStage.ribbon(strips, best.x, best.y - 1.3f, best.z, best.x, best.y + 0.9f, best.z, cam, 0.05f, g, 0.9f, 0f)
    }

    companion object {
        private val STOPS = arrayOf(floatArrayOf(.85f, .12f, .16f), floatArrayOf(1f, .55f, .10f), floatArrayOf(.95f, .88f, .25f), floatArrayOf(.25f, .88f, .52f), floatArrayOf(.25f, .85f, .95f))
        /** -85 dBm and below is a dead zone, -45 and up is excellent. */
        fun quality(db: Float) = ((db + 85) / 40).coerceIn(0f, 1f)
        fun colour(db: Float) = ramp(STOPS, quality(db))
        fun word(db: Int) = when { db >= -55 -> "מצוין"; db >= -65 -> "טוב"; db >= -75 -> "בינוני"; db >= -82 -> "חלש"; else -> "אזור מת" }
    }
}
