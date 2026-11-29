#!/usr/bin/env python3
"""
Build the on-device runtime payload for CodeBuddy Mobile.

Layout produced (inside payload.zip):
    usr/...            -> Termux prefix tree (bin, lib, etc, share, opt/codebuddy)
    home/...           -> empty home dir placeholder
    META/version       -> payload version string
    META/symlinks.tsv  -> "<link path relative to prefix>\t<target>"
    META/exec.list     -> newline separated prefix-relative paths needing +x

The Termux prefix "/data/data/com.termux/files" is byte-patched to
"/data/data/com.cbuddy/files" (same length, 26 bytes) so every RUNPATH,
shebang and hardcoded path points at our app's private dir.

Usage: python tools/build_payload.py
"""

import gzip
import io
import os
import shutil
import sys
import tarfile
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PAYLOAD_DIR = os.path.join(ROOT, "_payload")
DEB_DIR = os.path.join(PAYLOAD_DIR, "debs")
STAGE = os.path.join(ROOT, "_build", "stage")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "payload.zip")

BOOTSTRAP = os.path.join(PAYLOAD_DIR, "bootstrap-aarch64.zip")
INDEX = os.path.join(PAYLOAD_DIR, "Packages.gz")
CLI_SRC = os.path.join(ROOT, "_pkg", "package")

MIRROR = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main"
OLD_PREFIX = b"/data/data/com.termux/files"
NEW_PREFIX = b"/data/data/com.cbuddy/files"
OLD_BASE = b"/data/data/com.termux"
OLD_PKG = b"com.termux"
NEW_PKG = b"com.cbuddy"
OLD_PKG = b"com.termux"
NEW_PKG = b"com.cbuddy"
NEW_BASE = b"/data/data/com.cbuddy"

ROOTS = ["nodejs-lts", "npm", "git", "ripgrep"]
# alternatives: package -> preferred provider when the dep list offers choices
PREFER = {"nodejs": "nodejs-lts"}


def log(*a):
    print(*a, flush=True)


# ---------------------------------------------------------------- apt index
def load_index(path):
    txt = gzip.open(path, "rt", errors="ignore").read()
    pkgs = {}
    provides = {}
    for block in txt.split("\n\n"):
        d = {}
        for line in block.split("\n"):
            if not line or line[0] in " \t":
                continue
            if ":" in line:
                k, v = line.split(":", 1)
                d[k.strip()] = v.strip()
        name = d.get("Package")
        if not name:
            continue
        pkgs[name] = d
        for p in (d.get("Provides") or "").split(","):
            p = p.split("(")[0].strip()
            if p:
                provides.setdefault(p, name)
    return pkgs, provides


def strip_ver(expr):
    return expr.split("(")[0].strip()


def resolve_plan(pkgs, provides, installed, roots):
    """Return ordered list of package names that must be fetched."""
    plan = []
    seen = set()

    def visit(name, chain):
        name = strip_ver(name)
        if not name:
            return
        if name in seen:
            return
        if name in installed:
            seen.add(name)
            return
        info = pkgs.get(name)
        if info is None:
            real = provides.get(name)
            if real and real != name:
                return visit(real, chain + [name])
            log("  ! unresolved dependency:", name, "(from", "->".join(chain) + ")")
            return
        seen.add(name)
        for dep in (info.get("Depends") or "").split(","):
            dep = dep.strip()
            if not dep:
                continue
            options = [strip_ver(x) for x in dep.split("|")]
            pick = None
            for o in options:
                if o in PREFER:
                    pick = PREFER[o]
                    break
            if pick is None:
                for o in options:
                    if o in pkgs or o in provides:
                        pick = o
                        break
            if pick:
                visit(pick, chain + [name])
        plan.append(name)

    for r in roots:
        visit(r, [])
    return plan


# ---------------------------------------------------------------- unpacking
def bootstrap_installed(path):
    with zipfile.ZipFile(path) as z:
        txt = z.read("var/lib/dpkg/status").decode("utf-8", "ignore")
    return {l[9:].strip() for l in txt.split("\n") if l.startswith("Package: ")}


