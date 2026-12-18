package industries.axolotl.solitaire.ui

import android.os.Build
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import kotlin.math.max

/**
 * Pads this element away from any camera hole or notch that falls inside it. The system's safe
 * insets only cover cutouts along the screen edges they report, which misses a punch-hole that
 * sits inside the app area on some foldables, so this works from the cutout shapes themselves.
 */
@Composable
fun Modifier.avoidCutouts(): Modifier {
    val view = LocalView.current
    val density = LocalDensity.current
    // Reading the inset values subscribes us to changes such as rotation or unfolding.
    val ins = WindowInsets.displayCutout
    ins.getTop(density); ins.getBottom(density)
    ins.getLeft(density, LocalLayoutDirection.current); ins.getRight(density, LocalLayoutDirection.current)

    var bounds by remember { mutableStateOf<Rect?>(null) }
    val holes: List<Rect> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        view.rootWindowInsets?.displayCutout?.boundingRects.orEmpty().map {
            Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
        }
    } else {
        emptyList()
    }
    val margin = with(density) { 4f * this.density }
    var l = 0f; var t = 0f; var r = 0f; var b = 0f
    bounds?.let { box ->
        for (hole in holes) {
            if (!hole.overlaps(box)) continue
            // Push in from whichever edge costs the least space.
            val fromTop = hole.bottom - box.top
            val fromBottom = box.bottom - hole.top
            val fromLeft = hole.right - box.left
            val fromRight = box.right - hole.left
            when (minOf(fromTop, fromBottom, fromLeft, fromRight)) {
                fromTop -> t = max(t, fromTop + margin)
                fromBottom -> b = max(b, fromBottom + margin)
                fromLeft -> l = max(l, fromLeft + margin)
                else -> r = max(r, fromRight + margin)
            }
        }
    }
    val pad = with(density) { PaddingValues(l.toDp(), t.toDp(), r.toDp(), b.toDp()) }
    return this
        .onGloballyPositioned { bounds = it.boundsInWindow() }
        .padding(pad)
}
