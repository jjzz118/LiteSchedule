package com.liteschedule.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

/**
 * 桌面卡片高清 Canvas 图形渲染器（专为 RemoteViews ImageView 设计，体积压在 80KB 内零 Binder 风险）：
 * 1. 方案 4（时间轨）：08:00–20:00 今日彩色课程节奏轨道 + 当前时刻发光竖标
 * 2. 方案 5（圆环）：瑞士极简抗锯齿细进度 / 倒计时圆环 + 居中数字
 */
public class WidgetGraphics {

    /** 渲染今日 08:00–20:00 视觉时间轨 Bitmap（约 540×34 px，~73 KB） */
    public static Bitmap drawTimeline(Context c, Widget.State st, boolean dark, int widthDp) {
        float scale = Math.min(2.0f, Math.max(1.5f, c.getResources().getDisplayMetrics().density * 0.72f));
        int wDp = Math.max(200, Math.min(340, widthDp));
        int hDp = 18;
        int w = Math.round(wDp * scale);
        int h = Math.round(hDp * scale);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float padX = 2f * scale;
        float barH = 9.5f * scale;
        float top = (h - barH) / 2f;
        float bot = top + barH;
        float rad = barH / 2f;
        float trackW = w - padX * 2f;

        // 1. 轨道底色
        p.setColor(dark ? 0x1AFFFFFF : 0xFFECEFF4);
        cv.drawRoundRect(new RectF(padX, top, w - padX, bot), rad, rad, p);

        // 2. 自动适配起止时间窗（默认 08:00–20:00，晚课自动延伸到 22:00）
        int minStart = 8 * 60;
        int maxEnd = 20 * 60;
        if (st != null && st.daySegs != null) {
            for (int i = 0; i < st.daySegs.size(); i++) {
                Widget.DaySeg seg = st.daySegs.get(i);
                if (seg.startMin < minStart) minStart = Math.max(6 * 60, (seg.startMin / 60) * 60);
                if (seg.endMin > maxEnd) maxEnd = Math.min(23 * 60, ((seg.endMin + 59) / 60) * 60);
            }
        }
        float span = Math.max(60f, maxEnd - minStart);

        // 3. 课程彩色圆角片段
        if (st != null && st.daySegs != null) {
            for (int i = 0; i < st.daySegs.size(); i++) {
                Widget.DaySeg seg = st.daySegs.get(i);
                float f0 = Math.max(0f, Math.min(1f, (seg.startMin - minStart) / span));
                float f1 = Math.max(f0, Math.min(1f, (seg.endMin - minStart) / span));
                float x0 = padX + f0 * trackW;
                float x1 = padX + f1 * trackW;
                if (x1 - x0 < barH) x1 = Math.min(w - padX, x0 + barH);

                int base;
                try {
                    base = Color.parseColor(seg.color);
                } catch (Throwable t) {
                    base = 0xFF3B6FE0;
                }
                int col = seg.live ? (dark ? 0xFFFF7A7D : 0xFFD33A3A) : Theme.course(base);
                int alpha = seg.ended ? (dark ? 90 : 85) : 235;
                p.setColor(Color.argb(alpha, Color.red(col), Color.green(col), Color.blue(col)));
                cv.drawRoundRect(new RectF(x0, top, x1, bot), rad, rad, p);
            }
        }

        // 4. 当前时刻竖标（仅在时间窗附近显示）
        if (st != null && st.nowMin >= minStart - 30 && st.nowMin <= maxEnd + 30) {
            float fn = Math.max(0f, Math.min(1f, (st.nowMin - minStart) / span));
            float nx = padX + fn * trackW;
            float pinW = 2.6f * scale;
            float haloW = 5.6f * scale;
            float pinTop = 1.5f * scale;
            float pinBot = h - 1.5f * scale;

            p.setColor(dark ? 0xFF181B22 : 0xFFFFFFFF);
            cv.drawRoundRect(new RectF(nx - haloW / 2f, pinTop - 1f * scale,
                    nx + haloW / 2f, pinBot + 1f * scale), haloW / 2f, haloW / 2f, p);

            p.setColor(dark ? 0xFFFFFFFF : 0xFF14161A);
            cv.drawRoundRect(new RectF(nx - pinW / 2f, pinTop, nx + pinW / 2f, pinBot),
                    pinW / 2f, pinW / 2f, p);
        }
        return bmp;
    }

