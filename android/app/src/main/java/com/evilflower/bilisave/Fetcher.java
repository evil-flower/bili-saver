package com.evilflower.bilisave;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.util.List;

/**
 * 多线程分段下载器：与桌面版一致的多线程加速。
 */
public class Fetcher {

    public interface Progress {
        void add(long bytes);
    }

    public interface Cancel {
        boolean cancelled();
    }

    static final long CHUNK = 4L * 1024 * 1024;

    /** 用 Range 探测文件总大小，失败返回 -1 */
    public static long probe(String url, String referer) {
        HttpURLConnection c = null;
        try {
            c = BiliApi.open(url, referer);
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
        long total = probe(url, referer);
        String host = AppLog.host(url);
        if (total > 0 && threads > 1 && total > CHUNK) {
            AppLog.i("Fetch", "开始下载 host=" + host + " size=" + total + " 分段×" + threads);
            downloadChunked(url, dest, referer, threads, total, pg, cc);
        } else {
            AppLog.i("Fetch", "开始下载 host=" + host + " size=" + total + " 单线程");
            downloadSingle(url, dest, referer, pg, cc);
        }
    }

    static void downloadSingle(String url, File dest, String referer, Progress pg, Cancel cc)
            throws IOException {
        long t0 = System.currentTimeMillis();
        File tmp = new File(dest.getAbsolutePath() + ".tmp");
        HttpURLConnection c = BiliApi.open(url, referer);
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            c.disconnect();
            AppLog.w("Fetch", "单线程下载失败 host=" + AppLog.host(url) + " HTTP " + code);
            throw new IOException("HTTP " + code);
        }
        InputStream in = c.getInputStream();
        FileOutputStream out = new FileOutputStream(tmp);
        byte[] buf = new byte[64 * 1024];
        int n;
        long lastTick = System.currentTimeMillis();
        try {
            while ((n = in.read(buf)) > 0) {
                if (cc.cancelled()) throw new IOException("已取消");
                out.write(buf, 0, n);
                pg.add(n);
                if (System.currentTimeMillis() - lastTick > 300) {
                    out.flush();
                    lastTick = System.currentTimeMillis();
                }
            }
        } finally {
            try { out.flush(); } catch (Exception ignored) {}
            out.close();
            in.close();
            c.disconnect();
        }
        if (!tmp.renameTo(dest)) {
            copy(tmp, dest);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        AppLog.i("Fetch", "单线程下载完成 bytes=" + dest.length() + " 耗时=" + (System.currentTimeMillis() - t0) + "ms");
    }

    static void downloadChunked(String url, File dest, String referer, final int threads,
                                long total, final Progress pg, final Cancel cc) throws IOException {
        File dir = dest.getParentFile();
        final int count = (int) Math.min(threads, (total + CHUNK - 1) / CHUNK);
        long per = (total + count - 1) / count;
        final File[] parts = new File[count];
        final boolean[] ok = new boolean[count];
        final IOException[] errs = new IOException[count];
        final long t0 = System.currentTimeMillis();
        final String host = AppLog.host(url);

        Thread[] ts = new Thread[count];
        for (int i = 0; i < count; i++) {
            final int idx = i;
            final long start = i * per;
            final long end = Math.min(total - 1, start + per - 1);
            final File pf = new File(dir, dest.getName() + ".part" + i);
            parts[i] = pf;
            ts[i] = new Thread(() -> {
                for (int attempt = 0; attempt < 3; attempt++) {
                    HttpURLConnection c = null;
                    try {
                        RandomAccessFile raf = new RandomAccessFile(pf, "rw");
                        raf.setLength(Math.max(0, end - start + 1));
                        raf.seek(0);
                        c = BiliApi.open(url, referer);
                        c.setRequestProperty("Range", "bytes=" + start + "-" + end);
                        int code = c.getResponseCode();
                        if (code != 206 && code != 200) throw new IOException("HTTP " + code);
                        InputStream in = c.getInputStream();
                        byte[] buf = new byte[64 * 1024];
                        long written = 0;
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cc.cancelled()) throw new IOException("已取消");
                            raf.write(buf, 0, n);
                            written += n;
                            pg.add(n);
                        }
                        in.close();
                        raf.close();
                        if (written >= (end - start + 1)) {
                            ok[idx] = true;
                            return;
                        }
                        throw new IOException("分片不完整 " + written + "/" + (end - start + 1));
                    } catch (Exception e) {
                        errs[idx] = new IOException(e.getMessage() == null ? e.toString() : e.getMessage());
                        AppLog.w("Fetch", "分片 #" + idx + " 第 " + (attempt + 1) + " 次失败 host=" + host
                                + ": " + errs[idx].getMessage());
                    } finally {
                        if (c != null) c.disconnect();
                    }
                    if (cc.cancelled()) return;
                    try { Thread.sleep(400L * (attempt + 1)); } catch (InterruptedException ignored) {}
                }
            });
            ts[i].start();
        }
        for (int i = 0; i < count; i++) {
            try { ts[i].join(); } catch (InterruptedException ignored) {}
        }
        if (cc.cancelled()) {
            cleanParts(parts);
            throw new IOException("已取消");
        }
        for (int i = 0; i < count; i++) {
            if (!ok[i]) {
                cleanParts(parts);
                throw errs[i] != null ? errs[i] : new IOException("分片下载失败");
            }
        }
        // 按顺序拼接
        FileOutputStream out = new FileOutputStream(dest);
        byte[] buf = new byte[256 * 1024];
        try {
            for (int i = 0; i < count; i++) {
                InputStream in = new java.io.FileInputStream(parts[i]);
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
            }
        } finally {
            out.close();
            cleanParts(parts);
        }
        AppLog.i("Fetch", "分段下载完成 chunks=" + count + " bytes=" + dest.length()
                + " 耗时=" + (System.currentTimeMillis() - t0) + "ms");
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
