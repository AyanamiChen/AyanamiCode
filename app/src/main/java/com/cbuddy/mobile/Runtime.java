package com.cbuddy.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 本机 CodeBuddy CLI 进程的唯一持有者：启动 {@code codebuddy --serve}，等待端口就绪，
 * 并把状态/日志分发给界面。
 */
public final class Runtime {

    public enum State {STOPPED, STARTING, RUNNING, FAILED}

    /** 运行通道：内置 bionic（轻量）或 proot + Ubuntu（兼容 glibc）。 */
    public enum Mode {BIONIC, DEBIAN}

    public interface Listener {
        void onState(State state, String message);

        default void onLog(String line) {
        }
    }

    private static final Runtime INSTANCE = new Runtime();
    private static final int LOG_CAPACITY = 400;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final Deque<String> log = new ArrayDeque<>();

    private volatile State state = State.STOPPED;
    private volatile String message = "";
    private volatile int port = Env.DEFAULT_PORT;
    private volatile File workspace;
    private volatile Mode mode = Mode.BIONIC;
    private Process process;

    private Runtime() {
    }

    public static Runtime get() {
        return INSTANCE;
    }

    public State state() {
        return state;
    }

    public String message() {
        return message;
    }

    public int port() {
        return port;
    }

    public Mode mode() {
        return mode;
    }

    public boolean isRunning() {
        return state == State.RUNNING;
    }

    public void addListener(Listener l) {
        synchronized (listeners) {
            if (!listeners.contains(l)) {
                listeners.add(l);
            }
        }
        final State s = state;
        final String m = message;
        main.post(() -> l.onState(s, m));
    }

    public void removeListener(Listener l) {
        synchronized (listeners) {
            listeners.remove(l);
        }
    }

