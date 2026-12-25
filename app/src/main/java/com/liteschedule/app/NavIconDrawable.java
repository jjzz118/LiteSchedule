package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.animation.LinearInterpolator;

import java.util.Calendar;

/**
 * 底部导航栏语义微动效图标（纯 Canvas 自绘，零第三方依赖）：
 * - 「今日」（TYPE_TODAY）：三线圈台历，翻起与今日同样式的昨日完整页，带圆角无缝起手、
 *   柔和渐变落影、向下柔弯掀离，贴环低幅（~2px）翻过并柔和虚化消散，自下而上露出今日日期；
 * - 「周课表」（TYPE_WEEK）：宽屏 2×3 疏朗周表，高亮课块起跳蓄力 → 空中微拉长倾斜 →
 *   中下格果冻压扁（外框微震、留痕平滑绽开）→ 右上阻尼回弹落定。
 *
 * 与 ImageView.setColorFilter / Fx.navTint 完全兼容：绘制基色取不透明纯黑，
 * 通过 clipOutPath 与 LinearGradient 实现无底色依赖的真实遮挡与柔影，适配浅色、深色与壁纸取色。
 */
public class NavIconDrawable extends Drawable {

    public static final int TYPE_TODAY = 0;
    public static final int TYPE_WEEK = 1;

    private static final int SEGMENTS = 8;

    private final int type;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
    private final LinearGradient shadowGrad = new LinearGradient(
            0f, 0f, 0f, 1f, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
    private final Matrix shadowMat = new Matrix();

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

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setShader(shadowGrad);

        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(0xFF000000);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextSize(8.2f);

        refreshDayLabel();
    }

    private boolean refreshDayLabel() {
        if (type != TYPE_TODAY) return false;
        Calendar cal = Calendar.getInstance();
        String newDay = String.valueOf(cal.get(Calendar.DAY_OF_MONTH));
        cal.add(Calendar.DAY_OF_MONTH, -1);
        String newYest = String.valueOf(cal.get(Calendar.DAY_OF_MONTH));
        boolean changed = !newDay.equals(dayLabel) || !newYest.equals(yestLabel);
        dayLabel = newDay;
        yestLabel = newYest;
        return changed;
    }

    /** 前台恢复或跨零点时同步最新日期，日期变化才重绘 */
    public void refreshDate() {
        if (refreshDayLabel()) invalidateSelf();
    }

    /** 设置选中态；animate=true 时立即播放对应语义动效 */
    public void setSelectedState(boolean on, boolean animate) {
        setSelectedState(on, animate, 0L);
    }

    /** 设置选中态；支持延后 delayMs 起播，与底栏胶囊滑行到位节拍对齐 */
    public void setSelectedState(boolean on, boolean animate, long delayMs) {
        selected = on;
        refreshDayLabel();
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (on && animate) {
            play(delayMs);
        } else {
            progress = 1f;
            invalidateSelf();
        }
    }

    /** 立即播放一次选中语义动画 */
    public void play() {
        play(0L);
    }

