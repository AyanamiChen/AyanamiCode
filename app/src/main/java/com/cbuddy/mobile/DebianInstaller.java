package com.cbuddy.mobile;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.system.Os;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * proot + Ubuntu 运行时：给需要 glibc 的插件用。
 *
 * <p>assets/rootfs.zip 里是 rootfs/（Ubuntu base 24.04 + glibc 版 node）与 META/
 * （软链表 + 可执行位），解到 files/debian/；proot 本体与它的两个 .so 在 assets/proot/。
 *
 * <p>CLI 本体不复制：运行时用 proot 把 files/usr/opt/codebuddy bind 到 /opt/codebuddy。
 */
public final class DebianInstaller {

    /** 每次改动解压/还原逻辑都要 +1：老版本装过的运行时会自动重装。 */
    public static final String VERSION = "4";
    private static final String ASSET = "rootfs.zip";

    /**
     * 关键文件：缺任何一个，proot 都会以 {@code execve(...): No such file or directory}
     * 的形式失败（内核找不到 ELF 解释器时也报 ENOENT），所以启动前必须先自检。
     */
    private static final String[] CRITICAL = {
            "usr/bin/env",
            "lib/ld-linux-aarch64.so.1",
            "opt/node/bin/node",
            "usr/bin/bash",
    };

    private static final String[] PROOT_BIN = {"proot"};
    /** Termux 版 proot 要靠 loader 才能 exec 动态链接的 guest 程序（默认路径写死在 Termux 前缀）。 */
    private static final String PROOT_LOADER = "loader";
    private static final String[] PROOT_LIBS = {"libtalloc.so.2", "libandroid-shmem.so"};

    private DebianInstaller() {
    }

    public static File base(Context c) {
        return new File(Env.root(c), "debian");
    }

    public static File rootfs(Context c) {
        return new File(base(c), "rootfs");
    }

    public static File proot(Context c) {
        return new File(base(c), "bin/proot");
    }

    public static File libDir(Context c) {
        return new File(base(c), "lib");
    }

    /**
     * proot 的 loader：Termux 版 proot 把路径写死成
     * {@code /data/data/com.termux/files/usr/libexec/proot/loader}，我们装在 bionic 前缀下，
     * 启动时用环境变量 {@code PROOT_LOADER} 指过去。
     */
    public static File loader(Context c) {
        return new File(Env.prefix(c), "libexec/proot/" + PROOT_LOADER);
    }

    private static File marker(Context c) {
        return new File(base(c), "META/installed");
    }

