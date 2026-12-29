package com.vega.media.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vega.media.AppContainer
import com.vega.media.core.ContinueItem
import com.vega.media.core.HomeLibrary
import com.vega.media.core.HomeResponse
import com.vega.media.core.ScanStatus
import com.vega.media.core.User
import com.vega.media.core.VegaApi
import com.vega.media.core.formatClock
import com.vega.media.core.formatDuration
import com.vega.media.core.greeting
import com.vega.media.core.libraryLabel
import com.vega.media.core.percentText
import com.vega.media.core.seedOf
import java.util.Calendar

private data class ContinueGroup(val lib: String, val title: String)

private val CONTINUE_GROUPS = listOf(
    ContinueGroup("movies", "继续观看 · 电影"),
    ContinueGroup("series", "继续观看 · 剧集"),
    ContinueGroup("audiobooks", "继续收听 · 有声书"),
)

@Composable
fun HomeScreen(
    app: AppContainer,
    api: VegaApi,
    user: User,
    onOpenWatch: (mediaId: Long, library: String, folderPath: String) -> Unit,
    onOpenPlaylist: (library: String, path: String) -> Unit,
    onOpenLibrary: (library: String) -> Unit,
) {
    var data by remember { mutableStateOf<HomeResponse?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var reloadKey by remember { mutableIntStateOf(0) }
    var roamOpen by remember { mutableStateOf(false) }
    val dataVersion by app.dataVersion.collectAsState()

    LaunchedEffect(reloadKey, dataVersion) {
        if (data == null) loading = true
        try {
            data = api.home()
            error = ""
        } catch (e: Exception) {
            error = AppContainer.describeError(e)
        } finally {
            loading = false
        }
    }

    val d = data
    if (d == null) {
        if (loading) {
            LoadingBox("正在读取你的资源库…", Modifier.fillMaxSize())
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                ErrorBox(error, onRetry = { reloadKey++ }, modifier = Modifier.padding(top = 60.dp))
            }
        }
        return
    }

    val canRoam = d.libraries.any { it.enabled && (it.itemCount > 0 || it.playlistCount > 0) }
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${greeting(hour)}，${user.shownName}",
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "电影、剧集、有声书分开显示，接着上次的进度继续；进度会自动保存到这台 NAS。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (canRoam) {
                    FilledTonalButton(
                        onClick = { roamOpen = true },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Filled.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("漫游", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    IconButton(onClick = { reloadKey++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                }
            }
        }

        if (d.scan.running) {
            item { ScanBanner(d.scan) }
        }

        if (error.isNotBlank()) {
            item { NoticeBanner(error, error = true, modifier = Modifier.padding(horizontal = 16.dp)) }
        }

        // Per-library "continue" modules: movies, series and audiobooks are kept apart.
        CONTINUE_GROUPS.forEach { group ->
            val items = d.continueByLibrary[group.lib] ?: d.continueItems.filter { it.library == group.lib }
            if (items.isNotEmpty()) {
                item(key = "head-${group.lib}") {
                    SectionHeader(
                        title = group.title,
                        icon = libIcon(group.lib),
                        tint = libColor(group.lib),
                        trailing = "${items.size} 个进行中",
                    )
                }
                item(key = "row-${group.lib}") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(items, key = { "${it.kind}-${it.mediaId}-${it.folderPath}" }) { it ->
                            ContinueCard(
                                item = it,
                                onClick = {
                                    if (it.kind == "movie") onOpenWatch(it.mediaId, it.library, it.folderPath)
                                    else onOpenPlaylist(it.library, it.folderPath)
                                },
                            )
                        }
                    }
                }
            }
        }

        item(key = "lib-head") {
            SectionHeader(
                title = "资源库",
                icon = libIcon("movies"),
                trailing = if (d.libraries.any { it.enabled }) "共 ${d.libraries.count { it.enabled }} 个已启用" else "",
            )
        }

        if (d.libraries.none { it.enabled }) {
            item {
                EmptyBox(
                    icon = Icons.Filled.Explore,
                    title = "还没有启用资源库",
                    desc = "用浏览器打开 Vega 网页版，在「设置 → 资源库」里选择电影、剧集或有声书的目录，扫描一次后这里就会出现内容。",
                )
            }
        } else {
            items(d.libraries, key = { "lib-${it.type}" }) { lib ->
                LibraryCard(lib = lib, onClick = { onOpenLibrary(lib.type) })
            }
        }
    }

    if (roamOpen) {
        RoamSheet(
            api = api,
            onClose = { roamOpen = false },
            onOpenMovie = { id -> onOpenWatch(id, "movies", "") },
            onOpenPlaylist = { library, path -> onOpenPlaylist(library, path) },
        )
    }
}

@Composable
private fun ScanBanner(scan: ScanStatus) {
    val label = if (scan.library == "all" || scan.library.isBlank()) "资源库" else libraryLabel(scan.library)
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(9.dp))
                Text(
                    "正在扫描$label… ${scan.done}/${scan.total}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
            if (scan.total > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (scan.done.toFloat() / scan.total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(item: ContinueItem, onClick: () -> Unit) {
    val tint = libColor(item.library)
    Column(
        modifier = Modifier
            .width(228.dp)
            .clickable(onClick = onClick),
    ) {
        CoverArt(
            image = item.cover,
            library = item.library,
            seed = seedOf("${item.kind}:${item.mediaId}:${item.folderPath}"),
            corner = 16.dp,
            iconSize = 34.dp,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Spacer(Modifier.height(9.dp))
        Text(
            item.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        val sub = if (item.kind == "movie") {
            "电影 · 已看 ${percentText(item.percent)}"
        } else {
            item.subtitle.ifBlank { libraryLabel(item.library) }
        }
        Text(
            sub,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(7.dp))
        ProgressLine((item.percent / 100.0).toFloat(), color = tint)
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                percentText(item.percent),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            val clock = formatClock(item.updatedAt)
            if (clock.isNotBlank()) {
                Text(clock, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LibraryCard(lib: HomeLibrary, onClick: () -> Unit) {
    val tint = libColor(lib.type)
    val enabled = lib.enabled
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(13.dp)) {
                Icon(
                    libIcon(lib.type),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.padding(11.dp).size(24.dp),
                )
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    lib.label.ifBlank { libraryLabel(lib.type) },
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    libraryStats(lib),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (enabled && lib.covers.isNotEmpty()) {
                    Spacer(Modifier.height(9.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        lib.covers.take(4).forEachIndexed { i, cover ->
                            CoverArt(
                                image = cover,
                                library = lib.type,
                                seed = seedOf("$cover-$i"),
                                corner = 7.dp,
                                iconSize = 14.dp,
                                modifier = Modifier.size(width = 56.dp, height = 34.dp),
                            )
                        }
                    }
                }
            }
            if (enabled) {
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun libraryStats(lib: HomeLibrary): String {
    if (!lib.enabled) return "未启用 · 在网页端「设置 → 资源库」添加目录后扫描即可"
    val head = when (lib.type) {
        "movies" -> "${lib.itemCount} 部影片"
        "series" -> "${lib.playlistCount} 个播放列表 · ${lib.itemCount} 集"
        "audiobooks" -> "${lib.playlistCount} 本书 · ${lib.itemCount} 集"
        else -> "${lib.itemCount} 项"
    }
    if (lib.durationMs <= 0) return head
    return "$head · 总时长 ${formatDuration(lib.durationMs)}"
}
