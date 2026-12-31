package com.matan.sixthsense.ui

import android.Manifest
import android.graphics.Paint
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.matan.sixthsense.*
import kotlin.math.*

/** Turns a direction in the sky into a point on the screen. */
class Projector {
    private val r = FloatArray(9)
    private var c = 1.0; private var s = 0.0
    var f = 1f; var cx = 0f; var cy = 0f
    var x = 0f; var y = 0f; var depth = 0.0

    fun set(rot: FloatArray, yawDeg: Float, w: Float, h: Float) {
        rot.copyInto(r)
        c = cos(Math.toRadians(yawDeg.toDouble())); s = sin(Math.toRadians(yawDeg.toDouble()))
        // The 4:3 picture is scaled until it covers the whole screen
        val long = max(h, w * 4 / 3)
        f = Lens.focalPerLongSide * long; cx = w / 2; cy = h / 2
    }

    /** True when the direction is in front of the camera; x and y are set either way. */
    fun at(e: Double, n: Double, u: Double): Boolean {
        // True north to the compass's own north
        val me = e * c - n * s; val mn = e * s + n * c
        val dx = r[0] * me + r[3] * mn + r[6] * u
        val dy = r[1] * me + r[4] * mn + r[7] * u
        depth = -(r[2] * me + r[5] * mn + r[8] * u)
        if (depth > 0.05) { x = cx + (f * dx / depth).toFloat(); y = cy - (f * dy / depth).toFloat(); return true }
        x = dx.toFloat(); y = -dy.toFloat()
        return false
    }
}

private val groupColor = mapOf(SatGroup.STATIONS to Color(0xFFFFC24A), SatGroup.BRIGHT to Color(0xFFF2EFE6), SatGroup.GPS to Color(0xFF6BE3A5), SatGroup.STARLINK to Color(0xFFA9A2FF))

