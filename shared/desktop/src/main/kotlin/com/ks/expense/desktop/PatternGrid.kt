package com.ks.expense.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** A 3×3 pattern drawn with the mouse or trackpad. Dots are '1' to '9', as the shared lock stores them. */
@Composable
fun PatternGrid(dots: List<Int>, onChange: (List<Int>) -> Unit, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(dots)
    val changed by rememberUpdatedState(onChange)
    var pointer by remember { mutableStateOf<Offset?>(null) }
    val on = MaterialTheme.colorScheme.primary
    val off = MaterialTheme.colorScheme.outline
    Canvas(
        modifier.size(220.dp).testTag("pattern").pointerInput(Unit) {
            var drawn = emptyList<Int>()
            fun visit(at: Offset) {
                val cell = size.width / 3f
                val dot = (0..8).firstOrNull { (at - Offset((it % 3 + .5f) * cell, (it / 3 + .5f) * cell)).getDistance() < cell / 3 }
                if (dot != null && dot !in drawn) {
                    drawn = withSkipped(drawn, dot)
                    changed(drawn)
                }
            }
            detectDragGestures(
                onDragStart = { drawn = emptyList(); changed(drawn); visit(it) },
                onDragEnd = { pointer = null },
                onDrag = { change, _ -> pointer = change.position; visit(change.position) },
            )
        },
    ) {
        val cell = size.width / 3f
        fun centre(i: Int) = Offset((i % 3 + .5f) * cell, (i / 3 + .5f) * cell)
        current.zipWithNext { a, b -> drawLine(on, centre(a), centre(b), strokeWidth = 4.dp.toPx()) }
        val tip = pointer
        if (tip != null && current.isNotEmpty()) drawLine(on, centre(current.last()), tip, strokeWidth = 4.dp.toPx())
        for (i in 0..8) drawCircle(if (i in current) on else off, radius = 8.dp.toPx(), center = centre(i))
    }
}

/** A dot passed over on the way (1 to 3 goes through 2) joins the pattern, as on the phone. */
internal fun withSkipped(dots: List<Int>, next: Int): List<Int> {
    val last = dots.lastOrNull() ?: return listOf(next)
    val rows = last / 3 + next / 3
    val columns = last % 3 + next % 3
    val middle = if (rows % 2 == 0 && columns % 2 == 0) rows / 2 * 3 + columns / 2 else null
    return if (middle != null && middle !in dots) dots + middle + next else dots + next
}

internal fun patternSecret(dots: List<Int>): CharArray = CharArray(dots.size) { '1' + dots[it] }
