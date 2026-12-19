package com.evilflower.bilisave;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 账号头像本地缓存：
 * 刷新账号信息 / 登录时把头像下载到 files/avatar.img；
 * 前端通过 config().faceLocal（data URL）显示本地头像，离线或图片 CDN 不通时也能正常显示。
 */
public final class AvatarCache {
    private static final String PREF = "bilisave";
    private static final String KEY_URL = "face_cache_url";
    private static final String FILE_NAME = "avatar.img";
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private AvatarCache() {}

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    /** 已缓存头像的 data URL；没有缓存返回 "" */
    public static String dataUrl(Context ctx) {
        if (ctx == null) return "";
        try {
            File f = file(ctx);
            if (!f.isFile() || f.length() <= 0 || f.length() > MAX_BYTES) return "";
            FileInputStream in = new FileInputStream(f);
            byte[] data;
            try {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                data = bo.toByteArray();
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
            if (data.length < 16) return "";
            return "data:" + mime(data) + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP);
        } catch (Exception e) {
            AppLog.w("Avatar", "读取头像缓存失败: " + e.getClass().getSimpleName());
            return "";
        }
    }

    private static String mime(byte[] d) {
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8) return "image/jpeg";
        if (d.length >= 4 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return "image/png";
        if (d.length >= 12 && d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F'
                && d[8] == 'W' && d[9] == 'E' && d[10] == 'B' && d[11] == 'P') return "image/webp";
        if (d.length >= 4 && d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return "image/gif";
        return "image/jpeg";
    }

    /** 该地址的头像是否已在本地缓存 */
    public static boolean isCached(Context ctx, String url) {
        if (ctx == null || url == null || url.length() == 0) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        File f = file(ctx);
        return url.equals(sp.getString(KEY_URL, "")) && f.isFile() && f.length() > 0;
    }

    /**
     * 后台线程调用：把头像下载到本地缓存。
     * 同一地址且已有缓存时直接跳过；下载失败保留旧缓存（下次再试）。
     */
    public static boolean cache(Context ctx, String url) {
        if (ctx == null || url == null || url.length() == 0) return false;
        if (isCached(ctx, url)) return true;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36");
            c.setRequestProperty("Referer", "https://www.bilibili.com/");
            c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
            int code = c.getResponseCode();
            if (code != 200) {
                AppLog.w("Avatar", "头像下载失败 HTTP " + code);
                return false;
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > MAX_BYTES) break;
                }
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
            byte[] data = bo.toByteArray();
            if (data.length < 100 || data.length > MAX_BYTES) {
                AppLog.w("Avatar", "头像数据异常 len=" + data.length);
                return false;
            }
            // 先写临时文件再整体替换，避免留下半截文件
            File tmp = new File(ctx.getFilesDir(), FILE_NAME + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            try {
                fo.write(data);
                fo.flush();
            } finally {
                try { fo.close(); } catch (Exception ignored) {}
            }
            File dst = file(ctx);
            if (dst.exists()) //noinspection ResultOfMethodCallIgnored
                dst.delete();
            if (!tmp.renameTo(dst)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                AppLog.w("Avatar", "头像缓存写入失败");
                return false;
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_URL, url).apply();
            AppLog.i("Avatar", "头像已缓存 " + data.length + " B");
            return true;
        } catch (Exception e) {
            AppLog.w("Avatar", "头像缓存失败: " + e.getClass().getSimpleName());
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 退出登录时清掉缓存 */
    public static void clear(Context ctx) {
        if (ctx == null) return;
        try {
            File f = file(ctx);
            if (f.exists()) //noinspection ResultOfMethodCallIgnored
                f.delete();
            File tmp = new File(ctx.getFilesDir(), FILE_NAME + ".tmp");
            if (tmp.exists()) //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY_URL).apply();
        } catch (Exception ignored) {}
    }
}
