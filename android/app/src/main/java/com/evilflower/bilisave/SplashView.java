package com.evilflower.bilisave;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 启动动画（纯白背景 + 粉色矢量图标）：
 *
 *  1. 图标的电视轮廓与箭头淡入落定；
 *  2. 箭头从电视内屏上沿露出尖端开始，加速向下穿过内屏，完整滑出下边框；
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
    private static final long T_ARROW_BASE = 480;             // 箭头下落原速时长（1.0×）
    private static final float ARROW_SPEED = 1.75f;           // 箭头下落加速倍率
    private static final long T_ARROW_END = T_ARROW_START + Math.round(T_ARROW_BASE / ARROW_SPEED);
    private static final long T_ZOOM_START = T_ARROW_START;    // 箭头一开始下落，电视同步开始放大（两段重叠，衔接更连贯）
    private static final long T_ZOOM_BASE = 660;              // 电视放大原速时长（1.0×）
    private static final float ZOOM_SPEED = 1.25f;            // 电视放大加速倍率
    private static final long T_ZOOM_END = T_ZOOM_START + Math.round(T_ZOOM_BASE / ZOOM_SPEED);
    private static final long T_TOTAL = T_ZOOM_END;

    // 箭头矢量几何（SVG 单位）：顶边 532.4、下方尖端 851.0；在内屏圆角 clip 内滑动
    private static final float ARROW_TOP = 532.4f;
    private static final float ARROW_TIP = 851.0f;
    private static final float ARROW_START_DY = INNER_RECT.top - ARROW_TIP;   // 起始：尖端刚好在电视内屏上沿（随后露出尖尖）
    private static final float ARROW_END_DY = INNER_RECT.bottom - ARROW_TOP + 2f; // 结束：整支箭头完整滑出下边框

    // 矢量图标只栅格化一次，之后每帧仅贴预乘位图：避免逐帧重绘复杂矢量路径造成掉帧
    private static final int RASTER_SIZE = 1024;
    private static final RectF DST_RECT = new RectF(0f, 0f, VB, VB);

    private final Paint bgPaint;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private Bitmap tvBmp;
    private Bitmap arrowBmp;

    private float baseScale = 0f;
    private float zoomFinal = 6.5f;
    // 预置阶段：图标静态完整显示（等于 intro 结束时刻），等首屏预热完再开始箭头/放大动画
    private float posMs = T_INTRO;
    private ValueAnimator anim;
    private boolean started = false;
    private boolean ended = false;
    private Listener listener;

    public SplashView(Context c) {
        super(c);
        Drawable tv = c.getDrawable(R.drawable.splash_tv).mutate();
        Drawable arrow = c.getDrawable(R.drawable.splash_arrow).mutate();
        tvBmp = raster(tv);
        arrowBmp = raster(arrow);
        bgPaint = new Paint();
        bgPaint.setColor(Color.WHITE);
        bgPaint.setStyle(Paint.Style.FILL);
        setBackground(null);
    }

    /** 把 1254 viewBox 的矢量图预栅格化到位图（一次），逐帧只做纹理贴图 */
    private static Bitmap raster(Drawable d) {
        Bitmap b = Bitmap.createBitmap(RASTER_SIZE, RASTER_SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, RASTER_SIZE, RASTER_SIZE);
        d.draw(c);
        return b;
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
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) {
            try { anim.cancel(); } catch (Exception ignored) {}
            anim = null;
        }
        if (tvBmp != null) {
            try { tvBmp.recycle(); } catch (Exception ignored) {}
            tvBmp = null;
        }
        if (arrowBmp != null) {
            try { arrowBmp.recycle(); } catch (Exception ignored) {}
            arrowBmp = null;
        }
    }

    /** 开始播放（幂等；按钮由首屏预热完成触发，图标此前已静态显示） */
    public void start() {
        if (started) return;
        if (getWidth() <= 0) { post(this::start); return; }
        started = true;
        anim = ValueAnimator.ofFloat((float) T_INTRO, (float) T_TOTAL);
        anim.setDuration(T_TOTAL - T_INTRO);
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
        if (baseScale <= 0f || tvBmp == null || arrowBmp == null) return;

        float t = posMs;

        // 1) 淡入 + 轻微放大落定
        float intro = clamp01(t / (float) T_INTRO);
        float introE = 1f - (1f - intro) * (1f - intro);   // easeOutQuad
        float logoAlpha = introE;
        float introScale = 0.94f + 0.06f * introE;

        // 2) 箭头：起初只在电视内屏上沿露出一个尖端，随后穿过内屏，到完整滑出下边框为止（不淡出）
        //    缓动改为两头慢、中间快（smoothstep easeInOut），总时长不变
        float u = clamp01((t - T_ARROW_START) / (float) (T_ARROW_END - T_ARROW_START));
        float ue = u * u * (3f - 2f * u);                      // easeInOut：起止速度为 0，中段最快
        float dy = ARROW_START_DY + (ARROW_END_DY - ARROW_START_DY) * ue;

        // 3) 穿过空电视：朝内屏中心加速推进
        float v = clamp01((t - T_ZOOM_START) / (float) (T_ZOOM_END - T_ZOOM_START));
        float zoom = 1f + (zoomFinal - 1f) * (v * v * v);  // easeInCubic
        // 4) 电视放大过程逐渐变淡（后半段由不透明非线性淡到全白，衔接页面揭示）
        float zf = 1f - v * v * (3f - 2f * v);              // smoothstep 1 → 0
        float zoomFade = zf * zf;                          // 再压淡一档（整体更淡，仍是非线性）

        c.save();
        c.translate(getWidth() * 0.5f, getHeight() * 0.5f);
        c.scale(baseScale, baseScale);
        c.translate(-GLYPH_CX, -GLYPH_CY);
        if (introScale != 1f) c.scale(introScale, introScale);
        if (zoom != 1f) c.scale(zoom, zoom, INNER_CX, INNER_CY);

        // 箭头（先画，被内屏范围裁掉进入边框的部分；电视再画在其上）
        // 箭头横向集中在中间（x 456.8–796.9），离内屏左右边 130+、不会碰到 R60 圆角，矩形裁剪与圆角裁剪等效且更快
        int aa = Math.round(clamp01(logoAlpha * zoomFade) * 255f);
        if (aa > 0 && u > 0f && u < 1f) {
            bmpPaint.setAlpha(aa);
            c.save();
            c.clipRect(INNER_RECT);
            c.translate(0f, dy);
            c.drawBitmap(arrowBmp, null, DST_RECT, bmpPaint);
            c.restore();
        }

        // 电视轮廓与天线（位图 + Paint alpha）
        int ta = Math.round(clamp01(logoAlpha * zoomFade) * 255f);
        if (ta > 0) {
            bmpPaint.setAlpha(ta);
            c.drawBitmap(tvBmp, null, DST_RECT, bmpPaint);
        }

        c.restore();
    }
}
