package com.music.zenith.desktoporiginal

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.music.zenith.data.canvas.CanvasArtwork
import com.music.zenith.data.canvas.CanvasProvider
import com.music.zenith.data.lyrics.LyricLine
import com.music.zenith.data.lyrics.LyricsSource
import com.music.zenith.data.model.Song
import com.music.zenith.data.settings.AudioQuality
import com.music.zenith.data.settings.AutomixTransitionLength
import com.music.zenith.data.settings.AutomixTransitionStyle
import com.music.zenith.data.settings.LastPlayerScreen
import com.music.zenith.data.settings.MixPairConfig
import com.music.zenith.data.settings.MixBlend
import com.music.zenith.data.settings.MixTransitionView
import com.music.zenith.data.settings.SmartAnalysis
import com.music.zenith.data.settings.TransitionWindow
import com.music.zenith.ui.player.AudioOutputDevice
import com.music.zenith.ui.player.CanvasVideoSpec
import com.music.zenith.ui.player.LyricsRomanizationResult
import com.music.zenith.ui.player.LyricsTranslationResult
import com.music.zenith.ui.player.OutputFormatUi
import com.music.zenith.ui.player.PartyUi
import com.music.zenith.ui.player.PlayerHost
import com.music.zenith.ui.player.PlayerSettingsSource
import com.music.zenith.ui.player.SystemVolume
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Installs a lightweight [PlayerHost] + [PlayerSettingsSource] so shared UI components
 * like `HomeScreen` / `TopPicksShelf` / `MadeForYouMixCard` work seamlessly on DesktopOriginal
 * without throwing `PlayerPlatform.install() was never called`.
 */
object DesktopPlayerHost : PlayerHost {

    object Settings : PlayerSettingsSource {
        override val animatedCanvas: StateFlow<Boolean> = MutableStateFlow(true)
        override val audioQualityCellular: StateFlow<AudioQuality> = MutableStateFlow(AudioQuality.HIGH)
        override val audioQualityWifi: StateFlow<AudioQuality> = MutableStateFlow(AudioQuality.HIGH)
        override val canvasOverCellular: StateFlow<Boolean> = MutableStateFlow(true)
        override val fullBleedArtwork: StateFlow<Boolean> = MutableStateFlow(false)
        override val hideSongStatus: StateFlow<Boolean> = MutableStateFlow(false)
        override val showQueueHistory: StateFlow<Boolean> = MutableStateFlow(true)
        override val hideVolumeBar: StateFlow<Boolean> = MutableStateFlow(false)
        override val hideStatusBar: StateFlow<Boolean> = MutableStateFlow(false)
        override val lastPlayerScreen: StateFlow<LastPlayerScreen> = MutableStateFlow(LastPlayerScreen.MAIN)
        override val legacyMeshGradient: StateFlow<Boolean> = MutableStateFlow(false)
        override val appleMusicBlur: StateFlow<Boolean> = MutableStateFlow(true)
        override val lyricsBlur: StateFlow<Boolean> = MutableStateFlow(true)
        override val liquidFlow: StateFlow<Boolean> = MutableStateFlow(true)
        override val lyricsOffsetMs: StateFlow<Int> = MutableStateFlow(0)
        override val lyricsSourceOrder: StateFlow<List<LyricsSource>> = MutableStateFlow(LyricsSource.offered)
        override val meteredConnection: StateFlow<Boolean?> = MutableStateFlow(false)
        override val streamCeilingOverride: StateFlow<AudioQuality?> = MutableStateFlow(null)
        override val preferUsbDac: StateFlow<Boolean> = MutableStateFlow(false)
        override val canvasProviderOrder: StateFlow<List<CanvasProvider>> = MutableStateFlow(CanvasProvider.defaultOrder)
        override val reduceAnimation: StateFlow<Boolean> = MutableStateFlow(false)
        override val coverSlideAnimation: StateFlow<Boolean> = MutableStateFlow(true)
        override val coverFluidAnimation: StateFlow<Boolean> = MutableStateFlow(false)
        override val coverMixOnlyEffects: StateFlow<Boolean> = MutableStateFlow(false)
        override val reduceDynamicBlur: StateFlow<Boolean> = MutableStateFlow(false)
        override val canvasLiveBlurPanels: StateFlow<Boolean> = MutableStateFlow(true)
        override val canvasPanelDefaultBackdrop: StateFlow<Boolean> = MutableStateFlow(false)
        override val dolbyAtmosActive: StateFlow<Boolean> = MutableStateFlow(false)
        override val showNerdStats: StateFlow<Boolean> = MutableStateFlow(false)
        override val showListenTogetherButton: StateFlow<Boolean> = MutableStateFlow(false)
        override val smartAnalysis: StateFlow<SmartAnalysis> = MutableStateFlow(SmartAnalysis())
        override val automixDetail: StateFlow<String?> = MutableStateFlow(null)
        override val smartFadeEnabled: StateFlow<Boolean> = MutableStateFlow(true)
        override val smartMixInProgress: StateFlow<Boolean> = MutableStateFlow(false)
        override val crossfadeRunning: StateFlow<Boolean> = MutableStateFlow(false)
        override val skipCrossfadeMs: StateFlow<Long> = MutableStateFlow(0L)
        override val mixFadeMs: StateFlow<Long> = MutableStateFlow(0L)
        override val mixIncomingArtworkUrl: StateFlow<String?> = MutableStateFlow(null)
        override val smartMixBlend: StateFlow<MixBlend?> = MutableStateFlow(null)
        override val smartMixView: StateFlow<MixTransitionView?> = MutableStateFlow(null)
        override val smartMixProgress: StateFlow<Float> = MutableStateFlow(0f)
        override val mixPreview: StateFlow<MixTransitionView?> = MutableStateFlow(null)
        override val mixPairConfigs: StateFlow<Map<String, MixPairConfig>> = MutableStateFlow(emptyMap())
        override val mixCustomizablePair: StateFlow<String?> = MutableStateFlow(null)
        override val automixTransitionStyle: StateFlow<AutomixTransitionStyle> = MutableStateFlow(AutomixTransitionStyle.AUTO)
        override val automixTransitionLength: StateFlow<AutomixTransitionLength> = MutableStateFlow(AutomixTransitionLength.SHORT)
        override val smartTransitionWindow: StateFlow<TransitionWindow?> = MutableStateFlow(null)
        override val spotifyCanvasAutoHide: StateFlow<Boolean> = MutableStateFlow(false)
        override val syncedLyrics: StateFlow<Boolean> = MutableStateFlow(true)
        override val lyricStrip: StateFlow<Boolean> = MutableStateFlow(false)
        override val translationLanguage: StateFlow<String> = MutableStateFlow("th")
        override val versionAlignmentInProgress: StateFlow<Boolean> = MutableStateFlow(false)

