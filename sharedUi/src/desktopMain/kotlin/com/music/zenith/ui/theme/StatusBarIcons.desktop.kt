package com.music.zenith.ui.theme

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

@Composable
actual fun StatusBarIcons(dark: Boolean) {}

@Composable
actual fun HideStatusBar(hidden: Boolean) {}

@Composable
actual fun HideSystemBars(hidden: Boolean) {}

@Composable
actual fun stableStatusBarInsets(): WindowInsets = WindowInsets(0, 0, 0, 0)
