package com.matan.sixthsense

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.matan.sixthsense.core.Fft
import kotlin.concurrent.thread
import kotlin.math.max

/** Listens up to 24 kHz and paints a scrolling picture of the frequencies. */
class SoundEngine {
    companion object { const val RATE = 48000; const val N = 4096; const val COLS = 512; const val ROWS = 180 }

    @Volatile private var on = false
    /** Current level per column, 0..1. */
    val now = FloatArray(COLS)
    val hold = FloatArray(COLS)
    private val px = IntArray(COLS * ROWS)
    val image: Bitmap = Bitmap.createBitmap(COLS, ROWS, Bitmap.Config.ARGB_8888)
    @Volatile var peakHz = 0; private set
    @Volatile var peakDb = -120f; private set
    @Volatile var highHz = 0; private set
    @Volatile var failed = false; private set
    @Volatile private var job: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (on) return
        on = true; failed = false
        val prev = job
        job = thread(name = "sound") {
            prev?.join(1000)
            var rec: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
                // The unprocessed source keeps the high frequencies that call processing removes
                for (src in intArrayOf(MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION)) {
                    rec = AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, max(min, N * 8))
                    if (rec.state == AudioRecord.STATE_INITIALIZED) break
                    rec.release(); rec = null
                }
                if (rec == null) { failed = true; on = false; return@thread }
                rec.startRecording()
                val fft = Fft(N)
                val win = FloatArray(N); val hop = FloatArray(1024); val lv = FloatArray(N / 2)
                var tick = 0
                while (on) {
                    val got = rec.read(hop, 0, hop.size, AudioRecord.READ_BLOCKING)
                    if (got <= 0) break
                    win.copyInto(win, 0, got, N); hop.copyInto(win, N - got, 0, got)
                    fft.levels(win, lv)
                    step(lv, tick++)
                }
            } catch (e: Exception) { Log.e("SENSE", "sound", e); failed = true; on = false }
            finally { try { rec?.stop() } catch (_: Exception) {}; rec?.release() }
        }
    }

    fun stop() { on = false }

    private fun step(lv: FloatArray, tick: Int) {
        val per = lv.size / COLS
        for (c in 0 until COLS) {
            var m = -140f
            for (k in 0 until per) m = max(m, lv[c * per + k])
            // Highs reach the microphone much weaker, so lift them for the eye
            val v = ((m + 100 + 10f * c / COLS) / 75).coerceIn(0f, 1f)
            now[c] = if (v > now[c]) v else now[c] + 0.35f * (v - now[c])
            hold[c] = max(hold[c] - 0.004f, now[c])
        }
        val a = peak(lv, 60, 24000); peakHz = a.first; peakDb = a.second
        val b = peak(lv, 14500, 23500); highHz = if (b.first > 0) b.first else 0
        if (tick % 2 == 0) {
            System.arraycopy(px, 0, px, COLS, COLS * (ROWS - 1))
            for (c in 0 until COLS) px[c] = colour(now[c])
            synchronized(image) { image.setPixels(px, 0, COLS, 0, 0, COLS, ROWS) }
        }
    }

    /** Strongest frequency that stands well above its surroundings, or 0. */
    private fun peak(lv: FloatArray, lo: Int, hi: Int): Pair<Int, Float> {
        val a = lo * N / RATE; val b = minOf(hi * N / RATE, lv.size - 1)
        var p = a; var sum = 0f
        for (i in a..b) { sum += lv[i]; if (lv[i] > lv[p]) p = i }
        val mean = sum / (b - a + 1)
        return if (lv[p] - mean > 22 && lv[p] > -92) (p.toLong() * RATE / N).toInt() to lv[p] else 0 to lv[p]
    }

    private val stops = arrayOf(floatArrayOf(0f, .10f, .25f), floatArrayOf(.05f, .40f, .75f), floatArrayOf(.35f, .85f, .95f), floatArrayOf(1f, 1f, .92f))
    private fun colour(v: Float): Int {
        val c = ramp(stops, v)
        val a = (v * 1.6f).coerceIn(0f, 1f)
        return ((a * 235).toInt() shl 24) or ((c[0] * 255).toInt() shl 16) or ((c[1] * 255).toInt() shl 8) or (c[2] * 255).toInt()
    }
}
