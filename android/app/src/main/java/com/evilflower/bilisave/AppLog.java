package com.evilflower.bilisave;

import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 本地运行日志 + 「导出最近一天的日志（ZIP）」。
 *
 * 隐私约定：
 * - 只记录排障需要的元信息：事件、状态码、清晰度编号、字节数、耗时、异常堆栈。
 * - 不记录 Cookie / SESSDATA / 登录凭据、账号昵称与头像、视频标题与文件名、接口链接参数、分享原文。
 * - 写入与导出时都会过一遍 sanitize() 兜底脱敏。
 */
public class AppLog {

    private static final int KEEP_DAYS = 7;                 // 本地只留 7 天
    private static final long MAX_FILE = 1024L * 1024L;     // 单个按天文件上限 1 MB
    private static final int MAX_LINE = 800;                // 单行上限
    private static final long KEEP_MS = 24L * 60 * 60 * 1000;   // 导出最近 24 小时

    private static final Object LOCK = new Object();
    private static Context appCtx;
    private static File logDir;

    private static final Pattern P_URL_QUERY =
            Pattern.compile("(https?://[^\\s\"'<>?#]+)\\?[^\\s\"'<>]*");
    private static final Pattern P_KV = Pattern.compile(
            "(?i)\\b(SESSDATA|bili_jct|DedeUserID__ckMd5|DedeUserID|sid|buvid3|buvid4|access_key|refresh_token|csrf|token|auth|authorization|password|passwd|pwd|secret|cookie)(\\s*[=:]\\s*)([^;\\s&\"',}\\]]+)");
    private static final Pattern P_JSON = Pattern.compile(
            "(?i)\"(uname|face|SESSDATA|bili_jct|DedeUserID|sid|buvid3|buvid4|cookie|token|access_key|refresh_token|password|pwd)\"\\s*:\\s*\"[^\"]*\"");
    private static final Pattern P_LONG = Pattern.compile("[A-Za-z0-9_%\\-]{48,}");

    public static synchronized void init(Context c) {
        if (c == null) return;
        try {
            if (appCtx == null) appCtx = c.getApplicationContext();
            if (logDir == null) {
                logDir = new File(appCtx.getFilesDir(), "logs");
                //noinspection ResultOfMethodCallIgnored
                logDir.mkdirs();
                prune();
            }
        } catch (Throwable ignored) {}
    }

