package io.github.hyperisland.pet

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal enum class DenProp { Call, Bowl, Ball, Rest }

internal fun DrawScope.drawDenProp(prop: DenProp, center: Offset, lift: Float, portions: Int, elapsed: Long) {
    when (prop) {
        DenProp.Call -> {
            val radius = 13.dp.toPx()
            drawOval(
                Color(0xfffaf2d9).copy(alpha = 0.86f),
                topLeft = center - Offset(radius, 5.dp.toPx()),
                size = Size(radius * 2, 10.dp.toPx()),
                style = Stroke(2.dp.toPx()),
            )
            drawOval(
                Color(0xff934d55).copy(alpha = 0.40f),
                topLeft = center - Offset(radius * 0.57f, 2.5.dp.toPx()),
                size = Size(radius * 1.14f, 5.dp.toPx()),
                style = Stroke(1.dp.toPx()),
            )
        }
        DenProp.Bowl -> {
            val width = 35.dp.toPx()
            val topLeft = center - Offset(width / 2, 2.dp.toPx())
            drawOval(Color(0xff513038).copy(alpha = 0.20f), topLeft + Offset(0f, 8.dp.toPx()), Size(width, 6.dp.toPx()))
            drawRoundRect(Color(0xff915562), topLeft, Size(width, 12.dp.toPx()), CornerRadius(6.dp.toPx()))
            drawOval(Color(0xffffe5d6), topLeft, Size(width, 7.dp.toPx()))
            drawOval(Color(0xff7e4545), topLeft + Offset(3.dp.toPx(), 1.5.dp.toPx()), Size(width - 6.dp.toPx(), 4.dp.toPx()))
            repeat(portions) { index ->
                val dot = topLeft + Offset((9 + index * 5).dp.toPx(), (2.4f + (index % 2)).dp.toPx())
                drawCircle(Color(0xfff3bc74), 2.dp.toPx(), dot)
            }
        }
        DenProp.Ball -> {
            val radius = 9.dp.toPx()
            val ball = center - Offset(0f, (8 + lift * 32).dp.toPx())
            drawOval(Color(0xff57364c).copy(alpha = 0.19f * (1f - lift * 0.6f)),
                center - Offset(radius, 2.dp.toPx()), Size(radius * 2, 5.dp.toPx()))
            drawCircle(
                Brush.radialGradient(listOf(Color(0xffe5f4fc), Color(0xff76a1c1), Color(0xff527290)),
                    center = ball - Offset(2.dp.toPx(), 3.dp.toPx()), radius = radius * 1.35f),
                radius,
                ball,
            )
            drawCircle(Color(0xffedf8ff).copy(alpha = 0.78f), 1.6.dp.toPx(), ball - Offset(3.dp.toPx(), 3.dp.toPx()))
        }
        DenProp.Rest -> {
            repeat(2) { index ->
                val phase = ((elapsed + index * 510) % 1_020) / 1_020f
                val origin = center + Offset((3 + index * 9).dp.toPx(), -(4 + 19 * phase).dp.toPx())
                val length = (6 + phase * 4).dp.toPx()
                val points = Path().apply {
                    moveTo(origin.x, origin.y)
                    lineTo(origin.x + length, origin.y)
                    lineTo(origin.x, origin.y + length)
                    lineTo(origin.x + length, origin.y + length)
                }
                drawPath(points, Color(0xff8a678e).copy(alpha = 0.95f * (1 - phase)), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

internal fun DrawScope.drawDenHeart(anchor: Offset, elapsed: Long) {
    val phase = (elapsed / 760f).coerceIn(0f, 1f)
    val size = 14.dp.toPx()
    val center = anchor - Offset(0f, (9 + 18 * phase).dp.toPx())
    val path = Path().apply {
        moveTo(center.x, center.y + size * 0.51f)
        cubicTo(center.x - size, center.y - size * 0.12f, center.x - size * 0.44f, center.y - size * 0.72f, center.x, center.y - size * 0.31f)
        cubicTo(center.x + size * 0.44f, center.y - size * 0.72f, center.x + size, center.y - size * 0.12f, center.x, center.y + size * 0.51f)
        close()
    }
    drawPath(path, Color(0xffdd6d88).copy(alpha = 1f - phase))
}
