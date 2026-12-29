package com.vega.media.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.vega.media.core.AppPrefs
import com.vega.media.core.MediaItem
import com.vega.media.core.MediaProgress
import com.vega.media.core.PlayInfo
import com.vega.media.core.PrevAction
import com.vega.media.core.VegaApi
import com.vega.media.core.clampSeek
import com.vega.media.core.libraryLabel
import com.vega.media.core.nextTrackIndex
import com.vega.media.core.normalizeSpeed
import com.vega.media.core.prevAction
import com.vega.media.core.resumePositionMs
import com.vega.media.core.shouldSaveProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Identifies the playlist an audio queue was started from. */
data class PlaylistRef(val library: String, val path: String, val name: String, val cover: String = "")

data class AudioUiState(
    val currentId: Long = -1,
    val title: String = "",
    val playlistName: String = "",
    val cover: String = "",
    val library: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val preparing: PlayInfo? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val index: Int = 0,
    val queueSize: Int = 0,
    val error: String? = null,
) {
    val active: Boolean get() = currentId > 0
    val hasPrev: Boolean get() = index > 0
    val hasNext: Boolean get() = index < queueSize - 1
}

/**
 * Single app-wide audiobook player. Owned by the Application container so the
 * UI and the MediaSessionService share one ExoPlayer instance; the service
 * keeps playback running in the background with a media notification.
 */
