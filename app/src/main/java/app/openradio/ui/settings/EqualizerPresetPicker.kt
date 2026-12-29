package app.openradio.ui.settings

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.domain.EqPreset
import app.openradio.ui.labelRes
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.tabular
import kotlin.math.abs

private val EQ_BAND_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6k", "14k")

@Composable
internal fun EqualizerPresetPicker(preset: EqPreset, onSelect: (EqPreset) -> Unit) {
    val presets = EqPreset.entries
    val haptics = LocalHapticFeedback.current
    val select = rememberUpdatedState<(Int) -> Unit> { delta ->
        presets.getOrNull(preset.ordinal + delta)?.let { next ->
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onSelect(next)
        }
    }

    Column(
        Modifier.fillMaxWidth().pointerInput(Unit) {
            var dragDistance = 0f
            detectHorizontalDragGestures(
                onDragStart = { dragDistance = 0f },
                onDragEnd = {
                    if (abs(dragDistance) >= 36.dp.toPx()) {
                        select.value(if (dragDistance < 0f) 1 else -1)
                    }
                },
                onHorizontalDrag = { _, distance -> dragDistance += distance },
            )
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.eq_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.eq_swipe_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        EqualizerCurve(preset)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            EQ_BAND_LABELS.forEach { hz ->
                Text(
                    hz,
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { select.value(-1) }, enabled = preset.ordinal > 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.eq_previous_desc))
            }
            Text(
                stringResource(preset.labelRes()),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            IconButton(onClick = { select.value(1) }, enabled = preset.ordinal < presets.lastIndex) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.eq_next_desc))
            }
        }
    }
}

@Composable
private fun EqualizerCurve(preset: EqPreset) {
    val transition = updateTransition(preset, label = "Equalizer curve")
    val gains = preset.bandGainsMb.indices.map { index ->
        transition.animateFloat(label = "EQ band") { it.bandGainsMb[index].toFloat() }
    }
    val accent = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val curveDesc = stringResource(R.string.eq_curve_desc)

    Canvas(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .height(140.dp)
            .neuInset(RoundedCornerShape(18.dp), depth = 3.dp)
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .semantics { contentDescription = curveDesc },
    ) {
        val center = size.height / 2
        val points = gains.mapIndexed { index, gain ->
            Offset(size.width * index / gains.lastIndex, center - gain.value / 600f * center)
        }
        drawLine(grid, Offset(0f, center), Offset(size.width, center), 1.dp.toPx())
        points.forEach { point ->
            drawLine(grid.copy(alpha = 0.35f), Offset(point.x, 0f), Offset(point.x, size.height), 1.dp.toPx())
        }
        val curve = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.zipWithNext { start, end ->
                val middle = (start.x + end.x) / 2
                cubicTo(middle, start.y, middle, end.y, end.x, end.y)
            }
        }
        val fillPath = Path().apply {
            addPath(curve)
            lineTo(points.last().x, size.height)
            lineTo(points.first().x, size.height)
            close()
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.26f), Color.Transparent),
                startY = 0f,
                endY = size.height,
            ),
        )
        drawPath(curve, accent, style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
        points.forEach {
            drawCircle(accent.copy(alpha = 0.22f), radius = 7.dp.toPx(), center = it)
            drawCircle(accent, radius = 3.2.dp.toPx(), center = it)
        }
    }
}
