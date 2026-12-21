package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

import java.util.Calendar;

/**
 * 底部导航栏语义微动效图标（纯 Canvas 自绘，零第三方依赖）：
 * - 「今日」（TYPE_TODAY）：真·翻页日历，沿顶部横轴压扁翻走旧页并弹性翻出今日实时日期数字；
 * - 「周课表」（TYPE_WEEK）：宽屏 2×3 疏朗周表，高亮课块沿格子抛物线跳格巡游两步后弹性落定。
 *
 * 与 ImageView.setColorFilter / Fx.navTint 完全兼容：绘制基色取不透明纯黑，由 ColorFilter 统一着上主题色与过渡色。
 */
public class NavIconDrawable extends Drawable {

    public static final int TYPE_TODAY = 0;
    public static final int TYPE_WEEK = 1;

    private final int type;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
    private final RectF rf = new RectF();

    private boolean selected = false;
    private float progress = 1f;
    private int baseAlpha = 255;
    private String dayLabel = "";
    private ValueAnimator anim;

    public NavIconDrawable(int type) {
        this.type = type;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setColor(0xFF000000);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0xFF000000);

        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(0xFF000000);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(8.4f);

        refreshDayLabel();
    }

    private void refreshDayLabel() {
        if (type == TYPE_TODAY) {
            dayLabel = String.valueOf(Calendar.getInstance().get(Calendar.DAY_OF_MONTH));
        }
    }

    /** 设置选中态；animate=true 时播放对应语义动效 */
    public void setSelectedState(boolean on, boolean animate) {
        selected = on;
        refreshDayLabel();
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
        refreshDayLabel();
        if (anim != null) anim.cancel();
        progress = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(500L);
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

    /** 「今日」真·翻页日历：绕顶部横轴压扁翻走旧页 → 弹性展开新页并显示当天日期数字 */
    private void drawToday(Canvas c) {
        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        float scY = 1f;
        float tilt = 0f;
        if (playing) {
            if (t < 0.42f) {
                float u = easeInOutCubic(t / 0.42f);
                scY = 1f - 0.78f * u;
                tilt = -5.0f * (float) Math.sin(u * Math.PI);
            } else {
                float u = (t - 0.42f) / 0.58f;
                scY = 0.22f + 0.78f * overshoot(u, 2.0f);
                tilt = 3.0f * (float) Math.sin(clamp01(u) * Math.PI);
            }
        }

        // 顶部双挂环固定不动
        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.9f);
        c.drawLine(8.2f, 2.8f, 8.2f, 5.6f, strokePaint);
        c.drawLine(15.8f, 2.8f, 15.8f, 5.6f, strokePaint);

        // 翻页瞬间透出下方压着的新页底框
        if (playing && t < 0.65f) {
            strokePaint.setAlpha(alphaOf(0.28f));
            strokePaint.setStrokeWidth(1.6f);
            rf.set(3.6f, 5.0f, 20.4f, 20.6f);
            c.drawRoundRect(rf, 2.4f, 2.4f, strokePaint);
        }

        // 绕顶部横轴 (12, 5.0) 做翻页形变
        c.save();
        c.translate(12f, 5.0f);
        c.rotate(tilt);
        c.scale(1f, scY);
        c.translate(-12f, -5.0f);

        // 选中态顶栏柔和色带（顶圆底平，严丝合缝贴合横线）
        if (selected) {
            c.save();
            c.clipRect(3.6f, 5.0f, 20.4f, 9.6f);
            fillPaint.setAlpha(alphaOf(0.20f));
            rf.set(3.6f, 5.0f, 20.4f, 20.6f);
            c.drawRoundRect(rf, 2.4f, 2.4f, fillPaint);
            c.restore();
        }

        // 外框 + 顶栏分隔线
        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.85f);
        rf.set(3.6f, 5.0f, 20.4f, 20.6f);
        c.drawRoundRect(rf, 2.4f, 2.4f, strokePaint);
        c.drawLine(3.6f, 9.6f, 20.4f, 9.6f, strokePaint);

        // 翻过半程后显示当天真实日期数字
        if (!playing || t >= 0.42f) {
            textPaint.setAlpha(baseAlpha);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseY = 15.2f - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(dayLabel, 12f, baseY, textPaint);
        }

        c.restore();
    }

    /** 「周课表」宽屏 2×3 疏朗周表：高亮课块从左上 → 中下 → 右上抛物线跳格巡游后落定 */
    private void drawWeek(Canvas c) {
        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        // 扁宽圆角外框（与单页日历明显拉开纵横比轮廓）
        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.85f);
        rf.set(2.4f, 5.2f, 21.6f, 19.0f);
        c.drawRoundRect(rf, 2.5f, 2.5f, strokePaint);

        // 2×3 极简大格分隔线（仅 2 竖 1 横，疏朗不拥挤）
        strokePaint.setAlpha(alphaOf(0.45f));
        strokePaint.setStrokeWidth(1.35f);
        c.drawLine(8.8f, 5.2f, 8.8f, 19.0f, strokePaint);
        c.drawLine(15.2f, 5.2f, 15.2f, 19.0f, strokePaint);
        c.drawLine(2.4f, 12.1f, 21.6f, 12.1f, strokePaint);

        // 3 个关键格中心：左上 (5.6, 8.65) → 中下 (12.0, 15.55) → 右上 (18.4, 8.65)
        float p0x = 5.6f, p0y = 8.65f;
        float p1x = 12.0f, p1y = 15.55f;
        float p2x = 18.4f, p2y = 8.65f;

        if (!selected) {
            fillPaint.setAlpha(alphaOf(0.42f));
            rf.set(p0x - 1.9f, p0y - 1.9f, p0x + 1.9f, p0y + 1.9f);
            c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
            return;
        }

        float hx = p2x;
        float hy = p2y;
        float hsc = 1f;
        if (playing) {
            if (t < 0.45f) {
                float u = easeInOutCubic(t / 0.45f);
                hx = p0x + (p1x - p0x) * u;
                hy = p0y + (p1y - p0y) * u - (float) Math.sin(u * Math.PI) * 2.0f;
                hsc = 1f + 0.15f * (float) Math.sin(u * Math.PI);
            } else {
                float u = (t - 0.45f) / 0.55f;
                float ov = clamp01(overshoot(u, 1.8f));
                hx = p1x + (p2x - p1x) * ov;
                hy = p1y + (p2y - p1y) * ov - (float) Math.sin(clamp01(u) * Math.PI) * 2.2f;
                hsc = 0.90f + 0.10f * overshoot(u, 2.2f);
            }
        }

        // 途经的起跳格留柔和浅底，表现整周排好的课程节奏
        fillPaint.setAlpha(alphaOf(0.25f));
        rf.set(p0x - 2.0f, p0y - 2.0f, p0x + 2.0f, p0y + 2.0f);
        c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
        if (!playing || t >= 0.45f) {
            rf.set(p1x - 2.0f, p1y - 2.0f, p1x + 2.0f, p1y + 2.0f);
            c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
        }

        // 主高亮跳动课块
        float half = 2.05f * hsc;
        fillPaint.setAlpha(baseAlpha);
        rf.set(hx - half, hy - half, hx + half, hy + half);
        c.drawRoundRect(rf, 1.05f, 1.05f, fillPaint);
    }

    private int alphaOf(float ratio) {
        return Math.round(baseAlpha * ratio);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float easeInOutCubic(float t) {
        float x = clamp01(t);
        if (x < 0.5f) return 4f * x * x * x;
        float u = -2f * x + 2f;
        return 1f - (u * u * u) * 0.5f;
    }

    private static float overshoot(float t, float s) {
        float x = clamp01(t);
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float u = x - 1f;
        return 1f + u * u * ((s + 1f) * u + s);
    }

    @Override
    public void setAlpha(int alpha) {
        baseAlpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        strokePaint.setColorFilter(cf);
        fillPaint.setColorFilter(cf);
        textPaint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
