package com.bonsai.departsync.dial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer

/** Draws [scene] as the dial, as large as the smaller side of the space allows. */
@Composable
fun Dial(scene: DialScene, modifier: Modifier = Modifier) {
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

        val shapes = layoutDial(scene) { text, size, bold ->
            measurer.measure(text, style(size, bold), softWrap = false, maxLines = 1).size.width / scale
        }
        translate((size.width - side) / 2, (size.height - side) / 2) {
            for (shape in shapes) draw(shape, scale, measurer, ::style)
        }
    }
}

private fun DrawScope.draw(
    shape: Shape,
    scale: Float,
    measurer: TextMeasurer,
    style: (size: Float, bold: Boolean) -> TextStyle,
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

        is Triangle -> drawPath(
            Path().apply {
                moveTo(shape.x1 * scale, shape.y1 * scale)
                lineTo(shape.x2 * scale, shape.y2 * scale)
                lineTo(shape.x3 * scale, shape.y3 * scale)
                close()
            },
            Color(shape.colour),
        )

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
