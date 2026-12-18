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
    private static volatile boolean refreshing = false;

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

            Widget.Plan pl = Widget.plan(h, w, s.widgetSize, s.widgetPad, s.widgetVPos, s.widgetAlign,
                    s.widgetDiv, s.widgetNext);
            int style = Widget.clampStyle(s.widgetStyle);
            RemoteViews rv;
            if (style == Widget.STYLE_RING) {
                rv = buildRing(c, st, pl, dk);
            } else if (style == Widget.STYLE_GLASS) {
                rv = buildGlass(c, st, pl, dk);
            } else if (style == Widget.STYLE_TICKET) {
                rv = buildTicket(c, st, pl, dk);
            } else {
                rv = buildTimeline(c, st, pl, dk, w);
            }
            rv.setOnClickPendingIntent(R.id.w_root, openApp(c));
            m.updateAppWidget(id, rv);
        } catch (Throwable t) {
            /* 忽略：单个卡片画失败不影响其它卡片 */
        }
    }

    /** 方案 4：全宽今日视觉时间轨（4×2 高卡带 Canvas 节奏轨，4×1 矮卡自动极简化） */
    private static RemoteViews buildTimeline(Context c, Widget.State st, Widget.Plan pl, boolean dk, int wDp) {
        int c1 = dk ? 0xFFF2F4F7 : 0xFF14161A;
        int c2 = dk ? 0xFF9AA0A8 : 0xFF646B76;
        int c3 = dk ? 0xFF6E7682 : 0xFF949BA6;
        int accent = Theme.accent();
        int liveCol = dk ? 0xFFFF8A8A : 0xFFD33A3A;
        float fontScale = Math.max(0.85f, Math.min(1.20f, pl.titleSp / 28f));

        if (pl.tall) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_timeline_tall);
            rv.setInt(R.id.w_root, "setBackgroundResource",
                    dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
            rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                    dp(c, pl.padH), dp(c, pl.padBottom));

            String badge = st.live ? ("● " + st.badge) : st.badge;
            rv.setTextViewText(R.id.w_title, st.title);
            rv.setTextViewText(R.id.w_sub, st.sub);
            rv.setTextViewText(R.id.w_badge, badge);
            rv.setTextViewText(R.id.w_next, st.next);

            rv.setTextColor(R.id.w_title, c1);
            rv.setTextColor(R.id.w_sub, c2);
            rv.setTextColor(R.id.w_badge, st.live ? liveCol : accent);
            rv.setTextColor(R.id.w_next, c2);
            rv.setTextColor(R.id.w_t0, c3);
            rv.setTextColor(R.id.w_t1, c3);
            rv.setTextColor(R.id.w_t2, c3);
            rv.setTextColor(R.id.w_t3, c3);

            rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, 21f * fontScale);
            rv.setTextViewTextSize(R.id.w_sub, TypedValue.COMPLEX_UNIT_SP, 12f * fontScale);
            rv.setTextViewTextSize(R.id.w_badge, TypedValue.COMPLEX_UNIT_SP, 12f * fontScale);
            rv.setTextViewTextSize(R.id.w_next, TypedValue.COMPLEX_UNIT_SP, 12f * fontScale);

            int trackDp = Math.max(200, wDp - pl.padH * 2);
            rv.setImageViewBitmap(R.id.w_timeline, WidgetGraphics.drawTimeline(c, st, dk, trackDp));
            return rv;
        }

        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_timeline_short);
        rv.setInt(R.id.w_root, "setBackgroundResource",
                dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
        rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                dp(c, Math.max(12, pl.padH - 2)), dp(c, pl.padBottom));

        rv.setTextViewText(R.id.w_pill, st.live ? ("● " + st.pill) : st.pill);
        rv.setTextViewText(R.id.w_title, shortHeadline(st));
        String tag = st.periodText.length() > 0 ? st.periodText : st.badge;
        rv.setTextViewText(R.id.w_badge, tag);
        rv.setTextColor(R.id.w_pill, st.live ? liveCol : accent);
        rv.setTextColor(R.id.w_title, c1);
        rv.setTextColor(R.id.w_badge, st.live ? liveCol : accent);
        rv.setInt(R.id.w_badge, "setBackgroundResource",
                dk ? R.drawable.wg_badge_dark : R.drawable.wg_badge_light);
        rv.setViewVisibility(R.id.w_badge, tag.length() > 0 ? View.VISIBLE : View.GONE);
        return rv;
    }

    /** 方案 5：瑞士极简圆环卡（零分割线 + 高清 Canvas 进度/倒计时环） */
    private static RemoteViews buildRing(Context c, Widget.State st, Widget.Plan pl, boolean dk) {
        int c1 = dk ? 0xFFF2F4F7 : 0xFF14161A;
        int c2 = dk ? 0xFF9AA0A8 : 0xFF646B76;
        int c3 = dk ? 0xFF6E7682 : 0xFF949BA6;
        int accent = Theme.accent();
        int liveCol = dk ? 0xFFFF8A8A : 0xFFD33A3A;
        float fontScale = Math.max(0.85f, Math.min(1.20f, pl.titleSp / 28f));

        if (pl.tall) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_ring_tall);
            rv.setInt(R.id.w_root, "setBackgroundResource",
                    dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
            rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                    dp(c, pl.padH), dp(c, pl.padBottom));

            String dot = (st.live || st.rush) ? "● " : "";
            rv.setTextViewText(R.id.w_pill, dot + st.pill);
            rv.setTextViewText(R.id.w_title, st.title);
            rv.setTextViewText(R.id.w_sub, st.room.length() > 0 && st.periodText.length() > 0
                    ? (st.room + "  ·  " + st.periodText) : st.sub);
            rv.setTextViewText(R.id.w_next, st.next);

            rv.setTextColor(R.id.w_pill, st.live ? liveCol : (st.rush ? accent : c2));
            rv.setTextColor(R.id.w_title, c1);
            rv.setTextColor(R.id.w_sub, c2);
            rv.setTextColor(R.id.w_next, c3);

            rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, 22f * fontScale);
            rv.setTextViewTextSize(R.id.w_sub, TypedValue.COMPLEX_UNIT_SP, 12.5f * fontScale);
            rv.setTextViewTextSize(R.id.w_next, TypedValue.COMPLEX_UNIT_SP, 11.5f * fontScale);

            rv.setImageViewBitmap(R.id.w_ring, WidgetGraphics.drawRing(c, st, dk, 64, false));
            return rv;
        }

        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_ring_short);
        rv.setInt(R.id.w_root, "setBackgroundResource",
                dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
        rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                dp(c, Math.max(12, pl.padH - 2)), dp(c, pl.padBottom));

        rv.setTextViewText(R.id.w_pill, ((st.live || st.rush) ? "● " : "") + st.pill);
        rv.setTextViewText(R.id.w_title, shortHeadline(st));
        rv.setTextColor(R.id.w_pill, st.live ? liveCol : (st.rush ? accent : c2));
        rv.setTextColor(R.id.w_title, c1);
        rv.setImageViewBitmap(R.id.w_ring, WidgetGraphics.drawRing(c, st, dk, 46, true));
        return rv;
    }

    /** 方案 6：半透液态玻璃风（壁纸透出，不遮挡桌面美图） */
    private static RemoteViews buildGlass(Context c, Widget.State st, Widget.Plan pl, boolean dk) {
        int c1 = dk ? 0xFFF2F4F7 : 0xFF14161A;
        int c2 = dk ? 0xFFCFD6E0 : 0xFF333D4D;
        int c3 = dk ? 0xFFB8C2D0 : 0xFF424D5E;
        int accent = dk ? 0xFF82ABFF : 0xFF2C5FCE;
        int liveCol = dk ? 0xFFFF8A8A : 0xFFC22F2F;
        float fontScale = Math.max(0.85f, Math.min(1.20f, pl.titleSp / 28f));

        if (pl.tall) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_glass_tall);
            rv.setInt(R.id.w_root, "setBackgroundResource",
                    dk ? R.drawable.wg_glass_dark : R.drawable.wg_glass_light);
            rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                    dp(c, pl.padH), dp(c, pl.padBottom));

            rv.setTextViewText(R.id.w_pill, st.live ? ("● 正在上课 · " + st.badge) : st.pill);
            rv.setTextViewText(R.id.w_badge, st.weekDay);
            rv.setTextViewText(R.id.w_title, st.title);
            rv.setTextViewText(R.id.w_sub, st.sub);
            rv.setTextViewText(R.id.w_next, st.next);

            rv.setTextColor(R.id.w_pill, st.live ? liveCol : accent);
            rv.setTextColor(R.id.w_badge, c3);
            rv.setTextColor(R.id.w_title, c1);
            rv.setTextColor(R.id.w_sub, c2);
            rv.setTextColor(R.id.w_next, c3);

            rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, 23f * fontScale);
            rv.setTextViewTextSize(R.id.w_sub, TypedValue.COMPLEX_UNIT_SP, 12.5f * fontScale);

            boolean showProg = st.live;
            rv.setViewVisibility(R.id.w_prog_l, (showProg && !dk) ? View.VISIBLE : View.GONE);
            rv.setViewVisibility(R.id.w_prog_d, (showProg && dk) ? View.VISIBLE : View.GONE);
            if (showProg) {
                rv.setProgressBar(dk ? R.id.w_prog_d : R.id.w_prog_l, 100, st.pct, false);
            }
            return rv;
        }

        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_glass_short);
        rv.setInt(R.id.w_root, "setBackgroundResource",
                dk ? R.drawable.wg_glass_dark : R.drawable.wg_glass_light);
        rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                dp(c, Math.max(12, pl.padH - 2)), dp(c, pl.padBottom));

        rv.setTextViewText(R.id.w_pill, st.live ? ("● " + st.pill) : st.pill);
        rv.setTextViewText(R.id.w_title, shortHeadline(st));
        String right = st.periodText.length() > 0 ? (st.periodText + " ›") : (st.badge + " ›");
        rv.setTextViewText(R.id.w_badge, right);
        rv.setTextColor(R.id.w_pill, st.live ? liveCol : accent);
        rv.setTextColor(R.id.w_title, c1);
        rv.setTextColor(R.id.w_badge, c3);
        return rv;
    }

    /** 方案 7：登机牌票根风（起止时间航线 + 虚线撕票 + 教室大字） */
    private static RemoteViews buildTicket(Context c, Widget.State st, Widget.Plan pl, boolean dk) {
        int c1 = dk ? 0xFFF2F4F7 : 0xFF14161A;
        int c2 = dk ? 0xFF9AA0A8 : 0xFF646B76;
        int c3 = dk ? 0xFF6E7682 : 0xFF949BA6;
        int accent = Theme.accent();
        int liveCol = dk ? 0xFFFF8A8A : 0xFFD33A3A;
        boolean hasClass = st.startClock.length() > 0 && !st.startClock.startsWith("--");

        if (pl.tall) {
            RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_ticket_tall);
            rv.setInt(R.id.w_root, "setBackgroundResource",
                    dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
            rv.setInt(R.id.w_dash, "setBackgroundResource",
                    dk ? R.drawable.wg_dash_dark : R.drawable.wg_dash_light);
            rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                    dp(c, pl.padH), dp(c, pl.padBottom));

            rv.setTextViewText(R.id.w_start, st.startClock);
            rv.setTextViewText(R.id.w_end, st.endClock);
            rv.setTextViewText(R.id.w_badge, st.badge);
            rv.setProgressBar(R.id.w_prog, 100, (st.live || st.rush) ? st.pct : 0, false);

            String roomLbl = hasClass
                    ? ("教室" + (st.periodText.length() > 0 ? (" · " + st.periodText) : ""))
                    : st.weekDay;
            String roomMain = hasClass
                    ? (st.room.length() > 0 ? st.room : st.title)
                    : st.title;
            String rightLbl = hasClass ? "课程" : "提示";
            String rightVal = hasClass ? st.courseName : st.next;

            rv.setTextViewText(R.id.w_room_lbl, roomLbl);
            rv.setTextViewText(R.id.w_room, roomMain);
            rv.setTextViewText(R.id.w_course_lbl, rightLbl);
            rv.setTextViewText(R.id.w_title, rightVal);

            rv.setTextColor(R.id.w_start, c1);
            rv.setTextColor(R.id.w_end, c1);
            rv.setTextColor(R.id.w_start_lbl, c3);
            rv.setTextColor(R.id.w_end_lbl, c3);
            rv.setTextColor(R.id.w_badge, st.live ? liveCol : accent);
            rv.setTextColor(R.id.w_room_lbl, c3);
            rv.setTextColor(R.id.w_room, c1);
            rv.setTextColor(R.id.w_course_lbl, c3);
            rv.setTextColor(R.id.w_title, hasClass ? c1 : c2);
            return rv;
        }

        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_ticket_short);
        rv.setInt(R.id.w_root, "setBackgroundResource",
                dk ? R.drawable.wg_surface_dark : R.drawable.wg_surface_light);
        rv.setInt(R.id.w_div, "setBackgroundColor", dk ? 0xFF2B313C : 0xFFE4E8EF);
        rv.setViewPadding(R.id.w_body, dp(c, pl.padH), dp(c, pl.padTop),
                dp(c, pl.padH), dp(c, pl.padBottom));

        rv.setTextViewText(R.id.w_start, hasClass ? st.startClock : "今日");
        rv.setTextViewText(R.id.w_badge, st.badge);
        rv.setTextViewText(R.id.w_room, hasClass && st.room.length() > 0 ? st.room : st.title);
        rv.setTextViewText(R.id.w_title, hasClass
                ? (st.courseName + (st.periodText.length() > 0 ? (" · " + st.periodText) : ""))
                : st.next);

        rv.setTextColor(R.id.w_start, st.live ? liveCol : accent);
        rv.setTextColor(R.id.w_badge, c3);
        rv.setTextColor(R.id.w_room, c1);
        rv.setTextColor(R.id.w_title, c2);
        return rv;
    }

    /** 4×1 矮卡主标题：课前 30 分钟内优先突出「教室 · 课程」，其余展示课程名 */
    private static String shortHeadline(Widget.State st) {
        if (st.rush && st.room.length() > 0) {
            return st.room + " · " + st.courseName;
        }
        if (st.live && st.room.length() > 0) {
            return st.title + " · " + st.room;
        }
        return st.title;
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
