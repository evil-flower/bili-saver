package com.evilflower.bilisave;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Build;
import android.os.SystemClock;
import android.text.Html;
import android.view.Surface;

import java.io.File;
import java.io.FileDescriptor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 弹幕合成（自动烧录进画面）：
 * 纯系统 API（MediaExtractor / MediaCodec / EGL + OpenGL ES / MediaMuxer），不依赖 ffmpeg。
 * 流程：解码原视频 → 每帧用 Canvas 画当前时刻的弹幕到位图 → GL 把画面 + 弹幕位图
 * 叠在一起渲染到编码器输入 Surface → 重新编码为 H.264 → 原音频轨直接转封装（不重编码）。
 * 视频编码固定为 H.264，输出 .mp4 兼容性最好；合成进度按帧时间戳回调 0–100。
 */
public class Burner {

    public interface Progress {
        void onProgress(int pct);
    }

    public interface Cancel {
        boolean cancelled();
    }

    private static final int EGL_RECORDABLE_ANDROID = 0x3142;
    private static final int GL_TEXTURE_EXTERNAL_OES = 0x8D65;

    private static final String VS_EXT =
            "uniform mat4 uTexM;\n" +
            "attribute vec2 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vTex = (uTexM * vec4(aTex, 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FS_EXT =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "uniform samplerExternalOES sTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(sTex, vTex);\n" +
            "}\n";

    private static final String VS_OV =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vTex = aTex;\n" +
            "}\n";

    private static final String FS_OV =
            "precision mediump float;\n" +
            "uniform sampler2D sTex;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(sTex, vTex);\n" +
            "}\n";

