package dev.snrtease.snapper.ui

import androidx.compose.foundation.border
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Draws a crisp flat border only when a control holds D-pad / keyboard focus (Google TV / Android TV).
 * Zero visual impact on touch-only phone usage.
 */
fun Modifier.tvFocusHighlight(
    shape: Shape,
    focusColor: Color,
): Modifier = composed {
    var isFocused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
        .then(
            if (isFocused) {
                Modifier.border(width = 2.dp, color = focusColor, shape = shape)
            } else {
                Modifier
            },
        )
}
