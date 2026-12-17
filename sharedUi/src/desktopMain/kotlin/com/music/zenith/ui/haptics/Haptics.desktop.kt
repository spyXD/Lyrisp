package com.music.zenith.ui.haptics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

actual class Haptics {
    actual fun play(haptic: Haptic) {}
}

@Composable
actual fun rememberHaptics(): Haptics = remember { Haptics() }
