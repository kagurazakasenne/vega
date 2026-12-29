package com.vega.media.core

import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Playback speed steps offered in the player (same as the web client). */
val SPEEDS: List<Float> = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

/** Snap an arbitrary rate to one of the supported [SPEEDS], defaulting to 1x. */
fun normalizeSpeed(rate: Float): Float = SPEEDS.firstOrNull { abs(it - rate) < 0.001f } ?: 1f

/** 1:05, 12:30, 1:02:03 — never negative. */
fun formatTime(ms: Long): String {
    val total = (if (ms < 0) 0 else ms) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

/** Human duration: "0 分钟", "不到 1 分钟", "42 分钟", "1 小时 5 分钟", "2 小时". */
fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0 分钟"
    val totalMin = (ms / 60000.0).roundToLong()
    val h = totalMin / 60
    val m = totalMin % 60
    if (h >= 1) return if (m > 0) "$h 小时 $m 分钟" else "$h 小时"
    if (totalMin <= 0) return "不到 1 分钟"
    return "$totalMin 分钟"
}

/** "今天 20:15", "12 月 29 日 20:15" or "2025-12-29" for a unix timestamp in seconds. */
fun formatClock(epochSec: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (epochSec <= 0) return ""
    val d = Calendar.getInstance().apply { timeInMillis = epochSec * 1000 }
    val now = Calendar.getInstance().apply { timeInMillis = nowMs }
    val pad = { n: Int -> String.format(Locale.US, "%02d", n) }
    val hm = "${pad(d.get(Calendar.HOUR_OF_DAY))}:${pad(d.get(Calendar.MINUTE))}"
    if (d.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
        d.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
    ) {
        return "今天 $hm"
    }
    if (d.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
        return "${d.get(Calendar.MONTH) + 1} 月 ${d.get(Calendar.DAY_OF_MONTH)} 日 $hm"
    }
    return String.format(Locale.US, "%d-%02d-%02d", d.get(Calendar.YEAR), d.get(Calendar.MONTH) + 1, d.get(Calendar.DAY_OF_MONTH))
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val gb = 1024.0 * 1024.0 * 1024.0
    val mb = 1024.0 * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> "${(bytes / mb).roundToLong()} MB"
        else -> "${maxOf(1, (bytes / 1024.0).roundToLong())} KB"
    }
}

/** "1×", "1.25×", "1.5×", "2×". */
fun formatSpeed(rate: Float): String {
    val r = normalizeSpeed(rate)
    val text = if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString().trimEnd('0').trimEnd('.')
    return "$text×"
}

/** Percentage text: "100%", "<0.1%", "4.2%", "37%". */
fun percentText(p: Double?): String {
    if (p == null || p.isNaN() || p.isInfinite()) return ""
    val v = p.coerceIn(0.0, 100.0)
    if (v >= 99.95) return "100%"
    if (v > 0 && v < 0.1) return "<0.1%"
    return if (v < 10) String.format(Locale.US, "%.1f%%", v) else String.format(Locale.US, "%.0f%%", v)
}

fun speedLabel(mode: String): String = when (mode) {
    "remux" -> "转封装"
    "transcode" -> "转码"
    else -> "直连"
}

fun modeLabel(mode: String, height: String = ""): String {
    val base = speedLabel(mode)
    if (mode != "transcode" || height.isBlank() || height == "auto") return base
    val tag = if (height == "source") "原分辨率" else "${height}p"
    return "$base · $tag"
}

fun libraryLabel(lib: String): String = when (lib) {
    "movies" -> "电影"
    "series" -> "剧集"
    "audiobooks" -> "有声书"
    else -> lib
}

fun greeting(hour: Int): String = when {
    hour < 5 -> "夜深了"
    hour < 11 -> "早上好"
    hour < 13 -> "中午好"
    hour < 18 -> "下午好"
    else -> "晚上好"
}

/** "约 40 秒" / "约 3 分钟" / "约 1 小时 5 分钟". */
fun formatEta(seconds: Long): String = when {
    seconds <= 0 -> ""
    seconds < 60 -> "约 $seconds 秒"
    seconds < 3600 -> "约 ${(seconds + 59) / 60} 分钟"
    else -> "约 ${formatDuration(seconds * 1000)}"
}

/**
 * Where playback should start for a saved progress record. Mirrors the web
 * player: resume only when more than 3 s were watched, the item is not
 * completed and at least 5 s remain; otherwise start from the beginning.
 */
fun resumePositionMs(progress: MediaProgress?, durationMs: Long, startFresh: Boolean = false): Long {
    if (startFresh || progress == null || progress.completed) return 0
    val dur = if (progress.durationMs > 0) progress.durationMs else durationMs
    val pos = progress.positionMs
    if (pos <= 3000) return 0
    if (dur > 0 && pos >= dur - 5000) return 0
    return pos
}

