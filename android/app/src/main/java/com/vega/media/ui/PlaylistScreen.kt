package com.vega.media.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vega.media.AppContainer
import com.vega.media.core.MediaItem
import com.vega.media.core.PlaylistResponse
import com.vega.media.core.VegaApi
import com.vega.media.core.formatDuration
import com.vega.media.core.formatTime
import com.vega.media.core.libraryLabel
import com.vega.media.core.percentText
import com.vega.media.core.seedOf
import com.vega.media.player.AudioUiState
import com.vega.media.player.PlaylistRef
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
fun PlaylistScreen(
    app: AppContainer,
    api: VegaApi,
    library: String,
    path: String,
    onBack: () -> Unit,
    onOpenWatch: (mediaId: Long, library: String, folderPath: String, startFresh: Boolean) -> Unit,
) {
    val audio = app.currentAudio
    val audioFlow = remember(audio) { audio?.state ?: MutableStateFlow(AudioUiState()) }
    val audioState: AudioUiState by audioFlow.collectAsState()
    val dataVersion by app.dataVersion.collectAsState()

    var data by remember(library, path) { mutableStateOf<PlaylistResponse?>(null) }
    var loading by remember(library, path) { mutableStateOf(true) }
    var error by remember(library, path) { mutableStateOf("") }
    var reloadKey by remember(library, path) { mutableIntStateOf(0) }

    LaunchedEffect(library, path, reloadKey, dataVersion) {
        if (data == null) loading = true
        try {
            data = api.playlist(library, path)
            error = ""
        } catch (e: Exception) {
            error = AppContainer.describeError(e)
        } finally {
            loading = false
        }
    }

    val tint = libColor(library)
    val isAudio = library == "audiobooks"
    val d = data

    fun playAt(index: Int, fromStart: Boolean) {
        val res = d ?: return
        val t = res.tracks.getOrNull(index) ?: return
        if (isAudio) {
            audio?.playQueue(
                PlaylistRef(library, path, res.folder.name, res.folder.cover),
                res.tracks,
                index,
                fromStart,
            )
        } else {
            onOpenWatch(t.id, library, path, fromStart)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    d?.folder?.name?.ifBlank { null } ?: libraryLabel(library),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (isAudio) "有声书" else "剧集",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { reloadKey++ }) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新")
            }
        }

        when {
            d == null && loading -> LoadingBox("正在读取播放列表…", Modifier.fillMaxSize())
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                ErrorBox(error, onRetry = { reloadKey++ }, modifier = Modifier.padding(top = 50.dp))
            }
            else -> {
                val prog = d.progress
                val finished = prog != null && prog.completed && prog.trackIndex >= prog.trackCount
                val resumeIndex = if (prog != null) (prog.trackIndex - 1).coerceIn(0, (d.tracks.size - 1).coerceAtLeast(0)) else 0
                val hasProgress = prog != null && (prog.positionMs > 3000 || prog.trackIndex > 1 || prog.completed)
                val primaryLabel = when {
                    finished -> if (isAudio) "再听一遍" else "从头播放"
                    hasProgress -> if (isAudio) "继续收听" else "继续观看"
                    else -> if (isAudio) "开始收听" else "从头播放"
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            CoverArt(
                                image = d.folder.cover,
                                library = library,
                                seed = seedOf("$library:$path"),
                                corner = 16.dp,
                                iconSize = 36.dp,
                                modifier = if (isAudio) Modifier.size(124.dp) else Modifier.width(168.dp).height(94.dp),
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    d.folder.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${d.tracks.size} 集 · ${formatDuration(d.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    playlistProgressLine(prog?.trackIndex ?: 0, prog?.trackCount ?: d.tracks.size, prog?.percent ?: 0.0, finished, hasProgress, isAudio, prog?.positionMs ?: 0, prog?.durationMs ?: 0),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasProgress) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = if (hasProgress) FontWeight.Medium else FontWeight.Normal,
                                )
                                if (hasProgress && !finished) {
                                    Spacer(Modifier.height(8.dp))
                                    ProgressLine((((prog?.percent ?: 0.0) / 100.0).toFloat()).coerceIn(0f, 1f), color = tint)
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            if (finished) playAt(0, true) else playAt(resumeIndex, false)
                                        },
                                        enabled = d.tracks.isNotEmpty(),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text(primaryLabel, maxLines = 1)
                                    }
                                    if (hasProgress && !finished) {
                                        OutlinedButton(
                                            onClick = { playAt(0, true) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text("从头开始", maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (d.tracks.isEmpty()) {
                        item {
                            EmptyBox(
                                icon = libIcon(library),
                                title = "这个播放列表还是空的",
                                desc = "重新扫描一次资源库，或检查文件夹里是否有支持的${if (isAudio) "音频" else "视频"}文件。",
                            )
                        }
                    }

                    itemsIndexed(d.tracks, key = { _, t -> t.id }) { i, track ->
                        TrackRow(
                            index = i,
                            track = track,
                            isAudio = isAudio,
                            tint = tint,
                            playing = isAudio && audioState.currentId == track.id,
                            audioPlaying = audioState.isPlaying,
                            onClick = { playAt(i, false) },
                        )
                    }
                }
            }
        }
    }
}

private fun playlistProgressLine(
    trackIndex: Int,
    trackCount: Int,
    percent: Double,
    finished: Boolean,
    hasProgress: Boolean,
    isAudio: Boolean,
    positionMs: Long,
    durationMs: Long,
): String {
    if (!hasProgress) return if (isAudio) "还没开始听" else "还没开始看"
    if (finished) return if (isAudio) "已全部听完" else "已全部看完"
    val verb = if (isAudio) "听到" else "看到"
    val idx = trackIndex.coerceAtLeast(1)
    val time = if (positionMs > 3000 && durationMs > 0) " · 第 ${formatTime(positionMs)} / ${formatTime(durationMs)}" else ""
    return "$verb 第 $idx / $trackCount 集 · 已${if (isAudio) "听" else "看"} ${percentText(percent)}$time"
}

@Composable
private fun TrackRow(
    index: Int,
    track: MediaItem,
    isAudio: Boolean,
    tint: androidx.compose.ui.graphics.Color,
    playing: Boolean,
    audioPlaying: Boolean,
    onClick: () -> Unit,
) {
    val prog = track.progress
    val dur = if (prog != null && prog.durationMs > 0) prog.durationMs else track.durationMs
    val pct = if (prog != null && !prog.completed && prog.positionMs > 3000 && dur > 0) {
        (prog.positionMs.toDouble() / dur * 100).coerceIn(0.0, 100.0)
    } else 0.0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .background(
                color = if (playing) tint.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
            if (playing) {
                Icon(
                    if (audioPlaying) Icons.Filled.GraphicEq else Icons.Filled.PlayArrow,
                    contentDescription = "正在播放",
                    tint = tint,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    "${index + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                color = if (playing) tint else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatTime(dur),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pct > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "已${if (isAudio) "听" else "看"} ${percentText(pct)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (pct > 0) {
                Spacer(Modifier.height(6.dp))
                ProgressLine((pct / 100.0).toFloat(), color = tint)
            }
        }
        if (prog != null && prog.completed) {
            Spacer(Modifier.width(10.dp))
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = "已完成",
                tint = GoodGreen,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
