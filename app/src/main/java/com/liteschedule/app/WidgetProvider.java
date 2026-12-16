package com.liteschedule.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

/**
 * 桌面卡片（AppWidget）。
 * 内容与「今日」页顶部主卡片一致：有没有课 / 在上什么课 / 下节课是什么。
 * 点击卡片打开 App；打铃时刻（上课、下课、零点）用闹钟刷新一次，
 * 上课期间另按 15/5/1 分钟的间隔校准倒计时数字，再加每 30 分钟兜底，
 * 不依赖 App 在后台常驻。
 */
public class WidgetProvider extends AppWidgetProvider {

    /** 自己发给自己的「该刷新了」广播 */
    public static final String ACTION_TICK = "com.liteschedule.app.WIDGET_TICK";

    /** 防止 save() → refresh() → new Store() → save() 这种回环 */
    private static boolean refreshing = false;

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        if (ids == null) return;
        Store s = store(c);
        for (int i = 0; i < ids.length; i++) updateOne(c, m, ids[i], s);
        schedule(c, s);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        updateOne(c, m, id, store(c));
    }

    /**
     * 一次广播里只解析一遍课表，且使用轻量只读模式跳过 Keystore 解密。
     * 桌面卡片不联网、不需要凭据，这样既降低唤醒耗电，也能避免锁屏未解锁阶段访问 Keystore 异常。
     */
    private static Store store(Context c) {
        try {
            return Store.forWidget(c);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (i == null) return;
        String a = i.getAction();
        if (a == null) return;
        if (ACTION_TICK.equals(a) || wakesUs(a)) {
            if (wakesUs(a)) {
                // 重启/升级/改时间后同步重建课前提醒闹钟（即使没放桌面卡片也能正常提醒）
                try { ReminderReceiver.schedule(c, null); } catch (Throwable ignored) { }
            }
            // 打铃/校准点，或者「闹钟一定丢了」的场合（重启、覆盖安装、改时间）：
            // 先按当前时间重画，再把下一次闹钟排上
            if (hasWidgets(c)) {
                refresh(c);
                schedule(c);
            } else {
                cancel(c);      // 卡片已全部删掉，别留一个天天自唤醒的闹钟
            }
        }
    }

    /** 桌面上还有没有我们的卡片 */
    private static boolean hasWidgets(Context c) {
        try {
            int[] ids = AppWidgetManager.getInstance(c)
                    .getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
            return ids != null && ids.length > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 这几种广播一到，之前排的闹钟必然是没了或者算错了：
     * 重启、应用内更新覆盖安装、用户手动改时间 / 换时区。
     * 不处理的话卡片会停在旧内容，最长要等到 30 分钟兜底才醒过来。
     */
    static boolean wakesUs(String a) {
        return Intent.ACTION_BOOT_COMPLETED.equals(a)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                || Intent.ACTION_TIME_CHANGED.equals(a)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(a);
    }

    @Override
    public void onEnabled(Context c) {
        schedule(c);
    }

    @Override
    public void onDisabled(Context c) {
        cancel(c);
    }

    /** 数据变了 / App 打开了：把桌面上所有卡片刷一遍（没放过卡片时立刻返回） */
    public static void refresh(Context c) {
        if (c == null) return;
        if (refreshing) return;
        refreshing = true;
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            Store s = store(c);
            for (int i = 0; i < ids.length; i++) updateOne(c, m, ids[i], s);
            schedule(c, s);
        } catch (Throwable t) {
            /* 卡片刷不出来不能影响别的功能 */
        } finally {
            refreshing = false;
        }
    }

    private static void updateOne(Context c, AppWidgetManager m, int id, Store passed) {
        try {
            Store s = passed != null ? passed : Store.forWidget(c);
            // 桌面卡片是另一套 RemoteViews，用不了 values-night（App 内选「始终深色」时
            // 系统可能还是浅色），所以这里直接读主题档位，按需换深色底图 + 文字色。
            Theme.init(c);
            boolean dk = Theme.dark();
            Widget.State st = Widget.state(s, System.currentTimeMillis());

            // 桌面给的是「最小能缩到多大」，不是「现在多大」，两个桶取大的那个，
            // 否则 4×2 卡片明明有 200dp，却被当成 110dp 把底部那行藏掉，下面空一大块。
            int h = 110, w = 250;
            try {
                Bundle o = m.getAppWidgetOptions(id);
                if (o != null) {
                    int h1 = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                    int h2 = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
                    int w1 = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
                    int w2 = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0);
                    h = Math.max(h1, h2);
                    if (w1 > 0 && w2 > 0) w = Math.min(w1, w2);
                    else w = Math.max(w1, w2);
                    if (h <= 0) h = 110;
                    if (w <= 0) w = 250;
                }
            } catch (Throwable t) {
                /* 有些桌面不给尺寸信息，按默认排版 */
            }

            // 高卡片用三行铺满的布局，矮卡片用紧凑布局；字号、留白、位置、对齐、分隔线、底栏都按设置算
            Widget.Plan pl = Widget.plan(h, w, s.widgetSize, s.widgetPad, s.widgetVPos, s.widgetAlign,
                    s.widgetDiv, s.widgetNext);
            RemoteViews rv = new RemoteViews(c.getPackageName(),
                    pl.tall ? R.layout.widget_card_tall : R.layout.widget_card);

            String pill = st.pill == null ? "" : st.pill;
            if (st.live && pill.length() > 0) pill = "● " + pill;
            String corner = st.corner == null ? "" : st.corner;
            String title = st.title == null ? "" : st.title;
            String next = st.next == null ? "" : st.next;
            rv.setTextViewText(R.id.w_pill, pill);
            rv.setTextViewText(R.id.w_corner, corner);
            rv.setTextViewText(R.id.w_title, title);
            rv.setTextViewText(R.id.w_next, next);
            // 左侧色条并进了卡片底色里，换颜色就是换整张底图
            rv.setInt(R.id.w_root, "setBackgroundResource", cardRes(st.accent, dk));
            // 文字色 / 分隔线走运行时设置：布局里那套是浅色写死的
            rv.setTextColor(R.id.w_title, dk ? 0xFFF2F4F7 : 0xFF14161A);
            rv.setTextColor(R.id.w_next, dk ? 0xFF9AA0A8 : 0xFF6B7280);
            rv.setTextColor(R.id.w_corner, dk ? 0xFF767D87 : 0xFF8C939D);
            rv.setInt(R.id.w_div, "setBackgroundColor", dk ? 0xFF252A31 : 0xFFEAECEF);
            // 状态胶囊按情景着色：上课红 / 赶课琥珀橙 / 空档青绿 / 平时中性灰
            int pillColor;
            int pillBg;
            if (st.mood == Widget.State.MOOD_LIVE) {
                pillColor = dk ? 0xFFFF8A8A : 0xFFC22F2F;
                pillBg = dk ? R.drawable.wg_pill_line_live_d : R.drawable.wg_pill_line_live;
            } else if (st.mood == Widget.State.MOOD_RUSH) {
                pillColor = dk ? 0xFFFFB76B : 0xFFB85C00;
                pillBg = dk ? R.drawable.wg_pill_line_rush_d : R.drawable.wg_pill_line_rush;
            } else if (st.mood == Widget.State.MOOD_FREE) {
                pillColor = dk ? 0xFF5FD4AE : 0xFF177A5C;
                pillBg = dk ? R.drawable.wg_pill_line_free_d : R.drawable.wg_pill_line_free;
            } else {
                pillColor = dk ? 0xFF9AA0A8 : 0xFF6E767F;
                pillBg = dk ? R.drawable.wg_pill_line_d : R.drawable.wg_pill_line;
            }
            rv.setTextColor(R.id.w_pill, pillColor);
            rv.setInt(R.id.w_pill, "setBackgroundResource", pillBg);
            boolean showProg = st.live && pl.tall;
            if (showProg) rv.setProgressBar(R.id.w_prog, 100, st.pct, false);
            rv.setViewVisibility(R.id.w_prog, showProg ? View.VISIBLE : View.GONE);
            rv.setOnClickPendingIntent(R.id.w_root, openApp(c));

            // 上下留白分开给：靠上/靠下就是不等的上下边距，总高度不变所以不会被卡片裁
            rv.setViewPadding(R.id.w_body,
                    dp(c, pl.padH), dp(c, pl.padTop),
                    dp(c, Math.max(10, pl.padH - 2)), dp(c, pl.padBottom));
            // 高卡片挪的是「标签+大字」那一层，底栏留在原地
            if (pl.tall) {
                rv.setViewPadding(R.id.w_top, 0, dp(c, pl.topPadTop), 0, dp(c, pl.topPadBottom));
            }

            int avail = Math.max(60, w - pl.padH - Math.max(10, pl.padH - 2) - 6);
            boolean showCorner = pl.showPill && corner.length() > 0 && w >= 210;
            int pillAvail = showCorner ? Math.max(80, Math.round(avail * 0.62f)) : avail;
            float titleSp = fit(c, title, pl.titleSp, avail, true);
            float pillSp = fit(c, pill, pl.pillSp, pillAvail, true);
            float nextSp = fit(c, next, pl.nextSp, avail, false);
            float cornerSp = Math.max(9.5f, Math.min(12.5f, pillSp - 0.5f));

            rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, titleSp);
            rv.setTextViewTextSize(R.id.w_pill, TypedValue.COMPLEX_UNIT_SP, pillSp);
            rv.setTextViewTextSize(R.id.w_corner, TypedValue.COMPLEX_UNIT_SP, cornerSp);
            rv.setTextViewTextSize(R.id.w_next, TypedValue.COMPLEX_UNIT_SP, nextSp);

            int nextLeft = 0;
            if (pl.align == 1) {
                int availPx = Math.round(avail * c.getResources().getDisplayMetrics().density);
                rv.setViewPadding(R.id.w_title,
                        Math.max(0, (availPx - textPx(c, title, titleSp, true)) / 2), 0, 0, 0);
                nextLeft = Math.max(0, (availPx - textPx(c, next, nextSp, false)) / 2);
            } else {
                rv.setViewPadding(R.id.w_title, 0, 0, 0, 0);
            }
            rv.setViewPadding(R.id.w_next, nextLeft,
                    dp(c, pl.divPadTop), 0, dp(c, pl.nextPadBottom));

            boolean showNext = pl.showNext && next.length() > 0;
            rv.setViewVisibility(R.id.w_div, (showNext && !pl.hideDiv) ? View.VISIBLE : View.GONE);
            rv.setViewVisibility(R.id.w_next, showNext ? View.VISIBLE : View.GONE);
            boolean showPillRow = pl.showPill && pill.length() > 0;
            rv.setViewVisibility(R.id.w_head, showPillRow ? View.VISIBLE : View.GONE);
            rv.setViewVisibility(R.id.w_pill, showPillRow ? View.VISIBLE : View.GONE);
            rv.setViewVisibility(R.id.w_corner, showCorner ? View.VISIBLE : View.GONE);
            m.updateAppWidget(id, rv);
        } catch (Throwable t) {
            /* 忽略：单个卡片画失败不影响其它卡片 */
        }
    }

    /**
     * 按可用宽度收字号：用和 TextView 同一套字体量一遍，量不下就一档一档往下缩，
     * 缩到 10sp 还放不下才让 TextView 自己打省略号（正常长度的课程名不会走到那一步）。
     */
    private static float fit(Context c, String text, float sp, int availDp, boolean bold) {
        if (text == null || text.length() == 0 || availDp <= 0) return sp;
        float density = c.getResources().getDisplayMetrics().density;
        float scaled = c.getResources().getDisplayMetrics().scaledDensity;
        float limit = availDp * density;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setFakeBoldText(bold);
        float out = sp;
        for (int i = 0; i < 8 && out > 10f; i++) {
            p.setTextSize(out * scaled);
            float got = p.measureText(text);
            if (got <= limit) break;
            out *= Math.max(0.82f, limit / got * 0.97f);
        }
        return Math.max(10f, Math.min(sp, out));
    }

    /** 文字实宽（像素），用来算居中要补多少左边距；字号传进来的已经是 fit 之后的值 */
    private static int textPx(Context c, String text, float sp, boolean bold) {
        if (text == null || text.length() == 0) return 0;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setFakeBoldText(bold);
        p.setTextSize(sp * c.getResources().getDisplayMetrics().scaledDensity);
        return Math.round(p.measureText(text));
    }

    /** dp → 像素（RemoteViews 的 padding 只认像素） */
    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 卡片底色资源（色条已并进底色）：只有 Store.COLORS 里那 8 种颜色，其余用蓝色 */
    private static int cardRes(int idx, boolean dark) {
        switch (idx) {
            case 1: return dark ? R.drawable.wg_card_d1 : R.drawable.wg_card_1;
            case 2: return dark ? R.drawable.wg_card_d2 : R.drawable.wg_card_2;
            case 3: return dark ? R.drawable.wg_card_d3 : R.drawable.wg_card_3;
            case 4: return dark ? R.drawable.wg_card_d4 : R.drawable.wg_card_4;
            case 5: return dark ? R.drawable.wg_card_d5 : R.drawable.wg_card_5;
            case 6: return dark ? R.drawable.wg_card_d6 : R.drawable.wg_card_6;
            case 7: return dark ? R.drawable.wg_card_d7 : R.drawable.wg_card_7;
            default: return dark ? R.drawable.wg_card_d0 : R.drawable.wg_card_0;
        }
    }

    private static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * 下一次刷新时刻：打铃（上课 / 下课 / 零点）或者倒计时校准点。
     *
     * 一律用 setAndAllowWhileIdle：Doze 里也能把内容换掉。
     * v2.29 一度把校准点降级成普通 set() 图省电，结果是熄屏久放时卡片上的
     * 倒计时能滞后好几个小时——数字比电重要，改回来了。
     * 省电改由「档位放宽到 15/10/5/1」承担：一天 96 次而不是旧版的 398 次。
     * 全程不需要「精确闹钟」权限。
     */
    static void schedule(Context c) {
        schedule(c, null);
    }

    static void schedule(Context c, Store passed) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            long now = System.currentTimeMillis();
            long at;
            try {
                Store s = passed != null ? passed : Store.forWidget(c);
                at = Widget.alarmAt(s, now);
            } catch (Throwable t) {
                at = now + 3600000L;
            }
            if (at <= now) at = now + 60000L;
            PendingIntent pi = tick(c);
            am.cancel(pi);
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC, at, pi);
            } else {
                am.set(AlarmManager.RTC, at, pi);
            }
        } catch (Throwable t) {
            /* 排不上闹钟还有 updatePeriodMillis 兜底 */
        }
    }

    static void cancel(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(tick(c));
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    private static PendingIntent tick(Context c) {
        Intent i = new Intent(c, WidgetProvider.class);
        i.setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(c, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
