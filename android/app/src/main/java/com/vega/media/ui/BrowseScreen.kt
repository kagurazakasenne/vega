package com.vega.media.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vega.media.AppContainer
import com.vega.media.core.BrowseResponse
import com.vega.media.core.FolderItem
import com.vega.media.core.MediaItem
import com.vega.media.core.VegaApi
import com.vega.media.core.formatDuration
import com.vega.media.core.formatTime
import com.vega.media.core.libraryLabel
import com.vega.media.core.percentText
import com.vega.media.core.seedOf

@Composable
fun BrowseScreen(
    app: AppContainer,
    api: VegaApi,
    library: String,
    onOpenPlaylist: (library: String, path: String) -> Unit,
    onOpenWatch: (mediaId: Long, library: String, folderPath: String) -> Unit,
) {
    var path by rememberSaveable(library) { mutableStateOf("") }
    var data by remember { mutableStateOf<BrowseResponse?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var reloadKey by remember { mutableIntStateOf(0) }
    val dataVersion by app.dataVersion.collectAsState()

    LaunchedEffect(library, path, reloadKey, dataVersion) {
        if (data == null || data?.path != path) loading = true
        try {
            data = api.browse(library, path)
            error = ""
        } catch (e: Exception) {
            data = null
            error = AppContainer.describeError(e)
        } finally {
            loading = false
        }
    }

    val tint = libColor(library)
    val label = libraryLabel(library)
    val d = data

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) {
                IconButton(onClick = {
                    val i = path.lastIndexOf('/')
                    path = if (i > 0) path.substring(0, i) else ""
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "上一级")
                }
            }
            Column(Modifier.weight(1f).padding(start = if (path.isEmpty()) 12.dp else 0.dp)) {
                Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val count = d?.let { res ->
                    if (res.folders.isEmpty() && res.items.isEmpty()) "" else {
                        val parts = ArrayList<String>(2)
                        if (res.folders.isNotEmpty()) parts.add("${res.folders.size} 个文件夹")
                        if (res.items.isNotEmpty()) parts.add("${res.items.size} 个${if (library == "audiobooks") "音频" else "视频"}")
                        parts.joinToString(" · ")
                    }
                }.orEmpty()
                if (count.isNotEmpty()) {
                    Text(count, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { reloadKey++ }) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新")
            }
        }

        if (d != null && d.crumbs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                d.crumbs.forEachIndexed { i, c ->
                    val last = i == d.crumbs.lastIndex
                    if (i > 0) {
                        Text(
                            "/",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    Text(
                        c.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (last) MaterialTheme.colorScheme.onSurface else tint,
                        fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable(enabled = !last) { path = c.path }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
            }
        }

        when {
            d == null && loading -> LoadingBox("正在读取$label…", Modifier.fillMaxSize())
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                ErrorBox(error, onRetry = { reloadKey++ }, modifier = Modifier.padding(top = 50.dp))
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (library == "audiobooks") 132.dp else 156.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (error.isNotBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { NoticeBanner(error, error = true) }
                }
                if (d.folder.isPlaylist) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Button(
                            onClick = { onOpenPlaylist(library, d.path) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("打开播放列表 · ${d.folder.itemCount} 集")
                        }
                    }
                }
                if (d.folders.isEmpty() && d.items.isEmpty() && !d.folder.isPlaylist) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyBox(
                            icon = libIcon(library),
                            title = "这里还没有内容",
                            desc = "用网页版扫描一次资源库，或检查目录里是否有支持的${if (library == "audiobooks") "音频" else "视频"}文件。",
                            actionLabel = "重新加载",
                            onAction = { reloadKey++ },
                        )
                    }
                }
                items(d.folders, key = { "f-${it.path}" }) { folder ->
                    FolderCard(
                        folder = folder,
                        library = library,
                        audio = library == "audiobooks",
                        onClick = {
                            if (folder.isPlaylist) onOpenPlaylist(library, folder.path) else path = folder.path
                        },
                    )
                }
                items(d.items, key = { "m-${it.id}" }) { item ->
                    MediaCard(
                        item = item,
                        onClick = { onOpenWatch(item.id, library, item.folderPath) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderCard(folder: FolderItem, library: String, audio: Boolean, onClick: () -> Unit) {
    val tint = libColor(library)
    Column(Modifier.clickable(onClick = onClick)) {
        CoverArt(
            image = folder.cover,
            library = library,
            seed = seedOf("${folder.library}:${folder.path}"),
            corner = 14.dp,
            iconSize = 32.dp,
            modifier = Modifier.fillMaxWidth().aspectRatio(if (audio) 1f else 16f / 9f),
        )
        Spacer(Modifier.height(7.dp))
        Text(
            folder.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        val prog = folder.progress
        val meta = when {
            folder.isPlaylist -> {
                val base = "${folder.itemCount} 集" + if (folder.durationMs > 0) " · ${formatDuration(folder.durationMs)}" else ""
                if (prog != null && prog.percent > 0) "$base · ${percentText(prog.percent)}" else base
            }
            folder.totalCount > 0 -> "${folder.totalCount} 项" + if (folder.durationMs > 0) " · ${formatDuration(folder.durationMs)}" else ""
            else -> "文件夹"
        }
        Text(
            meta,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (prog != null && prog.percent > 0) {
            Spacer(Modifier.height(6.dp))
            ProgressLine((prog.percent / 100.0).toFloat(), color = tint)
        }
    }
}

@Composable
private fun MediaCard(item: MediaItem, onClick: () -> Unit) {
    val tint = libColor(item.library)
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            CoverArt(
                image = item.thumb,
                library = item.library,
                seed = seedOf("media:${item.id}"),
                corner = 14.dp,
                iconSize = 32.dp,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            )
            val mode = item.playMode
            if (mode == "transcode" || mode == "remux") {
                Surface(
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(7.dp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                ) {
                    Text(
                        if (mode == "remux") "转封装" else "转码",
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (item.durationMs > 0) {
                Surface(
                    color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                ) {
                    Text(
                        formatTime(item.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        val meta = buildString {
            append(formatDuration(item.durationMs))
            if (item.height > 0) append(" · ${item.height}p")
        }
        val prog = item.progress
        Text(
            if (prog != null && prog.completed) "已看完" else meta,
            style = MaterialTheme.typography.bodySmall,
            color = if (prog != null && prog.completed) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (prog != null && !prog.completed && prog.positionMs > 3000) {
            val dur = if (prog.durationMs > 0) prog.durationMs else item.durationMs
            val pct = if (dur > 0) (prog.positionMs.toDouble() / dur * 100).coerceIn(0.0, 100.0) else 0.0
            Spacer(Modifier.height(6.dp))
            ProgressLine((pct / 100.0).toFloat(), color = tint)
        }
    }
}