    public String logTail(int lines) {
        synchronized (log) {
            StringBuilder sb = new StringBuilder();
            int skip = Math.max(0, log.size() - lines);
            int i = 0;
            String prev = null;
            for (String line : log) {
                if (i++ < skip) {
                    continue;
                }
                // proot 会把同一段提示打两遍，去重后 12 行里才有真正有用的信息
                if (line.equals(prev)) {
                    continue;
                }
                prev = line;
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    /**
     * 失败详情 = 日志尾 + Debian 通道的自检报告。
     * proot 的 {@code execve(...): No such file or directory} 单看日志看不出缺哪个文件。
     */
    private String failDetail(Context c, String head) {
        StringBuilder sb = new StringBuilder(head).append('\n').append(logTail(14));
        if (mode == Mode.DEBIAN) {
            sb.append("— 运行时自检 —\n").append(DebianInstaller.verify(c));
        }
        return sb.toString();
    }

    /** 幂等启动；调用方可以反复调用（Activity 每次 onStart、服务每次 onStartCommand）。 */
    public void ensureStarted(Context app) {
        ensureStarted(app, Env.workspace(app), Prefs.mode(app));
    }

    /** @param ws Agent 的工作目录（进程 cwd），由首页设置决定 */
    public void ensureStarted(Context app, File ws) {
        ensureStarted(app, ws, Prefs.mode(app));
    }

    public void ensureStarted(Context app, File ws, Mode m) {
        synchronized (this) {
            if (state == State.STARTING || state == State.RUNNING) {
                return;
            }
            if (!PayloadInstaller.isInstalled(app)) {
                setState(State.FAILED, "运行时尚未安装，请回到启动页等待展开完成");
                return;
            }
            if (!Env.cli(app).isFile()) {
                setState(State.FAILED, "缺少 CodeBuddy CLI：" + Env.cli(app).getAbsolutePath());
                return;
            }
            if (m == Mode.BIONIC && !Env.node(app).isFile()) {
                setState(State.FAILED, "缺少 node 可执行文件：" + Env.node(app).getAbsolutePath());
                return;
            }
            if (m == Mode.DEBIAN && !DebianInstaller.isInstalled(app)) {
                setState(State.FAILED, "Debian 运行时尚未展开，请回到首页重新启动");
                return;
            }
            if (m == Mode.DEBIAN && !DebianInstaller.isHealthy(app)) {
                DebianInstaller.repair(app); // 先自愈一次（补执行位 / 重建软链）
            }
            if (m == Mode.DEBIAN && !DebianInstaller.isHealthy(app)) {
                // 缺件时 proot 只会报一句含糊的 ENOENT，这里先自检，直接说清楚缺什么
                setState(State.FAILED, "Debian 运行时自检未通过，请回首页重装运行时\n"
                        + DebianInstaller.verify(app));
                return;
            }
            setState(State.STARTING, "正在启动 CodeBuddy 服务…");
            workspace = ws;
            mode = m;
            final Context ctx = app.getApplicationContext();
            Thread t = new Thread(() -> startBlocking(ctx), "cb-runtime");
            t.setDaemon(true);
            t.start();
        }
    }

    private List<String> buildCommand(Context c, File cwd) {
        List<String> cmd = new ArrayList<>();
        if (mode == Mode.DEBIAN) {
            // proot + Ubuntu：CLI 用 Debian 里的 glibc node 跑，插件需要的 glibc 环境也就有了
            cmd.add(DebianInstaller.proot(c).getAbsolutePath());
            cmd.add("--link2symlink");
            cmd.add("-0");
            cmd.add("-r");
            cmd.add(DebianInstaller.rootfs(c).getAbsolutePath());
            cmd.add("-w");
            cmd.add("/workspace");
            cmd.add("-b");
            cmd.add("/dev");
            cmd.add("-b");
            cmd.add("/proc");
            cmd.add("-b");
            cmd.add("/sys");
            cmd.add("-b");
            cmd.add(cwd.getAbsolutePath() + ":/workspace");
            cmd.add("-b");
            cmd.add(android.os.Environment.getExternalStorageDirectory().getAbsolutePath() + ":/sdcard");
            cmd.add("-b");
            cmd.add(Env.cli(c).getParentFile().getParentFile().getAbsolutePath() + ":/opt/codebuddy");
            // 目录软链没能还原时的兜底：/usr/lib:/lib 这类 guest 内部 bind
            for (String bind : DebianInstaller.binds(c)) {
                cmd.add("-b");
                cmd.add(bind);
            }
            cmd.add("/usr/bin/env");
            cmd.add("-i");
            cmd.add("HOME=/root");
            cmd.add("PATH=/opt/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
            cmd.add("TERM=xterm-256color");
            cmd.add("LANG=C.UTF-8");
            cmd.add("LC_ALL=C.UTF-8");
            cmd.add("TMPDIR=/tmp");
            cmd.add("DISABLE_AUTOUPDATER=1");
            cmd.add("CODEBUDDY_NO_AUTO_UPDATE=1");
            cmd.add("/opt/node/bin/node");
            cmd.add("/opt/codebuddy/bin/codebuddy");
        } else {
            cmd.add(Env.node(c).getAbsolutePath());
            cmd.add(Env.cli(c).getAbsolutePath());
        }
        cmd.add("--serve");
        cmd.add("--port");
        cmd.add(String.valueOf(port));
        cmd.add("--host");
        cmd.add("127.0.0.1");
        cmd.add("--auth");
        cmd.add("none");
        return cmd;
    }

    private void startBlocking(Context c) {
        Process p = null;
        try {
            File cwd = workspace;
            if (cwd == null || !cwd.isDirectory()) {
                cwd = Env.workspace(c);
            }
            List<String> cmd = buildCommand(c, cwd);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(cwd);
            pb.redirectErrorStream(true);
            pb.environment().clear();
            if (mode == Mode.DEBIAN) {
                // proot 自己是 bionic 程序，只需要它自己的 .so；不要带 termux-exec 的 LD_PRELOAD
                java.util.Map<String, String> env = new java.util.HashMap<>();
                env.put("LD_LIBRARY_PATH", DebianInstaller.libDir(c).getAbsolutePath());
                env.put("PATH", "/system/bin:/system/xbin");
                env.put("HOME", cwd.getAbsolutePath());
                env.put("TMPDIR", Env.prefix(c).getAbsolutePath() + "/tmp");
                // proot 是宿主进程，它自己的临时文件默认落在宿主 /tmp（Android 上没有且不可写）
                env.put("PROOT_TMP_DIR", Env.prefix(c).getAbsolutePath() + "/tmp");
                // 部分 Android 内核禁 seccomp 加速，关掉它退回纯 ptrace，否则一启动就 abort
                env.put("PROOT_NO_SECCOMP", "1");
                // Termux 版 proot 默认去 /data/data/com.termux/... 找 loader，必须指到我们自己的
                env.put("PROOT_LOADER", DebianInstaller.loader(c).getAbsolutePath());
                pb.environment().putAll(env);
            } else {
                pb.environment().putAll(Env.build(c));
            }

            p = pb.start();
            synchronized (this) {
                process = p;
            }
            pump(p);

            long deadline = System.currentTimeMillis() + 180_000L;
            while (System.currentTimeMillis() < deadline) {
                if (!p.isAlive()) {
                    int code;
                    try {
                        code = p.exitValue();
                    } catch (IllegalThreadStateException e) {
                        code = -1;
                    }
                    synchronized (this) {
                        process = null;
                    }
                    setState(State.FAILED, failDetail(c, "服务进程已退出（code " + code + "）"));
                    return;
                }
                if (portOpen(port)) {
                    setState(State.RUNNING, "已就绪");
                    return;
                }
                Thread.sleep(250L);
            }
            setState(State.FAILED, failDetail(c, "启动超时（180 秒）"));
        } catch (Exception e) {
            setState(State.FAILED, failDetail(c, "启动失败：" + e.getMessage()));
            if (p != null) {
                p.destroy();
            }
            synchronized (this) {
                process = null;
            }
        }
    }

    private void pump(Process p) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()), 8192)) {
                String line;
                while ((line = r.readLine()) != null) {
                    appendLog(line);
                }
            } catch (IOException ignored) {
            }
        }, "cb-log");
        t.setDaemon(true);
        t.start();
    }

    private void appendLog(String line) {
        synchronized (log) {
            log.addLast(line);
            while (log.size() > LOG_CAPACITY) {
                log.removeFirst();
            }
        }
        List<Listener> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<>(listeners);
        }
        for (Listener l : snapshot) {
            main.post(() -> l.onLog(line));
        }
    }

    private static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void setState(State s, String m) {
        state = s;
        message = m == null ? "" : m;
        List<Listener> snapshot;
        synchronized (listeners) {
            snapshot = new ArrayList<>(listeners);
        }
        for (Listener l : snapshot) {
            main.post(() -> l.onState(s, m));
        }
    }

    public void stop() {
        Process p;
        synchronized (this) {
            p = process;
            process = null;
        }
        if (p != null) {
            p.destroy();
        }
        setState(State.STOPPED, "已停止");
    }
}
