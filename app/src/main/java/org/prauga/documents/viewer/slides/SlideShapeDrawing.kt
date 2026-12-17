// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.viewer.slides

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import org.prauga.documents.formats.slides.SlideFill
import org.prauga.documents.formats.slides.SlideGeometry
import org.prauga.documents.formats.slides.SlideShape

internal fun DrawScope.drawGeometry(shape: SlideShape.Shape, scale: Float) {
    val fill = (shape.fill as? SlideFill.Solid)?.let { Color(it.color) }
    val line = shape.line
    val stroke = line?.let { Stroke(width = (it.widthPt * scale).coerceAtLeast(1f)) }
    val lineColor = line?.let { Color(it.color) }
    when (shape.geometry) {
        SlideGeometry.Rectangle ->
            paintShape(fill, lineColor, stroke, { drawRect(it) }) { c, s -> drawRect(c, style = s) }
        SlideGeometry.RoundRectangle -> {
            val r = CornerRadius(minOf(size.width, size.height) * ROUND_CORNER_FRACTION)
            paintShape(fill, lineColor, stroke, { drawRoundRect(it, cornerRadius = r) }) { c, s ->
                drawRoundRect(c, cornerRadius = r, style = s)
            }
        }
        SlideGeometry.Ellipse ->
            paintShape(fill, lineColor, stroke, { drawOval(it) }) { c, s -> drawOval(c, style = s) }
        SlideGeometry.Line -> {
            if (lineColor != null) {
                drawLine(
                    lineColor,
                    Offset.Zero,
                    Offset(size.width, size.height),
                    strokeWidth = stroke?.width ?: 1f,
                )
            }
        }
        else -> {
            val p = outlinePath(shape.geometry, size.width, size.height)
            paintShape(fill, lineColor, stroke, { drawPath(p, it) }) { c, s ->
                drawPath(p, c, style = s)
            }
        }
    }
}

/** Fills with [fill] if there is one, then outlines with [lineColor] and [stroke] if set. */
private inline fun paintShape(
    fill: Color?,
    lineColor: Color?,
    stroke: Stroke?,
    drawFill: (Color) -> Unit,
    drawOutline: (Color, Stroke) -> Unit,
) {
    fill?.let(drawFill)
    if (stroke != null && lineColor != null) drawOutline(lineColor, stroke)
}

/** The outline of the polygon shapes, in a [w] by [h] frame; anything else is a chevron. */
private fun outlinePath(geometry: SlideGeometry, w: Float, h: Float): Path =
    Path().apply {
        when (geometry) {
            SlideGeometry.Triangle -> {
                moveTo(w / 2, 0f)
                lineTo(w, h)
                lineTo(0f, h)
            }
            SlideGeometry.Diamond -> {
                moveTo(w / 2, 0f)
                lineTo(w, h / 2)
                lineTo(w / 2, h)
                lineTo(0f, h / 2)
            }
            SlideGeometry.RightArrow -> {
                val head = minOf(w * ARROW_HEAD_FRACTION, h)
                moveTo(0f, h * ARROW_SHAFT_TOP)
                lineTo(w - head, h * ARROW_SHAFT_TOP)
                lineTo(w - head, 0f)
                lineTo(w, h / 2)
                lineTo(w - head, h)
                lineTo(w - head, h * ARROW_SHAFT_BOTTOM)
                lineTo(0f, h * ARROW_SHAFT_BOTTOM)
            }
            else -> {
                val tip = minOf(w * CHEVRON_TIP_FRACTION, h / 2)
                moveTo(0f, 0f)
                lineTo(w - tip, 0f)
                lineTo(w, h / 2)
                lineTo(w - tip, h)
                lineTo(0f, h)
                lineTo(tip, h / 2)
            }
        }
        close()
    }

private const val ROUND_CORNER_FRACTION = 0.1667f
private const val ARROW_HEAD_FRACTION = 0.4f
private const val ARROW_SHAFT_TOP = 0.25f
private const val ARROW_SHAFT_BOTTOM = 0.75f
private const val CHEVRON_TIP_FRACTION = 0.3f
