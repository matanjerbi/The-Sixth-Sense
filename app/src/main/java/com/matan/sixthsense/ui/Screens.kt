package com.matan.sixthsense.ui

import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.matan.sixthsense.*
import com.matan.sixthsense.core.Magnifier
import java.util.Locale
import kotlin.math.max

@Composable
private fun OnLife(resume: () -> Unit, pause: () -> Unit, close: () -> Unit = {}) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) resume() else if (e == Lifecycle.Event.ON_PAUSE) pause()
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); pause(); close() }
    }
}

@Composable
fun BoxScope.MotionScreen(a: MainActivity) {
    val c = Sense.MOTION.color
    val eng = remember { MotionEngine(a.sensors) }
    var front by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(Magnifier.Mode.PULSE) }
    var gain by remember { mutableFloatStateOf(0.5f) }
    LaunchedEffect(mode) { eng.mode = mode }
    LaunchedEffect(gain) { eng.gain = 0.2f + gain * 1.8f }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(front) { val off = eng.bind(a, owner, front); onDispose { off() } }
    val clock = frameClock()
    val mat = remember { Matrix() }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val pulseMode = mode == Magnifier.Mode.PULSE
    Canvas(Modifier.fillMaxSize()) {
        clock.value
        eng.bitmap?.let { b ->
            val r = eng.rotation
            val rw = if (r % 180 == 0) b.width else b.height; val rh = if (r % 180 == 0) b.height else b.width
            val s = max(size.width / rw, size.height / rh)
            mat.reset()
            mat.postTranslate(-b.width / 2f, -b.height / 2f)
            mat.postRotate(r.toFloat())
            mat.postScale(if (eng.mirror) -s else s, s)
            mat.postTranslate(size.width / 2, size.height / 2)
            drawContext.canvas.nativeCanvas.drawBitmap(b, mat, paint)
        }
        if (pulseMode) drawOval(c.copy(alpha = .8f), Offset(size.width * .2f, size.height * .25f), Size(size.width * .6f, size.height * .36f),
            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 16f))))
    }
    val slow by slowClock()
    val shaky = remember(slow) { a.sensors.shake > 0.12f }
    val rate = remember(slow) { eng.rate }
    val sure = rate != null && rate.second > 0.45f
    val first = remember(slow) { eng.bitmap == null }
    Readout(if (pulseMode && sure && !shaky) "${rate!!.first}" else "", "פעימות בדקה, בערך",
        when {
            first -> "פותח את המצלמה…"
            shaky -> "הטלפון זז. השען אותו על משהו יציב והתמונה תתחיל להתעורר."
            pulseMode && sure -> "הצבע שמתחלף הוא הדם שזורם בעור. זה אפקט, לא מדידה רפואית."
            pulseMode -> "מלא את האליפסה בפנים באור טוב, בלי לזוז, כ־10 שניות."
            else -> "כוון לאדם שיושב בשקט, לכוס מים או לבניין. תזוזות זעירות מוגברות."
        }, c)
    Deck {
        if (pulseMode) Canvas(Modifier.fillMaxWidth().height(46.dp)) {
            clock.value
            val w = eng.wave
            if (w.size > 10) drawPath(Path().apply {
                for (i in w.indices) { val x = size.width * i / (w.size - 1); val y = size.height * (.5f - .45f * w[i]); if (i == 0) moveTo(x, y) else lineTo(x, y) }
            }, c, style = Stroke(2.5.dp.toPx(), join = StrokeJoin.Round))
            else drawLine(c.copy(alpha = .4f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("דופק", pulseMode, c) { mode = Magnifier.Mode.PULSE }
            Chip("נשימה ותזוזה", !pulseMode, c) { mode = Magnifier.Mode.MOTION }
            Spacer(Modifier.weight(1f))
            Chip(if (front) "מצלמה אחורית" else "סלפי", false, c) { eng.bitmap = null; front = !front }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("עוצמת הגברה", 14.sp, Muted); Slide(gain, c, Modifier.weight(1f).padding(start = 12.dp)) { gain = it }
        }
    }
}

/** Shared frame of both room layers: AR when possible, a gauge otherwise. */
@Composable
private fun BoxScope.ArFrame(a: MainActivity, layer: ArLayer, s: Sense): ArState {
    val stage = remember { ArStage(a, layer) }
    OnLife({ stage.start() }, { stage.pause() }, { stage.close() })
    val slow by slowClock()
    val st = remember(slow) { stage.state }
    if (st == ArState.UNSUPPORTED || st == ArState.NEEDS_INSTALL) CameraBack(Modifier.fillMaxSize())
    AndroidView({ stage.view }, Modifier.fillMaxSize().then(if (st == ArState.UNSUPPORTED || st == ArState.NEEDS_INSTALL) Modifier.size(1.dp) else Modifier))
    if (st == ArState.NEEDS_INSTALL) Hint("כדי לצייר בתוך החדר צריך את Google Play Services for AR, רכיב חינמי של גוגל.", "התקן", s.color) { stage.install() }
    return st
}

@Composable
fun BoxScope.MagnetScreen(a: MainActivity) {
    val c = Sense.MAGNET.color
    val layer = remember { MagnetLayer(a.sensors).also { it.zero() } }
    val st = ArFrame(a, layer, Sense.MAGNET)
    val slow by slowClock(80)
    val flat = st == ArState.UNSUPPORTED || st == ArState.NEEDS_INSTALL
    val hist = remember { FloatArray(160) }
    LaunchedEffect(slow) {
        if (flat) layer.sampleFlat()
        hist.copyInto(hist, 0, 1); hist[hist.size - 1] = layer.strength
    }
    val v = layer.strength
    if (!a.sensors.hasMagnet) { Hint("אין בטלפון הזה חיישן מגנטי."); return }
    Readout(if (layer.zeroing) "" else String.format(Locale.US, if (v < 100) "%.1f" else "%.0f", v), "מיקרוטסלה מעל הרקע",
        when {
            st == ArState.STARTING || st == ArState.SEARCHING -> "הזז את הטלפון לאט מצד לצד כדי שימפה את החדר."
            layer.zeroing -> "לומד את השדה הרגיל של החדר. החזק רחוק ממתכת."
            v > 300 -> "מגנט חזק ממש ליד."
            v > 40 -> "יש כאן מגנט או מתכת. הקף אותו לאט מכל הצדדים."
            v > 8 -> "משהו קרוב. התקרב לאט."
            flat -> "קרב את החלק העליון של הטלפון לרמקול, למגנט או לקיר."
            else -> "קרב את הטלפון לרמקול, למגנט או לקיר והזז אותו סביב. הקווים יצוירו באוויר."
        }, c)
    Deck {
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            slow
            val step = size.width / hist.size
            for (i in hist.indices) {
                val l = MagnetLayer.level(hist[i]); val q = MagnetLayer.colour(hist[i])
                val h = max(2.dp.toPx(), size.height * l)
                drawRect(Color(q[0], q[1], q[2]), Offset(i * step, size.height - h), Size(step * .7f, h))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip("אפס ונקה", false, c) { layer.zero() }
            Spacer(Modifier.weight(1f))
            T("שיא: " + String.format(Locale.US, "%.0f", layer.peak) + " מיקרוטסלה", 14.sp, Muted)
        }
    }
}

@Composable
fun BoxScope.WifiScreen(a: MainActivity) {
    val c = Sense.WIFI.color
    val layer = remember { WifiLayer(a) }
    val st = ArFrame(a, layer, Sense.WIFI)
    LaunchedEffect(Unit) { while (true) { layer.poll(); kotlinx.coroutines.delay(400) } }
    val slow by slowClock(300)
    val db = remember(slow) { layer.rssi }
    val col = db?.let { WifiLayer.colour(it.toFloat()) }?.let { Color(it[0], it[1], it[2]) } ?: Paper
    val hist = remember { mutableListOf<Int>() }
    LaunchedEffect(slow) { db?.let { hist.add(it); if (hist.size > 120) hist.removeAt(0) } }
    Readout(if (db == null) "" else WifiLayer.word(db), if (db == null) "" else "\u200E$db dBm",
        when {
            db == null -> "הטלפון לא מחובר ל־Wi-Fi. התחבר לרשת ואפשר להתחיל."
            st == ArState.STARTING || st == ArState.SEARCHING -> "הזז את הטלפון לאט מצד לצד כדי שימפה את החדר."
            st == ArState.TRACKING && layer.cells < 6 -> "לך לאט בבית. הערפל מצויר איפה שעברת."
            st == ArState.TRACKING -> "${layer.cells} נקודות נמדדו"
            else -> "לך בבית וראה איך העוצמה משתנה."
        }, col)
    Deck {
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            slow
            val step = size.width / 120
            for ((i, d) in hist.withIndex()) {
                val q = WifiLayer.colour(d.toFloat()); val h = max(3.dp.toPx(), size.height * WifiLayer.quality(d.toFloat()))
                drawRect(Color(q[0], q[1], q[2]), Offset(i * step, size.height - h), Size(step * .75f, h))
            }
        }
        if (db != null) T(listOfNotNull(layer.ssid.ifEmpty { null }, if (layer.ghz > 0) String.format(Locale.US, "%.1f GHz", layer.ghz) else null,
            if (layer.linkMbps > 0) "${layer.linkMbps} Mbps" else null).joinToString("  ·  "), 14.sp, Muted, lines = 1)
        if (st == ArState.TRACKING && layer.cells >= 4) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(String.format(Locale.US, "הכי חזק: %.1f מ׳ ממך", layer.bestDistance), 14.sp, Paper, FontWeight.Medium)
                T(String.format(Locale.US, "הכי חלש: %.1f מ׳ ממך", layer.worstDistance), 14.sp, Muted)
            }
            Chip("נקה מפה", false, c) { layer.clear() }
        }
    }
}

