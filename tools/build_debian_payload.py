#!/usr/bin/env python3
"""
构建 proot + Ubuntu 运行时（给需要 glibc 的插件用）。

产物：
    app/src/main/assets/rootfs.tar.gz     Ubuntu base 24.04 + node(glibc) + apt 源
    app/src/main/assets/proot/proot       Termux proot 二进制
    app/src/main/assets/proot/*.so        proot 依赖（libtalloc / libandroid-shmem）

rootfs.tar.gz 内部结构：
    rootfs/...            解到 files/debian/rootfs
    META/symlinks.tsv     软链表（Windows 上无法建软链，交给设备端还原）
    META/version

CLI 本体不打进来：运行时用 proot 把 files/usr/opt/codebuddy bind 到 /opt/codebuddy，
省 70MB 重复体积。

用法：python tools/build_debian_payload.py
"""

import gzip
import io
import os
import shutil
import sys
import tarfile
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CACHE = os.path.join(ROOT, "_payload")
BUILD = os.path.join(ROOT, "_build", "debian")
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

UBUNTU_URL = ("https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/"
              "releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz")
NODE_VER = "v24.11.1"
NODE_URL = f"https://npmmirror.com/mirrors/node/{NODE_VER}/node-{NODE_VER}-linux-arm64.tar.xz"
TERMUX_MIRROR = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main"

VERSION = "1"

APT_SOURCES = """\
deb [arch=arm64] http://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/ noble main restricted universe multiverse
deb [arch=arm64] http://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/ noble-updates main restricted universe multiverse
deb [arch=arm64] http://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/ noble-security main restricted universe multiverse
"""

RESOLV = """\
nameserver 223.5.5.5
nameserver 119.29.29.29
nameserver 8.8.8.8
"""


def log(*a):
    print(*a, flush=True)


def download(url, path):
    if os.path.exists(path) and os.path.getsize(path) > 1024:
        log("  cached", os.path.basename(path))
        return path
    os.makedirs(os.path.dirname(path), exist_ok=True)
    log("  downloading", os.path.basename(path), "...")
    tmp = path + ".part"
    with urllib.request.urlopen(url, timeout=300) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f, 1 << 20)
    os.replace(tmp, path)
    return path


def extract_tar(path, dest, strip_prefix="", symlinks=None, execs=None, meta_prefix=""):
    """解压 tar(.gz/.xz)；软链只记录不创建（Windows 上没权限）。

    meta_prefix 是相对 rootfs 的前缀：解到 rootfs 以外的位置（比如 opt/node）时必须给，
    否则 META 里的路径是按 dest 相对的，Java 端按 rootfs 根去 chmod 会全部落空。
    """
    mode = "r:xz" if path.endswith(".xz") else "r:gz"
    count = 0
    with tarfile.open(path, mode) as tf:
        for m in tf:
            rel = m.name
            while rel.startswith("./"):
                rel = rel[2:]
            if strip_prefix:
                if not rel.startswith(strip_prefix):
                    continue
                rel = rel[len(strip_prefix):]
            if not rel:
                continue
            out = os.path.join(dest, rel)
            if m.isdir():
                os.makedirs(out, exist_ok=True)
                continue
            key = (meta_prefix + "/" + rel) if meta_prefix else rel
            if m.issym():
                if symlinks is not None:
                    symlinks.append((key, m.linkname))
                continue
            if m.islnk():
                if symlinks is not None:
                    symlinks.append((key, m.linkname))
                continue
            if not m.isfile():
                continue
            os.makedirs(os.path.dirname(out), exist_ok=True)
            src = tf.extractfile(m)
            if src is None:
                continue
            with open(out, "wb") as f:
                shutil.copyfileobj(src, f, 1 << 20)
            if execs is not None and (m.mode & 0o111):
                execs.add(key)
            count += 1
    return count


def ar_members(path):
    with open(path, "rb") as f:
        if f.read(8) != b"!<arch>\n":
            raise ValueError("not ar: " + path)
        while True:
            hdr = f.read(60)
            if len(hdr) < 60:
                return
            name = hdr[0:16].decode().strip().rstrip("/")
            size = int(hdr[48:58].decode().strip())
            data = f.read(size)
            if size % 2:
                f.read(1)
            yield name, data


def deb_files(deb):
    """返回 {相对路径: bytes}，只取普通文件。"""
    data = None
    for name, blob in ar_members(deb):
        if name.startswith("data.tar"):
            data = blob
            break
    if data is None:
        return {}
    mode = "r:xz" if b"\xfd7zXZ" in data[:8] else "r:gz"
    out = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode=mode) as tf:
        for m in tf:
            if not m.isfile():
                continue
            rel = m.name
            while rel.startswith("./"):
                rel = rel[2:]
            if rel.startswith("data/data/com.termux/files/usr/"):
                rel = rel[len("data/data/com.termux/files/usr/"):]
            src = tf.extractfile(m)
            if src is not None:
                out[rel] = src.read()
    return out


