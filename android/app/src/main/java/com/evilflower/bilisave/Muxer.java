package com.evilflower.bilisave;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 音视频合并：B 站 DASH 流是 fMP4（视频 m4s + 音频 m4s），
 * 用系统 MediaExtractor/MediaMuxer 直接转封装，无需 ffmpeg。
 */
public class Muxer {

    public static boolean merge(String videoPath, String audioPath, String outPath) {
        MediaExtractor ve = new MediaExtractor();
        MediaExtractor ae = new MediaExtractor();
        MediaMuxer mux = null;
        try {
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

            File out = new File(outPath);
            if (out.exists() && !out.delete()) return false;

            mux = new MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int otV = mux.addTrack(vf);
            int otA = mux.addTrack(af);
            mux.start();

            ByteBuffer buffer = ByteBuffer.allocateDirect(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            boolean vDone = false, aDone = false;
            while (!vDone || !aDone) {
                long vT = vDone ? Long.MAX_VALUE : ve.getSampleTime();
                long aT = aDone ? Long.MAX_VALUE : ae.getSampleTime();
                if (vT == Long.MAX_VALUE && aT == Long.MAX_VALUE) break;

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
                    ae.advance();
                }
            }
            mux.stop();
            boolean ok = new File(outPath).length() > 0;
            if (ok) AppLog.i("Muxer", "合并完成 bytes=" + new File(outPath).length());
            else AppLog.w("Muxer", "合并输出为空");
            return ok;
        } catch (Throwable t) {
            AppLog.e("Muxer", "合并失败: " + t, t);
            try {
                if (mux != null) mux.stop();
            } catch (Exception ignored) {}
            return false;
        } finally {
            try { mux.release(); } catch (Exception ignored) {}
            try { ve.release(); } catch (Exception ignored) {}
            try { ae.release(); } catch (Exception ignored) {}
        }
    }
}
