package store

import "strings"

// SubtitleConvertible reports whether a subtitle codec/format can be turned
// into WebVTT text. Bitmap formats (PGS, VobSub, DVB) cannot.
func SubtitleConvertible(format string) bool {
	switch strings.ToLower(strings.TrimPrefix(format, ".")) {
	case "srt", "subrip", "vtt", "webvtt", "ass", "ssa", "mov_text", "tx3g", "text", "microdvd", "jacosub", "mpl2", "pjs", "realtext", "sami", "stl", "subviewer", "subviewer1", "vplayer":
		return true
	}
	return false
}
