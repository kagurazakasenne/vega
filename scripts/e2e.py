#!/usr/bin/env python3
"""End-to-end test for Vega.

Generates a small media tree with ffmpeg, starts the Vega binary against it and
walks through every public API: auth, security headers, library roots, manual
scan, browsing, playlists, thumbnails/covers, streaming, remux/transcode,
hot cache, progress (movies + playlists, multi-user), subtitles, cache/GPU
settings and persistence across a restart.

Usage: python3 scripts/e2e.py [path-to-vega-binary] [workdir]
"""
import http.client
import http.cookiejar
import json
import os
import shutil
import signal
import socket
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

BIN = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else "/tmp/vega")
WORK = Path(sys.argv[2] if len(sys.argv) > 2 else "/home/kali/vega-e2e").resolve()
PORT = int(os.environ.get("E2E_PORT", "18686"))
TLS_PORT = int(os.environ.get("E2E_TLS_PORT", "18443"))
BASE = f"http://127.0.0.1:{PORT}"
HTTPS_BASE = f"https://127.0.0.1:{TLS_PORT}"
ADMIN = ("admin", "Vega-Admin-2026!")
MEMBER = ("bob", "Bob-Member-2026!")

PASSED = 0
FAILED = []


def check(name, cond, detail=""):
    global PASSED
    if cond:
        PASSED += 1
        print(f"  PASS  {name}")
    else:
        FAILED.append((name, detail))
        print(f"  FAIL  {name}  {detail}")
    return bool(cond)


def section(title):
    print(f"\n== {title}")


def ff(*args):
    r = subprocess.run(["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", *args],
                       capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"ffmpeg failed: {' '.join(args)}\n{r.stderr[-800:]}")


def ffprobe_codecs(path):
    r = subprocess.run(["ffprobe", "-v", "error", "-print_format", "json", "-show_streams", str(path)],
                       capture_output=True, text=True)
    data = json.loads(r.stdout or "{}")
    return [s.get("codec_name", "") for s in data.get("streams", [])]


def ffprobe_video_size(path):
    r = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height",
                        "-print_format", "json", str(path)], capture_output=True, text=True)
    data = json.loads(r.stdout or "{}")
    st = (data.get("streams") or [{}])[0]
    return st.get("width", 0), st.get("height", 0)


def make_media(root: Path):
    movies = root / "movies"
    series = root / "series"
    books = root / "audiobooks"
    for d in (movies, series, books):
        d.mkdir(parents=True, exist_ok=True)
    tmp = WORK / "gen"
    tmp.mkdir(parents=True, exist_ok=True)
    v_src = ["-f", "lavfi", "-i", "testsrc2=size=160x120:rate=10:duration=6",
             "-f", "lavfi", "-i", "sine=frequency=440:duration=6"]

    def h264_mp4(out):
        ff(*v_src, "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k", "-shortest", str(out))

    def h264_mkv(out, sub=None, extra_meta=None):
        if sub is None:
            ff(*v_src, "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k", "-shortest", str(out))
        else:
            base = tmp / "base_for_sub.mp4"
            h264_mp4(base)
            args = ["-i", str(base), "-i", str(sub), "-map", "0", "-map", "1", "-c", "copy", "-c:s", "srt"]
            if extra_meta:
                args += extra_meta
            args += [str(out)]
            ff(*args)

    def mpeg2_mkv(out):
        ff(*v_src, "-c:v", "mpeg2video", "-q:v", "6", "-c:a", "aac", "-b:a", "64k", "-shortest", str(out))

    def audio(out, codec, extra_in=None, extra_out=None, cover=None):
        base = tmp / ("a_" + uuid.uuid4().hex[:6] + Path(out).suffix)
        ff("-f", "lavfi", "-i", "sine=frequency=520:duration=6", "-c:a", codec, "-b:a", "64k", str(base))
        if cover is None:
            shutil.copyfile(base, out)
        else:
            args = ["-i", str(base), "-i", str(cover), "-map", "0:a", "-map", "1:v", "-c:a", "copy",
                    "-c:v", "png", "-id3v2_version", "3", "-disposition:v:0", "attached_pic",
                    "-metadata:s:v", "title=Album cover", "-metadata:s:v", "comment=Cover (front)", str(out)]
            ff(*args)
        base.unlink(missing_ok=True)

    def image(out, color, size):
        ff("-f", "lavfi", "-i", f"color=c={color}:s={size}:d=1", "-frames:v", "1", str(out))

    srt_body = "1\n00:00:00,500 --> 00:00:02,000\nHello Vega\n\n2\n00:00:02,500 --> 00:00:04,500\nSecond line\n"

    # ---- movies ----
    h264_mp4(movies / "Inception.2010.mp4")
    (movies / "Inception.2010.srt").write_text(srt_body, encoding="utf-8")
    # 720p source so resolution overrides (480p / source) can be verified.
    ff("-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=10:duration=6",
       "-f", "lavfi", "-i", "sine=frequency=440:duration=6",
       "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k", "-shortest",
       str(movies / "Interstellar.2014.mkv"))
    mpeg2_mkv(movies / "Blade.Runner.2049.mkv")
    ff(*v_src, "-c:v", "libvpx-vp9", "-b:v", "0", "-crf", "48", "-deadline", "realtime", "-cpu-used", "8",
       "-c:a", "libopus", "-b:a", "32k", "-shortest", str(movies / "Aurora.webm"))

    # ---- series ----
    show_a = series / "Show A"
    s1 = show_a / "Season 1"
    s2 = show_a / "Season 2"
    show_b = series / "Show B"
    for d in (s1, s2, show_b):
        d.mkdir(parents=True, exist_ok=True)
    image(show_a / "cover.jpg", "navy", "400x300")
    image(s1 / "cover.jpg", "teal", "400x300")
    for i in (1, 2, 3):
        h264_mp4(s1 / f"S01E0{i}.mp4")
    (s1 / "S01E01.srt").write_text(srt_body, encoding="utf-8")
    sub = tmp / "embedded.srt"
    sub.write_text("1\n00:00:01,000 --> 00:00:03,000\n内嵌字幕文本\n", encoding="utf-8")
    h264_mkv(s2 / "S02E01.mkv", sub=sub, extra_meta=["-metadata:s:s:0", "language=chi", "-metadata:s:s:0", "title=中文内嵌"])
    mpeg2_mkv(show_b / "S01E01.mkv")

    # ---- audiobooks ----
    b1 = books / "Book One"
    b2 = books / "Book Two"
    b3 = books / "Book Three"
    b4 = books / "Book Four"
    b5 = books / "Collection" / "Book Five"
    for d in (b1, b2, b3, b4, b5):
        d.mkdir(parents=True, exist_ok=True)
    audio(b1 / "01 - Chapter 1.mp3", "libmp3lame")
    audio(b1 / "02 - Chapter 2.mp3", "libmp3lame")
    image(b1 / "cover.jpg", "purple", "300x300")
    cover = tmp / "album.png"
    image(cover, "orange", "300x300")
    audio(b2 / "01.mp3", "libmp3lame", cover=cover)
    audio(b2 / "02.mp3", "libmp3lame")
    image(b2 / "cover.jpg", "green", "300x300")
    audio(b3 / "01.m4a", "aac")
    audio(b3 / "02.m4a", "aac")
    audio(b4 / "01.ogg", "libvorbis")
    for name in ("第1集.mp3", "第2集.mp3", "第10集.mp3"):
        audio(b5 / name, "libmp3lame")
    image(b5 / "cover.jpg", "gray", "300x300")
    return movies, series, books


# ---------------------------------------------------------------- HTTP client

