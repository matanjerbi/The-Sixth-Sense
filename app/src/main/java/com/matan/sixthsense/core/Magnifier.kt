package com.matan.sixthsense.core

import kotlin.math.*

/**
 * Eulerian video magnification: every small patch of the picture gets its own temporal band-pass
 * filter, and what survives (a pulse, a breath) is multiplied and added back to the picture.
 */
class Magnifier(val w: Int, val h: Int) {
    enum class Mode { PULSE, MOTION }

    var mode = Mode.PULSE
        set(v) { if (field != v) { field = v; reset() } }
    @Volatile var gain = 1f
    /** 0 while the phone itself moves, 1 when it is steady. */
    @Volatile var steadiness = 1f

    private val w4 = w / 4; private val h4 = h / 4
    private val w8 = w / 8; private val h8 = h / 8
    private val w16 = w / 16; private val h16 = h / 16
    private val l4 = FloatArray(w4 * h4)
    private val l8 = FloatArray(w8 * h8)
    private val l16 = FloatArray(w16 * h16)
    private val u16 = FloatArray(w16 * h16)
    private val v16 = FloatArray(w16 * h16)
    private val b4 = Band(w4 * h4)
    private val b8 = Band(w8 * h8)
    private val by = Band(w16 * h16)
    private val bu = Band(w16 * h16)
    private val bv = Band(w16 * h16)
    private val d4 = FloatArray(w4 * h4)
    private val d8 = FloatArray(w8 * h8)
    private val dy = FloatArray(w16 * h16)
    private val du = FloatArray(w16 * h16)
    private val dv = FloatArray(w16 * h16)
    private val rowY = FloatArray(w)
    private val rowU = FloatArray(w)
    private val rowV = FloatArray(w)
    private var frames = 0
    private var last = 0L

    /** Mean skin-tone signal of the centre, for the pulse graph. */
    var centre = 0f
        private set

    class Band(n: Int) {
        private val a = FloatArray(n)
        private val b = FloatArray(n)
        fun set(x: FloatArray) { x.copyInto(a); x.copyInto(b) }
        fun run(x: FloatArray, ra: Float, rb: Float, out: FloatArray) {
            for (i in x.indices) {
                a[i] += ra * (x[i] - a[i])
                b[i] += rb * (x[i] - b[i])
                out[i] = a[i] - b[i]
            }
        }
    }

    fun reset() { frames = 0 }

    /** y is w*h; u and v are w/2*h/2. out receives ARGB pixels. */
    fun process(y: ByteArray, u: ByteArray, v: ByteArray, tNs: Long, out: IntArray) {
        box(y, w, w4, h4, 4, l4)
        half(l4, w4, w8, h8, l8)
        half(l8, w8, w16, h16, l16)
        box(u, w / 2, w16, h16, 8, u16)
        box(v, w / 2, w16, h16, 8, v16)
        measureCentre()

        val dt = if (last == 0L) 0.033f else ((tNs - last) / 1e9f).coerceIn(0.005f, 0.2f)
        last = tNs
        if (mode == Mode.MOTION) {
            subtractUp(l4, w4, h4, l8, w8, h8)
            subtractUp(l8, w8, h8, l16, w16, h16)
        }
        if (frames == 0) { b4.set(l4); b8.set(l8); by.set(l16); bu.set(u16); bv.set(v16) }
        frames++
        // Fade in while the filters settle
        val g = gain * steadiness * min(1f, frames / 45f)
        if (mode == Mode.PULSE) {
            val hi = k(2.6f, dt); val lo = k(0.7f, dt)
            by.run(l16, hi, lo, dy); bu.run(u16, hi, lo, du); bv.run(v16, hi, lo, dv)
            for (i in dy.indices) {
                dy[i] = (dy[i] * 25f * g).coerceIn(-45f, 45f)
                du[i] = (du[i] * 60f * g).coerceIn(-40f, 40f)
                dv[i] = (dv[i] * 60f * g).coerceIn(-55f, 55f)
            }
            render(y, u, v, dy, w16, h16, 16, true, out)
        } else {
            val hi = k(3f, dt); val lo = k(0.15f, dt)
            b4.run(l4, hi, lo, d4); b8.run(l8, hi, lo, d8)
            for (i in d8.indices) d8[i] = core(d8[i], 0.12f) * 14f * g
            for (i in d4.indices) d4[i] = core(d4[i], 0.35f) * 9f * g
            addUp(d4, w4, h4, d8, w8, h8)
            for (i in d4.indices) d4[i] = d4[i].coerceIn(-90f, 90f)
            render(y, u, v, d4, w4, h4, 4, false, out)
        }
    }

