package com.liteschedule.app;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;

/**
 * 桌面卡片显示什么：和 App「今日」页顶部那张主卡片完全同一套判断。
 * 纯计算，不碰任何 Android UI，方便在桌面 JVM 上直接跑断言。
 */
public class Widget {

    /** 卡片上要显示的内容 + 情景情绪色（与今日页主卡完全一致） */
    public static class State {
        public static final int MOOD_NEUTRAL = 0; // 今日无课 / 已结束 / 假期
        public static final int MOOD_LIVE = 1;    // 正在上课（红）
        public static final int MOOD_RUSH = 2;    // 课前 ≤30 分钟赶课模式（琥珀橙）
        public static final int MOOD_FREE = 3;    // 距下节课 >30 分钟空档模式（青绿）

        public String pill = "";     // 左上角状态胶囊
        public String corner = "";   // 右上角周次与今日剩余课数（如「第 7 周 周三 · 剩 2 节」）
        public String title = "";    // 主标题（赶课模式优先显示教室）
        public String next = "";     // 底部一行信息
        public int accent = 0;       // Store.COLORS 的下标（缺省蓝）
        public int mood = MOOD_NEUTRAL;
        public boolean live = false; // 正在上课：显示进度条
        public int pct = 0;          // 这一节上了百分之多少（0–100）
    }

    public static State state(Store s, long nowMs) {
        State st = new State();
        if (s == null || s.ps == null || s.ps.length == 0) {
            st.title = "轻课表";
            st.next = "打开 App 导入课表";
            return st;
        }

        Date now = new Date(nowMs);
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        int w = s.weekOf(now);
        int dow = Store.dayIndex(now);

        if (!s.inTerm(w)) {
            st.pill = "假期";
            st.corner = Store.DAY_NAME[dow - 1];
            st.title = "现在没有课";
            st.next = "第 1 周从 " + s.termStart + " 开始";
            st.accent = 7;
            return st;
        }

        ArrayList<Store.Course> list = s.coursesOn(dow, w);
        String overrideRule = s.overrideOn(dow, w);
        Store.Course live = null, next = null;
        int remainToday = 0;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            int a = s.startMin(c), b = s.endMin(c);
            if (nowMin < b) remainToday++;
            if (live == null && nowMin >= a && nowMin < b) live = c;
            if (next == null && nowMin < a) next = c;
        }
        st.corner = "第 " + w + " 周 " + Store.DAY_NAME[dow - 1]
                + (remainToday > 0 ? (" · 剩 " + remainToday + " 节") : "");

        Store.NextUp nu = s.nextUp(now);

