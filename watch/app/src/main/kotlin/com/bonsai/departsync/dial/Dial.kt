package com.bonsai.departsync.dial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws [scene] as the dial, as large as the smaller side of the space
 * allows.  With [logo], the logo of the stop's agency, the centre has the
 * logo in place of the word for the kind of transit.
 */
@Composable
fun Dial(scene: DialScene, modifier: Modifier = Modifier, logo: ImageBitmap? = null) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.fillMaxSize().background(Color.Black)) {
        val side = size.minDimension
        // Pixels for one unit of the layout.
        val scale = side / DIAL_SIZE

        // The text sizes follow the size of the screen, like every other
        // length on the dial, and not the system's font size setting.
        fun style(size: Float, bold: Boolean) = TextStyle(
            fontSize = (size * scale).toSp(),
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        )

        val textWidth = TextWidth { text, size, bold ->
            measurer.measure(text, style(size, bold), softWrap = false, maxLines = 1).size.width / scale
        }
        val shapes = layoutDial(scene, textWidth, logoAspect = logo?.let { it.width.toFloat() / it.height })
        translate((size.width - side) / 2, (size.height - side) / 2) {
            for (shape in shapes) draw(shape, scale, measurer, ::style, logo)
        }
    }
}

private fun DrawScope.draw(
    shape: Shape,
    scale: Float,
    measurer: TextMeasurer,
    style: (size: Float, bold: Boolean) -> TextStyle,
    logo: ImageBitmap?,
) {
    when (shape) {
        is Arc -> {
            val radius = shape.radius * scale
            val centre = DIAL_SIZE / 2 * scale
            drawArc(
                color = Color(shape.colour),
                // drawArc counts its angles from 3 o'clock.
                startAngle = shape.startDegrees - 90,
                sweepAngle = shape.sweepDegrees,
                useCenter = false,
                topLeft = Offset(centre - radius, centre - radius),
                size = Size(2 * radius, 2 * radius),
                style = Stroke(shape.width * scale, cap = StrokeCap.Round),
            )
        }

        is Segment -> drawLine(
            color = Color(shape.colour),
            start = Offset(shape.x1 * scale, shape.y1 * scale),
            end = Offset(shape.x2 * scale, shape.y2 * scale),
            strokeWidth = shape.width * scale,
            cap = if (shape.roundEnds) StrokeCap.Round else StrokeCap.Butt,
        )

        is Box -> {
            val topLeft = Offset((shape.x - shape.width / 2) * scale, (shape.y - shape.height / 2) * scale)
            val size = Size(shape.width * scale, shape.height * scale)
            val corner = shape.corner * scale
            if (shape.outline > 0) {
                // The black hides the time line under the box.  A stroke is centred
                // on its path, so the outline's path lies half its width inside.
                val inset = shape.outline * scale / 2
                drawRoundRect(Color.Black, topLeft, size, CornerRadius(corner))
                drawRoundRect(
                    color = Color(shape.colour),
                    topLeft = topLeft + Offset(inset, inset),
                    size = Size(size.width - 2 * inset, size.height - 2 * inset),
                    cornerRadius = CornerRadius(corner - inset),
                    style = Stroke(shape.outline * scale),
                )
            } else {
                drawRoundRect(Color(shape.colour), topLeft, size, CornerRadius(corner))
            }
        }

        is RingPiece -> {
            drawRingPiece(shape, scale, Color(shape.colour), inset = 0f)
            // A piece that is narrower than two outlines has no black inside.
            if (shape.outline > 0 && shape.corner > shape.outline) {
                drawRingPiece(shape, scale, Color.Black, inset = shape.outline)
            }
        }

        is Triangle -> drawPath(
            Path().apply {
                moveTo(shape.x1 * scale, shape.y1 * scale)
                lineTo(shape.x2 * scale, shape.y2 * scale)
                lineTo(shape.x3 * scale, shape.y3 * scale)
                close()
            },
            Color(shape.colour),
        )

        is WalkingFigure -> drawWalkingFigure(Offset(shape.x * scale, shape.y * scale), shape.height * scale, Color(shape.colour))

        is LogoPlace -> if (logo != null) {
            drawImage(
                logo,
                dstOffset = IntOffset(
                    ((shape.x - shape.width / 2) * scale).roundToInt(),
                    ((shape.y - shape.height / 2) * scale).roundToInt(),
                ),
                dstSize = IntSize((shape.width * scale).roundToInt(), (shape.height * scale).roundToInt()),
            )
        }

        is Label -> {
            val text = measurer.measure(shape.text, style(shape.size, shape.bold), softWrap = false, maxLines = 1)
            drawText(
                text,
                color = Color(shape.colour),
                topLeft = Offset(
                    shape.x * scale - text.size.width / 2f,
                    shape.baseline * scale - text.firstBaseline,
                ),
            )
        }
    }
}

