package com.evilflower.bilisave;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends android.app.Activity {

    private WebView web;
    private DownloadManager dm;
    private PowerManager.WakeLock wake;

    // 启动动画
    private SplashView splash;
    private boolean pageReady = false;
    private boolean pendingReveal = false;
    private boolean revealed = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(0xFFFFFFFF);
        w.setNavigationBarColor(0xFFFFFFFF);
        w.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        AppLog.init(getApplicationContext());
        AppLog.installCrashHandler();
        AppLog.i("App", "应用启动");
        dm = DownloadManager.get(this);

        web = new WebView(this);
        web.setBackgroundColor(0xFFF5F5F7);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadsImagesAutomatically(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                if (pendingReveal && !revealed) revealApp();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                try {
                    if (m != null && m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        AppLog.w("WebView", m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                    }
                } catch (Exception ignored) {}
                return false;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Native");

        // 冷启动（从桌面图标进入）播放启动动画；从分享进入或恢复重建时直接进应用
        final boolean showSplash = savedInstanceState == null
                && (getIntent() == null || getIntent().getAction() == null
                || Intent.ACTION_MAIN.equals(getIntent().getAction()));
        if (showSplash) {
            web.setAlpha(0f);
            web.setScaleX(1.06f);
            web.setScaleY(1.06f);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFFFFFFF);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (showSplash) {
            splash = new SplashView(this);
            splash.setClickable(true);                 // 动画期间挡住对 WebView 的触摸
            splash.setListener(new SplashView.Listener() {
                @Override
                public void onSplashAnimationEnd() {
                    runOnUiThread(MainActivity.this::onSplashAnimDone);
                }
            });
            root.addView(splash, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }
        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");

        // 从 B 站「分享」进来
        try {
            Intent it = getIntent();
            if (it != null && Intent.ACTION_SEND.equals(it.getAction())) {
                pendingText = it.getStringExtra(Intent.EXTRA_TEXT);
                AppLog.i("Share", "收到分享文本，长度 " + (pendingText == null ? 0 : pendingText.length()));
            }
        } catch (Exception ignored) {}
    }

    private void onSplashAnimDone() {
        AppLog.i("Splash", "启动动画结束");
        if (pageReady) {
            revealApp();
        } else {
            pendingReveal = true;
            // 兜底：页面加载异常也不能一直停在白屏
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (!revealed) revealApp();
            }, 1800);
        }
    }

    private void revealApp() {
        if (revealed || splash == null) return;
        revealed = true;
        pendingReveal = false;
        AppLog.i("Splash", "穿过电视进入应用");
        web.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        splash.animate().alpha(0f).setDuration(300).start();
        splash.postDelayed(() -> {
            try {
                if (splash != null && splash.getParent() instanceof FrameLayout) {
                    ((FrameLayout) splash.getParent()).removeView(splash);
                }
            } catch (Exception ignored) {}
            splash = null;
        }, 330);
    }

    private String pendingText = "";

    private static final int REQ_LOGIN = 1001;
    private static final int REQ_NOTIFY = 1002;

    /** 下载开始时请求通知权限（Android 13+）；拒绝也不影响下载，只是通知栏不显示进度 */
    private void ensureNotifyPermission() {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFY) {
            boolean ok = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            AppLog.i("Notify", ok ? "已允许通知权限" : "通知权限未允许，下载继续但通知栏不显示进度");
            if (ok && dm != null && dm.hasActiveWork()) DownloadService.start(this);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK) {
            runOnUiThread(() -> {
                try {
                    web.evaluateJavascript("window.__loginDone&&window.__loginDone()", null);
                } catch (Exception ignored) {}
                Toast.makeText(this, "登录成功", Toast.LENGTH_SHORT).show();
            });
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            pendingText = intent.getStringExtra(Intent.EXTRA_TEXT);
            AppLog.i("Share", "收到分享文本，长度 " + (pendingText == null ? 0 : pendingText.length()));
            if (web != null && pendingText != null) {
                web.evaluateJavascript("window.__shared&&window.__shared("
                        + JSONObject.quote(pendingText) + ")", null);
            }
        }
    }

    private void cb(String id, String json) {
        final String js = "window.__cb&&window.__cb('" + id + "'," + JSONObject.quote(json) + ")";
        runOnUiThread(() -> {
            try {
                web.evaluateJavascript(js, null);
            } catch (Exception ignored) {}
        });
    }

    private void acquireWake() {
        try {
            if (wake == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bilisave:dl");
                wake.setReferenceCounted(false);
            }
            if (!wake.isHeld()) wake.acquire(60 * 60 * 1000L);
        } catch (Exception ignored) {}
    }

    private void releaseWake() {
        try {
            if (wake != null && wake.isHeld()) wake.release();
        } catch (Exception ignored) {}
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.__back&&window.__back()", null);
    }

    private class Bridge {

        @JavascriptInterface
        public String tasks() {
            if (dm.runningCount() == 0) runOnUiThread(MainActivity.this::releaseWake);
            return dm.tasksJson();
        }

        @JavascriptInterface
        public String config() {
            return dm.configJson();
        }

        @JavascriptInterface
        public void parse(String id, String url) {
            new Thread(() -> {
                JSONObject r = BiliApi.parse(url);
                cb(id, r.toString());
            }).start();
        }

        @JavascriptInterface
        public void start(String id, String itemsJson) {
            runOnUiThread(MainActivity.this::ensureNotifyPermission);
            new Thread(() -> {
                String res;
                try {
                    JSONArray arr = new JSONArray(itemsJson);
                    res = dm.add(arr, null);
                    if (arr.length() > 0) runOnUiThread(MainActivity.this::acquireWake);
                } catch (Exception e) {
                    res = "{\"ok\":false,\"msg\":\"参数错误\"}";
                }
                cb(id, res);
            }).start();
        }

        @JavascriptInterface
        public void saveConfig(String cfgJson) {
            try {
                JSONObject o = new JSONObject(cfgJson);
                dm.saveConfig(o.optInt("threads", 8), o.optInt("maxTask", 2),
                        o.optInt("qn", 80), o.optBoolean("danmaku", false),
                        o.optBoolean("autoSave", true));
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void cancel(String id) {
            dm.cancel(id);
        }

        @JavascriptInterface
        public void retry(String id) {
            dm.retry(id);
        }

        @JavascriptInterface
        public void remove(String id) {
            dm.remove(id);
        }

        /** 删除已完成任务并同步删除原文件 */
        @JavascriptInterface
        public void deleteTask(String id, String taskId) {
            new Thread(() -> cb(id, dm.deleteTask(taskId).toString())).start();
        }

        @JavascriptInterface
        public void clearDone() {
            dm.clearDone();
        }

        @JavascriptInterface
        public void open(String uri) {
            if (uri == null || uri.length() == 0) return;
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                Uri u = Uri.parse(uri);
                String mime = uri.endsWith(".m4a") || uri.endsWith(".mp3") ? "audio/*" : "video/*";
                i.setDataAndType(u, mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                toast("没有能打开它的播放器");
            }
        }

        @JavascriptInterface
        public void share(String uri, String name) {
            if (uri == null || uri.length() == 0) return;
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType(uri.endsWith(".m4a") ? "audio/mp4" : "video/mp4");
                i.putExtra(Intent.EXTRA_STREAM, Uri.parse(uri));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, name));
            } catch (Exception e) {
                toast("分享失败");
            }
        }

        /** 打开外部链接（官网等） */
        @JavascriptInterface
        public void openUrl(String url) {
            if (url == null || url.length() == 0) return;
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "没有可打开链接的应用", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void toast(final String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void finish() {
            runOnUiThread(() -> {
                moveTaskToBack(true);
            });
        }

        @JavascriptInterface
        public void login() {
            runOnUiThread(() -> {
                Intent i = new Intent(MainActivity.this, LoginActivity.class);
                startActivityForResult(i, REQ_LOGIN);
            });
        }

        @JavascriptInterface
        public void logout() {
            dm.logout();
            final String js = "window.__loginDone&&window.__loginDone()";
            runOnUiThread(() -> {
                try {
                    web.evaluateJavascript(js, null);
                } catch (Exception ignored) {}
            });
        }

        /** 联网刷新一次账号信息（昵称、头像） */
        @JavascriptInterface
        public void refreshUser(String id) {
            new Thread(() -> {
                JSONObject nav = BiliApi.nav();
                if (nav.optBoolean("isLogin", false)) {
                    dm.saveCookie(dm.cookie, nav.optString("uname"), nav.optString("face"));
                }
                cb(id, nav.toString());
            }).start();
        }

        /** 我创建的收藏夹列表 */
        @JavascriptInterface
        public void favFolders(String id) {
            new Thread(() -> cb(id, BiliApi.favFolders().toString())).start();
        }

        /** 收藏夹内容（分页，pn 从 1 起） */
        @JavascriptInterface
        public void favItems(String id, String mediaId, String pn) {
            new Thread(() -> {
                String res;
                try {
                    res = BiliApi.favItems(Long.parseLong(mediaId),
                            Integer.parseInt(pn == null || pn.length() == 0 ? "1" : pn)).toString();
                } catch (Exception e) {
                    res = "{\"ok\":false,\"msg\":\"参数错误\"}";
                }
                cb(id, res);
            }).start();
        }

        /** 稍后再看列表 */
        @JavascriptInterface
        public void watchLater(String id) {
            new Thread(() -> cb(id, BiliApi.watchLater().toString())).start();
        }

        /** 观看历史（cursor 翻页） */
        @JavascriptInterface
        public void history(String id, String max, String viewAt, String business) {
            new Thread(() -> {
                String res;
                try {
                    long m = max == null || max.length() == 0 ? 0 : Long.parseLong(max);
                    long v = viewAt == null || viewAt.length() == 0 ? 0 : Long.parseLong(viewAt);
                    res = BiliApi.history(m, v, business == null ? "" : business).toString();
                } catch (Exception e) {
                    res = "{\"ok\":false,\"msg\":\"参数错误\"}";
                }
                cb(id, res);
            }).start();
        }

        /** 收藏夹列表不带 cid：进入下载确认页前按 bvid 取第 1P 的 cid（用于清晰度与体积预览） */
        @JavascriptInterface
        public void resolveCid(String id, String bvid) {
            new Thread(() -> {
                String res;
                try {
                    long cid = BiliApi.resolveCid(bvid == null ? "" : bvid);
                    JSONObject o = new JSONObject();
                    o.put("ok", cid > 0);
                    o.put("cid", cid);
                    res = o.toString();
                } catch (Exception e) {
                    res = "{\"ok\":false,\"msg\":\"视频信息获取失败\"}";
                }
                cb(id, res);
            }).start();
        }

        /** 这个视频实际可选的清晰度（HDR / 4K / 8K 都靠它） */
        @JavascriptInterface
        public void qualities(String id, String kind, String bvid, String cid, String ep) {
            new Thread(() -> {
                String res;
                try {
                    res = BiliApi.qualities(kind, bvid == null ? "" : bvid,
                            Long.parseLong(cid == null || cid.length() == 0 ? "0" : cid),
                            Long.parseLong(ep == null || ep.length() == 0 ? "0" : ep)).toString();
                } catch (Exception e) {
                    res = "{\"ok\":false}";
                }
                cb(id, res);
            }).start();
        }

        /** 某个清晰度的体积估算（下载前预览用） */
        @JavascriptInterface
        public void qualitySize(String id, String kind, String bvid, String cid, String ep, String qn) {
            new Thread(() -> {
                String res;
                try {
                    res = BiliApi.qualitySize(kind, bvid == null ? "" : bvid,
                            Long.parseLong(cid == null || cid.length() == 0 ? "0" : cid),
                            Long.parseLong(ep == null || ep.length() == 0 ? "0" : ep),
                            Integer.parseInt(qn == null || qn.length() == 0 ? "0" : qn)).toString();
                } catch (Exception e) {
                    res = "{\"ok\":false}";
                }
                cb(id, res);
            }).start();
        }

        /** 申请登录二维码 */
        @JavascriptInterface
        public void qrGenerate(String id) {
            new Thread(() -> cb(id, BiliApi.qrGenerate().toString())).start();
        }

        /** 轮询扫码状态 */
        @JavascriptInterface
        public void qrPoll(String id, String key) {
            new Thread(() -> cb(id, BiliApi.qrPoll(key).toString())).start();
        }

        /** 扫码成功后写入 Cookie 并校验 */
        @JavascriptInterface
        public void saveLogin(String id, String cookie) {
            new Thread(() -> {
                BiliApi.cookie = cookie;
                JSONObject nav = BiliApi.nav();
                if (nav.optBoolean("isLogin", false)) {
                    dm.saveCookie(cookie, nav.optString("uname"), nav.optString("face"));
                }
                cb(id, nav.toString());
            }).start();
        }

        /** 导出最近 24 小时日志为 zip（自动脱敏），返回 {ok,name,path,bytes,lines} */
        @JavascriptInterface
        public void exportLogs(String id) {
            new Thread(() -> {
                JSONObject res = AppLog.exportZip(MainActivity.this);
                if (res.optBoolean("ok", false)) {
                    AppLog.i("ExportLog", "已导出日志 " + res.optString("name")
                            + " (" + res.optInt("lines") + " 行, " + res.optLong("bytes") + " B)");
                } else {
                    AppLog.w("ExportLog", "导出失败: " + res.optString("msg"));
                }
                cb(id, res.toString());
            }).start();
        }

        /** 检查更新（manual=1 为手动检查，忽略节流与忽略列表） */
        @JavascriptInterface
        public void checkUpdate(String id, String manual) {
            new Thread(() -> {
                boolean m = "1".equals(manual) || "true".equals(manual);
                cb(id, UpdateChecker.check(MainActivity.this, m).toString());
            }).start();
        }

        /** 忽略某个版本（自动检查时不再提示） */
        @JavascriptInterface
        public void skipUpdate(String version) {
            UpdateChecker.skip(MainActivity.this, version);
        }

        @JavascriptInterface
        public String pendingText() {
            String t = pendingText == null ? "" : pendingText;
            pendingText = "";
            return t;
        }

        @JavascriptInterface
        public String qualityList() {            JSONArray arr = new JSONArray();
            int[][] qs = {{127, 0}, {126, 0}, {125, 0}, {120, 0}, {116, 0},
                    {112, 0}, {80, 0}, {74, 0}, {64, 0}, {32, 0}, {16, 0}};
            for (int[] q : qs) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("qn", q[0]);
                    o.put("name", BiliApi.qualityName(q[0]));
                    arr.put(o);
                } catch (Exception ignored) {}
            }
            return arr.toString();
        }
    }

    @Override
    protected void onDestroy() {
        releaseWake();
        super.onDestroy();
    }
}
