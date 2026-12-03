package io.github.hyperisland.pet

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.sin

internal data class DenSky(val top: Color, val horizon: Color, val hills: Color, val night: Float)

private val midnight = DenSky(Color(0xff19223f), Color(0xff516083), Color(0xff303d59), 1f)
private val morning = DenSky(Color(0xff748fb9), Color(0xffffc29e), Color(0xff758575), 0f)
private val daylight = DenSky(Color(0xff72b4e0), Color(0xffe5f4ed), Color(0xff719888), 0f)
private val sunset = DenSky(Color(0xff786f9d), Color(0xffffad89), Color(0xff635d78), 0.15f)
private val skyByHour = listOf(
    0 to midnight,
    5 to midnight,
    7 to morning,
    10 to daylight,
    16 to daylight,
    19 to sunset,
    21 to midnight,
    24 to midnight,
)

internal fun denSkyAt(minuteOfDay: Int): DenSky {
    val hour = minuteOfDay.mod(1_440) / 60f
    val upper = skyByHour.indexOfFirst { it.first > hour }
    val (before, start) = skyByHour[upper - 1]
    val (after, end) = skyByHour[upper]
    val fraction = (hour - before) / (after - before)
    return DenSky(
        lerp(start.top, end.top, fraction),
        lerp(start.horizon, end.horizon, fraction),
        lerp(start.hills, end.hills, fraction),
        start.night + (end.night - start.night) * fraction,
    )
}

internal fun DrawScope.drawDenWindow(frame: Offset, windowSize: Size, sky: DenSky, minuteOfDay: Int, darkRoom: Boolean) {
    val trim = if (darkRoom) Color(0xffc69894) else Color(0xfffff4e6)
    val sill = if (darkRoom) Color(0xffa77979) else Color(0xffe9c5ae)
    val corner = CornerRadius(12.dp.toPx())
    val inset = 4.dp.toPx()
    drawRoundRect(Color(0xff392b36).copy(alpha = 0.20f), frame + Offset(0f, 3.dp.toPx()), windowSize, corner)
    drawRoundRect(trim, frame, windowSize, corner)

    val pane = Size(windowSize.width - 2 * inset, windowSize.height - 2 * inset)
    if (pane.width <= 0f || pane.height <= 0f) return
    translate(frame.x + inset, frame.y + inset) {
        val clip = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, pane), CornerRadius(8.dp.toPx()))) }
        clipPath(clip) { drawDenLandscape(pane, sky, minuteOfDay) }
        drawLine(trim, Offset(pane.width * 0.5f, 0f), Offset(pane.width * 0.5f, pane.height), 2.dp.toPx())
        drawLine(trim, Offset(0f, pane.height * 0.65f), Offset(pane.width, pane.height * 0.65f), 2.dp.toPx())
    }
    drawRoundRect(
        Brush.verticalGradient(
            listOf(trim, sill), startY = frame.y + windowSize.height - inset, endY = frame.y + windowSize.height + inset,
        ),
        frame + Offset(-inset, windowSize.height - inset),
        Size(windowSize.width + 2 * inset, inset * 1.8f),
        CornerRadius(4.dp.toPx()),
    )
}

private val stars = listOf(
    Offset(0.10f, 0.17f), Offset(0.21f, 0.39f), Offset(0.32f, 0.12f), Offset(0.44f, 0.31f),
    Offset(0.58f, 0.16f), Offset(0.78f, 0.14f), Offset(0.91f, 0.28f), Offset(0.86f, 0.51f),
)

private fun DrawScope.drawDenLandscape(pane: Size, sky: DenSky, minuteOfDay: Int) {
    fun point(x: Float, y: Float) = Offset(x * pane.width, y * pane.height)
    drawRect(Brush.verticalGradient(listOf(sky.top, sky.horizon), endY = pane.height * 0.86f), size = pane)
    val hour = minuteOfDay / 60f
    val sunProgress = ((hour - 5.5f) / 14.5f).coerceIn(0f, 1f)
    val sunHeight = sin(sunProgress * Math.PI).toFloat()
    val sunAlpha = ((1f - sky.night) * sunHeight * 4f).coerceIn(0f, 1f)
    if (sunAlpha > 0f) {
        val sun = point(0.14f + sunProgress * 0.72f, 0.72f - 0.48f * sunHeight)
        drawCircle(Color(0xffffe9b6).copy(alpha = sunAlpha * 0.24f), pane.height * 0.16f, sun)
        drawCircle(Color(0xffffefb8).copy(alpha = sunAlpha), pane.height * 0.085f, sun)
        val cloud = Color(0xfffff4ec).copy(alpha = 0.56f * (1f - sky.night))
        drawOval(cloud, point(0.07f, 0.35f), Size(pane.width * 0.22f, pane.height * 0.057f))
        drawOval(cloud.copy(alpha = cloud.alpha * 0.7f), point(0.66f, 0.46f), Size(pane.width * 0.28f, pane.height * 0.045f))
    }
    if (sky.night > 0.2f) {
        val alpha = ((sky.night - 0.2f) / 0.8f).coerceIn(0f, 1f)
        stars.forEachIndexed { index, star ->
            drawCircle(Color(0xfffff4d5).copy(alpha = alpha * 0.85f),
                if (index % 3 == 0) 0.95.dp.toPx() else 0.58.dp.toPx(), point(star.x, star.y))
        }
        val moon = point(0.71f, 0.31f)
        drawCircle(Color(0xffffeac3).copy(alpha = 0.16f * alpha), pane.height * 0.15f, moon)
        drawCircle(Color(0xffffeac3).copy(alpha = alpha), pane.height * 0.079f, moon)
    }

    val farHill = Path().apply {
        moveTo(0f, pane.height * 0.73f)
        cubicTo(pane.width * 0.17f, pane.height * 0.61f, pane.width * 0.37f, pane.height * 0.62f,
            pane.width * 0.58f, pane.height * 0.76f)
        cubicTo(pane.width * 0.74f, pane.height * 0.83f, pane.width * 0.91f, pane.height * 0.58f,
            pane.width, pane.height * 0.65f)
        lineTo(pane.width, pane.height)
        lineTo(0f, pane.height)
        close()
    }
    drawPath(farHill, lerp(sky.hills, sky.horizon, 0.40f))
    val nearHill = Path().apply {
        moveTo(0f, pane.height * 0.88f)
        cubicTo(pane.width * 0.24f, pane.height * 0.94f, pane.width * 0.61f, pane.height * 0.69f,
            pane.width, pane.height * 0.80f)
        lineTo(pane.width, pane.height)
        lineTo(0f, pane.height)
        close()
    }
    drawPath(nearHill, sky.hills)
}