    /** 删掉超过保留期的旧日志 */
    private static void prune() {
        try {
            File[] fs = logDir == null ? null : logDir.listFiles();
            if (fs == null) return;
            long cutoff = System.currentTimeMillis() - KEEP_DAYS * 24L * 60 * 60 * 1000;
            for (File f : fs) {
                if (f.isFile() && f.lastModified() < cutoff) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- 写日志

    public static void i(String tag, String msg) { write("I", tag, msg, null); }

    public static void w(String tag, String msg) { write("W", tag, msg, null); }

    public static void e(String tag, String msg) { write("E", tag, msg, null); }

    public static void e(String tag, String msg, Throwable tr) { write("E", tag, msg, tr); }

    private static void write(String level, String tag, String msg, Throwable tr) {
        try {
            if (logDir == null) return;
            if (msg == null) msg = "";
            if (tr != null) {
                StringWriter sw = new StringWriter();
                tr.printStackTrace(new PrintWriter(sw));
                String st = sw.toString();
                msg = (msg.length() > 0 ? msg + "\n" : "") + st;
            }
            String[] lines = msg.replace("\r\n", "\n").replace('\r', '\n').split("\n");
            synchronized (LOCK) {
                if (!logDir.exists()) //noinspection ResultOfMethodCallIgnored
                    logDir.mkdirs();
                long now = System.currentTimeMillis();
                SimpleDateFormat dayF = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                SimpleDateFormat timeF = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
                File f = new File(logDir, "log-" + dayF.format(new Date(now)) + ".txt");
                if (f.exists() && f.length() > MAX_FILE) return;
                StringBuilder sb = new StringBuilder();
                String ts = timeF.format(new Date(now));
                for (String ln : lines) {
                    if (ln == null) continue;
                    String clean = sanitize(ln);
                    if (clean.length() == 0) continue;
                    if (clean.length() > MAX_LINE) clean = clean.substring(0, MAX_LINE) + "…";
                    sb.append(ts).append(' ').append(level).append('/').append(tag)
                            .append(": ").append(clean).append('\n');
                }
                if (sb.length() == 0) return;
                FileOutputStream fo = new FileOutputStream(f, true);
                try {
                    fo.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                } finally {
                    fo.close();
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 未捕获异常写进日志再交回系统默认处理 */
    public static void installCrashHandler() {
        try {
            final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
                try {
                    e("Crash", "未捕获异常 @ " + (t == null ? "?" : t.getName()), e);
                } catch (Throwable ignored) {}
                if (prev != null) {
                    prev.uncaughtException(t, e);
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(10);
                }
            });
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- 脱敏

    /** 日志脱敏：链接只留 host + path、凭据键值打码、长串令牌打码、JSON 敏感字段打码 */
    public static String sanitize(String s) {
        if (s == null) return "";
        String r = s.replace('\t', ' ');
        try {
            r = P_URL_QUERY.matcher(r).replaceAll("$1?[参数已省略]");
            r = P_KV.matcher(r).replaceAll("$1$2***");
            r = P_JSON.matcher(r).replaceAll("\"$1\":\"***\"");
            r = P_LONG.matcher(r).replaceAll("[已脱敏]");
        } catch (Throwable ignored) {}
        return r.trim();
    }

    /** 只取链接的 host（协议、路径、参数全去） */
    public static String host(String url) {
        try {
            if (url == null) return "";
            String s = url;
            int p = s.indexOf("://");
            if (p >= 0) s = s.substring(p + 3);
            int e = s.length();
            for (char c : new char[]{'/', '?', '#', ':', '@'}) {
                int i = s.indexOf(c);
                if (i >= 0 && i < e) e = i;
            }
            return s.substring(0, e);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 链接去掉查询参数后的 host + path（接口排障用） */
    public static String hostPath(String url) {
        try {
            if (url == null) return "";
            String s = url;
            int q = s.indexOf('?');
            if (q >= 0) s = s.substring(0, q);
            int h = s.indexOf('#');
            if (h >= 0) s = s.substring(0, h);
            int p = s.indexOf("://");
            if (p >= 0) s = s.substring(p + 3);
            if (s.length() > 120) s = s.substring(0, 120) + "…";
            return s;
        } catch (Throwable t) {
            return "";
        }
    }

    // ---------------------------------------------------------------- 导出

    /**
     * 导出最近 24 小时的日志为 zip（info.txt + logs.txt）。
     * 保存到 Download/bili-saver/logs/，无权限时回退到应用专属外部目录。
     * 返回 { ok, name, path, uri, bytes, lines } 或 { ok:false, msg }
     */
    public static JSONObject exportZip(Context ctx) {
        JSONObject out = new JSONObject();
        File tmp = null;
        try {
            if (ctx == null) throw new IOException("上下文为空");
            init(ctx);
            long now = System.currentTimeMillis();
            long cutoff = now - KEEP_MS;
            int[] lineCount = new int[1];
            String logs = collectLogs(cutoff, now, lineCount);
            String info = infoText(ctx);

            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(now));
            String name = "bili-saver-logs-" + stamp + ".zip";

            tmp = new File(ctx.getCacheDir(), name);
            ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmp));
            try {
                putEntry(zos, "info.txt", info);
                putEntry(zos, "logs.txt", logs);
            } finally {
                zos.close();
            }
            long bytes = tmp.length();

            String path;
            String uriStr = "";
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/bili-saver/logs");
                    Uri uri = ctx.getContentResolver()
                            .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) throw new IOException("无法创建导出文件");
                    try {
                        OutputStream os = ctx.getContentResolver().openOutputStream(uri);
                        if (os == null) throw new IOException("无法写入导出文件");
                        try {
                            copyStream(new FileInputStream(tmp), os);
                        } finally {
                            os.close();
                        }
                    } catch (Exception e) {
                        ctx.getContentResolver().delete(uri, null, null);
                        throw e;
                    }
                    path = "/Download/bili-saver/logs/" + name;
                    uriStr = uri.toString();
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), "bili-saver/logs");
                    if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建导出目录");
                    File dst = new File(dir, name);
                    copyStream(new FileInputStream(tmp), new FileOutputStream(dst));
                    path = dst.getAbsolutePath();
                }
            } catch (Exception pubErr) {
                // 公共下载目录不可写（例如旧系统未授权存储）：退回应用专属外部目录
                File fbDir = ctx.getExternalFilesDir("logs");
                if (fbDir == null) fbDir = new File(ctx.getFilesDir(), "logs-export");
                if (!fbDir.exists() && !fbDir.mkdirs()) throw new IOException("无法创建导出目录");
                File fb = new File(fbDir, name);
                copyStream(new FileInputStream(tmp), new FileOutputStream(fb));
                path = fb.getAbsolutePath();
                uriStr = "file://" + fb.getAbsolutePath();
                w("ExportLog", "公共目录不可写，已改存应用目录: " + pubErr.getClass().getSimpleName());
            }

            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            tmp = null;

            out.put("ok", true);
            out.put("name", name);
            out.put("path", path);
            out.put("uri", uriStr);
            out.put("bytes", bytes);
            out.put("lines", lineCount[0]);
        } catch (Exception e) {
            out = new JSONObject();
            try {
                out.put("ok", false);
                out.put("msg", e.getMessage() == null ? e.toString() : e.getMessage());
            } catch (Exception ignored) {}
        } finally {
            if (tmp != null && tmp.exists()) //noinspection ResultOfMethodCallIgnored
                tmp.delete();
        }
        return out;
    }

    private static void putEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        try {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
        }
    }

