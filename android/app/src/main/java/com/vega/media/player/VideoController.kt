package com.vega.media.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.vega.media.AppContainer
import com.vega.media.core.AppPrefs
import com.vega.media.core.MediaDetail
import com.vega.media.core.PlayInfo
import com.vega.media.core.VegaApi
import com.vega.media.core.clampSeek
import com.vega.media.core.normalizeSpeed
import com.vega.media.core.pickDefaultSubtitle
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

data class VideoUiState(
    val detail: MediaDetail? = null,
    val info: PlayInfo? = null,
    /** Detail could not be loaded at all. */
    val fatal: String? = null,
    /** Stream preparation or playback failed (retryable). */
    val playError: String? = null,
    val ready: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val ended: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    /** Selected subtitle id; null means subtitles are off. */
    val subtitleId: Long? = null,
    /** > 0 for a few seconds after resuming, so the UI can show "已从 xx 继续播放". */
    val resumeNoticeMs: Long = 0,
    val nextId: Long? = null,
    val nextTitle: String = "",
    val ctxName: String = "",
    /** Transient message (subtitle uploaded, etc.). */
    val message: String? = null,
)

/**
 * Owns one ExoPlayer for the watch screen: loads the media detail, prepares
 * the stream (polling transcode progress), resumes from the saved position,
 * attaches WebVTT subtitles, remembers speed and saves progress.
 */
