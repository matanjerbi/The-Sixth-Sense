package com.matan.sixthsense.core

import kotlin.math.*

class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
    private val re = FloatArray(n)
    private val im = FloatArray(n)

    /** Input samples in -1..1; out gets n/2 levels in dB (0 = full-scale sine). */
    fun levels(x: FloatArray, out: FloatArray) {
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) { val j = Integer.reverse(i) ushr (32 - bits); re[j] = x[i] * win[i]; im[j] = 0f }
        var len = 2
        while (len <= n) {
            val half = len / 2; val st = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val c = cosT[k * st]; val s = -sinT[k * st]
                    val a = i + k; val b = a + half
                    val tr = re[b] * c - im[b] * s; val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                i += len
            }
            len *= 2
        }
        for (i in 0 until n / 2) out[i] = 10 * log10((re[i] * re[i] + im[i] * im[i]) * (16f / n / n) + 1e-14f)
    }
}
