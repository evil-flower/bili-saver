package com.evilflower.bilisave;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * 一键登录：直接跳 B 站官方登录页（手机号/短信/密码都在这页），
 * 登录成功后从 CookieManager 自动抓 SESSDATA，直接写进配置。
 */
public class LoginActivity extends Activity {

    private WebView web;
    private ProgressBar bar;
    private TextView tip;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean finished = false;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (finished) return;
            checkCookie();
            handler.postDelayed(this, 700);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppLog.init(getApplicationContext());
        AppLog.i("Login", "打开一键登录页");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFFFFFFF);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setBackgroundColor(0xFFFB7299);
        int pad = (int) (getResources().getDisplayMetrics().density * 14);
        head.setPadding(pad, pad, pad, pad);

        tip = new TextView(this);
        tip.setText("B 站登录 · 成功后自动回填");
        tip.setTextColor(0xFFFFFFFF);
        tip.setTextSize(13);
        tip.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(tip);

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextColor(0xFFFFFFFF);
        close.setTextSize(13);
        close.setPadding(pad, 0, 0, 0);
        close.setOnClickListener(v -> finish());
        head.addView(close);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);

        FrameLayout box = new FrameLayout(this);
        web = new WebView(this);
        box.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (getResources().getDisplayMetrics().density * 2)));
        root.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setUserAgentString(BiliApi.MOBILE_UA);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                bar.setProgress(p);
                bar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                AppLog.i("Login", "登录页加载完成");
                checkCookie();
            }
        });

        web.loadUrl(BiliApi.LOGIN_URL);
        handler.postDelayed(poll, 800);
    }

    private void checkCookie() {
        if (finished) return;
        String all;
        try {
            CookieManager cm = CookieManager.getInstance();
            String a = cm.getCookie("https://www.bilibili.com");
            String b = cm.getCookie("https://passport.bilibili.com");
            all = (a == null ? "" : a) + "; " + (b == null ? "" : b);
        } catch (Exception e) {
            return;
        }
        String sess = BiliApi.pickCookie(all, "SESSDATA");
        if (sess.length() < 10) return;

        finished = true;
        handler.removeCallbacks(poll);
        AppLog.i("Login", "捕获到登录 Cookie，开始校验账号");

        StringBuilder sb = new StringBuilder();
        for (String k : new String[]{"SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid"}) {
            String v = BiliApi.pickCookie(all, k);
            if (v.length() > 0) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(k).append("=").append(v);
            }
        }
        final String cookie = sb.toString();
        BiliApi.cookie = cookie;

        runOnUiThread(() -> tip.setText("登录成功，正在校验账号…"));

        new Thread(() -> {
            org.json.JSONObject nav = BiliApi.nav();
            boolean ok = nav.optBoolean("isLogin", false);
            boolean netErr = nav.has("err");
            if (!ok && !netErr) {
                AppLog.w("Login", "登录校验未生效，等待重试");
                finished = false;
                BiliApi.cookie = "";
                runOnUiThread(() -> {
                    tip.setText("登录未生效，请再试一次");
                    handler.postDelayed(poll, 800);
                });
                return;
            }
            if (netErr) AppLog.w("Login", "登录校验网络异常: " + nav.optString("err"));
            AppLog.i("Login", "登录校验通过");
            String uname = nav.optString("uname");
            String face = nav.optString("face");
            DownloadManager dm = DownloadManager.get(LoginActivity.this);
            dm.saveCookie(cookie, uname, face);
            // 头像另开线程缓存到本地，不拖慢登录完成
            if (face.length() > 0) {
                final android.content.Context appCtx = getApplicationContext();
                new Thread(() -> AvatarCache.cache(appCtx, face)).start();
            }
            final String u = uname;
            runOnUiThread(() -> {
                tip.setText(u.length() > 0 ? ("已登录：" + u) : "登录成功");
                handler.postDelayed(() -> {
                    setResult(RESULT_OK, new Intent().putExtra("uname", u));
                    finish();
                }, 600);
            });
        }).start();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        finished = true;
        handler.removeCallbacks(poll);
        if (web != null) {
            try {
                web.stopLoading();
                web.destroy();
            } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