    /** 播放一次选中语义动画（遵循系统关闭动画开关，避免停在半程） */
    public void play(long delayMs) {
        selected = true;
        refreshDayLabel();
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) {
            progress = 1f;
            invalidateSelf();
            return;
        }
        progress = 0f;
        invalidateSelf();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(type == TYPE_TODAY ? 540L : 560L);
        if (delayMs > 0L) anim.setStartDelay(delayMs);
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
     * 「今日」三线圈台历翻页：
     * - 整体重心上移与周课表齐平（y: 5.6..19.4）；
     * - 翻起纸页带柔和圆角衔接 + 平滑线性渐变投影；
     * - 完整同款昨日页向下柔弯掀离，贴环低幅（~2px）翻过虚化并露出今日日期。
     */
    private void drawToday(Canvas c) {
        final float L = 4.2f, R = 19.8f, T = 5.6f, B = 19.4f;
        final float H = B - T;
        final float H_BAR = T + 3.4f;

        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        if (!playing) {
            drawCalendarBase(c, L, R, T, B, H_BAR, selected);
            drawCalendarCoils(c, T);
            return;
        }

        // 1. 计算克制的 8 段向下弯曲 3D 纸面（低顶贴环 ~2px）
        float u = easeInOutSine(t);
        float theta = (float) (u * Math.PI);
        float sinT = (float) Math.sin(theta);
        float cosT = (float) Math.cos(theta);

        float blurP = clamp01((t - 0.46f) / 0.54f);
        float fadeAlpha = 1f - (float) Math.pow(blurP, 1.35f);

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

        // 起手与底角保留柔和圆角衔接（t=0 时完全贴合圆角底座 r=2.1，零尖角跳变）
        float topR = 2.0f * clamp01(Math.abs(cosT) * 1.6f);
        float botR = 1.8f * clamp01(Math.abs(cosT) * 1.4f);
        float dir = (tipLy >= ly[0]) ? 1f : -1f;

        sheetPath.reset();
        sheetPath.moveTo(lx[0] + topR, ly[0]);
        sheetPath.lineTo(rx[0] - topR, ry[0]);
        sheetPath.quadTo(rx[0], ry[0], rx[1], ry[1]);
        for (int i = 2; i < SEGMENTS; i++) {
            sheetPath.lineTo(rx[i], ry[i]);
        }
        sheetPath.quadTo(tipRx, tipRy, tipRx - botR, tipRy + downArc * 0.25f * dir);
        sheetPath.quadTo(
                (tipLx + tipRx) * 0.5f,
                (tipLy + tipRy) * 0.5f + downArc,
                tipLx + botR,
                tipLy + downArc * 0.25f * dir
        );
        sheetPath.quadTo(tipLx, tipLy, lx[SEGMENTS - 1], ly[SEGMENTS - 1]);
        for (int i = SEGMENTS - 2; i >= 1; i--) {
            sheetPath.lineTo(lx[i], ly[i]);
        }
        sheetPath.quadTo(lx[0], ly[0], lx[0] + topR, ly[0]);
        sheetPath.close();

        // 2. 绘制底座「今天」页面：前半程通过 clipOut 裁去被旧页遮住的区域，绝不透叠打架
        c.save();
        if (cosT >= 0f) {
            clipOut(c, sheetPath);
        }
        drawCalendarBase(c, L, R, T, B, H_BAR, true);

        // 掀页下沿投在底座新页上的平滑线性渐变软影（零硬切边）
        float lowestY = Math.max(tipLy, tipRy) + downArc * 0.6f;
        if (cosT > -0.10f && lowestY > T + 0.5f && fadeAlpha > 0.05f) {
            float shTop = Math.max(T + 0.5f, lowestY - 2.2f);
            float shBot = Math.min(B - 0.5f, lowestY + 2.6f * sinT);
            float shSpan = shBot - shTop;
            if (shSpan > 0.2f) {
                shadowMat.reset();
                shadowMat.setScale(1f, shSpan);
                shadowMat.postTranslate(0f, shTop);
                shadowGrad.setLocalMatrix(shadowMat);
                shadowPaint.setAlpha(alphaOf(0.22f * sinT * fadeAlpha));
                rf.set(L + 0.6f, shTop, R - 0.6f, shBot);
                c.drawRect(rf, shadowPaint);
            }
        }
        c.restore();

        // 3. 绘制「与今日同样式的昨日完整页」下弯翻起，并在越过顶环后柔和虚化
        if (fadeAlpha > 0.02f) {
            if (blurP > 0.06f) {
                strokePaint.setAlpha(alphaOf(fadeAlpha * 0.16f * blurP));
                strokePaint.setStrokeWidth(2.6f + blurP * 2.2f);
                c.drawPath(sheetPath, strokePaint);
            }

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

                strokePaint.setAlpha(alphaOf(fadeAlpha * clamp01(midCos * 1.4f)));
                strokePaint.setStrokeWidth(1.65f);
                c.drawLine(lx[2], ly[2], rx[2], ry[2], strokePaint);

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

            strokePaint.setAlpha(alphaOf(fadeAlpha * (1f - 0.35f * blurP)));
            strokePaint.setStrokeWidth(1.8f - 0.65f * blurP);
            c.drawPath(sheetPath, strokePaint);
        }

        // 4. 顶部三枚线圈永远在最上层，纸页穿环翻过
        drawCalendarCoils(c, T);
    }

