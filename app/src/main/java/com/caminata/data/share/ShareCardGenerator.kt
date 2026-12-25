package com.caminata.data.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import com.caminata.domain.gpx.GpxCodec
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.telemetry.TelemetryFormatter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Generates shareable offline GPX files and 1080x1350 PNG summary cards (for WhatsApp, etc.)
 * inside `cacheDir/shared/`, exposed safely via FileProvider.
 */
@Singleton
class ShareCardGenerator @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val sharedDir: File
        get() = File(context.cacheDir, "shared").apply { mkdirs() }

    fun getShareUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun writeGpxFile(detail: WalkSessionDetail): Result<File> = runCatching {
        val validGeoCount = detail.trackPoints.count {
            !it.rejectedOutlier && it.lat != null && it.lon != null
        }
        require(validGeoCount >= 2) {
            "Esta sesión no tiene suficientes coordenadas GPS para exportar GPX."
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(detail.session.startTimeMs))
        val target = File(sharedDir, "caminata_$stamp.gpx")
        target.writeText(GpxCodec.exportToGpx(detail), Charsets.UTF_8)
        target
    }

    fun generateSummaryCardFile(detail: WalkSessionDetail): Result<File> = runCatching {
        val width = 1080
        val height = 1350
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Forest-green gradient background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                Color.parseColor("#112615"),
                Color.parseColor("#0B130D"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // Brand header
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A5D6A7")
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("CAMINATA", 72f, 108f, brandPaint)

        val dateStr = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale("es", "ES"))
            .format(Date(detail.session.startTimeMs))
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(detail.session.mode.displayName, 72f, 176f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C8D6C9")
            textSize = 32f
        }
        canvas.drawText(dateStr, 72f, 224f, subPaint)

        // Route card box
        val routeRect = RectF(72f, 272f, width - 72f, 820f)
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#17241A")
        }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2E4A33")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(routeRect, 36f, 36f, cardPaint)
        canvas.drawRoundRect(routeRect, 36f, 36f, cardBorder)
        drawRoutePolyline(canvas, routeRect, detail)

        // Metrics grid
        val distKm = "${TelemetryFormatter.formatDistanceKm(detail.session.totalDistanceM)} km"
        val timeText = TelemetryFormatter.formatDuration(detail.session.movingDurationSec)
        val paceText = "${TelemetryFormatter.formatPace(detail.session.avgPaceSecPerKm)} /km"
        val elevText = "+${detail.session.elevationGainM.toInt()} m"
        val cadenceText = if (detail.session.avgCadenceSpm > 0f) {
            "${detail.session.avgCadenceSpm.toInt()} spm"
        } else {
            "--"
        }

        drawMetricCell(canvas, 72f, 920f, "DISTANCIA", distKm, true)
        drawMetricCell(canvas, 560f, 920f, "TIEMPO", timeText, true)
        drawMetricCell(canvas, 72f, 1100f, "RITMO MEDIO", paceText, false)
        drawMetricCell(canvas, 420f, 1100f, "DESNIVEL +", elevText, false)
        drawMetricCell(canvas, 740f, 1100f, "CADENCIA", cadenceText, false)

        // Footer
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7D9480")
            textSize = 26f
        }
        canvas.drawText("100% local-first · Apache 2.0", 72f, 1280f, footerPaint)

        val target = File(sharedDir, "caminata_resumen.png")
        FileOutputStream(target).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bitmap.recycle()
        target
    }

    private fun drawRoutePolyline(canvas: Canvas, rect: RectF, detail: WalkSessionDetail) {
        val validPoints = detail.trackPoints.filter { !it.rejectedOutlier }
        val geoPoints = validPoints.filter { it.lat != null && it.lon != null }
        val rawXY: List<Pair<Double, Double>> = if (geoPoints.size >= 2) {
            val midLat = geoPoints.map { it.lat!! }.average()
            val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(1e-6)
            geoPoints.map { (it.lon!! * cosLat) to it.lat!! }
        } else if (validPoints.size >= 2) {
            validPoints.map { it.relXM.toDouble() to it.relYM.toDouble() }
        } else {
            emptyList()
        }

        if (rawXY.size < 2) {
            val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8CA690")
                textSize = 34f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("Sesión registrada en Caminata", rect.centerX(), rect.centerY(), emptyPaint)
            return
        }

        val minX = rawXY.minOf { it.first }
        val maxX = rawXY.maxOf { it.first }
        val minY = rawXY.minOf { it.second }
        val maxY = rawXY.maxOf { it.second }
        val spanX = max(1e-6, maxX - minX)
        val spanY = max(1e-6, maxY - minY)

        val pad = 76f
        val availW = rect.width() - pad * 2f
        val availH = rect.height() - pad * 2f
        val scale = min(availW / spanX, availH / spanY)
        val drawW = (spanX * scale).toFloat()
        val drawH = (spanY * scale).toFloat()
        val offsetX = rect.left + pad + (availW - drawW) / 2f
        val offsetY = rect.top + pad + (availH - drawH) / 2f

        val path = Path()
        var firstX = 0f
        var firstY = 0f
        var lastX = 0f
        var lastY = 0f

        rawXY.forEachIndexed { idx, (x, y) ->
            val sx = offsetX + ((x - minX) * scale).toFloat()
            val sy = offsetY + drawH - ((y - minY) * scale).toFloat()
            if (idx == 0) {
                path.moveTo(sx, sy)
                firstX = sx
                firstY = sy
            } else {
                path.lineTo(sx, sy)
            }
            lastX = sx
            lastY = sy
        }

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4481C784")
            style = Paint.Style.STROKE
            strokeWidth = 24f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#81C784")
            style = Paint.Style.STROKE
            strokeWidth = 10f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, linePaint)

        val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        val startPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4CAF50") }
        val endPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF7043") }
        canvas.drawCircle(firstX, firstY, 15f, startPaint)
        canvas.drawCircle(firstX, firstY, 15f, whiteStroke)
        canvas.drawCircle(lastX, lastY, 16f, endPaint)
        canvas.drawCircle(lastX, lastY, 16f, whiteStroke)
    }

    private fun drawMetricCell(
        canvas: Canvas,
        x: Float,
        y: Float,
        label: String,
        value: String,
        large: Boolean
    ) {
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#90A993")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (large) 76f else 50f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(label, x, y, labelPaint)
        canvas.drawText(value, x, y + (if (large) 82f else 60f), valuePaint)
    }
}
