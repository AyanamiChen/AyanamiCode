<div align="center">

<img src="docs/icon.png" width="140" alt="AyanamiCode" />

<h1>AyanamiCode</h1>

<p>
<b>CodeBuddy For Android</b><br/>
把 <b>CodeBuddy Code CLI</b> 连同一整套真实可用的 Linux 用户态打包进 Android APK，<br/>
在本机跑 <code>codebuddy --serve</code>，界面直接复用官方 Web UI（不重写 UI）。
</p>

<!-- 语言标签：点一下跳到对应语言 -->
<p>
<a href="#中文"><kbd><b>　中文　</b></kbd></a>
&nbsp;
<a href="#english"><kbd>　English　</kbd></a>
</p>

</div>

[![Release](https://img.shields.io/github/v/release/AyanamiChen/AyanamiCode?label=download&color=blue)](https://github.com/AyanamiChen/AyanamiCode/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%2024%2B%20arm64-3ddc84)](https://github.com/AyanamiChen/AyanamiCode/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-lightgrey)](#许可--license)

> 下载：[Releases](https://github.com/AyanamiChen/AyanamiCode/releases/latest) → `AyanamiCode-1.1.0.apk`（约 234 MB）

---

## 中文

### 这是什么

一台安卓手机，装一个 APK，就能在本地跑完整的 CodeBuddy Agent：能读文件、改代码、
执行 shell、跑 `git`、`npm install`、`rg` 搜索，全程不需要 root、不需要装 Termux、
不需要电脑、不需要连服务器。

关键取舍：**界面不重写**。CodeBuddy 自带的 Web UI 已经足够好，本应用只做三件事——
提供进程、提供工具链、提供 WebView 外壳。

| | |
|---|---|
| 包名 | `com.cbuddy` |
| 版本 | 1.1.0（versionCode 2） |
| 系统 | Android 7.0+（minSdk 24），仅 arm64-v8a |
| 体积 | APK 234 MB，安装后约 600 MB～950 MB |
| 权限 | 网络、存储（工作目录）、前台服务通知 |
| 不需要 | root / Termux / proot-distro / 电脑 |

### 安装

1. 下载 Release 里的 APK，允许"未知来源"安装。
2. 打开进入**固定首页**（不会自动启动），首页显示：运行状态与启动按钮、工作目录、
   运行时选择、系统信息（机型 / ABI / 核数 / 内存 / 存储 / node·git·rg 版本）、
   最近用过的目录（最多 8 条，点一下即用）。
3. 点「启动 CodeBuddy」。首次会申请存储权限，然后展开运行环境，启动页显示**真实字节进度**：
   - bionic 通道：约 435 MB / 1 万多个文件，40–90 秒
   - Debian 通道：再多约 278 MB，多花 30–60 秒
4. 展开完自动拉起服务并进入界面。登录选「账户登录 → 国际站点」，跳 `codebuddy.ai` 完成。
5. 之后每次启动 2–5 秒进界面；返回键回首页，服务继续在后台跑（前台服务保活）。

> 工作目录默认 `/sdcard/CodeBuddy`，Agent 改的文件在这里，文件管理器直接可见。
> **不要**选 `/sdcard/Android/data`——Android 11+ 不允许任何应用列举该目录。

### 两套运行时

首页可切换，区别只在 **node 跑在哪**：

| | 内置 bionic | Debian (proot) |
|---|---|---|
| node | Termux 版 24.22.3（bionic 原生编译） | Ubuntu 24.04 里的 glibc 版 24.11.1 |
| 启动 | 2–5 秒 | 多 3–10 秒 |
| 磁盘 | 435 MB | +278 MB |
| glibc 原生插件（如 craft anything） | 装不上，`dlopen` 失败 | **可用**，有完整 glibc + `apt` |
| 终端面板（node-pty） | 降级到 `child_process` | 完整可用 |

Debian 通道就是 `proot` + Ubuntu base rootfs：

```
proot --link2symlink -0 -r files/debian/rootfs -w /workspace
      -b /dev -b /proc -b /sys
      -b <工作目录>:/workspace -b /sdcard:/sdcard
      -b files/usr/opt/codebuddy:/opt/codebuddy
      /usr/bin/env -i HOME=/root PATH=... TMPDIR=/tmp \
      /opt/node/bin/node /opt/codebuddy/bin/codebuddy --serve ...
```

两个必须设置的宿主环境变量（漏了就起不来）：

- `PROOT_TMP_DIR` — proot 是**宿主进程**，临时文件默认落宿主 `/tmp`，Android 上不存在且不可写
- `PROOT_NO_SECCOMP=1` — 部分内核禁 seccomp 加速，关掉退回纯 ptrace

### 工具链里到底有什么

裸 Android 只有 toybox（半残的 `sh`/`grep`），Agent 的 Bash 工具会残废。
本应用内置 **Termux 完整 userland**（bionic 原生编译，不是 proot）：

| 类别 | 内容 |
|---|---|
| Shell | `bash` 5.3、`dash`、`termux-exec`（自动改写 `#!/usr/bin/env`） |
| 基础 | `coreutils`、`findutils`、`sed`、`grep`、`gawk`、`tar`、`gzip`/`xz`/`bzip2`/`zstd`、`diffutils`、`procps`、`psmisc`、`patch`、`unzip`、`less`、`nano` |
| 网络 | `curl`、`openssl`、`ca-certificates`、`inetutils` |
| 开发 | `node` 24.22.3 + `npm` 12、`git` 2.56、`ripgrep` 16 |
| 包管理 | `apt` + `dpkg`（Termux 镜像，可自行 `apt install python ffmpeg`） |

### 实现要点

1. **前缀等长替换** — Termux 二进制的 `DT_RUNPATH`、shebang、脚本硬编码路径都是
   `/data/data/com.termux/files`。打包时按字节替换成 `/data/data/com.cbuddy/files`，
   两者都是 **27 字节**（所以包名必须 10 字符），不用改 ELF 结构、不用 relink。
2. **targetSdk = 28** — Android 10 起禁止 `targetSdk >= 29` 的应用执行自身数据目录里的文件（W^X），
   而 userland 就装在 `files/usr`。Termux 也是靠这个绕开的。
3. **zip 不表达软链、权限、空目录** — `META/symlinks.tsv` + `META/exec.list` 记录，
   解压后 `Os.symlink` / `Os.chmod` 还原；空目录（`/tmp` `/dev` `/proc` `/sys`）由
   `DebianInstaller.ensureDirs()` 补齐，否则 proot 的 bind 目标不存在、node 没有可写 `/tmp`。
4. **`noCompress += "zip"`** — payload 以 stored 方式进 APK，可用 `AssetFileDescriptor.getLength()`
   读总长度做真实字节进度。
5. **前台服务保活** — node 由 `RuntimeService` 持有，`START_STICKY`，`ensureStarted()` 幂等。
6. **运行时自检** — Debian 通道启动前先核对 `proot`、`/usr/bin/env`、`/lib/ld-linux-aarch64.so.1`、
   `/opt/node/bin/node`、`/usr/bin/bash` 是否存在且可执行。软链建不出来时（个别机型/文件系统），
   文件退化成实体副本、目录退化成 `-b /usr/lib:/lib` 这样的 guest 内 bind，
   缺件直接在启动页列出来，而不是让 proot 抛一句含糊的 `ENOENT`。
7. **proot 的 loader** — Termux 版 proot 执行动态链接的 guest 程序时，要先 exec 它自己的
   `loader`，而路径在二进制里写死成 `/data/data/com.termux/files/usr/libexec/proot/loader`。
   我们把 `libexec/proot/loader` 一起打进 APK，启动时用 `PROOT_LOADER` 指到
   `files/usr/libexec/proot/loader`。缺了它就是 `proot error: execve("/usr/bin/env"):
   No such file or directory`——文件明明在、权限也对，但 proot 找不到自己的 loader。
8. **`exec.list` 的路径基准** — `META/exec.list` / `symlinks.tsv` 里的路径一律相对 **rootfs 根**。
   node 的 tarball 解到 `rootfs/opt/node`，早期脚本按 `opt/node` 相对路径记成了 `bin/node`，
   安装端按 rootfs 根 chmod 就全部落空，`/opt/node/bin/node` 一直是 0644，proot 起 node 时
   报「无执行位」。现在打包脚本带 `meta_prefix`，安装端还额外强制补一遍关键可执行位。

### 自己构建

```bash
# 1) bionic 运行时（Termux bootstrap + node/git/ripgrep + CLI，打前缀补丁）
python tools/build_payload.py
#    -> app/src/main/assets/payload.zip     148.7 MB / 10149 条目

# 2) Debian 运行时（Ubuntu base 24.04 arm64 + glibc node + proot）
python tools/build_debian_payload.py
#    -> app/src/main/assets/rootfs.zip       84.6 MB / 7237 条目
#    -> app/src/main/assets/proot/{proot,libtalloc.so.2,libandroid-shmem.so}

# 3) 签名（仓库不含 keystore，自己生成一个）
keytool -genkeypair -keystore cbuddy-release.jks -alias cbuddy \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass cbuddy123 -keypass cbuddy123 -dname "CN=CodeBuddy Mobile"

# 4) 编译
export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assembleRelease
#    -> app/build/outputs/apk/release/app-release.apk
```

签名参数可用根目录 `keystore.properties` 覆盖：
`storeFile` / `storePassword` / `keyAlias` / `keyPassword`。

> 仓库**不含** `payload.zip` / `rootfs.zip` / APK / keystore（体积与安全原因），
> 克隆后必须先跑第 1、2 步才能构建。

### 目录结构

```
app/src/main/java/com/cbuddy/mobile/
  MainActivity.java     首页 / 启动页 / WebView 外壳 / OAuth 跳转 / 开屏动画
  PayloadInstaller.java payload.zip 解压、软链、权限
  DebianInstaller.java  rootfs.zip 解压、软链、权限、补空目录、铺 proot、运行时自检
  Runtime.java          node 生命周期（bionic / proot 双通道）、端口探测、日志
  RuntimeService.java   前台服务保活
  Prefs.java            工作目录 + 运行时选择 + 最近记录
  Storage.java          存储权限与默认目录
  SystemInfo.java       机型 / 内存 / 存储 / 运行时版本
  DirPicker.java        目录选择器（真实路径，不走 SAF）
  RingView.java         启动页圆环
  Env.java              路径与环境变量
tools/build_payload.py         bionic payload 生成
tools/build_debian_payload.py  Debian rootfs + proot 生成
```

### 已知限制

- **APK 大**（234 MB）：两套运行时全内置，换来装完即用、不依赖网络。
- **bionic 通道没有 node-pty**（glibc 预编译，`dlopen` 失败），终端面板降级；要完整终端用 Debian 通道。
- **vendor/ripgrep 的 native 模块**同理（glibc），会退回 JS 实现或 `PATH` 里的 `rg`。
- **自动更新已关闭**（`DISABLE_AUTOUPDATER=1`）：内置 updater 会下 glibc 二进制，Android 上不可用。
  升级 CLI 需重新打包。
- 仅 **arm64-v8a**。
- **Debian 通道**早期版本在真机上会卡在「启动 CodeBuddy 服务」，proot 报
  `execve("/usr/bin/env"): No such file or directory`——那是 rootfs 里的软链/解释器没还原好。
  现在解压逻辑带自检与兜底修复，`DebianInstaller.VERSION` 升到了 4，升级 APK 后首次启动会
  自动重装 Debian 运行时；仍然失败的话，启动页会直接列出缺哪个文件。

### 排查

失败时启动页会把原因和最后十几行日志贴在界面上（Debian 通道还会附一份运行时自检）。

| 现象 | 原因 |
|---|---|
| `服务进程已退出（code 127/126）` | 可执行位或软链没还原 |
| `proot error: execve("/usr/bin/env"): No such file or directory` | rootfs 软链没还原 / 装的是老运行时，回首页重装（VERSION 已升到 3） |
| 自检报 `opt/node/bin/node 无执行位` | `exec.list` 路径前缀错了，重装运行时（VERSION 3 已修） |
| 自检全 ok 但 proot 仍报 `execve(...): No such file or directory` | 缺 proot 的 loader，或 `PROOT_LOADER` 没指对（VERSION 4 已修） |
| `CANNOT LINK EXECUTABLE ... com.termux` | payload 没打前缀补丁，重跑 `build_payload.py` |
| `启动超时（180 秒）` | node 起不来，多半 `usr/lib` 缺 `libicu`/`libc++` |
| `proot error: can't chdir to '/proc'` | rootfs 空目录丢了，检查 `ensureDirs()` |
| `proot warning: ptrace/seccomp` | 没设 `PROOT_NO_SECCOMP=1` |
| 界面白屏但服务已就绪 | WebView 限制，确认 `usesCleartextTraffic` 与 targetSdk 28 |

完整日志：`adb logcat -s CodeBuddyMobile`。

### 许可 / License

本项目代码以 **MIT** 发布。但它**打包分发了第三方组件**，各自许可见
[NOTICE.md](NOTICE.md)：Termux 软件包（GPL 等）、Node.js（MIT）、Git（GPL-2.0）、
Ubuntu base（各类开源许可），以及 **CodeBuddy Code CLI 本体（腾讯，闭源专有）**——
后者不随本仓库提供，构建时从官方 npm 源下载，使用者需自行遵守其服务条款。
本仓库与腾讯无隶属关系，非官方项目。

<p align="right">
<a href="#english"><kbd>　English ↓　</kbd></a>
&nbsp;
<a href="#中文">回到顶部 ↑</a>
</p>

---

## English

<p align="left">
<a href="#中文"><kbd>　中文 ↑　</kbd></a>
&nbsp;
<a href="#english"><kbd><b>　English　</b></kbd></a>
</p>

### What is this

One APK on an Android phone, and you get a full CodeBuddy Agent running locally: it reads
files, edits code, runs shells, executes `git` / `npm install` / `rg` — with **no root, no
Termux, no PC, no remote server**.

The key decision: **don't rewrite the UI**. CodeBuddy's own Web UI is good enough. This app
only provides a process, a toolchain, and a WebView shell.

| | |
|---|---|
| Package | `com.cbuddy` |
| Version | 1.1.0 (versionCode 2) |
| OS | Android 7.0+ (minSdk 24), arm64-v8a only |
| Size | 234 MB APK, ~600 MB–950 MB on disk after install |
| Permissions | network, storage (workspace), foreground-service notification |
| Not required | root / Termux / proot-distro / PC |

### Install

1. Download the APK from [Releases](https://github.com/AyanamiChen/AyanamiCode/releases/latest),
   allow "unknown sources".
2. Open it — you land on a **static home screen** (nothing auto-starts): status + start button,
   workspace, runtime selector, device info (model / ABI / cores / RAM / storage / node·git·rg
   versions), and recently used directories (up to 8, tap to reuse).
3. Tap **Start CodeBuddy**. On first run it asks for storage permission, then unpacks the
   runtime with a **real byte-level progress bar**:
   - bionic channel: ~435 MB / 10k+ files, 40–90 s
   - Debian channel: +278 MB, +30–60 s
4. The service starts automatically and the UI loads. Sign in via
   **account login → international site** (`codebuddy.ai`).
5. Later launches take 2–5 s. Back button returns to home while the service keeps running
   (foreground service).

> Default workspace is `/sdcard/CodeBuddy`, so files the agent touches are visible in any file
> manager. **Never** pick `/sdcard/Android/data` — Android 11+ forbids listing it for any app.

### Two runtimes

Switchable from the home screen. The only difference is **where node runs**:

| | Built-in bionic | Debian (proot) |
|---|---|---|
| node | Termux 24.22.3 (native bionic) | glibc 24.11.1 inside Ubuntu 24.04 |
| Startup | 2–5 s | +3–10 s |
| Disk | 435 MB | +278 MB |
| glibc-native plugins (e.g. craft anything) | fail to `dlopen` | **work**, full glibc + `apt` |
| Terminal panel (node-pty) | falls back to `child_process` | fully functional |

The Debian channel is plain `proot` + Ubuntu base rootfs:

```
proot --link2symlink -0 -r files/debian/rootfs -w /workspace
      -b /dev -b /proc -b /sys
      -b <workspace>:/workspace -b /sdcard:/sdcard
      -b files/usr/opt/codebuddy:/opt/codebuddy
      /usr/bin/env -i HOME=/root PATH=... TMPDIR=/tmp \
      /opt/node/bin/node /opt/codebuddy/bin/codebuddy --serve ...
```

Two host env vars are mandatory, or proot dies immediately:

- `PROOT_TMP_DIR` — proot is a **host** process; its temp files default to host `/tmp`,
  which doesn't exist (and isn't writable) on Android.
- `PROOT_NO_SECCOMP=1` — some Android kernels block the seccomp accelerator; fall back to
  plain ptrace.

### What's in the toolchain

Stock Android only ships toybox (a crippled `sh`/`grep`), which would cripple the agent's
Bash tool. This app bundles the **full Termux userland** (natively compiled against bionic,
not proot): `bash` 5.3, `dash`, `termux-exec`, coreutils/findutils/sed/grep/gawk, tar +
gzip/xz/bzip2/zstd, diffutils, procps, psmisc, patch, unzip, less, nano, curl, openssl,
ca-certificates, `node` 24.22.3 + `npm` 12, `git` 2.56, `ripgrep` 16, plus `apt`/`dpkg`
against Termux mirrors.

### How it works

1. **Equal-length prefix rewrite** — every Termux binary hardcodes `/data/data/com.termux/files`
   in `DT_RUNPATH`, shebangs and scripts. We byte-patch it to `/data/data/com.cbuddy/files`;
   both are exactly **27 bytes** (hence the 10-char package name). No ELF surgery, no relink.
2. **targetSdk = 28** — since Android 10, apps with `targetSdk >= 29` may not execute files
   from their own data dir (W^X), and the userland lives in `files/usr`. Termux does the same.
3. **zip can't express symlinks, modes, or empty dirs** — recorded in `META/symlinks.tsv` and
   `META/exec.list`, restored via `Os.symlink` / `Os.chmod`; missing empty dirs (`/tmp` `/dev`
   `/proc` `/sys`) are recreated by `DebianInstaller.ensureDirs()`, otherwise proot has no bind
   targets and node has no writable `/tmp`.
4. **`noCompress += "zip"`** — payloads are stored uncompressed in the APK so
   `AssetFileDescriptor.getLength()` gives a real total for progress.
5. **Foreground service** — node is owned by `RuntimeService` (`START_STICKY`), and
   `ensureStarted()` is idempotent.
6. **Runtime self-check** — before the Debian channel starts, the app verifies `proot`,
   `/usr/bin/env`, `/lib/ld-linux-aarch64.so.1`, `/opt/node/bin/node` and `/usr/bin/bash` exist
   and are executable. If a symlink can't be created on a given device/filesystem, files fall
   back to real copies and directories to guest-internal binds such as `-b /usr/lib:/lib`, and
   the start screen lists exactly what's missing instead of a vague proot `ENOENT`.

### Build it yourself

```bash
python tools/build_payload.py          # -> assets/payload.zip (148.7 MB, 10149 entries)
python tools/build_debian_payload.py   # -> assets/rootfs.zip (84.6 MB) + assets/proot/

keytool -genkeypair -keystore cbuddy-release.jks -alias cbuddy \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass cbuddy123 -keypass cbuddy123 -dname "CN=CodeBuddy Mobile"

export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assembleRelease         # -> app/build/outputs/apk/release/app-release.apk
```

Signing can be overridden with a root-level `keystore.properties`
(`storeFile` / `storePassword` / `keyAlias` / `keyPassword`).

> The repo intentionally **excludes** `payload.zip`, `rootfs.zip`, APKs and the keystore,
> so a fresh clone must run steps 1–2 before building.

### Known limitations

- **Big APK** (234 MB): both runtimes are bundled so the app works offline right after install.
- **No node-pty on the bionic channel** (prebuilt against glibc, `dlopen` fails) → terminal panel
  degrades; use the Debian channel for a real terminal.
- **`vendor/ripgrep` native module** has the same problem; it falls back to JS or `PATH` `rg`.
- **Auto-update disabled** (`DISABLE_AUTOUPDATER=1`): the built-in updater downloads glibc
  binaries that can't run on Android. Upgrade = rebuild the APK.
- **arm64-v8a only.**
- **Debian channel**: early builds failed on real devices at "start CodeBuddy service" with
  `execve("/usr/bin/env"): No such file or directory` — symlinks / the ELF interpreter inside the
  rootfs weren't restored. A second bug: `META/exec.list` entries from the node tarball were
  recorded relative to `opt/node` instead of the rootfs, so `/opt/node/bin/node` never got its
  exec bit. Unpacking now self-checks, force-chmods the critical binaries and repairs symlinks,
  A third bug: Termux's proot execs its own `loader` before any guest binary, and the path is
  hard-coded to the Termux prefix — so the loader is now bundled and pointed at with
  `PROOT_LOADER`. `DebianInstaller.VERSION` is bumped to 4, so the Debian runtime is re-extracted on the next
  launch after upgrading. If it still fails, the start screen lists the missing file by name.

### License

Code in this repo is **MIT**. It **redistributes third-party components** — see
[NOTICE.md](NOTICE.md) for Termux packages (GPL and others), Node.js (MIT), Git (GPL-2.0),
Ubuntu base (various OSS licenses), and the **CodeBuddy Code CLI itself (Tencent, proprietary,
closed source)**, which is *not* included here and is fetched from the official npm registry at
build time — you must comply with its terms. This is an unofficial project, not affiliated with
Tencent.

<p align="right">
<a href="#中文"><kbd>　中文 ↑　</kbd></a>
&nbsp;
<a href="#english">Back to top ↑</a>
</p>
