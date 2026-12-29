package com.vega.media.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Wire models for the Vega HTTP API. Field names are camelCase in Kotlin and
// mapped to the server's snake_case JSON by ApiJson (JsonNamingStrategy.SnakeCase).

@Serializable
data class User(
    val id: Long = 0,
    val username: String = "",
    val displayName: String = "",
    val role: String = "member",
    val createdAt: Long = 0,
) {
    val isAdmin: Boolean get() = role == "admin"
    val shownName: String get() = displayName.ifBlank { username }
}

@Serializable
data class UserStats(val completed: Int = 0, val inProgress: Int = 0)

@Serializable
data class AuthStatus(
    val setupRequired: Boolean = false,
    val authenticated: Boolean = false,
    val user: User? = null,
)

@Serializable
data class MeResponse(val user: User = User(), val stats: UserStats = UserStats())

@Serializable
data class UsersResponse(val users: List<User> = emptyList())

@Serializable
data class MediaProgress(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val completed: Boolean = false,
    val updatedAt: Long = 0,
)

@Serializable
data class PlaylistProgress(
    val mediaId: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val completed: Boolean = false,
    val updatedAt: Long = 0,
    val trackIndex: Int = 0,
    val trackCount: Int = 0,
    val percent: Double = 0.0,
)

@Serializable
data class MediaItem(
    val id: Long = 0,
    val library: String = "",
    val folderPath: String = "",
    val title: String = "",
    val fileName: String = "",
    val kind: String = "",
    val ext: String = "",
    val size: Long = 0,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String = "",
    val audioCodec: String = "",
    val container: String = "",
    val playMode: String = "direct",
    val thumb: String = "",
    val index: Int = 0,
    val progress: MediaProgress? = null,
    val addedAt: Long = 0,
) {
    val isVideo: Boolean get() = kind == "video"
}

@Serializable
data class FolderItem(
    val library: String = "",
    val path: String = "",
    val name: String = "",
    val cover: String = "",
    val isPlaylist: Boolean = false,
    val itemCount: Int = 0,
    val totalCount: Int = 0,
    val durationMs: Long = 0,
    val progress: PlaylistProgress? = null,
)

@Serializable
data class Crumb(val name: String = "", val path: String = "")

@Serializable
data class BrowseResponse(
    val library: String = "",
    val path: String = "",
    val folder: FolderItem = FolderItem(),
    val crumbs: List<Crumb> = emptyList(),
    val folders: List<FolderItem> = emptyList(),
    val items: List<MediaItem> = emptyList(),
)

@Serializable
data class PlaylistResponse(
    val library: String = "",
    val path: String = "",
    val folder: FolderItem = FolderItem(),
    val crumbs: List<Crumb> = emptyList(),
    val tracks: List<MediaItem> = emptyList(),
    val durationMs: Long = 0,
    val progress: PlaylistProgress? = null,
)

@Serializable
data class Subtitle(
    val id: Long = 0,
    val mediaId: Long = 0,
    val source: String = "external",
    val label: String = "",
    val lang: String = "",
    val format: String = "",
    val convertible: Boolean = false,
)

@Serializable
data class MediaDetail(
    val id: Long = 0,
    val library: String = "",
    val folderPath: String = "",
    val title: String = "",
    val fileName: String = "",
    val kind: String = "",
    val ext: String = "",
    val size: Long = 0,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val videoCodec: String = "",
    val audioCodec: String = "",
    val container: String = "",
    val playMode: String = "direct",
    val thumb: String = "",
    val index: Int = 0,
    val progress: MediaProgress? = null,
    val addedAt: Long = 0,
    val filePath: String = "",
    val subtitles: List<Subtitle> = emptyList(),
) {
    val isVideo: Boolean get() = kind == "video"
}

@Serializable
data class PlayInfo(
    val mediaId: Long = 0,
    val mode: String = "direct",
    val status: String = "idle",
    val progress: Double = 0.0,
    val speed: String = "",
    val etaSeconds: Long = 0,
    val message: String = "",
    val streamUrl: String = "",
    val height: String = "",
    val hw: Boolean = false,
) {
    val isReady: Boolean get() = status == "ready"
    val isError: Boolean get() = status == "error"
}

@Serializable
data class ScanStatus(
    val running: Boolean = false,
    val library: String = "",
    val phase: String = "",
    val total: Int = 0,
    val done: Int = 0,
    val current: String = "",
    val startedAt: Long = 0,
    val finishedAt: Long = 0,
    val lastScan: Map<String, Long> = emptyMap(),
    val needsScan: Map<String, Boolean> = emptyMap(),
)

@Serializable
data class HomeLibrary(
    val type: String = "",
    val label: String = "",
    val enabled: Boolean = false,
    val itemCount: Int = 0,
    val playlistCount: Int = 0,
    val durationMs: Long = 0,
    val lastScanAt: Long = 0,
    val needsScan: Boolean = false,
    val covers: List<String> = emptyList(),
)

@Serializable
data class ContinueItem(
    val kind: String = "movie",
    val library: String = "",
    val folderPath: String = "",
    val mediaId: Long = 0,
    val title: String = "",
    val subtitle: String = "",
    val cover: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val percent: Double = 0.0,
    val trackIndex: Int = 0,
    val trackCount: Int = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class HomeResponse(
    @SerialName("continue") val continueItems: List<ContinueItem> = emptyList(),
    val continueByLibrary: Map<String, List<ContinueItem>> = emptyMap(),
    val libraries: List<HomeLibrary> = emptyList(),
    val scan: ScanStatus = ScanStatus(),
)

@Serializable
data class RoamItem(
    val kind: String = "movie",
    val key: String = "",
    val library: String = "",
    val libraryLabel: String = "",
    val folderPath: String = "",
    val mediaId: Long = 0,
    val title: String = "",
    val subtitle: String = "",
    val cover: String = "",
    val playMode: String = "",
    val durationMs: Long = 0,
    val itemCount: Int = 0,
    val trackIndex: Int = 0,
    val trackCount: Int = 0,
    val percent: Double = 0.0,
    val progress: MediaProgress? = null,
)

@Serializable
data class RoamResponse(val item: RoamItem? = null, val total: Int = 0)

@Serializable
data class HealthInfo(
    val status: String = "",
    val name: String = "",
    val version: String = "",
    val time: Long = 0,
    val tlsFingerprint: String = "",
    val tlsPort: String = "",
)

@Serializable
data class GPUInfo(
    val id: String = "",
    val kind: String = "other",
    val kindLabel: String = "",
    val vendor: String = "",
    val name: String = "",
    val node: String = "",
    val backend: String = "",
    val available: Boolean = false,
    val reason: String = "",
)

@Serializable
data class CacheStatus(
    val hotEnabled: Boolean = false,
    val hotLimitBytes: Long = 0,
    val hotUsedBytes: Long = 0,
    val hotFiles: Int = 0,
    val transcodeLimitBytes: Long = 0,
    val transcodeUsedBytes: Long = 0,
    val transcodeFiles: Int = 0,
    val hwAccel: Boolean = false,
    val hwAvailable: Boolean = false,
    val hwDevice: String = "",
    val hwBackend: String = "",
    val hwChoice: String = "",
    val gpus: List<GPUInfo> = emptyList(),
    val jobs: List<PlayInfo> = emptyList(),
)

@Serializable
data class SubtitleUploadResponse(val subtitle: Subtitle = Subtitle())

@Serializable
data class ErrorBody(val error: String = "")
