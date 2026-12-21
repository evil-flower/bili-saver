package com.evilflower.bilisave;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.FileDescriptor;
import java.nio.ByteBuffer;

/**
 * 音视频合并：B 站 DASH 流是 fMP4（视频 m4s + 音频 m4s），
 * 用系统 MediaExtractor/MediaMuxer 直接转封装，无需 ffmpeg。
 *
 * 支持输出到临时文件路径，或直接写入已打开的 FileDescriptor
 * （自定义下载/系统下载目录的 MediaStore 文件），避免「先合并到缓存再整文件复制」的双倍 IO。
 * 合并时按时间戳 / 总时长回调进度（0–100）。
 */
public class Muxer {

    /** 合并进度回调：0–100 */
    public interface Progress {
        void onProgress(int pct);
    }

    public static boolean merge(String videoPath, String audioPath, String outPath) {
        return merge(videoPath, audioPath, outPath, null);
    }

    public static boolean merge(String videoPath, String audioPath, String outPath, Progress pg) {
        MediaMuxer mux = null;
        try {
            File out = new File(outPath);
            if (out.exists() && !out.delete()) return false;
            mux = new MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            boolean ok = doMerge(mux, videoPath, audioPath, outPath, pg);
            if (!ok) {
                try { if (out.exists()) out.delete(); } catch (Exception ignored) {}
            }
            return ok;
        } catch (Throwable t) {
            AppLog.e("Muxer", "合并失败: " + t, t);
            try { if (new File(outPath).exists()) new File(outPath).delete(); } catch (Exception ignored) {}
            return false;
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
        }
    }

    /** 直接合并写入 FileDescriptor（API 26+；MediaStore 下载文件）。失败时调用方删除半成品 */
    public static boolean mergeToFd(String videoPath, String audioPath, FileDescriptor fd, Progress pg) {
        if (Build.VERSION.SDK_INT < 26 || fd == null) return false;
        MediaMuxer mux = null;
        try {
            mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            return doMerge(mux, videoPath, audioPath, null, pg);
        } catch (Throwable t) {
            AppLog.w("Muxer", "直接写入失败: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage()));
            return false;
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
        }
    }

    /**
     * 合并主体。outPath 为 null 表示输出到 FileDescriptor，不再用文件长度校验结果。
     */
    private static boolean doMerge(MediaMuxer mux, String videoPath, String audioPath,
                                   String outPath, Progress pg) {
        MediaExtractor ve = new MediaExtractor();
        MediaExtractor ae = new MediaExtractor();
        boolean started = false;
        try {
            long tStart = System.currentTimeMillis();
            ve.setDataSource(videoPath);
            int vt = -1;
            MediaFormat vf = null;
            for (int i = 0; i < ve.getTrackCount(); i++) {
                MediaFormat f = ve.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    vt = i;
                    vf = f;
                    break;
                }
            }
            if (vt < 0) return false;
            ve.selectTrack(vt);

            ae.setDataSource(audioPath);
            int at = -1;
            MediaFormat af = null;
            for (int i = 0; i < ae.getTrackCount(); i++) {
                MediaFormat f = ae.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    at = i;
                    af = f;
                    break;
                }
            }
            if (at < 0) return false;
            ae.selectTrack(at);

            long vDur = 0, aDur = 0;
            try {
                if (vf.containsKey(MediaFormat.KEY_DURATION)) vDur = vf.getLong(MediaFormat.KEY_DURATION);
            } catch (Exception ignored) {}
            try {
                if (af.containsKey(MediaFormat.KEY_DURATION)) aDur = af.getLong(MediaFormat.KEY_DURATION);
            } catch (Exception ignored) {}
            long durUs = Math.max(vDur, aDur);
            AppLog.i("Muxer", "开始合并 v=" + new File(videoPath).length() + "B a="
                    + new File(audioPath).length() + "B dur=" + (durUs / 1000000) + "s"
                    + (outPath == null ? " -> fd" : ""));

            int otV = mux.addTrack(vf);
            int otA = mux.addTrack(af);
            mux.start();
            started = true;

            ByteBuffer buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            boolean vDone = false, aDone = false;
            int lastPct = -1;
            long vCnt = 0, aCnt = 0;
            if (pg != null) pg.onProgress(0);
            while (!vDone || !aDone) {
                long vT = vDone ? Long.MAX_VALUE : ve.getSampleTime();
                long aT = aDone ? Long.MAX_VALUE : ae.getSampleTime();
                if (vT == Long.MAX_VALUE && aT == Long.MAX_VALUE) break;

                if (durUs > 0 && pg != null) {
                    long cur = Math.max(vT == Long.MAX_VALUE ? 0 : Math.max(0, vT),
                            aT == Long.MAX_VALUE ? 0 : Math.max(0, aT));
                    int pct = (int) Math.min(99, cur * 100 / durUs);
                    if (pct != lastPct) {
                        lastPct = pct;
                        pg.onProgress(pct);
                    }
                }

                if (vT <= aT) {
                    if (vT < 0) { vDone = true; continue; }
                    buffer.clear();
                    int size = ve.readSampleData(buffer, 0);
                    if (size < 0) { vDone = true; continue; }
                    info.offset = 0;
                    info.size = size;
                    info.presentationTimeUs = vT;
                    info.flags = ve.getSampleFlags() == MediaExtractor.SAMPLE_FLAG_SYNC
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    mux.writeSampleData(otV, buffer, info);
                    vCnt++;
                    ve.advance();
                } else {
                    if (aT < 0) { aDone = true; continue; }
                    buffer.clear();
                    int size = ae.readSampleData(buffer, 0);
                    if (size < 0) { aDone = true; continue; }
                    info.offset = 0;
                    info.size = size;
                    info.presentationTimeUs = aT;
                    info.flags = 0;
                    mux.writeSampleData(otA, buffer, info);
                    aCnt++;
                    ae.advance();
                }
            }
            mux.stop();
            started = false;
            if (pg != null) pg.onProgress(100);
            boolean ok = outPath == null || new File(outPath).length() > 0;
            if (ok) {
                AppLog.i("Muxer", "合并完成 bytes=" + (outPath == null ? "fd" : String.valueOf(new File(outPath).length()))
                        + " samples=" + (vCnt + aCnt) + " 耗时=" + (System.currentTimeMillis() - tStart) + "ms");
            } else {
                AppLog.w("Muxer", "合并输出为空");
            }
            return ok;
        } catch (Throwable t) {
            AppLog.e("Muxer", "合并失败: " + t, t);
            if (started) {
                try { mux.stop(); } catch (Exception ignored) {}
            }
            return false;
        } finally {
            try { ve.release(); } catch (Exception ignored) {}
            try { ae.release(); } catch (Exception ignored) {}
        }
    }
}
