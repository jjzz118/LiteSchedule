package com.liteschedule.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * 一根圆角进度条。
 *
 * 2.32.15 起：轨道 7dp 渐变填充，末端带一个滑块圆点。
 * 圆点比轨道高出一圈，所以 View 自身高度要给到 13dp，内部自己把轨道居中。
 */
public class BarView extends View {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float progress = 0f;
    private int color = 0xFF3B6FE0;
    private int color2 = 0xFF3B6FE0;
    private int track = 0xFFEEF0F4;
    private int knobFill = Color.WHITE;

    public BarView(Context c) {
        super(c);
        track = Theme.c("#EEF0F4", "#2A2F37");
        knobFill = Theme.card();
    }

    public void set(float progress, int color) {
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.color = color;
        this.color2 = lighten(color);
        invalidate();
    }

    /** 末端色：沿用同一色相，把明度提一档，渐变才看得出来 */
    private static int lighten(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[2] = Math.min(1f, hsv[2] * 1.14f + 0.04f);
        hsv[1] = Math.max(0f, hsv[1] * 0.9f);
        return Color.HSVToColor(hsv);
    }

    @Override
    protected void onDraw(Canvas c) {
        int h = getHeight();
        int w = getWidth();
        if (h <= 0 || w <= 0) return;
        float th = Math.min(h, Ui.dp(7));          // 轨道实际厚度
        float top = (h - th) / 2f;
        float rad = th / 2f;

        p.setShader(null);
        p.setColor(track);
        r.set(0, top, w, top + th);
        c.drawRoundRect(r, rad, rad, p);

        if (progress <= 0f) return;
        float fw = Math.max(th, w * progress);
        gp.setShader(new LinearGradient(0, 0, fw, 0, color, color2, Shader.TileMode.CLAMP));
        r.set(0, top, fw, top + th);
        c.drawRoundRect(r, rad, rad, gp);

        // 滑块圆点：比轨道高出一圈，白底 + 课程色描边
        float kr = Ui.dp(6.5f);
        float cx = Math.min(fw, w - kr);
        float cy = h / 2f;
        p.setColor(color);
        c.drawCircle(cx, cy, kr, p);
        p.setColor(knobFill);
        c.drawCircle(cx, cy, kr - Ui.dp(3), p);
    }
}
