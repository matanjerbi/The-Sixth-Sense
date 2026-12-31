package com.matan.sixthsense

import android.app.Activity
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.sqrt

/** Growing vertex buffer. */
class Mesh(private val stride: Int, start: Int) {
    var a = FloatArray(start * stride)
    var n = 0
    fun clear() { n = 0 }
    fun put(vararg f: Float) {
        if (n + f.size > a.size) a = a.copyOf(a.size * 2)
        f.copyInto(a, n); n += f.size
    }
    val count get() = n / stride
}

/** What an AR layer supplies: it samples the phone's position and fills the meshes each frame. */
interface ArLayer {
    val additive: Boolean
    val dim: Float
    /** Phone sensor pose in the room; called once per frame while tracking. */
    fun sample(sensor: Pose, camera: Pose, tSec: Float)
    /** Fills the layer with made-up measurements. */
    fun demo()
    /** sprites: x y z size r g b a. strips: x y z r g b a edge (triangles). */
    fun draw(sprites: Mesh, strips: Mesh, cam: FloatArray, tSec: Float)
}

enum class ArState { STARTING, SEARCHING, TRACKING, UNSUPPORTED, NEEDS_INSTALL }

/** demo: draws made-up measurements with a fixed camera, to check the picture where AR can't run. */
class ArStage(private val act: Activity, private val layer: ArLayer, private val demo: Boolean = false) : GLSurfaceView.Renderer {
    @Volatile var state = ArState.STARTING
        private set
    val view = GLSurfaceView(act).apply {
        preserveEGLContextOnPause = true
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(this@ArStage)
        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    }
    @Volatile private var session: Session? = null
    @Volatile private var running = false
    @Volatile private var closed = false
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var asked = false
    private var w = 1
    private var h = 1
    private var sized = false
    private var tex = 0
    private var pBack = 0
    private var pSprite = 0
    private var pStrip = 0
    private val quad = buf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = buf(FloatArray(8))
    private var haveUv = false
    private val sprites = Mesh(8, 4000)
    private val strips = Mesh(8, 20000)
    private var vb: FloatBuffer = buf(FloatArray(64000))
    private val mv = FloatArray(16)
    private val pr = FloatArray(16)
    private val t0 = System.nanoTime()

    /** Opens the camera for AR, retrying while the previous layer is still letting go of it. */
    fun start(tries: Int = 0) {
        if (closed || running) return
        if (demo) { state = ArState.TRACKING; return }
        try {
            val a = ArCoreApk.getInstance().checkAvailability(act)
            if (a.isTransient) { if (tries < 40) ui.postDelayed({ start(tries + 1) }, 250) else state = ArState.UNSUPPORTED; return }
            if (!a.isSupported) { state = ArState.UNSUPPORTED; return }
            if (session == null) {
                if (a != ArCoreApk.Availability.SUPPORTED_INSTALLED) {
                    if (asked) { state = ArState.NEEDS_INSTALL; return }
                    asked = true
                    if (ArCoreApk.getInstance().requestInstall(act, true) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                        state = ArState.NEEDS_INSTALL; return
                    }
                }
                val s = Session(act)
                s.configure(Config(s).apply {
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    focusMode = Config.FocusMode.AUTO
                    planeFindingMode = Config.PlaneFindingMode.DISABLED
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                })
                session = s
            }
            session!!.resume()
            sized = false
            state = ArState.SEARCHING
            running = true
            view.onResume()
        } catch (e: Exception) {
            if (tries == 0) Log.w("SENSE", "ar start", e)
            if (tries < 20) ui.postDelayed({ start(tries + 1) }, 250) else state = ArState.UNSUPPORTED
        }
    }

    fun install() { asked = false; start() }

    fun pause() {
        ui.removeCallbacksAndMessages(null)
        if (running) { running = false; view.onPause(); session?.pause() }
    }

    fun close() { closed = true; pause(); session?.close(); session = null }