@Composable
fun BoxScope.SkyScreen(a: MainActivity) {
    val c = Sense.SKY.color
    val sky = remember { SkyEngine(a.applicationContext) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) sky.start() else if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) sky.stop()
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); sky.stop() }
    }
    CameraBack(Modifier.fillMaxSize())
    var groups by remember { mutableStateOf(sky.groups) }
    var nudge by remember { mutableFloatStateOf(0f) }
    var selected by remember { mutableIntStateOf(ISS) }
    LaunchedEffect(selected) { sky.selected = selected }
    val proj = remember { Projector() }
    val clock = frameClock()
    val txt = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    val spots = remember { ArrayList<Triple<Float, Float, Int>>() }
    Canvas(Modifier.fillMaxSize()
        .pointerInput(Unit) { detectHorizontalDragGestures { _, d -> nudge += d / proj.f * 57.3f } }
        .pointerInput(Unit) {
            detectTapGestures { p ->
                spots.minByOrNull { hypot(it.first - p.x, it.second - p.y) }?.let { if (hypot(it.first - p.x, it.second - p.y) < 48.dp.toPx()) selected = it.third }
            }
        }) {
        clock.value
        drawRect(Ink.copy(alpha = .28f))
        val rot = a.sensors.rotation ?: return@Canvas
        proj.set(rot, -(sky.declination) + nudge, size.width, size.height)
        val nc = drawContext.canvas.nativeCanvas
        fun poly(pts: Sequence<Triple<Double, Double, Double>>, col: Color, w: Float, dash: Boolean = false) {
            val p = Path(); var open = false; var lx = 0f; var ly = 0f
            for ((e, n, u) in pts) {
                if (proj.at(e, n, u) && proj.depth > 0.12) {
                    if (open && hypot(proj.x - lx, proj.y - ly) < size.height) p.lineTo(proj.x, proj.y) else p.moveTo(proj.x, proj.y)
                    lx = proj.x; ly = proj.y; open = true
                } else open = false
            }
            drawPath(p, col, style = Stroke(w, pathEffect = if (dash) PathEffect.dashPathEffect(floatArrayOf(10f, 14f)) else null, join = StrokeJoin.Round))
        }
        // Horizon and height rings
        for (el in listOf(0, 30, 60)) {
            val k = cos(Math.toRadians(el.toDouble())); val up = sin(Math.toRadians(el.toDouble()))
            poly((0..72).asSequence().map { val z = Math.toRadians(it * 5.0); Triple(sin(z) * k, cos(z) * k, up) }, Paper.copy(alpha = if (el == 0) .55f else .18f), (if (el == 0) 2 else 1).dp.toPx(), el != 0)
        }
        txt.color = 0xFFF2EFE6.toInt(); txt.textSize = 15.sp.toPx(); txt.isFakeBoldText = true
        for ((i, s) in listOf("צפון", "מזרח", "דרום", "מערב").withIndex()) {
            val z = i * PI / 2
            if (proj.at(sin(z), cos(z), 0.0)) nc.drawText(s, proj.x, proj.y - 8.dp.toPx(), txt)
        }
        txt.isFakeBoldText = false
        // Path of the chosen satellite, ten minutes ahead
        poly(sky.track.asSequence().filter { it.u > 0 }.map { Triple(it.e, it.n, it.u) }, Color(0xFFFFC24A).copy(alpha = .75f), 2.dp.toPx())
        val now = System.currentTimeMillis()
        val list = sky.dots
        val many = list.size > 120
        val next = ArrayList<Triple<Float, Float, Int>>()
        var labels = 0
        for (d in list) {
            val k = ((now - d.t) / 1000.0).coerceIn(0.0, 2.5)
            val e = d.a.e + (d.b.e - d.a.e) * k; val n = d.a.n + (d.b.n - d.a.n) * k; val u = d.a.u + (d.b.u - d.a.u) * k
            if (!proj.at(e, n, u)) continue
            val x = proj.x; val y = proj.y
            if (x < -60 || y < -60 || x > size.width + 60 || y > size.height + 60) continue
            next.add(Triple(x, y, d.sat.id))
            val sel = d.sat.id == selected
            val star = d.sat.id == ISS || d.sat.id == TIANGONG
            val q = groupColor[d.group]!!
            val near = (1200 / d.a.range).toFloat().coerceIn(.35f, 1.3f)
            val rad = (if (star) 8f else if (d.group == SatGroup.STARLINK) 2.4f else 4f) * near.coerceAtLeast(.7f)
            val al = if (d.lit) 1f else .55f
            drawCircle(Brush.radialGradient(listOf(q.copy(alpha = .5f * al), Color.Transparent), Offset(x, y), rad.dp.toPx() * 3.2f), rad.dp.toPx() * 3.2f, Offset(x, y))
            drawCircle(q.copy(alpha = al), rad.dp.toPx(), Offset(x, y))
            if (sel) drawCircle(Color(0xFFFFC24A), 22.dp.toPx(), Offset(x, y), style = Stroke(2.dp.toPx()))
            if (sel || star || (!many && labels < 25)) {
                labels++
                txt.textSize = (if (sel || star) 15 else 11).sp.toPx(); txt.color = q.copy(alpha = max(al, .8f)).toArgb()
                nc.drawText(Orbits.title(d.sat), x, y + (if (sel) 40 else 20).dp.toPx(), txt)
            }
        }
        spots.clear(); spots.addAll(next)
        // Arrow towards the chosen satellite when it is outside the picture
        list.firstOrNull { it.sat.id == selected }?.let { d ->
            val inFront = proj.at(d.a.e, d.a.n, d.a.u)
            if (!inFront || proj.x !in 0f..size.width || proj.y !in 0f..size.height) {
                val dx = if (inFront) proj.x - proj.cx else proj.x; val dy = if (inFront) proj.y - proj.cy else proj.y
                val l = max(hypot(dx, dy), 1e-4f); val ux = dx / l; val uy = dy / l
                val m = min(size.width * .4f, size.height * .22f)
                val px = proj.cx + ux * m; val py = proj.cy + uy * m; val s = 15.dp.toPx()
                drawPath(Path().apply { moveTo(px + ux * s, py + uy * s); lineTo(px - ux * s - uy * s, py - uy * s + ux * s); lineTo(px - ux * s * .4f, py - uy * s * .4f); lineTo(px - ux * s + uy * s, py - uy * s - ux * s); close() }, Color(0xFFFFC24A))
            }
        }
    }
    val slow by slowClock(500)
    val dots = remember(slow) { sky.dots }
    val pick = dots.firstOrNull { it.sat.id == selected }
    val nextPass = remember(slow) { sky.issPasses.firstOrNull { it.endMs > System.currentTimeMillis() } }
    val nextSeen = remember(slow) { sky.issPasses.firstOrNull { it.visible && it.maxEl >= 15 && it.endMs > System.currentTimeMillis() } }
    Readout("${dots.size}", "לוויינים מעליך עכשיו",
        when {
            sky.loading -> "מוריד מסלולים מעודכנים…"
            sky.failed -> "לא הצלחתי להוריד מסלולים. צריך אינטרנט בפעם הראשונה."
            pick != null -> Orbits.title(pick.sat) + ": גובה ${pick.altKm.roundToInt()} ק״מ, מהירות ${(pick.speed * 3600).roundToInt().let { String.format(java.util.Locale.US, "%,d", it) }} קמ״ש" +
                if (sky.dark && pick.lit) ". מוארת בשמש, נסה לראות בעין!" else ""
            else -> "כוון למעלה וסובב סביבך. לחיצה על נקודה מציגה פרטים."
        }, c)
    var alerts by remember { mutableStateOf(Alerts.enabled(a)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) { alerts = true; Alerts.set(a, true) } }
    Deck {
        val g = sky.issGround
        T(when {
            nextPass == null -> if (g == null) "מחשב את המעבר הבא של תחנת החלל…" else "אין מעבר של תחנת החלל מעליך בשלושת הימים הקרובים."
            nextPass.startMs <= System.currentTimeMillis() -> "תחנת החלל עוברת מעליך ממש עכשיו"
            else -> "תחנת החלל מעליך: ${day(nextPass.startMs)}${clock(nextPass.startMs)}, מכיוון ${compassName(nextPass.startAz)}"
        }, 15.sp, Paper, FontWeight.Medium)
        T(if (nextSeen != null) "אפשר לראות בעין: ${day(nextSeen.startMs)}${clock(nextSeen.startMs)}, עד גובה ${nextSeen.maxEl.roundToInt()}°" else if (nextPass != null) "אין מעבר שרואים בעין בשלושת הימים הקרובים." else "", 14.sp, Muted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(if (alerts) "התראה פעילה" else "הזכר לי לצאת", alerts, Color(0xFFFFC24A)) {
                if (alerts) { alerts = false; Alerts.set(a, false) }
                else if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else { alerts = true; Alerts.set(a, true) }
            }
            for (s in SatGroup.values()) Chip(s.label, s in groups, groupColor[s]!!) {
                groups = if (s in groups) groups - s else groups + s
                sky.groups = groups
            }
        }
        T(if (sky.approximate) "המיקום משוער. אפשר גישה למיקום כדי לדייק." else if (nudge != 0f) "כוונת את המצפן ב־${abs(nudge).roundToInt()}°" else "המצפן סוטה? גרור את השמיים לצדדים.", 13.sp, Muted)
    }
}

private fun day(ms: Long): String {
    val z = java.time.ZoneId.systemDefault()
    val d = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(z), java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalDate())
    return when (d) { 0L -> "היום ב־"; 1L -> "מחר ב־"; else -> "בעוד $d ימים, ב־" }
}
