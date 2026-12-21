package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.animation.LinearInterpolator;

import java.util.Calendar;

/**
 * 底部导航栏语义微动效图标（纯 Canvas 自绘，零第三方依赖）：
 * - 「今日」（TYPE_TODAY）：线圈台历，翻起与今日同样式的昨日完整日历页，向下柔弯掀离后
 *   低幅贴环翻过顶环并柔和虚化消散，自下而上自然露出今日实时日期；
 * - 「周课表」（TYPE_WEEK）：宽屏 2×3 疏朗周表，高亮课块沿格子抛物线跳格巡游两步后落定。
 *
 * 与 ImageView.setColorFilter / Fx.navTint 完全兼容：绘制基色取不透明纯黑，
 * 通过 clipOutPath 实现无底色依赖的真实遮挡揭晓，适配浅色、深色与壁纸取色。
 */
public class NavIconDrawable extends Drawable {

    public static final int TYPE_TODAY = 0;
    public static final int TYPE_WEEK = 1;

    private static final int SEGMENTS = 8;

    private final int type;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
    private final RectF rf = new RectF();
    private final Path sheetPath = new Path();
    private final Path headerPath = new Path();
    private final float[] lx = new float[SEGMENTS + 1];
    private final float[] ly = new float[SEGMENTS + 1];
    private final float[] rx = new float[SEGMENTS + 1];
    private final float[] ry = new float[SEGMENTS + 1];
    private final float[] phis = new float[SEGMENTS + 1];

    private boolean selected = false;
    private float progress = 1f;
    private int baseAlpha = 255;
    private String dayLabel = "";
    private String yestLabel = "";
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
        textPaint.setTextSize(8.2f);

