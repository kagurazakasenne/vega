package library

import (
	"strings"
	"testing"

	"vega/internal/store"
)

func TestTargetHeight(t *testing.T) {
	cases := []struct {
		srcH   int
		height string
		want   int
	}{
		{2160, "auto", 1080},
		{1080, "auto", 0},
		{720, "auto", 0},
		{0, "auto", 0},
		{2160, "source", 0},
		{2160, "1080", 1080},
		{2160, "720", 720},
		{2160, "480", 480},
		{2160, "360", 360},
		{720, "1080", 0}, // never upscale
		{720, "720", 0},
		{720, "480", 480},
		{0, "720", 720}, // unknown source height: honour explicit target
		{1080, "bogus", 0},
	}
	for _, c := range cases {
		if got := targetHeight(c.srcH, c.height); got != c.want {
			t.Errorf("targetHeight(%d, %q) = %d, want %d", c.srcH, c.height, got, c.want)
		}
	}
}

func TestEffectivePlan(t *testing.T) {
	direct := store.MediaFile{Kind: "video", PlayMode: "direct"}
	remux := store.MediaFile{Kind: "video", PlayMode: "remux"}
	trans := store.MediaFile{Kind: "video", PlayMode: "transcode"}
	audioDirect := store.MediaFile{Kind: "audio", PlayMode: "direct"}
	audioTrans := store.MediaFile{Kind: "audio", PlayMode: "transcode"}

	cases := []struct {
		name   string
		mf     store.MediaFile
		policy string
		height string
		mode   string
		h      string
	}{
		{"smart keeps scan decision", direct, "auto", "720", "direct", "auto"},
		{"smart remux", remux, "auto", "auto", "remux", "auto"},
		{"smart transcode", trans, "auto", "720", "transcode", "720"},
		{"force direct", remux, "direct", "auto", "direct", "auto"},
		{"force remux", direct, "remux", "auto", "remux", "auto"},
		{"force remux on transcode source", trans, "remux", "auto", "remux", "auto"},
		{"force transcode", direct, "transcode", "auto", "transcode", "auto"},
		{"force transcode source", trans, "transcode", "source", "transcode", "source"},
		{"force transcode 480", trans, "transcode", "480", "transcode", "480"},
		{"audio stays smart under remux", audioDirect, "remux", "auto", "direct", "auto"},
		{"audio forced transcode ignores height", audioDirect, "transcode", "720", "transcode", "auto"},
		{"audio forced direct", audioTrans, "direct", "auto", "direct", "auto"},
		{"audio smart transcode", audioTrans, "auto", "720", "transcode", "auto"},
	}
	for _, c := range cases {
		got := effectivePlan(c.mf, c.policy, c.height)
		if got.Mode != c.mode || got.Height != c.h {
			t.Errorf("%s: effectivePlan(%q, %q) = %+v, want {%s %s}", c.name, c.policy, c.height, got, c.mode, c.h)
		}
	}
}

func TestStreamURL(t *testing.T) {
	if got := streamURL(7, PlayPlan{Mode: "direct"}); got != "/api/media/7/stream?mode=direct" {
		t.Errorf("direct url = %q", got)
	}
	if got := streamURL(7, PlayPlan{Mode: "remux"}); got != "/api/media/7/stream?mode=remux" {
		t.Errorf("remux url = %q", got)
	}
	if got := streamURL(7, PlayPlan{Mode: "transcode"}); !strings.Contains(got, "mode=transcode") || !strings.Contains(got, "h=auto") {
		t.Errorf("transcode auto url = %q", got)
	}
	if got := streamURL(7, PlayPlan{Mode: "transcode", Height: "720"}); !strings.Contains(got, "h=720") {
		t.Errorf("transcode 720 url = %q", got)
	}
}

func TestJobKey(t *testing.T) {
	if got := jobKey(5, PlayPlan{Mode: "transcode", Height: "auto"}); got != "5:transcode" {
		t.Errorf("auto key = %q", got)
	}
	if got := jobKey(5, PlayPlan{Mode: "transcode", Height: "720"}); got != "5:transcode:720" {
		t.Errorf("720 key = %q", got)
	}
	if jobKey(5, PlayPlan{Mode: "transcode", Height: "720"}) == jobKey(5, PlayPlan{Mode: "transcode", Height: "480"}) {
		t.Error("different heights must not share a job")
	}
}

func TestOutputPathKeepsLegacyNameForSmartPlan(t *testing.T) {
	e := &Engine{transcodeDir: "/cache"}
	mf := store.MediaFile{ID: 3, Mtime: 100, Size: 200, Kind: "video", PlayMode: "transcode"}
	if got, want := e.outputPath(mf, PlayPlan{Mode: "transcode", Height: "auto"}), "/cache/3-100-200-transcode.mp4"; got != want {
		t.Errorf("smart transcode path = %q, want %q", got, want)
	}
	if got, want := e.outputPath(mf, PlayPlan{Mode: "transcode", Height: "720"}), "/cache/3-100-200-transcode-720.mp4"; got != want {
		t.Errorf("720 transcode path = %q, want %q", got, want)
	}
	direct := store.MediaFile{ID: 3, Mtime: 100, Size: 200, Kind: "video", PlayMode: "direct"}
	if got, want := e.outputPath(direct, PlayPlan{Mode: "transcode", Height: "auto"}), "/cache/3-100-200-transcode-auto.mp4"; got != want {
		t.Errorf("forced transcode path = %q, want %q", got, want)
	}
	if got, want := e.outputPath(direct, PlayPlan{Mode: "remux"}), "/cache/3-100-200-remux-auto.mp4"; got != want {
		t.Errorf("forced remux path = %q, want %q", got, want)
	}
	audio := store.MediaFile{ID: 4, Mtime: 1, Size: 2, Kind: "audio", PlayMode: "direct"}
	if got, want := e.outputPath(audio, PlayPlan{Mode: "transcode", Height: "720"}), "/cache/4-1-2-transcode-auto.mp3"; got != want {
		t.Errorf("audio forced transcode path = %q, want %q", got, want)
	}
}
