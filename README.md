# Vega · 靛蓝

<p align="center">
  <img src="docs/icon.svg" width="96" height="96" alt="Vega icon" />
</p>

<p align="center">
  <strong>无需刮削的影视 + 有声书服务器</strong><br/>
  为飞牛 fnOS / NAS 打造 · 文件夹就是播放列表 · 进度永不丢失 · 机械盘友好 · 原生 Android App
</p>

Vega 是一个**单容器、单进程**的自托管媒体库：Go 后端 + React 前端编译进同一个二进制，SQLite 用纯 Go 驱动（无需 CGO），FFmpeg 负责探测、缩略图、字幕与转码；另附一个原生 Android 客户端（Kotlin + Jetpack Compose）。

它最大的特点只有一句话：**不用刮削**。

> **图文手册（13 页）：** [`docs/Vega-使用说明.pdf`](docs/Vega-使用说明.pdf) —— 安装部署、界面导览、目录约定、4K HDR、字幕倍速、核显 / 独显、Android App 与速查卡，适合随手翻或打印。

---

## 为什么「无需刮削」是最大特点

传统媒体中心（Jellyfin / Emby / Plex 等）默认你要先做三件事：按它的规则给文件改名、准备封面和简介、再跑一遍刮削（联网查 TMDb / 豆瓣等）。刮削器配不好，海报墙就是一片空白；换个文件名，进度和观看记录可能就对不上了。

Vega 反过来做：**你的文件夹是什么样，它就展示什么样。**

| 你原本的习惯 | Vega 的做法 |
| --- | --- |
| 文件名带年份、分辨率、音轨信息，不想改 | 文件名去掉扩展名就是标题，原样显示 |
| 剧集 / 有声书按文件夹放 | **一个文件夹 = 一个播放列表**，父文件夹只负责分组 |
| 不想找海报、不想联网刮削 | 封面依次取：内嵌专辑封面 → 文件夹里的 `cover.jpg` → 自动截取视频画面 → 靛蓝渐变默认封面 |
| 不想给 NAS 装数据库、配 API Key | 不需要任何刮削器、元数据服务或外部网络 |
| 不想整理一遍才能看 | 挂载进来、点一次「扫描」，就能播 |

少了刮削这一层，Vega 变得很轻：没有外部依赖、没有刮削失败、没有"整理焦虑"；扫描只做 `stat` 和 ffprobe，**你不点扫描，它就不碰机械盘**。

---

## 功能亮点

- **无需刮削**：文件名即标题，文件夹即播放列表，封面自动取，不联网、不整理、不重命名、不移动任何文件。
- **首页按库分组 + 漫游**：`继续观看 · 电影`、`继续观看 · 剧集`、`继续收听 · 有声书` 三组分开显示；不知道看什么时点「漫游」，从三个库里随机挑一个，可限定范围、可「换一个」。
- **进度永不丢失**：每 5 秒自动保存，暂停立即保存，关页 / 切后台 / 手机锁屏用 `keepalive` 兜底，失败自动重试；每集进度 + 列表断点都记，换设备接着来。
- **对机械盘零打扰**：启动不扫描、待机不扫描，浏览和封面只读固态盘；首次播放的音频自动进固态热缓存。
- **4K HDR 原盘也能看**：默认智能判断 —— 能直连就直连，只差封装就无损换壳，其余才转码；4K HDR 软转自动做 HDR → BT.709 色调映射，颜色不发灰。
- **播放方式与转码分辨率可选**：在智能判断之外，可把服务端固定为「直连 / 仅转封装 / 强制转码」，转码分辨率可选 1080p / 720p / 480p / 360p / 原分辨率（不放大）；播放页右下角还能临时切换，从当前位置续播并记住选择。
- **核显 / 独显你来选**：设置里直接选「核显」或「独显」，标注型号与后端（VAAPI / NVENC），重启后保持。
- **字幕与倍速**：外挂 / 内嵌 / 上传字幕统一转 WebVTT，可调字号并记住选择；1×–2× 五档倍速。
- **苹果式界面**：靛蓝 + 暖金，「设置 → 账号与安全 → 外观」可切浅色 / 深色 / 跟随系统并记忆；桌面侧边栏、手机底部标签栏。
- **多账号与安全**：管理员 / 成员角色，Argon2id 密码哈希，HttpOnly + SameSite Cookie，CSRF 防护，HTTPS 自签证书。
- **原生 Android App**：手机 / 平板自适应，支持 Android 10 及以上，有声书后台播放，同一账号进度互通。