/** Autosave policy: at most every 5 s, and only after the position moved > 1.5 s. */
fun shouldSaveProgress(lastSaveAtMs: Long, lastPosMs: Long, nowMs: Long, posMs: Long): Boolean {
    if (lastSaveAtMs <= 0) return false
    return nowMs - lastSaveAtMs > 5000 && abs(posMs - lastPosMs) > 1500
}

/** Clamp a seek target into [0, duration - 50ms] (or >= 0 when the duration is unknown). */
fun clampSeek(ms: Long, durationMs: Long): Long {
    val max = if (durationMs > 0) maxOf(0L, durationMs - 50) else Long.MAX_VALUE
    return ms.coerceIn(0L, max)
}

fun progressFraction(positionMs: Long, durationMs: Long): Float {
    if (durationMs <= 0) return 0f
    return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Default subtitle choice: an explicit "off" stays off, a remembered id is used
 * when it still exists and is convertible, otherwise the first convertible
 * subtitle. Returns null for "off".
 */
fun pickDefaultSubtitle(subtitles: List<Subtitle>, stored: String?): Long? {
    if (stored == "off") return null
    val wanted = stored?.toLongOrNull()
    if (wanted != null) {
        val found = subtitles.firstOrNull { it.id == wanted && it.convertible }
        if (found != null) return found.id
    }
    return subtitles.firstOrNull { it.convertible }?.id
}

fun subtitleSourceLabel(source: String): String = when (source) {
    "external" -> "外挂"
    "embedded" -> "内嵌"
    else -> "上传"
}

/** Index of the next episode in a playlist, or -1 when the current one is the last. */
fun nextTrackIndex(index: Int, size: Int): Int = if (index >= 0 && index < size - 1) index + 1 else -1

enum class PrevAction { NONE, RESTART, PREVIOUS }

/** Previous-episode button: restart first, jump back only within the first 3 s. */
fun prevAction(index: Int, positionMs: Long): PrevAction = when {
    index > 0 && positionMs <= 3000 -> PrevAction.PREVIOUS
    positionMs > 0 -> PrevAction.RESTART
    else -> PrevAction.NONE
}

// ---------------------------------------------------------------- roam copy

fun roamFinished(item: RoamItem): Boolean = item.percent >= 99.95

fun roamStarted(item: RoamItem): Boolean = item.percent > 0 && !roamFinished(item)

/** Progress line under the title in the roam sheet. */
fun roamProgressLine(item: RoamItem): String {
    val finished = roamFinished(item)
    val started = roamStarted(item)
    if (item.kind == "movie") {
        return when {
            finished -> if (item.durationMs > 0) "已看完 · 时长 ${formatTime(item.durationMs)}" else "已看完"
            started -> "已看 ${percentText(item.percent)} · 看到 ${formatTime(item.progress?.positionMs ?: 0)} / ${formatTime(item.durationMs)}"
            else -> if (item.durationMs > 0) "还没看过 · 时长 ${formatTime(item.durationMs)}" else "还没看过"
        }
    }
    val parts = ArrayList<String>(4)
    if (finished) parts.add("已全部听完")
    else if (started && item.trackIndex > 0) parts.add("听到 第 ${item.trackIndex} 集")
    if (started) parts.add("已听 ${percentText(item.percent)}")
    if (parts.isEmpty()) parts.add("还没开始")
    if (item.trackCount > 0) parts.add("共 ${item.trackCount} 集")
    if (item.durationMs > 0) parts.add("时长 ${formatDuration(item.durationMs)}")
    return parts.joinToString(" · ")
}

/** Primary button label in the roam sheet. */
fun roamActionLabel(item: RoamItem): String {
    val finished = roamFinished(item)
    return if (item.kind == "movie") {
        when {
            finished -> "重新观看"
            roamStarted(item) -> "继续观看"
            else -> "立即观看"
        }
    } else {
        if (finished) "再听一遍" else "查看列表"
    }
}

/** Small hint under the roam actions. */
fun roamHint(scope: String, item: RoamItem?, total: Int?): String {
    if (item == null || total == null || total <= 0) return "随机挑选，不会改动任何文件"
    val who = if (scope == "all") "三个库" else item.libraryLabel
    return "${who}共 $total 个可漫游条目 · 随机挑选，不会改动任何文件"
}

// ---------------------------------------------------------------- URLs

/** Absolute URL for a server-relative path such as /api/images/... or /api/media/1/stream. */
fun joinUrl(baseUrl: String, path: String?): String? {
    if (path.isNullOrBlank()) return null
    if (path.startsWith("http://") || path.startsWith("https://")) return path
    return baseUrl.trimEnd('/') + if (path.startsWith("/")) path else "/$path"
}

/** Stable non-negative hash used for placeholder cover gradients. */
fun seedOf(text: String): Int {
    var h = -2128831035 // 2166136261 as a signed Int (FNV-1a offset basis)
    for (c in text) {
        h = h xor c.code
        h *= 16777619
    }
    return h and 0x7FFFFFFF
}
