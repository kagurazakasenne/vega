package com.vega.media.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vega.media.core.formatSpeed
import com.vega.media.core.formatTime
import com.vega.media.core.percentText
import com.vega.media.core.progressFraction
import com.vega.media.core.seedOf
import com.vega.media.player.AudioController
import com.vega.media.player.AudioUiState

private fun audioSubtitle(s: AudioUiState): String = when {
    s.error != null -> s.error
    s.preparing != null -> "正在准备音频流 ${percentText(s.preparing.progress)}".trim()
    s.queueSize > 0 -> {
        val name = s.playlistName.ifBlank { "有声书" }
        "$name · 第 ${s.index + 1}/${s.queueSize} 集"
    }
    else -> ""
}

/** Compact bar above the tab bar showing the audiobook that is playing. */
@Composable
fun MiniAudioBar(audio: AudioController, onOpen: () -> Unit) {
    val state by audio.state.collectAsState()
    if (!state.active) return
    val tint = libColor("audiobooks")
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 10.dp, tonalElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
        Column {
            LinearProgressIndicator(
                progress = { progressFraction(state.positionMs, state.durationMs) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = tint,
                trackColor = tint.copy(alpha = 0.16f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(start = 12.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(
                    image = state.cover,
                    library = "audiobooks",
                    seed = seedOf("audio:${state.currentId}"),
                    corner = 9.dp,
                    iconSize = 18.dp,
                    modifier = Modifier.size(42.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title.ifBlank { "未在播放" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = audioSubtitle(state)
                    if (sub.isNotBlank()) {
                        Text(
                            sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = { audio.toggle() }) {
                    if (state.isBuffering && !state.isPlaying && state.error == null) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp), color = tint)
                    } else {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                IconButton(onClick = { audio.next() }, enabled = state.hasNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一集",
                        tint = if (state.hasNext) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            }
        }
    }
}

/** Expanded "now playing" sheet for audiobooks. */
@Composable
fun NowPlayingSheet(audio: AudioController, onDismiss: () -> Unit) {
    val state by audio.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tint = libColor("audiobooks")
    var scrub by remember { mutableStateOf<Long?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("正在播放", style = MaterialTheme.typography.titleMedium)
                    Text(
                        state.playlistName.ifBlank { "有声书" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { audio.stop(); onDismiss() }) {
                    Icon(Icons.Filled.Stop, contentDescription = "结束播放")
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "收起")
                }
            }
            Spacer(Modifier.height(14.dp))

            CoverArt(
                image = state.cover,
                library = "audiobooks",
                seed = seedOf("audio:${state.currentId}"),
                corner = 20.dp,
                iconSize = 54.dp,
                modifier = Modifier.size(250.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                state.title,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                buildString {
                    if (state.queueSize > 0) append("第 ${state.index + 1} / ${state.queueSize} 集")
                    if (state.durationMs > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(formatTime(state.durationMs))
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val err = state.error
            if (err != null) {
                Spacer(Modifier.height(12.dp))
                NoticeBanner(err, error = true)
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.TextButton(onClick = { audio.retry() }) { Text("重试") }
            } else if (state.preparing != null) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp), color = tint)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在准备音频流 ${percentText(state.preparing?.progress)}".trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            val shown = scrub ?: state.positionMs
            SeekBar(
                positionMs = shown,
                durationMs = state.durationMs,
                enabled = state.durationMs > 0 && state.error == null,
                onSeek = { audio.seek(it) },
                onScrub = { scrub = it },
                activeColor = tint,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Text(formatTime(shown), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(
                    if (state.durationMs > 0) "-${formatTime((state.durationMs - shown).coerceAtLeast(0))}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                IconButton(
                    onClick = { audio.prev() },
                    enabled = state.hasPrev || state.positionMs > 3000,
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "上一集",
                        tint = if (state.hasPrev || state.positionMs > 3000) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(32.dp),
                    )
                }
                Surface(
                    onClick = { audio.toggle() },
                    shape = CircleShape,
                    color = tint,
                    modifier = Modifier.size(68.dp),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (state.isBuffering && !state.isPlaying && state.error == null) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp, color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(26.dp))
                        } else {
                            Icon(
                                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (state.isPlaying) "暂停" else "播放",
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }
                IconButton(onClick = { audio.next() }, enabled = state.hasNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一集",
                        tint = if (state.hasNext) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.size(32.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("倍速", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                SpeedChips(selected = state.speed, onSelect = { audio.setSpeed(it) })
                Spacer(Modifier.weight(1f))
                Text(
                    formatSpeed(state.speed),
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
