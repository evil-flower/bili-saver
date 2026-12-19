package com.evilflower.bilisave;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 一言（hitokoto.cn）：解析页底部的随机句子。
 * 只做一次轻量请求，失败返回 {ok:false}，由前端回退到本地缓存的句子 / 内置句库。
 */
public final class Hitokoto {
    private static final String API = "https://v1.hitokoto.cn/?encode=json&charset=utf-8";
    private static final int MAX_BYTES = 32 * 1024;

    private Hitokoto() {}

    public static JSONObject fetch() {
        JSONObject out = new JSONObject();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(API).openConnection();
            c.setConnectTimeout(3500);
            c.setReadTimeout(4500);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "bili-saver");
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code != 200) {
                out.put("ok", false);
                out.put("msg", "HTTP " + code);
                return out;
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > MAX_BYTES) break;
                }
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
            JSONObject d = new JSONObject(new String(bo.toByteArray(), "UTF-8"));
            String text = d.isNull("hitokoto") ? "" : d.optString("hitokoto", "").trim();
            if (text.length() == 0 || text.length() > 200) {
                out.put("ok", false);
                return out;
            }
            // 注意：接口里 from_who 可能为 JSON null，optString 会返回字面量 "null"，需先 isNull 判断
            String from = d.isNull("from") ? "" : d.optString("from", "").trim();
            String who = d.isNull("from_who") ? "" : d.optString("from_who", "").trim();
            out.put("ok", true);
            out.put("text", text);
            out.put("from", "null".equals(from) ? "" : from);
            out.put("who", ("null".equals(who) || "undefined".equals(who)) ? "" : who);
        } catch (Exception e) {
            try {
                out.put("ok", false);
            } catch (Exception ignored) {}
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }
}
