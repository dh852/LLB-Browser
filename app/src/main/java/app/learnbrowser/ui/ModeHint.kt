package app.learnbrowser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.learnbrowser.R

/** Says why the page does not react, with an arrow to the round button of the translate mode in the bottom right corner. */
@Composable
fun ModeHint(onClose: () -> Unit) = Box(Modifier.fillMaxSize()) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 136.dp).widthIn(max = 260.dp).clickable(onClick = onClose),
        shape = RoundedCornerShape(20.dp), color = colors.inverseSurface, contentColor = colors.inverseOnSurface, shadowElevation = 6.dp,
    ) {
        Text(
            stringResource(R.string.mode_hint), Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
        )
    }
    // The button is 56 dp wide and stands 16 dp from the edges; the arrow ends just before it.
    Canvas(Modifier.align(Alignment.BottomEnd).padding(end = 80.dp, bottom = 32.dp).size(80.dp, 98.dp)) {
        val tip = 12.dp.toPx()
        val endX = size.width - 4.dp.toPx()
        val endY = size.height - tip - 2.dp.toPx()
        val arrow = Path().apply {
            moveTo(8.dp.toPx(), 4.dp.toPx())
            cubicTo(4.dp.toPx(), size.height * 0.6f, size.width * 0.3f, endY, endX, endY)
            moveTo(endX - tip, endY - tip)
            lineTo(endX, endY)
            lineTo(endX - tip, endY + tip)
        }
        // The outline keeps the arrow visible on any page.
        drawPath(arrow, colors.inverseOnSurface, style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(arrow, colors.inverseSurface, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
