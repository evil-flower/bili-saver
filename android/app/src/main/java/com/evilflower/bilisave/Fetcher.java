package com.evilflower.bilisave;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 多线程分段下载器（支持断点续传）。
 *
 * 未下完的数据留在临时文件里，下次对同一 dest 再次调用 download() 时自动续传：
 *   - 单线程：dest.tmp（HTTP Range: bytes=已有-）
 *   - 分段：dest.partN（固定每段 CHUNK 字节，按段独立续传；整段已下完的直接跳过）
 * 续传时通过 Progress.resume() 把已有字节补报给调用方，进度条不会从 0 重来。
 * 失败 / 取消时临时文件一律保留；只有完整拼好后才清理分片。
 */
public class Fetcher {

    public interface Progress {
        void add(long bytes);
        /** 续传时补报已下载字节：计入总进度，但不算进瞬时速度 */
        default void resume(long bytes) { add(bytes); }
    }

    public interface Cancel {
        boolean cancelled();
    }

    static final long CHUNK = 4L * 1024 * 1024;
    static final int MAX_ATTEMPT = 4;

    private static HttpURLConnection openConn(String url, String referer, boolean plain) throws IOException {
        return plain ? BiliApi.openPlain(url, referer) : BiliApi.open(url, referer);
    }

    /** 用 Range 探测文件总大小，失败返回 -1 */
    public static long probe(String url, String referer) {
        return probe(url, referer, false);
    }

    /** 通用直链（普通浏览器请求头）探测大小 */
    public static long probePlain(String url, String referer) {
        return probe(url, referer, true);
    }

