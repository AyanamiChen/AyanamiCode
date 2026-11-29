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
 * 首次启动把 assets/payload.zip 展开到 files/ 下。
 *
 * <p>zip 里的条目是 usr/... 与 home/...，解压后 files/usr 即 Termux 前缀。
 * 软链接与可执行位在 zip 里无法表达，由 META/symlinks.tsv 与 META/exec.list 还原。
 */
public final class PayloadInstaller {

    public interface Progress {
        /** @param percent 0..100，-1 表示不确定 */
        void onProgress(int percent, String detail);
    }

    private static final String ASSET = "payload.zip";

    private PayloadInstaller() {
    }

    public static boolean isInstalled(Context c) {
        File m = Env.marker(c);
        if (!m.isFile()) {
            return false;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(m), "UTF-8"))) {
            String line = r.readLine();
            return line != null && line.trim().equals(Env.PAYLOAD_VERSION);
        } catch (IOException e) {
            return false;
        }
    }

    public static void install(Context c, Progress p) throws IOException {
        File root = Env.root(c);
        long total = assetLength(c);

        p.onProgress(0, "展开运行时文件…");
        int lastPct = -1;
        try (InputStream raw = c.getAssets().open(ASSET);
             CountingInputStream counter = new CountingInputStream(new BufferedInputStream(raw, 1 << 16));
             ZipInputStream zis = new ZipInputStream(counter)) {
            byte[] buf = new byte[1 << 16];
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                File out = new File(root, name);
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
                    p.onProgress(pct, "展开运行时文件…");
                }
            }
        }

        p.onProgress(100, "还原链接与权限…");
        restoreSymlinks(c);
        restoreExecBits(c);
        makeDirs(c);

        //noinspection ResultOfMethodCallIgnored
        Env.marker(c).getParentFile().mkdirs();
        try (FileOutputStream fos = new FileOutputStream(Env.marker(c))) {
            fos.write((Env.PAYLOAD_VERSION + "\n").getBytes("UTF-8"));
        }
    }

    private static long assetLength(Context c) {
        try (AssetFileDescriptor fd = c.getAssets().openFd(ASSET)) {
            return fd.getLength();
        } catch (IOException e) {
            return 0;
        }
    }

    private static void makeDirs(Context c) {
        File tmp = new File(Env.prefix(c), "tmp");
        //noinspection ResultOfMethodCallIgnored
        tmp.mkdirs();
        try {
            Os.chmod(tmp.getAbsolutePath(), 0777);
        } catch (Exception ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        Env.home(c).mkdirs();
        //noinspection ResultOfMethodCallIgnored
        new File(Env.home(c), ".codebuddy").mkdirs();
    }

    private static void restoreSymlinks(Context c) {
        File table = new File(Env.root(c), "META/symlinks.tsv");
        if (!table.isFile()) {
            return;
        }
        File prefix = Env.prefix(c);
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
            File linkFile = new File(prefix, link);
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
                // 已存在或目标非法，跳过
            }
        }
    }

    private static void restoreExecBits(Context c) {
        File list = new File(Env.root(c), "META/exec.list");
        if (!list.isFile()) {
            return;
        }
        File prefix = Env.prefix(c);
        for (String rel : readLines(list)) {
            rel = rel.trim();
            if (rel.isEmpty()) {
                continue;
            }
            File f = new File(prefix, rel);
            if (!f.isFile()) {
                continue;
            }
            try {
                Os.chmod(f.getAbsolutePath(), 0755);
            } catch (Exception ignored) {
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

    /** 统计压缩流已消费字节数，用于解压进度。 */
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
