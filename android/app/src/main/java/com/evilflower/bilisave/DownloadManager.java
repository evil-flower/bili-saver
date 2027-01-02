package com.evilflower.bilisave;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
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
        public String url = "";          // kind=url（自定义下载）时的下载直链
        public String fileName = "";     // kind=url 时导出的文件名（含扩展名）
        public long cid, ep, aid;
        public int qn = 80;
        public boolean audioOnly = false;
        public boolean videoOnly = false;    // 仅下载视频流（不下音频、不合并）
        public String codec = "auto";        // 视频编码偏好：auto / avc / hevc / av1
        public boolean danmaku = false;      // 该任务是否同时处理弹幕
        public String danmakuMode = "burn";  // 弹幕处理：xml 保存为 XML / burn 合成到视频内（默认）
        public int dmOpacity = 100;          // 合成弹幕的不透明度 10–100（%）
        public int dmArea = 50;              // 合成弹幕显示区域：画面顶部 10 / 25 / 50 / 75 / 100（%）
        public String saveTreeUri = "";      // 任务快照：自定义 SAF 目录树 URI（空则走默认目录）
        public String saveDirLabel = "";     // 任务快照：自定义目录显示名（如 b站缓存/冥想）
        public volatile String stage = "";   // merge 阶段细分：burn = 正在合成弹幕
        public volatile int mergePct = -1;   // 合并 / 合成进度 0–100（-1 表示未在进行）
        public long done, total;
        public long lastDone, lastTime;
        public double speed;
        public volatile boolean cancelled = false;
        public volatile boolean running = false;
        /** 该任务导出的所有文件（content:// URI 或绝对路径），删除任务时同步清理 */
        public List<String> files = new ArrayList<>();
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
    public String customTreeUri = "";
    public String customDirLabel = "";
    public String recentDirsJson = "[]";
    public String codec = "auto";     // 视频编码偏好：auto / avc / hevc / av1
    public String mode = "both";      // 默认下载内容：both 视频+音频 / video 仅视频 / audio 仅音频
    public String danmakuMode = "burn"; // 弹幕处理：xml 保存为 XML / burn 合成到视频内（默认合成）
    public int dmOpacity = 100;       // 合成弹幕的不透明度 10–100（%），默认 100%
    public int dmArea = 50;          // 合成弹幕显示区域：画面顶部 10/25/50/75/100（%），默认 50%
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
        customTreeUri = sp.getString("customTreeUri", "");
        customDirLabel = sp.getString("customDirLabel", "");
        recentDirsJson = sp.getString("recentDirs", "[]");
        codec = normCodec(sp.getString("codec", "auto"));
        mode = normMode(sp.getString("mode", "both"));
        danmakuMode = normDmMode(sp.getString("danmakuMode", "burn"));
        dmOpacity = normOpacity(sp.getInt("dmOpacity", 100));
        dmArea = normArea(sp.getInt("dmArea", 50));
        cookie = sp.getString("cookie", "");
        uname = sp.getString("uname", "");
        face = sp.getString("face", "");
        BiliApi.cookie = cookie;
        tmpDir = new File(ctx.getCacheDir(), "dl");
        //noinspection ResultOfMethodCallIgnored
        tmpDir.mkdirs();
        // 进程重启后未完成任务不会恢复，缓存里遗留的半截文件 / 分片已无主：启动时清掉
        File[] stale = tmpDir.listFiles();
        if (stale != null) {
            for (File f : stale) {
                if (f != null) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
        }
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
                o.put("saveTreeUri", t.saveTreeUri);
                o.put("saveDirLabel", t.saveDirLabel);
                JSONArray fs = new JSONArray();
                for (String fp : t.files) if (fp != null && fp.length() > 0) fs.put(fp);
                o.put("files", fs);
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
                t.saveTreeUri = o.optString("saveTreeUri", "");
                t.saveDirLabel = o.optString("saveDirLabel", "");
                JSONArray fs = o.optJSONArray("files");
                if (fs != null) for (int j = 0; j < fs.length(); j++) {
                    String fp = fs.optString(j);
                    if (fp != null && fp.length() > 0) t.files.add(fp);
                }
                t.running = false;
                if (!tasks.containsKey(t.id)) tasks.put(t.id, t);
            }
        } catch (Exception ignored) {}
    }

    public void saveConfig(int th, int mt, int q, boolean dm, boolean as, String c, String m, String dmm, int dmo, int dma) {
        threads = Math.max(1, Math.min(16, th));
        maxTask = Math.max(1, Math.min(4, mt));
        qn = q;
        danmaku = dm;
        autoSave = as;
        codec = normCodec(c);
        mode = normMode(m);
        danmakuMode = normDmMode(dmm);
        dmOpacity = normOpacity(dmo);
        dmArea = normArea(dma);
        sp.edit().putInt("threads", threads).putInt("maxTask", maxTask).putInt("qn", qn)
                .putBoolean("danmaku", danmaku).putBoolean("autoSave", autoSave)
                .putString("codec", codec).putString("mode", mode)
                .putString("danmakuMode", danmakuMode).putInt("dmOpacity", dmOpacity)
                .putInt("dmArea", dmArea).apply();
        ExecutorService old = pool;
        pool = Executors.newFixedThreadPool(maxTask);
        old.shutdown();
        AppLog.i("Config", "配置更新 threads=" + threads + " maxTask=" + maxTask + " qn=" + qn
                + " danmaku=" + danmaku + " autoSave=" + autoSave + " codec=" + codec + " mode=" + mode
                + " danmakuMode=" + danmakuMode + " dmOpacity=" + dmOpacity + " dmArea=" + dmArea);
    }

    public void saveCustomDir(String treeUri, String dirLabel, String recentJson) {
        customTreeUri = treeUri == null ? "" : treeUri.trim();
        customDirLabel = dirLabel == null ? "" : dirLabel.trim();
        recentDirsJson = (recentJson == null || recentJson.trim().isEmpty()) ? "[]" : recentJson.trim();
        sp.edit()
                .putString("customTreeUri", customTreeUri)
                .putString("customDirLabel", customDirLabel)
                .putString("recentDirs", recentDirsJson)
                .apply();
        AppLog.i("Config", "保存目录已更新 custom=" + (customTreeUri.length() > 0));
    }

    static String normCodec(String c) {
        return "av1".equals(c) || "avc".equals(c) || "hevc".equals(c) ? c : "auto";
    }

    static String normMode(String m) {
        return "video".equals(m) || "audio".equals(m) ? m : "both";
    }

    static String normDmMode(String m) {
        return "xml".equals(m) ? "xml" : "burn";
    }

    /** 弹幕不透明度：10–100 的整数百分比；缺省/非法值回退到 100 */
    static int normOpacity(int v) {
        if (v <= 0) return 100;
        return Math.max(10, Math.min(100, v));
    }

    /** 弹幕显示区域：与 B 站一致，只接受 10 / 25 / 50 / 75 / 100（%），其它回退 50 */
    static int normArea(int v) {
        return (v == 10 || v == 25 || v == 75 || v == 100) ? v : 50;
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
            o.put("customTreeUri", customTreeUri);
            o.put("customDirLabel", customDirLabel);
            try {
                o.put("recentDirs", new JSONArray(recentDirsJson));
            } catch (Exception ignored) {
                o.put("recentDirs", new JSONArray());
            }
            o.put("codec", codec);
            o.put("mode", mode);
            o.put("danmakuMode", danmakuMode);
            o.put("dmOpacity", dmOpacity);
            o.put("dmArea", dmArea);
            o.put("updNoAuto", UpdateChecker.isNoAuto(ctx));
            o.put("updNoMinor", UpdateChecker.isNoMinor(ctx));
            o.put("isLogin", BiliApi.hasLogin());
            o.put("uname", uname);
            o.put("face", face);
            o.put("faceLocal", face.length() > 0 ? AvatarCache.dataUrl(ctx) : "");
            String curDir = customTreeUri.length() > 0
                    ? (customDirLabel.length() > 0 ? customDirLabel : "自定义目录")
                    : (autoSave ? "Download/bili-saver" : "应用私有目录");
            o.put("dir", curDir);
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
        AvatarCache.clear(ctx);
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
                t.videoOnly = it.optBoolean("videoOnly", false);
                t.codec = normCodec(it.optString("codec", "auto"));
                t.danmaku = it.has("danmaku") ? it.optBoolean("danmaku", false) : danmaku;
                t.danmakuMode = normDmMode(it.optString("danmakuMode", danmakuMode));
                t.dmOpacity = normOpacity(it.optInt("dmOpacity", dmOpacity));
                t.dmArea = normArea(it.optInt("dmArea", dmArea));
                t.saveTreeUri = it.has("saveTreeUri") ? it.optString("saveTreeUri", "") : customTreeUri;
                t.saveDirLabel = it.has("saveDirLabel") ? it.optString("saveDirLabel", "") : customDirLabel;
                t.total = 0;
                AppLog.i("Task", "加入任务 " + t.id + " kind=" + t.kind + " bvid=" + t.bvid
                        + " cid=" + t.cid + " ep=" + t.ep + " qn=" + t.qn + " audioOnly=" + t.audioOnly
                        + " videoOnly=" + t.videoOnly + " codec=" + t.codec
                        + " danmaku=" + t.danmaku + "/" + t.danmakuMode + " opacity=" + t.dmOpacity
                        + " area=" + t.dmArea);
                tasks.put(t.id, t);
                ids.put(t.id);
                submit(t);
            }
            if (ids.length() > 0) DownloadService.start(ctx);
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

    /** 自定义下载：任意 http/https 直链加入队列。返回 {ok, id} 或 {ok:false, msg} */
    public String addUrl(String url, String name) {
        JSONObject out = new JSONObject();
        try {
            String u = url == null ? "" : url.trim();
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                out.put("ok", false);
                out.put("msg", "请输入 http/https 开头的下载链接");
                return out.toString();
            }
            String guess = guessFileName(u);
            String fn = cleanFileName(name);
            if (fn.length() > 0) {
                if (fn.indexOf('.') < 0) {
                    int dot = guess.lastIndexOf('.');
                    if (dot > 0) fn = fn + guess.substring(dot);
                }
            } else {
                fn = guess;
            }
            Task t = new Task();
            t.id = "T" + System.currentTimeMillis() % 100000 + "_" + seq.getAndIncrement();
            t.kind = "url";
            t.url = u;
            t.fileName = fn;
            t.name = fn;
            t.sub = "自定义下载";
            t.quality = "直链";
            t.qn = 0;
            t.saveTreeUri = customTreeUri;
            t.saveDirLabel = customDirLabel;
            tasks.put(t.id, t);
            AppLog.i("Task", "加入任务 " + t.id + " kind=url host=" + AppLog.host(u));
            submit(t);
            DownloadService.start(ctx);
            out.put("ok", true);
            out.put("id", t.id);
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("msg", e.getMessage() == null ? "添加失败" : e.getMessage());
            } catch (Exception ignored) {}
        }
        return out.toString();
    }

    /** 从链接路径推断文件名（URL 解码后清理非法字符） */
    static String guessFileName(String url) {
        try {
            String path = new java.net.URL(url).getPath();
            if (path != null && path.length() > 0) {
                int slash = path.lastIndexOf('/');
                String last = slash >= 0 ? path.substring(slash + 1) : path;
                String dec = java.net.URLDecoder.decode(last, "UTF-8");
                String s = cleanFileName(dec);
                if (s.length() > 0) return s;
            }
        } catch (Exception ignored) {}
        return "download";
    }

    /** 清理成合法文件名（去掉路径分隔符与非法字符；超长时保留扩展名截断） */
    static String cleanFileName(String s) {
        if (s == null) return "";
        String r = s.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        while (r.startsWith(".")) r = r.substring(1);
        if (r.length() > 120) {
            int dot = r.lastIndexOf('.');
            String ext = (dot > 0 && r.length() - dot <= 12) ? r.substring(dot) : "";
            r = r.substring(0, Math.max(1, 120 - ext.length())) + ext;
        }
        return r;
    }

    private static String mimeOf(String fn) {
        int dot = fn.lastIndexOf('.');
        if (dot > 0 && dot < fn.length() - 1) {
            String ext = fn.substring(dot + 1).toLowerCase(Locale.ROOT);
            if ("flv".equals(ext)) return "video/x-flv";
            String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null && m.length() > 0) return m;
        }
        return "application/octet-stream";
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
        boolean mergedDirect = false;
        boolean burnedDirect = false;
        boolean dashPath = false;
        boolean burned = false, burnFailed = false;
        String dmXml = null;
        // 弹幕合成计划：仅当任务勾选了弹幕+模式为合成+有 cid（最终还要求是 DASH 单个视频文件）
        boolean burnPlan = t.danmaku && "burn".equals(t.danmakuMode) && t.cid > 0;
        String outExt = ".mp4";
        String base = safe(t.name);
        t.files.clear();
        t.stage = "";
        try {
            if ("url".equals(t.kind)) {
                runUrlTask(t, t0);
                return;
            }
            t.status = "parse";
            if (t.cid <= 0 && "video".equals(t.kind) && t.bvid != null && t.bvid.length() > 0) {
                // 收藏夹等列表接口不返回 cid，下载前按 bvid 取第 1P 的 cid
                long cid = BiliApi.resolveCid(t.bvid);
                if (cid <= 0) throw new Exception("视频已失效");
                t.cid = cid;
                AppLog.i("Task", t.id + " 补齐 cid=" + cid);
            }
            String codecPref = normCodec(t.codec.length() == 0 ? codec : t.codec);
            JSONObject stream = BiliApi.playurl(t.kind, t.bvid, t.aid, t.cid, t.ep, t.qn, t.audioOnly, codecPref);
            t.quality = stream.optString("quality");
            String sc = stream.optString("codec");
            if (!t.audioOnly && ("avc".equals(sc) || "av1".equals(sc) || "hevc".equals(sc))) {
                t.quality = t.quality + " · " + ("av1".equals(sc) ? "AV1" : ("hevc".equals(sc) ? "H.265" : "H.264"));
            }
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
            // 分段线程会并发回调 pg：用 AtomicLong 累加，续传补报的字节不计入测速
            final java.util.concurrent.atomic.AtomicLong acc = new java.util.concurrent.atomic.AtomicLong(0);
            Fetcher.Progress pg = new Fetcher.Progress() {
                public void add(long n) {
                    t.done = acc.addAndGet(n);
                }
                public void resume(long n) {
                    t.done = acc.addAndGet(n);
                    t.lastDone += n;
                }
            };

            String durl = stream.optString("durl");
            JSONArray segs = stream.optJSONArray("segments");
            if (segs == null && durl.length() > 0) {
                segs = new JSONArray();
                JSONObject so = new JSONObject();
                so.put("url", durl);
                so.put("size", stream.optLong("size"));
                so.put("backups", new JSONArray());
                segs.put(so);
            }
            File resultFile = null;
            if (segs != null && segs.length() > 0) {
                // 整段 / 老接口 durl：可能包含多段（分段视频），全部下载后按顺序拼接，不再只下第 0 段
                t.status = "download";
                String fmt = stream.optString("format", "mp4");
                boolean flv = "flv".equalsIgnoreCase(fmt);
                outExt = flv ? ".flv" : ".mp4";
                long sum = 0;
                for (int i = 0; i < segs.length(); i++) {
                    JSONObject so = segs.getJSONObject(i);
                    long sz = so.optLong("size");
                    if (sz <= 0) sz = Math.max(0, Fetcher.probe(so.optString("url"), BiliApi.REF_VIDEO));
                    sum += sz;
                }
                t.total = sum;
                List<File> segFiles = new ArrayList<>();
                for (int i = 0; i < segs.length(); i++) {
                    if (t.cancelled) throw new Exception("已取消");
                    JSONObject so = segs.getJSONObject(i);
                    File sf = new File(tmpDir, t.id + "_seg" + i + outExt);
                    segFiles.add(sf);
                    fetch(so.optString("url"), so.optJSONArray("backups"), sf,
                            BiliApi.REF_VIDEO, pg, cc);
                }
                if (t.cancelled) throw new Exception("已取消");
                if (segFiles.size() == 1) {
                    resultFile = segFiles.get(0);
                } else {
                    File merged = new File(tmpDir, t.id + "_all" + outExt);
                    Fetcher.concat(segFiles, merged, flv);
                    resultFile = merged;
                    AppLog.i("Task", t.id + " durl 多段拼接完成 segs=" + segFiles.size()
                            + " bytes=" + merged.length());
                }
            } else {
                dashPath = true;
                String videoUrl = stream.optString("videoUrl");
                String audioUrl = stream.optString("audioUrl");
                if (videoUrl.length() == 0 && audioUrl.length() == 0) throw new Exception("没有可用流");
                // 接口常不带 size，主动探一次 Content-Length，进度才准
                long vs = stream.optLong("videoSize");
                long as = stream.optLong("audioSize");
                if (vs <= 0 && videoUrl.length() > 0) vs = Math.max(0, Fetcher.probe(videoUrl, BiliApi.REF_VIDEO));
                if (!t.videoOnly && as <= 0 && audioUrl.length() > 0) {
                    as = Math.max(0, Fetcher.probe(audioUrl, BiliApi.REF_VIDEO));
                }
                t.total = vs + as;

                t.status = "download";
                if (videoUrl.length() > 0 && !t.audioOnly) {
                    fetch(videoUrl, stream.optJSONArray("videoBackups"), vFile,
                            BiliApi.REF_VIDEO, pg, cc);
                }
                if (audioUrl.length() > 0 && !t.videoOnly) {
                    fetch(audioUrl, stream.optJSONArray("audioBackups"), aFile,
                            BiliApi.REF_VIDEO, pg, cc);
                }
                if (t.cancelled) throw new Exception("已取消");

                if (t.audioOnly || videoUrl.length() == 0) {
                    resultFile = new File(tmpDir, t.id + "_audio.m4a");
                    Fetcher.copy(aFile, resultFile);
                } else if (t.videoOnly) {
                    // 仅视频：不下载音频、不合并，直接把视频流导出为 .mp4
                    resultFile = vFile;
                } else if (burnPlan) {
                    // 要合成弹幕：先合并到临时文件（转码输入需要完整音视频），随后再合成
                    t.status = "merge";
                    t.mergePct = 0;
                    File merged = new File(tmpDir, t.id + ".mp4");
                    if (Muxer.merge(vPath, aPath, merged.getAbsolutePath(), pct -> t.mergePct = pct)) {
                        resultFile = merged;
                    } else {
                        AppLog.w("Task", t.id + " 合并失败，降级为分轨保存");
                        separate = true;
                        resultFile = null;
                    }
                } else {
                    t.status = "merge";
                    t.mergePct = 0;
                    // 优先直接合并写入下载目录：免去「先合并到缓存再整文件复制」，长视频快很多且不占双份空间
                    mergedDirect = tryMergeDirect(t, base, vPath, aPath);
                    if (!mergedDirect) {
                        t.mergePct = -1;
                        File merged = new File(tmpDir, t.id + ".mp4");
                        if (Muxer.merge(vPath, aPath, merged.getAbsolutePath(), pct -> t.mergePct = pct)) {
                            resultFile = merged;
                        } else {
                            // 合并失败：分轨导出，至少不白下
                            AppLog.w("Task", t.id + " 合并失败，降级为分轨保存");
                            separate = true;
                            resultFile = null;
                        }
                    }
                }
            }
            // 弹幕：合成到视频内（仅 DASH 单个视频文件；仅音频 / durl / 合并失败自动改存 XML）
            if (burnPlan) dmXml = BiliApi.danmaku(t.cid);
            if (burnPlan && dashPath && !separate && resultFile != null && !t.audioOnly
                    && dmXml != null && dmXml.length() > 100) {
                if (t.cancelled) throw new Exception("已取消");
                t.status = "merge";
                t.stage = "burn";
                t.mergePct = 0;
                long burnStart = System.currentTimeMillis();
                AppLog.i("Task", t.id + " 开始合成弹幕 " + t.quality + " 不透明度=" + t.dmOpacity
                        + "% 显示区域=" + t.dmArea + "%");
                burnedDirect = tryBurnDirect(t, base, resultFile.getAbsolutePath(), dmXml);
                if (t.cancelled) {
                    if (burnedDirect) discardDirect(t);
                    throw new Exception("已取消");
                }
                if (burnedDirect) {
                    burned = true;
                } else {
                    File burnedFile = new File(tmpDir, t.id + "_burn.mp4");
                    if (Burner.burn(resultFile.getAbsolutePath(), dmXml, burnedFile.getAbsolutePath(),
                            t.dmOpacity, t.dmArea, pct -> t.mergePct = pct, () -> t.cancelled)) {
                        if (t.cancelled) throw new Exception("已取消");
                        resultFile = burnedFile;
                        burned = true;
                    } else {
                        if (t.cancelled) throw new Exception("已取消");
                        burnFailed = true;
                        AppLog.w("Task", t.id + " 弹幕合成失败，保留原视频");
                    }
                }
                t.stage = "";
                t.mergePct = -1;
                if (burned) {
                    // 合成会重新编码成 H.264，质量标签里的编码同步改掉
                    t.quality = t.quality.replaceAll(" · (AV1|H\\.265|H\\.264)$", "") + " · H.264";
                    AppLog.i("Task", t.id + " 弹幕合成完成 耗时="
                            + ((System.currentTimeMillis() - burnStart) / 1000) + "s");
                }
            }

            if (t.cancelled) {
                if (mergedDirect || burnedDirect) discardDirect(t);   // 取消时把已直接写入下载目录的文件也删掉
                throw new Exception("已取消");
            }

            // 文件名（base 已在前面算好）
            if (burnedDirect) {
                // 合成弹幕并直接写入下载目录：t.filePath / t.uri / t.files 均已填好
            } else if (mergedDirect) {
                // 已直接写入下载目录：t.filePath / t.uri / t.files 均已填好
            } else if (separate) {
                String[] r1 = export(t, vFile, base + "_视频.mp4", "video/mp4");
                String[] r2 = export(t, aFile, base + "_音频.m4a", "audio/mp4");
                t.filePath = r1[0];
                t.uri = r1[1];
                trackExported(t, r1);
                trackExported(t, r2);
                t.note = "合并失败，已分轨保存（视频 + 音频）";
            } else if (t.audioOnly || resultFile == null || resultFile.getName().endsWith(".m4a")) {
                String[] res = export(t, resultFile, base + ".m4a", "audio/mp4");
                t.filePath = res[0];
                t.uri = res[1];
                trackExported(t, res);
            } else {
                boolean flvOut = outExt.equals(".flv");
                String[] res = export(t, resultFile, base + outExt,
                        flvOut ? "video/x-flv" : "video/mp4");
                t.filePath = res[0];
                t.uri = res[1];
                trackExported(t, res);
            }

            // 弹幕：合成模式已在上面完成；其余情况保存 XML（合成失败也会兜底存 XML）
            String dmNote = "";
            if (t.danmaku && t.cid > 0) {
                if (burned) {
                    dmNote = "已合成弹幕";
                } else {
                    if (dmXml == null) dmXml = BiliApi.danmaku(t.cid);
                    if (dmXml != null && dmXml.length() > 100) {
                        try {
                            String xmlUri = exportText(t, dmXml.getBytes("UTF-8"), safe(t.name) + ".xml", "text/xml");
                            if (xmlUri != null && xmlUri.length() > 0) {
                                t.files.add(xmlUri);
                                dmNote = burnFailed ? "弹幕合成失败，已保存 XML" : "已附带弹幕";
                            }
                        } catch (Exception ignored) {}
                    } else if (burnFailed) {
                        dmNote = "弹幕合成失败";
                    }
                }
            }
            if (dmNote.length() > 0) {
                t.note = (t.note == null || t.note.length() == 0) ? dmNote : (t.note + " · " + dmNote);
            }

            t.status = "done";
            if (t.done > t.total) t.total = t.done;      // 探测失败时按实际下载字节修正
            t.done = t.total > 0 ? t.total : t.done;
            t.mergePct = -1;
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
            t.stage = "";
            t.mergePct = -1;
        } finally {
            t.running = false;
            // 成功：清掉该任务的全部临时文件（视频 / 音频 / 分片 / 中间文件）
            // 失败或取消：保留断点文件（.tmp / .partN 等），重试时由 Fetcher 续传；删除 / 清空任务时再清
            if ("done".equals(t.status)) cleanupTmp(t);
            if (!hasActiveWork()) DownloadService.stop(ctx);
        }
    }

    /** 自定义下载（任意 http/https 直链）：探测大小 → 多线程 / 断点续传下载 → 按文件名导出 */
    private void runUrlTask(Task t, long t0) throws Exception {
        Fetcher.Cancel cc = () -> t.cancelled;
        final java.util.concurrent.atomic.AtomicLong acc = new java.util.concurrent.atomic.AtomicLong(0);
        Fetcher.Progress pg = new Fetcher.Progress() {
            public void add(long n) { t.done = acc.addAndGet(n); }
            public void resume(long n) { t.done = acc.addAndGet(n); t.lastDone += n; }
        };
        t.status = "download";
        File raw = new File(tmpDir, t.id + "_raw");
        long sz = Fetcher.probePlain(t.url, null);
        if (sz > 0) t.total = sz;
        try {
            Fetcher.downloadPlain(t.url, raw, null, threads, pg, cc);
        } catch (Exception e) {
            if (t.cancelled) throw new Exception("已取消");
            // 403 / 401 常见于防盗链：带上该链接的来源站（Referer = 协议 + 域名）再试一次
            if (isHotlinkBlock(e)) {
                String ref = originOf(t.url);
                AppLog.w("Task", t.id + " 直链返回 " + e.getMessage() + "，疑似防盗链，带 Referer 重试");
                acc.set(0);
                t.done = 0;
                t.lastDone = 0;
                t.total = 0;
                long sz2 = Fetcher.probePlain(t.url, ref);
                if (sz2 > 0) t.total = sz2;
                Fetcher.downloadPlain(t.url, raw, ref, threads, pg, cc);
            } else {
                throw e;
            }
        }
        if (t.cancelled) throw new Exception("已取消");
        String fn = (t.fileName == null || t.fileName.length() == 0) ? guessFileName(t.url) : t.fileName;
        String[] res = export(t, raw, fn, mimeOf(fn));
        t.filePath = res[0];
        t.uri = res[1];
        trackExported(t, res);
        t.status = "done";
        t.done = raw.length();
        if (t.total <= 0) t.total = t.done;
        t.speed = 0;
        AppLog.i("Task", "任务完成 " + t.id + " kind=url bytes=" + t.done
                + " 耗时=" + ((System.currentTimeMillis() - t0) / 1000) + "s");
        persistDone();
    }

    /** 是否像防盗链拦截（401 / 403 / 400） */
    private static boolean isHotlinkBlock(Exception e) {
        String m = e.getMessage();
        if (m == null) return false;
        return m.contains("HTTP 403") || m.contains("HTTP 401") || m.contains("HTTP 400");
    }

    /** 链接的来源站：scheme://host/（防盗链重试时的 Referer） */
    static String originOf(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            String host = u.getHost();
            if (host == null || host.length() == 0) return null;
            int port = u.getPort();
            return u.getProtocol() + "://" + host + (port > 0 ? ":" + port : "") + "/";
        } catch (Exception e) {
            return null;
        }
    }

    public static String treeLabel(Context ctx, Uri treeUri) {
        if (treeUri == null) return "";
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId != null && docId.length() > 0) {
                if (docId.startsWith("primary:")) {
                    String sub = docId.substring("primary:".length());
                    return sub.length() == 0 ? "内部存储根目录" : sub;
                }
                int colon = docId.indexOf(':');
                if (colon >= 0 && colon < docId.length() - 1) {
                    return docId.substring(colon + 1);
                }
                return docId;
            }
        } catch (Exception ignored) {}
        String seg = treeUri.getLastPathSegment();
        return (seg == null || seg.length() == 0) ? "自定义目录" : seg;
    }

    private String queryDisplayName(Uri docUri, String fallback) {
        if (docUri == null) return fallback;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && n.length() > 0) return n;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
        return fallback;
    }

    private void scanCustomDocIfPrimary(String treeUriStr, String actualName, String mime) {
        try {
            Uri treeUri = Uri.parse(treeUriStr);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId != null && docId.startsWith("primary:")) {
                String sub = docId.substring("primary:".length());
                File root = Environment.getExternalStorageDirectory();
                File dir = sub.length() == 0 ? root : new File(root, sub);
                File target = new File(dir, actualName);
                if (target.exists()) {
                    MediaScannerConnection.scanFile(ctx,
                            new String[]{target.getAbsolutePath()},
                            (mime != null && mime.length() > 0) ? new String[]{mime} : null,
                            null);
                }
            }
        } catch (Exception ignored) {}
    }

    private static String fmtDirPrefix(String label) {
        String l = label == null ? "" : label.trim();
        while (l.startsWith("/")) l = l.substring(1);
        while (l.endsWith("/")) l = l.substring(0, l.length() - 1);
        return "/" + (l.length() == 0 ? "自定义目录" : l);
    }

    private Uri createCustomDoc(String treeUriStr, String fileName, String fallbackMime) throws Exception {
        if (treeUriStr == null || treeUriStr.length() == 0) return null;
        Uri treeUri = Uri.parse(treeUriStr);
        String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri parentDoc = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
        String docMime = mimeOf(fileName);
        if ("application/octet-stream".equals(docMime) && fallbackMime != null && fallbackMime.length() > 0) {
            docMime = fallbackMime;
        }
        return DocumentsContract.createDocument(ctx.getContentResolver(), parentDoc, docMime, fileName);
    }

    private boolean deleteContentUri(Uri u) {
        if (u == null) return false;
        try {
            if (DocumentsContract.isDocumentUri(ctx, u)) {
                return DocumentsContract.deleteDocument(ctx.getContentResolver(), u);
            }
        } catch (Exception ignored) {}
        try {
            ctx.getContentResolver().delete(u, null, null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 取消时丢弃已直接写入下载目录的文件（避免取消的任务留下孤儿文件） */
    private void discardDirect(Task t) {
        if (t == null) return;
        for (String f : new ArrayList<>(t.files)) {
            if (f == null || f.length() == 0) continue;
            try {
                if (f.startsWith("content://")) {
                    deleteContentUri(Uri.parse(f));
                } else {
                    String p = f.startsWith("file://") ? f.substring(7) : f;
                    if (p.startsWith("/")) {
                        //noinspection ResultOfMethodCallIgnored
                        new File(p).delete();
                    }
                }
            } catch (Exception ignored) {}
        }
        t.files.clear();
        t.filePath = "";
        t.uri = "";
    }

    /**
     * 合并并直接写入下载目录（自定义 SAF 目录 / Android 10+ MediaStore / 普通文件）。
     * 成功时填好 t.filePath / t.uri / t.files 并返回 true；失败返回 false 由调用方回退到临时文件合并。
     */
    private boolean tryMergeDirect(Task t, String base, String vPath, String aPath) {
        String fileName = base + ".mp4";
        String customTree = (t != null && t.saveTreeUri != null) ? t.saveTreeUri.trim() : "";
        if (customTree.length() > 0) {
            Uri uri = null;
            android.os.ParcelFileDescriptor pfd = null;
            try {
                uri = createCustomDoc(customTree, fileName, "video/mp4");
                if (uri == null) return false;
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw");
                if (pfd == null) {
                    deleteContentUri(uri);
                    return false;
                }
                boolean ok = Muxer.mergeToFd(vPath, aPath, pfd.getFileDescriptor(), pct -> t.mergePct = pct);
                try { pfd.close(); } catch (Exception ignored) {}
                pfd = null;
                if (!ok) {
                    deleteContentUri(uri);
                    return false;
                }
                String actual = queryDisplayName(uri, fileName);
                scanCustomDocIfPrimary(customTree, actual, "video/mp4");
                t.filePath = fmtDirPrefix(t.saveDirLabel) + "/" + actual;
                t.uri = uri.toString();
                t.files.add(uri.toString());
                AppLog.i("Task", "合并完成并直接写入自定义目录 " + actual);
                return true;
            } catch (Throwable e) {
                AppLog.w("Task", "直接合并写入自定义目录失败，回退临时文件: " + e.getClass().getSimpleName());
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
                try { if (uri != null) deleteContentUri(uri); } catch (Exception ignored) {}
                return false;
            }
        }
        if (autoSave && Build.VERSION.SDK_INT >= 29) {
            Uri uri = null;
            android.os.ParcelFileDescriptor pfd = null;
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/bili-saver");
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw");
                if (pfd == null) {
                    ctx.getContentResolver().delete(uri, null, null);
                    return false;
                }
                boolean ok = Muxer.mergeToFd(vPath, aPath, pfd.getFileDescriptor(), pct -> t.mergePct = pct);
                try { pfd.close(); } catch (Exception ignored) {}
                pfd = null;
                if (!ok) {
                    ctx.getContentResolver().delete(uri, null, null);
                    return false;
                }
                ContentValues doneCv = new ContentValues();
                doneCv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                try { ctx.getContentResolver().update(uri, doneCv, null, null); } catch (Exception ignored) {}
                t.filePath = "/Download/bili-saver/" + fileName;
                t.uri = uri.toString();
                t.files.add(uri.toString());
                AppLog.i("Task", "合并完成并直接写入下载目录 " + fileName);
                return true;
            } catch (Throwable e) {
                AppLog.w("Task", "直接合并写入失败，回退临时文件: " + e.getClass().getSimpleName());
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
                try { if (uri != null) ctx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                return false;
            }
        }
        // autoSave=false 或 Android 10 以下：目标是普通文件，直接合并写入
        try {
            File dest;
            if (!autoSave) {
                File outDir = ctx.getExternalFilesDir("bili-saver");
                if (outDir == null) outDir = new File(ctx.getFilesDir(), "bili-saver");
                //noinspection ResultOfMethodCallIgnored
                outDir.mkdirs();
                dest = new File(outDir, fileName);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "bili-saver");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                dest = new File(dir, fileName);
            }
            //noinspection ResultOfMethodCallIgnored
            if (dest.exists()) dest.delete();
            if (!Muxer.merge(vPath, aPath, dest.getAbsolutePath(), pct -> t.mergePct = pct)) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                return false;
            }
            if (!autoSave) {
                t.filePath = dest.getAbsolutePath();
                t.uri = "";
                trackExported(t, new String[]{dest.getAbsolutePath(), ""});
            } else {
                t.filePath = "/Download/bili-saver/" + fileName;
                t.uri = "file://" + dest.getAbsolutePath();
                trackExported(t, new String[]{t.filePath, t.uri});
            }
            AppLog.i("Task", "合并完成并直接写入 " + dest.getAbsolutePath());
            return true;
        } catch (Throwable e) {
            AppLog.w("Task", "直接合并写入失败，回退临时文件: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * 合成弹幕并直接写入下载目录（Android 10+ 写 MediaStore 文件描述符；旧系统/不保存到下载目录写普通文件）。
     * 成功时填好 t.filePath / t.uri / t.files 并返回 true；失败返回 false 由调用方回退到临时文件合成。
     */
    private boolean tryBurnDirect(Task t, String base, String srcPath, String xml) {
        String fileName = base + ".mp4";
        String customTree = (t != null && t.saveTreeUri != null) ? t.saveTreeUri.trim() : "";
        if (customTree.length() > 0) {
            Uri uri = null;
            android.os.ParcelFileDescriptor pfd = null;
            try {
                uri = createCustomDoc(customTree, fileName, "video/mp4");
                if (uri == null) return false;
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw");
                if (pfd == null) {
                    deleteContentUri(uri);
                    return false;
                }
                boolean ok = Burner.burnToFd(srcPath, xml, pfd.getFileDescriptor(), t.dmOpacity, t.dmArea,
                        pct -> t.mergePct = pct, () -> t.cancelled);
                try { pfd.close(); } catch (Exception ignored) {}
                pfd = null;
                if (!ok || t.cancelled) {
                    deleteContentUri(uri);
                    return false;
                }
                String actual = queryDisplayName(uri, fileName);
                scanCustomDocIfPrimary(customTree, actual, "video/mp4");
                t.filePath = fmtDirPrefix(t.saveDirLabel) + "/" + actual;
                t.uri = uri.toString();
                t.files.add(uri.toString());
                AppLog.i("Task", "弹幕合成完成并直接写入自定义目录 " + actual);
                return true;
            } catch (Throwable e) {
                AppLog.w("Task", "直接合成写入自定义目录失败，回退临时文件: " + e.getClass().getSimpleName());
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
                try { if (uri != null) deleteContentUri(uri); } catch (Exception ignored) {}
                return false;
            }
        }
        if (autoSave && Build.VERSION.SDK_INT >= 29) {
            Uri uri = null;
            android.os.ParcelFileDescriptor pfd = null;
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/bili-saver");
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "rw");
                if (pfd == null) {
                    ctx.getContentResolver().delete(uri, null, null);
                    return false;
                }
                boolean ok = Burner.burnToFd(srcPath, xml, pfd.getFileDescriptor(), t.dmOpacity, t.dmArea,
                        pct -> t.mergePct = pct, () -> t.cancelled);
                try { pfd.close(); } catch (Exception ignored) {}
                pfd = null;
                if (!ok || t.cancelled) {
                    ctx.getContentResolver().delete(uri, null, null);
                    return false;
                }
                ContentValues doneCv = new ContentValues();
                doneCv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                try { ctx.getContentResolver().update(uri, doneCv, null, null); } catch (Exception ignored) {}
                t.filePath = "/Download/bili-saver/" + fileName;
                t.uri = uri.toString();
                t.files.add(uri.toString());
                AppLog.i("Task", "弹幕合成完成并直接写入下载目录 " + fileName);
                return true;
            } catch (Throwable e) {
                AppLog.w("Task", "直接合成写入失败，回退临时文件: " + e.getClass().getSimpleName());
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
                try { if (uri != null) ctx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                return false;
            }
        }
        // autoSave=false 或 Android 10 以下：目标是普通文件，直接合成写入
        try {
            File dest;
            if (!autoSave) {
                File outDir = ctx.getExternalFilesDir("bili-saver");
                if (outDir == null) outDir = new File(ctx.getFilesDir(), "bili-saver");
                //noinspection ResultOfMethodCallIgnored
                outDir.mkdirs();
                dest = new File(outDir, fileName);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "bili-saver");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                dest = new File(dir, fileName);
            }
            //noinspection ResultOfMethodCallIgnored
            if (dest.exists()) dest.delete();
            if (!Burner.burn(srcPath, xml, dest.getAbsolutePath(), t.dmOpacity, t.dmArea,
                    pct -> t.mergePct = pct, () -> t.cancelled) || t.cancelled) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
                return false;
            }
            if (!autoSave) {
                t.filePath = dest.getAbsolutePath();
                t.uri = "";
                trackExported(t, new String[]{dest.getAbsolutePath(), ""});
            } else {
                t.filePath = "/Download/bili-saver/" + fileName;
                t.uri = "file://" + dest.getAbsolutePath();
                trackExported(t, new String[]{t.filePath, t.uri});
            }
            AppLog.i("Task", "弹幕合成完成并直接写入 " + dest.getAbsolutePath());
            return true;
        } catch (Throwable e) {
            AppLog.w("Task", "直接合成写入失败，回退临时文件: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** 删除任务在缓存目录里的全部临时文件（含 .tmp / .partN 分片） */
    private void cleanupTmp(Task t) {
        if (t == null || tmpDir == null) return;
        File[] fs = tmpDir.listFiles();
        if (fs == null) return;
        String p1 = t.id + "_", p2 = t.id + ".";
        for (File f : fs) {
            if (f == null) continue;
            String n = f.getName();
            if (n.startsWith(p1) || n.startsWith(p2)) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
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
                // 不再预先删 dest：已有的 .tmp / .partN / 完整文件都会被 Fetcher 用于续传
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
    private String[] export(Task t, File src, String fileName, String mime) throws Exception {
        String customTree = (t != null && t.saveTreeUri != null) ? t.saveTreeUri.trim() : "";
        if (customTree.length() > 0) {
            Uri uri = null;
            try {
                uri = createCustomDoc(customTree, fileName, mime);
                if (uri != null) {
                    try (OutputStream os = ctx.getContentResolver().openOutputStream(uri);
                         InputStream in = new java.io.FileInputStream(src)) {
                        if (os == null) throw new Exception("无法打开自定义目录输出流");
                        byte[] buf = new byte[256 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    String actual = queryDisplayName(uri, fileName);
                    scanCustomDocIfPrimary(customTree, actual, mime);
                    return new String[]{fmtDirPrefix(t.saveDirLabel) + "/" + actual, uri.toString()};
                }
            } catch (Exception e) {
                if (uri != null) deleteContentUri(uri);
                AppLog.w("Task", "自定义目录导出失败，回退默认目录: " + e.getClass().getSimpleName());
                if (t != null) {
                    String tip = "自定义目录不可写，已存至默认目录";
                    t.note = (t.note == null || t.note.length() == 0) ? tip : (t.note + " · " + tip);
                }
            }
        }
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

    private String exportText(Task t, byte[] data, String fileName, String mime) throws Exception {
        String customTree = (t != null && t.saveTreeUri != null) ? t.saveTreeUri.trim() : "";
        if (customTree.length() > 0) {
            Uri uri = null;
            try {
                uri = createCustomDoc(customTree, fileName, mime);
                if (uri != null) {
                    try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                        if (os == null) throw new Exception("无法打开输出流");
                        os.write(data);
                    }
                    return uri.toString();
                }
            } catch (Exception e) {
                if (uri != null) deleteContentUri(uri);
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/bili-saver");
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return "";
            try (OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                os.write(data);
            }
            return uri.toString();
        }
        return "";
    }

    /** 记录该任务导出的文件（content:// 或绝对路径），供「删除」时同步删除原文件 */
    private void trackExported(Task t, String[] res) {
        if (t == null || res == null) return;
        String u = res.length > 1 ? res[1] : "";
        String target = "";
        if (u != null && u.startsWith("content://")) target = u;
        else if (u != null && u.startsWith("file://")) target = u.substring(7);
        else if (res.length > 0 && res[0] != null && res[0].startsWith("/")) target = res[0];
        if (target.length() > 0 && !t.files.contains(target)) t.files.add(target);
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
                o.put("bvid", t.bvid);
                o.put("cid", t.cid);
                o.put("kind", t.kind);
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
                o.put("videoOnly", t.videoOnly);
                o.put("mergePct", t.mergePct);
                o.put("stage", t.stage);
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
        AppLog.i("Task", "重试 " + id + "（断点文件保留，已下载的部分会续传）");
        t.cancelled = false;
        t.done = 0;
        t.total = 0;
        t.error = "";
        t.speed = 0;
        t.lastDone = 0;
        t.lastTime = System.currentTimeMillis();
        submit(t);
        DownloadService.start(ctx);
    }

    public void remove(String id) {
        Task t = tasks.get(id);
        if (t == null) return;
        if (t.running) {
            t.cancelled = true;
            return;
        }
        tasks.remove(id);
        cleanupTmp(t);
        persistDone();
    }

    /**
     * 删除已完成任务，并同步删除它导出的所有原文件（视频 / 分轨音频 / 弹幕 xml）。
     * 返回 { ok, deleted, failed, msg }
     */
    public JSONObject deleteTask(String id) {
        JSONObject out = new JSONObject();
        try {
            Task t = tasks.get(id);
            if (t == null) {
                out.put("ok", true);
                out.put("deleted", 0);
                out.put("failed", 0);
                return out;
            }
            if (t.running) {
                out.put("ok", false);
                out.put("msg", "任务正在进行，请先取消");
                return out;
            }
            List<String> targets = new ArrayList<>(t.files);
            if (targets.isEmpty()) {
                if (t.uri != null && t.uri.length() > 0) targets.add(t.uri);
                else if (t.filePath != null && t.filePath.length() > 0) targets.add(t.filePath);
            }
            int deleted = 0, failed = 0;
            List<String> remaining = new ArrayList<>();
            for (String target : targets) {
                if (target == null || target.length() == 0) continue;
                boolean ok = false;
                try {
                    if (target.startsWith("content://")) {
                        deleteContentUri(Uri.parse(target));
                        ok = true;
                    } else {
                        File f = new File(target.startsWith("file://") ? target.substring(7) : target);
                        ok = !f.exists() || f.delete();
                    }
                } catch (Exception e) {
                    ok = false;
                    AppLog.w("Task", "删除文件失败: " + e.getClass().getSimpleName());
                }
                if (ok) {
                    deleted++;
                } else {
                    failed++;
                    remaining.add(target);
                }
            }
            if (failed == 0) {
                tasks.remove(id);
                cleanupTmp(t);
            } else {
                t.files.clear();
                t.files.addAll(remaining);
            }
            persistDone();
            AppLog.i("Task", "删除任务与文件 " + id + " files=" + deleted + " failed=" + failed);
            out.put("ok", failed == 0);
            out.put("deleted", deleted);
            out.put("failed", failed);
            if (failed > 0) out.put("msg", "有 " + failed + " 个文件未能删除");
        } catch (Exception e) {
            try {
                out = new JSONObject();
                out.put("ok", false);
                out.put("msg", e.getMessage() == null ? e.toString() : e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 是否有排队 / 进行中的任务（用于前台通知服务） */
    public boolean hasActiveWork() {
        for (Task t : tasks.values()) {
            if (t.running) return true;
            String s = t.status;
            if ("wait".equals(s) || "parse".equals(s) || "download".equals(s) || "merge".equals(s)) return true;
        }
        return false;
    }

    public int activeTaskCount() {
        int n = 0;
        for (Task t : tasks.values()) {
            if (t.running || "wait".equals(t.status) || "parse".equals(t.status)
                    || "download".equals(t.status) || "merge".equals(t.status)) n++;
        }
        return n;
    }

    /** 进行中任务的总进度百分比；未知总大小时返回 -1 */
    public int progressPercent() {
        long done = 0, total = 0;
        for (Task t : tasks.values()) {
            if (t.running || "wait".equals(t.status) || "parse".equals(t.status)
                    || "download".equals(t.status) || "merge".equals(t.status)) {
                done += Math.max(0, t.done);
                if (t.total > 0) total += t.total;
            }
        }
        if (total <= 0) return -1;
        return (int) Math.max(0, Math.min(100, done * 100 / total));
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
        for (String d : del) {
            Task t = tasks.remove(d);
            cleanupTmp(t);
        }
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
