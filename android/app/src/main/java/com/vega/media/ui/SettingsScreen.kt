package com.vega.media.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vega.media.AppContainer
import com.vega.media.BuildConfig
import com.vega.media.core.CacheStatus
import com.vega.media.core.HealthInfo
import com.vega.media.core.MeResponse
import com.vega.media.core.ScanStatus
import com.vega.media.core.User
import com.vega.media.core.VegaApi
import com.vega.media.core.formatBytes
import com.vega.media.core.formatClock
import com.vega.media.core.libraryLabel
import com.vega.media.core.percentText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    app: AppContainer,
    api: VegaApi,
    user: User,
    onForgetServer: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var me by remember { mutableStateOf<MeResponse?>(null) }
    var health by remember { mutableStateOf<HealthInfo?>(null) }
    var cache by remember { mutableStateOf<CacheStatus?>(null) }
    var scan by remember { mutableStateOf<ScanStatus?>(null) }
    var users by remember { mutableStateOf<List<User>>(emptyList()) }
    var reloadKey by remember { mutableIntStateOf(0) }

    var themeMode by remember { mutableIntStateOf(app.themeMode.value) }
    var speed by remember { mutableStateOf(app.prefs.playbackSpeed) }

    var showPwd by remember { mutableStateOf(false) }
    var showAddUser by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<User?>(null) }
    var showForget by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }

    LaunchedEffect(reloadKey) {
        launch { try { me = api.me() } catch (_: Exception) { } }
        launch { try { health = api.health() } catch (_: Exception) { } }
        launch { try { cache = api.cacheStatus() } catch (_: Exception) { } }
        launch { try { scan = api.scanStatus() } catch (_: Exception) { } }
        if (user.isAdmin) {
            launch { try { users = api.users() } catch (_: Exception) { } }
        }
    }

    fun startScan() {
        if (scanning) return
        scanning = true
        scope.launch {
            try {
                scan = api.startScan("all")
                var tries = 0
                while (tries < 800) {
                    delay(1500)
                    tries++
                    val st = api.scanStatus()
                    scan = st
                    if (!st.running) break
                }
                app.toast("资源库扫描完成")
                app.bumpData()
                reloadKey++
            } catch (e: Exception) {
                app.toast(AppContainer.describeError(e))
            } finally {
                scanning = false
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 14.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                "设置",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 18.dp),
            )
        }

        // ---------------------------------------------------------------- account
        item {
            SettingsCard("账号", Icons.Filled.Lock) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            user.shownName.take(1).uppercase(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(user.shownName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "@${user.username} · ${if (user.isAdmin) "管理员" else "成员"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val m = me
                if (m != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatChip("已看完", m.stats.completed, Modifier.weight(1f))
                        StatChip("进行中", m.stats.inProgress, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { showPwd = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("修改密码")
                    }
                    OutlinedButton(
                        onClick = { app.logout() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("退出登录")
                    }
                }
            }
        }

        // ---------------------------------------------------------------- appearance
        item {
            SettingsCard("外观", Icons.Filled.Palette) {
                Text("主题", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0 to "跟随系统", 1 to "浅色", 2 to "深色").forEach { (mode, label) ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = {
                                themeMode = mode
                                app.setThemeMode(mode)
                            },
                            label = { Text(label) },
                            shape = RoundedCornerShape(10.dp),
                        )
                    }
                }
            }
        }

        // ---------------------------------------------------------------- playback
        item {
            SettingsCard("播放", Icons.Filled.Speed, tint = GoldDeep) {
                Text("默认倍速", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                SpeedChips(
                    selected = speed,
                    onSelect = {
                        speed = it
                        app.prefs.playbackSpeed = it
                        app.currentAudio?.setSpeed(it)
                    },
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "视频和有声书都从默认倍速开始；播放时也可以随时调整，最后使用的倍速会被记住。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---------------------------------------------------------------- server
        item {
            SettingsCard("服务器", Icons.Filled.Dns) {
                InfoRow("地址", api.config.display)
                InfoRow("版本", health?.let { "Vega ${it.version}" } ?: "—")
                Spacer(Modifier.height(6.dp))
                Text("证书指纹（SHA-256）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(
                    api.config.fingerprint,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { showForget = true }, shape = RoundedCornerShape(12.dp)) {
                    Text("更换服务器")
                }
            }
        }

        // ---------------------------------------------------------------- admin
        if (user.isAdmin) {
            item {
                SettingsCard("资源库扫描", Icons.Filled.Storage) {
                    val s = scan
                    val scanningLabel = if (s == null) "" else if (s.library == "all" || s.library.isBlank()) "全部资源库" else libraryLabel(s.library)
                    Text(
                        when {
                            s == null -> "正在读取扫描状态…"
                            s.running -> "正在扫描$scanningLabel… ${s.done}/${s.total}"
                            else -> scanSummary(s)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s != null && s.running && s.total > 0) {
                        Spacer(Modifier.height(8.dp))
                        ProgressLine((s.done.toFloat() / s.total.toFloat()).coerceIn(0f, 1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { startScan() },
                        enabled = !scanning && s?.running != true,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (scanning) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (scanning || s?.running == true) "扫描中…" else "扫描全部资源库")
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "新增或移动文件后扫描一次即可，Vega 只读取文件名和目录结构，不会刮削或改动任何文件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                SettingsCard("成员", Icons.Filled.PersonAdd) {
                    if (users.isEmpty()) {
                        Text("还没有其他成员", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    users.forEach { u ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(u.shownName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("@${u.username}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Pill(
                                if (u.isAdmin) "管理员" else "成员",
                                if (u.isAdmin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (u.id != user.id) {
                                IconButton(onClick = { deleteTarget = u }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "删除成员",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { showAddUser = true }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("添加成员")
                    }
                }
            }
            item {
                SettingsCard("缓存与硬件", Icons.Filled.Memory) {
                    val c = cache
                    if (c == null) {
                        Text("正在读取…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        InfoRow(
                            "热缓存",
                            if (c.hotEnabled) "已用 ${formatBytes(c.hotUsedBytes)} / ${formatBytes(c.hotLimitBytes)} · ${c.hotFiles} 个文件" else "未启用",
                        )
                        InfoRow(
                            "转码缓存",
                            "${formatBytes(c.transcodeUsedBytes)} / ${formatBytes(c.transcodeLimitBytes)} · ${c.transcodeFiles} 个文件",
                        )
                        InfoRow(
                            "硬件加速",
                            when {
                                c.hwAccel && c.hwAvailable -> "已启用" + (c.hwDevice.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                                c.hwAccel -> "已开启，但当前不可用"
                                else -> "未启用（使用 CPU 转码）"
                            },
                        )
                        if (c.gpus.isNotEmpty()) {
                            InfoRow(
                                "检测到的显卡",
                                c.gpus.joinToString("；") {
                                    "${it.kindLabel.ifBlank { it.kind }} ${it.name}${if (it.available) "" else "（不可用）"}"
                                },
                            )
                        }
                        if (c.jobs.isNotEmpty()) {
                            InfoRow(
                                "进行中的任务",
                                c.jobs.joinToString("；") {
                                    "媒体 #${it.mediaId} · ${it.status} ${percentText(it.progress)}".trim()
                                },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "缓存上限、显卡选择与资源库目录请在网页版「设置」中调整。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // ---------------------------------------------------------------- about
        item {
            SettingsCard("关于 Vega", Icons.Filled.Info, tint = MaterialTheme.colorScheme.onSurfaceVariant) {
                Text("Vega ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "无需刮削的 NAS 影视与有声书库。Vega 直接按文件夹识别内容：每部影片单独记住进度，每个直接包含视频的文件夹就是一个播放列表，每个直接包含音频的文件夹就是一本书。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Android 客户端 · 适配手机与平板 · Android 10 及以上",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // ---------------------------------------------------------------- dialogs

    if (showPwd) {
        var cur by remember { mutableStateOf("") }
        var next by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) showPwd = false },
            title = { Text("修改密码") },
            text = {
                Column {
                    OutlinedTextField(
                        value = cur,
                        onValueChange = { cur = it; err = "" },
                        label = { Text("当前密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = next,
                        onValueChange = { next = it; err = "" },
                        label = { Text("新密码（至少 10 位）") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = { confirm = it; err = "" },
                        label = { Text("确认新密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                    )
                    if (err.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        when {
                            cur.isEmpty() -> err = "请输入当前密码"
                            next.length < 10 -> err = "新密码至少 10 位"
                            next != confirm -> err = "两次输入的新密码不一致"
                            else -> {
                                busy = true
                                scope.launch {
                                    try {
                                        api.changePassword(cur, next)
                                        app.toast("密码已更新")
                                        showPwd = false
                                    } catch (e: Exception) {
                                        err = AppContainer.describeError(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "正在保存…" else "更新密码") }
            },
            dismissButton = { TextButton(onClick = { showPwd = false }, enabled = !busy) { Text("取消") } },
        )
    }

    if (showAddUser) {
        var username by remember { mutableStateOf("") }
        var displayName by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var admin by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) showAddUser = false },
            title = { Text("添加成员") },
            text = {
                Column {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; err = "" },
                        label = { Text("用户名") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it; err = "" },
                        label = { Text("显示名称（可选）") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; err = "" },
                        label = { Text("初始密码（至少 10 位）") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(12.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !admin, onClick = { admin = false }, label = { Text("成员") }, shape = RoundedCornerShape(10.dp))
                        FilterChip(selected = admin, onClick = { admin = true }, label = { Text("管理员") }, shape = RoundedCornerShape(10.dp))
                    }
                    if (err.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val name = username.trim()
                        when {
                            name.isEmpty() -> err = "请输入用户名"
                            password.length < 10 -> err = "初始密码至少 10 位"
                            else -> {
                                busy = true
                                scope.launch {
                                    try {
                                        api.createUser(name, password, displayName.trim(), if (admin) "admin" else "member")
                                        users = api.users()
                                        app.toast("已添加成员 $name")
                                        showAddUser = false
                                    } catch (e: Exception) {
                                        err = AppContainer.describeError(e)
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        }
                    },
                ) { Text(if (busy) "正在创建…" else "创建") }
            },
            dismissButton = { TextButton(onClick = { showAddUser = false }, enabled = !busy) { Text("取消") } },
        )
    }

    val target = deleteTarget
    if (target != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除成员") },
            text = { Text("确定删除 ${target.shownName}（@${target.username}）吗？该成员的播放进度也会一并删除，且无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch {
                        try {
                            api.deleteUser(target.id)
                            users = api.users()
                            app.toast("已删除成员 ${target.shownName}")
                        } catch (e: Exception) {
                            app.toast(AppContainer.describeError(e))
                        }
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }

    if (showForget) {
        AlertDialog(
            onDismissRequest = { showForget = false },
            title = { Text("更换服务器") },
            text = { Text("将退出登录并清除已保存的服务器地址与证书指纹，之后需要重新输入地址并核对指纹。") },
            confirmButton = {
                TextButton(onClick = {
                    showForget = false
                    onForgetServer()
                }) { Text("退出并更换", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showForget = false }) { Text("取消") } },
        )
    }
}

private fun scanSummary(s: ScanStatus): String {
    if (s.lastScan.isEmpty()) return "还没有扫描过"
    val parts = s.lastScan.entries.sortedBy { it.key }.map { (lib, at) ->
        val t = formatClock(at)
        "${libraryLabel(lib)} ${if (t.isBlank()) "已扫描" else t}"
    }
    return "上次扫描：" + parts.joinToString(" · ")
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.primary,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(10.dp)) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(7.dp).size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun StatChip(label: String, value: Int, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text("$value", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(88.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
}