    static long probe(String url, String referer, boolean plain) {
        HttpURLConnection c = null;
        try {
            c = openConn(url, referer, plain);
            // 探测只问大小，别被一条死线路拖 30 秒
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("Range", "bytes=0-0");
            int code = c.getResponseCode();
            String cr = c.getHeaderField("Content-Range");
            if (code == 206 && cr != null && cr.contains("/")) {
                long total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim());
                if (total > 0) return total;
            }
            long len = c.getContentLengthLong();
            if (code == 200 && len > 0) return len;
            AppLog.w("Fetch", "探测大小异常 host=" + AppLog.host(url) + " HTTP " + code);
        } catch (Exception e) {
            AppLog.w("Fetch", "探测大小失败 host=" + AppLog.host(url) + ": " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
        return -1;
    }

    public static void download(String url, File dest, String referer, int threads,
                                Progress pg, Cancel cc) throws IOException {
        download(url, dest, referer, threads, pg, cc, false);
    }

    /** 通用直链下载（自定义下载）：普通浏览器请求头；referer 非空时携带 Referer 以绕过防盗链 */
    public static void downloadPlain(String url, File dest, String referer, int threads,
                                     Progress pg, Cancel cc) throws IOException {
        download(url, dest, referer, threads, pg, cc, true);
    }

    static void download(String url, File dest, String referer, int threads,
                         Progress pg, Cancel cc, boolean plain) throws IOException {
        long total = probe(url, referer, plain);
        String host = AppLog.host(url);
        if (total > 0 && dest.exists() && dest.length() == total) {
            // 上次已经完整下好了（重试时不用再下一遍）
            AppLog.i("Fetch", "目标文件已完整，跳过 host=" + host + " bytes=" + total);
            pg.resume(total);
            return;
        }
        if (total > 0 && threads > 1 && total > CHUNK) {
            AppLog.i("Fetch", "开始下载 host=" + host + " size=" + total + " 分段×" + threads);
            downloadChunked(url, dest, referer, threads, total, pg, cc, plain);
        } else {
            AppLog.i("Fetch", "开始下载 host=" + host + " size=" + total + " 单线程"
                    + (referer != null ? "（带 Referer）" : ""));
            downloadSingle(url, dest, referer, total, pg, cc, plain);
        }
    }

    static void downloadSingle(String url, File dest, String referer, long total,
                               Progress pg, Cancel cc, boolean plain) throws IOException {
        long t0 = System.currentTimeMillis();
        String host = AppLog.host(url);
        File tmp = new File(dest.getAbsolutePath() + ".tmp");
        long have = tmp.exists() ? tmp.length() : 0;
        if (total > 0 && have >= total) {
            if (have > total) {
                try (RandomAccessFile raf = new RandomAccessFile(tmp, "rw")) {
                    raf.setLength(total);
                }
                have = total;
            }
            finish(tmp, dest);
            pg.resume(have);
            AppLog.i("Fetch", "单线程续传完成(已有完整数据) host=" + host + " bytes=" + have);
            return;
        }
        HttpURLConnection c = openConn(url, referer, plain);
        boolean append = false;
        if (total > 0 && have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        if (code == 206 && total > 0 && have > 0) {
            long crStart = parseContentRangeStart(c.getHeaderField("Content-Range"));
            if (crStart < 0 || crStart == have) {
                append = true;
            } else {
                // 服务器给的起点对不上：不能拼接，重连从头下
                AppLog.w("Fetch", "续传区间不一致 host=" + host + " 期望=" + have + " 实际=" + crStart + "，改从头下载");
                c.disconnect();
                c = openConn(url, referer, plain);
                code = c.getResponseCode();
                have = 0;
                append = false;
            }
        } else if (code == 200) {
            // 服务端没按 Range 返回（或不支持续传）：丢弃旧的半截文件从头写
            append = false;
            have = 0;
        }
        if (code < 200 || code >= 300) {
            c.disconnect();
            AppLog.w("Fetch", "单线程下载失败 host=" + host + " HTTP " + code);
            throw new IOException("HTTP " + code);
        }
        if (append && have > 0) {
            AppLog.i("Fetch", "断点续传 host=" + host + " 已有=" + have + "/" + total + "（单线程）");
            pg.resume(have);
        }
        InputStream in = c.getInputStream();
        FileOutputStream out = new FileOutputStream(tmp, append);
        byte[] buf = new byte[64 * 1024];
        int n;
        long written = append ? have : 0;
        long lastTick = System.currentTimeMillis();
        try {
            while ((n = in.read(buf)) > 0) {
                if (cc.cancelled()) throw new IOException("已取消");
                out.write(buf, 0, n);
                written += n;
                pg.add(n);
                if (System.currentTimeMillis() - lastTick > 300) {
                    out.flush();
                    lastTick = System.currentTimeMillis();
                }
            }
            out.flush();
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            try { in.close(); } catch (Exception ignored) {}
            c.disconnect();
        }
        if (total > 0 && written < total) {
            // 连接被提前掐断：保留 tmp，重试时从 written 处续传
            AppLog.w("Fetch", "单线程下载中断 host=" + host + " " + written + "/" + total + "，已保留断点");
            throw new IOException("连接中断（已下载 " + written + " / " + total + " 字节）");
        }
        finish(tmp, dest);
        AppLog.i("Fetch", "单线程下载完成 bytes=" + dest.length()
                + " 耗时=" + (System.currentTimeMillis() - t0) + "ms");
    }

    static void downloadChunked(String url, File dest, String referer, final int threads,
                                long total, final Progress pg, final Cancel cc, boolean plain) throws IOException {
        final int count = (int) ((total + CHUNK - 1) / CHUNK);
        final File dir = dest.getParentFile();
        final String host = AppLog.host(url);
        final File[] parts = new File[count];
        long have = 0;
        for (int i = 0; i < count; i++) {
            long len = Math.min(CHUNK, total - (long) i * CHUNK);
            File pf = new File(dir, dest.getName() + ".part" + i);
            parts[i] = pf;
            long l = pf.exists() ? pf.length() : 0;
            if (l > len) {
                try (RandomAccessFile raf = new RandomAccessFile(pf, "rw")) {
                    raf.setLength(len);
                }
                l = len;
            }
            have += l;
        }
        if (have > 0) {
            AppLog.i("Fetch", "断点续传 host=" + host + " 已有=" + have + "/" + total + " 分片=" + count);
            pg.resume(have);
        }
        final AtomicInteger next = new AtomicInteger(0);
        final IOException[] firstErr = new IOException[1];
        final boolean[] stop = new boolean[1];
        int workers = Math.max(1, Math.min(threads, count));
        final long t0 = System.currentTimeMillis();
        Thread[] ts = new Thread[workers];
        for (int w = 0; w < workers; w++) {
            ts[w] = new Thread(() -> {
                while (!cc.cancelled() && !stop[0]) {
                    int idx = next.getAndIncrement();
                    if (idx >= count) return;
                    try {
                        downloadChunk(url, referer, parts[idx], idx, total, host, pg, cc, plain);
                    } catch (Exception e) {
                        synchronized (stop) {
                            if (!stop[0]) {
                                stop[0] = true;
                                firstErr[0] = e instanceof IOException ? (IOException) e
                                        : new IOException(e.getMessage() == null ? e.toString() : e.getMessage());
                            }
                        }
                        return;
                    }
                }
            });
            ts[w].start();
        }
        for (Thread t : ts) {
            try { t.join(); } catch (InterruptedException ignored) {}
        }
        if (cc.cancelled()) throw new IOException("已取消");
        if (stop[0]) throw firstErr[0] != null ? firstErr[0] : new IOException("分片下载失败");

        // 分片全部到位，按顺序拼成完整文件，成功后清掉分片
        FileOutputStream out = new FileOutputStream(dest);
        byte[] buf = new byte[256 * 1024];
        boolean ok = false;
        try {
            for (int i = 0; i < count; i++) {
                InputStream in = new java.io.FileInputStream(parts[i]);
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    try { in.close(); } catch (Exception ignored) {}
                }
            }
            out.flush();
            ok = true;
        } finally {
            try { out.close(); } catch (Exception ignored) {}
            if (ok) cleanParts(parts);
        }
        AppLog.i("Fetch", "分段下载完成 chunks=" + count + " bytes=" + dest.length()
                + " 耗时=" + (System.currentTimeMillis() - t0) + "ms");
    }

    /** 下载单个固定分片 [idx*CHUNK, min(total-1, (idx+1)*CHUNK-1)]，失败自动从已写字节处续传重试 */
    static void downloadChunk(String url, String referer, File pf, int idx, long total,
                              String host, Progress pg, Cancel cc, boolean plain) throws IOException {
        final long start = (long) idx * CHUNK;
        final long len = Math.min(CHUNK, total - start);
        final long end = start + len - 1;
        IOException last = null;
        for (int attempt = 0; attempt < MAX_ATTEMPT; attempt++) {
            if (cc.cancelled()) throw new IOException("已取消");
            long have = pf.exists() ? Math.min(pf.length(), len) : 0;
            if (have >= len) return;
            HttpURLConnection c = null;
            try {
                c = openConn(url, referer, plain);
                c.setRequestProperty("Range", "bytes=" + (start + have) + "-" + end);
                int code = c.getResponseCode();
                InputStream in;
                long skip = 0;
                if (code == 206) {
                    long crStart = parseContentRangeStart(c.getHeaderField("Content-Range"));
                    if (crStart >= 0 && crStart != start + have) {
                        throw new IOException("Content-Range 不匹配 " + crStart);
                    }
                    in = c.getInputStream();
                } else if (code == 200) {
                    // 服务端忽略 Range 直接返回整个文件：跳过前面已下的字节
                    in = c.getInputStream();
                    skip = start + have;
                } else if (code == 416 && have > 0) {
                    try (RandomAccessFile raf = new RandomAccessFile(pf, "rw")) {
                        raf.setLength(0);
                    }
                    throw new IOException("HTTP 416，本片重新下载");
                } else {
                    throw new IOException("HTTP " + code);
                }
                byte[] buf = new byte[64 * 1024];
                long left = skip;
                while (left > 0) {
                    if (cc.cancelled()) throw new IOException("已取消");
                    int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (r < 0) break;
                    left -= r;
                }
                if (left > 0) {
                    try { in.close(); } catch (Exception ignored) {}
                    throw new IOException("跳过已下字节时流提前结束");
                }
                RandomAccessFile raf = new RandomAccessFile(pf, "rw");
                long written = have;
                try {
                    raf.seek(have);
                    while (written < len) {
                        if (cc.cancelled()) throw new IOException("已取消");
                        int want = (int) Math.min(buf.length, len - written);
                        int n = in.read(buf, 0, want);
                        if (n < 0) break;
                        raf.write(buf, 0, n);
                        written += n;
                        pg.add(n);
                    }
                    raf.setLength(written);
                } finally {
                    try { raf.close(); } catch (Exception ignored) {}
                    try { in.close(); } catch (Exception ignored) {}
                }
                if (written >= len) return;
                throw new IOException("分片不完整 " + written + "/" + len);
            } catch (IOException e) {
                last = e;
                if ("已取消".equals(e.getMessage())) throw e;
                AppLog.w("Fetch", "分片 #" + idx + " 第 " + (attempt + 1) + " 次失败 host=" + host
                        + ": " + e.getMessage());
            } finally {
                if (c != null) c.disconnect();
            }
            if (cc.cancelled()) throw new IOException("已取消");
            try { Thread.sleep(350L * (attempt + 1)); } catch (InterruptedException ignored) {}
        }
        throw last != null ? last : new IOException("分片下载失败");
    }

    /** 解析 Content-Range 的起始字节：`bytes 100-200/300` → 100，解析失败返回 -1 */
    static long parseContentRangeStart(String cr) {
        if (cr == null) return -1;
        try {
            String s = cr.trim();
            if (s.toLowerCase().startsWith("bytes")) s = s.substring(5).trim();
            int dash = s.indexOf('-');
            if (dash <= 0) return -1;
            return Long.parseLong(s.substring(0, dash).trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** 临时文件改名为最终文件；rename 失败时退回复制 */
    static void finish(File tmp, File dest) throws IOException {
        if (dest.exists()) //noinspection ResultOfMethodCallIgnored
            dest.delete();
        if (!tmp.renameTo(dest)) {
            copy(tmp, dest);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    static void cleanParts(File[] parts) {
        for (File p : parts) {
            if (p != null && p.exists()) {
                //noinspection ResultOfMethodCallIgnored
                p.delete();
            }
        }
    }

    static void copy(File src, File dst) throws IOException {
        InputStream in = new java.io.FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[256 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
    }

    /**
     * 按顺序拼接多个分段文件（老接口 durl 多段）。
     * stripFlvHeader=true 时跳过第 2 段起每个 FLV 文件头与 PreviousTagSize0，避免中间夹着重复文件头。
     */
    static void concat(List<File> parts, File dest, boolean stripFlvHeader) throws IOException {
        FileOutputStream out = new FileOutputStream(dest);
        byte[] buf = new byte[256 * 1024];
        try {
            for (int idx = 0; idx < parts.size(); idx++) {
                File p = parts.get(idx);
                InputStream in = new java.io.FileInputStream(p);
                try {
                    if (stripFlvHeader && idx > 0) {
                        byte[] head = new byte[13];
                        int got = 0;
                        while (got < head.length) {
                            int n = in.read(head, got, head.length - got);
                            if (n < 0) break;
                            got += n;
                        }
                        long skip = 0;
                        if (got >= 13 && head[0] == 'F' && head[1] == 'L' && head[2] == 'V') {
                            int off = ((head[5] & 0xFF) << 24) | ((head[6] & 0xFF) << 16)
                                    | ((head[7] & 0xFF) << 8) | (head[8] & 0xFF);
                            if (off >= 9 && off <= 4096) skip = off + 4L;
                        }
                        if (skip > 0) {
                            if (skip < got) out.write(head, (int) skip, got - (int) skip);
                            long remain = skip - got;
                            while (remain > 0) {
                                long sk = in.skip(remain);
                                if (sk <= 0) {
                                    if (in.read() < 0) break;
                                    sk = 1;
                                }
                                remain -= sk;
                            }
                        } else if (got > 0) {
                            // 不是 FLV 头：刚读出的字节不能丢
                            out.write(head, 0, got);
                        }
                    }
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    try { in.close(); } catch (Exception ignored) {}
                }
            }
            out.flush();
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }
    }
}
