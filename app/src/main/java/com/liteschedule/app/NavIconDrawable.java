package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

/**
 * 底部导航栏语义微动效图标（纯 Canvas 自绘，零第三方依赖）：
 * - 「今日」（TYPE_TODAY）：切换选中时像桌历一样轻晃翻过一页，随后「今日」圆点弹性落位；
 * - 「周课表」（TYPE_WEEK）：切换选中时网格轻弹，3 块迷你课程块按课表排布依次弹入格子。
 *
 * 与 ImageView.setColorFilter / Fx.navTint 完全兼容：绘制基色取不透明纯黑，由 ColorFilter 统一着上主题色与过渡色。
 */
public class NavIconDrawable extends Drawable {

    public static final int TYPE_TODAY = 0;
    public static final int TYPE_WEEK = 1;

    private final int type;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();

    private boolean selected = false;
    private float progress = 1f;
    private ValueAnimator anim;

    public NavIconDrawable(int type) {
        this.type = type;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setColor(0xFF000000);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0xFF000000);
    }

    /** 设置选中态；animate=true 时播放对应语义动效 */
    public void setSelectedState(boolean on, boolean animate) {
        selected = on;
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (on && animate) {
            play();
        } else {
            progress = 1f;
            invalidateSelf();
        }
    }

    /** 播放一次选中语义动画 */
    public void play() {
        selected = true;
        if (anim != null) anim.cancel();
        progress = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(type == TYPE_TODAY ? 430L : 450L);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                progress = (Float) a.getAnimatedValue();
                invalidateSelf();
            }
        });
        anim.start();
    }

    /** 停止正在播放的微动效（退后台或重建壳层时调用，避免空转） */
    public void cancel() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        progress = 1f;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        int w = b.width();
        int h = b.height();
        if (w <= 0 || h <= 0) return;

        float scale = Math.min(w, h) / 24f;
        c.save();
        c.translate(b.left + (w - 24f * scale) * 0.5f, b.top + (h - 24f * scale) * 0.5f);
        c.scale(scale, scale);

        if (type == TYPE_TODAY) {
            drawToday(c);
        } else {
            drawWeek(c);
        }
        c.restore();
    }

    /** 「今日」桌历翻页 + 今日圆点弹性落位 */
    private void drawToday(Canvas c) {
        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        // 机身轻摇 + 微弹：模拟翻过一页桌历的物理惯性
        float angle = 0f;
        float sc = 1f;
        float ringLift = 0f;
        if (playing) {
            if (t < 0.52f) {
                float p = t / 0.52f;
                float s = (float) Math.sin(p * Math.PI);
                angle = -9.5f * s;
                sc = 1f - 0.06f * s;
                ringLift = -1.5f * s;
            } else {
                float p = (t - 0.52f) / 0.48f;
                float s = (float) Math.sin(p * Math.PI);
                angle = 3.2f * s;
                sc = 1f + 0.05f * s;
            }
        }

        c.save();
        c.translate(12f, 12.5f);
        c.rotate(angle);
        c.scale(sc, sc);
        c.translate(-12f, -12.5f);

        // 外框与顶栏横线（与原 ic_today 视觉粗细一致）
        strokePaint.setStrokeWidth(1.8f);
        rf.set(3.4f, 5.0f, 20.6f, 20.0f);
        c.drawRoundRect(rf, 1.8f, 1.8f, strokePaint);
        c.drawLine(3.4f, 9.8f, 20.6f, 9.8f, strokePaint);

        // 顶部两枚活页挂环：翻页时轻提一下再回落
        c.drawLine(8.0f, 3.0f + ringLift, 8.0f, 6.4f + ringLift * 0.5f, strokePaint);
        c.drawLine(16.0f, 3.0f + ringLift, 16.0f, 6.4f + ringLift * 0.5f, strokePaint);

        // 翻页动画：一张半透书页从顶栏线往下翻落消失
        if (playing && t < 0.62f) {
            float fp = easeOut(t / 0.62f);
            float pageH = (1f - fp) * 8.2f;
            if (pageH > 0.4f) {
                float topY = 9.8f + fp * 7.8f;
                float botY = Math.min(19.0f, topY + pageH);
                int alpha = Math.round(130 * (1f - fp));
                fillPaint.setAlpha(alpha);
                rf.set(4.8f, topY, 19.2f, botY);
                c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
                fillPaint.setAlpha(255);
            }
        }

        // 选中态「今日」圆点：随翻页揭晓弹性弹出
        if (selected) {
            float dotT = clamp01((t - 0.28f) / 0.62f);
            float dotScale = playing ? overshoot(dotT) : 1f;
            if (dotScale > 0.01f) {
                float r = 2.15f * dotScale;
                fillPaint.setAlpha(255);
                c.drawCircle(12.0f, 14.9f, r, fillPaint);
            }
        }

        c.restore();
    }

    /** 「周课表」网格轻弹 + 3 块迷你课程块错峰弹入格子 */
    private void drawWeek(Canvas c) {
        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        float angle = 0f;
        float sc = 1f;
        if (playing) {
            if (t < 0.45f) {
                float p = t / 0.45f;
                float s = (float) Math.sin(p * Math.PI);
                angle = 6.5f * s;
                sc = 1f - 0.07f * s;
            } else {
                float p = (t - 0.45f) / 0.55f;
                float s = (float) Math.sin(p * Math.PI);
                angle = -2.2f * s;
                sc = 1f + 0.055f * s;
            }
        }

        c.save();
        c.translate(12f, 12f);
        c.rotate(angle);
        c.scale(sc, sc);
        c.translate(-12f, -12f);

        // 3×3 课表网格外框与分隔线（与原 ic_week 视觉粗细一致）
        strokePaint.setStrokeWidth(1.8f);
        rf.set(3.4f, 3.4f, 20.6f, 20.6f);
        c.drawRoundRect(rf, 1.8f, 1.8f, strokePaint);

        strokePaint.setStrokeWidth(1.55f);
        c.drawLine(9.13f, 3.4f, 9.13f, 20.6f, strokePaint);
        c.drawLine(14.87f, 3.4f, 14.87f, 20.6f, strokePaint);
        c.drawLine(3.4f, 9.13f, 20.6f, 9.13f, strokePaint);
        c.drawLine(3.4f, 14.87f, 20.6f, 14.87f, strokePaint);

        // 选中态 3 块迷你课程块（左上、中右、下中）错峰弹入，模拟课程排进周课表
        if (selected) {
            float[][] cells = {
                    {6.26f, 6.26f, 0.06f},
                    {17.74f, 12.00f, 0.22f},
                    {12.00f, 17.74f, 0.38f}
            };
            for (int i = 0; i < cells.length; i++) {
                float p = playing ? clamp01((t - cells[i][2]) / 0.54f) : 1f;
                float bs = playing ? overshoot(p) : 1f;
                if (bs <= 0.01f) continue;
                float half = 1.65f * bs;
                float cx = cells[i][0];
                float cy = cells[i][1];
                fillPaint.setAlpha(Math.round(235 * Math.min(1f, p * 1.6f)));
                rf.set(cx - half, cy - half, cx + half, cy + half);
                c.drawRoundRect(rf, 0.75f, 0.75f, fillPaint);
            }
            fillPaint.setAlpha(255);
        }

        c.restore();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float easeOut(float t) {
        float u = 1f - clamp01(t);
        return 1f - u * u * u;
    }

    /** 轻弹性过冲曲线：0 → ~1.22 → 1.0 */
    private static float overshoot(float t) {
        float x = clamp01(t);
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float u = x - 1f;
        float s = 2.4f;
        return 1f + u * u * ((s + 1f) * u + s);
    }

    @Override
    public void setAlpha(int alpha) {
        strokePaint.setAlpha(alpha);
        fillPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        strokePaint.setColorFilter(cf);
        fillPaint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
