package com.liteschedule.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 轻量 UI 工具：全部界面用代码搭，不依赖 AppCompat / Compose。 */
public class Ui {

    public static float density = 3f;

    public static int dp(float v) {
        return Math.round(v * density);
    }

    public static GradientDrawable bg(int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        return d;
    }

    public static GradientDrawable bg(int fill, float radius, float strokeW, int strokeColor) {
        GradientDrawable d = bg(fill, radius);
        d.setStroke(Math.max(1, dp(strokeW)), strokeColor);
        return d;
    }

    public static GradientDrawable bgRadii(int fill, float tl, float tr, float br, float bl) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadii(new float[]{dp(tl), dp(tl), dp(tr), dp(tr), dp(br), dp(br), dp(bl), dp(bl)});
        return d;
    }

    public static TextView tv(Context c, String s, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return l;
    }

    /** 横向容器，宽度撑满父级 */
    public static LinearLayout rowFull(Context c) {
        LinearLayout l = row(c);
        l.setLayoutParams(full());
        return l;
    }

    /** 纵向容器，宽度撑满父级 */
    public static LinearLayout colFull(Context c) {
        LinearLayout l = col(c);
        l.setLayoutParams(full());
        return l;
    }

    public static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    public static View space(Context c, int h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(h)));
        return v;
    }

    public static View hline(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density)));
        v.setLayoutParams(lp);
        return v;
    }

    public static int alpha(String hex, int a) {
        int col = Color.parseColor(hex);
        return Color.argb(a, Color.red(col), Color.green(col), Color.blue(col));
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    /** 给 View 一个圆角轮廓，让 elevation 阴影按圆角裁切 */
    public static void shadow(View v, final float radiusDp) {
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
        v.setClipToOutline(false);
    }
}