@OptIn(UnstableApi::class)
class VideoController(
    context: Context,
    private val api: VegaApi,
    private val prefs: AppPrefs,
    private val mediaId: Long,
    private val library: String,
    private val folderPath: String,
    private val startFresh: Boolean,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(VideoUiState(speed = prefs.playbackSpeed))
    val state: StateFlow<VideoUiState> = _state.asStateFlow()

    private var gen = 0
    private var loaded = false
    private var started = false
    private var ended = false
    private var closing = false
    private var startedLoad = false
    private var pendingResume = 0L
    private var lastSaveAt = 0L
    private var lastSavedPos = 0L
    private var detail: MediaDetail? = null
    private var durationMs = 0L
    private var retrySaveJob: Job? = null

    val player: ExoPlayer = ExoPlayer.Builder(appContext)
        .setMediaSourceFactory(DefaultMediaSourceFactory(VegaDataSourceFactory { api }))
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
        .also { exo ->
            exo.repeatMode = Player.REPEAT_MODE_OFF
            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (!loaded) return
                    _state.update { it.copy(isPlaying = isPlaying) }
                    if (isPlaying) {
                        started = true
                        ended = false
                        _state.update { it.copy(playError = null) }
                    } else if (started && !ended && !closing) {
                        saveProgress(false)
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (!loaded) return
                    if (playbackState == Player.STATE_READY) {
                        _state.update { it.copy(isBuffering = false) }
                    } else if (playbackState == Player.STATE_BUFFERING) {
                        _state.update { it.copy(isBuffering = true) }
                    } else if (playbackState == Player.STATE_ENDED) {
                        handleEnded()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    _state.update {
                        it.copy(playError = friendlyError(error), isBuffering = false, isPlaying = false)
                    }
                }
            })
        }

    init {
        scope.launch {
            while (isActive) {
                delay(500)
                if (loaded && !ended && player.isPlaying) {
                    val pos = player.currentPosition.coerceAtLeast(0)
                    _state.update { it.copy(positionMs = pos) }
                    if (started && shouldSaveProgress(lastSaveAt, lastSavedPos, System.currentTimeMillis(), pos)) {
                        saveProgress(false)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ lifecycle

    fun start() {
        if (startedLoad) return
        startedLoad = true
        load()
    }

    fun close() {
        if (closing) return
        closing = true
        gen++
        if (loaded && started && !ended) saveProgress(false)
        loaded = false
        player.stop()
        player.release()
    }

    // ------------------------------------------------------------ loading

    private fun load() {
        val myGen = ++gen
        scope.launch {
            val d = try {
                api.mediaDetail(mediaId)
            } catch (e: Exception) {
                if (myGen == gen) _state.update { it.copy(fatal = AppContainer.describeError(e)) }
                return@launch
            }
            if (myGen != gen) return@launch
            if (d.kind != "video") {
                _state.update { it.copy(fatal = "这不是视频文件") }
                return@launch
            }
            detail = d
            durationMs = d.durationMs
            val subId = pickDefaultSubtitle(d.subtitles, prefs.storedSubtitle(mediaId))
            val resume = resumePositionMs(d.progress, d.durationMs, startFresh)
            pendingResume = resume
            lastSavedPos = resume
            _state.update {
                it.copy(
                    detail = d,
                    subtitleId = subId,
                    positionMs = resume,
                    durationMs = d.durationMs,
                    resumeNoticeMs = if (resume > 0) resume else 0,
                )
            }
            loadPlaylistContext(myGen)
            prepareAndPlay(myGen)
        }
    }

    private fun loadPlaylistContext(myGen: Int) {
        if (library.isBlank() || folderPath.isBlank() || library == "movies") return
        scope.launch {
            try {
                val res = api.playlist(library, folderPath)
                if (myGen != gen) return@launch
                val i = res.tracks.indexOfFirst { it.id == mediaId }
                val next = if (i >= 0 && i < res.tracks.lastIndex) res.tracks[i + 1] else null
                _state.update {
                    it.copy(ctxName = res.folder.name, nextId = next?.id, nextTitle = next?.title.orEmpty())
                }
            } catch (_: Exception) {
                // Playlist context is optional (next-episode button simply stays hidden).
            }
        }
    }

    private suspend fun prepareAndPlay(myGen: Int) {
        var info = try {
            api.prepare(mediaId)
        } catch (e: Exception) {
            if (myGen == gen) _state.update { it.copy(playError = AppContainer.describeError(e), isBuffering = false) }
            return
        }
        while (myGen == gen) {
            if (info.status == "ready") {
                _state.update { it.copy(info = info) }
                attachAndPlay(info, pendingResume)
                return
            }
            if (info.status == "error") {
                _state.update { it.copy(info = info, playError = info.message.ifBlank { "视频准备失败" }) }
                return
            }
            _state.update { it.copy(info = info) }
            delay(700)
            if (myGen != gen) return
            info = try {
                api.prepareStatus(mediaId)
            } catch (e: Exception) {
                if (myGen == gen) _state.update { it.copy(playError = AppContainer.describeError(e), isBuffering = false) }
                return
            }
        }
    }

    private fun buildItem(d: MediaDetail, url: String, subId: Long?): ExoItem {
        val builder = ExoItem.Builder()
            .setMediaId(d.id.toString())
            .setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(d.title).build())
        val sub = d.subtitles.firstOrNull { it.id == subId && it.convertible }
        if (sub != null) {
            val subUri = Uri.parse("${api.baseUrl}/api/media/${d.id}/subtitles/${sub.id}")
            val sc = ExoItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(sub.lang.ifBlank { "und" })
                .setLabel(sub.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(sc))
        }
        return builder.build()
    }

    private fun attachAndPlay(info: PlayInfo, positionMs: Long) {
        val d = detail ?: return
        val url = api.absoluteUrl(info.streamUrl) ?: api.streamUrl(mediaId)
        val item = buildItem(d, url, _state.value.subtitleId)
        loaded = true
        started = false
        ended = false
        lastSaveAt = System.currentTimeMillis()
        lastSavedPos = positionMs
        val p = player
        p.setMediaItem(item, positionMs)
        p.setPlaybackSpeed(_state.value.speed)
        p.prepare()
        p.playWhenReady = true
        _state.update { it.copy(ready = true, playError = null, isBuffering = true) }
    }

    private fun friendlyError(e: PlaybackException): String {
        val cause = e.cause?.message
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            -> "网络连接中断，无法播放"
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "服务器拒绝了播放请求，请重新登录或稍后重试"
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "视频文件不存在，或所在磁盘未挂载"
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            -> "手机不支持这个视频的编码格式，无法解码播放"
            else -> cause?.takeIf { it.isNotBlank() } ?: "播放失败，请重试"
        }
    }

    // ------------------------------------------------------------ progress

    private fun saveProgress(completed: Boolean) {
        if (!loaded) return
        val p = player
        val dur = maxOf(durationMs, _state.value.durationMs)
        var pos = p.currentPosition.coerceAtLeast(0)
        if (completed) pos = maxOf(pos, dur)
        if (dur > 0) pos = pos.coerceAtMost(dur)
        val now = System.currentTimeMillis()
        lastSaveAt = now
        lastSavedPos = pos
        scope.launch {
            try {
                api.saveProgress(mediaId, pos, dur, completed)
            } catch (_: Exception) {
                // Autosave failed (network blip): retry once shortly with the latest position.
                if (retrySaveJob?.isActive != true && !closing) {
                    retrySaveJob = scope.launch {
                        delay(1200)
                        if (loaded && started && !ended && !closing) saveProgress(false)
                    }
                }
            }
        }
    }

    private fun handleEnded() {
        if (ended) return
        ended = true
        saveProgress(true)
        _state.update {
            it.copy(ended = true, isPlaying = false, isBuffering = false, positionMs = maxOf(it.durationMs, 0))
        }
    }

    // ------------------------------------------------------------ commands

    fun togglePlay() {
        if (!loaded) return
        val p = player
        if (p.isPlaying) {
            p.pause()
            return
        }
        if (p.playbackState == Player.STATE_ENDED) {
            ended = false
            p.seekTo(0)
            _state.update { it.copy(ended = false, positionMs = 0) }
        }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.playWhenReady = true
    }

    fun replay() {
        if (!loaded) return
        ended = false
        player.seekTo(0)
        player.playWhenReady = true
        _state.update { it.copy(ended = false, positionMs = 0, playError = null) }
    }

    fun seekTo(ms: Long) {
        if (!loaded) return
        val target = clampSeek(ms, _state.value.durationMs)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
        if (started && !ended) {
            saveProgress(false)
        } else {
            lastSavedPos = target
            pendingResume = target
        }
    }

    fun setSpeed(rate: Float) {
        val r = normalizeSpeed(rate)
        prefs.playbackSpeed = r
        if (loaded) player.setPlaybackSpeed(r)
        _state.update { it.copy(speed = r) }
    }

    fun retry() {
        val d = detail ?: return
        if (d.kind != "video") return
        val keep = if (loaded && started) _state.value.positionMs else pendingResume
        pendingResume = keep
        loaded = false
        player.stop()
        _state.update { it.copy(playError = null, info = null, isBuffering = false, isPlaying = false) }
        val myGen = ++gen
        scope.launch { prepareAndPlay(myGen) }
    }

    fun selectSubtitle(id: Long?) {
        val cur = _state.value
        if (cur.subtitleId == id) return
        prefs.storeSubtitle(mediaId, id?.toString() ?: "off")
        _state.update { it.copy(subtitleId = id) }
        val d = detail ?: return
        val info = cur.info
        if (!loaded || info == null || !info.isReady) return
        val pos = player.currentPosition.coerceAtLeast(0)
        val wasPlaying = player.playWhenReady
        val url = api.absoluteUrl(info.streamUrl) ?: api.streamUrl(mediaId)
        val p = player
        loaded = false
        p.setMediaItem(buildItem(d, url, id), pos)
        p.setPlaybackSpeed(cur.speed)
        p.prepare()
        p.playWhenReady = wasPlaying
        loaded = true
        started = false
        ended = false
        pendingResume = pos
        lastSaveAt = System.currentTimeMillis()
        lastSavedPos = pos
        _state.update { it.copy(positionMs = pos) }
    }

    fun uploadSubtitle(fileName: String, bytes: ByteArray) {
        scope.launch {
            try {
                val sub = api.uploadSubtitle(mediaId, fileName, bytes)
                val d = detail
                if (d != null) {
                    detail = d.copy(subtitles = d.subtitles + sub)
                    _state.update { it.copy(detail = detail, message = "字幕「${sub.label}」已上传并启用") }
                }
                selectSubtitle(sub.id)
            } catch (e: Exception) {
                _state.update { it.copy(message = AppContainer.describeError(e)) }
            }
        }
    }

    fun deleteSubtitle(subId: Long) {
        scope.launch {
            try {
                api.deleteSubtitle(mediaId, subId)
                val d = detail ?: return@launch
                detail = d.copy(subtitles = d.subtitles.filter { it.id != subId })
                val curSub = _state.value.subtitleId
                _state.update { it.copy(detail = detail, message = "字幕已删除") }
                if (curSub == subId) selectSubtitle(null)
            } catch (e: Exception) {
                _state.update { it.copy(message = AppContainer.describeError(e)) }
            }
        }
    }

    fun clearResumeNotice() {
        _state.update { it.copy(resumeNoticeMs = 0) }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}
