package com.music.zenith.desktoporiginal

import com.music.zenith.data.model.Song
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

data class SongListenEntry(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbUrl: String? = null,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

data class ArtistListenEntry(
    val name: String,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

data class GenreListenEntry(
    val genre: String,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

data class StatsPeriodSummary(
    val periodLabel: String,
    val totalListenMs: Long,
    val totalPlays: Int,
    val topSongs: List<SongListenEntry>,
    val topArtists: List<ArtistListenEntry>,
    val feedbackCount: Int,
    val smoothCount: Int,
    val clashingCount: Int,
    val topGenres: List<GenreListenEntry> = emptyList(),
    val listeningHours: Map<Int, Long> = emptyMap(),
)

data class AutoMixFeedbackPrompt(
    val seq: Int,
    val fromId: String,
    val fromTitle: String,
    val toId: String,
    val toTitle: String,
    val bpmA: Double,
    val bpmB: Double,
    val djMode: String,
    val style: String,
    val durationSec: Double,
    val bpmDiff: Double = 0.0,
    val keyDiff: Int = 0,
    val energyA: Double = 0.0,
    val energyB: Double = 0.0,
    val outSec: Double = 0.0,
    val outBeat: Int = 0,
    val inSec: Double = 0.0,
    val inBeat: Int = 0,
    val crossfadeSec: Double = durationSec,
)

@Serializable
private data class StoredSongStat(
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbUrl: String? = null,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

@Serializable
private data class StoredArtistStat(
    val name: String,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

@Serializable
private data class StoredGenreStat(
    val genre: String,
    val listenMs: Long = 0L,
    val plays: Int = 0,
)

@Serializable
private data class MonthlyStatsFile(
    val month: String,
    val totalListenMs: Long = 0L,
    val totalPlays: Int = 0,
    val songs: MutableMap<String, StoredSongStat> = mutableMapOf(),
    val artists: MutableMap<String, StoredArtistStat> = mutableMapOf(),
    val genres: MutableMap<String, StoredGenreStat> = mutableMapOf(),
    val hours: MutableMap<Int, Long> = mutableMapOf(),
)

@Serializable
data class MonthlyDelta(
    val totalPlays: Int = 0,
    val totalListenMs: Long = 0L,
    val songs: Map<String, Long> = emptyMap(),
    val artists: Map<String, Long> = emptyMap(),
    val genres: Map<String, Long> = emptyMap(),
    val hours: Map<Int, Long> = emptyMap(),
)

@Serializable
private data class MutableMonthlyDelta(
    var totalPlays: Int = 0,
    var totalListenMs: Long = 0L,
    val songs: MutableMap<String, Long> = mutableMapOf(),
    val artists: MutableMap<String, Long> = mutableMapOf(),
    val genres: MutableMap<String, Long> = mutableMapOf(),
    val hours: MutableMap<Int, Long> = mutableMapOf(),
) {
    fun toImmutable(): MonthlyDelta = MonthlyDelta(
        totalPlays = totalPlays,
        totalListenMs = totalListenMs,
        songs = songs.toMap(),
        artists = artists.toMap(),
        genres = genres.toMap(),
        hours = hours.toMap(),
    )
}

@Serializable
private data class DeltaLedgerFile(
    val months: MutableMap<String, MutableMonthlyDelta> = mutableMapOf(),
)

object DesktopListeningStats {
    private val statsDir = File(System.getProperty("user.home"), ".zenith_stats")
    private val deviceIdFile = File(System.getProperty("user.home"), ".zenith_device_id")
    private val deltaFile = File(System.getProperty("user.home"), ".zenith_stats_delta.json")
    private val monthFmt = DateTimeFormatter.ofPattern("yyyy-MM")
    private val lock = Any()
    private val cache = mutableMapOf<String, MonthlyStatsFile>()
    private var deltaLedger: DeltaLedgerFile? = null
    private var dirty = false
    private var deltaDirty = false
    private var cachedDeviceId: String? = null
    private var cachedUserHash: String? = null

    fun deviceId(): String = synchronized(lock) {
        cachedDeviceId?.let { return it }
        val existing = runCatching {
            if (deviceIdFile.exists()) deviceIdFile.readText(Charsets.UTF_8).trim() else ""
        }.getOrDefault("")
        val valid = existing.takeIf { it.length in 8..64 && it.all { ch -> ch.isLetterOrDigit() || ch == '-' } }
        if (valid != null) {
            cachedDeviceId = valid
            return valid
        }
        val created = UUID.randomUUID().toString()
        runCatching { deviceIdFile.writeText(created, Charsets.UTF_8) }
        cachedDeviceId = created
        created
    }

    fun userHash(): String = synchronized(lock) {
        cachedUserHash?.let { return it }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(deviceId().toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }
        cachedUserHash = digest
        digest
    }

    private fun currentMonthKey(): String = LocalDate.now().format(monthFmt)

    private fun loadMonthLocked(monthKey: String): MonthlyStatsFile {
        cache[monthKey]?.let { return it }
        val file = File(statsDir, "$monthKey.json")
        val loaded = if (file.exists()) {
            runCatching {
                json.decodeFromString(MonthlyStatsFile.serializer(), file.readText(Charsets.UTF_8))
            }.getOrNull()
        } else null
        val resolved = loaded ?: MonthlyStatsFile(month = monthKey)
        cache[monthKey] = resolved
        return resolved
    }

    private fun loadDeltaLocked(): DeltaLedgerFile {
        deltaLedger?.let { return it }
        val loaded = if (deltaFile.exists()) {
            runCatching {
                json.decodeFromString(DeltaLedgerFile.serializer(), deltaFile.readText(Charsets.UTF_8))
            }.getOrNull()
        } else null
        val resolved = loaded ?: DeltaLedgerFile()
        deltaLedger = resolved
        return resolved
    }

    fun recordTick(song: Song, deltaMs: Long, isNewPlay: Boolean, genre: String = "Music") {
        if (song.videoId.isBlank() && song.title.isBlank()) return
        val safeDelta = deltaMs.coerceIn(0L, 60_000L)
        if (safeDelta == 0L && !isNewPlay) return
        val hourOfDay = LocalTime.now().hour.coerceIn(0, 23)
        val genreKey = genre.trim().ifBlank { "Music" }
        synchronized(lock) {
            val monthKey = currentMonthKey()
            val cur = loadMonthLocked(monthKey)
            val songKey = song.videoId.ifBlank { song.title }
            val prevSong = cur.songs[songKey] ?: StoredSongStat(
                videoId = song.videoId,
                title = song.title,
                artist = song.artist,
                thumbUrl = song.thumbnailUrl,
            )
            cur.songs[songKey] = prevSong.copy(
                title = song.title.ifBlank { prevSong.title },
                artist = song.artist.ifBlank { prevSong.artist },
                thumbUrl = song.thumbnailUrl ?: prevSong.thumbUrl,
                listenMs = prevSong.listenMs + safeDelta,
                plays = prevSong.plays + if (isNewPlay) 1 else 0,
            )

            val artistKey = song.artist.trim().ifBlank { "Unknown Artist" }
            val prevArtist = cur.artists[artistKey] ?: StoredArtistStat(name = artistKey)
            cur.artists[artistKey] = prevArtist.copy(
                listenMs = prevArtist.listenMs + safeDelta,
                plays = prevArtist.plays + if (isNewPlay) 1 else 0,
            )

            val prevGenre = cur.genres[genreKey] ?: StoredGenreStat(genre = genreKey)
            cur.genres[genreKey] = prevGenre.copy(
                listenMs = prevGenre.listenMs + safeDelta,
                plays = prevGenre.plays + if (isNewPlay) 1 else 0,
            )
            cur.hours[hourOfDay] = (cur.hours[hourOfDay] ?: 0L) + safeDelta

            val updated = cur.copy(
                totalListenMs = cur.totalListenMs + safeDelta,
                totalPlays = cur.totalPlays + if (isNewPlay) 1 else 0,
            )
            cache[monthKey] = updated
            dirty = true

            // Accumulate unsynced increments for atomic Firestore sync
            val ledger = loadDeltaLocked()
            val md = ledger.months.getOrPut(monthKey) { MutableMonthlyDelta() }
            if (isNewPlay) md.totalPlays += 1
            md.totalListenMs += safeDelta
            md.songs[songKey] = (md.songs[songKey] ?: 0L) + safeDelta
            md.artists[artistKey] = (md.artists[artistKey] ?: 0L) + safeDelta
            md.genres[genreKey] = (md.genres[genreKey] ?: 0L) + safeDelta
            md.hours[hourOfDay] = (md.hours[hourOfDay] ?: 0L) + safeDelta
            deltaDirty = true
        }
    }

    fun flush() {
        synchronized(lock) {
            if (dirty) {
                runCatching {
                    if (!statsDir.exists()) statsDir.mkdirs()
                    for ((monthKey, data) in cache) {
                        val file = File(statsDir, "$monthKey.json")
                        file.writeText(json.encodeToString(MonthlyStatsFile.serializer(), data), Charsets.UTF_8)
                    }
                    dirty = false
                }
            }
            if (deltaDirty) {
                runCatching {
                    val ledger = loadDeltaLocked()
                    deltaFile.writeText(json.encodeToString(DeltaLedgerFile.serializer(), ledger), Charsets.UTF_8)
                    deltaDirty = false
                }
            }
        }
    }

    fun deltasSnapshot(): Map<String, MonthlyDelta> = synchronized(lock) {
        loadDeltaLocked().months.mapValues { (_, v) -> v.toImmutable() }
    }

    fun clearSyncedDelta(monthKey: String, synced: MonthlyDelta) {
        synchronized(lock) {
            val ledger = loadDeltaLocked()
            val cur = ledger.months[monthKey] ?: return
            cur.totalPlays = (cur.totalPlays - synced.totalPlays).coerceAtLeast(0)
            cur.totalListenMs = (cur.totalListenMs - synced.totalListenMs).coerceAtLeast(0L)
            for ((k, v) in synced.songs) {
                val rem = (cur.songs[k] ?: 0L) - v
                if (rem <= 0L) cur.songs.remove(k) else cur.songs[k] = rem
            }
            for ((k, v) in synced.artists) {
                val rem = (cur.artists[k] ?: 0L) - v
                if (rem <= 0L) cur.artists.remove(k) else cur.artists[k] = rem
            }
            for ((k, v) in synced.genres) {
                val rem = (cur.genres[k] ?: 0L) - v
                if (rem <= 0L) cur.genres.remove(k) else cur.genres[k] = rem
            }
            for ((k, v) in synced.hours) {
                val rem = (cur.hours[k] ?: 0L) - v
                if (rem <= 0L) cur.hours.remove(k) else cur.hours[k] = rem
            }
            if (cur.totalPlays == 0 && cur.totalListenMs == 0L) {
                ledger.months.remove(monthKey)
            }
            deltaDirty = true
            runCatching {
                deltaFile.writeText(json.encodeToString(DeltaLedgerFile.serializer(), ledger), Charsets.UTF_8)
                deltaDirty = false
            }
        }
    }

    fun availableMonths(): List<String> = synchronized(lock) {
        val fromDisk = statsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.map { it.nameWithoutExtension }
            .orEmpty()
        (fromDisk + cache.keys + currentMonthKey()).distinct().sortedDescending()
    }

    fun availableYears(): List<String> =
        availableMonths().mapNotNull { it.takeIf { m -> m.length >= 4 }?.substring(0, 4) }.distinct().sortedDescending()

    private fun aggregate(periodLabel: String, months: List<MonthlyStatsFile>): StatsPeriodSummary {
        var totalMs = 0L
        var totalPlays = 0
        val songMap = mutableMapOf<String, SongListenEntry>()
        val artistMap = mutableMapOf<String, ArtistListenEntry>()
        val genreMap = mutableMapOf<String, GenreListenEntry>()
        val hourMap = mutableMapOf<Int, Long>()
        for (m in months) {
            totalMs += m.totalListenMs
            totalPlays += m.totalPlays
            for ((k, s) in m.songs) {
                val prev = songMap[k]
                songMap[k] = if (prev == null) {
                    SongListenEntry(s.videoId, s.title, s.artist, s.thumbUrl, s.listenMs, s.plays)
                } else {
                    prev.copy(
                        listenMs = prev.listenMs + s.listenMs,
                        plays = prev.plays + s.plays,
                        thumbUrl = prev.thumbUrl ?: s.thumbUrl,
                    )
                }
            }
            for ((k, a) in m.artists) {
                val prev = artistMap[k]
                artistMap[k] = if (prev == null) {
                    ArtistListenEntry(a.name, a.listenMs, a.plays)
                } else {
                    prev.copy(listenMs = prev.listenMs + a.listenMs, plays = prev.plays + a.plays)
                }
            }
            for ((k, g) in m.genres) {
                val prev = genreMap[k]
                genreMap[k] = if (prev == null) {
                    GenreListenEntry(g.genre, g.listenMs, g.plays)
                } else {
                    prev.copy(listenMs = prev.listenMs + g.listenMs, plays = prev.plays + g.plays)
                }
            }
            for ((h, ms) in m.hours) {
                hourMap[h] = (hourMap[h] ?: 0L) + ms
            }
        }
        val (fbCount, smooth, clashing) = AutoMixFeedbackStore.counts()
        return StatsPeriodSummary(
            periodLabel = periodLabel,
            totalListenMs = totalMs,
            totalPlays = totalPlays,
            topSongs = songMap.values.sortedWith(compareByDescending<SongListenEntry> { it.listenMs }.thenByDescending { it.plays }).take(25),
            topArtists = artistMap.values.sortedWith(compareByDescending<ArtistListenEntry> { it.listenMs }.thenByDescending { it.plays }).take(25),
            feedbackCount = fbCount,
            smoothCount = smooth,
            clashingCount = clashing,
            topGenres = genreMap.values.sortedWith(compareByDescending<GenreListenEntry> { it.listenMs }.thenByDescending { it.plays }).take(12),
            listeningHours = hourMap.toMap(),
        )
    }

    fun summarizeMonth(monthKey: String): StatsPeriodSummary = synchronized(lock) {
        val label = runCatching {
            val ym = YearMonth.parse(monthKey, monthFmt)
            ym.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        }.getOrDefault(monthKey)
        aggregate(label, listOf(loadMonthLocked(monthKey)))
    }

    fun summarizeYear(yearKey: String): StatsPeriodSummary = synchronized(lock) {
        val matching = availableMonths().filter { it.startsWith(yearKey) }.map { loadMonthLocked(it) }
        aggregate("Year $yearKey", matching)
    }

    fun summarizeAllTime(): StatsPeriodSummary = synchronized(lock) {
        val all = availableMonths().map { loadMonthLocked(it) }
        aggregate("All-Time", all)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            hrs > 0 -> "${hrs}h ${mins}m"
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun missingLyricsCount(): Int = runCatching {
        if (!MISSING_LYRICS_FILE.exists()) return 0
        val lines = MISSING_LYRICS_FILE.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        if (lines.isEmpty()) 0 else (lines.size - 1).coerceAtLeast(0)
    }.getOrDefault(0)
}

object AutoMixFeedbackStore {
    private val file = File(System.getProperty("user.home"), ".zenith_automix_feedback.jsonl")
    private val mixEventsJsonl = File(System.getProperty("user.home"), ".zenith_mix_events.jsonl")
    private val mixEventsCsv = File(System.getProperty("user.home"), ".zenith_mix_events.csv")
    private val lock = Any()
    private var lastHandledSeq = 0
    private var mixesSinceLastPrompt = 0
    private var lastPromptAtMs = 0L
    private var lastCompletedMixAtMs = 0L
    private var lastCompletedPrompt: AutoMixFeedbackPrompt? = null
    private var earlySkipRecordedForSeq = 0

    private fun parsePrompt(seq: Int, meta: JsonObject): AutoMixFeedbackPrompt {
        val bpmA = meta["bpm_a"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val bpmB = meta["bpm_b"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        val dur = meta["duration_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        return AutoMixFeedbackPrompt(
            seq = seq,
            fromId = meta["from_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            fromTitle = meta["from_title"]?.jsonPrimitive?.contentOrNull ?: "Previous Track",
            toId = meta["to_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            toTitle = meta["to_title"]?.jsonPrimitive?.contentOrNull ?: "Next Track",
            bpmA = bpmA,
            bpmB = bpmB,
            djMode = meta["dj_mode"]?.jsonPrimitive?.contentOrNull ?: "smart",
            style = meta["style"]?.jsonPrimitive?.contentOrNull ?: "blend",
            durationSec = dur,
            bpmDiff = meta["bpm_diff"]?.jsonPrimitive?.doubleOrNull ?: abs(bpmA - bpmB),
            keyDiff = meta["key_diff"]?.jsonPrimitive?.intOrNull ?: 0,
            energyA = meta["energy_a"]?.jsonPrimitive?.doubleOrNull ?: 0.5,
            energyB = meta["energy_b"]?.jsonPrimitive?.doubleOrNull ?: 0.5,
            outSec = meta["out_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            outBeat = meta["out_beat"]?.jsonPrimitive?.intOrNull ?: 0,
            inSec = meta["in_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            inBeat = meta["in_beat"]?.jsonPrimitive?.intOrNull ?: 0,
            crossfadeSec = meta["crossfade_sec"]?.jsonPrimitive?.doubleOrNull ?: dur,
        )
    }

    fun noteMixCompleted(seq: Int, meta: JsonObject?) {
        if (seq <= 0 || meta == null) return
        synchronized(lock) {
            if (lastCompletedPrompt?.seq != seq) {
                lastCompletedMixAtMs = System.currentTimeMillis()
                lastCompletedPrompt = parsePrompt(seq, meta)
            }
        }
    }

    fun counts(): Triple<Int, Int, Int> = synchronized(lock) {
        if (!file.exists()) return Triple(0, 0, 0)
        var total = 0
        var smooth = 0
        var clashing = 0
        runCatching {
            file.forEachLine(Charsets.UTF_8) { line ->
                if (line.isBlank()) return@forEachLine
                val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEachLine
                total++
                if (obj["rating"]?.jsonPrimitive?.contentOrNull == "smooth") smooth++ else clashing++
            }
        }
        Triple(total, smooth, clashing)
    }

    fun recordRating(prompt: AutoMixFeedbackPrompt, smooth: Boolean) {
        synchronized(lock) {
            runCatching {
                val obj = buildJsonObject {
                    put("ts", System.currentTimeMillis())
                    put("seq", prompt.seq)
                    put("rating", if (smooth) "smooth" else "clashing")
                    put("from_id", prompt.fromId)
                    put("from_title", prompt.fromTitle)
                    put("to_id", prompt.toId)
                    put("to_title", prompt.toTitle)
                    put("bpm_a", prompt.bpmA)
                    put("bpm_b", prompt.bpmB)
                    put("dj_mode", prompt.djMode)
                    put("style", prompt.style)
                    put("duration_sec", prompt.durationSec)
                }
                file.appendText(obj.toString() + "\n", Charsets.UTF_8)
            }
        }
    }

    fun recordMixEvent(prompt: AutoMixFeedbackPrompt, rating: Int, skipEarly: Boolean) {
        synchronized(lock) {
            runCatching {
                val row = buildJsonObject {
                    put("ts", System.currentTimeMillis())
                    put("user_hash", DesktopListeningStats.userHash())
                    put("bpm_a", prompt.bpmA)
                    put("bpm_b", prompt.bpmB)
                    put("bpm_diff", prompt.bpmDiff)
                    put("key_diff", prompt.keyDiff)
                    put("energy_a", prompt.energyA)
                    put("energy_b", prompt.energyB)
                    put("out_sec", prompt.outSec)
                    put("out_beat", prompt.outBeat)
                    put("in_sec", prompt.inSec)
                    put("in_beat", prompt.inBeat)
                    put("crossfade_sec", prompt.crossfadeSec)
                    put("dj_mode", prompt.djMode)
                    put("style", prompt.style)
                    put("skip_early", skipEarly)
                    put("rating", rating)
                }
                mixEventsJsonl.appendText(row.toString() + "\n", Charsets.UTF_8)
                if (!mixEventsCsv.exists()) {
                    mixEventsCsv.writeText(
                        "ts,user_hash,bpm_a,bpm_b,bpm_diff,key_diff,energy_a,energy_b,out_sec,out_beat,in_sec,in_beat,crossfade_sec,dj_mode,style,skip_early,rating\n",
                        Charsets.UTF_8,
                    )
                }
                val csvLine = listOf(
                    System.currentTimeMillis(),
                    DesktopListeningStats.userHash(),
                    prompt.bpmA,
                    prompt.bpmB,
                    prompt.bpmDiff,
                    prompt.keyDiff,
                    prompt.energyA,
                    prompt.energyB,
                    prompt.outSec,
                    prompt.outBeat,
                    prompt.inSec,
                    prompt.inBeat,
                    prompt.crossfadeSec,
                    prompt.djMode,
                    prompt.style,
                    skipEarly,
                    rating,
                ).joinToString(",")
                mixEventsCsv.appendText(csvLine + "\n", Charsets.UTF_8)
            }
        }
    }

    fun checkAndRecordEarlySkipIfWithin10s(): AutoMixFeedbackPrompt? {
        val prompt = synchronized(lock) {
            val p = lastCompletedPrompt ?: return null
            if (earlySkipRecordedForSeq == p.seq) return null
            val elapsed = System.currentTimeMillis() - lastCompletedMixAtMs
            if (elapsed !in 0L..10_000L) return null
            earlySkipRecordedForSeq = p.seq
            p
        }
        recordMixEvent(prompt, rating = -1, skipEarly = true)
        return prompt
    }

    fun maybeCreatePrompt(
        seq: Int,
        meta: JsonObject?,
        enabled: Boolean,
        alreadyOpen: Boolean,
    ): AutoMixFeedbackPrompt? = synchronized(lock) {
        if (seq <= lastHandledSeq) return null
        lastHandledSeq = seq
        mixesSinceLastPrompt++
        if (!enabled || alreadyOpen || meta == null) return null
        val now = System.currentTimeMillis()
        if (mixesSinceLastPrompt < 2) return null
        if (lastPromptAtMs > 0L && (now - lastPromptAtMs) < 8 * 60_000L) return null
        if (Random.nextFloat() >= 0.30f) return null
        mixesSinceLastPrompt = 0
        lastPromptAtMs = now
        parsePrompt(seq, meta)
    }
}

object OnlineTelemetrySync {
    private val outboxFile = File(System.getProperty("user.home"), ".zenith_telemetry_outbox.jsonl")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private fun appendOutbox(payload: String) {
        synchronized(lock) {
            runCatching { outboxFile.appendText(payload + "\n", Charsets.UTF_8) }
        }
    }

    private fun isTrustedTelemetryUrl(raw: String): Boolean {
        val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase() in setOf("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app")
    }

    private suspend fun postJson(url: String, body: String): Boolean = runCatching {
        if (!isTrustedTelemetryUrl(url)) return@runCatching false
        val resp = http.post(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        resp.status.value in 200..299
    }.getOrDefault(false)

    fun enqueueFeedback(prompt: AutoMixFeedbackPrompt, smooth: Boolean, syncUrl: String, enabled: Boolean) {
        val payload = buildJsonObject {
            put("deviceId", DesktopListeningStats.deviceId())
            put("kind", "automix_feedback")
            put("ts", System.currentTimeMillis())
            put("rating", if (smooth) "smooth" else "clashing")
            put("fromId", prompt.fromId)
            put("fromTitle", prompt.fromTitle)
            put("toId", prompt.toId)
            put("toTitle", prompt.toTitle)
            put("bpmA", prompt.bpmA)
            put("bpmB", prompt.bpmB)
            put("djMode", prompt.djMode)
            put("style", prompt.style)
            put("durationSec", prompt.durationSec)
        }.toString()
        if (!enabled || syncUrl.isBlank()) {
            appendOutbox(payload)
            return
        }
        scope.launch {
            if (!postJson(syncUrl, payload)) {
                appendOutbox(payload)
            }
        }
    }

    fun enqueueMixEvent(
        prompt: AutoMixFeedbackPrompt,
        rating: Int,
        skipEarly: Boolean,
        syncUrl: String,
        enabled: Boolean,
    ) {
        val payload = buildJsonObject {
            put("deviceId", DesktopListeningStats.deviceId())
            put("userHash", DesktopListeningStats.userHash())
            put("kind", "mix_event")
            put("ts", System.currentTimeMillis())
            put("rating", rating)
            put("skipEarly", skipEarly)
            put("fromTitle", prompt.fromTitle.take(120))
            put("toTitle", prompt.toTitle.take(120))
            put("bpmA", prompt.bpmA)
            put("bpmB", prompt.bpmB)
            put("bpmDiff", prompt.bpmDiff)
            put("keyDiff", prompt.keyDiff)
            put("energyA", prompt.energyA)
            put("energyB", prompt.energyB)
            put("outSec", prompt.outSec)
            put("outBeat", prompt.outBeat)
            put("inSec", prompt.inSec)
            put("inBeat", prompt.inBeat)
            put("crossfadeSec", prompt.crossfadeSec)
            put("djMode", prompt.djMode)
            put("style", prompt.style)
        }.toString()
        if (!enabled || syncUrl.isBlank()) {
            appendOutbox(payload)
            return
        }
        scope.launch {
            if (!postJson(syncUrl, payload)) {
                appendOutbox(payload)
            }
        }
    }

    fun syncNow(syncUrl: String, onResult: (String) -> Unit) {
        if (syncUrl.isBlank()) {
            onResult("Sync URL is empty")
            return
        }
        scope.launch {
            DesktopListeningStats.flush()
            val remaining = mutableListOf<String>()
            val pending = synchronized(lock) {
                if (outboxFile.exists()) outboxFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
            }
            for (line in pending) {
                if (!postJson(syncUrl, line)) {
                    remaining.add(line)
                }
            }
            synchronized(lock) {
                runCatching {
                    if (remaining.isEmpty()) {
                        if (outboxFile.exists()) outboxFile.delete()
                    } else {
                        outboxFile.writeText(remaining.joinToString("\n") + "\n", Charsets.UTF_8)
                    }
                }
            }

            val deltas = DesktopListeningStats.deltasSnapshot()
            var allOk = true
            var syncedPlays = 0
            for ((monthKey, delta) in deltas) {
                val incPayload = buildJsonObject {
                    put("deviceId", DesktopListeningStats.deviceId())
                    put("userHash", DesktopListeningStats.userHash())
                    put("kind", "listening_increment")
                    put("month", monthKey)
                    put("totalPlays", delta.totalPlays)
                    put("totalMinutes", delta.totalListenMs / 60_000.0)
                    putJsonObject("topSongs") {
                        delta.songs.entries.sortedByDescending { it.value }.take(25).forEach { (k, v) -> put(k, v) }
                    }
                    putJsonObject("topArtists") {
                        delta.artists.entries.sortedByDescending { it.value }.take(25).forEach { (k, v) -> put(k, v) }
                    }
                    putJsonObject("topGenres") {
                        delta.genres.entries.sortedByDescending { it.value }.take(12).forEach { (k, v) -> put(k, v) }
                    }
                    putJsonObject("listeningHours") {
                        delta.hours.forEach { (h, v) -> put("%02d".format(h), v) }
                    }
                }.toString()
                if (postJson(syncUrl, incPayload)) {
                    DesktopListeningStats.clearSyncedDelta(monthKey, delta)
                    syncedPlays += delta.totalPlays
                } else {
                    allOk = false
                }
            }

            onResult(
                if (allOk) "Synced (${syncedPlays} new plays · ${remaining.size} queued)"
                else "Offline — queued locally (${remaining.size} pending)",
            )
        }
    }
}
