package com.looomix.windgap.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.looomix.windgap.Phase
import kotlin.math.min

/** Card corner radius: 4dp, flat edges, one hairline — the desktop card, scaled. */
val CardShape = RoundedCornerShape(4.dp)

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(p.card)
            .border(1.dp, p.line, CardShape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 12.dp)
                    .background(p.accent),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = p.ink,
            )
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
fun KeyValue(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val p = LocalPalette.current
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = p.faint)
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = valueColor ?: p.ink,
            maxLines = 1,
        )
    }
}

/**
 * The connect control: a square with its corners cut, drawn rather than composed
 * from shapes so the outline stays hairline-thin at any density. Idle it is an
 * outline on the card; connected it fills with the accent; connecting sweeps an
 * arc around the power glyph.
 */
@Composable
fun ConnectKey(
    phase: Phase,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    val connected = phase == Phase.UP
    val connecting = phase == Phase.CONNECTING

    val pulse by rememberInfiniteTransition(label = "key").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )

    Canvas(
        modifier
            .size(150.dp)
            .clickable(onClick = onClick),
    ) {
        val s = min(size.width, size.height)
        val left = (size.width - s) / 2f
        val top = (size.height - s) / 2f
        val cut = s * 0.16f
        val path = Path().apply {
            moveTo(left + cut, top)
            lineTo(left + s - cut, top)
            lineTo(left + s, top + cut)
            lineTo(left + s, top + s - cut)
            lineTo(left + s - cut, top + s)
            lineTo(left + cut, top + s)
            lineTo(left, top + s - cut)
            lineTo(left, top + cut)
            close()
        }

        drawPath(path, if (connected) p.accent else p.card)
        val stroke = when {
            connected -> p.accent
            connecting -> p.accent
            else -> lerp(p.line, p.accent, 0.30f)
        }
        drawPath(path, stroke, style = Stroke(width = 1.4.dp.toPx()))

        val glyph = if (connected) p.onAccent else p.accent
        val cx = left + s / 2f
        val cy = top + s / 2f
        val r = s * 0.17f
        val strokeW = s * 0.035f

        // Power: an arc with a gap at the top, and the stem through that gap.
        drawArc(
            color = glyph,
            startAngle = 145f,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(cx - r, cy - r),
            size = Size(r * 2, r * 2),
            style = Stroke(width = strokeW, cap = StrokeCap.Round),
        )
        drawLine(
            color = glyph,
            start = Offset(cx, cy - r * 1.45f),
            end = Offset(cx, cy - r * 0.15f),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )

        if (connecting) {
            drawArc(
                color = p.accent.copy(alpha = 0.55f),
                startAngle = -90f + pulse * 360f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(left + s * 0.08f, top + s * 0.08f),
                size = Size(s * 0.84f, s * 0.84f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

/** Two- or three-way selector. The selected cell fills with the accent tint. */
@Composable
fun Segmented(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(p.chip)
            .border(1.dp, p.line, RoundedCornerShape(3.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (on) p.accentSoft else Color.Transparent)
                    .clickable { onSelect(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = if (on) p.accent else p.chipText,
                )
            }
        }
    }
}

/** Tab strip with a 2dp accent underline, matching the desktop top nav. */
@Composable
fun TabBar(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        tabs.forEachIndexed { index, label ->
            val on = index == selected
            Column(
                Modifier.clickable { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = if (on) p.ink else p.faint,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
                Box(
                    Modifier
                        .height(2.dp)
                        .width(if (on) 22.dp else 0.dp)
                        .background(p.accent),
                )
            }
        }
    }
}

/**
 * The brand mark: a pine tile with the top-right corner stepped away and a
 * single wind stroke cut through it.
 *
 * The geometry is the same one tools/mklogo uses for logo.ico and the Android
 * launcher PNGs (unit square, corner radius 0.10, step at 0.78/0.18 and
 * 0.90/0.34, stroke 0.105 with round caps), so the header, the launcher icon,
 * and the exe icon are one drawing, not three lookalikes.
 */
@Composable
fun BrandMark(size: Int = 22, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Canvas(modifier.size(size.dp)) {
        val s = this.size.minDimension
        val r = s * 0.10f
        val path = Path().apply {
            moveTo(r, 0f)
            lineTo(s * 0.78f, 0f)
            lineTo(s * 0.78f, s * 0.18f)
            lineTo(s * 0.90f, s * 0.18f)
            lineTo(s * 0.90f, s * 0.34f)
            lineTo(s, s * 0.34f)
            lineTo(s, s - r)
            quadraticTo(s, s, s - r, s)
            lineTo(r, s)
            quadraticTo(0f, s, 0f, s - r)
            lineTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            close()
        }
        drawPath(path, p.accent)
        val stroke = Path().apply {
            moveTo(s * 0.18f, s * 0.70f)
            lineTo(s * 0.40f, s * 0.30f)
            lineTo(s * 0.56f, s * 0.56f)
            lineTo(s * 0.74f, s * 0.24f)
        }
        drawPath(
            path = stroke,
            color = p.card,
            style = Stroke(width = s * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = LocalPalette.current.faint,
        fontSize = 10.sp,
        modifier = modifier,
    )
}

/** A square-ish metric tile: label, big value, optional unit. */
@Composable
fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    val p = LocalPalette.current
    Column(
        modifier
            .clip(CardShape)
            .background(p.card)
            .border(1.dp, p.line, CardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = p.faint, fontSize = 10.sp)
        Spacer(Modifier.height(3.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            color = if (accent) p.accent else p.ink,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** Small outlined chip, used for transports and presets. */
@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Box(
        modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (on) p.accentSoft else Color.Transparent)
            .border(1.dp, if (on) p.accent else p.line, RoundedCornerShape(3.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
            color = if (on) p.accent else p.faint,
        )
    }
}

/**
 * The desktop's realtime traffic plot, redrawn for a phone: two series over a
 * fixed window, no axes text, one baseline. Values are bytes per second.
 */
@Composable
fun TrafficChart(
    rx: List<Float>,
    tx: List<Float>,
    peak: Float,
    modifier: Modifier = Modifier,
) {
    val p = LocalPalette.current
    Canvas(
        modifier
            .fillMaxWidth()
            .height(96.dp),
    ) {
        val w = size.width
        val h = size.height
        val ceiling = maxOf(peak, 1024f)
        // Three hairlines, like the desktop grid; the zero line is the strongest.
        repeat(3) { i ->
            val y = h * (i + 1) / 4f
            drawLine(
                color = p.line.copy(alpha = if (i == 2) 0.9f else 0.4f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1f,
            )
        }

        fun pathOf(series: List<Float>): Path {
            val path = Path()
            if (series.size < 2) return path
            val step = w / (series.size - 1).coerceAtLeast(1)
            series.forEachIndexed { i, v ->
                val x = i * step
                val y = h - (v / ceiling).coerceIn(0f, 1f) * h * 0.94f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            return path
        }

        drawPath(pathOf(tx), p.warn.copy(alpha = 0.75f), style = Stroke(width = 1.4.dp.toPx()))
        drawPath(pathOf(rx), p.accent, style = Stroke(width = 1.6.dp.toPx()))
    }
}

/** Row with a label, a hint and a switch; the switch is drawn to match the cards. */
@Composable
fun SwitchRow(
    label: String,
    hint: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) p.ink else p.faint,
            )
            if (hint != null) {
                Spacer(Modifier.height(2.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = p.faint)
            }
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .size(width = 40.dp, height = 22.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (checked) p.accent else p.chip)
                .border(1.dp, if (checked) p.accent else p.line, RoundedCornerShape(11.dp)),
        ) {
            Box(
                Modifier
                    .padding(2.dp)
                    .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                    .size(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (checked) p.onAccent else p.faint),
            )
        }
    }
}

/** Label + current value + tap target, for settings rows that open a dialog. */
@Composable
fun ValueRow(
    label: String,
    value: String,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = p.ink)
            if (hint != null) {
                Spacer(Modifier.height(2.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = p.faint)
            }
        }
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (onClick != null) p.accent else p.dim,
            maxLines = 1,
        )
    }
}

/** Outlined action used by the settings and about cards. */
@Composable
fun OutlineButton(label: String, warn: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier
            .clip(RoundedCornerShape(3.dp))
            .border(1.dp, if (warn) p.warn else p.line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = if (warn) p.warn else p.chipText,
        )
    }
}
