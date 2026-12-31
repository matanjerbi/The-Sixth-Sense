package com.matan.sixthsense.core

import kotlin.math.*

class Observer(val latDeg: Double, val lonDeg: Double, altM: Double) {
    private val lat = Math.toRadians(latDeg)
    val lon = Math.toRadians(lonDeg)
    val sl = sin(lat)
    val cl = cos(lat)
    val ex: Double
    val ez: Double

    init {
        val f = 1 / 298.257223563
        val e2 = f * (2 - f)
        val n = 6378.137 / sqrt(1 - e2 * sl * sl)
        ex = (n + altM / 1000) * cl
        ez = (n * (1 - e2) + altM / 1000) * sl
    }
}

/** Direction from the observer: unit vector east, north, up, and range in km. */
class Look(@JvmField var e: Double = 0.0, @JvmField var n: Double = 0.0, @JvmField var u: Double = 0.0, @JvmField var range: Double = 0.0) {
    val el get() = Math.toDegrees(asin(u.coerceIn(-1.0, 1.0)))
    val az get() = (Math.toDegrees(atan2(e, n)) + 360) % 360
}

class Pass(val startMs: Long, val peakMs: Long, val endMs: Long, val maxEl: Double, val startAz: Double, val endAz: Double, val visible: Boolean)

object Astro {
    fun gmst(ms: Double): Double {
        val d = ms / 86400000.0 + 2440587.5 - 2451545.0
        val t = d / 36525
        val deg = 280.46061837 + 360.98564736629 * d + 0.000387933 * t * t
        return Math.toRadians(((deg % 360) + 360) % 360)
    }

    fun look(o: Observer, r: DoubleArray, ms: Double, out: Look = Look()): Look {
        // Rotate so that x points along the observer's meridian
        val th = gmst(ms) + o.lon
        val c = cos(th); val s = sin(th)
        val x = c * r[0] + s * r[1] - o.ex
        val y = -s * r[0] + c * r[1]
        val z = r[2] - o.ez
        val d = sqrt(x * x + y * y + z * z)
        out.e = y / d
        out.n = (-o.sl * x + o.cl * z) / d
        out.u = (o.cl * x + o.sl * z) / d
        out.range = d
        return out
    }

    /** Unit vector to the Sun, inertial. */
    fun sun(ms: Double): DoubleArray {
        val n = ms / 86400000.0 + 2440587.5 - 2451545.0
        val l = Math.toRadians((280.460 + 0.9856474 * n) % 360)
        val g = Math.toRadians((357.528 + 0.9856003 * n) % 360)
        val lam = l + Math.toRadians(1.915 * sin(g) + 0.020 * sin(2 * g))
        val eps = Math.toRadians(23.439 - 0.0000004 * n)
        return doubleArrayOf(cos(lam), cos(eps) * sin(lam), sin(eps) * sin(lam))
    }

    fun sunElevation(o: Observer, ms: Double): Double {
        val s = sun(ms)
        for (i in 0..2) s[i] *= 1.496e8
        return look(o, s, ms).el
    }

    fun sunlit(r: DoubleArray, sun: DoubleArray): Boolean {
        val d = r[0] * sun[0] + r[1] * sun[1] + r[2] * sun[2]
        if (d >= 0) return true
        return r[0] * r[0] + r[1] * r[1] + r[2] * r[2] - d * d > 6378.0 * 6378.0
    }

    /** Latitude and longitude under the satellite, in degrees. */
    fun ground(r: DoubleArray, ms: Double): Pair<Double, Double> {
        val lat = Math.toDegrees(atan2(r[2], hypot(r[0], r[1])))
        var lon = Math.toDegrees(atan2(r[1], r[0]) - gmst(ms)) % 360
        if (lon > 180) lon -= 360
        if (lon < -180) lon += 360
        return lat to lon
    }

    fun passes(s: Sgp4, o: Observer, fromMs: Long, hours: Int, minEl: Double = 10.0): List<Pass> {
        val res = ArrayList<Pass>()
        val r = DoubleArray(3)
        val step = 15000L
        var t = fromMs
        val end = fromMs + hours * 3600000L
        var start = 0L; var peak = 0L; var maxEl = -90.0; var az0 = 0.0; var az1 = 0.0; var vis = false; var inside = false
        while (t < end || (inside && t < end + 3600000L)) {
            if (!s.position(t.toDouble(), r)) break
            val lk = look(o, r, t.toDouble())
            if (lk.el >= minEl) {
                if (!inside) { inside = true; start = t; maxEl = -90.0; az0 = lk.az; vis = false }
                if (lk.el > maxEl) { maxEl = lk.el; peak = t }
                az1 = lk.az
                if (!vis && sunlit(r, sun(t.toDouble())) && sunElevation(o, t.toDouble()) < -4) vis = true
            } else if (inside) {
                inside = false
                res.add(Pass(start, peak, t, maxEl, az0, az1, vis))
            }
            t += step
        }
        return res
    }
}
