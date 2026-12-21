package com.evilflower.bilisave;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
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

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends android.app.Activity {

    private WebView web;
    private DownloadManager dm;
    private PowerManager.WakeLock wake;

    // 启动动画
    private SplashView splash;
    private boolean pageReady = false;
    private boolean pendingReveal = false;
    private boolean revealed = false;
    private boolean warmDone = false;      // 首屏预热（提前渲染其他页面）完成
    // 剪贴板自动识别
    private String lastClipText = "";
    private String pendingClip = null;
    private long ignoreClipboardUntil = 0;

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
                maybeReveal();
                if (pendingClip != null) {
                    String pc = pendingClip;
                    pendingClip = null;
                    deliverClip(pc);
                } else {
                    checkClipboard();
                }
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
            // 正常情况下由首屏预热完成信号（warmDone）触发动画；预热异常时最多等 1s 兜底开播
            splash.postDelayed(() -> {
                if (splash != null) splash.start();
            }, 1000);
        }
        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");

        // 从 B 站「分享」进来
        try {
            Intent it = getIntent();
            if (it != null && Intent.ACTION_SEND.equals(it.getAction())) {
                pendingText = it.getStringExtra(Intent.EXTRA_TEXT);
                AppLog.i("Share", "收到分享文本，长度 " + (pendingText == null ? 0 : pendingText.length()));
                ignoreClipboardUntil = System.currentTimeMillis() + 2500;   // 分享进入优先，别被旧剪贴板抢走
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) checkClipboard();       // 回到前台拿到焦点时读一次剪贴板
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            if (web != null) web.postDelayed(this::checkClipboard, 350);
        } catch (Exception ignored) {}
    }

    /** 读取系统剪贴板文本交给页面识别（Android 10+ 仅前台有焦点时可读） */
    private void checkClipboard() {
        try {
            if (System.currentTimeMillis() < ignoreClipboardUntil) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            CharSequence cs = cd.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String text = cs.toString().trim();
            if (text.length() == 0 || text.length() > 2000) return;
            if (text.equals(lastClipText)) return;
            lastClipText = text;
            if (web == null || !pageReady) {
                pendingClip = text;
                return;
            }
            deliverClip(text);
        } catch (Exception ignored) {}
    }

    private void deliverClip(String text) {
        final String js = "window.__clipboard&&window.__clipboard(" + JSONObject.quote(text) + ")";
        runOnUiThread(() -> {
            try {
                if (web != null) web.evaluateJavascript(js, null);
            } catch (Exception ignored) {}
        });
    }

    private void onSplashAnimDone() {
        AppLog.i("Splash", "启动动画结束");
        pendingReveal = true;
        if (pageReady && warmDone) {
            revealApp();
            return;
        }
        if (pageReady) {
            // 页面已就绪、只等首屏预热回报：最多再等 500ms，避免白屏
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (!revealed) revealApp();
            }, 500);
        } else {
            // 兜底：页面加载异常也不能一直停在白屏
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (!revealed) revealApp();
            }, 1800);
        }
    }

    /** 启动动画已结束且页面、首屏预热都就绪时才揭示应用 */
    private void maybeReveal() {
        if (pendingReveal && pageReady && warmDone && !revealed) revealApp();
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
            ignoreClipboardUntil = System.currentTimeMillis() + 2500;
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

        /** 自定义下载：任意 http/https 直链 */
        @JavascriptInterface
        public void downloadUrl(String id, String url, String name) {
            runOnUiThread(MainActivity.this::ensureNotifyPermission);
            new Thread(() -> {
                String res = dm.addUrl(url, name);
                boolean ok = false;
                try { ok = new JSONObject(res).optBoolean("ok", false); } catch (Exception ignored) {}
                if (ok) runOnUiThread(MainActivity.this::acquireWake);
                cb(id, res);
            }).start();
        }

        @JavascriptInterface
        public void saveConfig(String cfgJson) {
            try {
                JSONObject o = new JSONObject(cfgJson);
                dm.saveConfig(o.optInt("threads", 8), o.optInt("maxTask", 2),
                        o.optInt("qn", 80), o.optBoolean("danmaku", false),
                        o.optBoolean("autoSave", true),
                        o.optString("codec", "auto"), o.optString("mode", "both"),
                        o.optString("danmakuMode", "burn"), o.optInt("dmOpacity", 100),
                        o.optInt("dmArea", 50));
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

        /** 按 content URI 的 MIME 或文件名后缀推断类型（自定义下载的文件可能是任意类型） */
        private String mimeOf(Uri u, String name) {
            String mime = null;
            try {
                if ("content".equals(u.getScheme())) mime = getContentResolver().getType(u);
            } catch (Exception ignored) {}
            if (mime == null || mime.length() == 0) mime = mimeFromName(name != null && name.length() > 0 ? name : u.toString());
            return mime;
        }

        private String mimeFromName(String name) {
            int dot = name.lastIndexOf('.');
            if (dot > 0 && dot < name.length() - 1) {
                String ext = name.substring(dot + 1).toLowerCase();
                try {
                    String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                    if (m != null && m.length() > 0) return m;
                } catch (Exception ignored) {}
            }
            return "*/*";
        }

        @JavascriptInterface
        public void open(String uri, String name) {
            if (uri == null || uri.length() == 0) return;
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                Uri u = Uri.parse(uri);
                i.setDataAndType(u, mimeOf(u, name));
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                toast("没有能打开它的应用");
            }
        }

        @JavascriptInterface
        public void share(String uri, String name) {
            if (uri == null || uri.length() == 0) return;
            try {
                Intent i = new Intent(Intent.ACTION_SEND);
                Uri u = Uri.parse(uri);
                i.setType(mimeOf(u, name));
                i.putExtra(Intent.EXTRA_STREAM, u);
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

        /** 是否正在播放启动动画（此时 WebView 不可见，可放心预热其他页面） */
        @JavascriptInterface
        public boolean splashShowing() {
            return splash != null && !revealed;
        }

        /** 首屏预热（提前渲染其他页面）完成，启动动画可以揭示应用了 */
        @JavascriptInterface
        public void warmDone() {
            runOnUiThread(() -> {
                warmDone = true;
                AppLog.i("Splash", "首屏预热完成");
                // WebView 加载/预热完成后再开播：图标先静态展示，动画期间不再被 WebView 抢 UI 线程
                // 预热回调后再留 100ms 让 WebView 收尾（onPageFinished / 剪贴板检查）落定，避免开播瞬间掉帧
                if (splash != null && !revealed) splash.postDelayed(() -> {
                    if (splash != null) splash.start();
                }, 100);
                maybeReveal();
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

        /** 联网刷新一次账号信息（昵称、头像；头像同时缓存到本地，离线/ CDN 不通时仍可显示） */
        @JavascriptInterface
        public void refreshUser(String id) {
            new Thread(() -> {
                JSONObject nav = BiliApi.nav();
                if (nav.optBoolean("isLogin", false)) {
                    String f = nav.optString("face");
                    dm.saveCookie(dm.cookie, nav.optString("uname"), f);
                    if (f.length() > 0) {
                        AvatarCache.cache(MainActivity.this, f);
                        try { nav.put("faceLocal", AvatarCache.dataUrl(MainActivity.this)); } catch (Exception ignored) {}
                    }
                }
                cb(id, nav.toString());
            }).start();
        }

        /** 一言（解析页底部的随机句子；失败由前端回退本地句库） */
        @JavascriptInterface
        public void hitokoto(String id) {
            new Thread(() -> cb(id, Hitokoto.fetch().toString())).start();
        }

        /** 启动时若只有远端头像地址、还没有本地缓存：补一次缓存并返回 faceLocal */
        @JavascriptInterface
        public void cacheAvatar(String id) {
            new Thread(() -> {
                String f = dm.face == null ? "" : dm.face;
                String out;
                try {
                    if (f.length() > 0) AvatarCache.cache(MainActivity.this, f);
                    out = "{\"faceLocal\":" + JSONObject.quote(
                            f.length() > 0 ? AvatarCache.dataUrl(MainActivity.this) : "") + "}";
                } catch (Exception e) {
                    out = "{\"faceLocal\":\"\"}";
                }
                cb(id, out);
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
        public void qualities(String id, String kind, String bvid, String cid, String ep, String aid) {
            new Thread(() -> {
                String res;
                try {
                    res = BiliApi.qualities(kind, bvid == null ? "" : bvid,
                            Long.parseLong(aid == null || aid.length() == 0 ? "0" : aid),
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
        public void qualitySize(String id, String kind, String bvid, String cid, String ep, String qn, String codec, String aid) {
            new Thread(() -> {
                String res;
                try {
                    res = BiliApi.qualitySize(kind, bvid == null ? "" : bvid,
                            Long.parseLong(aid == null || aid.length() == 0 ? "0" : aid),
                            Long.parseLong(cid == null || cid.length() == 0 ? "0" : cid),
                            Long.parseLong(ep == null || ep.length() == 0 ? "0" : ep),
                            Integer.parseInt(qn == null || qn.length() == 0 ? "0" : qn),
                            codec == null || codec.length() == 0 ? "auto" : codec).toString();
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
                    String f = nav.optString("face");
                    dm.saveCookie(cookie, nav.optString("uname"), f);
                    if (f.length() > 0) {
                        AvatarCache.cache(MainActivity.this, f);
                        try { nav.put("faceLocal", AvatarCache.dataUrl(MainActivity.this)); } catch (Exception ignored) {}
                    }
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

        /** 自动检查更新开关：noAuto=不再自动检查更新；noMinor=仅不再接收小版本更新（一级开启时生效） */
        @JavascriptInterface
        public void setUpdatePrefs(String noAuto, String noMinor) {
            UpdateChecker.setAutoPrefs(MainActivity.this,
                    "1".equals(noAuto) || "true".equals(noAuto),
                    "1".equals(noMinor) || "true".equals(noMinor));
        }

        // ---------------------------------------------------------------- 应用内下载更新 + 系统安装

        /** 下载新版本 APK 到 cache/update/（先试服务器备用地址，失败再试 GitHub 地址；支持 .part 续传） */
        @JavascriptInterface
        public void downloadUpdate(String id, String url, String fallback, String name) {
            new Thread(() -> {
                JSONObject res = new JSONObject();
                try {
                    String fn = safeUpdateName(name);
                    File dir = updateDir();
                    File out = new File(dir, fn);
                    File tmp = new File(dir, fn + ".part");
                    File[] olds = dir.listFiles();
                    if (olds != null) {
                        for (File o : olds) {
                            if (o != null && !o.getName().equals(fn) && !o.getName().equals(fn + ".part")) {
                                //noinspection ResultOfMethodCallIgnored
                                o.delete();
                            }
                        }
                    }
                    Exception last = null;
                    boolean ok = false;
                    // 优先走自建更新服务器（国内直连稳定），失败再回退 GitHub 下载地址
                    String[] urls = {fallback, url};
                    for (String u : urls) {
                        if (u == null || u.length() == 0) continue;
                        try {
                            downloadUpdateFile(u, tmp);
                            if (out.exists()) //noinspection ResultOfMethodCallIgnored
                                out.delete();
                            if (!tmp.renameTo(out)) throw new Exception("保存安装包失败");
                            ok = true;
                            break;
                        } catch (Exception e) {
                            last = e;
                            AppLog.w("UpdateDl", "下载失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                        }
                    }
                    if (!ok) throw last != null ? last : new Exception("下载失败");
                    res.put("ok", true);
                    res.put("name", fn);
                    res.put("bytes", out.length());
                    AppLog.i("UpdateDl", "更新包下载完成 " + fn + " (" + out.length() + " B)");
                } catch (Exception e) {
                    try {
                        res.put("ok", false);
                        res.put("msg", e.getMessage() == null ? "下载失败" : e.getMessage());
                    } catch (Exception ignored) {}
                }
                cb(id, res.toString());
            }).start();
        }

        /** 下载完成：请求系统安装器安装新版本（无「安装未知应用」权限时先跳到授权页） */
        @JavascriptInterface
        public void installUpdate(String id, String name) {
            runOnUiThread(() -> {
                JSONObject res = new JSONObject();
                try {
                    String fn = safeUpdateName(name);
                    File f = new File(updateDir(), fn);
                    if (!f.isFile() || f.length() == 0) {
                        res.put("ok", false);
                        res.put("msg", "安装包不存在，请重新下载");
                        cb(id, res.toString());
                        return;
                    }
                    if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                        res.put("ok", false);
                        res.put("needPermission", true);
                        res.put("msg", "请允许本应用安装未知应用后，再点一次「安装更新」");
                        cb(id, res.toString());
                        return;
                    }
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(Uri.parse("content://" + UpdateProvider.AUTHORITY + "/" + fn),
                            "application/vnd.android.package-archive");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    AppLog.i("UpdateDl", "已启动系统安装器 " + fn + " (" + f.length() + " B)");
                    res.put("ok", true);
                } catch (Exception e) {
                    try {
                        res.put("ok", false);
                        res.put("msg", "无法启动系统安装器");
                    } catch (Exception ignored) {}
                    AppLog.w("UpdateDl", "启动安装失败: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                }
                cb(id, res.toString());
            });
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

    // ---------------------------------------------------------------- 应用内更新下载辅助

    private File updateDir() {
        File d = new File(getCacheDir(), "update");
        if (!d.isDirectory()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        return d;
    }

    private static String safeUpdateName(String name) {
        String s = name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.startsWith(".")) s = "u" + s;
        if (s.length() == 0 || s.equalsIgnoreCase("u.apk")) s = "update.apk";
        if (!s.toLowerCase().endsWith(".apk")) s = s + ".apk";
        return s;
    }

    private void notifyUpdProgress(long done, long total) {
        final String js = "window.__updProgress&&window.__updProgress(" + done + "," + total + ")";
        runOnUiThread(() -> {
            try {
                if (web != null) web.evaluateJavascript(js, null);
            } catch (Exception ignored) {}
        });
    }

    /** 下载一个更新包到 tmp（支持断点续传），完成后由调用方改名为正式文件 */
    private void downloadUpdateFile(String url, File tmp) throws Exception {
        long have = tmp.isFile() ? tmp.length() : 0;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "bili-saver/" + UpdateChecker.currentVersion(this));
        c.setRequestProperty("Accept", "*/*");
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        boolean append;
        if (code == 206 && have > 0) {
            append = true;
        } else if (code == 200) {
            append = false;
            have = 0;
        } else {
            c.disconnect();
            throw new Exception("HTTP " + code);
        }
        long clen = c.getContentLengthLong();
        long all = clen > 0 ? (append ? have + clen : clen) : 0;
        InputStream in = c.getInputStream();
        FileOutputStream fos = new FileOutputStream(tmp, append);
        byte[] buf = new byte[64 * 1024];
        int n;
        long done = append ? have : 0;
        long lastNotify = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastNotify > 180) {
                    lastNotify = now;
                    notifyUpdProgress(done, all);
                }
            }
            fos.flush();
        } finally {
            try { fos.close(); } catch (Exception ignored) {}
            try { in.close(); } catch (Exception ignored) {}
            c.disconnect();
        }
        if (all > 0 && done < all) throw new Exception("下载未完成");
        notifyUpdProgress(done, all > 0 ? all : done);
    }

    @Override
    protected void onDestroy() {
        releaseWake();
        super.onDestroy();
    }
}