@Composable
fun BoxScope.SoundScreen(a: MainActivity) {
    val c = Sense.SOUND.color
    val eng = remember { SoundEngine() }
    OnLife({ eng.start() }, { eng.stop() })
    CameraBack(Modifier.fillMaxSize())
    val clock = frameClock()
    val mat = remember { Matrix() }
    val img = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val txt = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2EFE6.toInt(); textAlign = Paint.Align.CENTER } }
    Canvas(Modifier.fillMaxSize()) {
        clock.value
        drawRect(Ink.copy(alpha = .45f))
        val w = size.width
        val front = size.height * .70f; val back = size.height * .34f
        val inset = w * .30f
        // The past recedes into the distance like a road
        mat.setPolyToPoly(floatArrayOf(0f, 0f, SoundEngine.COLS.toFloat(), 0f, SoundEngine.COLS.toFloat(), SoundEngine.ROWS.toFloat(), 0f, SoundEngine.ROWS.toFloat()), 0,
            floatArrayOf(0f, front, w, front, w - inset, back, inset, back), 0, 4)
        synchronized(eng.image) { drawContext.canvas.nativeCanvas.drawBitmap(eng.image, mat, img) }
        val high = 15000f / 24000 * w
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, c.copy(alpha = .16f)), front - size.height * .3f, front), Offset(high, front - size.height * .3f), Size(w - high, size.height * .3f))
        fun curve(v: FloatArray) = Path().apply {
            for (i in v.indices) { val x = w * i / (v.size - 1); val y = front - v[i] * size.height * .27f; if (i == 0) moveTo(x, y) else lineTo(x, y) }
        }
        drawPath(curve(eng.hold), Paper.copy(alpha = .35f), style = Stroke(1.dp.toPx()))
        val now = curve(eng.now)
        drawPath(now, c.copy(alpha = .28f), style = Stroke(9.dp.toPx(), join = StrokeJoin.Round))
        drawPath(now, Color.White, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        txt.textSize = 12.sp.toPx()
        val nc = drawContext.canvas.nativeCanvas
        for (k in listOf(4, 8, 12, 16, 20)) nc.drawText("${k}k", w * k / 24f, front + 18.dp.toPx(), txt)
        if (eng.highHz > 0) {
            val x = w * eng.highHz / 24000f
            drawLine(c, Offset(x, front), Offset(x, front - size.height * .3f), 2.dp.toPx())
        }
    }
    val slow by slowClock(150)
    val hz = remember(slow) { eng.peakHz }; val hi = remember(slow) { eng.highHz }
    if (eng.failed) Hint("המיקרופון תפוס כרגע. סגור שיחה או הקלטה ונסה שוב.", "נסה שוב", c) { eng.start() }
    val show = if (hi > 0) hi else hz
    Readout(if (show > 0) "\u2066" + (if (show >= 1000) String.format(Locale.US, "%.2f kHz", show / 1000f) else "$show Hz") + "\u2069" else "", "",
        when {
            hi >= 17000 -> "צפצוף שרוב המבוגרים כבר לא שומעים."
            hi > 0 -> "צפצוף גבוה מאוד, קרוב לגבול השמיעה."
            hz > 0 -> "התדר החזק ביותר עכשיו."
            else -> "שקט יחסית. נסה לשרוק, או להתקרב למטען, למסך או לטלוויזיה."
        }, c)
    Deck { T("האזור המואר מימין, מעל 15 קילוהרץ, הוא הצלילים שמפסיקים לשמוע עם הגיל.", 14.sp, Muted) }
}
