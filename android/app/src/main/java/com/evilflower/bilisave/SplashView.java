package com.evilflower.bilisave;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 启动动画（纯白背景 + 粉色矢量图标）：
 *
 *  1. 图标的电视轮廓与箭头淡入落定；
 *  2. 箭头向下滑（加速），从电视下边框「出去」并淡出；
 *  3. 镜头朝空电视内屏加速推进，白色内屏铺满整屏；
 *  4. 动画结束回调，上层淡出白屏并露出应用（缩放落定）。
 *
 * 几何取自 bili-saver-icon.svg（viewBox 1254），TV 与箭头是两条独立矢量路径。
 */
public class SplashView extends View {

    public interface Listener {
        void onSplashAnimationEnd();
    }

    // ---- SVG 几何（viewBox 1254）----
    private static final float VB = 1254f;
    private static final float GLYPH_CX = 627.0f;
    private static final float GLYPH_CY = 617.6f;
    private static final float GLYPH_W = 783.7f;
    private static final float GLYPH_H = 708.5f;
    /** 电视内屏（白色区域）中心与尺寸 */
    private static final float INNER_CX = 625.5f;
    private static final float INNER_CY = 677.0f;
    private static final float INNER_W = 605.0f;
    private static final float INNER_H = 426.0f;
    private static final RectF INNER_RECT = new RectF(322.9f, 464f, 928f, 890f);

    // ---- 时间轴（毫秒）----
    private static final long T_INTRO = 170;                  // 图标淡入 + 轻微放大
    private static final long T_ARROW_START = 210;            // 箭头开始下移
    private static final long T_ARROW_END = T_ARROW_START + 480;
    private static final long T_ZOOM_START = T_ARROW_END;      // 镜头开始穿过电视
    private static final long T_ZOOM_END = T_ZOOM_START + 660;
    private static final long T_TOTAL = T_ZOOM_END;

    private static final float ARROW_TRAVEL = 235f;            // 箭头下移距离（SVG 单位）

    private final Drawable tv;
    private final Drawable arrow;
    private final Paint bgPaint;
    private final Path innerClip = new Path();

    private float baseScale = 0f;
    private float zoomFinal = 6.5f;
    private float posMs = 0f;
    private ValueAnimator anim;
    private boolean started = false;
    private boolean ended = false;
    private Listener listener;

    public SplashView(Context c) {
        super(c);
        tv = c.getDrawable(R.drawable.splash_tv).mutate();
        arrow = c.getDrawable(R.drawable.splash_arrow).mutate();
        bgPaint = new Paint();
        bgPaint.setColor(Color.WHITE);
        bgPaint.setStyle(Paint.Style.FILL);
        innerClip.addRoundRect(INNER_RECT, 60f, 60f, Path.Direction.CW);
        setBackground(null);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        // 图标宽度约屏宽 58%（同时不超过屏高 44%）
        baseScale = Math.min(w * 0.58f / GLYPH_W, h * 0.44f / GLYPH_H);
        // 白色内屏放大到铺满整屏所需的缩放量（留 16% 余量吃掉圆角）
        float needW = w / (INNER_W * baseScale);
        float needH = h / (INNER_H * baseScale);
        zoomFinal = Math.max(needW, needH) * 1.16f;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!started) post(this::start);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) {
            try { anim.cancel(); } catch (Exception ignored) {}
            anim = null;
        }
    }

    /** 开始播放（幂等） */
    public void start() {
        if (started || getWidth() <= 0) return;
        started = true;
        anim = ValueAnimator.ofFloat(0f, (float) T_TOTAL);
        anim.setDuration(T_TOTAL);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                posMs = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                if (ended) return;
                ended = true;
                posMs = (float) T_TOTAL;
                invalidate();
                if (listener != null) listener.onSplashAnimationEnd();
            }
        });
        anim.start();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawRect(0, 0, getWidth(), getHeight(), bgPaint);
        if (baseScale <= 0f) return;

        float t = posMs;

        // 1) 淡入 + 轻微放大落定
        float intro = clamp01(t / (float) T_INTRO);
        float introE = 1f - (1f - intro) * (1f - intro);   // easeOutQuad
        float logoAlpha = introE;
        float introScale = 0.94f + 0.06f * introE;

        // 2) 箭头下滑 + 淡出
        float u = clamp01((t - T_ARROW_START) / (float) (T_ARROW_END - T_ARROW_START));
        float dy = ARROW_TRAVEL * u * u;                   // easeInQuad：越往下越快
        float arrowAlpha = 1f;
        if (u > 0.55f) {
            float f = clamp01(1f - (u - 0.55f) / 0.45f);
            arrowAlpha = f * f * (3f - 2f * f);            // smoothstep 淡出
        }

        // 3) 穿过空电视：朝内屏中心加速推进
        float v = clamp01((t - T_ZOOM_START) / (float) (T_ZOOM_END - T_ZOOM_START));
        float zoom = 1f + (zoomFinal - 1f) * (v * v * v);  // easeInCubic

        c.save();
        c.translate(getWidth() * 0.5f, getHeight() * 0.5f);
        c.scale(baseScale, baseScale);
        c.translate(-GLYPH_CX, -GLYPH_CY);
        if (introScale != 1f) c.scale(introScale, introScale);
        if (zoom != 1f) c.scale(zoom, zoom, INNER_CX, INNER_CY);

        // 箭头（先画，被电视内屏边界裁掉进入边框的部分；电视再画在其上）
        int aa = Math.round(clamp01(arrowAlpha * logoAlpha) * 255f);
        if (aa > 0) {
            arrow.setAlpha(aa);
            c.save();
            c.clipPath(innerClip);
            c.translate(0f, dy);
            arrow.setBounds(0, 0, (int) VB, (int) VB);
            arrow.draw(c);
            c.restore();
        }

        // 电视轮廓与天线
        tv.setAlpha(Math.round(clamp01(logoAlpha) * 255f));
        tv.setBounds(0, 0, (int) VB, (int) VB);
        tv.draw(c);

        c.restore();
    }
}
