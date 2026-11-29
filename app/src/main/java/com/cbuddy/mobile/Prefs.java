package com.cbuddy.mobile;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 轻量持久化：工作目录 + 最近使用记录。 */
public final class Prefs {

    private static final String FILE = "cb_prefs";
    private static final String K_WORKSPACE = "workspace";
    private static final String K_RECENTS = "recents";
    private static final String K_MODE = "mode";
    private static final int MAX_RECENTS = 8;

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String workspace(Context c) {
        String p = sp(c).getString(K_WORKSPACE, null);
        if (p == null || p.isEmpty()) {
            p = Storage.defaultWorkspace(c).getAbsolutePath();
        }
        return p;
    }

    public static void setWorkspace(Context c, String path) {
        sp(c).edit().putString(K_WORKSPACE, path).apply();
    }

    /** 运行通道：内置 bionic 或 proot + Ubuntu。 */
    public static Runtime.Mode mode(Context c) {
        String v = sp(c).getString(K_MODE, "bionic");
        return "debian".equals(v) ? Runtime.Mode.DEBIAN : Runtime.Mode.BIONIC;
    }

    public static void setMode(Context c, Runtime.Mode mode) {
        sp(c).edit().putString(K_MODE, mode == Runtime.Mode.DEBIAN ? "debian" : "bionic").apply();
    }

    /** 最近使用：每行 "时间戳\t路径"，最新的在最前。 */
    public static List<Recent> recents(Context c) {
        List<Recent> out = new ArrayList<>();
        String raw = sp(c).getString(K_RECENTS, "");
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            try {
                long ts = Long.parseLong(line.substring(0, tab));
                String path = line.substring(tab + 1);
                if (!path.isEmpty()) {
                    out.add(new Recent(path, ts));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static void touchRecent(Context c, String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        List<Recent> list = recents(c);
        StringBuilder sb = new StringBuilder();
        sb.append(System.currentTimeMillis()).append('\t').append(path).append('\n');
        int n = 0;
        for (Recent r : list) {
            if (r.path.equals(path)) {
                continue;
            }
            if (++n > MAX_RECENTS) {
                break;
            }
            sb.append(r.time).append('\t').append(r.path).append('\n');
        }
        sp(c).edit().putString(K_RECENTS, sb.toString()).apply();
    }

    public static final class Recent {
        public final String path;
        public final long time;

        Recent(String path, long time) {
            this.path = path;
            this.time = time;
        }

        public File dir() {
            return new File(path);
        }
    }
}
