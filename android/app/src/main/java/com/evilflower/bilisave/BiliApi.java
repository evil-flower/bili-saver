package com.evilflower.bilisave;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B 站接口封装。只依赖 org.json + HttpURLConnection，无第三方库。
 */
public class BiliApi {

    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/126.0.0.0 Safari/537.36";

    public static final String REF_VIDEO = "https://www.bilibili.com/";
    public static final String REF_BANGUMI = "https://www.bilibili.com/bangumi/";

    public static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/126.0.0.0 Mobile Safari/537.36";

    /** 登录页（B 站官方 H5，内含扫码 / 短信 / 密码三种方式） */
    public static final String LOGIN_URL =
            "https://passport.bilibili.com/h5-app/passport/login?gourl=https%3A%2F%2Fwww.bilibili.com&navhide=1";

    /** 用户 Cookie（SESSDATA 等），登录后才有 1080P+ */
    public static volatile String cookie = "";

    // ---------------------------------------------------------------- 网络基础

    public static HttpURLConnection open(String url, String referer) throws IOException {
        if (referer == null) return openPlain(url, null);
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "identity");
        // 实测：只带 UA+Referer 会被 B 站 WAF 判 412，
        // 必须凑齐 Origin + Sec-Fetch-* 这一整套浏览器指纹才放行。
        c.setRequestProperty("Referer", referer);
        c.setRequestProperty("Origin", "https://www.bilibili.com");
        c.setRequestProperty("Accept", "application/json, text/plain, */*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        c.setRequestProperty("Sec-Fetch-Site", "same-site");
        c.setRequestProperty("Sec-Fetch-Mode", "cors");
        c.setRequestProperty("Sec-Fetch-Dest", "empty");
        c.setRequestProperty("sec-ch-ua",
                "\"Chromium\";v=\"126\", \"Google Chrome\";v=\"126\", \"Not-A.Brand\";v=\"24\"");
        c.setRequestProperty("sec-ch-ua-mobile", "?0");
        c.setRequestProperty("sec-ch-ua-platform", "\"Windows\"");
        if (cookie != null && cookie.length() > 0) {
            c.setRequestProperty("Cookie", cookie);
        }
        return c;
    }