def unpack_bootstrap(path, dest, symlinks, execs):
    with zipfile.ZipFile(path) as z:
        for info in z.infolist():
            name = info.filename
            if name in ("SYMLINKS.txt",) or name.endswith("/"):
                if name.endswith("/"):
                    os.makedirs(os.path.join(dest, name.rstrip("/")), exist_ok=True)
                continue
            target = os.path.join(dest, name)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with z.open(info) as src, open(target, "wb") as dst:
                shutil.copyfileobj(src, dst, 1 << 20)
            mode = (info.external_attr >> 16) & 0o777
            if mode & 0o111:
                execs.add(name)
        raw = z.read("SYMLINKS.txt").decode("utf-8", "ignore")
    for line in raw.split("\n"):
        line = line.strip()
        if not line or "\u2190" not in line:
            continue
        link_target, link_path = line.split("\u2190", 1)
        link_path = link_path.lstrip("./")
        symlinks.append((link_path, link_target))


def deb_path(info):
    return info["Filename"]


def fetch_deb(name, info):
    fname = os.path.basename(info["Filename"])
    out = os.path.join(DEB_DIR, fname)
    if os.path.exists(out) and os.path.getsize(out) > 0:
        return out
    url = MIRROR + "/" + info["Filename"]
    log("  downloading", name, info.get("Version"), f"({int(info.get('Size', 0)) // 1024} KB)")
    import urllib.request

    os.makedirs(DEB_DIR, exist_ok=True)
    tmp = out + ".part"
    with urllib.request.urlopen(url, timeout=180) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f, 1 << 20)
    os.replace(tmp, out)
    return out


def ar_members(path):
    """Yield (name, bytes) for a Debian ar archive."""
    with open(path, "rb") as f:
        if f.read(8) != b"!<arch>\n":
            raise ValueError("not an ar archive: " + path)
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


def unpack_deb(path, dest, symlinks, execs):
    """Termux 的 deb 内部路径是 data/data/com.termux/files/usr/...，需要剥掉前缀。"""
    data = None
    for name, blob in ar_members(path):
        if name.startswith("data.tar"):
            data = blob
            break
    if data is None:
        raise ValueError("no data.tar in " + path)
    mode = "r:xz" if b"\xfd7zXZ" in data[:8] else "r:gz"
    with tarfile.open(fileobj=io.BytesIO(data), mode=mode) as tf:
        for m in tf:
            rel = m.name
            while rel.startswith("./"):
                rel = rel[2:]
            if rel.startswith("data/data/com.termux/files/usr/"):
                rel = rel[len("data/data/com.termux/files/usr/"):]
            elif rel.startswith("data/data/com.termux/files/"):
                rel = rel[len("data/data/com.termux/files/"):]
            if not rel or rel in (".", "/"):
                continue
            if m.isdir():
                os.makedirs(os.path.join(dest, rel), exist_ok=True)
                continue
            if m.issym():
                symlinks.append((rel, m.linkname))
                continue
            if m.islnk():
                # 硬链接：直接复制已解出的目标文件
                src = os.path.join(dest, m.linkname.split("usr/", 1)[-1])
                if os.path.exists(src):
                    out = os.path.join(dest, rel)
                    os.makedirs(os.path.dirname(out), exist_ok=True)
                    shutil.copyfile(src, out)
                continue
            if not m.isfile():
                continue
            out = os.path.join(dest, rel)
            os.makedirs(os.path.dirname(out), exist_ok=True)
            src = tf.extractfile(m)
            if src is None:
                continue
            with open(out, "wb") as f:
                shutil.copyfileobj(src, f, 1 << 20)
            if m.mode & 0o111:
                execs.add(rel)


# ---------------------------------------------------------------- patching
def patch_prefix(dest):
    changed = 0
    for base, _dirs, files in os.walk(dest):
        for fn in files:
            p = os.path.join(base, fn)
            try:
                if os.path.getsize(p) > 300 * 1024 * 1024:
                    continue
                with open(p, "rb") as f:
                    blob = f.read()
            except OSError:
                continue
            if OLD_PREFIX not in blob and OLD_BASE not in blob and OLD_PKG not in blob:
                continue
            blob = (blob.replace(OLD_PREFIX, NEW_PREFIX)
                        .replace(OLD_BASE, NEW_BASE)
                        .replace(OLD_PKG, NEW_PKG))
            with open(p, "wb") as f:
                f.write(blob)
            changed += 1
    log(f"  patched {changed} files")


