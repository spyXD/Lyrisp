package com.music.zenith.data.canvas

import com.music.zenith.data.model.Song

/**
 * Focused Animated Artwork lookup:
 * Queries Apple Music -> Boidu (Spotify Canvas) only,
 * always passing [Song.albumName] when available so album animations match accurately.
 */
object CanvasLookupDesktop {
    private val cache = LinkedHashMap<String, CanvasArtwork?>(64, 0.75f, true)

    @Synchronized
    private fun getCached(key: String): Pair<Boolean, CanvasArtwork?> =
        if (cache.containsKey(key)) true to cache[key] else false to null

    @Synchronized
    private fun putCached(key: String, value: CanvasArtwork?) {
        if (cache.size >= 64) {
            val eldest = cache.entries.firstOrNull()?.key
            if (eldest != null) cache.remove(eldest)
        }
        cache[key] = value
    }

    fun search(song: Song): CanvasArtwork? {
        val title = song.title.trim()
        val artist = song.artist.trim()
        val album = song.albumName?.trim()?.takeIf { it.isNotEmpty() }
        if (title.isBlank() || artist.isBlank()) return null

        val key = "${song.videoId}|${album.orEmpty()}"
        val (hitCached, cachedVal) = getCached(key)
        if (hitCached) return cachedVal

        val providers: List<() -> CanvasArtwork?> = listOf(
            { AppleMusicCanvas.search(title, artist, album) },
            { BoiduCanvas.search(title, artist, album) },
        )

        var found: CanvasArtwork? = null
        for (lookup in providers) {
            found = runCatching { lookup() }.getOrNull()
            if (found != null && found.url.isNotBlank()) break
            found = null
        }
        putCached(key, found)
        return found
    }
}