        refreshDayLabel();
    }

    private void refreshDayLabel() {
        if (type == TYPE_TODAY) {
            Calendar cal = Calendar.getInstance();
            dayLabel = String.valueOf(cal.get(Calendar.DAY_OF_MONTH));
            cal.add(Calendar.DAY_OF_MONTH, -1);
            yestLabel = String.valueOf(cal.get(Calendar.DAY_OF_MONTH));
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
        anim.setDuration(type == TYPE_TODAY ? 540L : 500L);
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

    /**
     * 「今日」线圈台历翻页（版 2：完整同款昨日页向下柔弯掀离 → 低幅贴环 ~2px 翻过虚化 → 露出今天）：
     */
    private void drawToday(Canvas c) {
        final float L = 4.2f, R = 19.8f, T = 6.4f, B = 20.2f;
        final float H = B - T;
        final float H_BAR = T + 3.4f;

        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        if (!playing) {
            drawCalendarBase(c, L, R, T, B, H_BAR, selected);
            drawCalendarCoils(c, T);
            return;
        }

        // 1. 计算克制的 8 段向下弯曲 3D 纸面（版 2 参数：顶高 ~2px 更贴顶环）
        float u = easeInOutSine(t);
        float theta = (float) (u * Math.PI);
        float sinT = (float) Math.sin(theta);
        float cosT = (float) Math.cos(theta);

        // 翻过顶环（t > 0.46）后柔和虚化淡出
        float blurP = clamp01((t - 0.46f) / 0.54f);
        float fadeAlpha = 1f - (float) Math.pow(blurP, 1.35f);

        // 到达顶层后高度压低到 0.15 倍（贴着顶部线圈仅探出 ~2px 即柔焦消散）
        float backRatio = clamp01((theta - (float) (Math.PI * 0.42)) / (float) (Math.PI * 0.58));
        float effLen = H * (1f - 0.85f * backRatio);
        float ds = effLen / SEGMENTS;

        float droopEnv = (float) Math.sin(clamp01(t / 0.85f) * Math.PI);
        final float bendDown = 0.46f;
        final float droopBow = 1.65f;
        final float focalD = 40.0f;

        float curY = T;
        float curZ = 0f;
        lx[0] = L;
        ly[0] = T;
        rx[0] = R;
        ry[0] = T;
        phis[0] = theta;

        for (int i = 1; i <= SEGMENTS; i++) {
            float s = (float) i / SEGMENTS;
            float phi;
            if (theta < Math.PI * 0.68) {
                phi = Math.max(0.02f, theta - bendDown * droopEnv * (float) Math.pow(s, 1.25));
            } else {
                phi = Math.min((float) (Math.PI * 1.12), theta + bendDown * 0.45f * (1f - blurP) * s);
            }
            curY += ds * (float) Math.cos(phi);
            curZ += ds * (float) Math.sin(phi) * 0.40f;

            float k = focalD / (focalD - curZ);
            float py = T + (curY - T) * k;
            lx[i] = 12f + (L - 12f) * k;
            rx[i] = 12f + (R - 12f) * k;
            ly[i] = py;
            ry[i] = py;
            phis[i] = phi;
        }

        float tipLx = lx[SEGMENTS], tipLy = ly[SEGMENTS];
        float tipRx = rx[SEGMENTS], tipRy = ry[SEGMENTS];
        float downArc = droopBow * sinT;

        sheetPath.reset();
        sheetPath.moveTo(lx[0], ly[0]);
        for (int i = 1; i <= SEGMENTS; i++) {
            sheetPath.lineTo(lx[i], ly[i]);
        }
        sheetPath.quadTo(
                (tipLx + tipRx) * 0.5f,
                (tipLy + tipRy) * 0.5f + downArc,
                tipRx,
                tipRy
        );
        for (int i = SEGMENTS - 1; i >= 0; i--) {
            sheetPath.lineTo(rx[i], ry[i]);
        }
        sheetPath.close();

        // 2. 绘制底座「今天」页面：前半程通过 clipOut 裁去被旧页遮住的区域，绝不透叠打架
        c.save();
        if (cosT >= 0f) {
            clipOut(c, sheetPath);
        }
        drawCalendarBase(c, L, R, T, B, H_BAR, true);

        // 掀页下沿投在底座新页上的柔和移动阴影
        float lowestY = Math.max(tipLy, tipRy) + downArc * 0.6f;
        if (cosT > -0.10f && lowestY > T + 0.5f && fadeAlpha > 0.05f) {
            float shBot = Math.min(B - 0.5f, lowestY + 1.8f * sinT);
            if (shBot > T + 0.5f) {
                fillPaint.setAlpha(alphaOf(0.15f * sinT * fadeAlpha));
                rf.set(L + 0.6f, T + 0.6f, R - 0.6f, shBot);
                c.drawRect(rf, fillPaint);
            }
        }
        c.restore();

        // 3. 绘制「与今日同样式的昨日完整页」下弯翻起，并在越过顶环后柔和虚化
        if (fadeAlpha > 0.02f) {
            // 翻过顶环后的外扩柔光虚化边
            if (blurP > 0.06f) {
                strokePaint.setAlpha(alphaOf(fadeAlpha * 0.16f * blurP));
                strokePaint.setStrokeWidth(2.6f + blurP * 2.2f);
                c.drawPath(sheetPath, strokePaint);
            }

            // 纸面弯折受光淡底色
            float bodyAlpha = cosT >= 0f
                    ? (0.04f + 0.14f * sinT)
                    : (0.18f * fadeAlpha);
            fillPaint.setAlpha(alphaOf(fadeAlpha * bodyAlpha));
            c.drawPath(sheetPath, fillPaint);

            // 前半程：与静止今天页完全一致的页面样式（同顶栏色带 + 同横分隔线 + 同字号昨日日期）
            float midCos = (float) Math.cos(phis[SEGMENTS / 2]);
            if (midCos > 0.14f && blurP < 0.35f) {
                c.save();
                c.clipPath(sheetPath);

                // 同款顶栏色带（贴合前 2 段弯曲曲线）
                headerPath.reset();
                headerPath.moveTo(lx[0], ly[0]);
                headerPath.lineTo(lx[1], ly[1]);
                headerPath.lineTo(lx[2], ly[2]);
                headerPath.lineTo(rx[2], ry[2]);
                headerPath.lineTo(rx[1], ry[1]);
                headerPath.lineTo(rx[0], ry[0]);
                headerPath.close();
                fillPaint.setAlpha(alphaOf(fadeAlpha * 0.22f * clamp01(midCos * 1.35f)));
                c.drawPath(headerPath, fillPaint);

                // 同款顶栏横分隔线（随纸页一同翻起）
                strokePaint.setAlpha(alphaOf(fadeAlpha * clamp01(midCos * 1.4f)));
                strokePaint.setStrokeWidth(1.65f);
                c.drawLine(lx[2], ly[2], rx[2], ry[2], strokePaint);

                // 昨日日期（同字号同居中位置，随纸面自然弯曲压扁）
                float cx = (lx[5] + rx[5]) * 0.5f;
                float cy = (ly[5] + ry[5]) * 0.5f + downArc * 0.35f;
                float scaleX = (rx[5] - lx[5]) / (R - L);
                c.translate(cx, cy);
                c.scale(scaleX, midCos);
                textPaint.setAlpha(alphaOf(fadeAlpha * clamp01((midCos - 0.14f) / 0.45f)));
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                float baseY = -(fm.ascent + fm.descent) * 0.5f;
                c.drawText(yestLabel, 0f, baseY, textPaint);

                c.restore();
            }

            // 外边线：起手与静止外框 1.8px 齐平，翻过顶环柔和变细虚化
            strokePaint.setAlpha(alphaOf(fadeAlpha * (1f - 0.35f * blurP)));
            strokePaint.setStrokeWidth(1.8f - 0.65f * blurP);
            c.drawPath(sheetPath, strokePaint);
        }

        // 4. 顶部三枚线圈永远在最上层，纸页穿环翻过
        drawCalendarCoils(c, T);
    }

    private void drawCalendarBase(Canvas c, float L, float R, float T, float B,
                                  float H_BAR, boolean isSelected) {
        // 底部淡厚纸叠边（真实台历厚度）
        strokePaint.setAlpha(alphaOf(0.30f));
        strokePaint.setStrokeWidth(1.15f);
        c.drawLine(L + 1.8f, B + 1.35f, R - 1.8f, B + 1.35f, strokePaint);

        // 顶栏柔和色带（顶圆底平贴合分隔线）
        if (isSelected) {
            c.save();
            c.clipRect(L, T, R, H_BAR);
            fillPaint.setAlpha(alphaOf(0.22f));
            rf.set(L, T, R, B);
            c.drawRoundRect(rf, 2.1f, 2.1f, fillPaint);
            c.restore();
        }

        // 外框 + 顶栏分隔线
        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.8f);
        rf.set(L, T, R, B);
        c.drawRoundRect(rf, 2.1f, 2.1f, strokePaint);
        c.drawLine(L, H_BAR, R, H_BAR, strokePaint);

        // 当天实时日期数字
        textPaint.setAlpha(baseAlpha);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float centerY = H_BAR + (B - H_BAR) * 0.52f;
        float baseY = centerY - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(dayLabel, 12f, baseY, textPaint);
    }

    private void drawCalendarCoils(Canvas c, float T) {
        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.8f);
        c.drawLine(7.5f, T - 1.8f, 7.5f, T + 1.45f, strokePaint);
        c.drawLine(12.0f, T - 1.8f, 12.0f, T + 1.45f, strokePaint);
        c.drawLine(16.5f, T - 1.8f, 16.5f, T + 1.45f, strokePaint);
    }

    @SuppressWarnings("deprecation")
    private static void clipOut(Canvas c, Path path) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            c.clipOutPath(path);
        } else {
            c.clipPath(path, Region.Op.DIFFERENCE);
        }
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

    private static float easeInOutSine(float t) {
        return -(float) (Math.cos(Math.PI * clamp01(t)) - 1.0) * 0.5f;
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
