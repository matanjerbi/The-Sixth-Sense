package com.matan.sixthsense

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.matan.sixthsense.core.Magnifier
import com.matan.sixthsense.core.PulseMeter
import java.util.concurrent.Executors
import kotlin.math.max

object Lens {
    /** Focal length divided by the long side of the picture. */
    @Volatile var focalPerLongSide = 0.75f
}

/** Plain camera picture behind the sound and satellite layers. */
@SuppressLint("UnsafeOptInUsageError")
@Composable
fun CameraBack(modifier: Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember {
        PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            layoutParams = ViewGroup.LayoutParams(-1, -1)
        }
    }
    AndroidView({ view }, modifier)
    DisposableEffect(Unit) {
        var gone = false
        var provider: ProcessCameraProvider? = null
        var preview: Preview? = null
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({
            if (!gone) try {
                provider = f.get()
                @Suppress("DEPRECATION")
                val p = Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).build()
                p.setSurfaceProvider(view.surfaceProvider)
                preview = p
                val cam = provider!!.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, p)
                readLens(cam)
            } catch (e: Exception) { Log.e("SENSE", "camera", e) }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose { gone = true; preview?.let { provider?.unbind(it) } }
    }
}

@OptIn(ExperimentalCamera2Interop::class)
private fun readLens(cam: Camera) {
    val info = Camera2CameraInfo.from(cam.cameraInfo)
    val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val size = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    if (focal != null && size != null && size.width > 0) Lens.focalPerLongSide = focal / max(size.width, size.height)
    Log.i("SENSE", "lens ${Lens.focalPerLongSide}")
}

/** Reads camera frames, magnifies hidden change and keeps the newest picture ready to draw. */
class MotionEngine(private val sensors: Sensors) {
    private val exec = Executors.newSingleThreadExecutor()
    private var mag: Magnifier? = null
    private var y = ByteArray(0)
    private var u = ByteArray(0)
    private var v = ByteArray(0)
    private var px = IntArray(0)
    private var pair = arrayOfNulls<Bitmap>(3)
    private var turn = 0
    val pulse = PulseMeter()

    @Volatile var bitmap: Bitmap? = null
    @Volatile var rotation = 90
    @Volatile var mirror = false
    @Volatile var mode = Magnifier.Mode.PULSE
    @Volatile var gain = 1f
    @Volatile var wave = FloatArray(0)
    @Volatile var rate: Pair<Int, Float>? = null
    @Volatile var frames = 0L
    private var calmSince = 0L

    fun restart() = exec.execute { mag?.reset(); pulse.clear(); rate = null; wave = FloatArray(0) }

    @OptIn(ExperimentalCamera2Interop::class)
    fun bind(ctx: android.content.Context, owner: androidx.lifecycle.LifecycleOwner, front: Boolean): () -> Unit {
        var gone = false
        var provider: ProcessCameraProvider? = null
        var use: ImageAnalysis? = null
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({
            if (!gone) try {
                provider = f.get()
                @Suppress("DEPRECATION")
                val b = ImageAnalysis.Builder().setTargetResolution(Size(480, 640))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                Camera2Interop.Extender(b).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(30, 30))
                val a = b.build()
                a.setAnalyzer(exec) { frame(it, front) }
                use = a
                val sel = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val cam = provider!!.bindToLifecycle(owner, sel, a)
                // Exposure must stop adapting, otherwise it cancels exactly the change we look for
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (!gone) {
                        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(
                            CaptureRequestOptions.Builder()
                                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
                                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true).build())
                        restart()
                    }
                }, 1500)
            } catch (e: Exception) { Log.e("SENSE", "camera", e) }
        }, ContextCompat.getMainExecutor(ctx))
        return { gone = true; use?.clearAnalyzer(); use?.let { provider?.unbind(it) } }
    }

    private fun frame(img: ImageProxy, front: Boolean) = img.use {
        // The sizes the filters need are multiples of 16
        val w = img.width / 16 * 16; val h = img.height / 16 * 16
        var m = mag
        if (m == null || m.w != w || m.h != h) {
            m = Magnifier(w, h); mag = m
            y = ByteArray(w * h); u = ByteArray(w * h / 4); v = ByteArray(w * h / 4); px = IntArray(w * h)
            pair = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        }
        copy(img.planes[0], w, h, y); copy(img.planes[1], w / 2, h / 2, u); copy(img.planes[2], w / 2, h / 2, v)
        if (m.mode != mode) { m.mode = mode; pulse.clear(); rate = null }
        m.gain = gain
        // After a shake wait a moment before magnifying again
        val now = System.nanoTime()
        if (sensors.shake > 0.12f) calmSince = now
        val calm = ((now - calmSince) / 1e9f - 0.4f).coerceIn(0f, 1f)
        m.steadiness = calm
        m.process(y, u, v, img.imageInfo.timestamp, px)
        if (calm == 0f) { pulse.clear(); rate = null } else pulse.add(m.centre, img.imageInfo.timestamp)
        if (frames % 5 == 0L) wave = pulse.wave(150)
        if (frames % 20 == 0L) rate = pulse.rate()
        turn = (turn + 1) % 3
        val b = pair[turn]!!
        b.setPixels(px, 0, w, 0, 0, w, h)
        rotation = img.imageInfo.rotationDegrees
        mirror = front
        bitmap = b
        frames++
        Unit
    }

    private fun copy(p: ImageProxy.PlaneProxy, w: Int, h: Int, out: ByteArray) {
        val buf = p.buffer
        val rs = p.rowStride; val ps = p.pixelStride
        val row = ByteArray(rs)
        for (r in 0 until h) {
            buf.position(r * rs)
            val n = minOf(rs, buf.remaining())
            buf.get(row, 0, n)
            if (ps == 1) System.arraycopy(row, 0, out, r * w, w)
            else for (c in 0 until w) out[r * w + c] = row[c * ps]
        }
    }
}
