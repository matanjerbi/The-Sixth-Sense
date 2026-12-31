package com.matan.sixthsense.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

val Ink = Color(0xFF0B0D0C)
val Paper = Color(0xFFF2EFE6)
val Muted = Color(0xFFB9B8AF)
val Panel = Color(0xD90B0D0C)

enum class Sense(val label: String, val color: Color) {
    MOTION("תנועה", Color(0xFFFF6B5A)),
    MAGNET("מגנטי", Color(0xFFFFB020)),
    WIFI("Wi-Fi", Color(0xFF45DE96)),
    SOUND("צליל", Color(0xFF5CC8FF)),
    SKY("לוויינים", Color(0xFFE9E3FF)),
}

@Composable
fun T(s: String, size: TextUnit = 15.sp, color: Color = Paper, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start, lines: Int = Int.MAX_VALUE) =
    BasicText(s, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align, lineHeight = size * 1.35f,
        textDirection = TextDirection.ContentOrRtl, fontFeatureSettings = "tnum"), maxLines = lines)

/** The five layers, always under the thumb. */
@Composable
fun Dial(sel: Sense, modifier: Modifier, pick: (Sense) -> Unit) = Row(
    modifier.padding(horizontal = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Panel).padding(6.dp),
) {
    for (s in Sense.values()) {
        val on = s == sel
        val bg by animateColorAsState(if (on) s.color else Color.Transparent, label = "bg")
        val fg = if (on) Ink else Paper
        Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(bg).selectable(on, role = Role.Tab) { pick(s) }.padding(vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(24.dp)) { glyph(s, fg) }
            Spacer(Modifier.height(3.dp))
            T(s.label, 12.sp, fg, if (on) FontWeight.Bold else FontWeight.Medium, lines = 1)
        }
    }
}

private fun DrawScope.glyph(s: Sense, c: Color) {
    val w = size.width; val st = Stroke(w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(vararg p: Float) = drawPath(Path().apply { moveTo(p[0] * w, p[1] * w); for (i in 2 until p.size step 2) lineTo(p[i] * w, p[i + 1] * w) }, c, style = st)
    when (s) {
        Sense.MOTION -> line(.04f, .55f, .26f, .55f, .38f, .2f, .55f, .85f, .68f, .42f, .76f, .55f, .96f, .55f)
        Sense.MAGNET -> {
            drawArc(c, 180f, 180f, false, Offset(w * .18f, w * .08f), Size(w * .64f, w * .64f), style = st)
            line(.18f, .4f, .18f, .88f); line(.82f, .4f, .82f, .88f); line(.06f, .7f, .3f, .7f); line(.7f, .7f, .94f, .7f)
        }
        Sense.WIFI -> {
            for (r in listOf(.46f, .28f)) drawArc(c, 225f, 90f, false, Offset(w * (.5f - r), w * (.78f - r)), Size(w * 2 * r, w * 2 * r), style = st)
            drawArc(c, 225f, 90f, false, Offset(w * -.13f, w * .15f), Size(w * 1.26f, w * 1.26f), style = st)
            drawCircle(c, w * .075f, Offset(w * .5f, w * .8f))
        }
        Sense.SOUND -> for ((i, h) in listOf(.25f, .6f, .9f, .45f, .7f).withIndex()) { val x = .1f + i * .2f; line(x, .5f - h / 2, x, .5f + h / 2) }
        Sense.SKY -> {
            drawCircle(c, w * .15f, center, style = st)
            line(.04f, .38f, .04f, .62f, .26f, .62f, .26f, .38f, .04f, .38f); line(.74f, .38f, .74f, .62f, .96f, .62f, .96f, .38f, .74f, .38f)
            line(.5f, .35f, .5f, .1f)
        }
    }
}

@Composable
fun Chip(text: String, on: Boolean, color: Color, modifier: Modifier = Modifier, click: () -> Unit) = Box(
    modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) color else Color(0x33F2EFE6)).clickable(role = Role.Button, onClick = click).padding(horizontal = 15.dp),
    contentAlignment = Alignment.Center,
) { T(text, 14.sp, if (on) Ink else Paper, FontWeight.Medium, lines = 1) }

/** Main reading at the top: one large value with a plain explanation. */
@Composable
fun BoxScope.Readout(value: String, unit: String, note: String, color: Color) = Column(
    Modifier.align(Alignment.TopStart).fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Color(0xCC0B0D0C), Color(0x990B0D0C), Color.Transparent)))
        .statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 34.dp),
) {
    if (value.isNotEmpty()) Row(verticalAlignment = Alignment.Bottom) {
        T(value, 40.sp, color, FontWeight.Bold, lines = 1)
        if (unit.isNotEmpty()) T(unit, 17.sp, Paper, FontWeight.Medium, Modifier.padding(start = 8.dp, bottom = 8.dp), lines = 1)
    }
    if (note.isNotEmpty()) T(note, 15.sp, Paper)
}

/** Controls that belong to the current layer, just above the dial. */
@Composable
fun BoxScope.Deck(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 92.dp).fillMaxWidth()
        .clip(RoundedCornerShape(22.dp)).background(Panel).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable
fun BoxScope.Hint(text: String, action: String? = null, color: Color = Paper, click: () -> Unit = {}) = Column(
    Modifier.align(Alignment.Center).padding(28.dp).clip(RoundedCornerShape(22.dp)).background(Panel).padding(20.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    T(text, 16.sp, align = TextAlign.Center)
    if (action != null) Chip(action, true, color, click = click)
}

@Composable
fun BoxScope.Blocked(s: Sense, missing: List<String>, click: () -> Unit) {
    val what = missing.map { when { it.endsWith("CAMERA") -> "למצלמה"; it.endsWith("AUDIO") -> "למיקרופון"; else -> "למיקום מדויק" } }.joinToString(" ו")
    val why = if (s == Sense.WIFI && missing.any { it.contains("LOCATION") }) " אנדרואיד מחייב הרשאת מיקום כדי לקרוא את עוצמת ה־Wi-Fi." else ""
    Hint("שכבת ${s.label} צריכה גישה $what.$why", "אפשר גישה", s.color, click)
}

/** Recomposes a drawing on every display frame. */
@Composable
fun frameClock(): State<Long> = produceState(0L) { while (true) withFrameNanos { value = it } }

/** Recomposes text a few times a second. */
@Composable
fun slowClock(ms: Long = 200): State<Long> = produceState(0L) { while (true) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(ms) } }

@Composable
fun Slide(value: Float, color: Color, modifier: Modifier = Modifier, set: (Float) -> Unit) =
    androidx.compose.material3.Slider(value, set, modifier, colors = androidx.compose.material3.SliderDefaults.colors(
        thumbColor = color, activeTrackColor = color, inactiveTrackColor = Color(0x44F2EFE6)))
