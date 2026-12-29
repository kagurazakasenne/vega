package com.vega.media.ui

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.vega.media.AppContainer
import com.vega.media.SessionState
import com.vega.media.core.User
import com.vega.media.core.VegaApi
import com.vega.media.player.AudioController
import com.vega.media.player.PlaybackService
import kotlinx.coroutines.launch

sealed interface Dest {
    data object Home : Dest
    data class Library(val library: String) : Dest
    data object Settings : Dest
    data class Playlist(val library: String, val path: String) : Dest
    data class Watch(
        val mediaId: Long,
        val library: String = "",
        val folderPath: String = "",
        val startFresh: Boolean = false,
    ) : Dest
}

@Composable
fun VegaRoot(app: AppContainer) {
    val themeMode by app.themeMode.collectAsState()
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    VegaTheme(darkTheme = dark) {
        val session by app.session.collectAsState()
        val baseUrl = (session as? SessionState.LoggedIn)?.api?.baseUrl ?: ""
        CompositionLocalProvider(LocalBaseUrl provides baseUrl) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (val s = session) {
                    is SessionState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        VegaLogo(72.dp)
                    }
                    is SessionState.LoggedOut -> LoginScreen(app, s.notice)
                    is SessionState.LoggedIn -> LoggedInRoot(app, s.api, s.user, s.audio)
                }
            }
        }
    }
}

@Composable
private fun LoggedInRoot(app: AppContainer, api: VegaApi, user: User, audio: AudioController) {
    val context = LocalContext.current
    val stack = remember { mutableStateListOf<Dest>(Dest.Home) }
    var showNowPlaying by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val current = stack.last()

    LaunchedEffect(Unit) {
        app.messages.collect { snackbar.showSnackbar(it) }
    }

    // Android 13+ needs runtime permission for the playback notification.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Bind the MediaSessionService while signed in: this gives audiobook playback its
    // media notification and keeps it alive in the background.
    DisposableEffect(audio, context) {
        var controller: MediaController? = null
        var future: ListenableFuture<MediaController>? = null
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            try {
                controller = f.get()
            } catch (_: Exception) {
                // Service unavailable (e.g. process shutting down).
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            controller?.release()
            future?.let { MediaController.releaseFuture(it) }
        }
    }

    val audioState by audio.state.collectAsState()
    LaunchedEffect(audioState.active) {
        if (!audioState.active) showNowPlaying = false
    }

    fun push(dest: Dest) {
        stack.add(dest)
    }

    fun switchTab(dest: Dest) {
        stack.clear()
        stack.add(dest)
    }

    fun pop() {
        if (stack.size > 1) {
            val top = stack.removeAt(stack.lastIndex)
            if (top is Dest.Watch) app.bumpData()
        }
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val isWatch = current is Dest.Watch
        val showMini = audioState.active && !isWatch
        val tabItems: List<Triple<Dest, ImageVector, String>> = listOf(
            Triple(Dest.Home, Icons.Filled.Home, "首页"),
            Triple(Dest.Library("movies"), Icons.Filled.Movie, "电影"),
            Triple(Dest.Library("series"), Icons.Filled.Tv, "剧集"),
            Triple(Dest.Library("audiobooks"), Icons.Filled.Headphones, "有声书"),
            Triple(Dest.Settings, Icons.Filled.Settings, "设置"),
        )

        Row(Modifier.fillMaxSize()) {
            if (wide) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    Spacer(Modifier.statusBarsPadding().height(14.dp))
                    VegaLogo(38.dp)
                    Spacer(Modifier.height(16.dp))
                    tabItems.forEach { (dest, icon, label) ->
                        val selected = current == dest
                        NavigationRailItem(
                            selected = selected,
                            onClick = { switchTab(dest) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.navigationBarsPadding().height(10.dp))
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = if (isWatch) Color.Black else MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (!isWatch && (showMini || (!wide && stack.size == 1))) {
                        Column {
                            if (showMini) MiniAudioBar(audio, onOpen = { showNowPlaying = true })
                            if (!wide && stack.size == 1) {
                                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                                    tabItems.forEach { (dest, icon, label) ->
                                        val selected = current == dest
                                        NavigationBarItem(
                                            selected = selected,
                                            onClick = { switchTab(dest) },
                                            icon = { Icon(icon, contentDescription = label) },
                                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (val cur = current) {
                        Dest.Home -> HomeScreen(
                            app = app,
                            api = api,
                            user = user,
                            onOpenWatch = { id, lib, folder -> push(Dest.Watch(id, lib, folder)) },
                            onOpenPlaylist = { lib, path -> push(Dest.Playlist(lib, path)) },
                            onOpenLibrary = { switchTab(Dest.Library(it)) },
                        )
                        is Dest.Library -> BrowseScreen(
                            app = app,
                            api = api,
                            library = cur.library,
                            onOpenPlaylist = { lib, path -> push(Dest.Playlist(lib, path)) },
                            onOpenWatch = { id, lib, folder -> push(Dest.Watch(id, lib, folder)) },
                        )
                        Dest.Settings -> SettingsScreen(
                            app = app,
                            api = api,
                            user = user,
                            onForgetServer = { app.forgetServer() },
                        )
                        is Dest.Playlist -> PlaylistScreen(
                            app = app,
                            api = api,
                            library = cur.library,
                            path = cur.path,
                            onBack = { pop() },
                            onOpenWatch = { id, lib, folder, fresh -> push(Dest.Watch(id, lib, folder, fresh)) },
                        )
                        is Dest.Watch -> WatchScreen(
                            app = app,
                            api = api,
                            mediaId = cur.mediaId,
                            library = cur.library,
                            folderPath = cur.folderPath,
                            startFresh = cur.startFresh,
                            onBack = { pop() },
                            onNextEpisode = { nextId ->
                                val top = stack.lastOrNull()
                                if (top is Dest.Watch) {
                                    stack[stack.lastIndex] = top.copy(mediaId = nextId, startFresh = false)
                                } else {
                                    push(Dest.Watch(nextId, cur.library, cur.folderPath))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showNowPlaying && audioState.active) {
        NowPlayingSheet(audio, onDismiss = { showNowPlaying = false })
    }
}