        override fun setLastPlayerScreen(value: LastPlayerScreen) = Unit
        override fun setLyricsOffsetMs(value: Int) = Unit
        override fun setMixEditorWanted(value: Boolean) = Unit
        override fun setMixPairConfig(outId: String, inId: String, config: MixPairConfig?) = Unit
        override fun setMixPoint(trackId: String, isOut: Boolean, seconds: Double?) = Unit
        override val mixPreviewPlaying: StateFlow<Boolean> = MutableStateFlow(false)
        override fun requestMixPreview(outId: String, inId: String, fromSeconds: Double?) = Unit
    }

    override val settings: PlayerSettingsSource = Settings

    override fun cachedCanvas(song: Song): CanvasArtwork? = null

    override suspend fun canvasFor(song: Song): CanvasArtwork? = null

    @Composable
    override fun CanvasVideo(spec: CanvasVideoSpec, modifier: Modifier) = Unit

    @Composable
    override fun rememberRemoteArtworkUrl(song: Song?): String? = song?.thumbnailUrl

    override val volume: SystemVolume = object : SystemVolume {
        override val level: StateFlow<Float> = MutableStateFlow(1f)
        override fun set(level: Float) = Unit
        override fun refresh() = Unit
    }

    @Composable
    override fun rememberAudioOutputs(): List<AudioOutputDevice> = emptyList()

    @Composable
    override fun rememberOutputPicker(onOpen: () -> Unit): () -> Unit = onOpen

    override fun selectAudioOutput(id: Int?) = Unit

    override val outputFormat: StateFlow<OutputFormatUi> = MutableStateFlow(OutputFormatUi())

    override val party: StateFlow<PartyUi> = MutableStateFlow(PartyUi())

    override suspend fun translateLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsTranslationResult = LyricsTranslationResult.Unavailable

    override suspend fun romanizeLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsRomanizationResult = LyricsRomanizationResult.Unavailable

    override fun showMessage(message: String) = Unit

    @Composable
    override fun AudioPipelineDialog(hazeState: HazeState, isPlaying: Boolean, onDismiss: () -> Unit) = Unit
}
