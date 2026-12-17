package com.liteschedule.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

import java.util.Calendar;

/**
 * 浅色 / 深色两套取值 + 5 套精选主题色 + Android 12+ 动态壁纸取色（Material You）+ 夜间自动护眼。
 *
 * 用法：先在 Activity.onCreate 里 Theme.init(this)，之后一律从这里取色。
 * 所有主题偏好统一存在 SharedPreferences("kcb")，清除全部数据时会一并复位。
 */
public class Theme {

    public static final int MODE_SYSTEM = 0;
    public static final int MODE_LIGHT = 1;
    public static final int MODE_DARK = 2;

    /** 下标 5 为 Android 12+ 系统壁纸动态取色（旧系统自动回退克莱因蓝） */
    public static final int ACCENT_DYNAMIC = 5;
    public static final String[] ACCENT_NAMES = {"克莱因蓝", "森林绿", "暖琥珀", "薰衣草紫", "极简石墨", "壁纸取色"};
    private static final String[] ACCENT_LIGHT = {"#3B6FE0", "#248A5E", "#C6721A", "#7B52C7", "#2A2F36", "#3B6FE0"};
    private static final String[] ACCENT_DARK  = {"#6E9BFF", "#4CC38A", "#F0A44B", "#AE87F5", "#DCE1EA", "#6E9BFF"};

    private static final String PREF = "kcb";
    private static final String KEY = "themeMode";
    private static final String KEY_ACCENT = "accentIndex";
    private static final String KEY_AUTO_NIGHT = "autoNightDark";

    private static boolean dark = false;
    private static int mode = MODE_SYSTEM;
    private static int accentIdx = 0;
    private static boolean autoNight = false;
    private static int dynamicLight = 0xFF3B6FE0;
    private static int dynamicDark = 0xFF6E9BFF;
    private static boolean hasDynamic = false;

    public static void init(Context c) {
        mode = readMode(c);
        accentIdx = readAccent(c);
        autoNight = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_NIGHT, false);
        loadDynamicAccent(c);
        dark = resolveDark(c);
    }

    private static void loadDynamicAccent(Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                dynamicLight = c.getResources().getColor(android.R.color.system_accent1_600, null);
                dynamicDark = c.getResources().getColor(android.R.color.system_accent1_200, null);
                hasDynamic = true;
                return;
            } catch (Throwable ignored) {
            }
        }
        hasDynamic = false;
        dynamicLight = 0xFF3B6FE0;
        dynamicDark = 0xFF6E9BFF;
    }

    public static boolean supportsDynamicColor() {
        return Build.VERSION.SDK_INT >= 31 && hasDynamic;
    }

    private static boolean resolveDark(Context c) {
        if (mode == MODE_LIGHT) return false;
        if (mode == MODE_DARK) return true;
        if (systemDark(c)) return true;
        if (autoNight) {
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            return hour >= 21 || hour < 7;
        }
        return false;
    }

    /** 用户选的档位：0 跟随系统 / 1 浅色 / 2 深色 */
    public static int mode() {
        return mode;
    }

    public static int accentIndex() {
        return accentIdx;
    }

    public static boolean autoNight() {
        return autoNight;
    }

    public static void setAutoNight(Context c, boolean on) {
        autoNight = on;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_NIGHT, on).apply();
        dark = resolveDark(c);
    }

    /** 存下来并立刻生效；界面由调用方重建 */
    public static void setMode(Context c, int m) {
        mode = m;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putInt(KEY, m).apply();
        dark = resolveDark(c);
    }

    public static void setAccent(Context c, int idx) {
        int clamped = Math.max(0, Math.min(ACCENT_LIGHT.length - 1, idx));
        accentIdx = clamped;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putInt(KEY_ACCENT, clamped).apply();
    }

    private static int readMode(Context c) {
        int m = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY, MODE_SYSTEM);
        return (m == MODE_LIGHT || m == MODE_DARK) ? m : MODE_SYSTEM;
    }

    private static int readAccent(Context c) {
        int a = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_ACCENT, 0);
        return (a >= 0 && a < ACCENT_LIGHT.length) ? a : 0;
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

    /* ---------- 基础几档（浅色清爽中性灰白 #F5F6F8 / 深色沉稳暗灰 #0E1013） ---------- */

    public static int bg() {
        return c("#F5F6F8", "#0E1013");
    }

    public static int card() {
        return dark ? Color.parseColor("#181B20") : Color.WHITE;
    }

    public static int text() {
        return c("#14161A", "#EEF0F4");
    }

    public static int text2() {
        return c("#6B7280", "#9AA0A8");
    }

    public static int text3() {
        return c("#9AA0A8", "#737A84");
    }

    public static int line() {
        return c("#EAECEF", "#262B33");
    }

    public static int accent() {
        return accentOf(accentIdx);
    }

    public static int accentOf(int idx) {
        int i = Math.max(0, Math.min(ACCENT_LIGHT.length - 1, idx));
        if (i == ACCENT_DYNAMIC) return dark ? dynamicDark : dynamicLight;
        return c(ACCENT_LIGHT[i], ACCENT_DARK[i]);
    }

    /** 强调色按钮上的文字色（深色模式下浅高亮底配深字，其余配白字） */
    public static int accentOn() {
        if (dark && accentIdx == 4) return 0xFF14161A;
        return dark ? 0xFF0E1013 : Color.WHITE;
    }

    /** 强调色的柔和浅底（底栏选中胶囊、选中选项行、今日高亮列） */
    public static int accentSoft() {
        return soften(accent(), dark ? 0.18f : 0.11f);
    }

    public static int danger() {
        return c("#D33A3A", "#FF8A8A");
    }

    /** 输入框 / 小按钮的底 */
    public static int fillSoft() {
        return c("#F0F2F5", "#22262E");
    }

    /** 分段条、分隔色块这种更浅一档的底 */
    public static int fill() {
        return c("#ECEEF2", "#272B33");
    }

    /** 某个颜色按比例变透明：课程色浅底（时间块、胶囊）统一走这里 */
    public static int soften(int color, float alpha) {
        return Color.argb(Math.round(255 * alpha),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    /**
     * 标签描边的不透明度。App 内和桌面卡片共用这一个值。
     * 桌面卡片 wg_pill_line*.xml 的 stroke 颜色前缀与本值一致（0.38 ≈ 0x61）。
     */
    public static final float PILL_LINE_ALPHA = 0.38f;

    /**
     * 课程色映射：浅色保持通透明快的原生配色，深色提亮一档保持清晰对比。
     */
    public static int course(int base) {
        if (!dark) return base;
        switch (base) {
            case 0xFF3B6FE0: return 0xFF7CA4F0;
            case 0xFFE07B39: return 0xFFF2A679;
            case 0xFF2E9E6B: return 0xFF66C79B;
            case 0xFF9A5BD1: return 0xFFBA94E6;
            case 0xFFD9484B: return 0xFFF28588;
            case 0xFF2088B8: return 0xFF68BBE0;
            case 0xFFC79A22: return 0xFFE5C46E;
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
