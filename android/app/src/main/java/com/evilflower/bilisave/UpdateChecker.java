package com.evilflower.bilisave;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

/**
 * 检测 GitHub Releases 上是否有新版本。
 *
 * - 只读取公开的仓库发布信息（不发送 Cookie / 账号信息）
 * - 启动时自动检查：结果缓存 6 小时，避免每次启动都请求
 * - 手动检查：忽略节流；返回最新版本、更新说明、Release 页面与 APK 附件地址
 * - 与当前版本比较：SemVer 数值比较；内部开发版（dev.x.y）永远视为已领先，不提示更新
 */
public class UpdateChecker {

    public static final String REPO = "evil-flower/bili-saver";
    public static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";

    /** 自动检查最小间隔：6 小时 */
    private static final long AUTO_INTERVAL_MS = 6 * 3600 * 1000L;
    private static final String PREF = "bilisave";
    private static final String KEY_SKIP = "update_skip_ver";
    private static final String KEY_LAST = "update_last_check";

    private UpdateChecker() {}

    /** 当前安装包的 versionName（例如 1.2.0 / dev.0.3） */
    public static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** 用户选择「忽略此版本」 */
    public static void skip(Context ctx, String ver) {
        if (ver == null) return;
        String v = ver.trim();
        if (v.length() == 0) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_SKIP, v).apply();
        AppLog.i("Update", "用户忽略版本 " + v);
    }

    /**
     * 检查更新。manual=true 为手动检查（不节流、不套用忽略列表）。
     * 返回 JSON：
     *   ok, hasUpdate, current, latest, tag, name, notes, url, apk, apkName, size,
     *   publishedAt, dev, skip, throttle / msg
     */
    public static JSONObject check(Context ctx, boolean manual) {
        JSONObject out = new JSONObject();
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String cur = currentVersion(ctx);
        boolean dev = cur.startsWith("dev.");
        try {
            out.put("current", cur);
            out.put("dev", dev);
        } catch (Exception ignored) {}

        long now = System.currentTimeMillis();
        long last = sp.getLong(KEY_LAST, 0L);
        if (!manual && last > 0 && now - last < AUTO_INTERVAL_MS) {
            try {
                out.put("ok", true);
                out.put("hasUpdate", false);
                out.put("throttle", true);
            } catch (Exception ignored) {}
            return out;
        }

        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(API_LATEST).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "bili-saver/" + (cur.length() == 0 ? "unknown" : cur));
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            int code = c.getResponseCode();
            if (code != 200) {
                String msg;
                if (code == 404) msg = "暂未发布可检测的版本";
                else if (code == 403 || code == 429) msg = "请求过于频繁，请稍后再试";
                else msg = "检查失败（HTTP " + code + "）";
                AppLog.w("Update", "检查更新失败: HTTP " + code);
                sp.edit().putLong(KEY_LAST, now).apply();
                out.put("ok", false);
                out.put("msg", msg);
                return out;
            }
            InputStream in = c.getInputStream();
            String body = readAll(in);
            JSONObject d = new JSONObject(body);

            String tag = d.optString("tag_name", "");
            String latest = stripV(tag);
            String name = d.optString("name", "");
            String notes = d.optString("body", "");
            String url = d.optString("html_url", "");
            if (url.length() == 0) url = RELEASES_PAGE;
            String published = d.optString("published_at", "");

            String apk = "", apkName = "";
            long size = 0;
            JSONArray assets = d.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String an = a.optString("name", "");
                    if (an.toLowerCase().endsWith(".apk")) {
                        apk = a.optString("browser_download_url", "");
                        apkName = an;
                        size = a.optLong("size", 0);
                        break;
                    }
                }
            }

            boolean numericCur = cur.length() > 0 && Character.isDigit(cur.charAt(0));
            boolean newer = latest.length() > 0 && numericCur && compareVer(latest, cur) > 0;
            String skipVer = sp.getString(KEY_SKIP, "");
            boolean skipped = skipVer.length() > 0 && skipVer.equals(latest);
            boolean hasUpdate = !dev && newer && (manual || !skipped);

            sp.edit().putLong(KEY_LAST, now).apply();

            out.put("ok", true);
            out.put("hasUpdate", hasUpdate);
            out.put("latest", latest);
            out.put("tag", tag);
            out.put("name", name);
            out.put("notes", notes.length() > 4000 ? notes.substring(0, 4000) : notes);
            out.put("url", url);
            out.put("apk", apk);
            out.put("apkName", apkName);
            out.put("size", size);
            out.put("publishedAt", published);
            out.put("skip", skipped);
            AppLog.i("Update", "检查更新: 当前=" + cur + " 最新=" + latest
                    + " 是否有更新=" + hasUpdate + (skipped ? "（已忽略该版本）" : ""));
            return out;
        } catch (UnknownHostException e) {
            AppLog.w("Update", "检查更新失败: 无法联网");
            sp.edit().putLong(KEY_LAST, now).apply();
            putErr(out, "网络不可用，请检查网络后重试");
        } catch (SocketTimeoutException e) {
            AppLog.w("Update", "检查更新失败: 连接超时");
            sp.edit().putLong(KEY_LAST, now).apply();
            putErr(out, "连接超时，请稍后重试");
        } catch (Exception e) {
            AppLog.w("Update", "检查更新失败: " + e.getMessage());
            sp.edit().putLong(KEY_LAST, now).apply();
            putErr(out, "检查更新失败，请稍后重试");
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    private static void putErr(JSONObject out, String msg) {
        try {
            out.put("ok", false);
            out.put("msg", msg);
        } catch (Exception ignored) {}
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        char[] buf = new char[4096];
        int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        r.close();
        return sb.toString();
    }

    private static String stripV(String v) {
        if (v == null) return "";
        String s = v.trim();
        while (s.length() > 0 && (s.charAt(0) == 'v' || s.charAt(0) == 'V')) s = s.substring(1);
        return s;
    }

    /** 解析 X.Y.Z（忽略 -rc.1 / +build 等后缀），缺失部分补 0 */
    private static int[] parseVer(String v) {
        int[] out = new int[]{0, 0, 0};
        String s = stripV(v);
        int cut = s.length();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '.' && (c < '0' || c > '9')) { cut = i; break; }
        }
        s = s.substring(0, cut);
        if (s.length() == 0) return out;
        String[] p = s.split("\\.");
        for (int i = 0; i < 3 && i < p.length; i++) {
            try { out[i] = Integer.parseInt(p[i]); } catch (Exception ignored) {}
        }
        return out;
    }

    /** a > b 返回正数；相等返回 0；a < b 返回负数 */
    public static int compareVer(String a, String b) {
        int[] x = parseVer(a), y = parseVer(b);
        for (int i = 0; i < 3; i++) {
            if (x[i] != y[i]) return x[i] < y[i] ? -1 : 1;
        }
        return 0;
    }
}