---

## 下载

到 [Releases](https://github.com/kagurazakasenne/vega/releases/latest) 下载 `v1.1.1` 的预构建文件：

| 文件 | 说明 |
| --- | --- |
| [`vega-1.1.1-amd64.tar.gz`](https://github.com/kagurazakasenne/vega/releases/download/v1.1.1/vega-1.1.1-amd64.tar.gz) | 离线 Docker 镜像（61.9 MB），`docker load -i` 后得到 `vega:1.1.1` |
| [`vega-1.1.1-android.apk`](https://github.com/kagurazakasenne/vega/releases/download/v1.1.1/vega-1.1.1-android.apk) | Android 客户端（4.8 MB），Android 10 及以上 |
| [`Vega-Manual-zh.pdf`](https://github.com/kagurazakasenne/vega/releases/download/v1.1.1/Vega-Manual-zh.pdf) | 13 页图文使用说明（5.2 MB） |

<details>
<summary>SHA-256 校验值</summary>

```
cc1cc43101572515473d27c3a8ddb0bf4a1c3065b9de13b20c0a0c3312c96496  vega-1.1.1-amd64.tar.gz
f4df79f77dc1682b918abee90c80ad9adf99c0d9a53aa68d8de4a1ea3020af70  vega-1.1.1-android.apk
1358d9d76849ed8f3891257a48ca95a90ec631e7203f65c61408aa5435c92456  Vega-Manual-zh.pdf
```

</details>

---

## 界面预览

| 首页（分库「继续观看」+ 漫游） | 漫游：随机推荐一个 |
| --- | --- |
| ![home](docs/screenshots/02-home.png) | ![roam](docs/screenshots/15-roam.png) |

| 电影库（含 4K HDR 原盘） | 设置 · 播放与缓存（硬件加速 + 播放方式 / 分辨率） |
| --- | --- |
| ![movies](docs/screenshots/03-movies-4k.png) | ![gpu](docs/screenshots/07-settings-playback-gpu.png) |

| 有声书播放列表 | 正在播放（倍速 / 封面 / 进度） |
| --- | --- |
| ![audiobook playlist](docs/screenshots/05-audiobook-playlist.png) | ![now playing](docs/screenshots/06-now-playing.png) |

| 4K HDR 首次转码（进度 / 速度 / 剩余时间） | 4K HDR 播放中（色调映射到 SDR） |
| --- | --- |
| ![preparing](docs/screenshots/11-4k-preparing.png) | ![playing](docs/screenshots/12-4k-playing.png) |

| 原盘 PGS 图形字幕（自动标记不可用） | 内嵌文本字幕（30 条轨道可选） |
| --- | --- |
| ![pgs](docs/screenshots/13-4k-subtitles-pgs.png) | ![embedded](docs/screenshots/14-4k-subtitles-embedded.png) |

| 播放页 · 切换播放方式与清晰度 | 首页（暗色） |
| --- | --- |
| ![plan](docs/screenshots/16-watch-plan.png) | ![dark](docs/screenshots/09-home-dark.png) |

| 手机浏览器 | 首页（分库继续观看 + 漫游） |
| --- | --- |
| ![mobile](docs/screenshots/10-mobile-home.png) | ![roam](docs/screenshots/15-roam.png) |

---

## 快速开始

### 方式一：用预构建镜像（推荐）

```bash
docker load -i vega-1.1.1-amd64.tar.gz     # 导入镜像 vega:1.1.1
mkdir -p vega/data
# 编辑 docker-compose.yml 里的媒体目录路径，然后：
docker compose up -d
```

### 方式二：自己构建

```bash
docker build -t vega:1.1.1 .
```

国内网络可在构建时指定镜像源：

```bash
docker build \
  --build-arg NPM_REGISTRY=https://registry.npmmirror.com \
  --build-arg GOPROXY=https://goproxy.cn,direct \
  -t vega:1.1.1 .
```

### 在飞牛 fnOS 上

1. 打开「文件管理 → Docker → 镜像 → 导入」，选择 `vega-1.1.1-amd64.tar.gz`（或把 `docker-compose.yml` 与 `data/` 放到同一目录后用「Compose」项目启动）。
2. 按需修改挂载路径：`./data:/data`（**必须放在固态盘**）、`/vol1/1000/影视/电影:/media/movies:ro` 等。
3. 启动后浏览器访问 `http://NAS_IP:8686`，首次打开会引导创建管理员账号（密码至少 10 位）。
4. 进入「设置 → 资源库」，确认三个库的目录 → 点击「保存并扫描」。
5. 进入「设置 → 播放与缓存」，按需选择解码显卡（见下文）。

> **端口别记混：** compose 把容器内的 8080 / 8443 映射到宿主机的 **8686 / 8443**，浏览器访问 8686。
> HTTPS 8443 使用首次启动自动生成的自签证书（ECDSA P-256），首次访问需在浏览器信任。`COOKIE_SECURE=auto`（默认）只在 HTTPS 直连、或反向代理传入 `X-Forwarded-Proto: https` 时给会话 Cookie 加 `Secure`，所以 HTTP 8686 与 HTTPS 8443 都能正常登录；前面有 TLS 终止的反向代理时，建议同时设置 `TRUST_PROXY=true`。

---

## Android App

原生 Kotlin + Jetpack Compose 客户端（包名 `com.vega.media`），源码在 [`android/`](android/)。

- **适配手机与平板**：手机用底部标签栏 + 单列卡片；平板（宽度 ≥ 600dp）自动换成左侧导航栏 + 自适应网格；横竖屏都可用。
- **Android 10 及以上**（minSdk 29，targetSdk 35）。
- **连接方式**：填 NAS 地址，端口默认 `8443`（HTTPS）。首次连接弹出「首次连接，请核对指纹」，把 SHA-256 与网页版「设置 → 安全与连接」核对一致后信任；不用在系统里装证书，也**不允许明文 HTTP**。
- **功能与网页端对齐**：首页分库「继续观看 / 继续收听」、漫游、电影 / 剧集 / 有声书浏览与播放、ExoPlayer 播放（直连 / 转封装 / 转码由服务端设置决定，与网页端共用同一套播放计划）、字幕（内嵌 / 外挂 / 上传）、倍速、自动续播与「下一集」、扫描、成员管理、缓存与硬件状态、修改密码、深浅色主题。
- **有声书后台播放**：通过 `MediaSessionService` 接入系统媒体控制中心，锁屏、通知栏、耳机按键都能控制，退到后台继续播，进度照常保存。
- **安全存储**：登录 Cookie 保存在 Android Keystore（AES-256-GCM）加密存储中，退出登录或更换服务器立即清除；网络配置禁用明文流量。

**安装：** 下载 `vega-1.1.1-android.apk` → 传到手机点开 → 允许「安装未知来源应用」→ 填写 NAS 地址并登录。

**自行构建：**

```bash
# 需要 JDK 21、Android SDK（platform 35 / build-tools 35）
cp android/keystore/keystore.example.properties android/keystore/keystore.properties
# 编辑其中的 storeFile / storePassword / keyAlias / keyPassword，指向你自己的 keystore
cd android
./gradlew :app:assembleRelease      # 产物：app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest    # 32 项纯逻辑单元测试
```

> 仓库**不包含**签名 keystore 与口令。没有 keystore 时请用 `./gradlew :app:assembleDebug` 构建调试包。

---

## 首页与漫游

- 首页顶部是「继续观看」区域，按库分成三组：**继续观看 · 电影**、**继续观看 · 剧集**、**继续收听 · 有声书**。每组卡片显示封面、标题、看到第几集、百分比、进度条与最近时间。
- 右上角「漫游」按钮：从三个库中随机挑一个还没看完的条目。可切换范围（全部 / 电影 / 剧集 / 有声书），点「换一个」再摇一次，点主按钮直接进入列表或播放页。
- 对应接口：`GET /api/home`（`continue_by_library` 字段按库返回）、`GET /api/roam?library=all|movies|series|audiobooks&exclude=<key>`（`exclude` 用于「换一个」时避开当前条目）。

---

## 资源库与目录约定

```
/media/movies/                      电影
├── Inception.2010.mp4              直接显示为一张影片卡片
├── Interstellar.2014.mkv
└── Dunkirk.2017.2160p.HDR.mkv

/media/series/                      剧集
├── Show A/                         分组文件夹（自身没有直接媒体 → 不是播放列表）
│   ├── Season 1/                   ✔ 播放列表（直接含 S01E01.mp4 ...）
│   └── Season 2/                   ✔ 播放列表
└── Show B/                         ✔ 播放列表

/media/audiobooks/                  有声书
├── Book One/                       ✔ 播放列表（01.mp3、02.mp3、cover.jpg）
├── Collection/                     分组
│   └── Book Five/                  ✔ 播放列表（第1集.mp3、第2集.mp3、第10集.mp3）
└── Book Three/                     ✔ 播放列表（m4a，无封面 → 默认封面）
```

- 剧集和有声书里，**只有"直接包含媒体文件"的文件夹才是播放列表**；父文件夹只用来分组。
- 文件名即标题（去掉扩展名），自然排序（第 2 集排在 第 10 集前面）。
- 三个库完全独立配置，每个库可添加最多 8 个根目录；系统保留目录（`/`、`/proc`、`/etc`、`/media` 本身等）与数据目录 `/data` 会被拒绝。
- 封面优先级：有声书 = 内嵌专辑封面 → 文件夹图片 → 首曲缩略图 → 子文件夹封面 → 默认渐变；剧集 = 文件夹图片 → 首集缩略图 → 子文件夹封面；电影 = 自动截取 10% 处画面（480px JPEG）。

---

## 播放、转码与 4K HDR

| 模式 | 触发条件 | 做法 | 起播速度 |
| --- | --- | --- | --- |
| 直连 | 浏览器原生可播 | 原文件 + HTTP Range | 即时 |
| 转封装 | H.264 但容器不兼容 | `-c:v copy`，音频必要时转 AAC | 接近拷贝，秒级 |
| 转码（软件） | 其他编码 | libx264 `veryfast` crf 23，≤1080p，HDR 走色调映射，AAC 192k | 取决于 CPU |
| 转码（硬件） | 选择了可用显卡 | VAAPI（Intel / AMD）或 NVENC（NVIDIA） | 通常远快于实时 |

- 所有转换结果写入 `/data/transcodes`（固态盘），缓存命中直接 `ServeContent` 起播；源文件变化（mtime / size）后自动失效。
- 同一时间只跑一个转码任务（队列长度 64），避免多路转码把 NAS CPU 打满；重复请求同一文件会复用任务。
- 失败自动回退：**硬件失败 → 软件**；**HDR 色调映射失败（ffmpeg 缺 zscale）→ 普通软件转码**。
- 转码进程被系统 OOM 杀掉时，会明确提示"内存不足，请把 mem_limit 提高到 1g 以上"。
- 音频：MP3 / FLAC / M4A / M4B / WAV 直连；OGG、WMA、APE、Opus 等转 MP3 160k 并缓存。

### 播放方式与转码分辨率（默认智能判断，可手动固定）

默认的「智能判断」会按浏览器能力自动选最省力的方式；在此基础上，可以在「设置 → 播放与缓存 → 播放方式与转码分辨率」里把服务端固定成某种方式，并指定转码分辨率（保存在数据库里，重启容器后保持）：

| 播放方式 | 值 | 行为 |
| --- | --- | --- |
| 智能判断（默认） | `auto` | 能直连就直连；只差封装就无损转封装；其余才转码（最高 1080p） |
| 直接播放（直连） | `direct` | 原文件直接发送，不转码、不转封装；HEVC / MKV 等浏览器不支持的格式可能无法播放 |
| 仅转封装 | `remux` | 只把容器换成 MP4、画面不重新编码，适合 H.264 的 MKV / TS；有声书仍按智能判断 |
| 强制转码 | `transcode` | 所有视频一律转成 H.264 + AAC，并按所选分辨率输出；最兼容，首次播放需等待转码 |

- **转码分辨率**：`auto` 智能（片源高于 1080p 才缩到 1080p）/ `1080` / `720` / `480` / `360` / `source` 原分辨率。固定分辨率**不会放大**低于该分辨率的片源；只有「强制转码」时生效，智能判断按智能规则，直连与转封装不缩放。
- **播放页临时切换**：控制条右下角「自动 / 直连 / 转封装 / 1080P / 720P / 480P」，只影响本机本次播放（记住选择）；切换前先保存当前位置，再按新方案从原位置续播；「自动」跟随服务端设置。页面顶部会标注当前方案（如「转码 · 480p · 硬件加速」）。
- **缓存按方案区分**：不同播放方式 / 分辨率的结果各自缓存（如 `…-transcode-480.mp4`、`…-remux-auto.mp4`），互不覆盖；默认智能方案沿用 `…-transcode.mp4` 文件名。
- **接口**：`POST /api/media/{id}/prepare` 可选请求体 `{"mode":"auto|direct|remux|transcode","height":"auto|source|1080|720|480|360"}`（省略或 `auto` 跟随服务端）；`GET /api/media/{id}/prepare?mode=&h=`；流地址 `GET /api/media/{id}/stream?mode=transcode&h=480`，不带参数时按服务端当前设置解析（兼容旧链接）；非法参数返回 `400`。

### 实测（真实 2160p 原盘切片，8 vCPU 虚拟机，无 GPU）

| 素材 | 规格 | 结果 |
| --- | --- | --- |
| Dunkirk (UHD BluRay) 79s | 3840×2160 HEVC 10-bit HDR10，53 Mbps，DTS-HD MA 5.1 + 8 条 PGS 字幕 | 转码 97s（≈0.87×），输出 1920×1080 H.264 / BT.709 / AAC，二次起播 <1s；8 条 PGS 全部正确标记为不可用 |
| The Tank (WEB-DL) 62s | 3840×1744 HEVC 10-bit HDR10，15.6 Mbps，EAC3 5.1 + 30 条内嵌字幕 | 转码 77s（≈0.8×），输出 2378×1080 H.264 / BT.709 / AAC，30 条字幕可选，简体中文自动加载 |

> 软件转码 4K HDR 约 0.8× 实时（8 vCPU），**建议映射核显**（Intel VAAPI 通常 3–8×）。容器内存上限需 ≥1 GB（`docker-compose.yml` 默认已设为 `1g`，空闲占用约 20–90 MB）。

---

## 硬件加速：选择核显或独显

在「设置 → 播放与缓存 → 硬件加速（核显 / 独显）」中直接选择用哪块显卡：

- **自动选择**（默认）：使用第一块可用显卡，拔掉或不可用时自动回退软件转码。
- **具体某块显卡**：列出容器内检测到的所有渲染节点，标注核显 / 独显与后端（VAAPI / NVENC），例如 `Intel UHD Graphics 730 · 核显 · VAAPI`。
- **关闭**：仅使用 CPU（libx264），HDR 片源想获得准确色彩时选它。

选择会持久化到数据库，重启容器后保持；所选显卡不可用时保存会被拒绝并提示原因，启动时自动回退到自动选择。

**让容器看到显卡：**

- **Intel 核显 / AMD 核显 / AMD 独显（VAAPI）**：映射 `/dev/dri`（`docker-compose.yml` 已默认开启 `devices: - /dev/dri:/dev/dri`），开箱即用。
- **NVIDIA 独显（NVENC）**：需要 fnOS 安装 `nvidia-container-toolkit` 并在 compose 里分配 GPU（文件中有注释示例），且 FFmpeg 必须含 `h264_nvenc`。**当前官方镜像基于 Alpine，其 ffmpeg 6.1.2 不含 `h264_nvenc`**，所以 NVIDIA 卡会显示为不可用；如确需 NVENC，请基于自带 NVENC 的 ffmpeg 重新构建镜像。
- 硬件加速只作用于"完整转码"路径；直连与转封装不占用显卡。

---

## 字幕与倍速

- **字幕来源**：同目录同名外挂字幕（`.srt .vtt .ass .ssa`，支持 `影片.zh.srt` 语言后缀）、容器内嵌文本字幕、手动上传（≤5 MB，自动转 WebVTT）。
- **记住选择**：每部片子用哪条字幕、多大字号都会记住；默认优先上次选择，否则自动选第一条可转换的字幕轨。
- **图形字幕**：PGS / VobSub / DVB 无法在网页显示，菜单里灰显并注明原因，不会误选。
- **编码识别**：自动识别 UTF-16 / UTF-8 / GB18030，中文文件名自动识别为中文。
- **倍速**：1× / 1.25× / 1.5× / 1.75× / 2× 五档，视频与有声书共用并记住选择，切集、刷新后保持。
- **视频快捷键**：`空格 / K` 播放暂停、`← / →` 快退 / 快进 5 秒（按住 `Shift` 为 30 秒）、`M` 静音、`F` 全屏、`Esc` 关闭弹层。

---

## 进度保存机制

| 场景 | 行为 |
| --- | --- |
| 播放中 | 每 5 秒（且位置变化 >1.5 秒）保存一次 |
| 暂停 / 拖动结束 | 立即保存 |
| 切集 / 下一集 / 结束播放 | 先保存当前集，再加载下一集 |
| 关闭页面 / 切后台 / 锁屏 | `visibilitychange` + `pagehide` + `beforeunload` 使用 `keepalive` 上报 |
| 保存失败 | 客户端 1.2 秒后自动重试；服务端遇到 SQLite 锁冲突自动重试（`BEGIN IMMEDIATE`） |
| 播完 | 标记 `completed`，列表断点推进到下一集；全部播完后列表移出「继续观看与收听」 |
| 恢复播放 | 位置 >3 秒且未完成且未接近结尾时自动续播，并提示"从 xx:xx 继续播放"；列表页可一键"从头播放" |
| 多用户 | 进度按账号隔离；Android App 与网页端共用同一份进度 |

---

## 固态缓存与机械盘友好

所有缓存都在 `/data`（固态盘）内，超出上限按最近使用（LRU）淘汰：

- `images/`：视频缩略图（480px JPEG）、文件夹封面、有声书专辑封面；超过 10 分钟未被引用的图片自动回收。
- `transcodes/`：转封装与转码结果，默认上限 8192 MB（设置中可调 512–262144 MB）。
- `hotcache/`：音频热缓存（默认 2048 MB，可调 64–65536 MB，可一键关闭并清空），播放时从缓存读，机械盘只被读取一次。
- `subtitles/` + `subcache/`：上传的字幕与转换后的 WebVTT。
- `vega.db`：SQLite（WAL 模式，纯 Go 驱动，无 CGO）。

---

## 安全与加密

- 密码使用 **Argon2id**（64 MiB 内存、3 轮、4 线程，每用户随机盐）哈希，参数可通过环境变量提高。
- 会话令牌为 256 位随机数，数据库只保存 SHA-256 摘要；Cookie `vega_session` 为 `HttpOnly` + `SameSite=Strict`，滑动过期（默认 30 天），修改密码后其他会话立即失效。
- 登录失败限流：同一账号 15 分钟内连续失败 8 次后暂时锁定（返回 429）。
- 所有写操作要求 `X-Requested-With: vega` 自定义请求头（CSRF 防护），配合 `SameSite=Strict`。
- **HTTPS 8443** 与 HTTP 8080 双端口同时监听；自签 ECDSA P-256 证书首次启动自动生成，TLS 1.2+ 仅强加密套件（ECDHE + AEAD），开启 HSTS；`/api/health` 返回证书指纹方便核对。
- **Android App** 全程 HTTPS 并固定服务器证书指纹（首次连接核对 SHA-256）；登录凭据存于系统 Keystore 加密存储。
- 多账号：管理员 / 成员两种角色；成员不能扫描、不能改设置、不能管理用户；媒体与进度按用户隔离。

---

## 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PORT` / `TLS_PORT` | `8080` / `8443` | HTTP / HTTPS 端口 |
| `DATA_DIR` | `/data` | 数据库与所有缓存（务必放固态盘） |
| `MOVIES_DIR` / `SERIES_DIR` / `AUDIOBOOKS_DIR` | `/media/movies` 等 | 三个库的默认根目录（首次使用；之后以界面设置为准） |
| `TRANSCODE_CACHE_MB` | `8192` | 转码 / 转封装缓存上限（MB） |
| `HOT_CACHE_MB` | `2048` | 音频热缓存上限（MB） |
| `HWACCEL` | `auto` | 默认硬件加速开关：`auto` / `off`；具体用哪块显卡在界面中选择 |
| `SESSION_TTL_DAYS` | `30` | 会话有效期 |
| `COOKIE_SECURE` | `auto` | Cookie Secure 策略：`auto` / `true` / `false` |
| `TRUST_PROXY` | `false` | 是否信任反向代理的 `X-Forwarded-*` |
| `ARGON_MEMORY_MIB` / `ARGON_TIME` / `ARGON_THREADS` | `64` / `3` / `4` | Argon2id 参数 |
| `GOMEMLIMIT` | `192MiB` | Go 运行时内存软上限 |
| `VEGA_VERSION` | `1.1.1` | 版本号（镜像构建时写入） |
| `TZ` | `Asia/Shanghai` | 时区 |

---

## 数据目录

```
/data
├── vega.db              SQLite 数据库（用户、会话、媒体、进度、字幕、设置）
├── images/              缩略图与封面
├── transcodes/          转封装 / 转码缓存
├── hotcache/            音频热缓存
├── subtitles/           上传的字幕（WebVTT）
├── subcache/            外挂 / 内嵌字幕转换缓存
└── tls/                 自签证书与私钥（0600）
```

---

## 性能与资源占用

- **单二进制**：前端构建产物通过 `embed` 打进 Go 程序，静态资源流式返回并带强缓存头；前端按路由代码分割。
- **空闲占用**：进程常驻内存约 **20–90 MB**（随 Go GC 波动，`GOMEMLIMIT=192MiB` 约束堆上限）、CPU ≈ 0；4K HDR 软件转码时额外占用约 0.7 GB。
- **镜像与安装包**：镜像 151 MB（离线包 61.9 MB），Android APK 4.8 MB。
- **扫描**：只做 `stat` + 未变化文件跳过；缩略图在扫描阶段一次生成，之后浏览零磁盘读取。
- **SQLite**：WAL + `synchronous=NORMAL` + `temp_store=MEMORY`；`BEGIN IMMEDIATE` 避免并发写锁冲突；进度写入失败自动重试。
- **转码**：单任务队列；H.264 / AAC 优先转封装而非重编码；硬件可用时走 VAAPI / NVENC，失败自动回退。

---

## 测试与验证

在 Linux 虚拟机（真实 FFmpeg、真实浏览器、真实 2160p HDR 片源）上运行：

| 套件 | 覆盖内容 | 结果 |
| --- | --- | --- |
| `scripts/e2e.py` | 236 项 API / 集成断言：TLS 与 HSTS、初始化与登录、CSRF、限流、根目录校验、手动扫描与 ID 稳定、浏览与封面、三个库的播放列表、外挂 / 内嵌 / 上传字幕、直连 / 转封装 / 转码 / 音频流（ffprobe 校验输出）、热缓存、电影与列表进度、已播完列表移出继续、**首页按库分组、漫游随机与范围过滤**、**播放方式策略（直连 / 转封装 / 强制转码）与转码分辨率（ffprobe 校验 854×480 / 原分辨率不放大）、请求级临时覆盖、非法参数 400**、多用户隔离、改密、缓存与 GPU 设置、重启持久化、不自动扫描 | **236 / 236 通过** |
| 浏览器功能测试（Playwright） | 登录、有声书续播、倍速记忆、关页兜底保存、下一集、拖动、停止、视频播放 / 快捷键 / 进度、内嵌字幕开关与字号、离开保存、GPU 选择持久化、热缓存开关、非法目录拒绝、**分库继续模块与漫游弹窗**、**设置页播放方式 / 分辨率保存与回显、播放页方案弹层切换与记忆**、主题切换（设置页外观）、移动端无横向溢出、登出失效 | **59 / 59 通过** |
| 4K HDR 浏览器测试（Playwright） | 2160p HEVC 10-bit HDR + DTS-HD MA / EAC3 的探测、转码准备界面（进度 / 速度 / ETA）、缓存命中秒开、1080p 输出、拖动、暂停保存、PGS 不可用提示、30 条内嵌字幕选择、简体自动加载 | **14 / 14 通过** |
| Android 单元测试（JUnit） | 地址解析、证书指纹格式化与比较、时间 / 时长 / 字节 / 速度格式化、倍速归一化、续播位置、自动保存策略、拖动上限、进度比例、下一集 / 上一集逻辑、默认字幕选择、漫游文案、URL 拼接、种子哈希、播放方式文案（含转码分辨率） | **32 / 32 通过** |
| Android 构建检查 | `assembleRelease`（R8 + 资源压缩 + 签名）、`lintDebug` | 构建成功；Lint 0 error（30 条 warning 为依赖版本 / KTX 建议类） |
| 容器冒烟测试 | `docker build` → 启动 → 健康检查（`version: 1.1.1`）→ 权限降级（tini + vega 用户）→ 容器内 4K HDR 色调映射转码（输出 `bt709`、1920×1080、SAR 1:1） | 通过 |

> Android 客户端在没有硬件虚拟化（KVM）的构建机上完成了编译、单元测试、Lint 与签名校验，未做模拟器 / 真机界面回归；界面采用 Compose 自适应布局，逻辑与网页端共用同一套接口。

---

## 已知限制

- **NVIDIA NVENC**：官方镜像内 Alpine 的 ffmpeg 不含 `h264_nvenc`，需要自行替换 ffmpeg 或使用自定义基础镜像；Intel / AMD 核显与 AMD 独显（VAAPI）开箱即用。
- **图形字幕**（PGS / VobSub）无法在网页与 App 中显示，只支持文本类字幕（SRT / VTT / ASS / SSA / 内嵌 subrip 等）。
- **4K HDR 软件转码较慢**（实测 ≈0.8× 实时），首次播放需要等待并占用约 0.7 GB 内存；建议映射核显，并保持 `mem_limit ≥ 1g`。
- **硬件路径暂不做色调映射**：VAAPI / NVENC 直接输出 8-bit H.264（不转 BT.709），HDR 片源建议在软件转码下观看以获得准确色彩。
- 音频转码统一输出 MP3 160 kbps 立体声；视频转码统一输出 H.264 + AAC 192 kbps 立体声，默认最高 1080p，也可在设置里选 720p / 480p / 360p / 原分辨率（不放大）。
- 单机单进程架构，转码队列串行（1 个任务），更适合家庭 1–3 人同时使用。
- Android App 需 Android 10（API 29）及以上；显卡选择、播放方式与转码分辨率等设置仍在网页版调整，App 跟随服务端设置并在播放页标注当前方案（如「转码 · 720p」）。

---

## 源码结构

```
vega/
├── cmd/vega/              入口
├── internal/
│   ├── api/               HTTP 路由、鉴权、处理器、静态资源
│   ├── auth/              Argon2id、会话、限流、CSRF
│   ├── config/            环境变量
│   ├── library/           扫描器、探测器、转码引擎、GPU 检测、字幕服务、根目录校验
│   ├── store/             SQLite（迁移、媒体、进度、用户、字幕）
│   ├── model/             共享数据结构
│   └── web/               前端 embed
├── web/                   React 19 + TypeScript + Vite 前端
├── android/               Android 客户端（Kotlin 2.1 + Compose，Gradle 8.13）
│   └── app/src/main/java/com/vega/media/
│       ├── core/          模型、接口客户端、偏好、Keystore 加密存储、纯逻辑工具
│       ├── player/        ExoPlayer 视频控制、音频控制器、后台播放服务、自定义数据源
│       └── ui/            登录、首页、漫游、浏览、播放列表、播放页、设置、自适应根布局
├── docker/                容器入口脚本
├── scripts/e2e.py         API / 集成测试
├── docs/                  使用说明（HTML / PDF）、图标、界面截图
├── Dockerfile
├── docker-compose.yml
└── dist/                  本地打包产物（不提交到仓库）
```

---

## 许可

MIT License。详见 [LICENSE](LICENSE)。
