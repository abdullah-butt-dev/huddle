package com.huddle.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/**
 * The Huddle wordmark, drawn as one line weight. The "u" cups a dot: one person, held by the group.
 * One unit is the x-height. The letters are 1 wide, with a gap of 0.42.
 */
@Composable
fun HuddleLogo(
    height: Dp,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onBackground,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(
        modifier
            .height(height)
            .aspectRatio(WIDTH / HEIGHT)
            .semantics { contentDescription = "Huddle" },
    ) {
        val u = size.height / HEIGHT
        val inset = LINE / 2
        val top = inset * u
        val base = (HEIGHT - inset) * u
        val mid = base - u // top of the x-height
        val r = u / 2
        val letters = Path()
        var x = inset * u
        val step = (1 + GAP) * u

        fun bowl(left: Float) = Rect(left, mid, left + u, base)

        // h
        letters.moveTo(x, top)
        letters.lineTo(x, base)
        letters.moveTo(x, mid + r)
        letters.arcTo(bowl(x), 180f, 180f, false)
        letters.lineTo(x + u, base)
        x += step

        // u
        letters.moveTo(x, mid)
        letters.lineTo(x, base - r)
        letters.arcTo(bowl(x), 180f, -180f, false)
        letters.lineTo(x + u, mid)
        val dot = Offset(x + r, mid)
        x += step

        // d d
        repeat(2) {
            letters.addOval(bowl(x))
            letters.moveTo(x + u, top)
            letters.lineTo(x + u, base)
            x += step
        }

        // l
        letters.moveTo(x, top)
        letters.lineTo(x, base)
        x += GAP * u

        // e
        letters.moveTo(x, mid + r)
        letters.lineTo(x + u, mid + r)
        letters.arcTo(bowl(x), 0f, -315f, false)

        drawPath(
            letters,
            color,
            style = Stroke(width = LINE * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(accent, radius = 0.17f * u, center = dot)
    }
}

private const val LINE = 0.25f
private const val GAP = 0.42f
private const val HEIGHT = 1.62f + LINE

/** Four letters with a gap after each, the l with its gap, then the e. */
private const val WIDTH = 4 * (1 + GAP) + GAP + 1 + LINE