class Client:
    def __init__(self, base=BASE, tls=False):
        self.base = base
        self.jar = http.cookiejar.CookieJar()
        ctx = ssl._create_unverified_context() if tls else None
        # Never route localhost test traffic through an HTTP proxy.
        self.opener = urllib.request.build_opener(
            urllib.request.ProxyHandler({}),
            urllib.request.HTTPCookieProcessor(self.jar),
            urllib.request.HTTPSHandler(context=ctx) if tls else urllib.request.HTTPSHandler(),
        )

    def req(self, method, path, body=None, headers=None, csrf=True, raw_body=None, content_type=None):
        h = dict(headers or {})
        data = None
        if raw_body is not None:
            data = raw_body
            if content_type:
                h["Content-Type"] = content_type
        elif body is not None:
            data = json.dumps(body).encode()
            h.setdefault("Content-Type", "application/json")
        if csrf and method not in ("GET", "HEAD"):
            h.setdefault("X-Requested-With", "vega")
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=h)
        try:
            with self.opener.open(req, timeout=60) as resp:
                return resp.status, dict(resp.headers), resp.read()
        except urllib.error.HTTPError as e:
            return e.code, dict(e.headers), e.read()

    def json(self, method, path, body=None, **kw):
        st, hd, data = self.req(method, path, body=body, **kw)
        try:
            parsed = json.loads(data.decode("utf-8")) if data else None
        except Exception:
            parsed = None
        return st, parsed, hd, data

    def upload(self, path, filename, content: bytes, field="file"):
        boundary = "----vega" + uuid.uuid4().hex
        parts = [
            f"--{boundary}\r\n".encode(),
            f'Content-Disposition: form-data; name="{field}"; filename="{filename}"\r\n'.encode(),
            b"Content-Type: application/octet-stream\r\n\r\n",
            content,
            f"\r\n--{boundary}--\r\n".encode(),
        ]
        return self.req("POST", path, raw_body=b"".join(parts), content_type=f"multipart/form-data; boundary={boundary}")


# ---------------------------------------------------------------- server

def port_free(port):
    with socket.socket() as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("127.0.0.1", port))
            return True
        except OSError:
            return False


def start_server(data_dir: Path, media_root: Path):
    env = os.environ.copy()
    env.update({
        "PORT": str(PORT), "TLS_PORT": str(TLS_PORT), "DATA_DIR": str(data_dir),
        "MOVIES_DIR": str(media_root / "movies"), "SERIES_DIR": str(media_root / "series"),
        "AUDIOBOOKS_DIR": str(media_root / "audiobooks"),
        "TRANSCODE_CACHE_MB": "1024", "HOT_CACHE_MB": "64", "HWACCEL": "auto",
        "VEGA_LOG_LEVEL": "info", "COOKIE_SECURE": "auto", "SESSION_TTL_DAYS": "30",
    })
    logf = open(WORK / "server.log", "ab")
    proc = subprocess.Popen([BIN], env=env, stdout=logf, stderr=subprocess.STDOUT)
    deadline = time.time() + 20
    while time.time() < deadline:
        if proc.poll() is not None:
            raise RuntimeError("server exited early:\n" + (WORK / "server.log").read_text(errors="replace")[-2000:])
        try:
            direct = urllib.request.build_opener(urllib.request.ProxyHandler({}))
            with direct.open(BASE + "/api/health", timeout=1) as r:
                if r.status == 200:
                    return proc
        except Exception:
            time.sleep(0.15)
    raise RuntimeError("server did not become healthy")


def stop_server(proc):
    if proc and proc.poll() is None:
        proc.send_signal(signal.SIGTERM)
        try:
            proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait(timeout=5)


def wait_scan(c: Client, timeout=180):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        st, data, _, _ = c.json("GET", "/api/scan/status")
        last = data
        if st == 200 and data and not data.get("running"):
            return data
        time.sleep(0.25)
    raise RuntimeError(f"scan timeout: {last}")


def wait_prepare(c: Client, media_id, query="", timeout=120):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        st, data, _, _ = c.json("GET", f"/api/media/{media_id}/prepare{query}")
        last = data
        if st == 200 and data and data.get("status") in ("ready", "error"):
            return data
        time.sleep(0.2)
    raise RuntimeError(f"prepare timeout: {last}")


def media_by_name(c: Client, library, path, name):
    st, data, _, _ = c.json("GET", f"/api/browse?library={library}&path={urllib.parse.quote(path)}")
    assert st == 200, (st, data)
    for it in data["items"]:
        if it["file_name"] == name:
            return it
    raise KeyError(f"{name} not found in {library}:{path}")


def main():
    # Local test traffic must bypass any proxy configured for the outer shell.
    for key in ("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"):
        os.environ.pop(key, None)
    if not port_free(PORT) or not port_free(TLS_PORT):
        print(f"port {PORT}/{TLS_PORT} busy; set E2E_PORT / E2E_TLS_PORT")
        return 2
    if WORK.exists():
        shutil.rmtree(WORK)
    WORK.mkdir(parents=True)
    data_dir = WORK / "data"
    media_root = WORK / "media"
    print(f"binary: {BIN}\nworkdir: {WORK}")
    make_media(media_root)
    proc = None
    try:
        proc = start_server(data_dir, media_root)
        proc = run_tests(proc, data_dir, media_root)
    finally:
        stop_server(proc)
        if FAILED:
            print("\n--- server.log tail ---")
            try:
                print((WORK / "server.log").read_text(errors="replace")[-3000:])
            except Exception:
                pass
    print(f"\n==== {PASSED} passed, {len(FAILED)} failed ====")
    for name, detail in FAILED:
        print(f"  FAILED: {name} {detail}")
    return 1 if FAILED else 0


