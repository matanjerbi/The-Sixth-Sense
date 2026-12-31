package com.matan.sixthsense.core

import kotlin.math.*

/** Magnetic samples in room space (metres, microtesla) and the lines that run through them. */
class FieldLines(private val max: Int = 700) {
    val pos = FloatArray(max * 3)
    val vec = FloatArray(max * 3)
    @Volatile var count = 0
        private set
    private var next = 0

    @Synchronized fun clear() { count = 0; next = 0 }

    /** Adds a sample, or refreshes the nearest one within 2 cm. */
    @Synchronized fun add(p: FloatArray, v: FloatArray) {
        for (i in 0 until count) {
            val dx = pos[i * 3] - p[0]; val dy = pos[i * 3 + 1] - p[1]; val dz = pos[i * 3 + 2] - p[2]
            if (dx * dx + dy * dy + dz * dz < 0.02f * 0.02f) {
                for (k in 0..2) vec[i * 3 + k] += 0.3f * (v[k] - vec[i * 3 + k])
                return
            }
        }
        val i = if (count < max) count++ else { next = (next + 1) % max; next }
        for (k in 0..2) { pos[i * 3 + k] = p[k]; vec[i * 3 + k] = v[k] }
    }

    /** One polyline: x, y, z, strength per point. */
    @Synchronized fun build(minField: Float): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        val stride = max(1, count / 160)
        val f = FloatArray(3)
        var i = 0
        while (i < count) {
            val m = sqrt(vec[i * 3] * vec[i * 3] + vec[i * 3 + 1] * vec[i * 3 + 1] + vec[i * 3 + 2] * vec[i * 3 + 2])
            if (m >= minField) {
                val a = trace(i, -1f, f); val b = trace(i, 1f, f)
                val na = a.size / 4; val line = FloatArray(a.size + b.size - 4)
                for (q in 0 until na) for (k in 0..3) line[q * 4 + k] = a[(na - 1 - q) * 4 + k]
                b.copyInto(line, a.size, 4)
                if (line.size >= 12) out.add(line)
            }
            i += stride
        }
        return out
    }

    private fun trace(i: Int, dir: Float, f: FloatArray): FloatArray {
        val pts = FloatArray(4 * 15)
        var x = pos[i * 3]; var y = pos[i * 3 + 1]; var z = pos[i * 3 + 2]
        var n = 0
        while (n < 15) {
            if (!field(x, y, z, f)) break
            val m = sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2])
            if (m < 1e-3f) break
            pts[n * 4] = x; pts[n * 4 + 1] = y; pts[n * 4 + 2] = z; pts[n * 4 + 3] = m; n++
            val s = 0.012f * dir / m
            x += f[0] * s; y += f[1] * s; z += f[2] * s
        }
        return pts.copyOf(n * 4)
    }

    /** Distance-weighted average of nearby samples. False when nothing was measured nearby. */
    fun field(x: Float, y: Float, z: Float, out: FloatArray): Boolean {
        var sw = 0f; out[0] = 0f; out[1] = 0f; out[2] = 0f
        val r2 = 0.09f * 0.09f
        for (i in 0 until count) {
            val dx = pos[i * 3] - x; val dy = pos[i * 3 + 1] - y; val dz = pos[i * 3 + 2] - z
            val d = dx * dx + dy * dy + dz * dz
            if (d > r2) continue
            val w = 1 / (d + 0.0001f)
            sw += w
            for (k in 0..2) out[k] += vec[i * 3 + k] * w
        }
        if (sw == 0f) return false
        for (k in 0..2) out[k] /= sw
        return true
    }
}
