package com.liteschedule.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

/**
 * 浅色 / 深色两套取值。
 *
 * 用法：先在 Activity.onCreate 里 Theme.init(this)，之后一律从这里取色。
 * 浅色值就是以前写死在代码里的那套，所以白天看起来和原来完全一样。
 *
 * 三档主题存在 SharedPreferences("kcb") 的 themeMode 里：
 * 0 跟随系统（默认，等价于以前的行为）／1 始终浅色／2 始终深色。
 * 存在 Store 用的同一个偏好文件里，所以「清除全部数据」会连它一起清掉。
 */
public class Theme {

    public static final int MODE_SYSTEM = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_DARK = 2;

    private static final String PREF = "kcb";
    private static final String KEY = "themeMode";

    private static boolean dark = false;
    private static int mode = MODE_SYSTEM;

    public static void init(Context c) {
        mode = readMode(c);
        dark = (mode == MODE_LIGHT) ? false
                : (mode == MODE_DARK) ? true
                : systemDark(c);
    }

    /** 用户选的档位：0 跟随系统 / 1 浅色 / 2 深色 */
    public static int mode() {
        return mode;
    }

    /** 存下来并立刻生效；界面由调用方重建 */
    public static void setMode(Context c, int m) {
        mode = m;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putInt(KEY, m).apply();
        dark = (m == MODE_LIGHT) ? false
                : (m == MODE_DARK) ? true
                : systemDark(c);
    }

    private static int readMode(Context c) {
        int m = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY, MODE_SYSTEM);
        return (m == MODE_LIGHT || m == MODE_DARK) ? m : MODE_SYSTEM;
    }

    private static boolean systemDark(Context c) {
        int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES;
    }

    public static boolean dark() {
        return dark;
    }

    /** 浅色取 light，深色取 darkHex */
    public static int c(String light, String darkHex) {
        return Color.parseColor(dark ? darkHex : light);
    }

    /* ---------- 基础几档 ---------- */

    public static int bg() {
        return c("#F5F6F8", "#0E1013");
    }

    public static int card() {
        return dark ? Color.parseColor("#1A1D22") : Color.WHITE;
    }

    public static int text() {
        return c("#14161A", "#F2F4F7");
    }

    public static int text2() {
        return c("#6B7280", "#9AA0A8");
    }

    public static int text3() {
        return c("#9AA0A8", "#78808A");
    }

    public static int line() {
        return c("#E8EAEE", "#252A31");
    }

    public static int accent() {
        return c("#3B6FE0", "#6E9BFF");
    }

    public static int danger() {
        return c("#D33A3A", "#FF8A8A");
    }

    /** 输入框 / 小按钮的底 */
    public static int fillSoft() {
        return c("#F5F6F8", "#22262D");
    }

    /** 分段条、分隔色块这种更浅一档的底 */
    public static int fill() {
        return c("#F2F4F7", "#252A31");
    }

    /** 某个颜色按比例变透明：课程色浅底（时间块、胶囊）统一走这里 */
    public static int soften(int color, float alpha) {
        return Color.argb(Math.round(255 * alpha),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    /**
     * 标签描边的不透明度。App 内和桌面卡片共用这一个值。
     *
     * 标签底下那张卡片的底色是会变的（左上角一团课程色柔光，蓝 / 绿 / 橙 / 紫都可能），
     * 描边如果用实色文字色，灰线压在彩色柔光上就是一道又黑又硬的框。
     * 压到四成不透明度之后，线还是文字同色，但只是一道很淡的轮廓。
     *
     * 桌面卡片那四个 wg_pill_line*.xml 的 stroke 颜色前缀必须和这个值一致：
     * 0.38 ≈ 0x61，所以浅灰是 #616E767F、深灰 #619AA0A8、红 #61C22F2F、亮红 #61FF8A8A。
     */
    public static final float PILL_LINE_ALPHA = 0.38f;

    /**
     * 课程色在深色底上会发闷，提亮一档。
     * 8 个内置色用固定映射，值和桌面卡片的 wg_card_d*.xml 严格一致；
     * 导入的自定义色没有对应底图，就按 HSV 自动提亮。
     */
    public static int course(int base) {
        if (!dark) return base;
        switch (base) {
            case 0xFF3B6FE0: return 0xFF6E9BFF;
            case 0xFFE07B39: return 0xFFFFA46B;
            case 0xFF2E9E6B: return 0xFF52C48F;
            case 0xFF9A5BD1: return 0xFFBC8AE8;
            case 0xFFD9484B: return 0xFFFF7B7E;
            case 0xFF2088B8: return 0xFF4FB6DE;
            case 0xFFC79A22: return 0xFFE8C158;
            case 0xFF6B7A8C: return 0xFF9AA8B8;
            default:
                float[] hsv = new float[3];
                Color.colorToHSV(base, hsv);
                hsv[1] = Math.max(0f, hsv[1] * 0.85f);
                hsv[2] = Math.min(1f, hsv[2] * 1.3f + 0.06f);
                return Color.HSVToColor(hsv);
        }
    }
}
