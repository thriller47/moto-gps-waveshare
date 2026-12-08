package com.motogps.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Measure actual available space rather than assuming physical orientation. */
@Composable
internal fun AdaptiveTwoPane(
    modifier: Modifier = Modifier,
    fraction: Float = 0.42f,
    minimum: Dp = 220.dp,
    maximum: Dp = 420.dp,
    primary: @Composable (Modifier) -> Unit,
    secondary: @Composable (Modifier, Boolean) -> Unit
) {
    BoxWithConstraints(modifier) {
        if (maxWidth > maxHeight && maxWidth >= 480.dp) {
            val width = (maxWidth * fraction).coerceIn(minimum, maximum)
            Row(Modifier.fillMaxSize()) {
                primary(Modifier.weight(1f).fillMaxHeight())
                secondary(Modifier.width(width).fillMaxHeight(), true)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                primary(Modifier.weight(1f).fillMaxWidth())
                secondary(Modifier.weight(1f).fillMaxWidth(), false)
            }
        }
    }
}