    /** 合成到临时文件；失败自动删除不完整的输出 */
    public static boolean burn(String srcPath, String xml, String outPath, int opacity, int area, Progress pg, Cancel cc) {
        MediaMuxer mux = null;
        File out = new File(outPath);
        try {
            //noinspection ResultOfMethodCallIgnored
            if (out.exists()) out.delete();
            mux = new MediaMuxer(outPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            boolean ok = doBurn(mux, srcPath, xml, opacity, area, pg, cc);
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                try { out.delete(); } catch (Exception ignored) {}
            }
            return ok;
        } catch (Throwable t) {
            AppLog.w("Burner", "弹幕合成失败: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage()));
            //noinspection ResultOfMethodCallIgnored
            try { out.delete(); } catch (Exception ignored) {}
            return false;
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
        }
    }

    /** 合成并直接写入已打开的 FileDescriptor（API 26+，系统「下载」目录文件）；失败由调用方删除半成品 */
    public static boolean burnToFd(String srcPath, String xml, FileDescriptor fd, int opacity, int area, Progress pg, Cancel cc) {
        if (Build.VERSION.SDK_INT < 26 || fd == null) return false;
        MediaMuxer mux = null;
        try {
            mux = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            return doBurn(mux, srcPath, xml, opacity, area, pg, cc);
        } catch (Throwable t) {
            AppLog.w("Burner", "直接写入合成失败: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage()));
            return false;
        } finally {
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
        }
    }

    private static boolean doBurn(MediaMuxer mux, String srcPath, String xml, int opacity, int area, Progress pg, Cancel cc)
            throws Exception {
        final long tStart = System.currentTimeMillis();
        MediaExtractor ve = null, ae = null;
        MediaCodec dec = null, enc = null;
        Surface decSurface = null, encSurface = null;
        android.graphics.SurfaceTexture st = null;
        EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
        EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        int extTex = -1, ovTex = -1;
        Overlay overlay = null;
        boolean decStarted = false, encStarted = false;
        boolean[] muxStarted = {false};
        int[] videoTrack = {-1};
        try {
            // 1. 输入文件：视频轨（+ 可选音频轨）
            ve = new MediaExtractor();
            ve.setDataSource(srcPath);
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
            if (vt < 0 || vf == null) throw new Exception("没有视频轨");
            ve.selectTrack(vt);
            int width = vf.getInteger(MediaFormat.KEY_WIDTH);
            int height = vf.getInteger(MediaFormat.KEY_HEIGHT);
            if (width <= 0 || height <= 0) throw new Exception("视频尺寸无效");
            long durUs = 0;
            try {
                if (vf.containsKey(MediaFormat.KEY_DURATION)) durUs = vf.getLong(MediaFormat.KEY_DURATION);
            } catch (Exception ignored) {}

            // 2. 解析弹幕并排版；没有可渲染弹幕就不转码
            overlay = new Overlay(xml, width, height, opacity, area);
            if (overlay.items.isEmpty()) {
                AppLog.w("Burner", "没有可合成的弹幕");
                return false;
            }

            ae = new MediaExtractor();
            ae.setDataSource(srcPath);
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
            if (at >= 0) ae.selectTrack(at);
            else {
                ae.release();
                ae = null;
            }

            // 3. 编码器：H.264（兼容性最好；保留原则近码率，估算码率按原文件大小/时长）
            int bitrate = 0;
            try {
                if (vf.containsKey(MediaFormat.KEY_BIT_RATE)) bitrate = vf.getInteger(MediaFormat.KEY_BIT_RATE);
            } catch (Exception ignored) {}
            if (bitrate <= 0 && durUs > 0) {
                long fsz = new File(srcPath).length();
                bitrate = (int) (fsz * 8.0 * 1.1 / (durUs / 1000000.0));
            }
            if (bitrate <= 0) bitrate = width * height * 2;
            bitrate = Math.max(400_000, Math.min(20_000_000, bitrate));
            int fps = 30;
            try {
                if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    int fr = vf.getInteger(MediaFormat.KEY_FRAME_RATE);
                    if (fr >= 15 && fr <= 60) fps = fr;
                }
            } catch (Exception ignored) {}

            MediaFormat ef = MediaFormat.createVideoFormat("video/avc", width, height);
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            ef.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType("video/avc");
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encSurface = enc.createInputSurface();
            enc.start();
            encStarted = true;

            // 4. EGL：把编码器输入 Surface 变成可绘制的 window surface
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) throw new Exception("EGL 初始化失败");
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) throw new Exception("EGL 初始化失败");
            EGLConfig[] cfgs = new EGLConfig[1];
            int[] numCfg = new int[1];
            int[] cfgAttrs = {
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE
            };
            EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, cfgs, 0, 1, numCfg, 0);
            if (numCfg[0] <= 0) {
                int[] cfgAttrs2 = {
                        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_NONE
                };
                cfgs = new EGLConfig[1];
                numCfg = new int[1];
                EGL14.eglChooseConfig(eglDisplay, cfgAttrs2, 0, cfgs, 0, 1, numCfg, 0);
            }
            if (numCfg[0] <= 0 || cfgs[0] == null) throw new Exception("EGL 配置不可用");

