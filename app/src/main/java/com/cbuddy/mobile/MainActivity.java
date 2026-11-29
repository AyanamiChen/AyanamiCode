package com.cbuddy.mobile;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 固定首页 + 启动页 + CodeBuddy 自带 Web UI 外壳。
 *
 * <p>首页不自动启动服务：显示运行状态、工作目录、系统信息和最近用过的目录，
 * 用户点「启动 CodeBuddy」后才展开运行时并拉起本机服务。
 */
public class MainActivity extends Activity implements Runtime.Listener {

    private static final String TAG = "CodeBuddyMobile";

    private static final int REQ_FILE = 4101;

    private static final int SCREEN_HOME = 0;
    private static final int SCREEN_BOOT = 1;
    private static final int SCREEN_WEB = 2;

    private static final int STEP_ENV = 0;
    private static final int STEP_PAYLOAD = 1;
    private static final int STEP_SERVER = 2;
    private static final int STEP_UI = 3;

    private static final int ST_PENDING = 0;
    private static final int ST_ACTIVE = 1;
    private static final int ST_DONE = 2;
    private static final int ST_ERROR = 3;

    private static final String[] STEP_LABELS = {
            "检查运行环境", "展开运行环境", "启动 CodeBuddy 服务", "载入界面"
    };

    private int screen = SCREEN_HOME;

    private ScrollView homeRoot;
    private FrameLayout webContainer;
    private LinearLayout bootRoot;

    private TextView homeDot;
    private TextView homeState;
    private TextView homeSub;
    private TextView homePrimary;
    private TextView homeSecondary;
    private TextView homeWs;
    private TextView homeWsChange;
    private TextView rtBionic;
    private TextView rtDebian;
    private TextView rtHint;
    private String installLabel = "";
    private TextView sysDevice;
    private TextView sysRes;
    private TextView sysRt;
    private LinearLayout recentsBox;
    private TextView recentsEmpty;

    private TextView bootStatus;
    private TextView bootDetail;
    private TextView bootError;
    private TextView bootRetry;
    private TextView bootBack;
    private ProgressBar bootBar;
    private RingView bootRing;
    private ImageView bootIcon;
    private TextView bootWordmark;
    private TextView bootSub;
    private TextView bootWatermark;
    private ImageView homeMark;
    private boolean homeIntroPlayed;
    private final TextView[] steps = new TextView[4];

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private boolean pendingReload;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        homeRoot = findViewById(R.id.home_root);
        webContainer = findViewById(R.id.web_container);
        bootRoot = findViewById(R.id.boot_root);

        homeDot = findViewById(R.id.home_dot);
        homeState = findViewById(R.id.home_state);
        homeSub = findViewById(R.id.home_sub);
        homePrimary = findViewById(R.id.home_primary);
        homeSecondary = findViewById(R.id.home_secondary);
        homeWs = findViewById(R.id.home_ws);
        homeWsChange = findViewById(R.id.home_ws_change);
        rtBionic = findViewById(R.id.rt_bionic);
        rtDebian = findViewById(R.id.rt_debian);
        rtHint = findViewById(R.id.rt_hint);
        sysDevice = findViewById(R.id.home_sys_device);
        sysRes = findViewById(R.id.home_sys_res);
        sysRt = findViewById(R.id.home_sys_rt);
        recentsBox = findViewById(R.id.home_recents);
        recentsEmpty = findViewById(R.id.home_recents_empty);

        bootStatus = findViewById(R.id.boot_status);
        bootDetail = findViewById(R.id.boot_detail);
        bootError = findViewById(R.id.boot_error);
        bootRetry = findViewById(R.id.boot_retry);
        bootBack = findViewById(R.id.boot_back);
        bootBar = findViewById(R.id.boot_bar);
        bootRing = findViewById(R.id.boot_ring);
        bootIcon = findViewById(R.id.boot_icon);
        bootWordmark = findViewById(R.id.boot_wordmark);
        bootSub = findViewById(R.id.boot_sub);
        bootWatermark = findViewById(R.id.boot_watermark);
        homeMark = findViewById(R.id.home_mark);
        steps[STEP_ENV] = findViewById(R.id.step_1);
        steps[STEP_PAYLOAD] = findViewById(R.id.step_2);
        steps[STEP_SERVER] = findViewById(R.id.step_3);
        steps[STEP_UI] = findViewById(R.id.step_4);

