package io.github.hyperisland.pet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

private val ink = Color(0xff47354a)
private val cream = Color(0xfffff2d2)

@Composable
internal fun DenEventBadge(event: DenEvent, modifier: Modifier = Modifier.size(54.dp)) {
    Canvas(modifier) {
        val accent = when (event.room) {
            DenRoom.Window -> Color(0xff685a9f)
            DenRoom.Living -> Color(0xff457f71)
            DenRoom.Dining -> Color(0xffad5948)
            DenRoom.Entry -> Color(0xffa16d3d)
        }
        drawCircle(Brush.linearGradient(listOf(accent, ink)))
        drawCircle(cream.copy(alpha = 0.7f), radius = size.minDimension * 0.44f, style = Stroke(1.dp.toPx()))
        drawEventMark(event, center, size.minDimension * 0.67f)
    }
}

internal fun DrawScope.drawEventMark(event: DenEvent, at: Offset, diameter: Float) {
    translate(at.x - diameter / 2, at.y - diameter / 2) {
        scale(diameter / 40, diameter / 40, pivot = Offset.Zero) {
            fun oval(color: Color, x: Float, y: Float, w: Float, h: Float) =
                drawOval(color, Offset(x, y), Size(w, h))
            fun box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 3f) =
                drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r))
            fun line(color: Color, x: Float, y: Float, xx: Float, yy: Float) =
                drawLine(color, Offset(x, y), Offset(xx, yy), 2f, StrokeCap.Round)
            val gold = Color(0xffffce77)
            val rose = Color(0xffffa1ab)
            val teal = Color(0xff86dcc7)
            val blue = Color(0xff91dcff)
            when (event) {
                DenEvent.Curtain -> {
                    box(cream, 5f, 5f, 30f, 29f)
                    box(blue, 8f, 8f, 24f, 23f)
                    oval(gold, 21f, 19f, 10f, 10f)
                    drawCircle(ink, 1.3f, Offset(27f, 23f))
                    box(rose, 7f, 6f, 13f, 30f)
                    line(cream, 12f, 8f, 12f, 32f)
                }
                DenEvent.Moth -> {
                    oval(rose, 5f, 8f, 15f, 18f); oval(teal, 20f, 8f, 15f, 18f)
                    oval(gold, 8f, 21f, 12f, 10f); oval(blue, 20f, 21f, 12f, 10f)
                    box(cream, 18f, 12f, 4f, 17f)
                    line(cream, 19f, 13f, 15f, 7f); line(cream, 21f, 13f, 25f, 7f)
                }
                DenEvent.Thunder -> {
                    oval(blue, 4f, 11f, 32f, 12f); oval(blue, 12f, 5f, 17f, 18f)
                    drawPath(Path().apply {
                        moveTo(19f, 17f); lineTo(27f, 17f); lineTo(22f, 23f)
                        lineTo(28f, 23f); lineTo(16f, 36f); lineTo(19f, 26f); lineTo(13f, 26f); close()
                    }, gold)
                }
                DenEvent.Sofa -> {
                    box(rose, 8f, 8f, 24f, 19f, 7f); box(cream, 4f, 17f, 32f, 13f, 5f)
                    line(cream, 10f, 29f, 9f, 33f); line(cream, 30f, 29f, 31f, 33f)
                    drawCircle(gold, 3f, Offset(20f, 34f))
                }
                DenEvent.Box -> {
                    box(gold, 6f, 12f, 28f, 23f); box(cream, 4f, 8f, 32f, 9f)
                    box(ink, 13f, 21f, 14f, 5f)
                    drawCircle(cream, 1f, Offset(17f, 23f)); drawCircle(cream, 1f, Offset(23f, 23f))
                }
                DenEvent.Sun -> {
                    drawCircle(gold, 9f, Offset(20f, 20f))
                    repeat(8) {
                        val angle = it * kotlin.math.PI / 4
                        val x = kotlin.math.cos(angle).toFloat(); val y = kotlin.math.sin(angle).toFloat()
                        line(cream, 20 + x * 12, 20 + y * 12, 20 + x * 16, 20 + y * 16)
                    }
                }
                DenEvent.Bowl, DenEvent.Spill -> {
                    oval(if (event == DenEvent.Bowl) rose else blue, 6f, 18f, 28f, 14f)
                    oval(cream, 6f, 15f, 28f, 9f)
                    if (event == DenEvent.Bowl) repeat(3) { drawCircle(gold, 2.5f, Offset(14f + it * 6, 18f)) }
                    else {
                        oval(blue, 4f, 31f, 19f, 5f)
                        oval(blue, 24f, 6f, 5f, 8f)
                        oval(teal, 33f, 9f, 4f, 6f)
                    }
                }
                DenEvent.Door -> {
                    box(cream, 9f, 3f, 22f, 34f); box(rose, 12f, 6f, 16f, 30f)
                    box(ink, 15f, 9f, 10f, 10f); drawCircle(gold, 2f, Offset(23f, 25f))
                }
                DenEvent.Mat -> {
                    box(cream, 3f, 13f, 34f, 18f, 5f); box(teal, 6f, 16f, 28f, 12f)
                    oval(ink, 16f, 21f, 8f, 5f)
                    repeat(3) { drawCircle(ink, 1.4f, Offset(16f + it * 4, 20f - (it % 2))) }
                }
            }
        }
    }
}