            eglContext = EGL14.eglCreateContext(eglDisplay, cfgs[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) throw new Exception("EGL 上下文创建失败");
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfgs[0], encSurface,
                    new int[]{EGL14.EGL_NONE}, 0);
            if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) throw new Exception("EGL Surface 创建失败");
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) throw new Exception("eglMakeCurrent 失败");

            int progExt = loadProgram(VS_EXT, FS_EXT);
            int progOv = loadProgram(VS_OV, FS_OV);
            if (progExt == 0 || progOv == 0) throw new Exception("着色器编译失败");

            int[] tex = new int[2];
            GLES20.glGenTextures(2, tex, 0);
            extTex = tex[0];
            ovTex = tex[1];
            GLES20.glBindTexture(GL_TEXTURE_EXTERNAL_OES, extTex);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

            final AtomicBoolean frameReady = new AtomicBoolean(false);
            final Object frameLock = new Object();
            st = new android.graphics.SurfaceTexture(extTex);
            st.setDefaultBufferSize(width, height);
            st.setOnFrameAvailableListener(surfaceTexture -> {
                synchronized (frameLock) {
                    frameReady.set(true);
                    frameLock.notifyAll();
                }
            });
            decSurface = new Surface(st);

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ovTex);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlay.bitmap, 0);

            // 5. 解码器：输出到 SurfaceTexture
            dec = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME));
            dec.configure(vf, decSurface, null, 0);
            dec.start();
            decStarted = true;

            // 6. 封装器：音频轨原样转封装（不重编码），视频轨等编码器格式出来再加
            int audioTrack = -1;
            if (ae != null) {
                audioTrack = mux.addTrack(af);
            }

            FloatBuffer posBuf = floatBuffer(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f});
            FloatBuffer extTexBuf = floatBuffer(new float[]{0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f});
            FloatBuffer ovTexBuf = floatBuffer(new float[]{0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f});
            float[] texM = new float[16];

            MediaCodec.BufferInfo dInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo eInfo = new MediaCodec.BufferInfo();
            boolean decInputDone = false, decOutputDone = false;
            int frames = 0;
            int lastPct = -1;
            if (pg != null) pg.onProgress(0);

            while (!decOutputDone) {
                if (cc != null && cc.cancelled()) throw new Exception("已取消");
                if (!decInputDone) {
                    int inIdx = dec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(inIdx);
                        int sz = ib == null ? -1 : ve.readSampleData(ib, 0);
                        if (sz < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            decInputDone = true;
                        } else {
                            long pts = ve.getSampleTime();
                            dec.queueInputBuffer(inIdx, 0, sz, pts, 0);
                            ve.advance();
                        }
                    }
                }
                int outIdx = dec.dequeueOutputBuffer(dInfo, 20000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    continue;
                }
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (decInputDone) throw new Exception("解码器无响应");
                    drainEncoder(enc, mux, eInfo, videoTrack, muxStarted, false);
                    continue;
                }
                if (outIdx < 0) continue;
                boolean eos = (dInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (dInfo.size > 0) {
                    long pts = dInfo.presentationTimeUs;
                    synchronized (frameLock) {
                        frameReady.set(false);
                    }
                    dec.releaseOutputBuffer(outIdx, true);
                    synchronized (frameLock) {
                        long deadline = SystemClock.uptimeMillis() + 1500;
                        while (!frameReady.get()) {
                            long left = deadline - SystemClock.uptimeMillis();
                            if (left <= 0) break;
                            try {
                                frameLock.wait(left);
                            } catch (InterruptedException ie) {
                                throw new Exception("被中断");
                            }
                        }
                    }
                    if (!frameReady.get()) throw new Exception("等待解码帧超时");
                    st.updateTexImage();
                    st.getTransformMatrix(texM);

                    // 画当前时刻的弹幕到位图并上传
                    overlay.draw(pts / 1000000f);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ovTex);
                    GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlay.bitmap);

                    // 先画视频帧（不混合），再叠弹幕位图（预乘 alpha）
                    GLES20.glViewport(0, 0, width, height);
                    GLES20.glDisable(GLES20.GL_BLEND);
                    GLES20.glUseProgram(progExt);
                    int locM = GLES20.glGetUniformLocation(progExt, "uTexM");
                    GLES20.glUniformMatrix4fv(locM, 1, false, texM, 0);
                    drawQuad(progExt, posBuf, extTexBuf, GL_TEXTURE_EXTERNAL_OES, extTex);

                    GLES20.glEnable(GLES20.GL_BLEND);
                    GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                    GLES20.glUseProgram(progOv);
                    drawQuad(progOv, posBuf, ovTexBuf, GLES20.GL_TEXTURE_2D, ovTex);
                    GLES20.glDisable(GLES20.GL_BLEND);

                    EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, pts * 1000L);
                    if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) throw new Exception("eglSwapBuffers 失败");

                    frames++;
                    if (pg != null && durUs > 0) {
                        int pct = (int) Math.min(99, Math.max(0, pts) * 100 / durUs);
                        if (pct != lastPct) {
                            lastPct = pct;
                            if ((frames & 1) == 1 || pct >= 99) pg.onProgress(pct);
                        }
                    }
                    drainEncoder(enc, mux, eInfo, videoTrack, muxStarted, false);
                    if (frames > 3000000) throw new Exception("帧数异常");
                } else {
                    dec.releaseOutputBuffer(outIdx, false);
                }
                if (eos) decOutputDone = true;
            }
            if (cc != null && cc.cancelled()) throw new Exception("已取消");

            // 7. 结束编码并排空视频轨
            enc.signalEndOfInputStream();
            drainEncoder(enc, mux, eInfo, videoTrack, muxStarted, true);

            // 8. 原音频轨直接复制进封装
            if (audioTrack >= 0 && ae != null) {
                ae.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                ByteBuffer abuf = ByteBuffer.allocateDirect(1 << 20);
                MediaCodec.BufferInfo ai = new MediaCodec.BufferInfo();
                while (true) {
                    if (cc != null && cc.cancelled()) throw new Exception("已取消");
                    abuf.clear();
                    int sz = ae.readSampleData(abuf, 0);
                    if (sz < 0) break;
                    ai.offset = 0;
                    ai.size = sz;
                    ai.presentationTimeUs = ae.getSampleTime();
                    ai.flags = (ae.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    mux.writeSampleData(audioTrack, abuf, ai);
                    ae.advance();
                }
            }
            if (muxStarted[0]) {
                mux.stop();
                muxStarted[0] = false;
            }
            if (pg != null) pg.onProgress(100);
            AppLog.i("Burner", "弹幕合成完成 " + width + "x" + height + " 帧=" + frames
                    + " 弹幕=" + overlay.items.size() + " 不透明度=" + opacity + "%"
                    + " 显示区域=" + area + "%"
                    + " 码率=" + bitrate
                    + " 耗时=" + (System.currentTimeMillis() - tStart) + "ms");
            return true;
        } catch (Throwable t) {
            AppLog.w("Burner", "弹幕合成失败: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " " + t.getMessage()));
            return false;
        } finally {
            try { if (muxStarted[0]) mux.stop(); } catch (Exception ignored) {}
            try { if (decStarted && dec != null) dec.stop(); } catch (Exception ignored) {}
            try { if (encStarted && enc != null) enc.stop(); } catch (Exception ignored) {}
            try { if (dec != null) dec.release(); } catch (Exception ignored) {}
            try { if (enc != null) enc.release(); } catch (Exception ignored) {}
            if (eglDisplay != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
                try { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); } catch (Exception ignored) {}
                try { if (eglSurface != null && eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface); } catch (Exception ignored) {}
                try { if (eglContext != null && eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext); } catch (Exception ignored) {}
                try { EGL14.eglReleaseThread(); } catch (Exception ignored) {}
            }
            try { if (st != null) st.release(); } catch (Exception ignored) {}
            try { if (decSurface != null) decSurface.release(); } catch (Exception ignored) {}
            try { if (encSurface != null) encSurface.release(); } catch (Exception ignored) {}
            try { if (overlay != null) overlay.bitmap.recycle(); } catch (Exception ignored) {}
            try { if (ae != null) ae.release(); } catch (Exception ignored) {}
            try { if (ve != null) ve.release(); } catch (Exception ignored) {}
        }
    }

    /** 从编码器取输出写入封装器；视频轨格式就绪时开始 mux */
    private static void drainEncoder(MediaCodec enc, MediaMuxer mux, MediaCodec.BufferInfo info,
                                     int[] videoTrack, boolean[] muxStarted, boolean end) {
        int guard = 0;
        while (true) {
            if (++guard > 200000) return;
            int out = enc.dequeueOutputBuffer(info, end ? 10000 : 0);
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end) return;
                continue;
            }
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (videoTrack[0] < 0) {
                    videoTrack[0] = mux.addTrack(enc.getOutputFormat());
                    if (!muxStarted[0]) {
                        mux.start();
                        muxStarted[0] = true;
                    }
                }
                continue;
            }
            if (out < 0) continue;
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0 && info.size > 0) {
                info.size = 0;      // 编码参数已在 output format 的 csd 里，不重复写样本
            }
            if (info.size > 0 && videoTrack[0] >= 0) {
                if (!muxStarted[0]) {
                    mux.start();
                    muxStarted[0] = true;
                }
                ByteBuffer bb = enc.getOutputBuffer(out);
                if (bb != null) {
                    bb.position(info.offset);
                    bb.limit(info.offset + info.size);
                    mux.writeSampleData(videoTrack[0], bb, info);
                }
            }
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            enc.releaseOutputBuffer(out, false);
            if (eos) return;
        }
    }

    private static int loadProgram(String vs, String fs) {
        int v = loadShader(GLES20.GL_VERTEX_SHADER, vs);
        int f = loadShader(GLES20.GL_FRAGMENT_SHADER, fs);
        if (v == 0 || f == 0) return 0;
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int loadShader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            GLES20.glDeleteShader(s);
            return 0;
        }
        return s;
    }

    private static void drawQuad(int prog, FloatBuffer posBuf, FloatBuffer texBuf, int texTarget, int texId) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(texTarget, texId);
        int sLoc = GLES20.glGetUniformLocation(prog, "sTex");
        if (sLoc >= 0) GLES20.glUniform1i(sLoc, 0);
        int aPos = GLES20.glGetAttribLocation(prog, "aPos");
        int aTex = GLES20.glGetAttribLocation(prog, "aTex");
        posBuf.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, posBuf);
        GLES20.glEnableVertexAttribArray(aPos);
        texBuf.position(0);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glEnableVertexAttribArray(aTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aTex);
    }

    private static FloatBuffer floatBuffer(float[] a) {
        FloatBuffer fb = ByteBuffer.allocateDirect(a.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(a);
        fb.position(0);
        return fb;
    }

    /**
     * 弹幕解析 + 排版 + 逐帧绘制到位图：
     * mode 1/2/3 从右往左滚动（6 秒横穿），6 从左往右，4 底部固定、5 顶部固定（4 秒）。
     * 滚动弹幕按车道分配（同车道 0.85 秒起步间隔，避免重叠），顶/底固定弹幕各自占道、满则丢弃。
     */
    static class Overlay {
        static class Item {
            long timeMs;
            float start, dur, width, x0, y, fontPx;
            int mode, color, lane = -1;
            String text;
        }

        final List<Item> items = new ArrayList<>();
        final Bitmap bitmap;
        final Canvas canvas;
        final int W, H;
        final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int strokeAlpha, fillAlpha;   // 由「弹幕不透明度」换算出的描边/填充 alpha（0–255）
        final int areaPct;            // 弹幕显示区域：画面顶部百分比（10 / 25 / 50 / 75 / 100）
        final float speed;            // 滚动弹幕统一移速（px/s），避免宽弹幕追上窄弹幕
        int firstActive = 0;

        Overlay(String xml, int w, int h, int opacity, int area) {
            W = w;
            H = h;
            int op = opacity <= 0 ? 100 : Math.max(10, Math.min(100, opacity));
            strokeAlpha = Math.max(4, Math.round(0xCC * op / 100f));
            fillAlpha = Math.max(6, Math.round(0xFF * op / 100f));
            areaPct = (area == 10 || area == 25 || area == 75 || area == 100) ? area : 50;
            speed = w / 6.0f;
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(bitmap);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setTypeface(Typeface.DEFAULT_BOLD);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(0xCC000000);
            fill.setStyle(Paint.Style.FILL);
            fill.setTypeface(Typeface.DEFAULT_BOLD);
            parse(xml);
            if (!items.isEmpty()) layout();
        }

        private void parse(String xml) {
            if (xml == null) return;
            Pattern p = Pattern.compile("<d p=\"([^\"]+)\">(.*?)</d>", Pattern.DOTALL);
            Matcher m = p.matcher(xml);
            while (m.find()) {
                String[] a = m.group(1).split(",");
                if (a.length < 4) continue;
                long tms;
                int mode, color;
                float size;
                try {
                    // 新版 XML 的 p[0] 是带小数的「秒」（如 27.06800），旧版是不带小数点的「毫秒」
                    String ts = a[0].trim();
                    if (ts.indexOf('.') >= 0) tms = Math.round(Double.parseDouble(ts) * 1000.0);
                    else tms = Long.parseLong(ts);
                    mode = Integer.parseInt(a[1].trim());
                    size = Float.parseFloat(a[2].trim());
                    color = (int) Long.parseLong(a[3].trim());
                } catch (Exception e) {
                    continue;
                }
                if (mode < 1 || mode > 6 || tms < 0) continue;
                String raw = m.group(2);
                String txt;
                try {
                    txt = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString();
                } catch (Throwable t) {
                    txt = raw;
                }
                txt = txt.replace('\n', ' ').replace('\r', ' ').trim();
                if (txt.length() == 0) continue;
                if (txt.length() > 60) txt = txt.substring(0, 60);
                Item it = new Item();
                it.timeMs = tms;
                it.start = tms / 1000f;
                it.mode = mode;
                it.color = color & 0xFFFFFF;
                it.fontPx = size;
                it.text = txt;
                items.add(it);
            }
            Collections.sort(items, new Comparator<Item>() {
                @Override
                public int compare(Item a, Item b) {
                    int c = Long.compare(a.timeMs, b.timeMs);
                    if (c != 0) return c;
                    boolean af = a.mode == 4 || a.mode == 5;
                    boolean bf = b.mode == 4 || b.mode == 5;
                    return af == bf ? 0 : (af ? 1 : -1);   // 同一时刻滚动弹幕优先占车道
                }
            });
        }

        private void layout() {
            float scale = Math.min(W, H) / 560f;   // 字号约占短边 4.5%，竖屏/横屏与常见播放器相近
            if (scale < 0.6f) scale = 0.6f;
            if (scale > 2.2f) scale = 2.2f;
            float baseFont = 25f * scale;
            float laneH = baseFont * 1.42f;
            // 弹幕只在画面顶部「显示区域」内排版：滚动、顶部、底部弹幕都不超出该区域
            float areaH = H * areaPct / 100f;
            float topMargin = areaH * 0.015f;
            float bottomMargin = areaH * 0.07f;
            int lanes = Math.max(1, (int) ((areaH - topMargin - bottomMargin - laneH) / laneH) + 1);
            // 滚动弹幕与顶部固定弹幕共用一组车道（互不遮挡）；底部固定弹幕单独占底部车道
            float[] scrollNext = new float[lanes];   // 该车道下一条滚动弹幕最早可起步的时间
            float[] scrollEnd = new float[lanes];    // 该车道最后一条滚动弹幕完全离场的时间
            float[] fixedEnd = new float[lanes];     // 顶部固定弹幕占用到何时
            float[] bottomFree = new float[lanes];
            for (int i = 0; i < lanes; i++) {
                scrollNext[i] = -1000f;
                scrollEnd[i] = -1000f;
                fixedEnd[i] = -1000f;
                bottomFree[i] = -1000f;
            }
            List<Item> keep = new ArrayList<>();
            for (Item it : items) {
                it.fontPx = Math.max(10f, Math.min(H * 0.12f, it.fontPx * scale));
                fill.setTextSize(it.fontPx);
                it.width = fill.measureText(it.text);
                float t = it.start;
                if (it.mode == 4 || it.mode == 5) {
                    if (it.mode == 5) {
                        int lane = -1;
                        for (int i = 0; i < lanes; i++) {
                            if (scrollEnd[i] <= t && fixedEnd[i] <= t) {
                                lane = i;
                                break;
                            }
                        }
                        if (lane < 0) continue;            // 顶部车道被占满：丢弃，避免重叠
                        fixedEnd[lane] = t + 4.0f;
                        it.dur = 4.0f;
                        it.lane = lane;
                        float laneTop = topMargin + lane * laneH;
                        it.y = laneTop + laneH * 0.5f + it.fontPx * 0.36f;
                        it.x0 = Math.max(2f, (W - it.width) / 2f);
                    } else {
                        int lane = -1;
                        for (int i = 0; i < lanes; i++) {
                            if (bottomFree[i] <= t) {
                                lane = i;
                                break;
                            }
                        }
                        if (lane < 0) continue;            // 底部固定车位满：丢弃
                        bottomFree[lane] = t + 4.0f;
                        it.dur = 4.0f;
                        it.lane = lane;
                        float laneTop = areaH - bottomMargin - (lane + 1) * laneH;
                        it.y = laneTop + laneH * 0.5f + it.fontPx * 0.36f;
                        it.x0 = Math.max(2f, (W - it.width) / 2f);
                    }
                    keep.add(it);
                } else {
                    // 选最早能起步的车道（避让正在穿行的滚动弹幕与顶部固定弹幕）
                    int best = 0;
                    float bestStart = Float.MAX_VALUE;
                    for (int i = 0; i < lanes; i++) {
                        float s = Math.max(t, Math.max(scrollNext[i], fixedEnd[i]));
                        if (s < bestStart) {
                            bestStart = s;
                            best = i;
                        }
                    }
                    if (bestStart > t + 12f) continue;     // 堵太久的不显示
                    it.start = bestStart;                  // 极密集时略微顺延，避免同车道文字叠在一起
                    it.lane = best;
                    it.dur = (W + it.width) / speed;       // 匀速：6 秒穿过屏幕宽度
                    scrollNext[best] = bestStart + (it.width + W * 0.05f) / speed;
                    scrollEnd[best] = bestStart + it.dur;
                    float laneTop = topMargin + best * laneH;
                    it.y = laneTop + laneH * 0.5f + it.fontPx * 0.36f;
                    keep.add(it);
                }
            }
            items.clear();
            items.addAll(keep);
            // 滚动弹幕可能被顺延了起步时间，按实际起步时间重新排序，保证 draw 游标单调
            Collections.sort(items, new Comparator<Item>() {
                @Override
                public int compare(Item a, Item b) {
                    return Float.compare(a.start, b.start);
                }
            });
            firstActive = 0;
        }

        /** 把 t 秒时刻的弹幕画进位图（Clear 后重绘当前活跃的弹幕） */
        void draw(float t) {
            canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR);
            int n = items.size();
            while (firstActive < n && items.get(firstActive).start + items.get(firstActive).dur <= t) {
                firstActive++;
            }
            for (int i = firstActive; i < n; i++) {
                Item it = items.get(i);
                if (it.start > t) break;
                if (t > it.start + it.dur) continue;
                float x;
                if (it.mode == 4 || it.mode == 5) {
                    x = it.x0;
                } else {
                    float dx = speed * (t - it.start);
                    x = it.mode == 6 ? (-it.width + dx) : (W - dx);
                }
                stroke.setTextSize(it.fontPx);
                stroke.setStrokeWidth(Math.max(2f, it.fontPx * 0.11f));
                stroke.setAlpha(strokeAlpha);
                fill.setTextSize(it.fontPx);
                fill.setColor(0xFF000000 | it.color);
                fill.setAlpha(fillAlpha);
                canvas.drawText(it.text, x, it.y, stroke);
                canvas.drawText(it.text, x, it.y, fill);
            }
        }
    }
}