@OptIn(UnstableApi::class)
class AudioController(
    context: Context,
    private val apiProvider: () -> VegaApi?,
    private val prefs: AppPrefs,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var queue: List<MediaItem> = emptyList()
    private var playlist: PlaylistRef? = null
    private var index = 0
    private var gen = 0

    /** Latest known progress of tracks played in this session, so going back resumes where the listener stopped. */
    private val progressMap = HashMap<Long, MediaProgress>()

    private var loadedId = -1L
    private var durationMs = 0L
    private var started = false
    private var ended = false
    private var lastSaveAt = 0L
    private var lastSavedPos = 0L
    private var prepareJob: Job? = null
    private var retryJob: Job? = null

    private val _state = MutableStateFlow(AudioUiState(speed = prefs.playbackSpeed))
    val state: StateFlow<AudioUiState> = _state.asStateFlow()

    val player: ExoPlayer by lazy {
        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VegaDataSourceFactory(apiProvider)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true, // pause on audio focus loss, duck, resume
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
            .also { exo ->
                exo.repeatMode = Player.REPEAT_MODE_OFF
                exo.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _state.update { it.copy(isPlaying = isPlaying) }
                        if (isPlaying) {
                            started = true
                            ended = false
                            _state.update { it.copy(error = null) }
                        } else if (started && !ended && loadedId > 0) {
                            saveProgressFor(loadedId, false)
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        _state.update { it.copy(isBuffering = playbackState == Player.STATE_BUFFERING) }
                        when (playbackState) {
                            Player.STATE_READY -> _state.update { it.copy(preparing = null) }
                            Player.STATE_ENDED -> handleEnded()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        prepareJob?.cancel()
                        _state.update {
                            it.copy(error = friendlyError(error), isBuffering = false, isPlaying = false, preparing = null)
                        }
                    }
                })
            }
    }

    init {
        scope.launch {
            while (true) {
                delay(500)
                if (player.isPlaying) refreshProgress()
            }
        }
    }

    // ------------------------------------------------------------ internals

    private fun friendlyError(e: PlaybackException): String {
        val cause = e.cause?.message
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            -> "网络连接中断，无法播放"
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "服务器拒绝了播放请求，请重新登录或稍后重试"
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "音频文件不存在，或所在磁盘未挂载"
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            -> "不支持的音频格式"
            else -> cause?.takeIf { it.isNotBlank() } ?: "播放失败，请重试"
        }
    }

    private fun refreshProgress() {
        val p = player
        val pos = p.currentPosition.coerceAtLeast(0)
        _state.update { it.copy(positionMs = pos) }
        if (started && !ended && loadedId > 0 &&
            shouldSaveProgress(lastSaveAt, lastSavedPos, System.currentTimeMillis(), pos)
        ) {
            saveProgressFor(loadedId, false)
        }
    }

    private fun saveProgressFor(id: Long, completed: Boolean) {
        if (id <= 0) return
        val p = player
        val track = queue.firstOrNull { it.id == id }
        val dur = maxOf(durationMs, track?.durationMs ?: 0L)
        var pos = p.currentPosition.coerceAtLeast(0)
        if (completed) pos = maxOf(pos, dur)
        if (dur > 0) pos = pos.coerceAtMost(dur)
        val now = System.currentTimeMillis()
        if (id == loadedId) {
            lastSaveAt = now
            lastSavedPos = pos
        }
        progressMap[id] = MediaProgress(pos, dur, completed, now / 1000)
        val api = apiProvider() ?: return
        scope.launch {
            try {
                api.saveProgress(id, pos, dur, completed)
            } catch (_: Exception) {
                // Autosave failed (network blip): retry once shortly with the latest position.
                if (retryJob?.isActive != true) {
                    retryJob = scope.launch {
                        delay(1200)
                        if (loadedId == id && started && !ended) saveProgressFor(id, false)
                    }
                }
            }
        }
    }

    private fun handleEnded() {
        if (loadedId <= 0) return
        ended = true
        saveProgressFor(loadedId, true)
        _state.update { it.copy(isPlaying = false, isBuffering = false, preparing = null, positionMs = durationMs) }
        val next = nextTrackIndex(index, queue.size)
        if (next >= 0) loadTrack(next, autoplay = true)
    }

    private fun buildItem(track: MediaItem): ExoItem {
        val pl = playlist
        val md = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(pl?.name ?: libraryLabel(track.library))
            .setAlbumTitle(pl?.name ?: libraryLabel(track.library))
            .setArtworkUri(apiProvider()?.absoluteUrl(track.thumb)?.let { Uri.parse(it) })
            .build()
        return ExoItem.Builder()
            .setMediaId(track.id.toString())
            .setUri(VegaDataSource.streamUri(track.id))
            .setMediaMetadata(md)
            .build()
    }

    private fun loadTrack(i: Int, autoplay: Boolean, fromStart: Boolean = false) {
        if (i !in queue.indices) return
        // Flush the outgoing track unless it already ended (and was saved as completed).
        if (loadedId > 0 && started && !ended) saveProgressFor(loadedId, false)
        gen++
        prepareJob?.cancel()
        retryJob?.cancel()
        val myGen = gen

        val track = queue[i]
        val prog = progressMap[track.id] ?: track.progress
        val dur = prog?.durationMs?.takeIf { it > 0 } ?: track.durationMs
        val resume = resumePositionMs(prog, track.durationMs, fromStart)
        index = i
        loadedId = track.id
        durationMs = dur
        started = false
        ended = false
        lastSaveAt = System.currentTimeMillis()
        lastSavedPos = resume

        _state.update {
            it.copy(
                currentId = track.id,
                title = track.title,
                playlistName = playlist?.name.orEmpty(),
                cover = track.thumb,
                library = track.library,
                index = i,
                queueSize = queue.size,
                positionMs = resume,
                durationMs = dur,
                isBuffering = true,
                isPlaying = false,
                preparing = null,
                error = null,
            )
        }

        val p = player
        p.setMediaItem(buildItem(track), resume)
        p.setPlaybackSpeed(_state.value.speed)
        p.prepare()
        p.playWhenReady = autoplay
        pollPrepare(track.id, myGen)
    }

    private fun pollPrepare(id: Long, myGen: Int) {
        val api = apiProvider() ?: return
        prepareJob = scope.launch {
            while (isActive && myGen == gen) {
                val info = try {
                    api.prepareStatus(id)
                } catch (_: Exception) {
                    null
                }
                if (myGen != gen) return@launch
                if (info != null) {
                    when (info.status) {
                        "ready" -> {
                            _state.update { it.copy(preparing = null) }
                            return@launch
                        }
                        "error" -> {
                            _state.update {
                                it.copy(preparing = info, error = info.message.ifBlank { "音频准备失败" })
                            }
                            return@launch
                        }
                        else -> _state.update { it.copy(preparing = info) }
                    }
                }
                delay(700)
            }
        }
    }

    // ------------------------------------------------------------ commands

    fun playQueue(pl: PlaylistRef, tracks: List<MediaItem>, startIndex: Int, fromStart: Boolean = false) {
        if (tracks.isEmpty()) return
        progressMap.clear()
        queue = tracks
        playlist = pl
        loadTrack(startIndex.coerceIn(0, tracks.lastIndex), autoplay = true, fromStart = fromStart)
    }

    fun playIndex(i: Int) {
        if (i in queue.indices) loadTrack(i, autoplay = true)
    }

    fun toggle() {
        if (loadedId <= 0) return
        val p = player
        if (p.isPlaying) {
            p.pause()
            return
        }
        if (p.playbackState == Player.STATE_ENDED) {
            loadTrack(index, autoplay = true, fromStart = true)
            return
        }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    fun pause() {
        if (player.isPlaying) player.pause()
    }

    fun next() {
        val n = nextTrackIndex(index, queue.size)
        if (n >= 0) loadTrack(n, autoplay = true)
    }

    fun prev() {
        if (loadedId <= 0) return
        when (prevAction(index, player.currentPosition)) {
            PrevAction.PREVIOUS -> loadTrack(index - 1, autoplay = true)
            PrevAction.RESTART -> {
                player.seekTo(0)
                _state.update { it.copy(positionMs = 0) }
                if (started) saveProgressFor(loadedId, false)
            }
            PrevAction.NONE -> Unit
        }
    }

    fun seek(ms: Long) {
        if (loadedId <= 0) return
        val target = clampSeek(ms, _state.value.durationMs)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
        if (started && !ended) {
            saveProgressFor(loadedId, false)
        } else {
            lastSavedPos = target
        }
    }

    fun setSpeed(rate: Float) {
        val r = normalizeSpeed(rate)
        prefs.playbackSpeed = r
        player.setPlaybackSpeed(r)
        _state.update { it.copy(speed = r) }
    }

    fun retry() {
        if (queue.isNotEmpty()) loadTrack(index, autoplay = true)
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun stop() {
        if (loadedId > 0 && started && !ended) saveProgressFor(loadedId, false)
        gen++
        prepareJob?.cancel()
        retryJob?.cancel()
        loadedId = -1
        durationMs = 0
        started = false
        ended = false
        queue = emptyList()
        playlist = null
        progressMap.clear()
        player.stop()
        player.clearMediaItems()
        _state.value = AudioUiState(speed = prefs.playbackSpeed)
    }
}
