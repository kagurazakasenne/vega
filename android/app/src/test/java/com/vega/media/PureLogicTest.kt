package com.vega.media

import com.vega.media.core.AddressParser
import com.vega.media.core.MediaProgress
import com.vega.media.core.PrevAction
import com.vega.media.core.RoamItem
import com.vega.media.core.Subtitle
import com.vega.media.core.clampSeek
import com.vega.media.core.fingerprintOf
import com.vega.media.core.formatBytes
import com.vega.media.core.formatClock
import com.vega.media.core.formatDuration
import com.vega.media.core.formatEta
import com.vega.media.core.formatSpeed
import com.vega.media.core.formatTime
import com.vega.media.core.greeting
import com.vega.media.core.joinUrl
import com.vega.media.core.libraryLabel
import com.vega.media.core.modeLabel
import com.vega.media.core.nextTrackIndex
import com.vega.media.core.normalizeFingerprint
import com.vega.media.core.normalizeSpeed
import com.vega.media.core.percentText
import com.vega.media.core.pickDefaultSubtitle
import com.vega.media.core.prevAction
import com.vega.media.core.progressFraction
import com.vega.media.core.resumePositionMs
import com.vega.media.core.roamActionLabel
import com.vega.media.core.roamHint
import com.vega.media.core.roamProgressLine
import com.vega.media.core.sameFingerprint
import com.vega.media.core.seedOf
import com.vega.media.core.shouldSaveProgress
import com.vega.media.core.speedLabel
import com.vega.media.core.subtitleSourceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class PureLogicTest {

    // ---------------------------------------------------------------- address parsing

    @Test
    fun addressParsesPlainHostWithDefaultPort() {
        val p = AddressParser.parse("192.168.1.20")
        assertEquals("192.168.1.20", p?.host)
        assertEquals(8443, p?.port)
    }

    @Test
    fun addressParsesHostAndPort() {
        val p = AddressParser.parse("192.168.1.20:9443")
        assertEquals("192.168.1.20", p?.host)
        assertEquals(9443, p?.port)
    }

    @Test
    fun addressStripsSchemeAndPath() {
        val p = AddressParser.parse("  https://nas.local:8443/some/path  ")
        assertEquals("nas.local", p?.host)
        assertEquals(8443, p?.port)
    }

    @Test
    fun addressParsesBracketedIpv6() {
        val p = AddressParser.parse("[fd00::1]:8443")
        assertEquals("fd00::1", p?.host)
        assertEquals(8443, p?.port)
        val bare = AddressParser.parse("[fd00::1]")
        assertEquals("fd00::1", bare?.host)
        assertEquals(8443, bare?.port)
    }

    @Test
    fun addressRejectsGarbage() {
        assertNull(AddressParser.parse(""))
        assertNull(AddressParser.parse("   "))
        assertNull(AddressParser.parse("nas local"))
        assertNull(AddressParser.parse("192.168.1.20:0"))
        assertNull(AddressParser.parse("192.168.1.20:70000"))
        assertNull(AddressParser.parse("192.168.1.20:abc"))
        assertNull(AddressParser.parse("[fd00::1]x"))
        assertNull(AddressParser.parse("http://"))
        assertNull(AddressParser.parse(":8443"))
        assertNull(AddressParser.parse("host!name"))
    }

    // ---------------------------------------------------------------- certificate fingerprints

    @Test
    fun fingerprintMatchesKnownSha256Vector() {
        // SHA-256("abc")
        assertEquals(
            "BA:78:16:BF:8F:01:CF:EA:41:41:40:DE:5D:AE:22:23:B0:03:61:A3:96:17:7A:9C:B4:10:FF:61:F2:00:15:AD",
            fingerprintOf("abc".toByteArray()),
        )
    }

    @Test
    fun fingerprintNormalisationIgnoresCaseAndSeparators() {
        val fp = fingerprintOf("vega".toByteArray())
        assertEquals(fp.replace(":", ""), normalizeFingerprint(fp.lowercase()))
        assertTrue(sameFingerprint(fp, fp.lowercase().replace(":", " ")))
        assertFalse(sameFingerprint(fp, fp.dropLast(3)))
        assertFalse(sameFingerprint("AB:CD", "AB:CD"))
    }

    // ---------------------------------------------------------------- formatting

    @Test
    fun timeFormatting() {
        assertEquals("0:00", formatTime(0))
        assertEquals("0:00", formatTime(-500))
        assertEquals("0:05", formatTime(5_000))
        assertEquals("1:05", formatTime(65_000))
        assertEquals("59:59", formatTime(3_599_000))
        assertEquals("1:02:05", formatTime(3_725_000))
    }

    @Test
    fun durationFormatting() {
        assertEquals("0 分钟", formatDuration(0))
        assertEquals("不到 1 分钟", formatDuration(20_000))
        assertEquals("1 分钟", formatDuration(60_000))
        assertEquals("42 分钟", formatDuration(42 * 60_000L))
        assertEquals("1 小时 5 分钟", formatDuration(65 * 60_000L))
        assertEquals("2 小时", formatDuration(120 * 60_000L))
    }

    @Test
    fun byteFormatting() {
        assertEquals("0 MB", formatBytes(0))
        assertEquals("1 KB", formatBytes(512))
        assertEquals("2 KB", formatBytes(1536))
        assertEquals("5 MB", formatBytes(5L * 1024 * 1024))
        assertEquals("2.50 GB", formatBytes((2.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun speedFormatting() {
        assertEquals("1×", formatSpeed(1f))
        assertEquals("1.25×", formatSpeed(1.25f))
        assertEquals("1.5×", formatSpeed(1.5f))
        assertEquals("1.75×", formatSpeed(1.75f))
        assertEquals("2×", formatSpeed(2f))
        assertEquals("1×", formatSpeed(3f)) // unsupported rates fall back to 1x
    }

    @Test
    fun speedNormalisation() {
        assertEquals(1f, normalizeSpeed(0.9f))
        assertEquals(1.5f, normalizeSpeed(1.5001f))
        assertEquals(2f, normalizeSpeed(2f))
    }

    @Test
    fun percentTextFormatting() {
        assertEquals("", percentText(null))
        assertEquals("", percentText(Double.NaN))
        assertEquals("0.0%", percentText(0.0))
        assertEquals("<0.1%", percentText(0.05))
        assertEquals("4.3%", percentText(4.26))
        assertEquals("37%", percentText(37.4))
        assertEquals("100%", percentText(99.96))
        assertEquals("100%", percentText(150.0))
    }

    @Test
    fun modeLabels() {
        assertEquals("直连", speedLabel("direct"))
        assertEquals("转封装", speedLabel("remux"))
        assertEquals("转码", speedLabel("transcode"))
        assertEquals("直连", speedLabel(""))
    }

    @Test
    fun libraryLabels() {
        assertEquals("电影", libraryLabel("movies"))
        assertEquals("剧集", libraryLabel("series"))
        assertEquals("有声书", libraryLabel("audiobooks"))
        assertEquals("other", libraryLabel("other"))
    }

    @Test
    fun greetingsByHour() {
        assertEquals("夜深了", greeting(2))
        assertEquals("早上好", greeting(8))
        assertEquals("中午好", greeting(12))
        assertEquals("下午好", greeting(15))
        assertEquals("晚上好", greeting(20))
    }

    @Test
    fun etaFormatting() {
        assertEquals("", formatEta(0))
        assertEquals("约 40 秒", formatEta(40))
        assertEquals("约 1 分钟", formatEta(60))
        assertEquals("约 2 分钟", formatEta(61))
        assertEquals("约 1 小时 5 分钟", formatEta(3900))
    }

    @Test
    fun clockFormatting() {
        fun sec(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
            Calendar.getInstance().apply { set(y, m, d, h, min, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis / 1000

        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 29, 22, 0, 0) }.timeInMillis
        assertEquals("今天 20:15", formatClock(sec(2026, Calendar.DECEMBER, 29, 20, 15), now))
        assertEquals("12 月 25 日 09:05", formatClock(sec(2026, Calendar.DECEMBER, 25, 9, 5), now))
        assertEquals("2025-01-02", formatClock(sec(2025, Calendar.JANUARY, 2, 9, 5), now))
        assertEquals("", formatClock(0, now))
    }

    // ---------------------------------------------------------------- progress & resume

    @Test
    fun resumeOnlyForMeaningfulProgress() {
        assertEquals(0, resumePositionMs(null, 100_000))
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 2_000, durationMs = 100_000), 100_000))
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 3_000, durationMs = 100_000), 100_000))
        assertEquals(10_000, resumePositionMs(MediaProgress(positionMs = 10_000, durationMs = 100_000), 100_000))
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 10_000, durationMs = 100_000), 100_000, startFresh = true))
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 50_000, durationMs = 100_000, completed = true), 100_000))
        // within 5 s of the end -> start over
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 96_000, durationMs = 100_000), 100_000))
        assertEquals(94_000, resumePositionMs(MediaProgress(positionMs = 94_000, durationMs = 100_000), 100_000))
        // falls back to the media duration when the record has none
        assertEquals(0, resumePositionMs(MediaProgress(positionMs = 96_000, durationMs = 0), 100_000))
        assertEquals(20_000, resumePositionMs(MediaProgress(positionMs = 20_000, durationMs = 0), 100_000))
        // an unknown duration cannot prove the item is near its end
        assertEquals(20_000, resumePositionMs(MediaProgress(positionMs = 20_000, durationMs = 0), 0))
    }

    @Test
    fun autosavePolicy() {
        assertFalse(shouldSaveProgress(0, 0, 10_000, 5_000))
        assertFalse(shouldSaveProgress(1_000, 1_000, 5_000, 4_500))
        assertFalse(shouldSaveProgress(1_000, 1_000, 6_001, 2_400))
        assertTrue(shouldSaveProgress(1_000, 1_000, 6_001, 2_600))
        assertTrue(shouldSaveProgress(1_000, 5_000, 6_001, 3_000))
        assertFalse(shouldSaveProgress(1_000, 1_000, 6_001, 1_000))
    }

    @Test
    fun seekClamping() {
        assertEquals(0, clampSeek(-100, 100_000))
        assertEquals(50_000, clampSeek(50_000, 100_000))
        assertEquals(99_950, clampSeek(120_000, 100_000))
        assertEquals(123, clampSeek(123, 0))
    }

    @Test
    fun progressFractionIsClamped() {
        assertEquals(0f, progressFraction(0, 0))
        assertEquals(0.5f, progressFraction(50, 100))
        assertEquals(1f, progressFraction(200, 100))
        assertEquals(0f, progressFraction(-10, 100))
    }

    @Test
    fun episodeNavigation() {
        assertEquals(1, nextTrackIndex(0, 3))
        assertEquals(2, nextTrackIndex(1, 3))
        assertEquals(-1, nextTrackIndex(2, 3))
        assertEquals(-1, nextTrackIndex(0, 1))
        assertEquals(-1, nextTrackIndex(5, 3))
        assertEquals(-1, nextTrackIndex(-1, 3))
    }

    @Test
    fun previousButtonBehaviour() {
        assertEquals(PrevAction.NONE, prevAction(0, 0))
        assertEquals(PrevAction.RESTART, prevAction(0, 5_000))
        assertEquals(PrevAction.PREVIOUS, prevAction(1, 2_000))
        assertEquals(PrevAction.PREVIOUS, prevAction(2, 3_000))
        assertEquals(PrevAction.RESTART, prevAction(1, 3_001))
    }

    // ---------------------------------------------------------------- subtitles

    private val subs = listOf(
        Subtitle(id = 1, label = "English", lang = "en", format = "srt", source = "external", convertible = true),
        Subtitle(id = 2, label = "简体中文", lang = "zh", format = "pgs", source = "embedded", convertible = false),
        Subtitle(id = 3, label = "中文", lang = "zh", format = "ass", source = "external", convertible = true),
    )

    @Test
    fun defaultSubtitleSelection() {
        assertNull(pickDefaultSubtitle(subs, "off"))
        assertEquals(3L, pickDefaultSubtitle(subs, "3"))
        assertEquals(1L, pickDefaultSubtitle(subs, "2")) // remembered id is not convertible -> first convertible
        assertEquals(1L, pickDefaultSubtitle(subs, "99")) // remembered id is gone -> first convertible
        assertEquals(1L, pickDefaultSubtitle(subs, null))
        assertEquals(3L, pickDefaultSubtitle(subs.filter { it.id == 3L }, null))
        assertNull(pickDefaultSubtitle(subs.filter { !it.convertible }, null))
        assertNull(pickDefaultSubtitle(emptyList(), null))
    }

    @Test
    fun subtitleSourceLabels() {
        assertEquals("外挂", subtitleSourceLabel("external"))
        assertEquals("内嵌", subtitleSourceLabel("embedded"))
        assertEquals("上传", subtitleSourceLabel("uploaded"))
    }

    // ---------------------------------------------------------------- roam copy

    private fun movie(percent: Double, pos: Long = 0, dur: Long = 6_000_000) = RoamItem(
        kind = "movie", key = "movies:1", library = "movies", libraryLabel = "电影",
        mediaId = 1, title = "Interstellar", durationMs = dur, percent = percent,
        progress = if (percent > 0) MediaProgress(positionMs = pos, durationMs = dur, completed = percent >= 99.95) else null,
    )

    private fun playlist(
        percent: Double,
        trackIndex: Int = 0,
        trackCount: Int = 12,
        dur: Long = 7_200_000,
        lib: String = "audiobooks",
        label: String = "有声书",
    ) = RoamItem(
        kind = "playlist", key = "$lib:book", library = lib, libraryLabel = label, folderPath = "book",
        title = "三体", durationMs = dur, itemCount = trackCount, trackIndex = trackIndex, trackCount = trackCount, percent = percent,
    )

    @Test
    fun roamMovieCopy() {
        val fresh = movie(0.0)
        assertEquals("立即观看", roamActionLabel(fresh))
        assertEquals("还没看过 · 时长 1:40:00", roamProgressLine(fresh))

        val started = movie(35.0, pos = 60_000)
        assertEquals("继续观看", roamActionLabel(started))
        assertEquals("已看 35% · 看到 1:00 / 1:40:00", roamProgressLine(started))

        val done = movie(100.0)
        assertEquals("重新观看", roamActionLabel(done))
        assertEquals("已看完 · 时长 1:40:00", roamProgressLine(done))
    }

    @Test
    fun roamPlaylistCopy() {
        val fresh = playlist(0.0, trackCount = 5, dur = 42 * 60_000L)
        assertEquals("查看列表", roamActionLabel(fresh))
        assertEquals("还没开始 · 共 5 集 · 时长 42 分钟", roamProgressLine(fresh))

        val started = playlist(20.4, trackIndex = 3, trackCount = 12)
        assertEquals("查看列表", roamActionLabel(started))
        assertEquals("听到 第 3 集 · 已听 20% · 共 12 集 · 时长 2 小时", roamProgressLine(started))

        val done = playlist(100.0, trackIndex = 12, trackCount = 12)
        assertEquals("再听一遍", roamActionLabel(done))
        assertEquals("已全部听完 · 共 12 集 · 时长 2 小时", roamProgressLine(done))

        // started but on the first episode: no "听到 第 N 集" prefix
        val firstEp = playlist(5.0, trackIndex = 0, trackCount = 12)
        assertEquals("已听 5.0% · 共 12 集 · 时长 2 小时", roamProgressLine(firstEp))
    }

    @Test
    fun roamHints() {
        val m = movie(0.0)
        assertEquals("三个库共 14 个可漫游条目 · 随机挑选，不会改动任何文件", roamHint("all", m, 14))
        assertEquals("电影共 6 个可漫游条目 · 随机挑选，不会改动任何文件", roamHint("movies", m, 6))
        assertEquals("随机挑选，不会改动任何文件", roamHint("all", null, 14))
        assertEquals("随机挑选，不会改动任何文件", roamHint("all", m, 0))
        assertEquals("随机挑选，不会改动任何文件", roamHint("all", m, null))
    }

    @Test
    fun playbackModeLabels() {
        assertEquals("直连", modeLabel("direct"))
        assertEquals("转封装", modeLabel("remux", "auto"))
        assertEquals("转码", modeLabel("transcode", "auto"))
        assertEquals("转码", modeLabel("transcode", ""))
        assertEquals("转码 · 720p", modeLabel("transcode", "720"))
        assertEquals("转码 · 原分辨率", modeLabel("transcode", "source"))
        assertEquals("直连", modeLabel("direct", "720"))
    }

    // ---------------------------------------------------------------- urls & seeds

    @Test
    fun urlJoining() {
        val base = "https://192.168.1.20:8443"
        assertEquals("$base/api/media/5/stream", joinUrl(base, "/api/media/5/stream"))
        assertEquals("$base/api/images/a.jpg", joinUrl("$base/", "api/images/a.jpg"))
        assertEquals("https://cdn.example/x.jpg", joinUrl(base, "https://cdn.example/x.jpg"))
        assertNull(joinUrl(base, null))
        assertNull(joinUrl(base, "  "))
    }

    @Test
    fun seedHashIsStableAndNonNegative() {
        assertEquals(seedOf("movies:1"), seedOf("movies:1"))
        assertNotEquals(seedOf("movies:1"), seedOf("movies:2"))
        assertTrue(seedOf("任意中文标题") >= 0)
        assertTrue(seedOf("") >= 0)
    }
}