/*
 * The outline of the walking figure.  It is the icon "directions walk" of
 * Google's Material Icons, which are under the Apache License, Version 2.0:
 * https://www.apache.org/licenses/LICENSE-2.0
 */
private val FIGURE: Path by lazy {
    PathParser().parsePathString(
        "M13.5 5.5c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zM9.8 8.9L7 23h2.1l1.8-8 2.1 2v6h2v-7.5l-2.1-2 .6-3" +
            "C14.8 12 16.8 13 19 13v-2c-1.9 0-3.5-1-4.3-2.4l-1-1.6c-.4-.6-1-1-1.7-1-.3 0-.5.1-.8.1L6 8.3V13h2V9.6l1.8-.7",
    ).toPath()
}

/** The part of the outline's field that the figure takes. */
private val FIGURE_FIELD = Rect(6f, 1.5f, 19f, 23f)

/** The walking figure's width for each unit of its height. */
internal val WALKING_FIGURE_WIDTH_FOR_HEIGHT = FIGURE_FIELD.width / FIGURE_FIELD.height

/** Draws the walking figure in [colour], [height] pixels high, with its middle at [middle]. */
internal fun DrawScope.drawWalkingFigure(middle: Offset, height: Float, colour: Color) {
    // The outline's units to pixels.
    val factor = height / FIGURE_FIELD.height
    translate(middle.x - FIGURE_FIELD.center.x * factor, middle.y - FIGURE_FIELD.center.y * factor) {
        scale(factor, pivot = Offset.Zero) { drawPath(FIGURE, colour) }
    }
}

/** Draws [piece] in [colour], with every edge [inset] units inside the piece's own. */
private fun DrawScope.drawRingPiece(piece: RingPiece, scale: Float, colour: Color, inset: Float) {
    // The piece is a path that lies its corner's radius inside the edge, filled
    // and drawn with a line of twice that radius and round joins.  That gives
    // the round corners.  On each of its two arcs the path ends the corner's
    // radius before the piece's side, so the sides of the drawn piece point to
    // the dial's centre.
    val centre = Offset(DIAL_SIZE / 2 * scale, DIAL_SIZE / 2 * scale)
    val outer = piece.radius + piece.height / 2 - piece.corner
    val inner = piece.radius - piece.height / 2 + piece.corner
    val outerSweep = max(piece.sweepDegrees - 2 * Math.toDegrees((piece.corner / outer).toDouble()).toFloat(), 0f)
    val innerSweep = max(piece.sweepDegrees - 2 * Math.toDegrees((piece.corner / inner).toDouble()).toFloat(), 0f)
    // arcTo counts its angles from 3 o'clock.
    val middle = piece.startDegrees + piece.sweepDegrees / 2 - 90

    val path = Path().apply {
        arcTo(Rect(centre, outer * scale), middle - outerSweep / 2, outerSweep, forceMoveTo = true)
        if (innerSweep > 0) {
            arcTo(Rect(centre, inner * scale), middle + innerSweep / 2, -innerSweep, forceMoveTo = false)
        } else {
            // The shortest piece is as long as two corners at its inner edge.
            val a = Math.toRadians(middle.toDouble())
            lineTo(centre.x + inner * scale * cos(a).toFloat(), centre.y + inner * scale * sin(a).toFloat())
        }
        close()
    }
    drawPath(path, colour)
    drawPath(path, colour, style = Stroke(2 * (piece.corner - inset) * scale, join = StrokeJoin.Round))
}
