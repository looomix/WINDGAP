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

@Composable
fun BrandMark(size: Int = 22, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Canvas(modifier.size(size.dp)) {
        val s = this.size.minDimension
        val cut = s * 0.22f
        val path = Path().apply {
            moveTo(cut, 0f)
            lineTo(s - cut, 0f)
            lineTo(s, cut)
            lineTo(s, s - cut)
            lineTo(s - cut, s)
            lineTo(cut, s)
            lineTo(0f, s - cut)
            lineTo(0f, cut)
            close()
        }
        drawPath(path, p.accent)
        // Two wind strokes notched out of the block: the desktop mark, simplified
        // to what survives at 22dp.
        val w = s * 0.1f
        drawLine(
            color = p.card,
            start = Offset(s * 0.22f, s * 0.40f),
            end = Offset(s * 0.70f, s * 0.40f),
            strokeWidth = w,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = p.card,
            start = Offset(s * 0.32f, s * 0.62f),
            end = Offset(s * 0.78f, s * 0.62f),
            strokeWidth = w,
            cap = StrokeCap.Round,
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
