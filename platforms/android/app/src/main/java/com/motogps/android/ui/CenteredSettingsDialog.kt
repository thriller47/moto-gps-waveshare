package com.motogps.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.view.Gravity
import android.view.WindowManager

/** The dialog window fills the available bounds; its card is explicitly centered. */
@Composable
internal fun CenteredSettingsDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    Dialog(onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setGravity(Gravity.CENTER)
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT)
        }
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center) {
            val cardWidth = minOf(maxWidth, if (maxWidth > maxHeight) 760.dp else 560.dp)
            val cardHeight = maxHeight
            val compact = maxWidth > maxHeight
            Box(Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onDismissRequest))
            Surface(Modifier.width(cardWidth).heightIn(max = cardHeight),
                color = MotoChatColors.Surface, contentColor = MotoChatColors.Text,
                shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(if (compact) 12.dp else 20.dp)) {
                    ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() }
                    Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