    private fun k(f: Float, dt: Float) = 1 - exp(-2 * PI.toFloat() * f * dt)
    private fun core(x: Float, t: Float) = if (x > t) x - t else if (x < -t) x + t else 0f

    private fun measureCentre() {
        var s = 0f; var n = 0
        for (r in h16 * 3 / 10 until h16 * 7 / 10) for (c in w16 * 3 / 10 until w16 * 7 / 10) {
            val i = r * w16 + c
            s += l16[i] - 0.344f * (u16[i] - 128) - 0.714f * (v16[i] - 128); n++
        }
        centre = s / max(n, 1)
    }

    private fun box(src: ByteArray, sw: Int, dw: Int, dh: Int, f: Int, dst: FloatArray) {
        val q = 1f / (f * f)
        for (r in 0 until dh) for (c in 0 until dw) {
            var s = 0
            for (yy in 0 until f) {
                var p = (r * f + yy) * sw + c * f
                for (xx in 0 until f) s += src[p++].toInt() and 255
            }
            dst[r * dw + c] = s * q
        }
    }

    private fun half(src: FloatArray, sw: Int, dw: Int, dh: Int, dst: FloatArray) {
        for (r in 0 until dh) for (c in 0 until dw) {
            val p = r * 2 * sw + c * 2
            dst[r * dw + c] = (src[p] + src[p + 1] + src[p + sw] + src[p + sw + 1]) * 0.25f
        }
    }

    private inline fun up(a: FloatArray, aw: Int, ah: Int, b: FloatArray, bw: Int, bh: Int, op: (Float, Float) -> Float) {
        for (r in 0 until ah) {
            val fy = ((r + 0.5f) / 2 - 0.5f).coerceIn(0f, bh - 1f)
            val y0 = fy.toInt(); val y1 = min(y0 + 1, bh - 1); val ty = fy - y0
            for (c in 0 until aw) {
                val fx = ((c + 0.5f) / 2 - 0.5f).coerceIn(0f, bw - 1f)
                val x0 = fx.toInt(); val x1 = min(x0 + 1, bw - 1); val tx = fx - x0
                val t = b[y0 * bw + x0] * (1 - tx) + b[y0 * bw + x1] * tx
                val m = b[y1 * bw + x0] * (1 - tx) + b[y1 * bw + x1] * tx
                a[r * aw + c] = op(a[r * aw + c], t * (1 - ty) + m * ty)
            }
        }
    }

    private fun subtractUp(a: FloatArray, aw: Int, ah: Int, b: FloatArray, bw: Int, bh: Int) = up(a, aw, ah, b, bw, bh) { x, y -> x - y }
    private fun addUp(a: FloatArray, aw: Int, ah: Int, b: FloatArray, bw: Int, bh: Int) = up(a, aw, ah, b, bw, bh) { x, y -> x + y }

    private fun row(d: FloatArray, dw: Int, dh: Int, f: Int, r: Int, out: FloatArray) {
        val fy = ((r + 0.5f) / f - 0.5f).coerceIn(0f, dh - 1f)
        val y0 = fy.toInt() * dw; val y1 = min(fy.toInt() + 1, dh - 1) * dw; val ty = fy - fy.toInt()
        val inv = 1f / f
        for (c in 0 until w) {
            val fx = ((c + 0.5f) * inv - 0.5f).coerceIn(0f, dw - 1f)
            val x0 = fx.toInt(); val x1 = if (x0 + 1 < dw) x0 + 1 else x0; val tx = fx - x0
            val t = d[y0 + x0] + (d[y0 + x1] - d[y0 + x0]) * tx
            val m = d[y1 + x0] + (d[y1 + x1] - d[y1 + x0]) * tx
            out[c] = t + (m - t) * ty
        }
    }

