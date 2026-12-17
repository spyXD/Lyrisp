package com.music.zenith.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
actual fun rememberScreenOrientation(): ScreenOrientation = remember {
    object : ScreenOrientation {
        override fun landscape() {}
        override fun portrait() {}
    }
}
