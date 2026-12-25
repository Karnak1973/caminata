package com.caminata.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.caminata.domain.model.PdrPoint
import kotlin.math.max

/**
 * 2D relative metric canvas for GPS-free Pedestrian Dead Reckoning (PDR) sessions.
 * Renders an adaptive meter grid, north indicator, relative trajectory, and live heading pointer.
 */
@Composable
fun RelativePdrCanvas(
    points: List<PdrPoint>,
    headingDeg: Float,
    magneticInterference: Boolean,
    calibratedStrideM: Float?,
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val trackColor = MaterialTheme.colorScheme.primary
    val markerColor = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f

            // Adaptive grid scale so the entire PDR path fits comfortably with margin
            val maxExtentM = points.maxOfOrNull { max(kotlin.math.abs(it.relXM), kotlin.math.abs(it.relYM)) } ?: 10f
            val spanM = max(20f, maxExtentM * 2.6f)
            val pxPerMeter = (minOf(w, h) * 0.85f) / spanM

            val gridStepM = when {
                spanM <= 40f -> 5f
                spanM <= 120f -> 10f
                spanM <= 300f -> 25f
                else -> 50f
            }
            val gridStepPx = gridStepM * pxPerMeter
            var x = cx % gridStepPx
            while (x < w) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1.5f)
                x += gridStepPx
            }
            var y = cy % gridStepPx
            while (y < h) {
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
                y += gridStepPx
            }

            // Origin dot
            drawCircle(Color.Gray.copy(alpha = 0.5f), radius = 6f, center = Offset(cx, cy))

            // Relative path
            if (points.size >= 2) {
                val path = Path()
                points.forEachIndexed { idx, pt ->
                    val px = cx + pt.relXM * pxPerMeter
                    val py = cy - pt.relYM * pxPerMeter
                    if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(
                    path = path,
                    color = trackColor,
                    style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }

            // Current position & heading arrow
            val last = points.lastOrNull()
            val curX = cx + (last?.relXM ?: 0f) * pxPerMeter
            val curY = cy - (last?.relYM ?: 0f) * pxPerMeter
            rotate(degrees = headingDeg, pivot = Offset(curX, curY)) {
                val arrow = Path().apply {
                    moveTo(curX, curY - 22f)
                    lineTo(curX + 14f, curY + 14f)
                    lineTo(curX, curY + 6f)
                    lineTo(curX - 14f, curY + 14f)
                    close()
                }
                drawPath(arrow, color = markerColor)
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 60.dp, end = 12.dp)
        ) {
            Text(
                text = "N ↑ · ${headingDeg.toInt()}°",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (magneticInterference) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp)
        ) {
            val strideText = calibratedStrideM?.let { String.format("Zancada %.2f m", it) } ?: "Zancada base"
            val msg = if (magneticInterference) {
                "Interferencia magnética · Usando solo giroscopio · $strideText"
            } else {
                "Plano relativo PDR (Sin GPS) · $strideText"
            }
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = if (magneticInterference) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}