    override fun onSurfaceCreated(gl: GL10?, c: EGLConfig?) {
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); tex = t[0]
        GLES20.glBindTexture(EXT, tex)
        for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(EXT, p, GLES20.GL_LINEAR)
        for (p in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(EXT, p, GLES20.GL_CLAMP_TO_EDGE)
        pBack = program("attribute vec2 p;attribute vec2 t;varying vec2 v;void main(){v=t;gl_Position=vec4(p,0.,1.);}",
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES s;uniform float d;void main(){gl_FragColor=vec4(texture2D(s,v).rgb*d,1.);}")
        pSprite = program("attribute vec4 p;attribute vec4 c;uniform mat4 v;uniform mat4 q;uniform float k;varying vec4 o;void main(){gl_Position=q*v*vec4(p.xyz,1.);gl_PointSize=min(p.w*k/max(gl_Position.w,.05),1000.);o=c;o.a*=smoothstep(.05,.35,gl_Position.w);}",
            "precision mediump float;varying vec4 o;void main(){vec2 d=gl_PointCoord*2.-1.;float r=dot(d,d);if(r>1.)discard;float a=(1.-r);a=a*a*o.a;gl_FragColor=vec4(o.rgb*a,a);}")
        pStrip = program("attribute vec4 p;attribute vec4 c;uniform mat4 v;uniform mat4 q;varying vec4 o;varying float e;void main(){gl_Position=q*v*vec4(p.xyz,1.);o=c;e=p.w;}",
            "precision mediump float;varying vec4 o;varying float e;void main(){float g=1.-abs(e);float a=o.a*g*g;gl_FragColor=vec4(o.rgb*a+vec3(a*a*.35),a);}")
        sized = false
    }

    override fun onSurfaceChanged(gl: GL10?, ww: Int, hh: Int) { w = ww; h = hh; GLES20.glViewport(0, 0, w, h); sized = false }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0.04f, 0.05f, 0.05f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        if (demo) { drawDemo(); return }
        val s = session ?: return
        if (!running) return
        try {
            if (!sized) { s.setDisplayGeometry(0, w, h); s.setCameraTextureName(tex); sized = true; haveUv = false }
            val f = s.update()
            if (f.timestamp == 0L) return
            if (!haveUv || f.hasDisplayGeometryChanged()) {
                quad.position(0); uv.position(0)
                f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv)
                haveUv = true
            }
            GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(pBack)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(EXT, tex)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pBack, "d"), layer.dim)
            attr(pBack, "p", 2, 0, quad); attr(pBack, "t", 2, 0, uv)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            val cam = f.camera
            if (cam.trackingState != TrackingState.TRACKING) { state = ArState.SEARCHING; return }
            state = ArState.TRACKING
            val t = (System.nanoTime() - t0) / 1e9f
            layer.sample(f.androidSensorPose, cam.pose, t)
            cam.getViewMatrix(mv, 0); cam.getProjectionMatrix(pr, 0, 0.03f, 60f)
            drawLayer(cam.pose.translation, t)
        } catch (e: Exception) { Log.w("SENSE", "ar frame: $e") }
    }

    private fun drawLayer(eye: FloatArray, t: Float) {
        sprites.clear(); strips.clear()
        layer.draw(sprites, strips, eye, t)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, if (layer.additive) GLES20.GL_ONE else GLES20.GL_ONE_MINUS_SRC_ALPHA)
        draw(pStrip, strips, GLES20.GL_TRIANGLES)
        draw(pSprite, sprites, GLES20.GL_POINTS)
    }

    private var fed = false
    private fun drawDemo() {
        val t = (System.nanoTime() - t0) / 1e9f
        if (!fed) { fed = true; layer.demo() }
        val room = if (layer.additive) 0.45f else 2.6f
        val eye = floatArrayOf(room * 0.35f, room * 0.3f, room)
        android.opengl.Matrix.setLookAtM(mv, 0, eye[0], eye[1], eye[2], 0f, 0f, 0f, 0f, 1f, 0f)
        android.opengl.Matrix.perspectiveM(pr, 0, 65f, w.toFloat() / h, 0.03f, 60f)
        drawLayer(eye, t)
    }

    private fun draw(p: Int, m: Mesh, kind: Int) {
        if (m.count == 0) return
        if (vb.capacity() < m.n) vb = buf(FloatArray(m.a.size))
        vb.clear(); vb.put(m.a, 0, m.n)
        GLES20.glUseProgram(p)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "v"), 1, false, mv, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p, "q"), 1, false, pr, 0)
        val k = GLES20.glGetUniformLocation(p, "k")
        if (k >= 0) GLES20.glUniform1f(k, h * pr[5] / 2)
        attr(p, "p", 4, 0, vb, 32); attr(p, "c", 4, 4, vb, 32)
        GLES20.glDrawArrays(kind, 0, m.count)
    }

    private fun attr(p: Int, name: String, size: Int, off: Int, b: FloatBuffer, stride: Int = 0) {
        val l = GLES20.glGetAttribLocation(p, name)
        b.position(off)
        GLES20.glVertexAttribPointer(l, size, GLES20.GL_FLOAT, false, stride, b)
        GLES20.glEnableVertexAttribArray(l)
    }

    private fun program(vs: String, fs: String): Int {
        val p = GLES20.glCreateProgram()
        for ((t, src) in listOf(GLES20.GL_VERTEX_SHADER to vs, GLES20.GL_FRAGMENT_SHADER to fs)) {
            val s = GLES20.glCreateShader(t)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) Log.e("SENSE", "shader: " + GLES20.glGetShaderInfoLog(s))
            GLES20.glAttachShader(p, s)
        }
        GLES20.glLinkProgram(p)
        return p
    }

    companion object {
        private const val EXT = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        fun buf(f: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(f.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(f); position(0) }

        /** Adds a glowing ribbon from a to b that always faces the camera. */
        fun ribbon(m: Mesh, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cam: FloatArray, w: Float, c: FloatArray, a0: Float, a1: Float) {
            val dx = bx - ax; val dy = by - ay; val dz = bz - az
            val ex = cam[0] - ax; val ey = cam[1] - ay; val ez = cam[2] - az
            var sx = dy * ez - dz * ey; var sy = dz * ex - dx * ez; var sz = dx * ey - dy * ex
            val l = max(sqrt(sx * sx + sy * sy + sz * sz), 1e-7f)
            sx *= w / l; sy *= w / l; sz *= w / l
            fun p(x: Float, y: Float, z: Float, s: Float, a: Float) = m.put(x + sx * s, y + sy * s, z + sz * s, s, c[0], c[1], c[2], a)
            p(ax, ay, az, -1f, a0); p(ax, ay, az, 1f, a0); p(bx, by, bz, -1f, a1)
            p(bx, by, bz, -1f, a1); p(ax, ay, az, 1f, a0); p(bx, by, bz, 1f, a1)
        }
    }
}
