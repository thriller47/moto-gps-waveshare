package com.motogps.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Dialog owns the window dimensions. Keep decor fitting enabled so Android
 * measures the root in the usable area, including asymmetric landscape insets.
 * Never call Window.setLayout from a composition side effect.
 */
@Composable
internal fun SafeCenteredDialog(
    onDismissRequest: () -> Unit,
    content: @Composable BoxWithConstraintsScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onDismissRequest))
            content()
        }
    }
}

@Composable
internal fun CenteredSettingsDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    SafeCenteredDialog(onDismissRequest) {
        val compact = maxWidth > maxHeight
        val cardWidth = minOf(maxWidth * 0.92f, if (compact) 680.dp else 560.dp)
        val cardHeight = if (compact) maxHeight * 0.86f else maxHeight * 0.94f
        Surface(
            Modifier.width(cardWidth).heightIn(max = cardHeight).clipToBounds(),
            color = MotoChatColors.Surface, contentColor = MotoChatColors.Text,
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(Modifier.padding(if (compact) 12.dp else 20.dp)) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() }
                Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
                // Existing dialog bodies own their scroll state (including
                // LazyColumn and the two independent offline-map columns).
                // Bound that body without adding an unbounded nested scroll.
                Box(Modifier.weight(1f, fill = false).fillMaxWidth().clipToBounds()) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}
