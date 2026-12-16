package com.evilflower.bilisave;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 下载任务管理：队列、并发、进度、合并、导出。
 */
public class DownloadManager {

    public static class Task {
        public String id;
        public String name = "";
        public String sub = "";
        public String status = "wait";   // wait / parse / download / merge / done / error / cancel
        public String error = "";
        public String quality = "";
        public String filePath = "";     // 系统「下载」目录中的路径（可读）
        public String uri = "";          // content:// 或 file://
        public String note = "";
        public String kind = "video";
        public String bvid = "";
        public long cid, ep, aid;
        public int qn = 80;
        public boolean audioOnly = false;
        public long done, total;
        public long lastDone, lastTime;
        public double speed;
        public volatile boolean cancelled = false;
        public volatile boolean running = false;
    }

    private static DownloadManager inst;
    private final Context ctx;
    private final SharedPreferences sp;
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final AtomicInteger seq = new AtomicInteger(1);
    private ExecutorService pool;
    private final List<String> queue = new ArrayList<>();
    private File tmpDir;

    public int threads = 8;
    public int maxTask = 2;
    public int qn = 80;
    public boolean danmaku = false;
    public boolean autoSave = true;
    public String cookie = "";
    public String uname = "";
    public String face = "";

    public static synchronized DownloadManager get(Context c) {
        if (inst == null) inst = new DownloadManager(c.getApplicationContext());
        return inst;
    }

    private DownloadManager(Context c) {
        ctx = c;
        AppLog.init(c);
        sp = ctx.getSharedPreferences("bilisave", Context.MODE_PRIVATE);
        threads = sp.getInt("threads", 8);
        maxTask = sp.getInt("maxTask", 2);
        qn = sp.getInt("qn", 80);
        danmaku = sp.getBoolean("danmaku", false);
        autoSave = sp.getBoolean("autoSave", true);
        cookie = sp.getString("cookie", "");
        uname = sp.getString("uname", "");
        face = sp.getString("face", "");
        BiliApi.cookie = cookie;
        tmpDir = new File(ctx.getCacheDir(), "dl");
        //noinspection ResultOfMethodCallIgnored
        tmpDir.mkdirs();
        pool = Executors.newFixedThreadPool(Math.max(1, maxTask));
        restoreDone();
    }