internal fun DrawScope.drawRoomFurniture(
    room: DenRoom,
    dark: Boolean,
    opening: DenFurnitureOpening,
    drawBox: Boolean,
    bowlServed: Float,
    bowlHidden: Boolean,
) {
    val wood = if (dark) Color(0xff7c5056) else Color(0xffbc785d)
    val soft = if (dark) Color(0xff59627b) else Color(0xff91b6a9)
    val edge = if (dark) Color(0xff42354b) else Color(0xff79545c)
    fun box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float = 9f) =
        drawRoundRect(color, Offset(size.width * x, size.height * y),
            Size(size.width * w, size.height * h), CornerRadius(r.dp.toPx()))
    when (room) {
        DenRoom.Window -> {
            box(wood, 0.60f, 0.193f, 0.31f, 0.027f)
            drawDenCurtainPanels(dark, opening)
            drawDenWindowPlant(dark)
        }
        DenRoom.Living -> {
            box(edge, 0.40f, 0.64f, 0.47f, 0.10f)
            box(soft, 0.43f, 0.30f, 0.41f, 0.37f, 22f)
            box(soft, 0.36f, 0.52f, 0.55f, 0.17f, 12f)
            box(cream.copy(alpha = 0.52f), 0.48f, 0.54f, 0.31f, 0.035f)
            box(wood, 0.43f, 0.68f, 0.025f, 0.05f)
            box(wood, 0.82f, 0.68f, 0.025f, 0.05f)
            drawDenSofaSkirt(dark)
            if (drawBox) drawDenBox(opening.amount(DenFurniture.Box))
        }
        DenRoom.Dining -> {
            box(wood, 0.49f, 0.48f, 0.37f, 0.06f)
            box(wood, 0.52f, 0.53f, 0.028f, 0.20f)
            box(wood, 0.81f, 0.53f, 0.028f, 0.20f)
            box(soft, 0.54f, 0.39f, 0.11f, 0.09f)
            box(cream.copy(alpha = 0.66f), 0.68f, 0.45f, 0.13f, 0.027f)
            if (!bowlHidden) {
                val bowl = DenFurniture.Bowl
                drawDenProp(DenProp.Bowl, Offset(size.width * bowl.x, size.height * bowl.y), 0f,
                    (bowlServed * 4).toInt(), 0L)
            }
        }
        DenRoom.Entry -> {
            box(edge, 0.58f, 0.14f, 0.30f, 0.55f)
            drawDenDoor(opening.amount(DenFurniture.Door), wood, soft)
            val raised = opening.amount(DenFurniture.Mat)
            box(edge, 0.54f, 0.746f, 0.36f, 0.11f)
            box(soft, 0.545f, 0.751f, 0.35f - raised * 0.096f, 0.10f)
            val corner = size.width * 0.895f
            val bottom = size.height * 0.851f
            drawPath(Path().apply {
                moveTo(corner - size.width * 0.105f, bottom)
                quadraticTo(corner - size.width * 0.075f, bottom - size.height * 0.10f * raised,
                    corner - size.width * 0.01f * raised, bottom - size.height * 0.10f * raised)
                lineTo(corner - size.width * 0.02f * raised, size.height * 0.752f)
                lineTo(corner - size.width * 0.105f, size.height * 0.752f)
                close()
            }, lerp(soft, cream, raised * 0.61f))
        }
    }
}