    private void drawCalendarBase(Canvas c, float L, float R, float T, float B,
                                  float H_BAR, boolean isSelected) {
        strokePaint.setAlpha(alphaOf(0.30f));
        strokePaint.setStrokeWidth(1.15f);
        c.drawLine(L + 1.8f, B + 1.35f, R - 1.8f, B + 1.35f, strokePaint);

        if (isSelected) {
            c.save();
            c.clipRect(L, T, R, H_BAR);
            fillPaint.setAlpha(alphaOf(0.22f));
            rf.set(L, T, R, B);
            c.drawRoundRect(rf, 2.1f, 2.1f, fillPaint);
            c.restore();
        }

        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.8f);
        rf.set(L, T, R, B);
        c.drawRoundRect(rf, 2.1f, 2.1f, strokePaint);
        c.drawLine(L, H_BAR, R, H_BAR, strokePaint);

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

    /**
     * 「周课表」宽屏 2×3 疏朗周表（光学对齐 + 果冻弹跳）：
     * - 尺寸微收（3.0..21.0, 5.5..18.9）与今日重心齐平；
     * - 起跳蓄力压扁 → 空中拉长微倾 → 中下踩踏压扁（外框微震、留痕平滑绽开）→ 右上果冻回弹落定。
     */
    private void drawWeek(Canvas c) {
        final float L = 3.0f, R = 21.0f, T = 5.5f, B = 18.9f;
        final float colW = (R - L) / 3f;
        final float rowH = (B - T) / 2f;

        float t = selected ? progress : 1f;
        boolean playing = selected && t < 0.999f;

        // 两次落地瞬间外框极轻微弹性微震（增强物理反馈）
        float frameDy = 0f;
        float frameScY = 1f;
        if (playing) {
            if (t > 0.39f && t < 0.56f) {
                float s = (float) Math.sin(((t - 0.39f) / 0.17f) * Math.PI);
                frameDy = 0.45f * s;
                frameScY = 1f - 0.025f * s;
            } else if (t > 0.80f) {
                float s = (float) Math.sin(((t - 0.80f) / 0.20f) * Math.PI);
                frameDy = -0.30f * s;
                frameScY = 1f + 0.022f * s;
            }
        }

        float midY = (T + B) * 0.5f;
        c.save();
        c.translate(12f, midY + frameDy);
        c.scale(1f, frameScY);
        c.translate(-12f, -midY);

        strokePaint.setAlpha(baseAlpha);
        strokePaint.setStrokeWidth(1.85f);
        rf.set(L, T, R, B);
        c.drawRoundRect(rf, 2.4f, 2.4f, strokePaint);

        strokePaint.setAlpha(alphaOf(0.45f));
        strokePaint.setStrokeWidth(1.35f);
        c.drawLine(L + colW, T, L + colW, B, strokePaint);
        c.drawLine(L + colW * 2f, T, L + colW * 2f, B, strokePaint);
        c.drawLine(L, T + rowH, R, T + rowH, strokePaint);

        float p0x = L + colW * 0.5f, p0y = T + rowH * 0.5f;
        float p1x = L + colW * 1.5f, p1y = T + rowH * 1.5f;
        float p2x = L + colW * 2.5f, p2y = T + rowH * 0.5f;

        if (!selected) {
            fillPaint.setAlpha(alphaOf(0.42f));
            rf.set(p0x - 1.8f, p0y - 1.8f, p0x + 1.8f, p0y + 1.8f);
            c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
            c.restore();
            return;
        }

        float hx = p2x, hy = p2y;
        float scX = 1f, scY = 1f, rotDeg = 0f;
        float trail0 = 1f, trail1 = 1f;

        if (playing) {
            if (t < 0.10f) {
                float u = t / 0.10f;
                float s = (float) Math.sin(u * Math.PI);
                hx = p0x;
                hy = p0y + 0.35f * s;
                scX = 1f + 0.16f * s;
                scY = 1f - 0.16f * s;
                trail0 = 0.2f + 0.8f * u;
                trail1 = 0f;
            } else if (t < 0.44f) {
                float u = easeInOutCubic((t - 0.10f) / 0.34f);
                float arc = (float) Math.sin(u * Math.PI);
                hx = p0x + (p1x - p0x) * u;
                hy = p0y + (p1y - p0y) * u - arc * 2.4f;
                scX = 1f - 0.12f * arc;
                scY = 1f + 0.18f * arc;
                rotDeg = 10f * (float) Math.cos(u * Math.PI);
                trail0 = 1f;
                trail1 = 0f;
            } else if (t < 0.54f) {
                float u = (t - 0.44f) / 0.10f;
                float s = (float) Math.sin(u * Math.PI);
                hx = p1x;
                hy = p1y + 0.45f * s;
                scX = 1f + 0.22f * s;
                scY = 1f - 0.22f * s;
                trail0 = 1f;
                trail1 = easeOutCubic(u);
            } else if (t < 0.84f) {
                float u = easeInOutCubic((t - 0.54f) / 0.30f);
                float arc = (float) Math.sin(u * Math.PI);
                hx = p1x + (p2x - p1x) * u;
                hy = p1y + (p2y - p1y) * u - arc * 2.7f;
                scX = 1f - 0.12f * arc;
                scY = 1f + 0.18f * arc;
                rotDeg = -11f * (float) Math.cos(u * Math.PI);
                trail0 = 1f;
                trail1 = 1f;
            } else {
                float u = (t - 0.84f) / 0.16f;
                float wave = (float) Math.sin(u * Math.PI * 2.0) * (1f - u);
                hx = p2x;
                hy = p2y + 0.30f * Math.max(0f, wave);
                scX = 1f + 0.20f * wave;
                scY = 1f - 0.20f * wave;
                trail0 = 1f;
                trail1 = 1f;
            }
        }

        // 途经格浅底留痕平滑淡入放大（不再瞬间硬闪）
        if (trail0 > 0.02f) {
            float h0 = 1.9f * (0.72f + 0.28f * trail0);
            fillPaint.setAlpha(alphaOf(0.25f * trail0));
            rf.set(p0x - h0, p0y - h0, p0x + h0, p0y + h0);
            c.drawRoundRect(rf, 0.95f, 0.95f, fillPaint);
        }
        if (trail1 > 0.02f) {
            float h1 = 1.9f * (0.65f + 0.35f * overshoot(trail1, 1.6f));
            fillPaint.setAlpha(alphaOf(0.25f * trail1));
            rf.set(p1x - h1, p1y - h1, p1x + h1, p1y + h1);
            c.drawRoundRect(rf, 0.95f, 0.95f, fillPaint);
        }

        // 主高亮果冻跳动课块
        c.save();
        c.translate(hx, hy);
        c.rotate(rotDeg);
        c.scale(scX, scY);
        fillPaint.setAlpha(baseAlpha);
        final float half = 1.95f;
        rf.set(-half, -half, half, half);
        c.drawRoundRect(rf, 1.0f, 1.0f, fillPaint);
        c.restore();

        c.restore();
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

    private static float easeOutCubic(float t) {
        float u = 1f - clamp01(t);
        return 1f - u * u * u;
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
        shadowPaint.setColorFilter(cf);
        textPaint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
