# Lyra · 家庭音乐库

**把歌放在机械盘，把安静留给 NAS。**

Lyra 是为飞牛 fnOS（以及任何 Linux NAS / 家庭服务器）打造的私有音乐流媒体：一个 **151 MB 的 Docker 容器**（Go + React + SQLite + FFmpeg）加一个 **Android 10+ 原生 App**。它把你的音乐文件夹整理成封面、专辑、歌手和风格，但平时**不会去碰你的机械硬盘**——没有定时扫描、没有文件监听、没有启动预热。

[![Release](https://img.shields.io/badge/release-v1.2.0-E8552F)](https://github.com/kagurazakasenne/lyra-music/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-2ea44f)](LICENSE)
[![Go](https://img.shields.io/badge/Go-1.26-00ADD8?logo=go&logoColor=white)](https://go.dev)
[![Android](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)](https://github.com/kagurazakasenne/lyra-music/releases/latest)
[![Docker](https://img.shields.io/badge/image-151%20MB-2496ED?logo=docker&logoColor=white)](https://github.com/kagurazakasenne/lyra-music/releases/latest)
[![Idle RAM](https://img.shields.io/badge/idle%20RAM-~18%20MiB-lightgrey)]()

[**⬇ 下载 Android App**](https://github.com/kagurazakasenne/lyra-music/releases/latest) · [**⬇ 下载 Docker 镜像**](https://github.com/kagurazakasenne/lyra-music/releases/latest) · [**📄 图文使用说明（PDF）**](docs/Lyra-使用说明.pdf)

![Lyra 首页（浅色）](docs/screenshots/home-light.png)

---

## ✨ 为什么是 Lyra

| | 特点 | 一句话说明 |
| --- | --- | --- |
| 🔇 | **机械盘零打扰** | 音乐放机械盘、程序放固态盘。除了你亲手点「扫描」和第一次点播某首歌，它不会叫醒机械盘；听过的歌自动缓存在固态盘，下载到手机的歌连 NAS 都不访问 |
| 🗂 | **像群晖 Music 一样翻文件夹** | 多级目录自动成树，文件夹里的图片自动成为封面并向上继承，整个文件夹（含子目录）一键顺序 / 随机播放 |
| ❤️ | **收藏时直接选分类，整张专辑 / 整个文件夹一键收藏** | 点红心或收藏整张专辑 / 文件夹时弹出「收藏到分类」，选好即归类，不选就进自带的「默认收藏夹」；可自建分类（如「深夜循环」「华语」），首页用一条紧凑的横向卡片展示收藏的专辑与文件夹，不占地方 |
| 🎧 | **什么格式都能放** | MP3 / FLAC / M4A / OGG / Opus / WAV 直接流式播放；ALAC、APE、WMA、AIFF、DSD 等首次播放自动转码并缓存，之后秒开 |
| 📱 | **原生 Android App** | Kotlin + Jetpack Compose，支持 Android 10 及以上；后台播放、通知栏控制、LRC 同步歌词、加密离线下载、收藏分类与整张专辑 / 文件夹收藏、在手机上管理音乐库与缓存 |
| 🔐 | **认真对待安全** | Argon2id 密码哈希、HTTPS 自签证书 + 证书指纹固定、离线歌曲 AES-256-CTR 加密、密钥存 Android Keystore |
| 🪶 | **轻得不像话** | 镜像 151 MB，空闲内存约 18 MiB，空闲 CPU ≈ 0.01%，无 CGO、无外部数据库、非 root 只读根文件系统 |

---

## 🧊 核心特色：三层存储，让机械盘一直睡

```mermaid
flowchart LR
    A["📱 手机本地<br/>离线下载 · AES-256-CTR 加密"] -->|"没下载过"| B["💽 NAS 固态盘 /data<br/>热缓存 hotcache · 转码缓存 · 索引"]
    B -->|"没听过 · 没预取"| C["🗄 NAS 机械盘 /music*<br/>只读挂载 · 平时休眠"]
```

* **① 手机本地**：在 App 里把歌曲 / 专辑 / 文件夹下载到手机，播放完全走本地加密文件，飞行模式也能听；默认仅 Wi-Fi 下载。
* **② NAS 固态盘**：任何一首歌第一次被播放（网页或 App），服务端把源文件（或它的转码结果）原子复制到 `/data/hotcache`。之后无论从哪台设备再播，都只读固态盘。
* **③ 预取**：在网页「设置 › 固态热缓存与预取」或 App「音乐库与缓存设置」里一键预取「我的收藏 / 最近播放 / 整个音乐库」，机械盘只集中读一次，然后继续休眠。
* 热缓存受 `HOT_CACHE_MB`（默认 2 GB）约束，满了按 LRU 淘汰到 80%；复制与预取走单独的串行队列，不阻塞播放与浏览。

**什么时候会读机械盘？**

| 时机 | 读 `/music*`？ |
| --- | --- |
| 容器启动 / 重启、空闲待机（无论多久） | **不会**　无定时任务、无文件监听、无轮询 |
| 浏览首页、文件夹、专辑、歌手、风格、搜索 | **不会**　全部来自固态盘上的 SQLite 索引 |
| 看封面、歌词、歌曲信息；修改「音乐库位置」 | **不会**　封面已缓存在 `/data/covers`，改位置只校验路径存在 |
| 点击「扫描音乐库」 | **会**　唯一会遍历目录的操作，管理员手动触发 |
| 第一次播放某首歌 | **会**　只读被点播的那一个文件，同时写入热缓存 |
| 点击「预取」 | **会**　集中读取一次，之后都命中热缓存 |
| 再次播放同一首歌（网页 / App） | **不会**　命中 `/data/hotcache` 或 `/data/transcodes` |
| 播放已下载到手机的歌 | **不会**　连 NAS 都不访问 |

部署时守住三条：`/data` 必须放固态盘；`/music` 保持 `:ro` 只读挂载；不要把 Docker 日志或镜像目录放到机械盘。

<details>
<summary>自己验证机械盘有没有被唤醒（把 <code>sda</code> 换成你的盘）</summary>

```bash
# 1. 看硬盘是否休眠（standby / sleeping 即休眠）
sudo hdparm -C /dev/sda

# 2. 记下磁头加载次数，静置几小时后对比：数值不变 = 从未被唤醒
sudo smartctl -a /dev/sda | grep -E "Load_Cycle_Count|Start_Stop_Count"

# 3. 实时看这块盘有没有读写
iostat -x 1 /dev/sda
```

验证步骤：浏览网页 → 等硬盘休眠 → 观察 1 小时以上，加载次数不应增长；点一首没听过的歌，硬盘被唤醒；等它再次休眠后**再点同一首歌**，应当不再唤醒（热缓存命中）。

</details>

---

## 🖼 界面预览

| 首页（深色） | 正在播放 |
| --- | --- |
| ![首页深色](docs/screenshots/home-dark.png) | ![正在播放](docs/screenshots/now-playing.png) |
| **文件夹（封面自动继承）** | **设置：音乐库位置与固态热缓存** |
| ![文件夹](docs/screenshots/folders.png) | ![设置](docs/screenshots/settings.png) |

| 手机浏览器（响应式） | 网页端登录页 |
| --- | --- |
| <img src="docs/screenshots/mobile.png" width="300" alt="手机浏览器中的 Lyra"> | <img src="docs/screenshots/login.png" width="300" alt="登录页"> |

---

## 🚀 快速开始（飞牛 fnOS）

### 1. 准备两个目录

```text
固态盘：/vol1/1000/docker/lyra/data   →  容器 /data（数据库、封面、转码、热缓存、证书）
机械盘：/vol1/1000/音乐               →  容器 /music（只读）
机械盘：/vol1/1000/音乐2（可选）       →  容器 /music2（只读），之后在设置里添加
```

### 2. 导入镜像

到 [Releases](https://github.com/kagurazakasenne/lyra-music/releases/latest) 下载 `lyra-1.2.0-amd64.tar.gz`：

```bash
docker load -i lyra-1.2.0-amd64.tar.gz
docker images | grep lyra        # 应看到 lyra:1.2.0
```

也可以在飞牛网页端 **Docker → 镜像 → 导入**。想从源码构建则直接执行 `docker compose up -d --build`。

### 3. 启动

把仓库里的 [`docker-compose.yml`](docker-compose.yml) 路径改成你的真实路径（或在飞牛 **Docker → Compose → 新建项目**里粘贴），然后：

```bash
docker compose -f docker-compose.yml up -d
```

| 端口 | 用途 |
| --- | --- |
| `8686 → 8080` | 网页端（HTTP，局域网） |
| `8443 → 8443` | 手机 App（HTTPS，自签证书 + 指纹固定） |

### 4. 首次使用

1. 浏览器打开 `http://<NAS-IP>:8686`，按引导创建管理员（密码至少 10 位）。
2. 进入 **设置 › 音乐库位置**，确认 `/music`（有 `/music2` 就点「选择」加入），点 **保存并扫描**。
3. 扫描完成后即可按文件夹、歌曲、歌手、专辑、风格浏览与播放；左下角头像里可管理家庭成员。
4. 想更安静：到 **设置 › 固态热缓存与预取** 调容量、点预取；手机装 App 后填 `NAS-IP`、端口 `8443` 登录。

> 放在反向代理 / FN Connect 后面时把 `TRUST_PROXY` 设为 `true`，`COOKIE_SECURE` 保持 `auto`。手机 App 请直连 NAS 的 `8443`。

---

## 📱 Android App

安装包在 [Releases](https://github.com/kagurazakasenne/lyra-music/releases/latest)（`lyra-1.2.0-android.apk`，约 4.6 MB，已签名，支持 Android 10+）。

**登录**

1. 地址填 NAS 的局域网 IP（也可直接粘贴 `https://192.168.1.10:8443`），端口默认 `8443`，输入用户名密码。
2. 首次连接弹出「信任这台服务器？」，显示 **SHA-256 证书指纹**；与网页「设置 › 加密连接」中的指纹核对一致后点「信任并登录」。
3. 之后 App 只接受这张证书；若 NAS 换了证书（例如清空 `/data/tls`），会提示「服务器证书已变更」，需要重新确认。

**功能**

* **浏览**：首页（问候、统计、漫游、收藏的专辑与文件夹紧凑横条、最近播放、我的收藏、最近专辑）、资料库（歌曲 / 专辑 / 歌手 / 风格 / 文件夹）、搜索。
* **收藏**：点红心、专辑页「收藏整张专辑」、文件夹页「收藏整个文件夹」时弹出「收藏到分类」，选一个收藏夹即完成（不选就进「默认收藏夹」）；「我的 › 我的收藏」里按分类（全部 / 默认收藏夹 / 自建分类）筛选，新建、重命名、删除分类，歌曲 / 专辑 / 文件夹都可一键「移动到分类」。
* **播放**：迷你播放条 + 全屏正在播放（大封面、拖动进度、随机 / 循环 / 单曲循环、LRC 同步歌词、歌曲信息含当前音源与 NAS 存储位置、播放队列）；Media3 前台服务，后台 / 锁屏继续播放，通知栏可控。
* **离线下载**：播放页下载单曲，专辑 / 文件夹页下载整张 / 整个文件夹，「我的 › 离线下载」里一键下载收藏 / 最近播放；已下载歌曲自动优先本地播放。
* **设置**：「我的 › 音乐库与缓存设置」——管理员可增删音乐库目录并扫描，所有人可开关热缓存、调容量、看用量、触发预取；另有「仅 Wi-Fi 下载」与浅色 / 深色 / 跟随系统主题。

**加密**

| 环节 | 做法 |
| --- | --- |
| 传输 | 只走 HTTPS（TLS 1.2+，ECDHE + AEAD），拒绝明文连接 |
| 身份校验 | 证书指纹固定，防止局域网中间人 |
| 登录态 | 会话 Cookie 用 AES-256-GCM 加密保存，主密钥在 Android Keystore（别名 `lyra_vault`） |
| 离线文件 | `LYRA \| 版本 \| IV \| AES-256-CTR 密文`，数据密钥每台设备随机生成并由 Keystore 主密钥保护；CTR 支持任意偏移解密，拖动进度无需解密整个文件 |
| 其它 | `allowBackup=false`，不申请存储 / 定位 / 通讯录等多余权限 |

---

## 🗄 音乐库位置、热缓存与预取

**音乐库位置**（网页「设置 › 音乐库位置」/ App「音乐库与缓存设置」，仅管理员）

* 最多 **8 个**音乐目录，自动识别容器内已挂载的卷（只 `stat` 不 `readdir`，不会唤醒机械盘），也可手动填容器路径与显示名称。
* 保存后点「扫描音乐库」即生效，**无需重建容器**。新增目录只需在 compose 里加一行 `- /vol1/1000/音乐2:/music2:ro` 并 `docker compose up -d`。
* 只有一个音乐库时文件夹页直接显示其内容；两个及以上时每个音乐库成为顶层的一个文件夹，同名目录互不冲突。
* 数据目录 `/data` 及其子目录不会出现在候选里，也不能被设为音乐库；路径必须真实存在、不能相互包含、不能是系统保留路径。

**固态热缓存与预取**

* 入口：网页「设置 › 固态热缓存与预取」/ App「音乐库与缓存设置」。
* 预取范围：`favorites`（我的收藏）、`recent`（最近播放）、`all`（整个音乐库，仅管理员）；页面实时显示总数 / 完成 / 失败 / 排队。
* 容量 `HOT_CACHE_MB` 默认 2048，可设 64 – 65536；调小立即按新上限淘汰，关闭开关会清空热缓存并停止写入。缓存文件名包含源文件修改时间与大小，重新扫描替换文件后旧缓存自动失效。

---

## ❤️ 收藏夹与分类

* **三种收藏**：歌曲（列表 / 播放页的红心）、整张专辑（专辑页「收藏整张专辑」）、整个文件夹（文件夹页「收藏整个文件夹」，音乐库根目录除外）。
* **收藏即归类**：点红心或收藏整张专辑 / 文件夹时会弹出「收藏到分类」，列出「默认收藏夹」和你的自建分类——点哪一项就收藏进哪一项（服务端一次请求同时完成收藏和归类）；也可以在弹窗里输入名称「新建并收藏」。不选分类（点底部「收藏到默认收藏夹」、按 Esc 或直接关闭弹窗）就放进默认收藏夹。
* **默认收藏夹**：每个账号自带一个「默认收藏夹」，所有没指定分类的收藏都归它管；它不能重命名或删除，所有客户端都把它排在分类列表第一位（接口里 `id = 0`、`is_default = true`）。
* **个人分类**：在「我的主页」（网页左下角头像 / App 底部「我的」）也可新建分类（每人最多 50 个，名称 1–24 个字符，不区分大小写去重，不能与默认收藏夹同名），可随时重命名、删除；删除分类不会删掉收藏，里面的内容只会回到「默认收藏夹」。
* **再整理**：每首歌 / 专辑 / 文件夹右侧的「移动到分类…」（App 为标签按钮）可随时改分类或移回默认收藏夹；只收藏了其中几首歌的专辑也能直接归入分类，会自动升级为整张专辑收藏。
* **首页展示**：网页与 App 首页用一条紧凑的横向卡片条展示收藏的专辑与文件夹（封面 + 名称 + 歌手 / 歌曲数 + 类型角标），点一下直接进入详情页；完整列表与分类管理在「我的主页 › 我的收藏」，收藏的专辑 / 文件夹卡片下方会标出所属收藏夹。
* **数据隔离**：分类与收藏按账号隔离，管理员与成员互不可见；升级后旧数据库自动迁移，原有收藏（以及未分类项）自动归入默认收藏夹。

---

## ⚙️ 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `TZ` | `Asia/Shanghai` | 时区 |
| `PORT` | `8080` | 容器内 HTTP 端口（网页端） |
| `TLS_PORT` | `8443` | 容器内 HTTPS 端口（手机 App） |
| `DATA_DIR` | `/data` | 数据目录（数据库、封面、转码、热缓存、TLS 证书），必须放固态盘 |
| `MUSIC_DIR` | `/music` | 默认音乐目录（只读）；更多目录在设置里添加 |
| `MUSIC_DISPLAY_ROOT` | `/music` | 歌曲信息里显示的绝对路径前缀 |
| `COVER_SIZE` | `640` | 封面缓存边长（像素） |
| `TRANSCODE_CACHE_MB` | `2048` | 转码缓存上限（MB），超出按 LRU 清理 |
| `HOT_CACHE_MB` | `2048` | 固态热缓存默认上限（MB，64 – 65536），之后可在设置里调整或关闭 |
| `SESSION_TTL_DAYS` | `30` | 登录会话有效期（天） |
| `COOKIE_SECURE` | `auto` | `auto` / `true` / `false` |
| `TRUST_PROXY` | `false` | 位于反向代理之后时设为 `true` |
| `ARGON_MEMORY_MIB` / `ARGON_TIME` / `ARGON_THREADS` | `64` / `3` / `4` | Argon2id 参数（OWASP 推荐档） |
| `GOMEMLIMIT` | `128MiB` | Go 运行时软内存上限 |
| `LYRA_VERSION` | `1.2.0` | 版本号（显示在 `/api/health`） |

---

## 📊 实测与验证

在 Kali 虚拟机（Docker，`--memory 384m --cpus 1.5 --read-only --cap-drop ALL`）上用 10 首多格式样本实测：

| 指标 | 数值 |
| --- | --- |
| 镜像体积 | **151 MB**（压缩后 56.5 MB，其中 FFmpeg 约 70 MB） |
| 空闲内存 | **18–20 MiB**，空闲 CPU ≈ 0.01% |
| 扫描 10 首（含 ffprobe、封面提取压缩） | ≈ 0.8 s |
| 后端端到端测试 | **300 项全部通过**（多音乐库、TLS、热缓存与预取、默认收藏夹 / 收藏即归类 / 分类管理与整专辑 / 文件夹收藏等） |
| 后端单元测试 / `go vet` | 全部通过 |
| Android 单元测试 | **16 / 16 通过**（AES-CTR 定位、LRC 解析、地址解析、指纹计算、收藏分类校验、默认收藏夹与序列化） |
| Android Lint | **0 error** |
| 发布 APK | **4.6 MB**（R8 压缩 + 资源裁剪，v2 签名校验通过） |

**格式支持**

| 类别 | 格式 | 播放方式 |
| --- | --- | --- |
| 原生直读（支持 Range 拖动） | MP3、FLAC、M4A / MP4、OGG Vorbis、Opus、WAV | 零转码，CPU 几乎为 0 |
| 无损 / 高解析 → FLAC | ALAC、AIFF、APE、WavPack、TTA、TAK、WMA Lossless、DSD（DSF / DFF） | 首次播放转码并缓存 |
| 有损 → MP3 192k | WMA、AAC（ADTS）、AC-3、DTS、Musepack、MKA 等 | 首次播放转码并缓存 |

> 可识别扩展名：`mp3 flac m4a mp4 m4b aac ogg oga opus wav wave aiff aif aifc ape wv wma asf dsf dff mka mpc tta tak spx ac3 dts m2a mp2`。

---

## 🛠 开发与自构建

```bash
# 后端（Go 1.26+，PATH 中需要 ffmpeg / ffprobe）
DATA_DIR=./data MUSIC_DIR=/path/to/music go run ./cmd/lyra

# 前端（Vite 开发服务器，/api 代理到 8080）
cd web && npm install && npm run dev

# 重新生成内嵌前端：npm run build 后把 web/dist 复制到 internal/web/dist
```

```bash
go vet ./... && go test ./...          # 后端单元测试
sudo bash scripts/e2e.sh               # 端到端测试：现场生成样本库 + 生产级加固参数启动容器 + 300 项断言

cd android                             # Android：JDK 21 + SDK 35（platforms;android-35、build-tools;35.0.0）
echo "sdk.dir=/你的/Android/Sdk" > local.properties
./gradlew :app:assembleDebug           # 调试包（applicationId 带 .debug 后缀）
./gradlew :app:testDebugUnitTest       # 16 项单元测试
./gradlew :app:lintDebug               # Android Lint
```

> 仓库**不包含**发布签名密钥（`android/keystore/` 已加入 `.gitignore`）。自行构建发布包时，请在该目录放置你自己的 `keystore.properties` 与 `.jks`；没有密钥时 `assembleRelease` 生成的是未签名包。

**目录结构**

```text
├── cmd/lyra/main.go          入口：配置、存储、HTTP + HTTPS 服务、优雅退出
├── internal/
│   ├── api/                  路由、中间件（安全头 / CSRF / 会话 / TLS）、资源与设置处理器
│   ├── auth/                 Argon2id、会话令牌、登录限流
│   ├── config/               环境变量配置
│   ├── library/              扫描器、ffprobe、封面缓存、按需转码、多音乐库、固态热缓存
│   ├── model/ store/         数据模型与 SQLite 访问层
│   └── web/                  嵌入的前端静态资源
├── web/                      React 19 + TypeScript + Vite 前端
├── android/                  Kotlin + Jetpack Compose（core / player / ui）
├── scripts/                  e2e.sh + e2e.py（300 项端到端断言）
├── docs/                     使用说明 PDF、manual.html、界面截图
├── Dockerfile                node → go → alpine 三阶段构建
└── docker-compose.yml        飞牛 fnOS 部署文件
```

---

## 🔒 安全设计

| 项目 | 做法 |
| --- | --- |
| 密码 | Argon2id（64 MiB / 3 轮 / 4 线程，16 字节随机盐），10–128 字符 |
| 会话 | 256 位随机令牌，`HttpOnly + SameSite=Strict` Cookie，服务端只存 SHA-256 摘要，改密 / 登出立即吊销 |
| 防爆破 / CSRF | 同一用户名 15 分钟失败 8 次返回 429；非 GET 请求必须带 `X-Requested-With: lyra` |
| 响应头 | CSP（仅同源脚本）、`nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy`，HTTPS 下加 HSTS |
| 传输 | 首次启动自动生成 ECDSA P-256 自签证书（含 NAS 主机名与 IP），TLS 1.2+ 仅 ECDHE + AEAD；指纹见 `/api/health` 与「设置 › 加密连接」 |
| 容器 | 非 root（uid 1000）、根文件系统只读、`cap_drop: ALL`、`no-new-privileges`、`pids_limit: 256` |

> 忘记管理员密码：停止容器，删除 `/data/lyra.db*` 后重启，会回到首次设置并重新扫描（收藏与账号清空，音乐文件不受影响；保留 `/data/tls` 则 App 无需重新信任）。

---

## ❓ 常见问题

**Q：App 提示「服务器证书已变更」或「无法验证服务器身份」？**
A：App 只信任你首次确认过的证书。清空过 `/data/tls` 或换了 NAS 会生成新证书；请与网页「设置 › 加密连接」中的指纹逐段核对后再信任。

**Q：App 登录超时 / 连不上？**
A：地址填 NAS 局域网 IP、端口填 `8443`（不是 `8686`），确认 NAS 防火墙放行 `8443/tcp` 且 compose 映射了 `8443:8443`。

**Q：手机断网还能听吗？**
A：已下载到手机的离线歌曲可以，播放页会显示「离线缓存」；未下载的歌曲需要连回同一局域网。

**Q：热缓存会塞满固态盘吗？**
A：不会。写入量受 `HOT_CACHE_MB`（默认 2 GB）约束，超出按 LRU 淘汰到 80%；转码缓存另有 `TRANSCODE_CACHE_MB` 限制。

**Q：加了第二个音乐目录，文件夹页为什么多了一层？**
A：两个及以上音乐库时，每个音乐库是「文件夹」顶层的一个文件夹（名称为显示名称），避免同名目录混在一起；只有一个时保持扁平。

**Q：扫描后封面不对 / 换目录结构怎么办？**
A：封面按「文件夹图片（`cover.*` / `folder.*` / `front.*` 优先）> 内嵌封面 > 子文件夹继承」挑选；改完重新点「扫描音乐库」即可，扫描是幂等的，会增量更新并清理失效条目。

**Q：怎么备份？**
A：备份 `/data/lyra.db`（账号、收藏、播放记录、索引、音乐库设置）和 `/data/tls/`（证书）；封面、转码、热缓存可随时重建。

**Q：WMA / APE / DSD 播放时 CPU 会高一些？**
A：这些格式浏览器与手机无法直接解码，首次播放会调用 FFmpeg 转码（无损 → FLAC，有损 → MP3 192k），只转一次并缓存，之后直接读缓存。

---

## 📄 文档与许可

* [docs/Lyra-使用说明.pdf](docs/Lyra-使用说明.pdf) — 12 页图文使用说明（界面导览、手机 App、机械盘休眠验证、安全、速查卡）
* 源码：[github.com/kagurazakasenne/lyra-music](https://github.com/kagurazakasenne/lyra-music) · 问题与建议：欢迎提 Issue
* 使用 [MIT License](LICENSE) 开源

**关键词**：NAS 音乐服务器 · 飞牛 fnOS · fnOS Docker · 群晖 Music 替代 · Navidrome 替代 · 机械盘休眠 · 固态热缓存 · 私有云音乐 · Android 音乐 App · 加密离线播放
