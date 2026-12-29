package com.vega.media.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.vega.media.AppContainer
import com.vega.media.core.Subtitle
import com.vega.media.core.VegaApi
import com.vega.media.core.formatEta
import com.vega.media.core.formatSpeed
import com.vega.media.core.formatTime
import com.vega.media.core.percentText
import com.vega.media.core.modeLabel
import com.vega.media.core.subtitleSourceLabel
import com.vega.media.player.VideoController
import com.vega.media.player.VideoUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
@Composable
fun WatchScreen(
    app: AppContainer,
    api: VegaApi,
    mediaId: Long,
    library: String,
    folderPath: String,
    startFresh: Boolean,
    onBack: () -> Unit,
    onNextEpisode: (Long) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(mediaId, startFresh) {
        VideoController(context, api, app.prefs, mediaId, library, folderPath, startFresh)
    }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    LaunchedEffect(controller) {
        app.currentAudio?.pause()
        controller.start()
    }
    val ui: VideoUiState by controller.state.collectAsState()

    var showControls by remember(controller) { mutableStateOf(true) }
    var showSpeed by remember(controller) { mutableStateOf(false) }
    var showSubs by remember(controller) { mutableStateOf(false) }
    var scrub by remember(controller) { mutableStateOf<Long?>(null) }

    // Transient messages (subtitle uploaded, upload errors, …) go to the app snackbar.
    LaunchedEffect(ui.message) {
        val msg = ui.message
        if (msg != null) {
            app.toast(msg)
            controller.clearMessage()
        }
    }
    // "已从 xx 继续播放" chip disappears after a few seconds.
    LaunchedEffect(ui.resumeNoticeMs) {
        if (ui.resumeNoticeMs > 0) {
            delay(4500)
            controller.clearResumeNotice()
        }
    }
    // Auto-hide the controls while playing.
    LaunchedEffect(showControls, ui.isPlaying, showSpeed, showSubs, ui.ready, ui.ended) {
        if (showControls && ui.isPlaying && !showSpeed && !showSubs && ui.ready && !ui.ended) {
            delay(3500)
            showControls = false
        }
    }

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (_: Exception) {
                    null
                }
            }
            if (bytes == null) {
                app.toast("读取字幕文件失败")
                return@launch
            }
            if (bytes.size > 5 * 1024 * 1024) {
                app.toast("字幕文件不能超过 5 MB")
                return@launch
            }
            val name = withContext(Dispatchers.IO) { displayName(context, uri) } ?: "subtitle.srt"
            showSubs = false
            controller.uploadSubtitle(name, bytes)
        }
    }

    val showOverlay = showControls || !ui.isPlaying || ui.ended || ui.playError != null || !ui.ready || showSpeed || showSubs
    val shownPos = scrub ?: ui.positionMs

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    keepScreenOn = true
                    player = controller.player
                }
            },
            update = { view -> if (view.player !== controller.player) view.player = controller.player },
            onRelease = { view -> view.player = null },
            modifier = Modifier.fillMaxSize(),
        )

        // Tap anywhere to show / hide the controls.
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (ui.ready) {
                        showSpeed = false
                        showSubs = false
                        showControls = !showControls
                    }
                }
        )

        if (ui.resumeNoticeMs > 0 && ui.ready) {
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 62.dp),
            ) {
                Text(
                    "已从 ${formatTime(ui.resumeNoticeMs)} 继续播放",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }

        if (showOverlay) {
            // ---- top bar ----
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)))
                    .padding(start = 2.dp, end = 10.dp, top = 4.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        ui.detail?.title ?: "正在加载…",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val info = ui.info
                    val sub = buildString {
                        if (ui.ctxName.isNotBlank()) append(ui.ctxName)
                        if (ui.ready && info != null) {
                            if (isNotEmpty()) append(" · ")
                            append(modeLabel(info.mode, info.height))
                            if (info.hw) append(" · 硬件加速")
                        }
                    }
                    if (sub.isNotBlank()) {
                        Text(
                            sub,
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // ---- bottom controls ----
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))))
                    .padding(horizontal = 10.dp)
                    .padding(top = 26.dp, bottom = 8.dp),
            ) {
                if (showSpeed) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text("播放速度", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(8.dp))
                            SpeedChips(
                                selected = ui.speed,
                                onSelect = { controller.setSpeed(it) },
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
                if (showSubs) {
                    SubtitlePanel(
                        subtitles = ui.detail?.subtitles.orEmpty(),
                        selectedId = ui.subtitleId,
                        onSelect = { controller.selectSubtitle(it) },
                        onDelete = { controller.deleteSubtitle(it) },
                        onUpload = { uploadLauncher.launch(arrayOf("*/*")) },
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTime(shownPos),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(54.dp),
                    )
                    SeekBar(
                        positionMs = shownPos,
                        durationMs = ui.durationMs,
                        enabled = ui.ready && ui.playError == null && !ui.ended,
                        onSeek = { controller.seekTo(it) },
                        onScrub = { scrub = it },
                        activeColor = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        formatTime(ui.durationMs),
                        color = Color.White.copy(alpha = 0.72f),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(54.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { controller.togglePlay() },
                        enabled = ui.ready && ui.playError == null,
                    ) {
                        Icon(
                            if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (ui.isPlaying) "暂停" else "播放",
                            tint = Color.White.copy(alpha = if (ui.ready && ui.playError == null) 1f else 0.4f),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    val nextId = ui.nextId
                    if (nextId != null) {
                        IconButton(onClick = { onNextEpisode(nextId) }) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "下一集", tint = Color.White)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showSpeed = !showSpeed; showSubs = false }) {
                        Text(
                            formatSpeed(ui.speed),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    TextButton(onClick = { showSubs = !showSubs; showSpeed = false }) {
                        Icon(
                            Icons.Filled.Subtitles,
                            contentDescription = null,
                            tint = if (ui.subtitleId != null) Color.White else Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (ui.subtitleId != null) "字幕" else "字幕关",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // ---- center states ----
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                ui.fatal != null -> CenterCard(title = "无法播放", body = ui.fatal) {
                    PrimaryPill("返回") { onBack() }
                }
                !ui.ready && ui.playError == null -> PrepareOverlay(ui, onCancel = onBack)
                ui.playError != null -> CenterCard(title = "播放失败", body = ui.playError) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GhostPill("返回") { onBack() }
                        PrimaryPill("重试") { controller.retry() }
                    }
                }
                ui.ended -> CenterCard(
                    title = "已播放完毕",
                    body = if (ui.nextTitle.isNotBlank()) "下一集：${ui.nextTitle}" else "",
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GhostPill("重播") { controller.replay() }
                        val nextId = ui.nextId
                        if (nextId != null) PrimaryPill("下一集") { onNextEpisode(nextId) }
                    }
                }
                ui.isBuffering && showOverlay -> CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(38.dp))
                !ui.isPlaying && showOverlay -> Surface(
                    onClick = { controller.togglePlay() },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier.size(72.dp),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.PlayArrow,
                            contentDescription = "播放",
                            tint = Color.White,
                            modifier = Modifier.size(42.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrepareOverlay(ui: VideoUiState, onCancel: () -> Unit) {
    val info = ui.info
    val running = info != null && (info.status == "running" || info.status == "queued")
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(14.dp))
        val pct = info?.let { percentText(it.progress) }.orEmpty()
        Text(
            if (running && (info?.progress ?: 0.0) > 0) "正在准备播放流 $pct" else "正在准备播放流…",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        if (running && info != null) {
            Spacer(Modifier.height(6.dp))
            val parts = ArrayList<String>(4)
            parts.add(modeLabel(info.mode, info.height))
            if (info.hw) parts.add("硬件加速")
            if (info.speed.isNotBlank()) parts.add(info.speed)
            if (info.etaSeconds > 0) parts.add(formatEta(info.etaSeconds))
            Text(
                parts.joinToString(" · "),
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (info.progress / 100.0).toFloat().coerceIn(0f, 1f) },
                color = AccentSoft,
                trackColor = Color.White.copy(alpha = 0.22f),
                modifier = Modifier.width(220.dp).height(4.dp),
            )
            if (info.message.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    info.message,
                    color = Color.White.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onCancel) {
            Text("取消并返回", color = Color.White.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun CenterCard(title: String, body: String?, actions: @Composable () -> Unit) {
    Surface(
        color = Color.Black.copy(alpha = 0.74f),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.padding(horizontal = 28.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (!body.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    body,
                    color = Color.White.copy(alpha = 0.78f),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            actions()
        }
    }
}

@Composable
private fun PrimaryPill(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
    ) { Text(text) }
}

@Composable
private fun GhostPill(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.42f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
    ) { Text(text) }
}

@Composable
private fun SubtitlePanel(
    subtitles: List<Subtitle>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    onDelete: (Long) -> Unit,
    onUpload: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Column(Modifier.heightIn(max = 310.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            Text(
                "字幕",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SubtitleOption(
                label = "关闭",
                desc = "不显示字幕",
                selected = selectedId == null,
                onClick = { onSelect(null) },
            )
            subtitles.forEach { s ->
                val desc = buildString {
                    append(subtitleSourceLabel(s.source))
                    if (s.format.isNotBlank()) append(" · ${s.format.uppercase()}")
                    if (!s.convertible) append(" · 暂不支持转换")
                }
                SubtitleOption(
                    label = s.label.ifBlank { s.lang.ifBlank { "字幕" } },
                    desc = desc,
                    selected = selectedId == s.id,
                    enabled = s.convertible,
                    onClick = { onSelect(s.id) },
                    onDelete = if (s.source == "uploaded") ({ onDelete(s.id) }) else null,
                )
            }
            if (subtitles.isEmpty()) {
                Text(
                    "这部影片没有外挂或内嵌字幕，可以在下方上传。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onUpload)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Upload, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(9.dp))
                Text(
                    "上传字幕（.srt / .ass / .vtt，不超过 5 MB）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun SubtitleOption(
    label: String,
    desc: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 0.8f else 0.35f),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (desc.isNotBlank()) {
                Text(
                    desc,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "删除字幕",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
} catch (_: Exception) {
    null
}
