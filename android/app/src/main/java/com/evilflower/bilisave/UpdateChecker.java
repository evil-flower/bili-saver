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
 * 检查是否有新版本。
 *
 * 检查顺序：
 *   1) 先查 GitHub Releases（api.github.com，原有方式）
 *   2) GitHub 查不到 / 失败（网络不通、超时、非 200、解析失败等）时，
 *      回退到自建更新服务器：http://47.104.82.215/bili-saver/update.json
 * 更新服务器清单（update.json）格式：
 *   {
 *     "version": "1.4.0",
 *     "tag": "v1.4.0",
 *     "name": "bili-saver v1.4.0",
 *     "notes": "- 新增：...\n- 修复：...",
 *     "apk": "http://47.104.82.215/bili-saver/bili-saver-1.4.0.apk",   // 可写绝对地址或相对本目录的文件名
 *     "apkName": "1.4.0.apk",
 *     "size": 185967,
 *     "publishedAt": "2026-12-18T09:38:57Z"
 *   }
 *
 * - 只读取公开信息（不发送 Cookie / 账号信息）
 * - 自动检查：每次启动都检查（无时间间隔限制）；用户点过「忽略此版本」的版本不再自动弹出，
 *   其它情况（包括点「稍后」）下次启动会继续弹出；手动检查不受忽略列表限制
 * - 版本大小：开发版默认低于所有正式版（例如 dev.0.6 < 1.4.0），所以开发版也能检查到并提示
 *   最新的正式版更新，方便验证检查更新流程
 */
public class UpdateChecker {

    public static final String REPO = "evil-flower/bili-saver";
    public static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";
    /** 自建更新服务器（GitHub 不可用时的回退源） */
    public static final String SERVER_BASE = "http://47.104.82.215/bili-saver/";
    public static final String SERVER_MANIFEST = SERVER_BASE + "update.json";

    private static final String PREF = "bilisave";
    private static final String KEY_SKIP = "update_skip_ver";
    private static final String KEY_NO_AUTO = "update_no_auto";     // 不再自动检查更新
    private static final String KEY_NO_MINOR = "update_no_minor";   // 仅不再接收小版本更新（一级开启时生效；只过滤大.中相同、小版本号增加的更新）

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

