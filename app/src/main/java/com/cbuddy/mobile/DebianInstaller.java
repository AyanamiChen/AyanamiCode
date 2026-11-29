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

    public static final String VERSION = "1";
    private static final String ASSET = "rootfs.zip";

    private static final String[] PROOT_BIN = {"proot"};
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
        restoreExec(base);
        copyProot(c);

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
            if (linkFile.exists()) {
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