    /** 读日志目录里最近 24 小时的行（逐行再脱敏一次） */
    private static String collectLogs(long cutoff, long now, int[] lineCount) throws IOException {
        StringBuilder body = new StringBuilder();
        File[] files = logDir == null ? null : logDir.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
            SimpleDateFormat cmpF = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            String cutoffStr = cmpF.format(new Date(cutoff));
            for (File f : files) {
                if (!f.isFile() || !f.getName().startsWith("log-") || !f.getName().endsWith(".txt")) continue;
                if (f.lastModified() < cutoff - 5 * 60 * 1000L) continue;
                BufferedReader r = null;
                try {
                    r = new BufferedReader(new FileReader(f));
                    String line;
                    boolean keep = false;
                    while ((line = r.readLine()) != null) {
                        if (line.length() >= 19 && line.charAt(4) == '-' && line.charAt(7) == '-'
                                && line.charAt(10) == ' ') {
                            // 时间戳是 yyyy-MM-dd HH:mm:ss，定长格式直接字典序比较即可
                            keep = line.substring(0, 19).compareTo(cutoffStr) >= 0;
                        }
                        if (!keep) continue;
                        String clean = sanitize(line);
                        body.append(clean).append('\n');
                        lineCount[0]++;
                    }
                } catch (Exception ignored) {
                } finally {
                    if (r != null) try { r.close(); } catch (Exception ignored) {}
                }
            }
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        StringBuilder out = new StringBuilder();
        out.append("bili-saver 诊断日志\n");
        out.append("导出时间：").append(fmt.format(new Date(now))).append('\n');
        out.append("日志范围：最近 24 小时（自 ").append(fmt.format(new Date(cutoff))).append(" 起）\n");
        out.append("脱敏说明：已隐藏 Cookie / SESSDATA / 登录凭据、账号昵称与头像、视频标题与文件名、链接参数。\n");
        out.append("---------------- 日志开始 ----------------\n");
        if (lineCount[0] == 0) out.append("（最近 24 小时没有日志记录）\n");
        else out.append(body);
        out.append("---------------- 日志结束 ----------------\n");
        return out.toString();
    }

    /** 设备与应用信息（不含任何账号 / 设备唯一标识） */
    private static String infoText(Context ctx) {
        String ver = "?", vc = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (pi.versionName != null) ver = pi.versionName;
            vc = String.valueOf(Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
        } catch (Exception ignored) {}
        String abi = "?";
        try {
            if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) abi = Build.SUPPORTED_ABIS[0];
        } catch (Exception ignored) {}
        TimeZone tz = TimeZone.getDefault();
        int off = tz.getOffset(System.currentTimeMillis()) / 60000;
        String tzOff = String.format(Locale.US, "UTC%s%02d:%02d", off >= 0 ? "+" : "-",
                Math.abs(off) / 60, Math.abs(off) % 60);
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date(System.currentTimeMillis()));
        StringBuilder sb = new StringBuilder();
        sb.append("=== 应用信息 ===\n");
        sb.append("应用：bili-saver\n");
        sb.append("版本：").append(ver).append(" (versionCode ").append(vc).append(")\n");
        sb.append("包名：").append(ctx.getPackageName()).append('\n');
        sb.append("构建类型：release\n");
        sb.append("\n=== 设备信息 ===\n");
        sb.append("系统：Android ").append(Build.VERSION.RELEASE)
                .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("设备：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("ABI：").append(abi).append('\n');
        try {
            sb.append("语言：").append(Locale.getDefault().toLanguageTag()).append('\n');
        } catch (Exception ignored) {}
        sb.append("时区：").append(tz.getID()).append(" (").append(tzOff).append(")\n");
        sb.append("导出时间：").append(time).append('\n');
        sb.append("\n=== 隐私说明 ===\n");
        sb.append("本压缩包由「设置 → 日志与反馈」生成，仅包含最近 24 小时的应用运行日志与以上信息。\n");
        sb.append("不包含：Cookie / SESSDATA / 登录凭据、账号昵称与头像、视频标题与文件名、接口链接参数、设备唯一标识。\n");
        return sb.toString();
    }
}
