package com.cbuddy.mobile;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 运行时路径与环境变量。所有路径都落在应用私有目录，避免任何存储权限。 */
public final class Env {

    /** 与 tools/build_payload.py 中的 payload 版本保持一致，变化后首次启动会重新解压。 */
    public static final String PAYLOAD_VERSION = "1";

    public static final int DEFAULT_PORT = 7890;

    private Env() {
    }

    public static File root(Context c) {
        return c.getFilesDir();
    }

    /** Termux 前缀：/data/data/com.cbuddy/files/usr */
    public static File prefix(Context c) {
        return new File(root(c), "usr");
    }

    public static File home(Context c) {
        return new File(root(c), "home");
    }

    public static File node(Context c) {
        return new File(prefix(c), "bin/node");
    }

    public static File cli(Context c) {
        return new File(prefix(c), "opt/codebuddy/bin/codebuddy");
    }

    public static File marker(Context c) {
        return new File(root(c), "META/installed");
    }

    /**
     * Agent 的工作目录：首页可设置，默认 /sdcard/CodeBuddy。
     * 不能放 Android/data（系统不允许任何应用列举该目录）。
     */
    public static File workspace(Context c) {
        File dir = new File(Prefs.workspace(c));
        if (!dir.isDirectory() && !dir.mkdirs()) {
            // 没存储权限或目录不可建：退回应用私有目录，保证进程 cwd 一定存在
            File fallback = new File(root(c), "workspace");
            //noinspection ResultOfMethodCallIgnored
            fallback.mkdirs();
            return fallback;
        }
        return dir;
    }

    public static Map<String, String> build(Context c) {
        String prefix = prefix(c).getAbsolutePath();
        String home = home(c).getAbsolutePath();
        Map<String, String> env = new HashMap<>();
        env.put("PREFIX", prefix);
        env.put("HOME", home);
        env.put("TMPDIR", prefix + "/tmp");
        env.put("PATH", prefix + "/bin:/system/bin:/system/xbin");
        env.put("LD_LIBRARY_PATH", prefix + "/lib");
        // termux-exec：把脚本里的 #!/usr/bin/env xxx 改写到我们的 prefix，脚本才能跑起来
        env.put("LD_PRELOAD", prefix + "/lib/libtermux-exec-ld-preload.so");
        env.put("SHELL", prefix + "/bin/bash");
        env.put("TERM", "xterm-256color");
        env.put("COLORTERM", "truecolor");
        env.put("LANG", "en_US.UTF-8");
        env.put("LC_ALL", "en_US.UTF-8");
        env.put("ANDROID_ROOT", "/system");
        env.put("ANDROID_DATA", "/data");
        env.put("EXTERNAL_STORAGE", Environment.getExternalStorageDirectory().getAbsolutePath());
        // 内置更新器会下载 glibc 原生二进制，在 Android 上不可用
        env.put("DISABLE_AUTOUPDATER", "1");
        env.put("CODEBUDDY_NO_AUTO_UPDATE", "1");
        env.put("CODEBUDDY_SKIP_GIT_BASH_CHECK", "1");
        env.put("NODE_NO_WARNINGS", "1");
        return env;
    }
}