    public static boolean isInstalled(Context c) {
        File m = marker(c);
        if (!m.isFile() || !proot(c).isFile()) {
            return false;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(m), "UTF-8"))) {
            String line = r.readLine();
            return line != null && line.trim().equals(VERSION);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 运行时自检：proot 本体、ELF 解释器链、node、bash 是否都真的能执行。
     *
     * @param sb 非 null 时写入人类可读的报告（会直接显示在启动失败页上）
     * @return 全部通过返回 true
     */
    public static boolean check(Context c, StringBuilder sb) {
        boolean ok = true;
        File root = rootfs(c);
        List<String> binds = binds(c);
        if (sb != null) {
            sb.append("rootfs: ").append(root.getAbsolutePath()).append('\n');
        }
        ok &= line(sb, "proot", proot(c).isFile());
        File loader = loader(c);
        ok &= line(sb, "loader", loader.isFile() && loader.canExecute());
        for (String rel : CRITICAL) {
            File f = resolve(root, rel, binds);
            boolean good = f.isFile() && f.canExecute();
            if (!good) {
                ok = false;
            }
            if (sb != null) {
                String st = !f.exists() ? "缺失" : (f.canExecute() ? "ok" : "无执行位");
                sb.append("  ").append(pad(rel)).append(' ').append(st).append('\n');
            }
        }
        return ok;
    }

    /** 目录软链退化成 bind 时，关键文件要从 bind 的源端去找。 */
    private static File resolve(File root, String rel, List<String> binds) {
        File direct = new File(root, rel);
        if (direct.isFile()) {
            return direct;
        }
        for (String b : binds) {
            int colon = b.lastIndexOf(':');
            if (colon <= 0) {
                continue;
            }
            String src = b.substring(0, colon).trim();
            String dst = b.substring(colon + 1).trim();
            if (rel.equals(dst) || rel.startsWith(dst + "/")) {
                File alt = new File(root, src + rel.substring(dst.length()));
                if (alt.isFile()) {
                    return alt;
                }
            }
        }
        return direct;
    }

    public static boolean isHealthy(Context c) {
        return check(c, null);
    }

    public static String verify(Context c) {
        StringBuilder sb = new StringBuilder();
        boolean ok = check(c, sb);
        sb.append("结论: ").append(ok ? "正常" : "运行时损坏");
        return sb.toString();
    }

    private static boolean line(StringBuilder sb, String name, boolean ok) {
        if (sb != null) {
            sb.append("  ").append(pad(name)).append(' ').append(ok ? "ok" : "缺失").append('\n');
        }
        return ok;
    }

    private static String pad(String s) {
        StringBuilder b = new StringBuilder(s);
        while (b.length() < 26) {
            b.append(' ');
        }
        return b.toString();
    }

    /**
     * 软链建不出来时的兜底 bind（proot 的 {@code -b 源:目标}，两端都是 guest 路径）。
     * 例如 {@code /lib} 建不成软链，就在 rootfs 里建同名空目录并 bind {@code /usr/lib:/lib}。
     */
    /**
     * 兜底：这几个文件无论 META/exec.list 记没记，都强制补上 0755。
     *
     * <p>踩过的坑：node 的 tarball 解到 rootfs/opt/node，但 exec.list 当时按 opt/node 相对路径
     * 记成了 {@code bin/node}，安装端按 rootfs 根 chmod 就全部落空，最后 proot 起 node 时
     * 直接「无执行位」。修了打包脚本之后仍然保留这道保险。
     */
    private static void forceExec(File base) {
        File root = new File(base, "rootfs");
        for (String rel : new String[]{"usr/bin/env", "usr/bin/bash", "opt/node/bin/node"}) {
            File f = new File(root, rel);
            if (f.isFile()) {
                chmod(f);
            }
        }
    }

    /** 启动前的自愈：补执行位 + 复查软链，返回修复后是否健康。 */
    public static boolean repair(Context c) {
        File base = base(c);
        forceExec(base);
        verifyAndRepair(base);
        return check(c, null);
    }

    public static List<String> binds(Context c) {
        return readLines(new File(base(c), "META/binds.txt"));
    }

    public static void install(Context c, PayloadInstaller.Progress p) throws IOException {
        File base = base(c);
        long total = assetLength(c);
        p.onProgress(0, "展开 Debian 运行时…");

        int lastPct = -1;
        try (InputStream raw = c.getAssets().open(ASSET);
             CountingInputStream counter = new CountingInputStream(new BufferedInputStream(raw, 1 << 16));
             ZipInputStream zis = new ZipInputStream(counter)) {
            byte[] buf = new byte[1 << 16];
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                File out = new File(base, name);
                if (name.endsWith("/")) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                }
                int pct = total > 0 ? (int) Math.min(100, counter.count * 100 / total) : -1;
                if (pct != lastPct) {
                    lastPct = pct;
                    p.onProgress(pct, "展开 Debian 运行时…");
                }
            }
        }

        p.onProgress(100, "还原链接与权限…");
        ensureDirs(rootfs(c));
        restoreSymlinks(base);
        verifyAndRepair(base);
        restoreExec(base);
        forceExec(base);
        copyProot(c);

        // 自检：proot 起来之前就发现缺件，报清楚缺哪一个，而不是抛一句 proot 的 ENOENT
        StringBuilder report = new StringBuilder();
        boolean healthy = check(c, report);
        writeText(new File(base, "META/verify.log"), report.toString());
        if (!healthy) {
            throw new IOException("Debian 运行时自检未通过：\n" + report);
        }

        File m = marker(c);
        File dir = m.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(m)) {
            fos.write((VERSION + "\n").getBytes("UTF-8"));
        }
    }

    private static void copyProot(Context c) throws IOException {
        File bin = new File(base(c), "bin");
        File lib = libDir(c);
        //noinspection ResultOfMethodCallIgnored
        bin.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        lib.mkdirs();
        for (String name : PROOT_BIN) {
            copyAsset(c, "proot/" + name, new File(bin, name));
            chmod(new File(bin, name));
        }
        for (String name : PROOT_LIBS) {
            copyAsset(c, "proot/" + name, new File(lib, name));
            chmod(new File(lib, name));
        }
        File loader = loader(c);
        File loaderDir = loader.getParentFile();
        if (loaderDir != null && !loaderDir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            loaderDir.mkdirs();
        }
        copyAsset(c, "proot/" + PROOT_LOADER, loader);
        chmod(loader);
    }

    private static void copyAsset(Context c, String asset, File dest) throws IOException {
        try (InputStream in = c.getAssets().open(asset);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), 1 << 16)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void chmod(File f) {
        try {
            Os.chmod(f.getAbsolutePath(), 0755);
        } catch (Exception ignored) {
        }
    }

    /**
     * zip 不记录空目录，Ubuntu 基础 rootfs 里的 /tmp、/dev、/proc、/sys 等会丢。
     *
     * <p>proot 的 bind 目标必须在 rootfs 内真实存在（否则直接 bind 失败），
     * node 又必须有可写的 /tmp，所以这里补齐。
     */
    private static void ensureDirs(File root) {
        String[] plain = {"tmp", "var/tmp", "var/log", "dev", "dev/pts", "dev/shm", "proc", "sys",
                "run", "home", "root", "media", "mnt", "srv", "opt", "etc", "usr/bin"};
        for (String rel : plain) {
            File d = new File(root, rel);
            if (!d.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                d.mkdirs();
            }
        }
        // 可写目录：解压出来是 0700 也无所谓，这里统一放宽到 0777（单用户 rootfs）
        for (String rel : new String[]{"tmp", "var/tmp", "dev/shm", "run"}) {
            try {
                Os.chmod(new File(root, rel).getAbsolutePath(), 0777);
            } catch (Exception ignored) {
            }
        }
    }

    private static void restoreSymlinks(File base) {
        File table = new File(base, "META/symlinks.tsv");
        if (!table.isFile()) {
            return;
        }
        File root = new File(base, "rootfs");
        for (String line : readLines(table)) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            String link = line.substring(0, tab).trim();
            String target = line.substring(tab + 1).trim();
            if (link.isEmpty() || target.isEmpty()) {
                continue;
            }
            File linkFile = new File(root, link);
            // 用 lstat 判断：悬空软链 exists() 是 false，会被反复重建并抛 FileAlreadyExists
            if (linkExists(linkFile)) {
                continue;
            }
            File parent = linkFile.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try {
                Os.symlink(target, linkFile.getAbsolutePath());
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 软链还原后的兜底修复。
     *
     * <p>Android 上 {@code Os.symlink} 极少数情况下会失败（有的机型/文件系统不允许），
     * 一旦 {@code /lib → usr/lib} 这条链断了，内核就找不到 ELF 解释器，
     * proot 只会抛一句 {@code execve("/usr/bin/env"): No such file or directory}。
     * 这里逐条复查：软链没建成的，目录改用 bind（写进 META/binds.txt），文件直接复制实体。
     */
    private static void verifyAndRepair(File base) {
        File table = new File(base, "META/symlinks.tsv");
        File root = new File(base, "rootfs");
        List<String> binds = new ArrayList<>();
        for (String line : readLines(table)) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            String link = line.substring(0, tab).trim();
            String target = line.substring(tab + 1).trim();
            if (link.isEmpty() || target.isEmpty()) {
                continue;
            }
            File linkFile = new File(root, link);
            if (linkFile.exists()) {
                continue; // 已经能正常解析，什么都不用做
            }
            if (linkExists(linkFile)) {
                // 悬空软链：先删掉再重建，否则后面 copy 会写到不存在的目标上
                //noinspection ResultOfMethodCallIgnored
                linkFile.delete();
            }
            File real = target.startsWith("/") ? new File(root, target) : new File(linkFile.getParentFile(), target);
            File parent = linkFile.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try {
                Os.symlink(target, linkFile.getAbsolutePath());
            } catch (Exception ignored) {
            }
            if (linkFile.exists()) {
                continue;
            }
            if (real.isDirectory()) {
                // 目录软链建不出来：建同名空目录 + 让 proot 用 bind 顶上
                if (linkFile.mkdirs()) {
                    binds.add("/" + target + ":/" + link);
                }
            } else if (real.isFile()) {
                try {
                    copyFile(real, linkFile);
                    chmod(linkFile);
                } catch (IOException ignored) {
                }
            }
        }
        File bindTable = new File(base, "META/binds.txt");
        if (binds.isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            bindTable.delete();
        } else {
            // 不用 String.join：那是 API 26 才有的，minSdk 24
            StringBuilder sb = new StringBuilder();
            for (String b : binds) {
                sb.append(b).append('\n');
            }
            writeText(bindTable, sb.toString());
        }
    }

    private static boolean linkExists(File f) {
        try {
            Os.lstat(f.getAbsolutePath());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 1 << 16)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void writeText(File f, String text) {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes("UTF-8"));
        } catch (IOException ignored) {
        }
    }

    private static void restoreExec(File base) {
        File list = new File(base, "META/exec.list");
        if (!list.isFile()) {
            return;
        }
        File root = new File(base, "rootfs");
        for (String rel : readLines(list)) {
            rel = rel.trim();
            if (rel.isEmpty()) {
                continue;
            }
            File f = new File(root, rel);
            if (f.isFile()) {
                chmod(f);
            }
        }
    }

    private static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    out.add(line);
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static long assetLength(Context c) {
        try (AssetFileDescriptor fd = c.getAssets().openFd(ASSET)) {
            return fd.getLength();
        } catch (IOException e) {
            return 0;
        }
    }

    private static final class CountingInputStream extends FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = super.skip(n);
            if (s > 0) {
                count += s;
            }
            return s;
        }
    }
}
