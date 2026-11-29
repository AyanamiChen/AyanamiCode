# NOTICE · 第三方组件与许可 / Third-Party Components

本仓库的**自有代码**以 MIT 发布。但它构建出的 APK **打包分发了大量第三方组件**，
这些组件各自保留原有许可。下面列出主要来源；完整许可文本以各上游项目为准。

The code in this repository is MIT-licensed. The APK it produces **redistributes many
third-party components**, each retaining its own license. The list below covers the main
ones; the authoritative license texts live upstream.

---

## 1. 不随仓库提供 / Not shipped in this repository

| 组件 | 来源 | 许可 | 说明 |
|---|---|---|---|
| **CodeBuddy Code CLI** | 腾讯 / Tencent（官方 npm 源） | **专有，闭源** | 构建时由 `tools/build_payload.py` 从 npm 下载并安装到 payload 内。**仓库不包含其代码**。使用者须自行遵守腾讯的服务条款。本项目与腾讯无隶属关系。 |

> 换句话说：clone 这个仓库不会得到任何腾讯的代码；只有你自己跑构建脚本、
> 从官方源下载之后，APK 里才会有 CLI。分发这种 APK 属于你自己的行为，请先确认合规。

## 2. bionic 运行时（`payload.zip`）

由 `tools/build_payload.py` 从 Termux 官方镜像组装：

| 组件 | 许可 |
|---|---|
| Termux bootstrap（`bash`、`coreutils`、`findutils`、`sed`、`grep`、`gawk`、`tar`、`xz-utils`、`zstd`、`diffutils`、`procps`、`psmisc`、`patch`、`unzip`、`less`、`nano`、`curl`、`openssl`、`ca-certificates`、`apt`、`dpkg` 等） | 各软件包自身许可，以 **GPL 系** 为主（GPL-2.0 / GPL-3.0 / LGPL），少数 MIT / BSD / Apache-2.0 |
| `termux-exec` | 见 Termux 上游 |
| **Node.js** 24.22.3 | MIT（含 OpenSSL、V8、libuv 等第三方许可，见 Node 的 `LICENSE`） |
| **npm** 12 | Artistic-2.0 |
| **Git** 2.56.1 | GPL-2.0 |
| **ripgrep** 16 | MIT / Unlicense（双许可） |
| `libicu`、`libsqlite`、`c-ares`、`libexpat` | Unicode / Public Domain、Public Domain、MIT、MIT |

## 3. Debian 运行时（`rootfs.zip` + `proot/`）

由 `tools/build_debian_payload.py` 从 Ubuntu 官方镜像与 Termux 组装：

| 组件 | 来源 | 许可 |
|---|---|---|
| Ubuntu base 24.04（arm64） | Canonical | 各类开源许可（GPL、LGPL、MIT、BSD、Apache 等），以各包为准 |
| glibc 版 **Node.js** 24.11.1 | nodejs.org / npmmirror | MIT |
| **proot** | termux/proot | GPL-2.0 |
| **libtalloc** | Samba / talloc | LGPL-3.0 |
| **libandroid-shmem** | Termux | 见上游仓库 |

## 4. 应用本体

| 组件 | 许可 |
|---|---|
| 本项目 Java / Kotlin / XML 源码 | MIT |
| AndroidX / 系统 API | Apache-2.0 / Android SDK 条款 |
| 图标与开屏图（`ic_launcher*`、`ic_splash`、`ic_mark`） | 本项目原创，随 MIT 发布 |

---

## 商标 / Trademarks

"CodeBuddy"、"腾讯" 等名称与标识归其各自权利人所有，本项目仅作描述性使用。
"Termux"、"Ubuntu"、"Android" 同理。

CodeBuddy, Tencent, Termux, Ubuntu and Android are trademarks of their respective owners.
This project uses these names descriptively only and is **not affiliated with, endorsed by,
or sponsored by** any of them.

## 如果你要再分发

- 打包/分发包含 GPL 组件的 APK 时，需要一并提供对应组件的源码或书面报价（GPL 义务）。
  最省事的做法是**只分发构建脚本**，让使用者自己在本地跑一遍。
- CLI 本体是闭源专有软件，其再分发权限由腾讯的条款决定，不由本仓库的 MIT 授权覆盖。
