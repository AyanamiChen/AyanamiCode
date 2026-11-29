package com.cbuddy.mobile;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/** 首页要展示的系统与运行时信息。 */
public final class SystemInfo {

    private static volatile String cachedRuntime;

    private SystemInfo() {
    }

    public static String device() {
        String model = (Build.MANUFACTURER == null ? "" : Build.MANUFACTURER) + " " + Build.MODEL;
        String abi = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                ? Build.SUPPORTED_ABIS[0] : "?";
        return model.trim() + " · Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ") · " + abi
                + " · " + java.lang.Runtime.getRuntime().availableProcessors() + " 核";
    }

    public static String resources(Context c) {
        long[] mem = memInfo();
        StringBuilder sb = new StringBuilder();
        if (mem != null && mem[0] > 0) {
            sb.append("内存 ").append(gb(mem[1])).append(" / ").append(gb(mem[0])).append(" GB");
        } else {
            sb.append("内存 —");
        }
        sb.append(" · ");
        try {
            File root = Environment.getExternalStorageDirectory();
            StatFs fs = new StatFs(root.getAbsolutePath());
            long avail = fs.getAvailableBytes();
            long total = fs.getTotalBytes();
            sb.append("存储 ").append(gb(avail)).append(" / ").append(gb(total)).append(" GB 可用");
        } catch (Exception e) {
            sb.append("存储 —");
        }
        return sb.toString();
    }

    /** 已探测过的结果；未探测过返回 null。 */
    public static String cachedRuntime() {
        return cachedRuntime;
    }

    /** 探测 node / git / rg 版本，首次调用会起几个进程，之后走缓存。 */
    public static String runtime(Context c) {
        String cached = cachedRuntime;
        if (cached != null) {
            return cached;
        }
        if (!PayloadInstaller.isInstalled(c)) {
            return "运行时未展开";
        }
        String node = version(c, Env.node(c).getAbsolutePath(), "-v");
        String git = version(c, new File(Env.prefix(c), "bin/git").getAbsolutePath(), "--version");
        String rg = version(c, new File(Env.prefix(c), "bin/rg").getAbsolutePath(), "--version");
        String out = "node " + node + " · git " + git + " · rg " + rg;
        cachedRuntime = out;
        return out;
    }

    private static String version(Context c, String bin, String arg) {
        if (!new File(bin).isFile()) {
            return "缺失";
        }
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(bin, arg);
            pb.redirectErrorStream(true);
            pb.environment().clear();
            pb.environment().putAll(Env.build(c));
            p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (sb.length() > 120) {
                        break;
                    }
                    sb.append(line).append(' ');
                }
            }
            p.waitFor(3, TimeUnit.SECONDS);
            String s = sb.toString().trim();
            if (s.isEmpty()) {
                return "未知";
            }
            // node -v -> v24.22.3 ；git --version -> git version 2.56.1 ；rg --version 首行含版本
            String first = s.split("\\s+")[0];
            if (first.startsWith("v") && first.length() > 1 && Character.isDigit(first.charAt(1))) {
                return first.substring(1);
            }
            for (String part : s.split("\\s+")) {
                if (!part.isEmpty() && Character.isDigit(part.charAt(0)) && part.contains(".")) {
                    return part;
                }
            }
            return s;
        } catch (Exception e) {
            return "未知";
        } finally {
            if (p != null) {
                p.destroy();
            }
        }
    }

    private static long[] memInfo() {
        long total = 0;
        long avail = 0;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    total = parseKb(line) * 1024L;
                } else if (line.startsWith("MemAvailable:")) {
                    avail = parseKb(line) * 1024L;
                }
                if (total > 0 && avail > 0) {
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        return total > 0 ? new long[]{total, avail} : null;
    }

    private static long parseKb(String line) {
        String[] parts = line.trim().split("\\s+");
        try {
            return Long.parseLong(parts[1]);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String gb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f", bytes / 1073741824.0);
    }
}
