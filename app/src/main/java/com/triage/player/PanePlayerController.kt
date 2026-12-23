package com.triage.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PanePlaybackState(
    val paneIndex: Int,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val isMuted: Boolean = false,
    val stream: ResolvedStream? = null,
    val errorMessage: String? = null
)

@OptIn(UnstableApi::class)
class PanePlayerController(
    context: Context,
    val paneIndex: Int,
    private val sharedCacheDataSourceFactory: DataSource.Factory
) {
    private val _state = MutableStateFlow(PanePlaybackState(paneIndex = paneIndex))
    val state: StateFlow<PanePlaybackState> = _state.asStateFlow()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(sharedCacheDataSourceFactory))
        .setLoadControl(
            DefaultLoadControl.Builder()
                // Aggressive pre-buffer window (15s min, 90s max) stored into shared SimpleCache
                .setBufferDurationsMs(
                    /* minBufferMs = */ 15_000,
                    /* maxBufferMs = */ 90_000,
                    /* bufferForPlaybackMs = */ 1_000,
                    /* bufferForPlaybackAfterRebufferMs = */ 2_000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        )
        .build()
        .apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = false
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(isPlaying = isPlaying) }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    _state.update {
                        it.copy(
                            isLoading = playbackState == Player.STATE_BUFFERING,
                            durationMs = duration.coerceAtLeast(it.stream?.durationMs ?: 0L)
                        )
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    _state.update {
                        it.copy(
                            isLoading = false,
                            isPlaying = false,
                            errorMessage = error.errorCodeName
                        )
                    }
                }
            })
        }

    fun loadStream(stream: ResolvedStream, autoPlay: Boolean = false, captionUrl: String? = null) {
        val progressiveFactory = ProgressiveMediaSource.Factory(sharedCacheDataSourceFactory)

        val videoItem = MediaItem.Builder()
            .setUri(Uri.parse(stream.videoUrl))
            // Stable cache key per videoId + resolution so panes share disk chunks
            .setCustomCacheKey("${stream.videoId}_v_${stream.resolutionLabel}")
            .build()

        val videoSource = progressiveFactory.createMediaSource(videoItem)
        val sources = mutableListOf(videoSource)

        stream.audioUrl?.let { audioUri ->
            val audioItem = MediaItem.Builder()
                .setUri(Uri.parse(audioUri))
                .setCustomCacheKey("${stream.videoId}_a")
                .build()
            sources += progressiveFactory.createMediaSource(audioItem)
        }

        val chosenCaption = captionUrl ?: stream.captions.firstOrNull { it.languageCode.startsWith("en") }?.vttUrl
        if (!chosenCaption.isNullOrBlank()) {
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(chosenCaption))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("en")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            sources += SingleSampleMediaSource.Factory(sharedCacheDataSourceFactory)
                .createMediaSource(subConfig, C.TIME_UNSET)
        }

        val finalMediaSource = if (sources.size == 1) {
            sources.first()
        } else {
            MergingMediaSource(*sources.toTypedArray())
        }

        _state.update {
            it.copy(
                isLoading = true,
                stream = stream,
                durationMs = stream.durationMs,
                positionMs = 0L,
                bufferedPositionMs = 0L,
                errorMessage = null
            )
        }

        player.setMediaSource(finalMediaSource)
        player.prepare()
        player.playWhenReady = autoPlay
    }

    fun pollProgress() {
        val dur = player.duration.takeIf { it > 0 } ?: _state.value.durationMs
        _state.update {
            it.copy(
                positionMs = player.currentPosition.coerceAtLeast(0L),
                bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0L),
                durationMs = dur
            )
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun pause() {
        player.pause()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(1L))
        player.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    fun seekBy(deltaMs: Long) {
        seekTo(player.currentPosition + deltaMs)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 16.0f)
        player.playbackParameters = PlaybackParameters(clamped)
        _state.update { it.copy(speed = clamped) }
    }

    fun toggleMute() {
        val nextMuted = !_state.value.isMuted
        player.volume = if (nextMuted) 0f else 1f
        _state.update { it.copy(isMuted = nextMuted) }
    }

    fun release() {
        player.release()
    }
}
