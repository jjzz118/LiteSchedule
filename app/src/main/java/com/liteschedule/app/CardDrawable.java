package com.liteschedule.app;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 卡片背景：圆角底 + 左侧竖色条，或者左上角一团课程色柔光。
 *
 * 用 Drawable 画，避免在 wrap_content 容器里放 MATCH_PARENT 高度的子 View 导致塌陷。
 * 2.32.15 起主卡片改用柔光（bar 传 0、glow 传 true）；课程条整个换成时间块，不再用色条。
 */
public class CardDrawable extends Drawable {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private final int fill;
    private final int accent;
    private final float radius;
    private final float barW;
    private final boolean glow;

    public CardDrawable(int fill, int accent, float radiusDp, float barDp) {
        this(fill, accent, radiusDp, barDp, false);
    }

    public CardDrawable(int fill, int accent, float radiusDp, float barDp, boolean glow) {
        this.fill = fill;
        this.accent = accent;
        this.radius = Ui.dp(radiusDp);
        this.barW = Ui.dp(barDp);
        this.glow = glow;
    }

    @Override
    public void draw(Canvas c) {
        r.set(getBounds());
        p.setColor(fill);
        c.drawRoundRect(r, radius, radius, p);
        if (glow) {
            // 左上角一团课程色的径向渐变：从 22% 不透明度淡到全透明
            float rad = Math.max(r.width(), r.height()) * 0.62f;
            gp.setShader(new RadialGradient(
                    r.left + rad * 0.22f, r.top + rad * 0.08f, rad,
                    new int[]{withAlpha(accent, 0.22f), withAlpha(accent, 0f)},
                    null, Shader.TileMode.CLAMP));
            path.reset();
            path.addRoundRect(r, radius, radius, Path.Direction.CW);
            c.save();
            c.clipPath(path);
            c.drawRect(r, gp);
            c.restore();

            // 微妙的 1dp 内描边：深色模式下让卡片轮廓更有玻璃质感
            float sw = Math.max(1f, Ui.density * 0.9f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(Theme.c("#12000000", "#22FFFFFF"));
            r.inset(sw * 0.5f, sw * 0.5f);
            c.drawRoundRect(r, Math.max(0f, radius - sw * 0.5f), Math.max(0f, radius - sw * 0.5f), p);
            p.setStyle(Paint.Style.FILL);
        } else if (barW > 0f) {
            path.reset();
            path.addRoundRect(r, radius, radius, Path.Direction.CW);
            c.save();
            c.clipPath(path);
            p.setColor(accent);
            c.drawRect(r.left, r.top, r.left + barW, r.bottom, p);
            c.restore();
        }
    }

    private static int withAlpha(int col, float a) {
        return Color.argb(Math.round(255 * a), Color.red(col), Color.green(col), Color.blue(col));
    }

    @Override
    public void setAlpha(int alpha) {
        p.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        p.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