        if (live != null) {
            int a = s.startMin(live), b = s.endMin(live);
            st.pct = Math.max(0, Math.min(100, (int) Math.round((nowMin - a) * 100.0 / Math.max(1, b - a))));
            st.pill = "正在上课 · 剩 " + Store.human(b - nowMin);
            st.title = live.name;
            String endClock = s.pe[Math.max(0, Math.min(s.pe.length - 1, live.to - 1))];
            StringBuilder lb = new StringBuilder();
            lb.append("已上 ").append(st.pct).append("%  ·  ").append(endClock).append(" 下课");
            if (live.room != null && live.room.trim().length() > 0) {
                lb.append("  ·  ").append(live.room.trim());
            }
            st.next = lb.toString();
            st.accent = indexOf(live.color);
            st.mood = State.MOOD_LIVE;
            st.live = true;
        } else if (next != null) {
            int gap = s.startMin(next) - nowMin;
            boolean hasRoom = next.room != null && next.room.trim().length() > 0;
            st.accent = indexOf(next.color);
            if (gap <= 30) {
                // 赶课模式（课前 30 分钟内）：特大号优先展示教室，锁屏/桌面抬眼即走
                st.mood = State.MOOD_RUSH;
                st.pill = "即将上课 · " + Store.human(gap) + "后出发";
                st.title = hasRoom ? next.room.trim() : next.name;
                st.next = hasRoom
                        ? (next.name + "  ·  " + s.timeText(next))
                        : meta(s, next);
            } else {
                // 空档模式：主动提示当前可用空闲时长
                st.mood = State.MOOD_FREE;
                st.pill = "接下来有 " + Store.human(gap) + " 空闲";
                st.title = next.name;
                st.next = "下节  " + meta(s, next);
            }
        } else if (!list.isEmpty()) {
            st.pill = "今天的课已结束";
            st.title = "可以休息了";
            st.next = idleFooter(s, nu, nowMs);
            st.accent = 0;
        } else {
            st.pill = overrideRule != null ? Store.overrideLabel(overrideRule) : "今天没课";
            st.title = "全天自由";
            st.next = idleFooter(s, nu, nowMs);
            st.accent = 0;
        }
        return st;
    }

    /** 今日无剩余课程时底栏优先展示 3 天内考试倒计时，否则展示下节课 */
    private static String idleFooter(Store s, Store.NextUp nu, long nowMs) {
        ArrayList<Store.Exam> exams = s.upcomingExams(nowMs);
        if (!exams.isEmpty()) {
            Store.Exam ex = exams.get(0);
            long diff = ex.timeMs() - nowMs;
            if (diff > 0L && (nu == null || diff <= 3L * 86400000L)) {
                StringBuilder eb = new StringBuilder();
                eb.append("考试  ").append(ex.countdownText(nowMs)).append(" · ").append(ex.name);
                if (ex.room != null && ex.room.length() > 0) eb.append(" · ").append(ex.room);
                return eb.toString();
            }
        }
        return nextLine(s, nu);
    }

    /** 正在上/下一节课的副标题：节次 + 时间 + 教室 */
    static String meta(Store s, Store.Course c) {
        StringBuilder b = new StringBuilder();
        b.append(Store.periodText(c)).append("  ").append(s.timeText(c));
        if (c.room != null && c.room.length() > 0) b.append("  ·  ").append(c.room);
        return b.toString();
    }

    /** 今天没课时那一行：下节课是什么时候 */
    static String nextLine(Store s, Store.NextUp nu) {
        if (nu == null) return "本学期没有更多课了";
        Store.Course c = nu.course;
        String when = nu.offsetDays == 0 ? "今天"
                : (nu.offsetDays == 1 ? "明天" : Store.DAY_NAME[c.day - 1]);
        int idx = Math.max(0, Math.min(s.ps.length - 1, c.from - 1));
        StringBuilder b = new StringBuilder();
        b.append("下节课  ").append(when).append(" ").append(s.ps[idx]).append("  ").append(c.name);
        if (c.room != null && c.room.length() > 0) b.append("  ·  ").append(c.room);
        return b.toString();
    }

    /** 高度到这个数（dp）就算「高卡片」，换成三行铺满的排版 */
    public static final int TALL_DP = 150;

    /**
     * 卡片排版参数：按桌面实际给的高度 / 宽度决定用哪套布局、字号多大。
     *
     * 矮卡片（4×1 那种 ~80dp）放不下三行，只留标签 + 大字；
     * 高卡片（4×2 的 ~200dp）三行各占 1/3 铺满，字号跟着高度长，
     * 否则同一套 wrap_content 排版塞进大卡片就是内容缩成一坨浮在中间。
     */
    public static class Plan {
        public boolean tall;                        // 用 widget_card_tall 布局
        public boolean showPill = true;
        public boolean showNext = true;
        public float pillSp = 11f, titleSp = 22f, nextSp = 12.5f;
        public int padH = 18, padV = 10;
        /** 上下留白分开给：靠上/靠下就是「不对称内边距」把内容顶过去（总高度不变，不会被裁） */
        public int padTop = 10, padBottom = 10;
        /** 只有高卡片有 w_top 这一层，标签+大字的上下位置单独调，底栏保持贴着卡片底边不动 */
        public int topPadTop = 0, topPadBottom = 0;
        /** 文字对齐：0 靠左 / 1 居中 */
        public int align = 0;
        /**
         * 分隔线往上抬多少 dp。
         *
         * 抬高靠给底栏（w_next）加「上内边距」实现，而不是给 w_div 加外边距——
         * RemoteViews 改不了 LayoutParams（layout_marginTop 动不了），可 setViewPadding
         * 是允许的。加在 w_next 上是刻意的：它是 w_body 最后一个子 View，底边钉在卡片底边，
         * 所以它自己变高只会把上面那个 weight=1 的 w_top 压矮，横杠跟着往上走，
         * 而「下节课」那行文字的位置一动都不动。
         */
        public int divPadTop = 0;
        /** 分隔线整条不画 */
        public boolean hideDiv = false;
        /**
         * 底栏整组（分隔线 + 那行「下节课」）离卡片底边多高，dp。
         *
         * 和 divPadTop 是两个自由度：
         *   下内边距 → 顶边不动、底边往上收 → 整组一起上浮（线、字一起走）；
         *   上内边距 → 底边不动、顶边往上长 → 只有线上去，字原地不动。
         * 所以「分隔线」调的是线和字之间的距离，「底栏」调的是整组离底边多远，互不干扰。
         */
        public int nextPadBottom = 0;
    }

    /** 用户可在设置里调的留白档位 */
    public static int clampPad(int v) {
        return v < 0 || v > 2 ? 1 : v;
    }

    /** 用户可在设置里调的内容位置：0 靠上 / 1 居中 / 2 靠下 */
    public static int clampVPos(int v) {
        return v < 0 || v > 2 ? 1 : v;
    }

    /** 文字对齐：0 靠左 / 1 居中 */
    public static int clampAlign(int v) {
        return v == 1 ? 1 : 0;
    }

    /** 分隔线档位：0 贴底 / 1 略上 / 2 居中 / 3 更上 / 4 隐藏 */
    public static final int DIV_MAX = 4;

    public static int clampDiv(int v) {
        return v < 0 || v > DIV_MAX ? 0 : v;
    }

    /** 底栏位置档位：0 贴底 / 1 略上 / 2 居中 / 3 靠上 */
    public static final int NEXT_MAX = 3;

    public static int clampNext(int v) {
        return v < 0 || v > NEXT_MAX ? 0 : v;
    }

    /** 用户可在设置里调的字号百分比范围 */
    public static final int SIZE_MIN = 70, SIZE_MAX = 150;

    /**
     * 矮卡片（4×1）的行高是固定的那几个 dp，字再大就顶出卡片被裁掉。
     * 所以矮卡片上把用户设定的放大倍数压在 115% 以内，想更大就把卡片拉成 4×2。
     */
    public static final int SHORT_MAX_PCT = 115;

    /** 字号百分比只允许 70%–150%，坏数据一律按 100% 处理 */
    public static int clampSize(int pct) {
        if (pct <= 0) return 100;
        if (pct < SIZE_MIN) return SIZE_MIN;
        if (pct > SIZE_MAX) return SIZE_MAX;
        return pct;
    }

    public static Plan plan(int h, int w) {
        return plan(h, w, 100, 1, 1, 0, 0, 0);
    }

    public static Plan plan(int h, int w, int pct) {
        return plan(h, w, pct, 1, 1, 0, 0, 0);
    }

    public static Plan plan(int h, int w, int pct, int pad, int vpos, int align) {
        return plan(h, w, pct, pad, vpos, align, 0, 0);
    }

    public static Plan plan(int h, int w, int pct, int pad, int vpos, int align, int div) {
        return plan(h, w, pct, pad, vpos, align, div, 0);
    }

    /**
     * @param pct 用户设定的字号百分比（100 = 默认）。高卡片全量生效；
     *            矮卡片压在 {@link #SHORT_MAX_PCT} 以内，并先把标签省掉给大字腾地方。
     * @param pad 留白：0 紧凑 / 1 标准 / 2 宽松
     * @param vpos 内容位置：0 靠上 / 1 居中 / 2 靠下
     * @param align 文字对齐：0 靠左 / 1 居中
     * @param div 分隔线：0 贴底 / 1 略上 / 2 居中 / 3 更上 / 4 隐藏
     * @param next 底栏位置：0 贴底 / 1 略上 / 2 居中 / 3 靠上
     */
    public static Plan plan(int h, int w, int pct, int pad, int vpos, int align, int div, int next) {
        Plan p = new Plan();
        if (h <= 0) h = 110;
        if (w <= 0) w = 250;
        pct = clampSize(pct);
        pad = clampPad(pad);
        vpos = clampVPos(vpos);
        p.align = clampAlign(align);
        div = clampDiv(div);
        next = clampNext(next);
        p.tall = h >= TALL_DP;
        if (p.tall) {
            float f = pct / 100f;
            p.padV = clamp(Math.round(h * 0.07f), 12, 24);
            p.padH = w < 210 ? 16 : 20;
            p.titleSp = clamp(h * 0.16f, 27f, 44f) * f;
            p.pillSp = clamp(h * 0.070f, 13f, 20f) * f;
            p.nextSp = clamp(h * 0.066f, 13f, 18f) * f;
            p.showPill = true;
            p.showNext = true;
        } else {
            float f = Math.min(pct, SHORT_MAX_PCT) / 100f;
            p.padV = h >= 124 ? 12 : 10;
            p.padH = w < 210 ? 14 : 18;
            p.titleSp = (w < 210 ? 19f : 22f) * f;
            p.pillSp = (w < 210 ? 10.5f : 11f) * f;
            p.nextSp = (w < 210 ? 11.5f : 12.5f) * f;
            p.showPill = h >= 76;
            p.showNext = h >= 104;
            // 字放大了行高却没变，先把标签让出去，别让大字顶出卡片
            if (f > 1.02f && h < 124) p.showPill = false;
        }

        // 留白：整体缩放内外边距，紧凑到宽松大约 0.65×–1.45×
        float padF = pad == 0 ? 0.65f : (pad == 2 ? 1.45f : 1f);
        p.padH = Math.max(8, Math.round(p.padH * padF));
        p.padV = Math.max(5, Math.round(p.padV * padF));

        // 位置：两种布局的「可动部分」不一样，分开处理，但都不改变 body 的总高度
        //  高卡片：w_top（标签+大字）在自己的剩余高度里居中，给它不对称的内边距就能上下滑，
        //          底栏是 w_body 的最后一个子 View，不会跟着跑
        //  矮卡片：没有 w_top，只能给 body 做不对称的上下留白，内容中心偏移 = padTop - padV
        p.padTop = p.padV;
        p.padBottom = p.padV;
        if (p.tall) {
            int d = Math.max(0, Math.round(h * 0.14f));
            if (vpos == 0) { p.topPadTop = 0; p.topPadBottom = d * 2; }
            else if (vpos == 2) { p.topPadTop = d * 2; p.topPadBottom = 0; }
        } else {
            int d = Math.max(0, Math.min(p.padV - 3, Math.round(h * 0.06f)));
            if (vpos == 0) { p.padTop = p.padV - d; p.padBottom = p.padV + d; }
            else if (vpos == 2) { p.padTop = p.padV + d; p.padBottom = p.padV - d; }
        }

        // 底栏能被抬多高的总余量：按字号估出「标签 + 大字 + 底栏」这三块占掉多少，
        // 剩下的才是横杠和底栏能自由挪的量。抬横杠和抬底栏都从这一份里出，
        // 不然两个都拉满之后大字就会被压到横杠下面裁掉。
        int room;
        if (p.tall) {
            float pillH = p.pillSp * 1.2f + 6f;          // 胶囊自带上下 3dp 内边距
            float titleH = p.titleSp * 1.2f;
            float nextH = p.nextSp * 1.2f;
            int fixed = 21;                              // w_div 上 10 + 线 1 + w_next 上 10
            room = Math.max(0, Math.round(h - p.padTop - p.padBottom
                    - pillH - 9 - titleH - nextH - fixed - 6));
        } else {
            // 矮卡片 body 是 wrap_content 居中，撑高是上下平分的，余量本来就只有几 dp
            room = h < 90 ? 0 : 9;
        }

        // 分隔线：0 贴底（默认，横杠紧挨底栏）→ 3 抬到偏上，4 隐藏
        p.hideDiv = div == DIV_MAX;
        if (!p.hideDiv && div > 0) {
            // 高卡片一档 = 卡片高度的 7%（4×2 上约 15dp）；矮卡片一档 3dp
            int step = p.tall ? Math.round(h * 0.07f) * div : div * 3;
            p.divPadTop = Math.max(0, Math.min(step, room));
        }

        // 底栏整组上移：下内边距把 w_next 的底边往上收，线和字一起浮起来。
        // 剩余余量要先减掉已经给横杠的那部分，再收一次，保证两个设置叠着拉满也不裁。
        if (next > 0) {
            int want = p.tall ? Math.round(h * 0.05f) * next : next * 3;
            int room2 = Math.max(0, room - p.divPadTop);
            p.nextPadBottom = Math.max(0, Math.min(want, room2));
        }
        return p;
    }

    static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** 颜色字符串 → Store.COLORS 下标；不认识的回到 0（蓝） */
    public static int indexOf(String color) {
        if (color == null) return 0;
        for (int i = 0; i < Store.COLORS.length; i++) {
            if (Store.COLORS[i].equalsIgnoreCase(color.trim())) return i;
        }
        return 0;
    }

    /**
     * 下一次该刷新卡片的时间（毫秒）：今天剩下的上课 / 下课时刻，或明天零点。
     * 用它去排一个闹钟，卡片状态才会在打铃时准点变。
     */
    public static long nextChange(Store s, long nowMs) {
        long dayStart = Store.startOfDay(new Date(nowMs)).getTimeInMillis();
        long best = dayStart + 24L * 3600L * 1000L;   // 明天 0 点兜底
        if (s == null || s.ps == null || s.ps.length == 0) return Math.max(nowMs + 60000L, best);

        Date now = new Date(nowMs);
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        int w = s.weekOf(now);
        if (!s.inTerm(w)) return Math.max(nowMs + 60000L, best);

        ArrayList<Store.Course> list = s.coursesOn(Store.dayIndex(now), w);
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            int start = s.startMin(c);
            int[] marks = new int[]{start - 30, start, s.endMin(c)};
            for (int k = 0; k < marks.length; k++) {
                if (marks[k] <= nowMin) continue;
                long at = dayStart + marks[k] * 60000L;
                if (at < best) best = at;
            }
        }
        return Math.max(nowMs + 60000L, best);
    }

    /**
     * 卡片上那个倒计时（「还剩 N 分钟」「还有 N 分钟上课」）距离归零还有多久，毫秒。
     * 没有倒计时（今天课上完了 / 假期 / 没配课表）返回 -1。
     */
    public static long countdownMs(Store s, long nowMs) {
        if (s == null || s.ps == null || s.ps.length == 0) return -1;

        Date now = new Date(nowMs);
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        int w = s.weekOf(now);
        if (!s.inTerm(w)) return -1;

        ArrayList<Store.Course> list = s.coursesOn(Store.dayIndex(now), w);
        Store.Course live = null, next = null;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            int a = s.startMin(c), b = s.endMin(c);
            if (live == null && nowMin >= a && nowMin < b) live = c;
            if (next == null && nowMin < a) next = c;
        }

        int leftMin;
        if (live != null) leftMin = s.endMin(live) - nowMin;
        else if (next != null) leftMin = s.startMin(next) - nowMin;
        else return -1;

        // Calendar 只精确到分钟，扣掉这一分钟已经过去的秒数，倒计时才不会整分钟一起跳
        long ms = leftMin * 60000L - (nowMs % 60000L);
        return ms > 0 ? ms : -1;
    }

    /**
     * 校准间隔。卡片上的分钟数只精确到"分钟"，所以校准间隔就是它可能的最大误差：
     * 剩得多时 5 分钟内必刷一次，快打铃时 1 分钟刷一次。
     */
    /**
     * 倒计时校准的间隔：剩余时间越长，隔得越久。
     *
     * 这里的每一档都直接等于「一天唤醒 CPU 多少次」，是这张卡片唯一真正耗电的地方
     * （setAndAllowWhileIdle 会把 CPU 从 Doze 里拉起来）。所以宁可粗一点：
     * 标签上的数字差几分钟没人看得出来，但每 2 分钟醒一次是实打实的电。
     *
     * 实测（典型一天 4 大节、各 2 连堂）：旧档位 5/2/1 是 398 次/天，现在是 96 次/天。
     */
    static long stepFor(long remMs) {
        if (remMs >= 60L * 60000L) return 15L * 60000L;
        if (remMs >= 20L * 60000L) return 10L * 60000L;
        if (remMs >= 5L * 60000L) return 5L * 60000L;
        return 60000L;
    }

    /**
     * 这次要排的时刻是不是「打铃点」（上课 / 下课 / 零点）。
     *
     * 只用于说明和断言：现在打铃点和校准点都排成能在 Doze 里唤醒的闹钟，
     * 差别只在间隔——打铃点间隔是 0（就是那一刻），校准点最多一个档位。
     */
    public static boolean isRing(long at, long nextChange) {
        return at >= nextChange;
    }

    /**
     * 真正排给闹钟的时刻。
     *
     * nextChange() 只保证「打铃那一刻」会刷新，可倒计时那个数字是刷新瞬间算死的：
     * 一节 100 分钟的课，中间没有打铃，标签就会一直停在刚上课时的「还剩 1 小时 40 分」。
     * 所以在打铃时刻之外，再插一串对齐到整刻度的校准点（剩余时间越长间隔越大）。
     */
    public static long alarmAt(Store s, long nowMs) {
        long at = nextChange(s, nowMs);
        long rem = countdownMs(s, nowMs);
        if (rem > 0) {
            long step = stepFor(rem);
            long mark = nowMs - (nowMs % step) + step;
            if (mark > nowMs && mark < at) at = mark;
        }
        return at > nowMs ? at : nowMs + 60000L;
    }
}