    /** 已完成任务落盘：升级/重启后不该丢 */
    private void persistDone() {
        try {
            JSONArray arr = new JSONArray();
            for (Task t : tasks.values()) {
                if (!"done".equals(t.status)) continue;
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name);
                o.put("sub", t.sub);
                o.put("quality", t.quality);
                o.put("filePath", t.filePath);
                o.put("uri", t.uri);
                o.put("done", t.done);
                o.put("total", t.total);
                o.put("note", t.note);
                o.put("kind", t.kind);
                o.put("bvid", t.bvid);
                o.put("cid", t.cid);
                o.put("ep", t.ep);
                o.put("qn", t.qn);
                o.put("audioOnly", t.audioOnly);
                arr.put(o);
            }
            sp.edit().putString("done_tasks", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void restoreDone() {
        try {
            String raw = sp.getString("done_tasks", "");
            if (raw == null || raw.length() == 0) return;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Task t = new Task();
                t.id = o.optString("id");
                if (t.id == null || t.id.length() == 0) continue;
                t.name = o.optString("name");
                t.sub = o.optString("sub");
                t.status = "done";
                t.quality = o.optString("quality");
                t.filePath = o.optString("filePath");
                t.uri = o.optString("uri");
                t.done = o.optLong("done");
                t.total = o.optLong("total");
                t.note = o.optString("note");
                t.kind = o.optString("kind", "video");
                t.bvid = o.optString("bvid");
                t.cid = o.optLong("cid");
                t.ep = o.optLong("ep");
                t.qn = o.optInt("qn");
                t.audioOnly = o.optBoolean("audioOnly");
                t.running = false;
                if (!tasks.containsKey(t.id)) tasks.put(t.id, t);
            }
        } catch (Exception ignored) {}
    }

    public void saveConfig(int th, int mt, int q, boolean dm, boolean as, String ck) {
        threads = Math.max(1, Math.min(16, th));
        maxTask = Math.max(1, Math.min(4, mt));
        qn = q;
        danmaku = dm;
        autoSave = as;
        cookie = ck == null ? "" : ck.trim();
        BiliApi.cookie = cookie;
        sp.edit().putInt("threads", threads).putInt("maxTask", maxTask).putInt("qn", qn)
                .putBoolean("danmaku", danmaku).putBoolean("autoSave", autoSave)
                .putString("cookie", cookie).apply();
        ExecutorService old = pool;
        pool = Executors.newFixedThreadPool(maxTask);
        old.shutdown();
        AppLog.i("Config", "配置更新 threads=" + threads + " maxTask=" + maxTask + " qn=" + qn
                + " danmaku=" + danmaku + " autoSave=" + autoSave);
    }

    public String configJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("threads", threads);
            o.put("maxTask", maxTask);
            o.put("qn", qn);
            o.put("qnName", BiliApi.qualityName(qn));
            o.put("danmaku", danmaku);
            o.put("autoSave", autoSave);
            o.put("cookie", cookie);
            o.put("isLogin", BiliApi.hasLogin());
            o.put("uname", uname);
            o.put("face", face);
            o.put("dir", "Download/bili-saver");
            // 版本号一律从安装包读，避免代码里写死和 build.gradle 对不上
            String ver = "?";
            try {
                android.content.pm.PackageInfo pi = ctx.getPackageManager()
                        .getPackageInfo(ctx.getPackageName(), 0);
                if (pi.versionName != null) ver = pi.versionName;
            } catch (Exception ignored) {}
            o.put("version", ver);
            o.put("versionCode", versionCode());
        } catch (Exception ignored) {}
        return o.toString();
    }

    private int versionCode() {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return android.os.Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 登录成功后写入（扫码 / 一键登录共用） */    public void saveCookie(String ck, String u, String f) {
        cookie = ck == null ? "" : ck.trim();
        BiliApi.cookie = cookie;
        uname = u == null ? "" : u;
        face = f == null ? "" : f;
        BiliApi.buvidReset();
        sp.edit().putString("cookie", cookie).putString("uname", uname)
                .putString("face", face).apply();
        AppLog.i("Account", "登录态已更新");
    }

    public void logout() {
        AppLog.i("Account", "退出登录");
        cookie = "";
        uname = "";
        face = "";
        BiliApi.cookie = "";
        BiliApi.buvidReset();
        sp.edit().putString("cookie", "").putString("uname", "").putString("face", "").apply();
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.CookieManager.getInstance().flush();
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ 入队

    public String add(JSONArray items, String qualityQn) {
        JSONObject out = new JSONObject();
        try {
            JSONArray ids = new JSONArray();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.getJSONObject(i);
                Task t = new Task();
                t.id = "T" + System.currentTimeMillis() % 100000 + "_" + seq.getAndIncrement();
                t.kind = it.optString("kind", "video");
                t.bvid = it.optString("bvid");
                t.cid = it.optLong("cid");
                t.ep = it.optLong("ep");
                t.aid = it.optLong("aid");
                t.name = it.optString("title");
                t.sub = it.optString("sub", "");
                t.qn = it.optInt("qn", qn);
                t.audioOnly = it.optBoolean("audioOnly", false);
                t.total = 0;
                AppLog.i("Task", "加入任务 " + t.id + " kind=" + t.kind + " bvid=" + t.bvid
                        + " cid=" + t.cid + " ep=" + t.ep + " qn=" + t.qn + " audioOnly=" + t.audioOnly);
                tasks.put(t.id, t);
                ids.put(t.id);
                submit(t);
            }
            out.put("ok", true);
            out.put("ids", ids);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("msg", String.valueOf(e.getMessage()));
            } catch (Exception ignored) {}
        }
        return out.toString();
    }

    private void submit(final Task t) {
        t.status = "wait";
        pool.execute(() -> run(t));
    }

    private void run(Task t) {
        t.running = true;
        t.lastTime = System.currentTimeMillis();
        long t0 = System.currentTimeMillis();
        AppLog.i("Task", "开始任务 " + t.id + " qn=" + t.qn);
        String vPath = new File(tmpDir, t.id + "_v.m4s").getAbsolutePath();
        String aPath = new File(tmpDir, t.id + "_a.m4s").getAbsolutePath();
        File vFile = new File(vPath);
        File aFile = new File(aPath);
        boolean separate = false;
        try {
            t.status = "parse";
            JSONObject stream = BiliApi.playurl(t.kind, t.bvid, t.cid, t.ep, t.qn, t.audioOnly);
            t.quality = stream.optString("quality");
            int wantQn = t.qn;
            t.qn = stream.optInt("qn", t.qn);
            boolean noCookie = cookie == null || cookie.length() == 0;
            if (wantQn > 0 && t.qn < wantQn) {
                t.note = (noCookie ? "未登录，" : "") + "已降到 " + t.quality;
            } else if (wantQn <= 0 && noCookie && t.qn < 112) {
                t.note = "未登录，自动选中 " + t.quality;
            }
            if (t.note != null && t.note.length() > 0) AppLog.i("Task", t.id + " " + t.note);

            Fetcher.Cancel cc = () -> t.cancelled;
            Fetcher.Progress pg = n -> t.done += n;

            String durl = stream.optString("durl");
            File resultFile;
            if (durl.length() > 0) {
                // 整段 mp4
                t.status = "download";
                t.total = stream.optLong("size");
                File raw = new File(tmpDir, t.id + ".mp4");
                fetch(durl, new JSONArray(), raw, BiliApi.REF_VIDEO, pg, cc);
                resultFile = raw;
            } else {
                String videoUrl = stream.optString("videoUrl");
                String audioUrl = stream.optString("audioUrl");
                if (videoUrl.length() == 0 && audioUrl.length() == 0) throw new Exception("没有可用流");
                // 接口常不带 size，主动探一次 Content-Length，进度才准
                long vs = stream.optLong("videoSize");
                long as = stream.optLong("audioSize");
                if (vs <= 0 && videoUrl.length() > 0) vs = Math.max(0, Fetcher.probe(videoUrl, BiliApi.REF_VIDEO));
                if (as <= 0 && audioUrl.length() > 0) as = Math.max(0, Fetcher.probe(audioUrl, BiliApi.REF_VIDEO));
                t.total = vs + as;

                t.status = "download";
                if (videoUrl.length() > 0 && !t.audioOnly) {
                    fetch(videoUrl, stream.optJSONArray("videoBackups"), vFile,
                            BiliApi.REF_VIDEO, pg, cc);
                }
                if (audioUrl.length() > 0) {
                    fetch(audioUrl, stream.optJSONArray("audioBackups"), aFile,
                            BiliApi.REF_VIDEO, pg, cc);
                }
                if (t.cancelled) throw new Exception("已取消");

                if (t.audioOnly || videoUrl.length() == 0) {
                    resultFile = new File(tmpDir, t.id + "_audio.m4a");
                    Fetcher.copy(aFile, resultFile);
                } else {
                    t.status = "merge";
                    File merged = new File(tmpDir, t.id + ".mp4");
                    if (Muxer.merge(vPath, aPath, merged.getAbsolutePath())) {
                        resultFile = merged;
                    } else {
                        // 合并失败：分轨导出，至少不白下
                        AppLog.w("Task", t.id + " 合并失败，降级为分轨保存");
                        separate = true;
                        resultFile = null;
                    }
                }
            }
            if (t.cancelled) throw new Exception("已取消");

            // 文件名
            String base = safe(t.name);
            if (separate) {
                String[] r1 = export(vFile, base + "_视频.mp4", "video/mp4");
                export(aFile, base + "_音频.m4a", "audio/mp4");
                t.filePath = r1[0];
                t.uri = r1[1];
                t.note = "合并失败，已分轨保存（视频 + 音频）";
            } else if (t.audioOnly || resultFile == null || resultFile.getName().endsWith(".m4a")) {
                String[] res = export(resultFile, base + ".m4a", "audio/mp4");
                t.filePath = res[0];
                t.uri = res[1];
            } else {
                String[] res = export(resultFile, base + ".mp4", "video/mp4");
                t.filePath = res[0];
                t.uri = res[1];
            }

            // 弹幕
            if (danmaku && t.cid > 0) {
                String xml = BiliApi.danmaku(t.cid);
                if (xml != null && xml.length() > 100) {
                    try {
                        exportText(xml.getBytes("UTF-8"), safe(t.name) + ".xml", "text/xml");
                        t.note = "已附带弹幕";
                    } catch (Exception ignored) {}
                }
            }

            t.status = "done";
            t.done = t.total > 0 ? t.total : t.done;
            t.speed = 0;
            AppLog.i("Task", "任务完成 " + t.id + " 质量=" + t.quality + " bytes=" + t.done
                    + " 耗时=" + ((System.currentTimeMillis() - t0) / 1000) + "s");
            persistDone();
        } catch (Exception e) {
            if (t.cancelled) {
                t.status = "cancel";
                AppLog.i("Task", "任务取消 " + t.id);
            } else {
                t.status = "error";
                t.error = e.getMessage() == null ? e.toString() : e.getMessage();
                AppLog.e("Task", "任务失败 " + t.id + " bvid=" + t.bvid + " qn=" + t.qn + ": " + t.error);
            }
            t.speed = 0;
        } finally {
            t.running = false;
            if (vFile.exists()) //noinspection ResultOfMethodCallIgnored
                vFile.delete();
            if (aFile.exists()) //noinspection ResultOfMethodCallIgnored
                aFile.delete();
        }
    }

    private void fetch(String url, JSONArray backups, File dest, String referer,
                       Fetcher.Progress pg, Fetcher.Cancel cc) throws Exception {
        List<String> urls = new ArrayList<>();
        urls.add(url);
        if (backups != null) {
            for (int i = 0; i < backups.length(); i++) {
                String b = backups.optString(i);
                if (b != null && b.length() > 0 && !b.equals(url)) urls.add(b);
            }
        }
        Exception last = null;
        for (String u : urls) {
            try {
                if (dest.exists()) //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                Fetcher.download(u, dest, referer, threads, pg, cc);
                if (dest.length() > 0) return;
            } catch (Exception e) {
                last = e;
                if (cc.cancelled()) throw new Exception("已取消");
            }
        }
        throw last == null ? new Exception("下载失败") : last;
    }

    // ------------------------------------------------------------ 导出到系统下载目录

    /** 返回 {显示路径, uri} */
    private String[] export(File src, String fileName, String mime) throws Exception {
        if (!autoSave) {
            File outDir = ctx.getExternalFilesDir("bili-saver");
            if (outDir == null) outDir = new File(ctx.getFilesDir(), "bili-saver");
            //noinspection ResultOfMethodCallIgnored
            outDir.mkdirs();
            File dest = new File(outDir, fileName);
            if (dest.exists()) //noinspection ResultOfMethodCallIgnored
                dest.delete();
            Fetcher.copy(src, dest);
            return new String[]{dest.getAbsolutePath(), ""};
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/bili-saver");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("无法创建文件");
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                InputStream in = new java.io.FileInputStream(src);
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                in.close();
            } catch (Exception e) {
                ctx.getContentResolver().delete(uri, null, null);
                throw e;
            }
            return new String[]{"/Download/bili-saver/" + fileName, uri.toString()};
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "bili-saver");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File dest = new File(dir, fileName);
            Fetcher.copy(src, dest);
            return new String[]{dest.getAbsolutePath(), "file://" + dest.getAbsolutePath()};
        }
    }

    private void exportText(byte[] data, String fileName, String mime) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/bili-saver");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return;
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                os.write(data);
            }
        }
    }

    // ------------------------------------------------------------ 任务操作

    public String tasksJson() {
        JSONArray arr = new JSONArray();
        long now = System.currentTimeMillis();
        List<Task> list = new ArrayList<>(tasks.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            Task t = list.get(i);
            long dt = now - t.lastTime;
            if (dt >= 400 && t.running) {
                long delta = t.done - t.lastDone;
                t.speed = delta * 1000.0 / dt;
                t.lastDone = t.done;
                t.lastTime = now;
            }
            try {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name);
                o.put("sub", t.sub);
                o.put("status", t.status);
                o.put("statusText", statusText(t.status));
                o.put("quality", t.quality);
                o.put("error", t.error);
                o.put("note", t.note);
                o.put("path", t.filePath);
                o.put("uri", t.uri);
                o.put("done", t.done);
                o.put("total", t.total);
                o.put("speed", Math.round(t.speed));
                o.put("progress", t.total > 0 ? Math.min(100.0, t.done * 100.0 / t.total) : 0);
                o.put("audioOnly", t.audioOnly);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    static String statusText(String s) {
        switch (s) {
            case "wait": return "排队中";
            case "parse": return "解析中";
            case "download": return "下载中";
            case "merge": return "合并中";
            case "done": return "已完成";
            case "error": return "失败";
            case "cancel": return "已取消";
            default: return s;
        }
    }

    public void cancel(String id) {
        Task t = tasks.get(id);
        if (t == null) return;
        AppLog.i("Task", "请求取消 " + id);
        t.cancelled = true;
        if (!t.running) t.status = "cancel";
    }

    public void retry(String id) {
        Task t = tasks.get(id);
        if (t == null || t.running) return;
        AppLog.i("Task", "重试 " + id);
        t.cancelled = false;
        t.done = 0;
        t.total = 0;
        t.error = "";
        t.speed = 0;
        t.lastDone = 0;
        submit(t);
    }

    public void remove(String id) {
        Task t = tasks.get(id);
        if (t == null) return;
        if (t.running) {
            t.cancelled = true;
            return;
        }
        tasks.remove(id);
        persistDone();
    }

    public Task get(String id) {
        return tasks.get(id);
    }

    public void clearDone() {
        List<String> del = new ArrayList<>();
        for (Task t : tasks.values()) {
            if (!t.running && ("done".equals(t.status) || "cancel".equals(t.status)
                    || "error".equals(t.status))) del.add(t.id);
        }
        for (String d : del) tasks.remove(d);
        persistDone();
    }

    public int runningCount() {
        int n = 0;
        for (Task t : tasks.values()) if (t.running) n++;
        return n;
    }

    static String safe(String s) {
        if (s == null) return "video";
        String r = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        if (r.length() > 90) r = r.substring(0, 90);
        if (r.length() == 0) r = "video";
        return r;
    }

    public static String sizeText(long b) {
        if (b <= 0) return "0 B";
        double v = b;
        String[] u = {"B", "KB", "MB", "GB"};
        int i = 0;
        while (v >= 1024 && i < 3) {
            v /= 1024;
            i++;
        }
        return String.format(Locale.CHINA, "%.1f %s", v, u[i]);
    }
}