/** 纸箱盒身加箱盖的实际占位，用于点击判定和前景遮挡。 */
internal fun DrawScope.denBoxBounds(): Rect {
    val halfWidth = 22.dp.toPx()
    val depth = 11.dp.toPx()
    val pad = 6.dp.toPx()
    val center = Offset(size.width * DenFurniture.Box.x, size.height * DenFurniture.Box.y)
    return Rect(
        center.x - halfWidth - pad,
        center.y - depth * 2.5f - pad,
        center.x + halfWidth + pad,
        center.y + depth * 1.2f + pad,
    )
}

/** 盖子绕后沿向后打开，箱体前板单独绘制，方便遮住站在箱后的宠物。 */
internal fun DrawScope.drawDenBox(open: Float, frontOnly: Boolean = false, drawFront: Boolean = true) {
    val center = Offset(size.width * DenFurniture.Box.x, size.height * DenFurniture.Box.y)
    val halfWidth = 22.dp.toPx()
    val depth = 11.dp.toPx()
    val left = center.x - halfWidth
    val right = center.x + halfWidth
    val back = center.y - depth * 1.70f
    val rim = center.y - depth * 0.95f
    val tan = Color(0xffdcaa6a)
    val edge = Color(0xffb77d4e)
    if (!frontOnly) {
        drawPath(Path().apply {
            moveTo(left, rim)
            lineTo(left + depth * 0.32f, back)
            lineTo(right - depth * 0.32f, back)
            lineTo(right, rim)
            close()
        }, Color(0xff704832))

        val angle = open * 2.23f
        val lidY = back + (rim - back) * kotlin.math.cos(angle) -
            depth * 0.85f * kotlin.math.sin(angle)
        val inset = depth * 0.12f * open
        drawPath(Path().apply {
            moveTo(left + depth * 0.32f, back)
            lineTo(right - depth * 0.32f, back)
            lineTo(right - inset, lidY)
            lineTo(left + inset, lidY)
            close()
        }, lerp(cream, tan, open))
        drawLine(edge, Offset(left + inset, lidY), Offset(right - inset, lidY), 1.25.dp.toPx())
    }
    if (drawFront) {
        drawRoundRect(tan, Offset(left, rim), Size(halfWidth * 2, depth * 2.09f), CornerRadius(3.dp.toPx()))
        drawLine(edge, Offset(left + 2.dp.toPx(), rim), Offset(right - 2.dp.toPx(), rim), 1.5.dp.toPx())
    }
}

/** 窗帘两片。合拢时向中间并拢，真正把窗户和站在窗后的宠物盖住。 */
internal fun DrawScope.drawDenCurtainPanels(dark: Boolean, opening: DenFurnitureOpening) {
    val soft = if (dark) Color(0xff59627b) else Color(0xff91b6a9)
    val edge = if (dark) Color(0xff42354b) else Color(0xff79545c)
    // 帘子垂到接近地面，只在地面上留一道很窄的缝。
    val top = 0.205f
    val bottom = 0.695f
    val pull = opening.amount(DenFurniture.Curtain)
    val closed = opening.curtainClosed
    val leftX = 0.58f - if (opening.leftSide) pull * 0.035f else 0f
    val leftWidth = 0.073f - if (opening.leftSide) pull * 0.030f else 0f
    val rightX = 0.845f + if (opening.leftSide) 0f else pull * 0.035f
    val rightWidth = 0.073f - if (opening.leftSide) 0f else pull * 0.030f
    fun panel(x: Float, width: Float) {
        drawRoundRect(
            soft,
            Offset(size.width * x, size.height * top),
            Size(size.width * width, size.height * (bottom - top)),
            CornerRadius(9.dp.toPx()),
        )
    }
    panel(leftX, leftWidth + closed * 0.160f)
    panel(rightX - closed * 0.160f, rightWidth + closed * 0.160f)
    if (closed > 0.05f) {
        repeat(3) { index ->
            val x = 0.60f + index * 0.11f
            drawLine(
                edge.copy(alpha = 0.20f * closed),
                Offset(size.width * x, size.height * (top + 0.007f)),
                Offset(size.width * (x + 0.006f), size.height * (bottom - 0.004f)),
                1.dp.toPx(),
            )
        }
    }
}