def write_zip(stage, out):
    os.makedirs(os.path.dirname(out), exist_ok=True)
    tmp = out + ".part"
    count = 0
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for base, dirs, files in os.walk(stage):
            dirs.sort()
            for fn in sorted(files):
                p = os.path.join(base, fn)
                rel = os.path.relpath(p, stage).replace("\\", "/")
                z.write(p, rel)
                count += 1
    os.replace(tmp, out)
    return count


def main():
    for p in (BOOTSTRAP, INDEX, CLI_SRC):
        if not os.path.exists(p):
            sys.exit("missing input: " + p)

    if os.path.isdir(STAGE):
        log("cleaning stage dir ...")
        shutil.rmtree(STAGE)
    prefix = os.path.join(STAGE, "usr")
    os.makedirs(prefix)
    os.makedirs(os.path.join(STAGE, "home"), exist_ok=True)
    os.makedirs(os.path.join(prefix, "tmp"), exist_ok=True)

    symlinks, execs = [], set()

    log("[1/5] unpacking termux bootstrap ...")
    installed = bootstrap_installed(BOOTSTRAP)
    unpack_bootstrap(BOOTSTRAP, prefix, symlinks, execs)
    log(f"      {len(execs)} executables, {len(symlinks)} symlinks, {len(installed)} packages")

    log("[2/5] resolving extra packages ...")
    pkgs, provides = load_index(INDEX)
    plan = resolve_plan(pkgs, provides, installed, ROOTS)
    log("      " + ", ".join(plan))

    log("[3/5] fetching + unpacking debs ...")
    for name in plan:
        deb = fetch_deb(name, pkgs[name])
        unpack_deb(deb, prefix, symlinks, execs)

    log("[4/5] installing codebuddy cli ...")
    cli_dst = os.path.join(prefix, "opt", "codebuddy")
    shutil.copytree(CLI_SRC, cli_dst)
    for base, _dirs, files in os.walk(cli_dst):
        for fn in files:
            rel = os.path.relpath(os.path.join(base, fn), prefix).replace("\\", "/")
            if "/bin/" in "/" + rel and not rel.endswith((".js", ".json", ".md", ".txt")):
                execs.add(rel)

    # 清理：termux 自带的 asan 测试二进制、空目录
    junk = os.path.join(prefix, "libexec", "installed-tests")
    if os.path.isdir(junk):
        shutil.rmtree(junk)
    for base, dirs, _files in os.walk(prefix, topdown=False):
        for d in dirs:
            path = os.path.join(base, d)
            try:
                if not os.listdir(path):
                    os.rmdir(path)
            except OSError:
                pass

    # 清理：termux 自带的 asan 测试二进制、空目录
    junk = os.path.join(prefix, "libexec", "installed-tests")
    if os.path.isdir(junk):
        shutil.rmtree(junk)
    for base, dirs, _files in os.walk(prefix, topdown=False):
        for d in dirs:
            path = os.path.join(base, d)
            try:
                if not os.listdir(path):
                    os.rmdir(path)
            except OSError:
                pass

    log("[5/5] patching prefix + packing ...")
    patch_prefix(STAGE)

    meta = os.path.join(STAGE, "META")
    os.makedirs(meta, exist_ok=True)
    with open(os.path.join(meta, "version"), "w", encoding="utf-8") as f:
        f.write("1\n")
    with open(os.path.join(meta, "symlinks.tsv"), "w", encoding="utf-8", newline="\n") as f:
        for link, target in sorted(set(symlinks)):
            f.write(link + "\t" + target + "\n")
    with open(os.path.join(meta, "exec.list"), "w", encoding="utf-8", newline="\n") as f:
        for e in sorted(set(execs)):
            f.write(e + "\n")

    total = 0
    for base, _dirs, files in os.walk(prefix):
        for fn in files:
            total += os.path.getsize(os.path.join(base, fn))
    n = write_zip(STAGE, OUT)
    log(f"      {n} entries, {total / 1048576:.1f} MB raw -> {os.path.getsize(OUT) / 1048576:.1f} MB zip")
    log("done:", OUT)


if __name__ == "__main__":
    main()
