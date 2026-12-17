package com.music.zenith.desktoporiginal

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState

/**
 * Custom borderless top chrome overlay (Apple Music desktop style):
 * - Hidden automatically in true Fullscreen (F11).
 * - Supports window drag + double-click maximize/restore across top strip.
 * - Minimal — □ ✕ controls pinned at top-right.
 */
@Composable
fun WindowScope.ZenithWindowChrome(
    windowState: WindowState,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isFullscreen) return

    val isMaximized = windowState.placement == WindowPlacement.Maximized

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WindowDraggableArea(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isMaximized) {
                        detectTapGestures(
                            onDoubleTap = {
                                windowState.placement = if (isMaximized) WindowPlacement.Floating else WindowPlacement.Maximized
                            },
                        )
                    },
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChromeIconButton(
                icon = Icons.Rounded.Fullscreen,
                contentDescription = "Fullscreen (F11)",
                onClick = onToggleFullscreen,
            )
            ChromeIconButton(
                icon = Icons.Rounded.Remove,
                contentDescription = "Minimize",
                onClick = { windowState.isMinimized = true },
            )
            ChromeIconButton(
                icon = if (isMaximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare,
                contentDescription = if (isMaximized) "Restore" else "Maximize",
                onClick = {
                    windowState.placement = if (isMaximized) WindowPlacement.Floating else WindowPlacement.Maximized
                },
            )
            ChromeIconButton(
                icon = Icons.Rounded.Close,
                contentDescription = "Close",
                hoverColor = Color(0xDDE81123),
                onClick = onClose,
            )
        }
    }
}

@Composable
private fun ChromeIconButton(
    icon: ImageVector,
    contentDescription: String,
    hoverColor: Color = Color.White.copy(alpha = 0.16f),
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) hoverColor else Color.Transparent)

    Box(
        modifier = Modifier
            .size(28.dp)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = if (hovered) 1f else 0.72f),
            modifier = Modifier.size(15.dp),
        )
    }
}