/** 合拢后的窗帘区域，用来接住点击。 */
internal fun DrawScope.denCurtainBounds(): Rect = Rect(
    size.width * 0.57f,
    size.height * 0.19f,
    size.width * 0.93f,
    size.height * 0.71f,
)

private fun DrawScope.drawDenDoor(open: Float, wood: Color, panel: Color) {
    val hinge = size.width * 0.60f
    val width = size.width * 0.26f
    val top = size.height * 0.16f
    val bottom = size.height * 0.69f
    val swing = kotlin.math.sin(open * 1.32f)
    val outer = hinge + width * kotlin.math.cos(open * 1.32f)
    val perspective = -swing * size.height * 0.047f
    drawRect(ink, Offset(hinge, top), Size(width, bottom - top))
    drawPath(Path().apply {
        moveTo(hinge, top)
        lineTo(outer, top - perspective)
        lineTo(outer, bottom + perspective)
        lineTo(hinge, bottom)
        close()
    }, wood)
    val panelWidth = (outer - hinge) * 0.62f
    drawRoundRect(panel, Offset(hinge + (outer - hinge) * 0.18f, top + size.height * 0.065f - perspective / 2),
        Size(panelWidth, size.height * 0.14f), CornerRadius(5.dp.toPx()))
    drawCircle(cream, 3.dp.toPx(), Offset(hinge + (outer - hinge) * 0.82f, size.height * 0.48f))
}

internal fun DrawScope.drawDenQuestion(petHead: Offset) {
    val mark = petHead + Offset(9.dp.toPx(), -10.dp.toPx())
    val unit = 1.dp.toPx()
    drawCircle(cream, 10 * unit, mark)
    drawPath(Path().apply {
        moveTo(mark.x - 3 * unit, mark.y - 3 * unit)
        cubicTo(mark.x - 2 * unit, mark.y - 8 * unit, mark.x + 6 * unit, mark.y - 5 * unit,
            mark.x + 3 * unit, mark.y - 1 * unit)
        quadraticTo(mark.x, mark.y, mark.x, mark.y + 2 * unit)
    }, ink, style = Stroke(1.6f * unit, cap = StrokeCap.Round))
    drawCircle(ink, unit, mark + Offset(0f, 5 * unit))
}


internal fun DrawScope.drawDenSofaSkirt(dark: Boolean) {
    val base = Offset(size.width * 0.40f, size.height * 0.665f)
    drawRoundRect(if (dark) Color(0xff46394e) else Color(0xff90636b), base,
        Size(size.width * 0.47f, size.height * 0.045f), CornerRadius(4.dp.toPx()))
    drawLine(cream.copy(alpha = 0.30f), base + Offset(5.dp.toPx(), 2.dp.toPx()),
        base + Offset(size.width * 0.455f, 2.dp.toPx()), 1.dp.toPx())
}

internal fun DrawScope.drawDenWindowPlant(dark: Boolean) {
    val center = Offset(size.width * 0.38f, size.height * 0.755f)
    val u = 1.dp.toPx()
    val leaves = if (dark) Color(0xff548274) else Color(0xff639a78)
    val pot = if (dark) Color(0xff9a6867) else Color(0xffc77d68)
    drawOval(ink.copy(alpha = 0.21f), center + Offset(-23 * u, -3 * u), Size(46 * u, 8 * u))
    for (i in -2..2) {
        val tip = center + Offset(i * 10 * u, -(60 - kotlin.math.abs(i) * 9) * u)
        drawLine(leaves, center + Offset(0f, -18 * u), tip, 2 * u)
        drawOval(lerp(leaves, cream, (i + 2) * 0.058f), tip - Offset(10 * u, 8 * u), Size(20 * u, 16 * u))
    }
    drawRoundRect(pot, center + Offset(-15 * u, -24 * u), Size(30 * u, 24 * u), CornerRadius(5 * u))
    drawRoundRect(lerp(pot, cream, 0.23f), center + Offset(-18 * u, -26 * u), Size(36 * u, 7 * u), CornerRadius(3 * u))
}