        homePrimary.setOnClickListener(v -> onPrimary());
        homeSecondary.setOnClickListener(v -> {
            Runtime.get().stop();
            refreshHome();
        });
        homeWsChange.setOnClickListener(v -> pickWorkspace());
        rtBionic.setOnClickListener(v -> selectMode(Runtime.Mode.BIONIC));
        rtDebian.setOnClickListener(v -> selectMode(Runtime.Mode.DEBIAN));
        bootBack.setOnClickListener(v -> showHome());
        bootRetry.setOnClickListener(v -> {
            Runtime.get().stop();
            showBoot();
            beginBoot();
        });

        initWebView();
        Runtime.get().addListener(this);
        refreshHome();
        showHome();
        playHomeIntro();
    }

    // ------------------------------------------------------------ 首页

    private void onPrimary() {
        if (Runtime.get().isRunning()) {
            showWeb();
            return;
        }
        if (!Storage.hasPermission(this)) {
            Storage.requestPermission(this);
            return;
        }
        startFlow();
    }

    private void startFlow() {
        File ws = Env.workspace(this);
        if (!Storage.ensureDir(ws)) {
            toast("无法访问工作目录：" + ws.getAbsolutePath());
            return;
        }
        showBoot();
        beginBoot();
    }

    private void pickWorkspace() {
        if (!Storage.hasPermission(this)) {
            Storage.requestPermission(this);
            return;
        }
        File start = new File(Prefs.workspace(this));
        DirPicker.show(this, start, dir -> {
            if (!Storage.ensureDir(dir)) {
                toast("无法访问：" + dir.getAbsolutePath());
                return;
            }
            Prefs.setWorkspace(this, dir.getAbsolutePath());
            refreshHome();
            if (Runtime.get().isRunning()) {
                toast("工作目录已保存，停止并重新启动后生效");
            }
        });
    }

    private void selectMode(Runtime.Mode mode) {
        if (Prefs.mode(this) == mode) {
            return;
        }
        Prefs.setMode(this, mode);
        refreshHome();
        if (Runtime.get().isRunning()) {
            toast("运行时已切换，停止服务后重新启动生效");
        } else if (mode == Runtime.Mode.DEBIAN && !DebianInstaller.isInstalled(this)) {
            toast("下次启动会展开 Debian 运行时（约 280MB）");
        }
    }

    private void styleChip(TextView v, boolean selected) {
        v.setBackgroundResource(selected ? R.drawable.bg_primary : R.drawable.bg_ghost);
        v.setTextColor(getColor(selected ? R.color.bg : R.color.text_soft));
    }

    private void refreshHome() {
        homeWs.setText(Prefs.workspace(this));

        Runtime.Mode mode = Prefs.mode(this);
        styleChip(rtBionic, mode == Runtime.Mode.BIONIC);
        styleChip(rtDebian, mode == Runtime.Mode.DEBIAN);
        rtHint.setText(mode == Runtime.Mode.DEBIAN ? R.string.rt_hint_debian : R.string.rt_hint_bionic);

        Runtime.State st = Runtime.get().state();
        switch (st) {
            case RUNNING:
                homeDot.setTextColor(getColor(R.color.ok));
                homeState.setText(R.string.home_running);
                homeSub.setText(R.string.home_sub_running);
                homePrimary.setText(R.string.home_open);
                homeSecondary.setVisibility(View.VISIBLE);
                break;
            case STARTING:
                homeDot.setTextColor(getColor(R.color.accent));
                homeState.setText(R.string.home_starting);
                homeSub.setText(R.string.boot_starting);
                homePrimary.setText(R.string.home_starting);
                homeSecondary.setVisibility(View.GONE);
                break;
            case FAILED:
                homeDot.setTextColor(getColor(R.color.error));
                homeState.setText(R.string.boot_failed);
                homeSub.setText(Runtime.get().message());
                homePrimary.setText(R.string.retry);
                homeSecondary.setVisibility(View.GONE);
                break;
            default:
                homeDot.setTextColor(getColor(R.color.text_faint));
                homeState.setText(R.string.home_not_running);
                homeSub.setText(R.string.home_sub_idle);
                homePrimary.setText(R.string.home_start);
                homeSecondary.setVisibility(View.GONE);
                break;
        }

        renderRecents();

        sysDevice.setText(SystemInfo.device());
        sysRes.setText(SystemInfo.resources(this));
        final String cached = SystemInfo.cachedRuntime();
        if (cached != null) {
            sysRt.setText(cached);
            return;
        }
        sysRt.setText("运行时检测中…");
        new Thread(() -> {
            final String info = SystemInfo.runtime(this);
            ui(() -> sysRt.setText(info));
        }, "cb-sysinfo").start();
    }

    private void renderRecents() {
        recentsBox.removeAllViews();
        List<Prefs.Recent> list = Prefs.recents(this);
        recentsEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        for (Prefs.Recent r : list) {
            recentsBox.addView(buildRecentRow(r));
        }
    }

    private View buildRecentRow(Prefs.Recent r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundResource(R.drawable.bg_card);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView path = new TextView(this);
        path.setText(r.path);
        path.setTextColor(getColor(R.color.text));
        path.setTextSize(11.5f);
        path.setTypeface(Typeface.MONOSPACE);
        path.setMaxLines(2);
        path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        col.addView(path);

        TextView meta = new TextView(this);
        meta.setText(ago(r.time) + " · 点击用它启动");
        meta.setTextColor(getColor(R.color.text_faint));
        meta.setTextSize(10f);
        meta.setPadding(0, dp(4), 0, 0);
        col.addView(meta);

        row.setOnClickListener(v -> {
            Prefs.setWorkspace(this, r.path);
            refreshHome();
            if (Runtime.get().isRunning()) {
                toast("工作目录已切换，停止并重新启动后生效");
            } else {
                onPrimary();
            }
        });
        return row;
    }

    private static String ago(long time) {
        long d = System.currentTimeMillis() - time;
        if (d < 60_000L) {
            return "刚刚";
        }
        if (d < 3_600_000L) {
            return (d / 60_000L) + " 分钟前";
        }
        if (d < 86_400_000L) {
            return (d / 3_600_000L) + " 小时前";
        }
        return (d / 86_400_000L) + " 天前";
    }

    // ------------------------------------------------------------ 界面切换

    private void showHome() {
        screen = SCREEN_HOME;
        homeRoot.setVisibility(View.VISIBLE);
        bootRoot.setVisibility(View.GONE);
        webContainer.setVisibility(View.GONE);
        refreshHome();
    }

    private void showBoot() {
        screen = SCREEN_BOOT;
        homeRoot.setVisibility(View.GONE);
        webContainer.setVisibility(View.GONE);
        bootRoot.setVisibility(View.VISIBLE);
        bootError.setVisibility(View.GONE);
        bootRetry.setVisibility(View.GONE);
        bootDetail.setVisibility(View.GONE);
        bootBar.setVisibility(View.GONE);
        bootRing.setSpinning(true);
        for (int i = 0; i < steps.length; i++) {
            setStep(i, ST_PENDING);
        }
        playBootIntro();
    }

    /** 开屏动画：icon 弹入 → 字标上浮 → 圆环淡入 → 水印浮现。 */
    private void playBootIntro() {
        bootIcon.setAlpha(0f);
        bootIcon.setScaleX(0.7f);
        bootIcon.setScaleY(0.7f);
        bootIcon.setTranslationY(dp(12));
        bootIcon.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(540).setInterpolator(new OvershootInterpolator(1.15f)).start();

        bootWordmark.setAlpha(0f);
        bootWordmark.setTranslationY(dp(10));
        bootWordmark.animate().alpha(1f).translationY(0f)
                .setStartDelay(150).setDuration(380)
                .setInterpolator(new DecelerateInterpolator()).start();

        bootSub.setAlpha(0f);
        bootSub.animate().alpha(1f).setStartDelay(240).setDuration(320).start();

        bootRing.setAlpha(0f);
        bootRing.animate().alpha(1f).setStartDelay(280).setDuration(320).start();

        bootWatermark.setAlpha(0f);
        bootWatermark.animate().alpha(0.3f).setStartDelay(430).setDuration(520).start();
    }

    /** 首页开屏：内容整体上浮淡入，图标单独弹一下。只在冷启动播一次。 */
    private void playHomeIntro() {
        if (homeIntroPlayed) {
            return;
        }
        homeIntroPlayed = true;
        if (homeRoot.getChildCount() > 0) {
            View content = homeRoot.getChildAt(0);
            content.setAlpha(0f);
            content.setTranslationY(dp(16));
            content.animate().alpha(1f).translationY(0f)
                    .setDuration(420).setInterpolator(new DecelerateInterpolator()).start();
        }
        homeMark.setAlpha(0f);
        homeMark.setScaleX(0.55f);
        homeMark.setScaleY(0.55f);
        homeMark.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(140).setDuration(560)
                .setInterpolator(new OvershootInterpolator(1.3f)).start();
    }

    private void showWeb() {
        if (web == null) {
            return;
        }
        screen = SCREEN_WEB;
        String url = "http://127.0.0.1:" + Runtime.get().port() + "/";
        if (web.getUrl() == null) {
            web.loadUrl(url);
        }
        homeRoot.setVisibility(View.GONE);
        bootRoot.setVisibility(View.GONE);
        webContainer.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------ 启动流程

    private void beginBoot() {
        setStep(STEP_ENV, ST_ACTIVE);
        bootStatus.setText(R.string.boot_checking);
        bootBar.setVisibility(View.GONE);

        boolean payloadReady = PayloadInstaller.isInstalled(this);
        boolean debianReady = Prefs.mode(this) != Runtime.Mode.DEBIAN
                || DebianInstaller.isInstalled(this);
        if (payloadReady && debianReady) {
            setStep(STEP_ENV, ST_DONE);
            setStep(STEP_PAYLOAD, ST_DONE);
            setStep(STEP_SERVER, ST_ACTIVE);
            bootStatus.setText(R.string.boot_starting);
            startRuntimeService();
            Runtime.get().ensureStarted(getApplicationContext(), Env.workspace(this), Prefs.mode(this));
            return;
        }

        Thread t = new Thread(this::installThenStart, "cb-install");
        t.setDaemon(true);
        t.start();
    }

    private void installThenStart() {
        try {
            ui(() -> {
                setStep(STEP_ENV, ST_DONE);
                setStep(STEP_PAYLOAD, ST_ACTIVE);
                bootBar.setVisibility(View.VISIBLE);
                bootBar.setProgress(0);
                bootDetail.setVisibility(View.VISIBLE);
            });

            if (!PayloadInstaller.isInstalled(this)) {
                installLabel = getString(R.string.boot_expanding);
                ui(() -> {
                    bootStatus.setText(R.string.boot_expanding);
                    bootDetail.setText("首次启动需要展开约 435MB 运行环境，只做一次。");
                });
                PayloadInstaller.install(this, this::onInstallProgress);
            }

            if (Prefs.mode(this) == Runtime.Mode.DEBIAN && !DebianInstaller.isInstalled(this)) {
                installLabel = getString(R.string.boot_expanding_debian);
                ui(() -> {
                    bootStatus.setText(R.string.boot_expanding_debian);
                    bootDetail.setText("Debian 运行时（Ubuntu + glibc node）约 280MB，只做一次。");
                    bootBar.setProgress(0);
                });
                DebianInstaller.install(this, this::onInstallProgress);
            }

            ui(() -> {
                setStep(STEP_PAYLOAD, ST_DONE);
                setStep(STEP_SERVER, ST_ACTIVE);
                bootStatus.setText(R.string.boot_starting);
                bootBar.setVisibility(View.GONE);
                bootDetail.setVisibility(View.GONE);
            });
            startRuntimeService();
            Runtime.get().ensureStarted(getApplicationContext(), Env.workspace(this), Prefs.mode(this));
        } catch (Throwable e) {
            Log.e(TAG, "展开运行环境失败", e);
            ui(() -> fail("展开运行环境失败：" + e));
        }
    }

    private void onInstallProgress(int pct, String detail) {
        ui(() -> {
            if (pct >= 0) {
                bootBar.setProgress(pct);
                bootStatus.setText(installLabel + "  " + pct + "%");
            } else {
                bootStatus.setText(detail);
            }
            bootDetail.setText(detail + "  " + (pct >= 0 ? pct + "%" : ""));
        });
    }

    private void markReady() {
        setStep(STEP_ENV, ST_DONE);
        setStep(STEP_PAYLOAD, ST_DONE);
        setStep(STEP_SERVER, ST_DONE);
        setStep(STEP_UI, ST_DONE);
        bootStatus.setText(R.string.boot_ready);
        bootRing.setSpinning(false);
        bootBar.setVisibility(View.GONE);
        bootDetail.setVisibility(View.GONE);
        bootError.setVisibility(View.GONE);
        bootRetry.setVisibility(View.GONE);
    }

    private void fail(String message) {
        setStep(STEP_SERVER, ST_ERROR);
        bootStatus.setText(R.string.boot_failed);
        bootRing.setSpinning(false);
        bootBar.setVisibility(View.GONE);
        bootError.setText(message);
        bootError.setVisibility(View.VISIBLE);
        bootRetry.setVisibility(View.VISIBLE);
        bootBack.setVisibility(View.VISIBLE);
    }

    private void setStep(int index, int state) {
        TextView v = steps[index];
        String label = STEP_LABELS[index];
        switch (state) {
            case ST_ACTIVE:
                v.setText("◐  " + label);
                v.setTextColor(getColor(R.color.accent));
                break;
            case ST_DONE:
                v.setText("✓  " + label);
                v.setTextColor(getColor(R.color.text_dim));
                break;
            case ST_ERROR:
                v.setText("✕  " + label);
                v.setTextColor(getColor(R.color.error));
                break;
            default:
                v.setText("○  " + label);
                v.setTextColor(getColor(R.color.text_faint));
                break;
        }
    }

    private void ui(Runnable r) {
        runOnUiThread(r);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    // ------------------------------------------------------------ 运行时回调

    @Override
    public void onState(Runtime.State state, String message) {
        switch (state) {
            case STARTING:
                if (screen == SCREEN_BOOT) {
                    setStep(STEP_SERVER, ST_ACTIVE);
                    bootStatus.setText(R.string.boot_starting);
                }
                break;
            case RUNNING:
                Prefs.touchRecent(this, Prefs.workspace(this));
                markReady();
                if (screen == SCREEN_BOOT) {
                    showWeb();
                }
                break;
            case FAILED:
                if (screen == SCREEN_BOOT) {
                    fail(message == null ? "未知错误" : message);
                } else {
                    refreshHome();
                }
                break;
            default:
                break;
        }
    }

    @Override
    public void onLog(String line) {
        Log.d(TAG, line);
    }

    private void startRuntimeService() {
        Intent svc = new Intent(this, RuntimeService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc);
            } else {
                startService(svc);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "无法启动前台服务，改为仅进程内运行", e);
        }
    }

    // ------------------------------------------------------------ 权限

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != Storage.REQ_PERMISSION) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            // 之前没有权限时可能退回了应用私有目录，拿到权限后换回 /sdcard/CodeBuddy
            String ws = Prefs.workspace(this);
            if (ws.startsWith(getFilesDir().getAbsolutePath())) {
                Prefs.setWorkspace(this, Storage.defaultWorkspace(this).getAbsolutePath());
            }
            refreshHome();
            if (screen == SCREEN_HOME && !Runtime.get().isRunning()) {
                startFlow();
            }
        } else {
            toast("没有存储权限，将退回应用私有目录");
            File fallback = new File(getFilesDir(), "workspace");
            //noinspection ResultOfMethodCallIgnored
            fallback.mkdirs();
            Prefs.setWorkspace(this, fallback.getAbsolutePath());
            refreshHome();
        }
    }

    // ------------------------------------------------------------ WebView

    private void initWebView() {
        web = new WebView(this);
        webContainer.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }
        s.setUserAgentString(s.getUserAgentString() + " CodeBuddyMobile/1.0");

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(Uri.parse(url));
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType("*/*");
                pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(pick, "选择文件"), REQ_FILE);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                request.deny();
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimeType, long contentLength) {
                try {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    String name = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    if (dm != null) {
                        dm.enqueue(req);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "下载失败", e);
                }
            }
        });
    }

    private boolean handleUrl(Uri uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!scheme.equals("http") && !scheme.equals("https")) {
            openExternal(uri, false);
            return true;
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        if (host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]")) {
            return false;
        }
        if (host.endsWith("codebuddy.ai") || host.endsWith("tencent.com") || host.endsWith("qq.com")) {
            return false;
        }
        boolean authHost = host.contains("google") || host.contains("apple") || host.contains("microsoft");
        openExternal(uri, authHost);
        return true;
    }

    private void openExternal(Uri uri, boolean afterAuth) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, uri);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            if (afterAuth) {
                pendingReload = true;
            }
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "没有可处理该链接的应用: " + uri, e);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE) {
            if (fileCallback == null) {
                super.onActivityResult(requestCode, resultCode, data);
                return;
            }
            List<Uri> uris = new ArrayList<>();
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                        uris.add(data.getClipData().getItemAt(i).getUri());
                    }
                } else if (data.getData() != null) {
                    uris.add(data.getData());
                }
            }
            fileCallback.onReceiveValue(uris.isEmpty() ? null : uris.toArray(new Uri[0]));
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingReload && screen == SCREEN_WEB) {
            pendingReload = false;
            if (web != null) {
                web.reload();
            }
        }
        if (screen == SCREEN_HOME) {
            refreshHome();
        }
    }

    @Override
    public void onBackPressed() {
        if (screen == SCREEN_WEB) {
            if (web != null && web.canGoBack()) {
                web.goBack();
            } else {
                showHome();
            }
            return;
        }
        if (screen == SCREEN_BOOT) {
            showHome();
            return;
        }
        moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        Runtime.get().removeListener(this);
        super.onDestroy();
    }
}
