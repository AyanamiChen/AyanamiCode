package com.cbuddy.mobile;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;

import java.io.File;

/**
 * 共享存储访问。
 *
 * <p>应用 targetSdk 28，在 Android 10+ 上仍走 legacy external storage，
 * 拿到 READ/WRITE_EXTERNAL_STORAGE 后可以正常读写 /sdcard（Termux 同款做法）。
 * 注意 /sdcard/Android/data 整个目录对所有应用都不可列举，工作目录不能放那里。
 */
public final class Storage {

    public static final int REQ_PERMISSION = 7001;

    private Storage() {
    }

    public static File defaultWorkspace(Context c) {
        File sdcard = Environment.getExternalStorageDirectory();
        File dir = new File(sdcard, "CodeBuddy");
        if (dir.isDirectory() || dir.mkdirs()) {
            return dir;
        }
        File fallback = new File(c.getFilesDir(), "workspace");
        //noinspection ResultOfMethodCallIgnored
        fallback.mkdirs();
        return fallback;
    }

    public static boolean hasPermission(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void requestPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            a.requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQ_PERMISSION);
        }
    }

    /** 确保目录存在；失败返回 false。 */
    public static boolean ensureDir(File dir) {
        if (dir == null) {
            return false;
        }
        if (dir.isDirectory()) {
            return true;
        }
        return dir.mkdirs();
    }
}