def run_tests(proc, data_dir, media_root):
    c = Client()

    section("health & TLS")
    st, h, body = c.req("GET", "/api/health")
    health = json.loads(body)
    check("http health 200", st == 200 and health.get("name") == "Vega", f"{st} {health}")
    check("health tls fingerprint", bool(health.get("tls_fingerprint")), health)
    check("security headers", h.get("X-Content-Type-Options") == "nosniff" and h.get("X-Frame-Options") == "DENY"
          and "default-src 'self'" in h.get("Content-Security-Policy", ""), h)
    ctls = Client(HTTPS_BASE, tls=True)
    st, h, body = ctls.req("GET", "/api/health")
    check("https health 200", st == 200, st)
    check("https HSTS header", "max-age=31536000" in h.get("Strict-Transport-Security", ""), h)
    try:
        raw = socket.create_connection(("127.0.0.1", TLS_PORT), timeout=5)
        ctx = ssl._create_unverified_context()
        with ctx.wrap_socket(raw, server_hostname="localhost") as ss:
            check("tls version >= 1.2", ss.version() in ("TLSv1.2", "TLSv1.3"), ss.version())
            raw.close()
    except Exception as e:
        check("tls version >= 1.2", False, str(e))

    section("setup & auth")
    st, data, _, _ = c.json("GET", "/api/auth/status")
    check("setup required", st == 200 and data.get("setup_required") is True, data)
    st, data, _, _ = c.json("POST", "/api/auth/setup", {"username": ADMIN[0], "password": "short"})
    check("weak password rejected", st == 400, f"{st} {data}")
    st, data, _, _ = c.json("POST", "/api/auth/setup", {"username": ADMIN[0], "password": ADMIN[1], "display_name": "管理员"})
    check("setup 201", st == 201 and data["user"]["role"] == "admin", f"{st} {data}")
    cookies = [ck for ck in c.jar]
    check("session cookie set", any(ck.name == "vega_session" for ck in cookies), cookies)
    st, data, _, _ = c.json("POST", "/api/auth/setup", {"username": "x2", "password": ADMIN[1]})
    check("second setup rejected", st == 409, f"{st} {data}")
    st, data, _, _ = c.json("GET", "/api/auth/me")
    check("me", st == 200 and data["user"]["username"] == ADMIN[0] and "stats" in data, data)

    st, _, _ = c.req("POST", "/api/scan", body={}, csrf=False)
    check("csrf required for POST", st == 403, st)

    section("static SPA")
    st, h, body = c.req("GET", "/")
    check("index.html served", st == 200 and b"<div id=\"root\">" in body, f"{st} {h.get('Content-Type')}")
    check("index cache-control no-cache", h.get("Cache-Control") == "no-cache", h.get("Cache-Control"))
    st, h, body = c.req("GET", "/browse/movies")
    check("spa fallback", st == 200 and b"<div id=\"root\">" in body, st)
    st, h, body = c.req("GET", "/api/nope")
    check("unknown api 404 json", st == 404 and b"error" in body, st)
    st, h, body = c.req("GET", "/favicon.svg")
    check("favicon served", st == 200 and b"<svg" in body, st)

    section("library roots")
    st, data, _, _ = c.json("GET", "/api/settings/library")
    check("library settings 200", st == 200 and len(data["libraries"]) == 3, st)
    libs = {l["type"]: l for l in data["libraries"]}
    check("default roots exist", all(libs[t]["roots"] and libs[t]["roots"][0]["exists"] for t in ("movies", "series", "audiobooks")), libs)
    cand_paths = [x["path"] for x in data["candidates"]]
    check("candidates include default dirs", str(media_root / "movies") in cand_paths, cand_paths)
    check("candidates exclude data dir", not any(p.startswith(str(data_dir)) for p in cand_paths), cand_paths)
    for label, body in [
        ("relative path rejected", {"type": "movies", "roots": [{"path": "media/movies"}]}),
        ("reserved /etc rejected", {"type": "movies", "roots": [{"path": "/etc"}]}),
        ("data dir rejected", {"type": "movies", "roots": [{"path": str(data_dir)}]}),
        ("nested roots rejected", {"type": "movies", "roots": [{"path": str(media_root)}, {"path": str(media_root / "movies")}]}),
        ("bad library rejected", {"type": "music", "roots": []}),
    ]:
        st, data, _, _ = c.json("PUT", "/api/settings/library", body)
        check(label, st == 400, f"{st} {data}")
    for lib in ("movies", "series", "audiobooks"):
        st, data, _, _ = c.json("PUT", "/api/settings/library", {"type": lib, "roots": [{"path": str(media_root / lib)}]})
        check(f"save roots {lib}", st == 200 and data["libraries"][["movies", "series", "audiobooks"].index(lib)]["needs_scan"] is True, f"{st} {data}")
    st, data, _, _ = c.json("GET", "/api/home")
    check("needs scan before first scan", all(l["needs_scan"] for l in data["libraries"]), data["libraries"])
    check("no media before scan", all(l["item_count"] == 0 for l in data["libraries"]), data["libraries"])

    section("manual scan")
    st, data, _, _ = c.json("POST", "/api/scan", {"library": "nope"})
    check("bad library scan rejected", st == 400, f"{st} {data}")
    st, data, _, _ = c.json("POST", "/api/scan", {})
    check("scan accepted", st == 202, f"{st} {data}")
    scan = wait_scan(c)
    check("scan done", scan.get("phase") == "done" and scan.get("running") is False, scan)
    check("scan last_scan set", all(scan["last_scan"].get(t, 0) > 0 for t in ("movies", "series", "audiobooks")), scan)
    check("needs_scan cleared", not any(scan["needs_scan"].values()), scan["needs_scan"])

    section("home summary")
    st, home, _, _ = c.json("GET", "/api/home")
    hl = {l["type"]: l for l in home["libraries"]}
    check("movies count", hl["movies"]["item_count"] == 4 and hl["movies"]["playlist_count"] == 0, hl["movies"])
    check("series count", hl["series"]["item_count"] == 5 and hl["series"]["playlist_count"] == 3, hl["series"])
    check("audiobooks count", hl["audiobooks"]["item_count"] == 10 and hl["audiobooks"]["playlist_count"] == 5, hl["audiobooks"])
    check("home covers", all(len(hl[t]["covers"]) >= 1 for t in ("movies", "series", "audiobooks")),
          {t: hl[t]["covers"] for t in hl})
    check("home has no continue yet", home["continue"] == [], home["continue"])
    check("home splits continue by library", set(home["continue_by_library"].keys()) == {"movies", "series", "audiobooks"}
          and all(home["continue_by_library"][k] == [] for k in home["continue_by_library"]), home.get("continue_by_library"))

    section("movies browse")
    st, b, _, _ = c.json("GET", "/api/browse?library=movies&path=")
    items = b["items"]
    check("movies natural order", [i["file_name"] for i in items] == ["Aurora.webm", "Blade.Runner.2049.mkv", "Inception.2010.mp4", "Interstellar.2014.mkv"],
          [i["file_name"] for i in items])
    modes = {i["file_name"]: i["play_mode"] for i in items}
    check("movies play modes", modes == {"Aurora.webm": "direct", "Blade.Runner.2049.mkv": "transcode", "Inception.2010.mp4": "direct", "Interstellar.2014.mkv": "remux"}, modes)
    containers = {i["file_name"]: i.get("container") for i in items}
    check("container labels", containers == {"Aurora.webm": "WebM", "Blade.Runner.2049.mkv": "MKV", "Inception.2010.mp4": "MP4", "Interstellar.2014.mkv": "MKV"}, containers)
    check("movie thumbs present", all(i.get("thumb", "").startswith("v_") for i in items), [i.get("thumb") for i in items])
    check("movie titles", items[2]["title"] == "Inception.2010", items[2]["title"])
    thumb = items[2]["thumb"]
    st, h, body = c.req("GET", f"/api/images/{thumb}")
    check("thumb image served", st == 200 and h.get("Content-Type") == "image/jpeg" and body[:2] == b"\xff\xd8", f"{st} {h.get('Content-Type')} {len(body)}")
    st, _, _ = c.req("GET", "/api/images/abc.jpg")
    check("bad image key rejected", st == 404, st)
    st, _, _ = c.req("GET", "/api/images/..%2fvega.db")
    check("image path traversal rejected", st in (301, 404), st)
    st, b2, _, _ = c.json("GET", "/api/browse?library=movies&path=missing")
    check("missing folder 404", st == 404, st)
    st, b2, _, _ = c.json("GET", "/api/browse?library=nope")
    check("bad library browse 400", st == 400, st)

    section("series browse & playlists")
    st, b, _, _ = c.json("GET", "/api/browse?library=series&path=")
    folders = b["folders"]
    check("series root folders", [f["name"] for f in folders] == ["Show A", "Show B"], [f["name"] for f in folders])
    show_a = folders[0]
    check("show folder is group not playlist", show_a["is_playlist"] is False and show_a["total_count"] == 4, show_a)
    check("show folder cover from image", show_a["cover"].startswith("f_"), show_a["cover"])
    st, b, _, _ = c.json("GET", "/api/browse?library=series&path=Show%20A")
    kids = b["folders"]
    check("show a children", [f["name"] for f in kids] == ["Season 1", "Season 2"], [f["name"] for f in kids])
    check("season 1 playlist", kids[0]["is_playlist"] is True and kids[0]["item_count"] == 3 and kids[0]["total_count"] == 3, kids[0])
    check("season 1 cover from folder image", kids[0]["cover"].startswith("f_"), kids[0]["cover"])
    check("season 2 cover from first track thumb", kids[1]["cover"].startswith("v_"), kids[1]["cover"])
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("series playlist 200", st == 200 and len(pl["tracks"]) == 3, f"{st} {pl}")
    check("playlist order", [t["file_name"] for t in pl["tracks"]] == ["S01E01.mp4", "S01E02.mp4", "S01E03.mp4"], [t["file_name"] for t in pl["tracks"]])
    check("playlist indexes", [t["index"] for t in pl["tracks"]] == [1, 2, 3], [t["index"] for t in pl["tracks"]])
    check("playlist duration", pl["duration_ms"] > 5000, pl["duration_ms"])
    check("playlist crumbs", [x["name"] for x in pl["crumbs"]] == ["剧集", "Show A", "Season 1"], pl["crumbs"])
    check("playlist no progress yet", pl["progress"] is None, pl["progress"])
    st, plm, _, _ = c.json("GET", "/api/playlist?library=movies&path=")
    check("movies playlist rejected", st == 400, st)
    st, plm, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A")
    check("group folder playlist empty tracks", st == 200 and plm["tracks"] == [], f"{st} {plm}")

    section("audiobooks browse & covers")
    st, b, _, _ = c.json("GET", "/api/browse?library=audiobooks&path=")
    books = {f["name"]: f for f in b["folders"]}
    check("audiobook folders", sorted(books) == sorted(["Book One", "Book Two", "Book Three", "Book Four", "Collection"]), sorted(books))
    check("book one playlist + folder cover", books["Book One"]["is_playlist"] and books["Book One"]["cover"].startswith("f_"), books["Book One"])
    check("book two album art beats folder image", books["Book Two"]["cover"].startswith("a_"), books["Book Two"])
    check("book three no cover", books["Book Three"].get("cover", "") == "", books["Book Three"])
    check("collection is group with child", books["Collection"]["is_playlist"] is False and books["Collection"]["total_count"] == 3, books["Collection"])
    st, b, _, _ = c.json("GET", "/api/browse?library=audiobooks&path=Collection")
    check("collection children", [f["name"] for f in b["folders"]] == ["Book Five"], [f["name"] for f in b["folders"]])
    check("collection inherits child cover", books["Collection"].get("cover") and books["Collection"]["cover"] == b["folders"][0].get("cover"), books["Collection"].get("cover"))
    st, pl, _, _ = c.json("GET", "/api/playlist?library=audiobooks&path=Collection/Book%20Five")
    check("chinese natural sort", [t["file_name"] for t in pl["tracks"]] == ["第1集.mp3", "第2集.mp3", "第10集.mp3"], [t["file_name"] for t in pl["tracks"]])
    st, pl, _, _ = c.json("GET", "/api/playlist?library=audiobooks&path=Book%20One")
    check("audio play modes", {t["file_name"]: t["play_mode"] for t in pl["tracks"]} == {"01 - Chapter 1.mp3": "direct", "02 - Chapter 2.mp3": "direct"}, pl["tracks"])
    st, pl, _, _ = c.json("GET", "/api/playlist?library=audiobooks&path=Book%20Four")
    check("ogg needs transcode", pl["tracks"][0]["play_mode"] == "transcode", pl["tracks"])

    section("media detail & subtitles")
    inc = media_by_name(c, "movies", "", "Inception.2010.mp4")
    st, d, _, _ = c.json("GET", f"/api/media/{inc['id']}")
    check("detail 200", st == 200 and d["file_path"].endswith("Inception.2010.mp4"), st)
    subs = d["subtitles"]
    check("external subtitle discovered", len(subs) == 1 and subs[0]["source"] == "external" and subs[0]["format"] == "srt" and subs[0]["convertible"], subs)
    st, h, body = c.req("GET", f"/api/media/{inc['id']}/subtitles/{subs[0]['id']}")
    check("external srt -> vtt", st == 200 and body.startswith(b"WEBVTT") and b"00:00:00.500 --> 00:00:02.000" in body and b"Hello Vega" in body,
          f"{st} {body[:120]!r}")
    e01 = media_by_name(c, "series", "Show A/Season 1", "S01E01.mp4")
    st, d1, _, _ = c.json("GET", f"/api/media/{e01['id']}")
    check("external subtitle on episode", len(d1["subtitles"]) == 1 and d1["subtitles"][0]["source"] == "external", d1["subtitles"])
    s02 = media_by_name(c, "series", "Show A/Season 2", "S02E01.mkv")
    st, d2, _, _ = c.json("GET", f"/api/media/{s02['id']}")
    esubs = d2["subtitles"]
    check("embedded subtitle discovered", len(esubs) == 1 and esubs[0]["source"] == "embedded" and esubs[0]["lang"] == "zh" and esubs[0]["label"] == "中文内嵌", esubs)
    st, h, body = c.req("GET", f"/api/media/{s02['id']}/subtitles/{esubs[0]['id']}")
    check("embedded sub -> vtt", st == 200 and body.startswith(b"WEBVTT") and "内嵌字幕文本".encode() in body, f"{st} {body[:160]!r}")
    # upload ass + srt, then delete
    ass = ("[Script Info]\nScriptType: v4.00+\n\n[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\nStyle: Default,Arial,20,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,2,0,2,10,10,10,1\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\nDialogue: 0,0:00:00.50,0:00:02.00,Default,,0,0,0,,{\\i1}ASS subtitle{\\i0}\n")
    st, h, body = c.upload(f"/api/media/{inc['id']}/subtitles", "我的字幕.ass", ass.encode("utf-8"))
    check("upload ass subtitle 201", st == 201, f"{st} {body[:200]}")
    up = json.loads(body)["subtitle"] if st == 201 else None
    check("uploaded subtitle label/lang", bool(up) and up["source"] == "uploaded" and up["label"] == "我的字幕" and up["lang"] == "zh", up)
    st, h, body = c.req("GET", f"/api/media/{inc['id']}/subtitles/{up['id']}")
    check("uploaded ass -> vtt", st == 200 and body.startswith(b"WEBVTT") and b"ASS subtitle" in body and b"{\\i1}" not in body, f"{st} {body[:200]!r}")
    st, h, body = c.upload(f"/api/media/{inc['id']}/subtitles", "bad.txt", b"hello")
    check("upload bad ext rejected", st == 400, f"{st} {body[:120]}")
    st, h, body = c.upload(f"/api/media/{inc['id']}/subtitles", "big.srt", b"1\n" * (3 * 1024 * 1024))
    check("upload oversize rejected", st in (400, 413), f"{st} {body[:120]}")
    st, h, body = c.upload(f"/api/media/{e01['id']}/subtitles", "x.srt", b"1\n00:00:00,000 --> 00:00:01,000\nhi\n")
    check("upload to video ok", st == 201, f"{st} {body[:120]}")
    st, h, body = c.upload(f"/api/media/{inc['id']}/subtitles", "x.ass", b"[Script Info]\n")
    check("upload empty ass rejected", st == 400, f"{st} {body[:120]}")
    st, d, _, _ = c.json("GET", f"/api/media/{inc['id']}")
    check("detail lists 2 subtitles", len(d["subtitles"]) == 2, d["subtitles"])
    st, h, body = c.req("DELETE", f"/api/media/{inc['id']}/subtitles/{up['id']}")
    check("delete uploaded 204", st == 204, st)
    st, h, body = c.req("DELETE", f"/api/media/{inc['id']}/subtitles/{subs[0]['id']}")
    check("delete external rejected", st == 400, st)
    st, h, body = c.req("GET", f"/api/media/{inc['id']}/subtitles/{up['id']}")
    check("deleted subtitle gone", st == 404, st)
    st, h, body = c.upload(f"/api/media/{inc['id']}/subtitles", "gbk.srt",
                           "1\n00:00:00,000 --> 00:00:01,000\n中文测试\n".encode("gb18030"))
    check("upload gbk srt 201", st == 201, f"{st} {body[:160]}")
    if st == 201:
        gid = json.loads(body)["subtitle"]["id"]
        st, h, body = c.req("GET", f"/api/media/{inc['id']}/subtitles/{gid}")
        check("gbk srt decoded to utf-8 vtt", st == 200 and "中文测试".encode("utf-8") in body, f"{st} {body[:160]!r}")
        c.req("DELETE", f"/api/media/{inc['id']}/subtitles/{gid}")

    section("streaming: direct / remux / transcode / audio")
    st, h, body = c.req("GET", f"/api/media/{inc['id']}/stream")
    check("direct stream full", st == 200 and h.get("Content-Type") == "video/mp4" and len(body) == inc["size"], f"{st} {h.get('Content-Type')} {len(body)} vs {inc['size']}")
    st, h, body = c.req("GET", f"/api/media/{inc['id']}/stream", headers={"Range": "bytes=0-99"})
    check("direct stream range 206", st == 206 and len(body) == 100 and h.get("Content-Range", "").startswith("bytes 0-99/"), f"{st} {len(body)} {h.get('Content-Range')}")
    st, data, _, _ = c.json("POST", f"/api/media/{inc['id']}/prepare", {})
    check("direct prepare ready", st == 200 and data["status"] == "ready" and data["mode"] == "direct", f"{st} {data}")
    aurora = media_by_name(c, "movies", "", "Aurora.webm")
    st, h, body = c.req("GET", f"/api/media/{aurora['id']}/stream")
    check("webm direct stream", st == 200 and h.get("Content-Type") == "video/webm" and len(body) == aurora["size"], f"{st} {h.get('Content-Type')} {len(body)}")

    inter = media_by_name(c, "movies", "", "Interstellar.2014.mkv")
    st, _, _ = c.req("GET", f"/api/media/{inter['id']}/stream")
    check("remux not ready -> 409", st == 409, st)
    st, data, _, _ = c.json("POST", f"/api/media/{inter['id']}/prepare", {})
    check("remux prepare accepted", st == 200 and data["mode"] == "remux" and data["status"] in ("queued", "running", "ready"), f"{st} {data}")
    info = wait_prepare(c, inter["id"])
    check("remux ready", info["status"] == "ready" and info["mode"] == "remux" and info.get("hw") is not True, info)
    st, h, body = c.req("GET", f"/api/media/{inter['id']}/stream", headers={"Range": "bytes=0-1023"})
    check("remux stream range", st == 206 and h.get("Content-Type") == "video/mp4" and len(body) == 1024, f"{st} {h.get('Content-Type')} {len(body)}")
    outs = list((data_dir / "transcodes").glob(f"{inter['id']}-*-remux.mp4"))
    check("remux cache file exists", len(outs) == 1, outs)
    if outs:
        codecs = ffprobe_codecs(outs[0])
        check("remux video is h264 copy + aac", "h264" in codecs and "aac" in codecs, codecs)
    st, data, _, _ = c.json("GET", f"/api/media/{inter['id']}/prepare")
    check("remux prepare status cached", data["status"] == "ready", data)

    blade = media_by_name(c, "movies", "", "Blade.Runner.2049.mkv")
    st, data, _, _ = c.json("POST", f"/api/media/{blade['id']}/prepare", {})
    check("transcode prepare accepted", st == 200 and data["mode"] == "transcode", f"{st} {data}")
    info = wait_prepare(c, blade["id"])
    check("transcode ready", info["status"] == "ready" and info["mode"] == "transcode" and info["progress"] == 100, info)
    outs = list((data_dir / "transcodes").glob(f"{blade['id']}-*-transcode.mp4"))
    check("transcode cache file exists", len(outs) == 1, outs)
    if outs:
        codecs = ffprobe_codecs(outs[0])
        check("transcode output h264+aac", "h264" in codecs and "aac" in codecs, codecs)
    st, h, body = c.req("GET", f"/api/media/{blade['id']}/stream")
    check("transcode stream 200", st == 200 and h.get("Content-Type") == "video/mp4" and len(body) > 1000, f"{st} {len(body)}")
    st, _, _ = c.req("DELETE", f"/api/media/{blade['id']}/prepare")
    check("cancel prepare 204", st == 204, st)

    b1 = media_by_name(c, "audiobooks", "Book One", "01 - Chapter 1.mp3")
    st, data, _, _ = c.json("POST", f"/api/media/{b1['id']}/prepare", {})
    check("audio direct prepare", st == 200 and data["status"] == "ready" and data["mode"] == "direct", data)
    st, h, body = c.req("GET", f"/api/media/{b1['id']}/stream")
    check("audio direct stream", st == 200 and h.get("Content-Type") == "audio/mpeg" and len(body) == b1["size"], f"{st} {h.get('Content-Type')} {len(body)}")
    deadline = time.time() + 10
    hot_ok = False
    while time.time() < deadline:
        st, cs, _, _ = c.json("GET", "/api/cache/status")
        if cs["hot_files"] >= 1 and cs["hot_used_bytes"] >= b1["size"]:
            hot_ok = True
            break
        time.sleep(0.2)
    check("hot cache filled from audio play", hot_ok, cs)
    st, h, body = c.req("GET", f"/api/media/{b1['id']}/stream", headers={"Range": "bytes=0-199"})
    check("audio stream range from hot cache", st == 206 and len(body) == 200, f"{st} {len(body)}")
    st, cs, _, _ = c.json("GET", "/api/cache/status")
    check("cache status shows transcode usage", cs["transcode_used_bytes"] > 0 and cs["transcode_files"] >= 2, cs)

    b4 = media_by_name(c, "audiobooks", "Book Four", "01.ogg")
    st, data, _, _ = c.json("POST", f"/api/media/{b4['id']}/prepare", {})
    check("audio transcode accepted", st == 200 and data["mode"] == "transcode", data)
    info = wait_prepare(c, b4["id"])
    check("audio transcode ready", info["status"] == "ready", info)
    outs = list((data_dir / "transcodes").glob(f"{b4['id']}-*-transcode.mp3"))
    check("audio transcode cache file", len(outs) == 1, outs)
    if outs:
        check("audio transcode output mp3", "mp3" in ffprobe_codecs(outs[0]), ffprobe_codecs(outs[0]))
    st, h, body = c.req("GET", f"/api/media/{b4['id']}/stream")
    check("audio transcode stream", st == 200 and h.get("Content-Type") == "audio/mpeg", f"{st} {h.get('Content-Type')}")

    section("playback plan: policy, resolution & per-play overrides")
    st, cs, _, _ = c.json("GET", "/api/cache/status")
    check("default playback policy is smart", cs["play_policy"] == "auto" and cs["transcode_height"] == "auto", cs)
    plan_set = {
        "hot_enabled": cs["hot_enabled"],
        "hot_limit_mb": max(64, round(cs["hot_limit_bytes"] / 1048576)),
        "transcode_limit_mb": max(512, round(cs["transcode_limit_bytes"] / 1048576)),
        "hw_accel": cs["hw_accel"],
        "hw_device": cs["hw_choice"],
    }
    st, data, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "play_policy": "warp"})
    check("unknown play policy rejected", st == 400, f"{st} {data}")
    st, data, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "transcode_height": "999"})
    check("unknown transcode height rejected", st == 400, f"{st} {data}")
    st, data, _, _ = c.json("POST", f"/api/media/{inc['id']}/prepare", {"mode": "warp"})
    check("invalid prepare override mode rejected", st == 400, f"{st} {data}")
    st, data, _, _ = c.json("POST", f"/api/media/{inc['id']}/prepare", {"mode": "transcode", "height": "999"})
    check("invalid prepare override height rejected", st == 400, f"{st} {data}")

    # force direct play: even a file the smart logic would transcode is served as-is
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "play_policy": "direct", "transcode_height": "auto"})
    check("save play policy direct", st == 200 and cs["play_policy"] == "direct" and cs["transcode_height"] == "auto", f"{st} {cs}")
    st, data, _, _ = c.json("POST", f"/api/media/{blade['id']}/prepare", {})
    check("direct policy serves original file", st == 200 and data["mode"] == "direct" and data["status"] == "ready" and "mode=direct" in data["stream_url"], f"{st} {data}")
    st, h, body = c.req("GET", data["stream_url"], headers={"Range": "bytes=0-99"})
    check("direct policy stream is original bytes", st == 206 and len(body) == 100, f"{st} {len(body)}")

    # force remux on a file the smart logic would play directly
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "play_policy": "remux", "transcode_height": "auto"})
    check("save play policy remux", st == 200 and cs["play_policy"] == "remux", f"{st} {cs}")
    st, data, _, _ = c.json("POST", f"/api/media/{inc['id']}/prepare", {})
    check("remux policy remuxes direct mp4", st == 200 and data["mode"] == "remux" and data["status"] in ("queued", "running", "ready"), f"{st} {data}")
    info = wait_prepare(c, inc["id"], "?mode=remux")
    check("forced remux ready", info["status"] == "ready" and info["mode"] == "remux", info)
    outs = list((data_dir / "transcodes").glob(f"{inc['id']}-*-remux-auto.mp4"))
    check("forced remux cache file", len(outs) == 1, outs)

    # force transcode at 480p: 720p source is downscaled and cached separately
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "play_policy": "transcode", "transcode_height": "480"})
    check("save transcode 480p", st == 200 and cs["play_policy"] == "transcode" and cs["transcode_height"] == "480", f"{st} {cs}")
    st, data, _, _ = c.json("POST", f"/api/media/{inter['id']}/prepare", {})
    check("transcode policy starts 480p job", st == 200 and data["mode"] == "transcode" and data.get("height") == "480", f"{st} {data}")
    info = wait_prepare(c, inter["id"], "?mode=transcode&h=480")
    check("480p transcode ready", info["status"] == "ready" and info["mode"] == "transcode" and info.get("height") == "480", info)
    outs = list((data_dir / "transcodes").glob(f"{inter['id']}-*-transcode-480.mp4"))
    check("480p cache file exists", len(outs) == 1, outs)
    if outs:
        w, h = ffprobe_video_size(outs[0])
        check("480p output downscaled", h == 480 and w == 854, f"{w}x{h}")
    st, h, body = c.req("GET", info["stream_url"], headers={"Range": "bytes=0-1023"})
    check("480p stream from variant url", st == 206 and h.get("Content-Type") == "video/mp4" and len(body) == 1024, f"{st} {h.get('Content-Type')} {len(body)}")

    # per-play override on top of the server policy: keep source resolution
    st, data, _, _ = c.json("POST", f"/api/media/{inter['id']}/prepare", {"mode": "auto", "height": "source"})
    check("per-play source height override", st == 200 and data["mode"] == "transcode" and data.get("height") == "source", f"{st} {data}")
    info = wait_prepare(c, inter["id"], "?mode=transcode&h=source")
    check("source-height transcode ready", info["status"] == "ready" and info.get("height") == "source", info)
    outs = list((data_dir / "transcodes").glob(f"{inter['id']}-*-transcode-source.mp4"))
    check("source-height cache file", len(outs) == 1, outs)
    if outs:
        w, h = ffprobe_video_size(outs[0])
        check("source height keeps 720p", h == 720 and w == 1280, f"{w}x{h}")

    # back to smart: per-play overrides still work and do not disturb smart results
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**plan_set, "play_policy": "auto", "transcode_height": "auto"})
    check("restore smart policy", st == 200 and cs["play_policy"] == "auto" and cs["transcode_height"] == "auto", cs)
    st, data, _, _ = c.json("POST", f"/api/media/{blade['id']}/prepare", {"mode": "direct"})
    check("per-play direct override", st == 200 and data["mode"] == "direct" and data["status"] == "ready" and "mode=direct" in data["stream_url"], f"{st} {data}")
    st, data, _, _ = c.json("POST", f"/api/media/{inc['id']}/prepare", {"mode": "transcode", "height": "360"})
    check("per-play 360p override on direct file", st == 200 and data["mode"] == "transcode" and data.get("height") == "360", f"{st} {data}")
    info = wait_prepare(c, inc["id"], "?mode=transcode&h=360")
    check("per-play 360p ready", info["status"] == "ready" and info.get("height") == "360", info)
    st, data, _, _ = c.json("GET", f"/api/media/{inc['id']}/prepare")
    check("smart prepare unaffected by override", st == 200 and data["mode"] == "direct" and data["status"] == "ready", f"{st} {data}")
    st, _, _ = c.req("GET", f"/api/media/{inc['id']}/stream?mode=warp")
    check("bad stream mode rejected", st == 400, st)
    st, _, _ = c.req("GET", f"/api/media/{inc['id']}/stream?mode=transcode&h=999")
    check("bad stream height rejected", st == 400, st)

    section("progress: movies")
    st, data, _, _ = c.json("PUT", f"/api/media/{inc['id']}/progress", {"position_ms": 4000, "duration_ms": 6000, "completed": False})
    check("save movie progress 204", st == 204, f"{st} {data}")
    st, d, _, _ = c.json("GET", f"/api/media/{inc['id']}")
    check("movie progress stored", d["progress"]["position_ms"] == 4000 and d["progress"]["completed"] is False, d.get("progress"))
    st, cont, _, _ = c.json("GET", "/api/continue")
    mine = [x for x in cont["items"] if x["kind"] == "movie" and x["media_id"] == inc["id"]]
    check("continue lists movie", len(mine) == 1 and mine[0]["position_ms"] == 4000 and 60 < mine[0]["percent"] < 70, mine)
    st, cont, _, _ = c.json("GET", "/api/continue?library=movies")
    check("continue filter movies", st == 200 and any(x["media_id"] == inc["id"] for x in cont["items"]), cont)
    st, cont, _, _ = c.json("GET", "/api/continue?library=series")
    check("continue filter series excludes movie", st == 200 and not any(x["media_id"] == inc["id"] for x in cont["items"]), cont)
    st, _, _, _ = c.json("GET", "/api/continue?library=bogus")
    check("continue filter bad library 400", st == 400, st)
    st, home, _, _ = c.json("GET", "/api/home")
    cbl = home["continue_by_library"]
    check("home split: movie only in movies group", any(x["media_id"] == inc["id"] for x in cbl["movies"])
          and not any(x["media_id"] == inc["id"] for x in cbl["series"] + cbl["audiobooks"]), cbl)
    st, data, _, _ = c.json("PUT", f"/api/media/{inc['id']}/progress", {"position_ms": 999999, "duration_ms": 0, "completed": True})
    st, d, _, _ = c.json("GET", f"/api/media/{inc['id']}")
    check("progress clamped to duration + completed", d["progress"]["position_ms"] == d["duration_ms"] and d["progress"]["completed"] is True, d.get("progress"))
    st, cont, _, _ = c.json("GET", "/api/continue")
    check("completed movie leaves continue", not any(x["kind"] == "movie" and x["media_id"] == inc["id"] for x in cont["items"]), cont["items"])
    st, data, _, _ = c.json("PUT", "/api/media/999999/progress", {"position_ms": 1, "completed": False})
    check("progress unknown media 404", st == 404, st)

    section("progress: playlists")
    e1 = media_by_name(c, "series", "Show A/Season 1", "S01E01.mp4")
    e2 = media_by_name(c, "series", "Show A/Season 1", "S01E02.mp4")
    e3 = media_by_name(c, "series", "Show A/Season 1", "S01E03.mp4")
    st, data, _, _ = c.json("PUT", f"/api/media/{e2['id']}/progress", {"position_ms": 3000, "duration_ms": 6000, "completed": False})
    check("save episode progress 204", st == 204, st)
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    pr = pl["progress"]
    check("playlist pointer at E02", pr and pr["media_id"] == e2["id"] and pr["track_index"] == 2 and pr["track_count"] == 3 and 40 < pr["percent"] < 60, pr)
    check("track progress attached", [t.get("progress", {}).get("position_ms") if t.get("progress") else None for t in pl["tracks"]] == [None, 3000, None],
          [t.get("progress") for t in pl["tracks"]])
    st, b, _, _ = c.json("GET", "/api/browse?library=series&path=Show%20A")
    s1 = b["folders"][0]
    check("folder grid shows playlist progress", s1["progress"] and s1["progress"]["media_id"] == e2["id"], s1.get("progress"))
    st, cont, _, _ = c.json("GET", "/api/continue")
    pls = [x for x in cont["items"] if x["kind"] == "playlist" and x["folder_path"] == "Show A/Season 1"]
    check("continue lists playlist", len(pls) == 1 and pls[0]["media_id"] == e2["id"] and pls[0]["track_index"] == 2 and pls[0]["track_count"] == 3
          and "第 2 集" in pls[0]["subtitle"] and pls[0]["cover"].startswith("f_"), pls)
    st, home, _, _ = c.json("GET", "/api/home")
    cbl = home["continue_by_library"]
    check("home split: playlist only in series group", any(x["folder_path"] == "Show A/Season 1" for x in cbl["series"])
          and not any(x["folder_path"] == "Show A/Season 1" for x in cbl["movies"] + cbl["audiobooks"]), cbl)
    # listening to another track moves the pointer, even backwards
    c.json("PUT", f"/api/media/{e1['id']}/progress", {"position_ms": 1000, "duration_ms": 6000, "completed": False})
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("playlist pointer follows latest", pl["progress"]["media_id"] == e1["id"] and pl["progress"]["track_index"] == 1, pl["progress"])
    # finishing the last episode
    c.json("PUT", f"/api/media/{e3['id']}/progress", {"position_ms": 6000, "duration_ms": 6000, "completed": True})
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    pr = pl["progress"]
    check("finished last episode -> 100%", pr["media_id"] == e3["id"] and pr["completed"] is True and pr["percent"] == 100, pr)
    st, cont, _, _ = c.json("GET", "/api/continue")
    check("finished playlist leaves continue", not any(x["kind"] == "playlist" and x["folder_path"] == "Show A/Season 1" for x in cont["items"]), cont["items"])
    # audiobook playlist
    bk1 = media_by_name(c, "audiobooks", "Book One", "01 - Chapter 1.mp3")
    bk2 = media_by_name(c, "audiobooks", "Book One", "02 - Chapter 2.mp3")
    c.json("PUT", f"/api/media/{bk2['id']}/progress", {"position_ms": 2000, "duration_ms": 6000, "completed": False})
    st, pl, _, _ = c.json("GET", "/api/playlist?library=audiobooks&path=Book%20One")
    check("audiobook playlist progress", pl["progress"] and pl["progress"]["media_id"] == bk2["id"] and pl["progress"]["track_index"] == 2, pl["progress"])
    # movie progress must not create playlist pointers
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=")
    check("root not playlist", pl["progress"] is None, pl["progress"])

    section("roam (random recommendations)")
    st, data, _, _ = Client().json("GET", "/api/roam")
    check("roam requires auth", st == 401, st)
    st, r, _, _ = c.json("GET", "/api/roam")
    check("roam all returns an item", st == 200 and r["item"] is not None and r["total"] == 12, f"{st} {r}")
    it = r["item"] or {}
    check("roam all item shape", it.get("key", "").startswith(("movies:", "series:", "audiobooks:")) and it.get("library_label") in ("电影", "剧集", "有声书")
          and it.get("title", "") != "" and it.get("subtitle", "").startswith(it.get("library_label", "-")), it)
    st, rm, _, _ = c.json("GET", "/api/roam?library=movies")
    check("roam movies picks a movie", st == 200 and rm["total"] == 4 and rm["item"]["kind"] == "movie" and rm["item"]["library"] == "movies"
          and rm["item"]["key"].startswith("movies:") and rm["item"]["subtitle"].startswith("电影"), rm)
    st, rs, _, _ = c.json("GET", "/api/roam?library=series")
    check("roam series picks a playlist", st == 200 and rs["total"] == 3 and rs["item"]["kind"] == "playlist" and rs["item"]["library"] == "series"
          and rs["item"]["key"].startswith("series:") and "剧集" in rs["item"]["subtitle"] and rs["item"]["item_count"] >= 1, rs)
    st, ra, _, _ = c.json("GET", "/api/roam?library=audiobooks")
    check("roam audiobooks picks a playlist", st == 200 and ra["total"] == 5 and ra["item"]["kind"] == "playlist" and ra["item"]["library"] == "audiobooks"
          and ra["item"]["key"].startswith("audiobooks:") and "有声书" in ra["item"]["subtitle"] and ra["item"]["item_count"] >= 1, ra)
    ex = urllib.parse.quote(ra["item"]["key"])
    st, ra2, _, _ = c.json("GET", f"/api/roam?library=audiobooks&exclude={ex}")
    check("roam exclude avoids repeat", st == 200 and ra2["item"] is not None and ra2["item"]["key"] != ra["item"]["key"] and ra2["total"] == 5, f"{ra['item']['key']} -> {ra2}")
    keys = set()
    for _ in range(24):
        st, rx, _, _ = c.json("GET", "/api/roam?library=movies")
        keys.add(rx["item"]["key"])
    check("roam movies is random", len(keys) >= 2 and keys <= {"movies:" + str(i["id"]) for i in items}, keys)
    st, _, _, _ = c.json("GET", "/api/roam?library=bogus")
    check("roam bad library 400", st == 400, st)
    # completed movies are reported as 100% so the UI can offer "watch again"
    found_done = False
    for _ in range(40):
        st, rx, _, _ = c.json("GET", "/api/roam?library=movies")
        if rx["item"]["media_id"] == inc["id"]:
            found_done = rx["item"].get("percent") == 100 and rx["item"].get("progress", {}).get("completed") is True
            break
    check("roam shows completed movie at 100%", found_done, rx.get("item"))

    section("multi-user isolation & permissions")
    st, data, _, _ = c.json("POST", "/api/users", {"username": MEMBER[0], "password": MEMBER[1], "display_name": "Bob", "role": "member"})
    check("create member 201", st == 201 and data["user"]["role"] == "member", f"{st} {data}")
    st, data, _, _ = c.json("POST", "/api/users", {"username": MEMBER[0], "password": MEMBER[1]})
    check("duplicate user 409", st == 409, st)
    bob = Client()
    st, data, _, _ = bob.json("POST", "/api/auth/login", {"username": MEMBER[0], "password": "wrong-password-1"})
    check("wrong password 401", st == 401, st)
    st, data, _, _ = bob.json("POST", "/api/auth/login", {"username": MEMBER[0], "password": MEMBER[1]})
    check("member login 200", st == 200 and data["user"]["role"] == "member", f"{st} {data}")
    st, data, _, _ = bob.json("GET", "/api/continue")
    check("member has own empty continue", st == 200 and data["items"] == [], data)
    st, rb, _, _ = bob.json("GET", "/api/roam")
    check("member roam works", st == 200 and rb["item"] is not None and rb["total"] == 12, f"{st} {rb}")
    leaked = []
    for _ in range(12):
        st, rb, _, _ = bob.json("GET", "/api/roam?library=movies")
        if rb["item"].get("percent", 0) or rb["item"].get("progress"):
            leaked.append(rb["item"]["key"])
    check("member roam shows no admin progress", not leaked, leaked)
    st, rb, _, _ = bob.json("GET", "/api/home")
    check("member home has own empty split", all(v == [] for v in rb["continue_by_library"].values()), rb.get("continue_by_library"))
    st, pl, _, _ = bob.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("member sees no admin progress", pl["progress"] is None and all(not t.get("progress") for t in pl["tracks"]), pl.get("progress"))
    st, data, _, _ = bob.json("POST", "/api/scan", {})
    check("member cannot scan", st == 403, st)
    st, data, _, _ = bob.json("PUT", "/api/settings/cache", {"hot_enabled": True, "hot_limit_mb": 64, "transcode_limit_mb": 512})
    check("member cannot change cache", st == 403, st)
    st, data, _, _ = bob.json("GET", "/api/users")
    check("member cannot list users", st == 403, st)
    st, data, _, _ = bob.json("PUT", f"/api/media/{e2['id']}/progress", {"position_ms": 5000, "duration_ms": 6000, "completed": False})
    st, pl, _, _ = bob.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("member progress independent", pl["progress"] and pl["progress"]["media_id"] == e2["id"] and pl["progress"]["position_ms"] == 5000, pl["progress"])
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("admin progress untouched", pl["progress"]["media_id"] == e3["id"], pl["progress"])
    st, data, _, _ = bob.json("POST", "/api/auth/change-password", {"current_password": "nope", "new_password": "Bob-New-Pass-2026!"})
    check("change password wrong current 401", st == 401, st)
    st, data, _, _ = bob.json("POST", "/api/auth/change-password", {"current_password": MEMBER[1], "new_password": "short"})
    check("change password weak 400", st == 400, st)
    st, data, _, _ = bob.json("POST", "/api/auth/change-password", {"current_password": MEMBER[1], "new_password": "Bob-New-Pass-2026!"})
    check("change password 204", st == 204, f"{st} {data}")
    bob2 = Client()
    st, data, _, _ = bob2.json("POST", "/api/auth/login", {"username": MEMBER[0], "password": MEMBER[1]})
    check("old password rejected", st == 401, st)
    st, data, _, _ = bob2.json("POST", "/api/auth/login", {"username": MEMBER[0], "password": "Bob-New-Pass-2026!"})
    check("new password accepted", st == 200, st)

    section("cache & GPU settings")
    st, cs, _, _ = c.json("GET", "/api/cache/status")
    check("cache status shape", st == 200 and isinstance(cs["gpus"], list) and cs["hw_choice"] in ("auto", "off") and "jobs" in cs, cs)
    base_set = {"hot_enabled": True, "hot_limit_mb": 128, "transcode_limit_mb": 1024, "hw_accel": True, "hw_device": "auto"}
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", base_set)
    check("save cache settings", st == 200 and cs["hot_limit_bytes"] == 128 * 1024 * 1024 and cs["transcode_limit_bytes"] == 1024 * 1024 * 1024 and cs["hw_choice"] == "auto", f"{st} {cs}")
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": "off", "hw_accel": False})
    check("select off", st == 200 and cs["hw_choice"] == "off" and cs["hw_accel"] is False and cs["hw_device"] == "", cs)
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": "/dev/dri/renderD999"})
    check("unknown gpu rejected", st == 400 and "未检测到" in (cs or {}).get("error", ""), f"{st} {cs}")
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": "cuda:7"})
    check("unknown nvidia gpu rejected", st == 400, f"{st} {cs}")
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hot_limit_mb": 1})
    check("hot limit lower bound", st == 400, f"{st} {cs}")
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "transcode_limit_mb": 10})
    check("transcode limit lower bound", st == 400, f"{st} {cs}")
    # unavailable-but-detected GPUs must produce a specific error; only relevant when the host exposes one
    st, cs, _, _ = c.json("GET", "/api/cache/status")
    unavail = [g for g in cs["gpus"] if not g["available"]]
    if unavail:
        st, cs2, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": unavail[0]["id"]})
        check("unavailable gpu rejected with reason", st == 400 and "不可用" in (cs2 or {}).get("error", ""), f"{st} {cs2}")
    else:
        print("  skip  no unavailable GPU exposed on this host")
    avail = [g for g in cs["gpus"] if g["available"]]
    if avail:
        st, cs2, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": avail[0]["id"]})
        check("select detected gpu", st == 200 and cs2["hw_choice"] == avail[0]["id"] and cs2["hw_device"] == avail[0]["id"] and cs2["hw_backend"] == avail[0]["backend"], f"{st} {cs2}")
        print(f"  info  detected GPUs: {[(g['id'], g['kind_label'], g['name'], g['backend']) for g in cs['gpus']]}")
    else:
        print("  info  no usable GPU on this host (software fallback expected)")
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": "", "hw_accel": False})
    check("legacy hw_accel=false maps to off", st == 200 and cs["hw_choice"] == "off", cs)
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hw_device": "", "hw_accel": True})
    check("legacy hw_accel=true maps to auto", st == 200 and cs["hw_choice"] == "auto", cs)
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", {**base_set, "hot_enabled": False})
    check("disable hot cache clears it", st == 200 and cs["hot_enabled"] is False and cs["hot_files"] == 0 and cs["hot_used_bytes"] == 0, cs)
    st, cs, _, _ = c.json("PUT", "/api/settings/cache", base_set)
    check("restore settings", st == 200 and cs["hot_enabled"] is True, cs)

    section("rescan stability")
    before = {}
    for name in ("S01E01.mp4", "S01E02.mp4", "S01E03.mp4"):
        before[name] = media_by_name(c, "series", "Show A/Season 1", name)["id"]
    ff("-f", "lavfi", "-i", "testsrc2=size=160x120:rate=10:duration=4", "-f", "lavfi", "-i", "sine=frequency=440:duration=4",
       "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "64k", "-shortest",
       str(media_root / "series" / "Show A" / "Season 1" / "S01E04.mp4"))
    st, data, _, _ = c.json("POST", "/api/scan", {"library": "series"})
    check("rescan accepted", st == 202, f"{st} {data}")
    scan = wait_scan(c)
    check("rescan done", scan.get("phase") == "done", scan)
    after = {}
    for name in ("S01E01.mp4", "S01E02.mp4", "S01E03.mp4"):
        after[name] = media_by_name(c, "series", "Show A/Season 1", name)["id"]
    check("media ids stable across rescan", before == after, f"{before} -> {after}")
    st, pl, _, _ = c.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("playlist grew to 4 tracks", len(pl["tracks"]) == 4 and pl["tracks"][3]["file_name"] == "S01E04.mp4", [t["file_name"] for t in pl["tracks"]])
    check("playlist progress survives rescan", pl["progress"] and pl["progress"]["media_id"] == e3["id"] and pl["progress"]["track_index"] == 3 and pl["progress"]["track_count"] == 4, pl["progress"])
    st, d, _, _ = c.json("GET", f"/api/media/{e2['id']}")
    check("episode progress survives rescan", d["progress"] and d["progress"]["position_ms"] == 3000, d.get("progress"))
    st, cont, _, _ = c.json("GET", "/api/continue")
    back = [x for x in cont["items"] if x["kind"] == "playlist" and x["folder_path"] == "Show A/Season 1"]
    check("grown playlist returns to continue at 75%", len(back) == 1 and back[0]["track_count"] == 4 and 74 < back[0]["percent"] < 76, back)

    section("logout, rate limit, delete user")
    st, _, _, _ = bob.json("POST", "/api/auth/logout", {})
    check("logout 204", st == 204, st)
    st, _, _, _ = bob.json("GET", "/api/auth/me")
    check("logged out -> 401", st == 401, st)
    ghost = Client()
    codes = []
    for _ in range(9):
        st, data, _, _ = ghost.json("POST", "/api/auth/login", {"username": "ghost", "password": "whatever-12345"})
        codes.append(st)
    check("login limiter kicks in at 9th attempt", codes[:8] == [401] * 8 and codes[8] == 429, codes)
    st, data, _, _ = c.json("GET", "/api/users")
    bob_id = next(u["id"] for u in data["users"] if u["username"] == MEMBER[0])
    admin_id = next(u["id"] for u in data["users"] if u["username"] == ADMIN[0])
    st, data, _, _ = c.json("DELETE", f"/api/users/{admin_id}")
    check("cannot delete self", st == 400, st)
    st, data, _, _ = c.json("DELETE", f"/api/users/{bob_id}")
    check("delete member 204", st == 204, f"{st} {data}")

    section("persistence across restart")
    st, cont_before, _, _ = c.json("GET", "/api/continue")
    st, home_before, _, _ = c.json("GET", "/api/home")
    stop_server(proc)
    proc = start_server(data_dir, media_root)
    c2 = Client()
    st, data, _, _ = c2.json("POST", "/api/auth/login", {"username": ADMIN[0], "password": ADMIN[1]})
    check("login after restart", st == 200, f"{st} {data}")
    st, cont_after, _, _ = c2.json("GET", "/api/continue")
    key = lambda x: (x["kind"], x["library"], x["folder_path"], x["media_id"], x["position_ms"])
    check("continue list identical after restart", [key(x) for x in cont_before["items"]] == [key(x) for x in cont_after["items"]],
          ([key(x) for x in cont_before["items"]], [key(x) for x in cont_after["items"]]))
    st, home_after, _, _ = c2.json("GET", "/api/home")
    check("home split identical after restart", all(
        [key(x) for x in home_after["continue_by_library"][lib]] == [key(x) for x in home_before["continue_by_library"][lib]]
        for lib in ("movies", "series", "audiobooks")), home_after.get("continue_by_library"))
    st, rr, _, _ = c2.json("GET", "/api/roam?library=series")
    check("roam works after restart", st == 200 and rr["item"] is not None and rr["total"] == 3, f"{st} {rr}")
    st, d, _, _ = c2.json("GET", f"/api/media/{e2['id']}")
    check("episode progress after restart", d["progress"] and d["progress"]["position_ms"] == 3000, d.get("progress"))
    st, cs, _, _ = c2.json("GET", "/api/cache/status")
    check("cache settings persisted", cs["hot_limit_bytes"] == 128 * 1024 * 1024 and cs["hw_choice"] == "auto", cs)
    st, pl, _, _ = c2.json("GET", "/api/playlist?library=series&path=Show%20A/Season%201")
    check("playlist pointer after restart", pl["progress"] and pl["progress"]["media_id"] == e3["id"], pl["progress"])
    # transcoded files are still served without re-encoding
    st, data, _, _ = c2.json("GET", f"/api/media/{blade['id']}/prepare")
    check("transcode cache survives restart", data["status"] == "ready", data)
    # server must not scan media on startup
    st, home, _, _ = c2.json("GET", "/api/home")
    check("no auto scan on startup", home["scan"]["running"] is False and home["scan"]["phase"] == "idle", home["scan"])
    return proc


if __name__ == "__main__":
    sys.exit(main())
