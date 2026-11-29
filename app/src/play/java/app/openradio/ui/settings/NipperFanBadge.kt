package app.openradio.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openradio.R
import app.openradio.ui.theme.LocalNeumorphicStyle

private val goldHighlights = listOf(Color(0xFFAA762B), Color(0xFFF8D678), Color(0xFFB57C30))

@Composable
internal fun NipperFanBadge(modifier: Modifier = Modifier) {
    val dark = LocalNeumorphicStyle.current.isDark
    val label = stringResource(R.string.supporter_badge)
    val frame = Brush.horizontalGradient(goldHighlights)
    val background = Brush.verticalGradient(
        if (dark) listOf(Color(0xFF34363A), Color(0xFF17181A))
        else listOf(Color(0xFFFFF9E8), Color(0xFFEFE0BC)),
    )

    Box(modifier.clearAndSetSemantics { contentDescription = label }) {
        Text(
            text = label.uppercase(),
            modifier = Modifier
                .padding(start = 10.dp, top = 10.dp)
                .background(background, CircleShape)
                .border(1.5.dp, frame, CircleShape)
                .padding(start = 23.dp, end = 13.dp, top = 6.dp, bottom = 6.dp),
            color = if (dark) Color(0xFFF4D27D) else Color(0xFF27211A),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp,
        )
        Canvas(Modifier.size(29.dp, 25.dp)) {
            scale(size.width / 29f, size.height / 25f, pivot = Offset.Zero) {
                val edge = if (dark) Color(0xFFF2CB6D) else Color(0xFF30271B)
                val crown = Path().apply {
                    moveTo(3.2f, 13.2f)
                    lineTo(11.5f, 14.7f)
                    lineTo(11.4f, 6.0f)
                    lineTo(19.0f, 10.7f)
                    lineTo(22.5f, 2.9f)
                    lineTo(27.4f, 14.9f)
                    quadraticTo(21.5f, 20.6f, 11.8f, 23.2f)
                    close()
                }
                drawPath(
                    crown,
                    Brush.linearGradient(goldHighlights, Offset(5f, 24f), Offset(25f, 3f)),
                )
                drawPath(crown, edge, style = Stroke(1.4f, join = StrokeJoin.Round))
                for (tip in listOf(Offset(3.2f, 13.2f), Offset(11.4f, 6f), Offset(22.5f, 2.9f))) {
                    drawCircle(Color(0xFFF0C254), radius = 1.65f, center = tip)
                    drawCircle(edge, radius = 1.65f, center = tip, style = Stroke(1.1f))
                }
            }
        }
    }
}