    /** 自动检查开关：noAuto=不再自动检查更新；noMinor=仅不再接收小版本更新（仅 noAuto 开启时生效；1.5.x→1.6.x 照常提示） */
    public static void setAutoPrefs(Context ctx, boolean noAuto, boolean noMinor) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_NO_AUTO, noAuto).putBoolean(KEY_NO_MINOR, noMinor).apply();
        AppLog.i("Update", "自动检查设置：不再自动检查=" + noAuto + " 仅不再接收小版本=" + noMinor);
    }

    public static boolean isNoAuto(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_NO_AUTO, false);
    }

    public static boolean isNoMinor(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_NO_MINOR, false);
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
     * 检查更新。manual=true 为手动检查（不套用忽略列表）；每次调用都会真正联网查询，没有时间间隔限制。
     * 返回 JSON：
     *   ok, hasUpdate, current, latest, tag, name, notes, url, apk, apkName, size,
     *   publishedAt, dev, skip, source(github / server / none) / msg
     */
    public static JSONObject check(Context ctx, boolean manual) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String cur = currentVersion(ctx);
        boolean dev = cur.startsWith("dev.");

        // 自动检查：一级开关「不再自动检查更新」开启且未开二级「仅不再接收小版本更新」→ 完全不联网
        // 手动检查（manual=true）不受这两个开关影响
        if (!manual) {
            boolean noAuto = sp.getBoolean(KEY_NO_AUTO, false);
            boolean noMinor = sp.getBoolean(KEY_NO_MINOR, false);
            if (noAuto && !noMinor) {
                JSONObject o = base(cur, dev);
                try {
                    o.put("ok", false);
                    o.put("autoSkipped", true);
                    o.put("msg", "已关闭自动检查更新");
                } catch (Exception ignored) {}
                AppLog.i("Update", "已关闭自动检查更新，跳过");
                return o;
            }
        }

        // 1) 先查 GitHub Releases
        JSONObject gh = checkGitHub(cur, dev, manual, sp);
        if (gh.optBoolean("ok", false)) {
            try { gh.put("source", "github"); } catch (Exception ignored) {}
            return gh;
        }

        // 2) GitHub 查不到 / 失败 → 回退到自建更新服务器
        AppLog.w("Update", "GitHub 检查失败（" + gh.optString("msg") + "），回退到更新服务器");
        JSONObject sv = checkServer(cur, dev, manual, sp);
        if (sv.optBoolean("ok", false)) {
            try {
                sv.put("source", "server");
                sv.put("ghMsg", gh.optString("msg", ""));
            } catch (Exception ignored) {}
            return sv;
        }

        // 两个来源都失败
        try {
            sv.put("source", "none");
            sv.put("ghMsg", gh.optString("msg", ""));
            sv.put("serverMsg", sv.optString("msg", ""));
            sv.put("msg", "检查更新失败：GitHub 与更新服务器均无法连接");
        } catch (Exception ignored) {}
        return sv;
    }

    static JSONObject base(String cur, boolean dev) {
        JSONObject o = new JSONObject();
        try {
            o.put("current", cur);
            o.put("dev", dev);
        } catch (Exception ignored) {}
        return o;
    }

    /** 原有流程：GitHub Releases 最新发布 */
    static JSONObject checkGitHub(String cur, boolean dev, boolean manual, SharedPreferences sp) {
        JSONObject out = base(cur, dev);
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
                AppLog.w("Update", "检查更新失败(GitHub): HTTP " + code);
                putErr(out, msg);
                return out;
            }
            JSONObject d = new JSONObject(readAll(c.getInputStream()));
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
            fillResult(out, cur, dev, manual, sp, latest, tag, name, notes,
                    url, apk, apkName, size, published);
            AppLog.i("Update", "检查更新(GitHub): 当前=" + cur + " 最新=" + latest
                    + " 是否有更新=" + out.optBoolean("hasUpdate")
                    + (out.optBoolean("skip") ? "（已忽略该版本）" : "")
                    + (out.optBoolean("smallSkipped") ? "（小版本不提示）" : ""));
            return out;
        } catch (UnknownHostException e) {
            AppLog.w("Update", "检查更新失败(GitHub): 无法联网");
            putErr(out, "网络不可用，请检查网络后重试");
        } catch (SocketTimeoutException e) {
            AppLog.w("Update", "检查更新失败(GitHub): 连接超时");
            putErr(out, "连接超时，请稍后重试");
        } catch (Exception e) {
            AppLog.w("Update", "检查更新失败(GitHub): " + e.getMessage());
            putErr(out, "检查更新失败，请稍后重试");
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    /** 回退流程：自建更新服务器的 update.json 清单 */
    static JSONObject checkServer(String cur, boolean dev, boolean manual, SharedPreferences sp) {
        JSONObject out = base(cur, dev);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(SERVER_MANIFEST).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "bili-saver/" + (cur.length() == 0 ? "unknown" : cur));
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code != 200) {
                AppLog.w("Update", "更新服务器检查失败: HTTP " + code);
                putErr(out, "更新服务器 HTTP " + code);
                return out;
            }
            JSONObject d = new JSONObject(readAll(c.getInputStream()));
            String tag = d.optString("tag", "");
            String latest = stripV(d.optString("version", ""));
            if (latest.length() == 0) latest = stripV(tag);
            if (latest.length() == 0) {
                putErr(out, "更新服务器清单缺少版本号");
                return out;
            }
            if (tag.length() == 0) tag = "v" + latest;
            String name = d.optString("name", "bili-saver v" + latest);
            String notes = d.has("notes") ? d.optString("notes", "") : d.optString("body", "");
            String apk = d.optString("apk", "");
            if (apk.length() > 0 && !apk.startsWith("http://") && !apk.startsWith("https://")) {
                apk = SERVER_BASE + (apk.startsWith("/") ? apk.substring(1) : apk);
            }
            String apkName = d.optString("apkName", "");
            if (apkName.length() == 0 && apk.length() > 0) {
                String p = apk;
                int q = p.indexOf('?');
                if (q >= 0) p = p.substring(0, q);
                int sl = p.lastIndexOf('/');
                apkName = sl >= 0 ? p.substring(sl + 1) : p;
            }
            long size = d.optLong("size", 0);
            String published = d.has("publishedAt") ? d.optString("publishedAt", "")
                    : d.optString("published_at", "");
            // 更新服务器清单：url 直接用 APK 地址（点「前往下载」直接下安装包）
            String url = apk.length() > 0 ? apk : SERVER_MANIFEST;
            fillResult(out, cur, dev, manual, sp, latest, tag, name, notes,
                    url, apk, apkName, size, published);
            AppLog.i("Update", "检查更新(更新服务器): 当前=" + cur + " 最新=" + latest
                    + " 是否有更新=" + out.optBoolean("hasUpdate")
                    + (out.optBoolean("skip") ? "（已忽略该版本）" : "")
                    + (out.optBoolean("smallSkipped") ? "（小版本不提示）" : ""));
            return out;
        } catch (UnknownHostException e) {
            AppLog.w("Update", "更新服务器检查失败: 无法联网");
            putErr(out, "网络不可用，请检查网络后重试");
        } catch (SocketTimeoutException e) {
            AppLog.w("Update", "更新服务器检查失败: 连接超时");
            putErr(out, "连接超时，请稍后重试");
        } catch (Exception e) {
            AppLog.w("Update", "更新服务器检查失败: " + e.getMessage());
            putErr(out, "检查更新失败，请稍后重试");
        } finally {
            if (c != null) {
                try { c.disconnect(); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    /** 版本比较 / 忽略列表 / 结果字段组装（两个来源共用） */
    static void fillResult(JSONObject out, String cur, boolean dev, boolean manual,
                           SharedPreferences sp, String latest, String tag, String name, String notes,
                           String url, String apk, String apkName, long size, String published) {
        try {
            boolean newer = isNewer(latest, cur);
            String skipVer = sp.getString(KEY_SKIP, "");
            boolean skipped = skipVer.length() > 0 && skipVer.equals(latest);
            boolean hasUpdate = newer && (manual || !skipped);
            // 一级+二级开关同时开启：自动检查仅跳过「小版本」更新
            // （大版本.中版本相同、仅末位小版本号增加，如 1.5.1→1.5.2）；中版本/大版本更新照常提示；手动检查不受影响
            boolean skipSmallOnly = !manual
                    && sp.getBoolean(KEY_NO_AUTO, false) && sp.getBoolean(KEY_NO_MINOR, false);
            boolean smallSkipped = false;
            if (hasUpdate && skipSmallOnly && isSmallUpdate(latest, cur)) {
                hasUpdate = false;
                smallSkipped = true;
            }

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
            out.put("smallSkipped", smallSkipped);
        } catch (Exception ignored) {}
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

    /**
     * latest 是否比 current 新。
     * 开发版默认低于所有正式版：dev.0.6 < 1.4.0（正式版之间按 X.Y.Z 数值比较；正式版不会被开发版更新）。
     */
    static boolean isNewer(String latest, String cur) {
        String L = stripV(latest), C = stripV(cur);
        if (L.length() == 0) return false;
        boolean curDev = C.startsWith("dev.");
        boolean latDev = L.startsWith("dev.");
        if (curDev) return !latDev;                 // 任何正式版都高于开发版
        if (latDev) return false;                   // 正式版不会被开发版“更新”
        boolean numL = Character.isDigit(L.charAt(0));
        boolean numC = C.length() > 0 && Character.isDigit(C.charAt(0));
        if (!numL || !numC) return false;
        return compareVer(L, C) > 0;
    }

    /**
     * 是否「小版本更新」：版本号为 大版本.中版本.小版本（X.Y.Z）。
     * 仅当大版本、中版本都相同且小版本号增加时为小版本更新（如 1.5.1 → 1.5.2）；
     * 1.5.x → 1.6.x（中版本变化）与 X → X+1（大版本变化）都不算，照常提示。
     * 开发版没有正式版本线：视为与最新正式版同中版本线、小版本号 0，因此同线的 1.5.x 正式版按小版本处理，
     * 而 1.6.0 / 2.0.0 等中/大版本更新照常提示。
     */
    static boolean isSmallUpdate(String latest, String cur) {
        String L = stripV(latest), C = stripV(cur);
        if (L.length() == 0 || L.startsWith("dev.")) return false;
        int[] l = parseVer(L);
        if (C.startsWith("dev.")) return l[2] > 0;
        int[] c = parseVer(C);
        return l[0] == c[0] && l[1] == c[1] && l[2] > c[2];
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
