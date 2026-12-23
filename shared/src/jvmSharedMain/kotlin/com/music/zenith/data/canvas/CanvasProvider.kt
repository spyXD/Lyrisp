package com.music.zenith.data.canvas

/**
 * Approved Animated Artwork providers only (strictly curated on our side):
 * 1. Apple Music direct catalog / motion artwork (*.apple.com / *.mzstatic.com)
 * 2. Spotify Canvas fallback via Boidu (strictly pinned to *.scdn.co / *.spotifycdn.com)
 */
enum class CanvasProvider(val label: String) {
    APPLE_MUSIC("Apple Music"),
    BOIDU("Spotify Canvas");

    companion object {
        val defaultOrder: List<CanvasProvider> = listOf(APPLE_MUSIC, BOIDU)

        fun ordered(saved: List<CanvasProvider>): List<CanvasProvider> =
            (saved + defaultOrder).distinct()
    }
}
