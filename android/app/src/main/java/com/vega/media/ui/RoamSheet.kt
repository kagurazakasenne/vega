package com.vega.media.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vega.media.AppContainer
import com.vega.media.core.RoamItem
import com.vega.media.core.VegaApi
import com.vega.media.core.libraryLabel
import com.vega.media.core.roamActionLabel
import com.vega.media.core.roamHint
import com.vega.media.core.roamProgressLine
import com.vega.media.core.roamStarted
import com.vega.media.core.seedOf
import kotlinx.coroutines.launch

private val ROAM_SCOPES = listOf(
    "all" to "全部",
    "movies" to "电影",
    "series" to "剧集",
    "audiobooks" to "有声书",
)

/** "Roam" sheet: picks a random movie or playlist from the user's libraries. */
@Composable
fun RoamSheet(
    api: VegaApi,
    onClose: () -> Unit,
    onOpenMovie: (mediaId: Long) -> Unit,
    onOpenPlaylist: (library: String, path: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("all") }
    var item by remember { mutableStateOf<RoamItem?>(null) }
    var total by remember { mutableStateOf<Int?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var req by remember { mutableIntStateOf(0) }

    fun pick(nextFilter: String, exclude: String) {
        val my = ++req
        loading = true
        error = ""
        scope.launch {
            try {
                val res = api.roam(nextFilter, exclude)
                if (my != req) return@launch
                item = res.item
                total = res.total
            } catch (e: Exception) {
                if (my != req) return@launch
                error = AppContainer.describeError(e)
            } finally {
                if (my == req) loading = false
            }
        }
    }

    // Every time the sheet opens, start fresh from the "all libraries" scope.
    LaunchedEffect(Unit) {
        filter = "all"
        pick("all", "")
    }

    fun changeScope(next: String) {
        if (next == filter && error.isEmpty()) return
        filter = next
        item = null
        total = null
        pick(next, "")
    }

    fun openItem() {
        val it = item ?: return
        onClose()
        if (it.kind == "movie") onOpenMovie(it.mediaId) else onOpenPlaylist(it.library, it.folderPath)
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("漫游", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "随机挑一部电影、一集剧或一本有声书",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "关闭") }
            }
            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ROAM_SCOPES.forEach { (key, label) ->
                    FilterChip(
                        selected = filter == key,
                        onClick = { changeScope(key) },
                        label = { Text(label) },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            val cur = item
            val err = error
            if (cur == null) {
                when {
                    err.isNotEmpty() -> EmptyBox(
                        icon = Icons.Filled.Refresh,
                        title = "没能挑出内容",
                        desc = err,
                        actionLabel = "重试",
                        onAction = { pick(filter, "") },
                    )
                    !loading && total == 0 -> EmptyBox(
                        icon = libIcon(filter),
                        title = "这个范围里还没有可以漫游的内容",
                        desc = "换个范围试试，或先在网页端扫描一次资源库。",
                    )
                    else -> LoadingBox("正在从你的资源库里挑一个…")
                }
            } else {
                val audio = cur.library == "audiobooks"
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CoverArt(
                        image = cur.cover,
                        library = cur.library,
                        seed = seedOf(cur.key),
                        corner = 18.dp,
                        iconSize = 46.dp,
                        modifier = if (audio) {
                            Modifier.size(196.dp)
                        } else {
                            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        },
                    )
                    if (loading) {
                        Surface(color = Color.Black.copy(alpha = 0.35f), shape = RoundedCornerShape(18.dp)) {
                            Box(Modifier.padding(14.dp)) {
                                CircularProgressIndicator(strokeWidth = 2.5.dp, color = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                val tint = libColor(cur.library)
                Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(libIcon(cur.library), contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            cur.libraryLabel.ifBlank { libraryLabel(cur.library) },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = tint,
                        )
                    }
                }
                Spacer(Modifier.height(9.dp))
                Text(
                    cur.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (cur.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(cur.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                if (roamStarted(cur)) {
                    ProgressLine((cur.percent / 100.0).toFloat(), color = tint)
                    Spacer(Modifier.height(7.dp))
                }
                Text(roamProgressLine(cur), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                if (err.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    NoticeBanner(err, error = true)
                }

                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { if (!loading) pick(filter, cur.key) },
                        enabled = !loading,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("换一个")
                    }
                    Button(
                        onClick = { openItem() },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(roamActionLabel(cur))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    roamHint(filter, cur, total),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