    /**
     * 通用直链（自定义下载）的普通浏览器请求头：不带 B 站 Origin / Sec-Fetch / Cookie。
     * referer 为空时不带 Referer；绕过防盗链时可传来源站地址（scheme://host/）。
     */
    public static HttpURLConnection openPlain(String url, String referer) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (referer != null && referer.length() > 0) {
            c.setRequestProperty("Referer", referer);
        }
        return c;
    }

    static String readAll(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        r.close();
        return sb.toString();
    }

    static byte[] readBytes(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        try { in.close(); } catch (Exception ignored) {}
        return bo.toByteArray();
    }

    /** 解 raw deflate（raw=true）或 zlib 包装的 deflate（raw=false）；均失败抛异常 */
    static byte[] inflate(byte[] data, boolean raw) throws IOException {
        java.util.zip.Inflater inf = new java.util.zip.Inflater(raw);
        try {
            inf.setInput(data);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                } else {
                    bo.write(buf, 0, n);
                }
            }
            return bo.toByteArray();
        } catch (Exception e) {
            throw new IOException("解压失败: " + e.getMessage());
        } finally {
            try { inf.end(); } catch (Exception ignored) {}
        }
    }

    public static String get(String url, String referer) throws IOException {
        try {
            HttpURLConnection c = open(url, referer);
            int code = c.getResponseCode();
            InputStream in = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            byte[] raw = in == null ? new byte[0] : readBytes(in);
            // 弹幕接口即使带了 Accept-Encoding: identity 仍返回 Content-Encoding: deflate（裸 deflate），
            // 直接按文本读会乱码/损坏，这里按响应头统一解压（gzip / deflate 裸流或 zlib 包装都兼容）
            String ce = c.getContentEncoding();
            if (raw.length > 0 && ce != null) {
                ce = ce.toLowerCase();
                try {
                    if (ce.contains("gzip")) {
                        raw = readBytes(new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(raw)));
                    } else if (ce.contains("deflate")) {
                        try {
                            raw = inflate(raw, true);
                        } catch (IOException e1) {
                            raw = inflate(raw, false);
                        }
                    }
                } catch (Exception e) {
                    AppLog.w("Http", "解压响应失败(" + ce + "): " + e.getMessage());
                }
            }
            String body = raw.length == 0 ? "" : new String(raw, "UTF-8");
            c.disconnect();
            if (code == 412) {
                AppLog.w("Http", "HTTP 412 风控拦截 " + AppLog.hostPath(url));
                throw new IOException("B站风控拦截(412)：去「设置」填 Cookie 后重试");
            }
            if (code < 200 || code >= 400) {
                AppLog.w("Http", "HTTP " + code + " " + AppLog.hostPath(url));
                throw new IOException("HTTP " + code);
            }
            return body;
        } catch (IOException e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (!m.startsWith("HTTP ") && !m.startsWith("B站风控")) {
                AppLog.w("Http", "请求异常 " + AppLog.hostPath(url) + ": " + m);
            }
            throw e;
        }
    }

    public static JSONObject getJson(String url, String referer) throws Exception {
        return new JSONObject(get(url, referer));
    }

    private static volatile boolean buvidTried = false;

    public static void buvidReset() {
        buvidTried = false;
    }

    /** 首次请求前补一个 buvid3 指纹，能明显降低被 412 拦截的概率 */
    public static synchronized void ensureBuvid() {
        if (buvidTried) return;
        if (cookie != null && cookie.contains("buvid3=")) {
            buvidTried = true;
            return;
        }
        buvidTried = true;
        try {
            JSONObject r = new JSONObject(get("https://api.bilibili.com/x/frontend/finger/spi", REF_VIDEO));
            JSONObject d = r.optJSONObject("data");
            if (d != null) {
                String b3 = d.optString("b_3");
                if (b3.length() > 0) {
                    String base = cookie == null ? "" : cookie.trim();
                    if (base.length() > 0 && !base.endsWith(";")) base = base + "; ";
                    cookie = base + "buvid3=" + b3;
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- 链接解析

    static String resolveShort(String url) {
        try {
            HttpURLConnection c = open(url, REF_VIDEO);
            c.setInstanceFollowRedirects(true);
            c.setRequestMethod("GET");
            c.getResponseCode();
            String finalUrl = c.getURL() == null ? url : c.getURL().toString();
            c.disconnect();
            if (finalUrl != null && finalUrl.length() > 0) return finalUrl;
        } catch (Exception e) {
            AppLog.w("ShortLink", "短链解析失败 " + AppLog.host(url) + ": " + e.getMessage());
        }
        return url;
    }

    /** 从任意分享文案里抠出第一个 http(s) 链接 */
    static final Pattern URL_PAT =
            Pattern.compile("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");

    static String extractUrl(String text) {
        if (text == null) return null;
        Matcher m = URL_PAT.matcher(text);
        if (m.find()) return m.group();
        // 没有协议头，但明显是 B 站链接
        Matcher m2 = Pattern.compile("((?:www\\.)?(?:b23\\.tv|bilibili\\.com)/[^\\s\\u4e00-\\u9fa5]+)")
                .matcher(text);
        if (m2.find()) return "https://" + m2.group(1);
        return null;
    }

    /** B 站 DRM（Widevine / bili_drm）加密内容的统一提示文案；不尝试解密，直接明确拒绝 */
    public static final String DRM_MSG = "该视频受 B 站 DRM 加密保护，无法直接下载";

    /** 接口 is_drm 可能是布尔 true / 数字 1 / 字符串 "true"，统一判断 */
    static boolean isDrm(JSONObject d) {
        if (d == null) return false;
        Object o = d.opt("is_drm");
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        String v = String.valueOf(o);
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    static long parseLongSafe(String v) {
        try {
            return Long.parseLong(v);
        } catch (Exception e) {
            return 0;
        }
    }

    static String pick(String s, String regex, int group) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(s);
        if (m.find()) return m.group(group);
        return null;
    }

    static String thumb(String imgUrl) {
        if (imgUrl == null || imgUrl.length() == 0) return "";
        if (imgUrl.startsWith("//")) imgUrl = "https:" + imgUrl;
        try {
            HttpURLConnection c = open(imgUrl, REF_VIDEO);
            InputStream in = c.getInputStream();
            Bitmap b = BitmapFactory.decodeStream(in);
            in.close();
            c.disconnect();
            if (b == null) return "";
            int w = 480;
            if (b.getWidth() > w) {
                b = Bitmap.createScaledBitmap(b, w, Math.max(1, b.getHeight() * w / b.getWidth()), true);
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 72, bo);
            return "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** 解析用户输入，返回给前端的结果 JSON */
    public static JSONObject parse(String raw) {
        JSONObject out = new JSONObject();
        try {
            String url = (raw == null ? "" : raw.trim());
            if (url.length() == 0) throw new IOException("请输入链接");
            AppLog.i("Parse", "开始解析，输入长度 " + url.length());

            ensureBuvid();
            // B 站「复制链接」是一整段带中文的分享文案，先抠出真正的 URL 再谈解析
            String link = extractUrl(url);
            if (link != null) {
                url = link;
                if (url.contains("b23.tv") || url.contains("bili2233.cn")) url = resolveShort(url);
            }

            // B 站课程（芝士 /cheese/play/ss… 整门课 或 /cheese/play/ep… 具体课时）：
            // 课程接口与番剧不互通；分享出的 b23.tv 短链每次都不一样，跳转后才是真正的课程地址
            long cheeseSs = 0, cheeseEp = 0;
            Matcher cm = Pattern.compile("/cheese/play/(ss|ep)(\\d+)", Pattern.CASE_INSENSITIVE).matcher(url);
            if (cm.find()) {
                if ("ss".equalsIgnoreCase(cm.group(1))) cheeseSs = parseLongSafe(cm.group(2));
                else cheeseEp = parseLongSafe(cm.group(2));
            } else if (url.contains("cheese")) {
                String v = pick(url, "[?&]season_id=(\\d+)", 1);
                if (v != null) cheeseSs = parseLongSafe(v);
                v = pick(url, "[?&]ep_id=(\\d+)", 1);
                if (v != null) cheeseEp = parseLongSafe(v);
            }

            String bv = pick(url, "(BV[0-9A-Za-z]{10})", 1);
            String epId = pick(url, "ep(\\d+)", 1);
            String ssId = pick(url, "ss(\\d+)", 1);
            String avId = pick(url, "av(\\d{3,})", 1);

            if (cheeseSs <= 0 && cheeseEp <= 0 && bv == null && epId == null && ssId == null && avId == null) {
                // 允许直接粘贴 BV 号 / av 号
                bv = pick(url, "^(BV[0-9A-Za-z]{10})$", 1);
                if (bv == null) throw new IOException("没识别出视频链接，支持 BV/av/ep/ss 与 b23.tv 短链");
            }

            // 多 P 视频链接里的 ?p=N（缺省为第 1P）
            int pPage = 1;
            Matcher pm = Pattern.compile("[?&]p=(\\d+)").matcher(url);
            if (pm.find()) {
                try { pPage = Math.max(1, Integer.parseInt(pm.group(1))); } catch (Exception ignored) {}
            }

            JSONObject res;
            if (cheeseSs > 0 || cheeseEp > 0) {
                if (cheeseEp <= 0) {
                    String qep = pick(url, "[?&]ep_id=(\\d+)", 1);
                    if (qep != null) cheeseEp = parseLongSafe(qep);   // 课程链接带具体课时
                }
                res = parseCheese(cheeseSs, cheeseEp);
            } else if (bv != null) res = parseVideo(bv, pPage);
            else if (epId != null) res = parsePgc("ep_id", epId);
            else if (ssId != null) res = parsePgc("season_id", ssId);
            else res = parseVideo("av" + avId, pPage);

            out.put("ok", true);
            out.put("kind", res.getString("kind"));
            out.put("title", res.getString("title"));
            out.put("owner", res.optString("owner"));
            out.put("cover", res.optString("cover"));
            out.put("bvid", res.optString("bvid"));
            out.put("ep", res.optLong("ep"));
            out.put("groups", res.getJSONArray("groups"));
            out.put("count", res.getInt("count"));
            AppLog.i("Parse", "解析成功 kind=" + out.optString("kind") + " count=" + out.optInt("count"));
        } catch (Exception e) {
            try {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                out.put("ok", false);
                out.put("msg", msg);
                AppLog.w("Parse", "解析失败: " + msg);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    static JSONObject parseVideo(String bvidOrAv, int pPage) throws Exception {
        String q = bvidOrAv.startsWith("av") ? ("aid=" + bvidOrAv.substring(2)) : ("bvid=" + bvidOrAv);
        JSONObject r = getJson("https://api.bilibili.com/x/web-interface/view?" + q, REF_VIDEO);
        if (r.optInt("code") != 0) {
            throw new IOException("接口错误 " + r.optInt("code") + ": " + r.optString("message"));
        }
        JSONObject d = r.getJSONObject("data");
        JSONObject res = new JSONObject();
        res.put("kind", "video");
        res.put("title", d.optString("title"));
        res.put("bvid", d.optString("bvid"));
        res.put("owner", d.optJSONObject("owner") == null ? "" : d.getJSONObject("owner").optString("name"));
        res.put("cover", thumb(d.optString("pic")));

        JSONArray groups = new JSONArray();
        int count = 0;

        JSONArray pages = d.optJSONArray("pages");
        JSONObject season = d.optJSONObject("ugc_season");
        boolean multiP = pages != null && pages.length() > 1;
        String myBvid = d.optString("bvid");
        long myAid = d.optLong("aid");

        if (season != null) {
            // 合集：按分节列出，标注当前 UP 主合集名
            String seasonTitle = season.optString("title");
            JSONArray sections = season.optJSONArray("sections");
            if (sections != null) {
                for (int i = 0; i < sections.length(); i++) {
                    JSONObject sec = sections.getJSONObject(i);
                    JSONArray eps = sec.optJSONArray("episodes");
                    if (eps == null) continue;
                    JSONArray items = new JSONArray();
                    for (int j = 0; j < eps.length(); j++) {
                        JSONObject e = eps.getJSONObject(j);
                        JSONObject arc = e.optJSONObject("arc");
                        boolean mine = (myBvid.length() > 0 && myBvid.equals(e.optString("bvid")))
                                || (myAid > 0 && arc != null && arc.optLong("aid") == myAid);
                        if (mine && multiP) {
                            // 多P视频同时属于合集：合集里的这一项展开成它自己的各 P（合集条目 cid 只是第 1P），
                            // 否则其它 P 在合集模式下看不到也选不了；只把链接指向的那一 P 标 cur
                            int curPage = (pPage >= 1 && pPage <= pages.length()) ? pPage : 1;
                            for (int k = 0; k < pages.length(); k++) {
                                JSONObject pg = pages.getJSONObject(k);
                                JSONObject item = new JSONObject();
                                item.put("bvid", myBvid.length() > 0 ? myBvid : e.optString("bvid"));
                                item.put("cid", pg.optLong("cid"));
                                item.put("ep", 0);
                                item.put("aid", pg.optLong("aid", myAid));
                                int pageNo = pg.optInt("page", k + 1);
                                String part = pg.optString("part");
                                item.put("title", part.length() > 0
                                        ? ("P" + pageNo + " " + part)
                                        : (e.optString("title") + " · P" + pageNo));
                                item.put("dur", pg.optLong("duration"));
                                item.put("badge", e.optString("badge"));
                                if (pageNo == curPage) item.put("cur", true);
                                items.put(item);
                                count++;
                            }
                        } else {
                            JSONObject item = new JSONObject();
                            item.put("bvid", e.optString("bvid"));
                            item.put("cid", e.optLong("cid"));
                            item.put("ep", 0);
                            item.put("title", e.optString("title"));
                            item.put("dur", arc == null ? 0 : arc.optLong("duration"));
                            item.put("badge", e.optString("badge"));
                            // 链接点的是合集里的哪一集：bvid 对得上（或 aid 兜底）就标 cur，前端自动勾选
                            if (mine) item.put("cur", true);
                            items.put(item);
                            count++;
                        }
                    }
                    JSONObject g = new JSONObject();
                    String name = sections.length() > 1 ? sec.optString("title") : seasonTitle;
                    g.put("name", name.length() == 0 ? "合集" : name);
                    g.put("items", items);
                    groups.put(g);
                }
            }
            res.put("kind", "video");
        } else if (pages != null) {
            int curPage = (pPage >= 1 && pPage <= pages.length()) ? pPage : 1;
            JSONArray items = new JSONArray();
            for (int i = 0; i < pages.length(); i++) {
                JSONObject p = pages.getJSONObject(i);
                JSONObject item = new JSONObject();
                item.put("bvid", d.optString("bvid"));
                item.put("cid", p.optLong("cid"));
                item.put("ep", 0);
                String part = p.optString("part");
                item.put("title", multiP ? ("P" + p.optInt("page") + " " + part) : d.optString("title"));
                item.put("dur", p.optLong("duration"));
                item.put("badge", "");
                if (p.optInt("page") == curPage) item.put("cur", true);     // 链接指向的那一 P
                items.put(item);
                count++;
            }
            JSONObject g = new JSONObject();
            g.put("name", multiP ? ("选集 (" + pages.length() + "P)") : "视频");
            g.put("items", items);
            groups.put(g);
        }
        res.put("groups", groups);
        res.put("count", count);
        return res;
    }

    /**
     * B 站课程（芝士课堂）：/cheese/play/ss{season_id} 或 /cheese/play/ep{ep_id}。
     * 课程接口为 api.bilibili.com/pugv/view/web/season（不区分番剧 pgc，直接访问番剧接口会 -404）。
     * 分享链接只有 ss 时默认选中第 1 课时；带 ep / ep_id 时选中对应课时。
     */
    static JSONObject parseCheese(long seasonId, long wantEp) throws Exception {
        String q = seasonId > 0 ? ("season_id=" + seasonId) : ("ep_id=" + wantEp);
        JSONObject r = getJson("https://api.bilibili.com/pugv/view/web/season?" + q, REF_VIDEO);
        if (r.optInt("code") != 0 || r.optJSONObject("data") == null) {
            String msg = r.optString("message");
            throw new IOException("课程接口错误 " + r.optInt("code") + (msg.length() > 0 ? ": " + msg : ""));
        }
        JSONObject d = r.getJSONObject("data");
        JSONObject res = new JSONObject();
        res.put("kind", "cheese");
        res.put("title", d.optString("title"));
        JSONObject up = d.optJSONObject("up_info");
        String upName = up == null ? "" : up.optString("uname");
        res.put("owner", upName.length() > 0 ? upName : "B站课程");
        res.put("cover", thumb(d.optString("cover")));
        res.put("bvid", "");
        res.put("ep", wantEp > 0 ? wantEp : 0);

        JSONArray groups = new JSONArray();
        int count = 0;
        JSONArray eps = d.optJSONArray("episodes");
        if (eps != null && eps.length() > 0) {
            JSONArray items = new JSONArray();
            long pickEp = wantEp;
            for (int i = 0; i < eps.length(); i++) {
                JSONObject e = eps.getJSONObject(i);
                long id = e.optLong("id");
                JSONObject item = new JSONObject();
                item.put("kind", "cheese");
                item.put("bvid", "");
                item.put("aid", e.optLong("aid"));
                item.put("cid", e.optLong("cid"));
                item.put("ep", id);
                item.put("title", e.optString("title"));
                item.put("dur", e.optLong("duration"));
                String label = e.optString("label");
                if (label.length() == 0) label = e.optString("badge");
                if (label.length() > 0) item.put("badge", label);
                if (pickEp > 0 && id == pickEp) item.put("cur", true);
                items.put(item);
                count++;
            }
            if (pickEp <= 0 && items.length() > 0) {
                JSONObject first = items.getJSONObject(0);
                first.put("cur", true);            // 整门课的分享链接：默认选中第 1 课时
                res.put("ep", first.optLong("ep"));
            }
            JSONObject g = new JSONObject();
            g.put("name", "课程目录 (" + eps.length() + ")");
            g.put("items", items);
            groups.put(g);
        }
        res.put("groups", groups);
        res.put("count", count);
        return res;
    }

    static JSONObject parsePgc(String idKey, String idVal) throws Exception {
        JSONObject r = getJson("https://api.bilibili.com/pgc/view/web/season?" + idKey + "=" + idVal, REF_BANGUMI);
        if (r.optInt("code") != 0 || r.optJSONObject("result") == null) {
            throw new IOException("番剧接口错误 " + r.optInt("code") + ": " + r.optString("message"));
        }
        JSONObject d = r.getJSONObject("result");
        JSONObject res = new JSONObject();
        res.put("kind", "pgc");
        String title = d.optString("title");
        if (title.length() == 0) title = d.optString("season_title");
        res.put("title", title);
        res.put("owner", "番剧 / 影视");
        res.put("cover", thumb(d.optString("cover")));
        res.put("bvid", "");
        res.put("ep", 0);

        JSONArray groups = new JSONArray();
        int count = 0;
        long wantEp = -1;
        if ("ep_id".equals(idKey)) {
            try { wantEp = Long.parseLong(idVal); } catch (Exception ignored) {}
        }

        JSONArray eps = d.optJSONArray("episodes");
        if (eps != null && eps.length() > 0) {
            JSONArray items = new JSONArray();
            for (int i = 0; i < eps.length(); i++) {
                JSONObject e = eps.getJSONObject(i);
                JSONObject item = new JSONObject();
                item.put("bvid", e.optString("bvid"));
                item.put("cid", e.optLong("cid"));
                item.put("ep", e.optLong("id"));
                item.put("aid", e.optLong("aid"));
                String t = e.optString("title");
                String lt = e.optString("long_title");
                if (t.matches("\\d{1,4}")) t = "第" + t + "集";   // 接口里 title 常常只是序号
                if (lt.length() > 0 && !lt.equals(t)) t = t + " " + lt;
                item.put("title", t);
                item.put("dur", e.optLong("duration") / 1000L);
                item.put("badge", e.optString("badge"));
                if (wantEp > 0 && e.optLong("id") == wantEp) item.put("cur", true);
                items.put(item);
                count++;
            }
            JSONObject g = new JSONObject();
            g.put("name", "剧集 (" + eps.length() + ")");
            g.put("items", items);
            groups.put(g);
        }

        // 花絮 / 预告 / 看点等分节
        JSONArray sections = d.optJSONArray("section");
        if (sections != null) {
            for (int i = 0; i < sections.length(); i++) {
                JSONObject sec = sections.getJSONObject(i);
                JSONArray seps = sec.optJSONArray("episodes");
                if (seps == null || seps.length() == 0) continue;
                JSONArray items = new JSONArray();
                for (int j = 0; j < seps.length(); j++) {
                    JSONObject e = seps.getJSONObject(j);
                    JSONObject item = new JSONObject();
                    item.put("bvid", e.optString("bvid"));
                    item.put("cid", e.optLong("cid"));
                    item.put("ep", e.optLong("id"));
                    item.put("aid", e.optLong("aid"));
                    item.put("title", e.optString("title"));
                    item.put("dur", e.optLong("duration") / 1000L);
                    item.put("badge", e.optString("badge"));
                    if (wantEp > 0 && e.optLong("id") == wantEp) item.put("cur", true);
                    items.put(item);
                    count++;
                }
                JSONObject g = new JSONObject();
                g.put("name", sec.optString("title"));
                g.put("items", items);
                groups.put(g);
            }
        }

        res.put("groups", groups);
        res.put("count", count);
        return res;
    }

    // ---------------------------------------------------------------- 取流

    public static final int[][] QUALITY = {
            {127, 8}, {126, 8}, {125, 8}, {120, 8}, {116, 6},
            {112, 5}, {80, 4}, {74, 3}, {64, 2}, {32, 1}, {16, 0}
    };

    public static String qualityName(int qn) {
        switch (qn) {
            case 0: return "自动";
            case 127: return "8K 超高清";
            case 126: return "杜比视界";
            case 125: return "HDR 真彩";
            case 120: return "4K 超清";
            case 116: return "1080P60";
            case 112: return "1080P+";
            case 80: return "1080P 高清";
            case 74: return "720P60";
            case 64: return "720P 高清";
            case 32: return "480P 清晰";
            case 16: return "360P 流畅";
            default: return "未知 " + qn;
        }
    }

    static JSONObject playurlRaw(String kind, String bvid, long aid, long cid, long ep, int qn) throws Exception {
        boolean pgc = "pgc".equals(kind);
        boolean cheese = "cheese".equals(kind);
        ensureBuvid();
        if (qn <= 0) qn = 127;
        String url;
        if (cheese) {
            // 课程专用接口：avid + ep_id + cid 都必传；最高档位为 120（4K），127 不在课程档位表里
            int rq = Math.min(qn, 120);
            url = "https://api.bilibili.com/pugv/player/web/playurl?avid=" + aid
                    + "&ep_id=" + ep + "&cid=" + cid + "&qn=" + rq
                    + "&fnval=4048&fourk=1&platform=pc";
        } else if (pgc) {
            url = "https://api.bilibili.com/pgc/player/web/playurl?ep_id=" + ep
                    + "&cid=" + cid + "&qn=" + qn + "&fnval=4048&fourk=1&platform=pc";
        } else {
            url = "https://api.bilibili.com/x/player/playurl?bvid=" + bvid
                    + "&cid=" + cid + "&qn=" + qn + "&fnval=4048&fourk=1&platform=pc";
        }
        JSONObject r = getJson(url, pgc ? REF_BANGUMI : REF_VIDEO);
        int code = r.optInt("code");
        if (code != 0) {
            String msg = r.optString("message");
            if (code == -10403) msg = "该清晰度需要大会员";
            if (cheese && code == -403) msg = "课程未购买或当前账号无观看权限，请确认已登录购买该课程的账号";
            throw new IOException(msg.length() == 0 ? ("接口错误 " + code) : msg);
        }
        return r;
    }

    /**
     * 这个视频实际有哪些清晰度（HDR / 4K / 8K 都在这里，不能写死）。
     * 返回 { ok, items:[{qn,name}] }
     */
    public static JSONObject qualities(String kind, String bvid, long aid, long cid, long ep) {
        JSONObject out = new JSONObject();
        try {
            JSONObject r = playurlRaw(kind, bvid, aid, cid, ep, 127);
            JSONObject d = "pgc".equals(kind) ? r.optJSONObject("result") : r.optJSONObject("data");
            if (d == null) throw new IOException("没有播放数据");
            if (isDrm(d)) {
                out.put("ok", false);
                out.put("drm", true);
                out.put("msg", DRM_MSG);
                return out;
            }

            JSONArray items = new JSONArray();
            JSONArray aq = d.optJSONArray("accept_quality");
            JSONArray ad = d.optJSONArray("accept_description");
            if (aq != null && aq.length() > 0) {
                for (int i = 0; i < aq.length(); i++) {
                    int qn = aq.optInt(i);
                    String name = (ad != null && i < ad.length()) ? ad.optString(i) : qualityName(qn);
                    JSONObject it = new JSONObject();
                    it.put("qn", qn);
                    it.put("name", name);
                    items.put(it);
                }
            } else {
                // 兜底：用实际的 dash 流去重
                JSONObject dash = d.optJSONObject("dash");
                JSONArray vids = dash == null ? null : dash.optJSONArray("video");
                java.util.TreeSet<Integer> ids = new java.util.TreeSet<>(
                        java.util.Collections.reverseOrder());
                for (int i = 0; vids != null && i < vids.length(); i++) {
                    ids.add(vids.getJSONObject(i).optInt("id"));
                }
                for (Integer qn : ids) {
                    JSONObject it = new JSONObject();
                    it.put("qn", qn);
                    it.put("name", qualityName(qn));
                    items.put(it);
                }
            }
            out.put("ok", items.length() > 0);
            out.put("items", items);
        } catch (Exception e) {
            try {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                out.put("ok", false);
                out.put("msg", msg);
                AppLog.w("Qualities", "获取清晰度失败: " + msg);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /**
     * 选视频流：先按 qn 上限取最高可用档（H.264 / H.265 / AV1 三选一），再按编码偏好选流。
     * codecPref: "auto" / "avc" / "hevc" / "av1"；qn<=0 表示自动（不限档位）。
     * 首选编码在该档位不存在时，按 avc → av1 → hevc 的顺序回退到可用编码。
     */
    static JSONObject pickVideo(JSONArray videos, int qn, String codecPref) {
        if (videos == null || videos.length() == 0) return null;
        int limit = qn > 0 ? qn : 127;
        int bestQn = -1;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject v = videos.optJSONObject(i);
            if (v == null) continue;
            if (v.optInt("id") > limit) continue;
            int cc = v.optInt("codecid");
            if (cc != 7 && cc != 12 && cc != 13) continue;
            if (v.optInt("id") > bestQn) bestQn = v.optInt("id");
        }
        if (bestQn > 0) {
            JSONObject avc = null, hevc = null, av1 = null;
            for (int i = 0; i < videos.length(); i++) {
                JSONObject v = videos.optJSONObject(i);
                if (v == null || v.optInt("id") != bestQn) continue;
                int cc = v.optInt("codecid");
                if (cc == 7 && avc == null) avc = v;
                if (cc == 12 && hevc == null) hevc = v;
                if (cc == 13 && av1 == null) av1 = v;
            }
            if ("hevc".equals(codecPref)) return hevc != null ? hevc : firstOf(avc, av1);
            if ("av1".equals(codecPref)) return av1 != null ? av1 : firstOf(avc, hevc);
            if ("avc".equals(codecPref)) return avc != null ? avc : firstOf(av1, hevc);
            return avc != null ? avc : firstOf(av1, hevc);       // auto：优先 H.264
        }
        // 兜底：qn 上限内只有其它编码 → 取最高档第一条
        JSONObject fallback = null;
        int fbQn = -1;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject v = videos.optJSONObject(i);
            if (v == null) continue;
            if (v.optInt("id") > limit) continue;
            if (v.optInt("id") > fbQn) { fbQn = v.optInt("id"); fallback = v; }
        }
        if (fallback == null) fallback = videos.optJSONObject(0);
        return fallback;
    }

    private static JSONObject firstOf(JSONObject a, JSONObject b) {
        return a != null ? a : b;
    }

    /**
     * 取播放地址。返回 { videoUrl, videoBackups[], audioUrl, audioBackups[], size, qn, codec, durl }
     * codecPref: "auto" / "avc" / "hevc" / "av1"
     */
    public static JSONObject playurl(String kind, String bvid, long aid, long cid, long ep, int qn,
                                     boolean audioOnly, String codecPref) throws Exception {
        boolean pgc = "pgc".equals(kind);
        JSONObject r = playurlRaw(kind, bvid, aid, cid, ep, qn);
        JSONObject d = pgc ? r.optJSONObject("result") : r.optJSONObject("data");
        if (d == null) throw new IOException("没有拿到播放数据");
        // 付费课程 / 版权内容带 B 站 DRM（is_drm=true，流为加密数据）：拿到的字节无法解码，
        // 直接明确报错，避免拼出损坏的 mp4
        if (isDrm(d)) throw new IOException(DRM_MSG);

        JSONObject out = new JSONObject();
        JSONObject dash = d.optJSONObject("dash");

        if (dash == null) {
            // 老接口 / 整段兜底：durl 可能是多段（分段视频），全部返回由下载端依次下载并拼接
            JSONArray durl = d.optJSONArray("durl");
            if (durl == null || durl.length() == 0) throw new IOException("该视频没有可用播放地址");
            JSONArray segs = new JSONArray();
            long sum = 0;
            for (int i = 0; i < durl.length(); i++) {
                JSONObject u = durl.getJSONObject(i);
                String su = u.optString("url");
                if (su.length() == 0) continue;
                JSONObject seg = new JSONObject();
                seg.put("url", su);
                seg.put("size", u.optLong("size"));
                JSONArray bu = u.optJSONArray("backup_url");
                seg.put("backups", bu == null ? new JSONArray() : bu);
                segs.put(seg);
                sum += u.optLong("size");
            }
            if (segs.length() == 0) throw new IOException("该视频没有可用播放地址");
            int aqn = d.optInt("quality", qn);
            if (aqn <= 0) aqn = qn > 0 ? qn : 127;
            String fmt = d.optString("format", "mp4");
            if (fmt.length() == 0) fmt = "mp4";
            // 课程等 durl 接口 format 可能带清晰度后缀（flv_p60 / flv720），统一成 flv 交给下载端按 FLV 拼接
            if (fmt.toLowerCase(java.util.Locale.ROOT).startsWith("flv")) fmt = "flv";
            out.put("segments", segs);
            out.put("durl", segs.getJSONObject(0).optString("url"));   // 兼容字段：首段
            out.put("size", sum);
            out.put("format", fmt);
            out.put("qn", aqn);
            out.put("codec", fmt);
            out.put("quality", qualityName(aqn));
            AppLog.i("Playurl", kind + " 请求 qn=" + qn + " -> 整段 " + fmt + " segs=" + segs.length()
                    + " qn=" + aqn + " size=" + sum);
            return out;
        }

        JSONArray videos = dash.optJSONArray("video");
        JSONArray audios = dash.optJSONArray("audio");

        JSONObject best = pickVideo(videos, qn, codecPref);
        if (best == null) throw new IOException("没有找到视频流");
        int bestQn = best.optInt("id");

        // 普通视频接口 dash 用 camelCase（baseUrl / backupUrl）；课程（pugv）接口用 snake_case（base_url / backup_url）
        if (!audioOnly) {
            String vu = best.optString("baseUrl");
            if (vu.length() == 0) vu = best.optString("base_url");
            JSONArray vb = best.optJSONArray("backupUrl");
            if (vb == null) vb = best.optJSONArray("backup_url");
            out.put("videoUrl", vu == null ? "" : vu);
            out.put("videoBackups", vb == null ? new JSONArray() : vb);
        }

        JSONObject bestA = null;
        long bestBw = -1;
        for (int i = 0; audios != null && i < audios.length(); i++) {
            JSONObject a = audios.getJSONObject(i);
            long bw = a.optLong("bandwidth");
            if (bw > bestBw) {
                bestBw = bw;
                bestA = a;
            }
        }
        if (bestA != null) {
            String au = bestA.optString("baseUrl");
            if (au.length() == 0) au = bestA.optString("base_url");
            JSONArray ab = bestA.optJSONArray("backupUrl");
            if (ab == null) ab = bestA.optJSONArray("backup_url");
            out.put("audioUrl", au == null ? "" : au);
            out.put("audioBackups", ab == null ? new JSONArray() : ab);
            out.put("audioSize", bestA.optLong("size"));
        }

        out.put("videoSize", best.optLong("size"));
        out.put("qn", bestQn);
        out.put("codec", best.optInt("codecid") == 12 ? "hevc" : (best.optInt("codecid") == 13 ? "av1" : "avc"));
        out.put("quality", qualityName(bestQn));
        out.put("width", best.optInt("width"));
        out.put("height", best.optInt("height"));
        AppLog.i("Playurl", kind + " 请求 qn=" + qn + " -> 实际 qn=" + bestQn + " " + out.optString("codec")
                + " " + out.optInt("width") + "x" + out.optInt("height")
                + " vSize=" + out.optLong("videoSize") + " aSize=" + out.optLong("audioSize"));
        return out;
    }

    /** 弹幕 XML */
    public static String danmaku(long cid) {
        try {
            return get("https://comment.bilibili.com/" + cid + ".xml", REF_VIDEO);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 单个清晰度的体积估算（下载前预览用）。
     * 返回 { ok, qn, quality, bytes, vBytes, aBytes, vbps, abps, dur, source }
     * 规则和 playurl() 完全一致：挑 id<=qn 的最高档（同档优先 AVC），配最高码率音轨；
     * 接口给了 size 就直接用，没有就用 bandwidth × 时长 / 8 估算。
     * qn 传 0 表示"自动"（接口自己挑最高可用）；codecPref 与下载选流保持一致（auto/avc/hevc/av1）。
     */
    public static JSONObject qualitySize(String kind, String bvid, long aid, long cid, long ep, int qn,
                                         String codecPref) {
        JSONObject out = new JSONObject();
        try {
            JSONObject r = playurlRaw(kind, bvid, aid, cid, ep, qn);
            JSONObject d = "pgc".equals(kind) ? r.optJSONObject("result") : r.optJSONObject("data");
            if (d == null) throw new IOException("没有播放数据");
            out.put("qn", qn);
            // DRM 加密内容：先明确标记出来（体积照算没有意义，流也解不开）
            if (isDrm(d)) {
                out.put("ok", false);
                out.put("drm", true);
                out.put("msg", DRM_MSG);
                return out;
            }

            JSONObject dash = d.optJSONObject("dash");
            long dur = 0;
            if (dash != null) dur = dash.optLong("duration");
            if (dur <= 0) dur = d.optLong("duration");
            if (dur <= 0) dur = d.optLong("timelength") / 1000L;   // 课程 durl 接口只有毫秒 timelength

            // 老接口 / 课程兜底：整段（可能多段）durl
            JSONArray durl = d.optJSONArray("durl");
            if (dash == null && durl != null && durl.length() > 0) {
                long sum = 0;
                for (int i = 0; i < durl.length(); i++) sum += durl.getJSONObject(i).optLong("size");
                int aq = d.optInt("quality", qn);
                if (aq > 0) out.put("qn", aq);
                out.put("ok", sum > 0);
                out.put("bytes", sum);
                out.put("vBytes", sum);
                out.put("aBytes", 0);
                out.put("vbps", 0);
                out.put("abps", 0);
                out.put("dur", dur);
                out.put("source", "size");
                out.put("drm", isDrm(d));
                return out;
            }

            JSONArray videos = dash == null ? null : dash.optJSONArray("video");
            JSONArray audios = dash == null ? null : dash.optJSONArray("audio");

            JSONObject best = pickVideo(videos, qn, codecPref);
            if (best == null) throw new IOException("没有找到视频流");
            int bestQn = best.optInt("id");

            long vbps = best.optLong("bandwidth");
            long vSize = best.optLong("size");
            String src = "size";
            if (vSize <= 0) {
                if (vbps <= 0 || dur <= 0) throw new IOException("该清晰度无法估算体积");
                vSize = vbps * dur / 8;
                src = "bandwidth";
            }

            JSONObject bestA = null;
            long bestBw = -1;
            for (int i = 0; audios != null && i < audios.length(); i++) {
                JSONObject a = audios.getJSONObject(i);
                long bw = a.optLong("bandwidth");
                if (bw > bestBw) {
                    bestBw = bw;
                    bestA = a;
                }
            }
            long aSize = 0, abps = 0;
            if (bestA != null) {
                abps = bestA.optLong("bandwidth");
                aSize = bestA.optLong("size");
                if (aSize <= 0 && abps > 0 && dur > 0) aSize = abps * dur / 8;
            }

            out.put("ok", true);
            out.put("qn", bestQn);
            out.put("quality", qualityName(bestQn));
            out.put("vBytes", vSize);
            out.put("aBytes", aSize);
            out.put("bytes", vSize + aSize);
            out.put("vbps", vbps);
            out.put("abps", abps);
            out.put("dur", dur);
            out.put("source", src);
            out.put("drm", isDrm(d));
        } catch (Exception e) {
            try {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                out.put("ok", false);
                out.put("qn", qn);
                out.put("msg", msg);
                if (msg.contains("DRM")) out.put("drm", true);
                AppLog.w("QualitySize", "体积估算失败 qn=" + qn + ": " + msg);
            } catch (Exception ignored) {}
        }
        return out;
    }

    // ---------------------------------------------------------------- 账号

    /** 从 CookieManager 返回的一长串里挑出需要的那几个 */
    public static String pickCookie(String all, String key) {
        if (all == null) return "";
        for (String seg : all.split(";")) {
            String s = seg.trim();
            if (s.startsWith(key + "=")) return s.substring(key.length() + 1).trim();
        }
        return "";
    }

    /** 是否有有效 SESSDATA */
    public static boolean hasLogin() {
        return cookie != null && pickCookie(cookie, "SESSDATA").length() > 10;
    }

    // ---------------------------------------------------------------- 扫码登录

    /** 申请二维码：{ok, key, url} */
    public static JSONObject qrGenerate() {
        JSONObject out = new JSONObject();
        try {
            ensureBuvid();
            JSONObject r = getJson(
                    "https://passport.bilibili.com/x/passport-login/web/qrcode/generate?source=main-fe-header",
                    REF_VIDEO);
            JSONObject d = r.optJSONObject("data");
            if (d == null) throw new IOException("接口无数据 " + r.optString("message"));
            out.put("ok", true);
            out.put("key", d.optString("qrcode_key"));
            out.put("url", d.optString("url"));
        } catch (Exception e) {
            try {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                out.put("ok", false);
                out.put("msg", msg);
                AppLog.w("QR", "获取二维码失败: " + msg);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /**
     * 轮询扫码状态。
     * code：0 成功 / 86101 未扫码 / 86090 已扫码待确认 / 86038 已失效
     */
    public static JSONObject qrPoll(String key) {
        JSONObject out = new JSONObject();
        HttpURLConnection c = null;
        try {
            ensureBuvid();
            String url = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key="
                    + key + "&source=main-fe-header";
            c = open(url, REF_VIDEO);
            int hc = c.getResponseCode();
            InputStream in = (hc >= 200 && hc < 400) ? c.getInputStream() : c.getErrorStream();
            String body = in == null ? "" : readAll(in);
            java.util.Map<String, java.util.List<String>> hf = c.getHeaderFields();
            c.disconnect();
            c = null;

            JSONObject r = new JSONObject(body);
            JSONObject d = r.optJSONObject("data");
            int code = d == null ? -1 : d.optInt("code");
            out.put("ok", true);
            out.put("code", code);
            out.put("msg", d == null ? r.optString("message") : d.optString("message"));

            if (code == 0) {
                AppLog.i("QR", "扫码确认成功，正在组装登录态");
                java.util.LinkedHashMap<String, String> kv = new java.util.LinkedHashMap<>();
                // 1) 先看响应里的 Set-Cookie
                String[] need = {"SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid"};
                if (hf != null) {
                    for (java.util.Map.Entry<String, java.util.List<String>> e : hf.entrySet()) {
                        if (e.getKey() == null || !e.getKey().equalsIgnoreCase("Set-Cookie")) continue;
                        for (String sc : e.getValue()) {
                            int semi = sc.indexOf(';');
                            String pair = semi > 0 ? sc.substring(0, semi) : sc;
                            int eq = pair.indexOf('=');
                            if (eq <= 0) continue;
                            String name = pair.substring(0, eq).trim();
                            String val = pair.substring(eq + 1).trim();
                            for (String n : need) {
                                if (n.equals(name) && val.length() > 0) kv.put(n, val);
                            }
                        }
                    }
                }
                // 2) 再看 data.url 里的 crossDomain 参数兜底
                String cross = d.optString("url");
                if (cross.contains("?")) {
                    String qs = cross.substring(cross.indexOf('?') + 1);
                    for (String seg : qs.split("&")) {
                        int eq = seg.indexOf('=');
                        if (eq <= 0) continue;
                        String name = seg.substring(0, eq);
                        String val = java.net.URLDecoder.decode(seg.substring(eq + 1), "UTF-8");
                        for (String n : need) {
                            if (n.equals(name) && val.length() > 0 && !kv.containsKey(n)) kv.put(n, val);
                        }
                    }
                }
                StringBuilder sb = new StringBuilder();
                for (String n : need) {
                    String v = kv.get(n);
                    if (v != null && v.length() > 0) {
                        if (sb.length() > 0) sb.append("; ");
                        sb.append(n).append("=").append(v);
                    }
                }
                out.put("cookie", sb.toString());
            }
        } catch (Exception e) {
            if (c != null) c.disconnect();
            try {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                out.put("ok", false);
                out.put("code", -1);
                out.put("msg", msg);
                AppLog.w("QR", "扫码状态查询失败: " + msg);
            } catch (Exception ignored) {}
        }
        return out;
    }

    /** 当前账号信息：{isLogin, uname, face, vip, mid} */    public static JSONObject nav() {
        JSONObject out = new JSONObject();
        try {
            ensureBuvid();
            JSONObject r = getJson("https://api.bilibili.com/x/web-interface/nav", REF_VIDEO);
            JSONObject d = r.optJSONObject("data");
            boolean login = d != null && d.optBoolean("isLogin");
            out.put("isLogin", login);
            out.put("uname", login ? d.optString("uname") : "");
            out.put("face", login ? d.optString("face") : "");
            out.put("vip", login && d.optInt("vipStatus") == 1);
            out.put("mid", login ? d.optLong("mid") : 0);
            AppLog.i("Nav", "账号校验：" + (login ? "已登录" : "未登录"));
        } catch (Exception e) {
            try {
                out.put("isLogin", hasLogin());
                out.put("uname", "");
                out.put("mid", 0);
                out.put("err", String.valueOf(e.getMessage()));
                AppLog.w("Nav", "账号校验异常: " + e.getMessage());
            } catch (Exception ignored) {}
        }
        return out;
    }

    // ---------------------------------------------------------------- 我的内容（收藏夹 / 稍后再看 / 观看历史）

    static String httpsUrl(String u) {
        if (u == null) return "";
        if (u.startsWith("//")) return "https:" + u;
        if (u.startsWith("http://")) return "https://" + u.substring(7);
        return u;
    }

    static String apiErr(int code, String message) {
        if (code == -101) return "登录已失效，请重新登录";
        if (code == -403) return "没有权限访问这个收藏夹";
        String m = message == null ? "" : message.trim();
        if (m.length() == 0 || "0".equals(m)) m = "接口错误 " + code;
        return m;
    }

    static void fail(JSONObject out, Exception e, String tag) {
        try {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            out.put("ok", false);
            out.put("msg", msg);
            out.put("login", !hasLogin() || msg.contains("登录"));
            AppLog.w(tag, "加载失败: " + msg);
        } catch (Exception ignored) {}
    }

    /** 我创建的收藏夹列表：{ok, items:[{id,title,count}]} */
    public static JSONObject favFolders() {
        JSONObject out = new JSONObject();
        try {
            if (!hasLogin()) throw new IOException("请先登录");
            ensureBuvid();
            long mid = 0;
            try { mid = Long.parseLong(pickCookie(cookie, "DedeUserID")); } catch (Exception ignored) {}
            if (mid <= 0) mid = nav().optLong("mid");
            if (mid <= 0) throw new IOException("登录已失效，请重新登录");
            JSONObject r = getJson("https://api.bilibili.com/x/v3/fav/folder/created/list-all?up_mid=" + mid, REF_VIDEO);
            int code = r.optInt("code");
            if (code != 0) throw new IOException(apiErr(code, r.optString("message")));
            JSONObject d = r.optJSONObject("data");
            JSONArray list = d == null ? null : d.optJSONArray("list");
            JSONArray items = new JSONArray();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject f = list.getJSONObject(i);
                JSONObject it = new JSONObject();
                it.put("id", f.optLong("id"));
                it.put("title", f.optString("title"));
                it.put("count", f.optInt("media_count"));
                it.put("attr", f.optInt("attr"));
                items.put(it);
            }
            out.put("ok", true);
            out.put("items", items);
            AppLog.i("Mine", "收藏夹列表 数量=" + items.length());
        } catch (Exception e) {
            fail(out, e, "Mine");
        }
        return out;
    }

    /** 收藏夹内容：pn 从 1 起，每页 20 条；{ok, title, total, hasMore, items} */
    public static JSONObject favItems(long mediaId, int pn) {
        JSONObject out = new JSONObject();
        try {
            if (!hasLogin()) throw new IOException("请先登录");
            ensureBuvid();
            String url = "https://api.bilibili.com/x/v3/fav/resource/list?media_id=" + mediaId
                    + "&pn=" + Math.max(1, pn) + "&ps=20&platform=web&order=mtime&type=0";
            JSONObject r = getJson(url, REF_VIDEO);
            int code = r.optInt("code");
            if (code != 0) throw new IOException(apiErr(code, r.optString("message")));
            JSONObject d = r.optJSONObject("data");
            if (d == null) {
                out.put("ok", true);
                out.put("items", new JSONArray());
                out.put("hasMore", false);
                out.put("total", 0);
                return out;
            }
            JSONObject info = d.optJSONObject("info");
            JSONArray medias = d.optJSONArray("medias");
            JSONArray items = new JSONArray();
            for (int i = 0; medias != null && i < medias.length(); i++) {
                JSONObject m = medias.getJSONObject(i);
                int type = m.optInt("type", 2);
                if (type != 2) continue;          // 音频 / 视频合集等非视频稿件暂不展示
                String bv = m.optString("bvid");
                if (bv.length() == 0) bv = m.optString("bv_id");
                String title = m.optString("title");
                int attr = m.optInt("attr");
                boolean dead = bv.length() == 0 || attr == 1 || attr == 9 || "已失效视频".equals(title);
                JSONObject it = new JSONObject();
                it.put("kind", "video");
                it.put("bvid", bv);
                it.put("aid", m.optLong("id"));
                it.put("title", title);
                it.put("cover", httpsUrl(m.optString("cover")));
                it.put("dur", m.optLong("duration"));
                JSONObject up = m.optJSONObject("upper");
                it.put("owner", up == null ? "" : up.optString("name"));
                JSONObject cnt = m.optJSONObject("cnt_info");
                it.put("play", cnt == null ? 0 : cnt.optLong("play"));
                it.put("page", m.optInt("page", 1));
                it.put("dead", dead);
                items.put(it);
            }
            out.put("ok", true);
            out.put("title", info == null ? "" : info.optString("title"));
            out.put("total", info == null ? items.length() : info.optInt("media_count", items.length()));
            out.put("hasMore", d.optBoolean("has_more", false));
            out.put("items", items);
            AppLog.i("Mine", "收藏夹内容 pn=" + pn + " 数量=" + items.length()
                    + " hasMore=" + d.optBoolean("has_more", false));
        } catch (Exception e) {
            fail(out, e, "Mine");
        }
        return out;
    }

    /** 稍后再看（一次返回全部，上限 100）：{ok, count, items} */
    public static JSONObject watchLater() {
        JSONObject out = new JSONObject();
        try {
            if (!hasLogin()) throw new IOException("请先登录");
            ensureBuvid();
            JSONObject r = getJson("https://api.bilibili.com/x/v2/history/toview", REF_VIDEO);
            int code = r.optInt("code");
            if (code != 0) throw new IOException(apiErr(code, r.optString("message")));
            JSONObject d = r.optJSONObject("data");
            JSONArray list = d == null ? null : d.optJSONArray("list");
            JSONArray items = new JSONArray();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject m = list.getJSONObject(i);
                String bv = m.optString("bvid");
                String title = m.optString("title");
                JSONObject it = new JSONObject();
                it.put("kind", "video");
                it.put("bvid", bv);
                it.put("aid", m.optLong("aid"));
                it.put("cid", m.optLong("cid"));
                it.put("title", title);
                it.put("cover", httpsUrl(m.optString("pic")));
                it.put("dur", m.optLong("duration"));
                JSONObject ow = m.optJSONObject("owner");
                it.put("owner", ow == null ? "" : ow.optString("name"));
                it.put("progress", m.optLong("progress"));
                it.put("dead", bv.length() == 0 || title.length() == 0 || "已失效视频".equals(title));
                items.put(it);
            }
            out.put("ok", true);
            out.put("count", d == null ? items.length() : d.optInt("count", items.length()));
            out.put("items", items);
            AppLog.i("Mine", "稍后再看 数量=" + items.length());
        } catch (Exception e) {
            fail(out, e, "Mine");
        }
        return out;
    }

    /** 观看历史（只看视频稿件）：首次 max=0 / viewAt=0 / business 为空，翻页原样回传 cursor */
    public static JSONObject history(long max, long viewAt, String business) {
        JSONObject out = new JSONObject();
        try {
            if (!hasLogin()) throw new IOException("请先登录");
            ensureBuvid();
            String url = "https://api.bilibili.com/x/web-interface/history/cursor?ps=20&type=archive";
            if (viewAt > 0) {
                url += "&max=" + max + "&view_at=" + viewAt;
                if (business != null && business.length() > 0) {
                    url += "&business=" + java.net.URLEncoder.encode(business, "UTF-8");
                }
            }
            JSONObject r = getJson(url, REF_VIDEO);
            int code = r.optInt("code");
            if (code != 0) throw new IOException(apiErr(code, r.optString("message")));
            JSONObject d = r.optJSONObject("data");
            JSONArray list = d == null ? null : d.optJSONArray("list");
            JSONArray items = new JSONArray();
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject m = list.getJSONObject(i);
                JSONObject h = m.optJSONObject("history");
                if (h == null) continue;
                String biz = h.optString("business");
                String bv = h.optString("bvid");
                JSONObject it = new JSONObject();
                if ("pgc".equals(biz)) {
                    long epid = h.optLong("epid");
                    long pcid = h.optLong("cid");
                    if (epid <= 0 || pcid <= 0) continue;
                    String pt = m.optString("title");
                    String st = m.optString("show_title");
                    if (st.length() > 0 && !st.equals(pt)) pt = pt + " " + st;
                    it.put("kind", "pgc");
                    it.put("bvid", bv);
                    it.put("aid", 0);
                    it.put("cid", pcid);
                    it.put("ep", epid);
                    it.put("title", pt);
                } else {
                    if (!"archive".equals(biz) || bv.length() == 0) continue;
                    String title = m.optString("title");
                    int page = h.optInt("page", 1);
                    int videos = m.optInt("videos", 1);
                    String part = h.optString("part");
                    if (videos > 1 && page > 1 && part.length() > 0) title = title + " P" + page + " " + part;
                    it.put("kind", "video");
                    it.put("bvid", bv);
                    it.put("aid", h.optLong("oid"));
                    it.put("cid", h.optLong("cid"));
                    it.put("title", title);
                }
                String own = m.optString("author_name");
                if (own.length() == 0 && "pgc".equals(biz)) own = "番剧 / 影视";
                it.put("cover", httpsUrl(m.optString("cover")));
                it.put("dur", m.optLong("duration"));
                it.put("owner", own);
                it.put("progress", m.optLong("progress"));
                it.put("viewAt", m.optLong("view_at"));
                it.put("dead", "已失效视频".equals(m.optString("title")));
                items.put(it);
            }
            JSONObject cur = d == null ? null : d.optJSONObject("cursor");
            long nm = cur == null ? 0 : cur.optLong("max");
            long nv = cur == null ? 0 : cur.optLong("view_at");
            String nb = cur == null ? "" : cur.optString("business");
            boolean more = list != null && list.length() > 0 && nv > 0 && nm > 0;
            JSONObject c = new JSONObject();
            c.put("max", nm);
            c.put("viewAt", nv);
            c.put("business", nb);
            out.put("ok", true);
            out.put("items", items);
            out.put("hasMore", more);
            out.put("cursor", c);
            AppLog.i("Mine", "观看历史 返回=" + (list == null ? 0 : list.length())
                    + " 可用=" + items.length() + " hasMore=" + more);
        } catch (Exception e) {
            fail(out, e, "Mine");
        }
        return out;
    }

    /** 收藏夹等列表接口不带 cid：下载前按 bvid 取第 1P 的 cid */
    public static long resolveCid(String bvid) throws Exception {
        JSONObject r = getJson("https://api.bilibili.com/x/player/pagelist?bvid=" + bvid, REF_VIDEO);
        if (r.optInt("code") != 0) {
            throw new IOException(apiErr(r.optInt("code"), r.optString("message")));
        }
        JSONArray arr = r.optJSONArray("data");
        if (arr == null || arr.length() == 0) throw new IOException("视频已失效");
        return arr.getJSONObject(0).optLong("cid");
    }
}