    /** 渲染瑞士极简圆环 Bitmap（4×2 约 140×140 px，4×1 约 100×100 px） */
    public static Bitmap drawRing(Context c, Widget.State st, boolean dark, int sizeDp, boolean compact) {
        float scale = Math.min(2.2f, Math.max(1.6f, c.getResources().getDisplayMetrics().density * 0.78f));
        int sz = Math.round(sizeDp * scale);
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);

        float stroke = (compact ? 3.8f : 4.6f) * scale;
        float pad = stroke / 2f + 1.5f * scale;
        RectF oval = new RectF(pad, pad, sz - pad, sz - pad);

        Paint rp = new Paint(Paint.ANTI_ALIAS_FLAG);
        rp.setStyle(Paint.Style.STROKE);
        rp.setStrokeWidth(stroke);
        rp.setStrokeCap(Paint.Cap.ROUND);

        // 底环
        rp.setColor(dark ? 0x1CFFFFFF : 0xFFECEFF4);
        cv.drawArc(oval, 0f, 360f, false, rp);

        // 进度/倒计时弧
        boolean showArc = st != null && (st.live || st.rush) && st.pct > 0;
        if (showArc) {
            int arcCol = st.live
                    ? (dark ? 0xFFFF8A8A : 0xFFD33A3A)
                    : Theme.accent();
            rp.setColor(arcCol);
            float sweep = Math.max(12f, Math.min(360f, st.pct * 3.6f));
            cv.drawArc(oval, -90f, sweep, false, rp);
        }

        // 中心文字
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setTextAlign(Paint.Align.CENTER);
        float cx = sz / 2f;

        if (compact) {
            String main = (st != null && st.ringCompact.length() > 0) ? st.ringCompact : "休";
            float sp = main.length() >= 5 ? 10.5f : (main.length() >= 3 ? 12f : 13.5f);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            tp.setTextSize(sp * scale);
            tp.setColor(dark ? 0xFFF2F4F7 : 0xFF14161A);
            Paint.FontMetrics fm = tp.getFontMetrics();
            float cy = sz / 2f - (fm.ascent + fm.descent) / 2f;
            cv.drawText(main, cx, cy, tp);
        } else {
            String main = (st != null && st.ringMain.length() > 0) ? st.ringMain : "0";
            String sub = (st != null && st.ringSub.length() > 0) ? st.ringSub : "";
            float mainSp = main.length() >= 5 ? 12.5f : (main.length() >= 3 ? 14.5f : 17.5f);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            tp.setTextSize(mainSp * scale);
            tp.setColor(dark ? 0xFFF2F4F7 : 0xFF14161A);
            Paint.FontMetrics fm1 = tp.getFontMetrics();
            float h1 = fm1.descent - fm1.ascent;

            Paint sp2 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            sp2.setTextAlign(Paint.Align.CENTER);
            sp2.setTextSize(8.8f * scale);
            sp2.setColor(dark ? 0xFF7A8392 : 0xFF949BA6);
            Paint.FontMetrics fm2 = sp2.getFontMetrics();
            float h2 = sub.length() > 0 ? (fm2.descent - fm2.ascent) : 0f;

            float gap = sub.length() > 0 ? 1.5f * scale : 0f;
            float totalH = h1 + gap + h2;
            float topY = (sz - totalH) / 2f;
            cv.drawText(main, cx, topY - fm1.ascent, tp);
            if (sub.length() > 0) {
                cv.drawText(sub, cx, topY + h1 + gap - fm2.ascent, sp2);
            }
        }
        return bmp;
    }
}
