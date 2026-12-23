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

    private val TITLE_NOISE = Regex(
        """\s*[\(\[](?:official\s*(?:music\s*)?(?:video|audio|mv|visualizer|lyric\s*video)|lyrics?|audio|mv|4k|hd|explicit|clean)[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val ARTIST_NOISE = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)

    fun search(song: Song): CanvasArtwork? {
        val rawTitle = song.title.trim()
        val rawArtist = song.artist.trim()
        val title = rawTitle.replace(TITLE_NOISE, "").trim().ifEmpty { rawTitle }
        val artist = rawArtist.replace(ARTIST_NOISE, "").trim().ifEmpty { rawArtist }
        val album = song.albumName?.trim()?.takeIf { it.isNotEmpty() }
        if (title.isBlank() || artist.isBlank()) return null

        val key = "${song.videoId}|${album.orEmpty()}"
        val (hitCached, cachedVal) = getCached(key)
        if (hitCached) return cachedVal

        val providers: List<() -> CanvasArtwork?> = listOf(
            { AppleMusicCanvas.search(title, artist, album) },
            { if (album != null) AppleMusicCanvas.search(title, artist, null) else null },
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