def main():
    os.makedirs(CACHE, exist_ok=True)
    if os.path.isdir(BUILD):
        shutil.rmtree(BUILD)
    rootfs = os.path.join(BUILD, "rootfs")
    os.makedirs(rootfs)

    log("[1/4] Ubuntu base ...")
    ubuntu = download(UBUNTU_URL, os.path.join(CACHE, "ubuntu-base-arm64.tar.gz"))
    symlinks = []
    execs = set()
    n = extract_tar(ubuntu, rootfs, symlinks=symlinks, execs=execs)
    log(f"      {n} files, {len(symlinks)} symlinks")

    log("[2/4] node (glibc, linux-arm64) ...")
    node = download(NODE_URL, os.path.join(CACHE, f"node-{NODE_VER}-linux-arm64.tar.xz"))
    node_dir = os.path.join(rootfs, "opt", "node")
    os.makedirs(node_dir, exist_ok=True)
    n = extract_tar(node, node_dir, strip_prefix=f"node-{NODE_VER}-linux-arm64/", symlinks=symlinks,
                    execs=execs, meta_prefix="opt/node")
    log(f"      {n} files")

    log("[3/4] apt 源 / resolv.conf ...")
    os.makedirs(os.path.join(rootfs, "etc", "apt"), exist_ok=True)
    with open(os.path.join(rootfs, "etc", "apt", "sources.list"), "w", encoding="utf-8", newline="\n") as f:
        f.write(APT_SOURCES)
    with open(os.path.join(rootfs, "etc", "resolv.conf"), "w", encoding="utf-8", newline="\n") as f:
        f.write(RESOLV)
    for d in ("workspace", "root", "tmp", "dev", "proc", "sys", "sdcard"):
        os.makedirs(os.path.join(rootfs, d), exist_ok=True)

    log("[4/4] proot 二进制 ...")
    import json
    index = gzip.open(os.path.join(CACHE, "Packages.gz"), "rt", errors="ignore").read()
    meta = {}
    for block in index.split("\n\n"):
        lines = block.split("\n")
        if not lines or not lines[0].startswith("Package: "):
            continue
        name = lines[0][9:].strip()
        if name in ("proot", "libtalloc", "libandroid-shmem"):
            d = dict(l.split(":", 1) for l in lines if ":" in l)
            meta[name] = d["Filename"].strip()

    proot_out = os.path.join(ASSETS, "proot")
    os.makedirs(proot_out, exist_ok=True)
    # (deb 内路径, 落地文件名)：soname 直接按需要的名字落地，省掉软链
    keep = {
        # Termux 版 proot 靠 loader 才能 exec 动态链接的 guest 程序，缺了就是
        # proot error: execve("/usr/bin/env"): No such file or directory
        "proot": [("bin/proot", "proot"), ("libexec/proot/loader", "loader")],
        "libtalloc": [("lib/libtalloc.so.2.5.0", "libtalloc.so.2")],
        "libandroid-shmem": [("lib/libandroid-shmem.so", "libandroid-shmem.so")],
    }
    for pkg, files in keep.items():
        if pkg not in meta:
            log("  ! missing package", pkg)
            continue
        deb = download(TERMUX_MIRROR + "/" + meta[pkg],
                       os.path.join(CACHE, "debs", os.path.basename(meta[pkg])))
        got = deb_files(deb)
        for src, dest in files:
            if src not in got:
                log("  ! ", pkg, "has no", src, list(got)[:6])
                continue
            with open(os.path.join(proot_out, dest), "wb") as f:
                f.write(got[src])
            log("      ", dest, len(got[src]) // 1024, "KB")

    # 打 zip：rootfs/ + META（zip 能表达任意路径，Java 侧复用已跑通的解压+软链还原）
    log("packing rootfs.zip ...")
    meta_dir = os.path.join(BUILD, "META")
    os.makedirs(meta_dir, exist_ok=True)
    with open(os.path.join(meta_dir, "version"), "w", encoding="utf-8", newline="\n") as f:
        f.write(VERSION + "\n")
    with open(os.path.join(meta_dir, "symlinks.tsv"), "w", encoding="utf-8", newline="\n") as f:
        for link, target in sorted(set(symlinks)):
            f.write(link + "\t" + target + "\n")
    with open(os.path.join(meta_dir, "exec.list"), "w", encoding="utf-8", newline="\n") as f:
        for e in sorted(set(execs)):
            f.write(e + "\n")

    out = os.path.join(ASSETS, "rootfs.zip")
    os.makedirs(ASSETS, exist_ok=True)
    tmp = out + ".part"
    total = 0
    import zipfile
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for base, _d, files in os.walk(BUILD):
            for fn in sorted(files):
                p = os.path.join(base, fn)
                rel = os.path.relpath(p, BUILD).replace("\\", "/")
                z.write(p, rel)
                total += os.path.getsize(p)
    os.replace(tmp, out)
    log(f"      raw {total / 1048576:.1f} MB -> {os.path.getsize(out) / 1048576:.1f} MB")
    log("done:", out)


if __name__ == "__main__":
    main()