    private fun render(y: ByteArray, u: ByteArray, v: ByteArray, d: FloatArray, dw: Int, dh: Int, f: Int, colour: Boolean, out: IntArray) {
        for (r in 0 until h) {
            row(d, dw, dh, f, r, rowY)
            if (colour) { row(du, dw, dh, f, r, rowU); row(dv, dw, dh, f, r, rowV) }
            val cr = r / 2 * (w / 2)
            for (c in 0 until w) {
                val i = r * w + c
                val yy = ((y[i].toInt() and 255) + rowY[c]) * 1024
                var uu = ((u[cr + c / 2].toInt() and 255) - 128).toFloat()
                var vv = ((v[cr + c / 2].toInt() and 255) - 128).toFloat()
                if (colour) { uu += rowU[c]; vv += rowV[c] }
                val rr = clamp(((yy + 1436 * vv) / 1024).toInt())
                val gg = clamp(((yy - 352 * uu - 731 * vv) / 1024).toInt())
                val bb = clamp(((yy + 1815 * uu) / 1024).toInt())
                out[i] = -0x1000000 or (rr shl 16) or (gg shl 8) or bb
            }
        }
    }

    private fun clamp(x: Int) = if (x < 0) 0 else if (x > 255) 255 else x
}

/** Finds the dominant rhythm between 45 and 160 beats a minute. */
class PulseMeter {
    private val v = FloatArray(400)
    private val t = LongArray(400)
    private var n = 0

    fun clear() { n = 0 }
    fun add(x: Float, tNs: Long) {
        if (n == v.size) { v.copyInto(v, 0, 1, n); t.copyInto(t, 0, 1, n); n-- }
        v[n] = x; t[n] = tNs; n++
    }

    val seconds get() = if (n < 2) 0f else (t[n - 1] - t[0]) / 1e9f

    /** Detrended samples for the graph, newest last, scaled to about -1..1. */
    fun wave(count: Int): FloatArray {
        val d = detrend()
        val m = min(count, n)
        val o = FloatArray(m) { d[n - m + it] }
        val peak = o.maxOfOrNull { abs(it) } ?: 1f
        if (peak > 0) for (i in o.indices) o[i] /= peak
        return o
    }

    private fun detrend(): FloatArray {
        // Subtract a moving average about 1.3 s wide, then smooth lightly
        val o = FloatArray(n)
        for (i in 0 until n) {
            var s = 0f; var c = 0
            for (j in max(0, i - 20)..min(n - 1, i + 20)) { s += v[j]; c++ }
            var q = 0f; var e = 0
            for (j in max(0, i - 2)..min(n - 1, i + 2)) { q += v[j]; e++ }
            o[i] = q / e - s / c
        }
        return o
    }

    /** Beats per minute to confidence 0..1, or null when there is too little data. */
    fun rate(): Pair<Int, Float>? {
        if (n < 120 || seconds < 7) return null
        val d = detrend()
        val pw = DoubleArray(116)
        var tot = 0.0
        for (b in pw.indices) {
            val f = (45 + b) / 60.0
            var re = 0.0; var im = 0.0
            for (i in 0 until n) {
                val win = 0.5 - 0.5 * cos(2 * PI * i / (n - 1))
                val a = 2 * PI * f * (t[i] - t[0]) / 1e9
                re += d[i] * win * cos(a); im += d[i] * win * sin(a)
            }
            pw[b] = re * re + im * im; tot += pw[b]
        }
        val p = pw.indices.maxByOrNull { pw[it] }!!
        var near = 0.0
        for (b in max(0, p - 9)..min(pw.size - 1, p + 9)) near += pw[b]
        return (45 + p) to (if (tot > 0) (near / tot).toFloat() else 0f)
    }
}
