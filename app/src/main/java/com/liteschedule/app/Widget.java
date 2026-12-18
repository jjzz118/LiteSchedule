package com.liteschedule.app;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;

/**
 * 桌面卡片显示什么：和 App「今日」页顶部那张主卡片完全同一套判断。
 * 纯计算，不碰任何 Android UI，方便在桌面 JVM 上直接跑断言。
 */
public class Widget {

    public static final int STYLE_TIMELINE = 0; // 方案 4：全宽今日视觉时间轨
    public static final int STYLE_RING = 1;     // 方案 5：瑞士极简圆环卡
    public static final int STYLE_GLASS = 2;    // 方案 6：半透液态玻璃风
    public static final int STYLE_TICKET = 3;   // 方案 7：登机牌票根风
    public static final String[] STYLE_NAMES = {"时间轨", "圆环", "玻璃", "登机牌"};

    public static int clampStyle(int v) {
        return (v < 0 || v > STYLE_TICKET) ? STYLE_TIMELINE : v;
    }

    /** 今日视觉时间轨上的单节课片段 */
    public static class DaySeg {
        public final int startMin;
        public final int endMin;
        public final String color;
        public final boolean live;
        public final boolean ended;

        public DaySeg(int startMin, int endMin, String color, boolean live, boolean ended) {
            this.startMin = startMin;
            this.endMin = endMin;
            this.color = color;
            this.live = live;
            this.ended = ended;
        }
    }

    /** 卡片上要显示的完整状态数据（一套计算同时驱动 4 种视觉风格） */
    public static class State {
        public String pill = "";        // 状态胶囊/状态行，如「正在上课 · 剩 35 分」
        public String badge = "";       // 紧凑右上角短标，如「剩 35 分」「15 分后」「无课」
        public String weekDay = "";     // 周次星期，如「第 7 周 周三」
        public String title = "";       // 主标题（课程名 / 状态）
        public String sub = "";         // 主副标题，如「教三-201 · 10:05 下课」
        public String next = "";        // 底部预告行，如「下节 10:25 大学英语 · 外语楼-105」
        public String room = "";        // 当前/下节课教室
        public String courseName = "";  // 当前/下节课名称
        public String periodText = "";  // 节次，如「1-2 节」
        public String startClock = "";  // 开课时间，如「08:30」
        public String endClock = "";    // 下课时间，如「10:05」
        public String ringMain = "";    // 圆环中心大字，如「35」「15m」「14:00」「0」
        public String ringSub = "";     // 圆环中心小字，如「分钟」「分钟后」「下节课」「今日课程」
        public String ringCompact = ""; // 4×1 矮卡圆环单行字，如「35m」「15m」「休」
        public int accent = 0;          // Store.COLORS 的下标
        public boolean live = false;    // 正在上课
        public boolean rush = false;    // 课前 ≤30 分钟赶课态
        public int pct = 0;             // 上课进度 0–100（课前 30 分钟内也给出倒计时环比例）
        public int nowMin = 0;          // 当前分钟数
        public ArrayList<DaySeg> daySegs = new ArrayList<DaySeg>();
    }

    public static State state(Store s, long nowMs) {
        State st = new State();
        if (s == null || s.ps == null || s.ps.length == 0) {
            st.title = "轻课表";
            st.sub = "打开 App 导入课表";
            st.next = "支持教务一键导入或手动添加";
            st.ringMain = "0";
            st.ringSub = "未导入";
            st.ringCompact = "空";
            return st;
        }

        Date now = new Date(nowMs);
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        st.nowMin = nowMin;
        int w = s.weekOf(now);
        int dow = Store.dayIndex(now);

        if (!s.inTerm(w)) {
            st.pill = "假期";
            st.badge = "假期";
            st.weekDay = Store.DAY_NAME[dow - 1];
            st.title = "现在没有课";
            st.sub = "第 1 周从 " + s.termStart + " 开始";
            st.next = "好好享受假期";
            st.room = "假期中";
            st.courseName = "现在没有课";
            st.startClock = "--:--";
            st.endClock = "--:--";
            st.ringMain = "休";
            st.ringSub = "假期中";
            st.ringCompact = "休";
            st.accent = 7;
            return st;
        }

        st.weekDay = "第 " + w + " 周 " + Store.DAY_NAME[dow - 1];
        ArrayList<Store.Course> list = s.coursesOn(dow, w);
        String overrideRule = s.overrideOn(dow, w);
        Store.Course live = null, next = null, afterLive = null;
        int activeCount = 0;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (s.isCancelled(c, w)) continue;
            activeCount++;
            int a = s.startMin(c), b = s.endMin(c);
            boolean isLive = nowMin >= a && nowMin < b;
            boolean isEnded = nowMin >= b;
            st.daySegs.add(new DaySeg(a, b, c.color, isLive, isEnded));
            if (live == null && isLive) {
                live = c;
            } else if (live != null && afterLive == null && nowMin < a) {
                afterLive = c;
            }
            if (next == null && nowMin < a) next = c;
        }
        Store.NextUp nu = s.nextUp(now);

        if (live != null) {
            int a = s.startMin(live), b = s.endMin(live);
            int rem = Math.max(1, b - nowMin);
            st.pct = Math.max(0, Math.min(100, (int) Math.round((nowMin - a) * 100.0 / Math.max(1, b - a))));
            st.live = true;
            st.accent = indexOf(live.color);
            st.courseName = live.name;
            st.room = s.effectiveRoom(live, w).trim();
            st.periodText = Store.periodText(live);
            st.startClock = clockAt(s.ps, live.from - 1);
            st.endClock = clockAt(s.pe, live.to - 1);
            st.pill = "正在上课 · " + st.endClock + " 下课";
            st.badge = "剩 " + shortDur(rem);
            st.title = live.name;
            st.sub = (st.room.length() > 0 ? (st.room + "  ·  ") : "") + st.endClock + " 下课";
            st.ringMain = rem < 60 ? String.valueOf(rem) : shortDur(rem);
            st.ringSub = rem < 60 ? "分钟" : "剩余";
            st.ringCompact = rem < 60 ? (rem + "m") : (rem / 60 + "h");
            if (afterLive != null) {
                String ar = s.effectiveRoom(afterLive, w).trim();
                st.next = "下节  " + clockAt(s.ps, afterLive.from - 1) + " " + afterLive.name
                        + (ar.length() > 0 ? (" · " + ar) : "");
            } else {
                st.next = "已上 " + st.pct + "%  ·  本节后今日无课";
            }
        } else if (next != null) {
            int gap = Math.max(1, s.startMin(next) - nowMin);
            st.rush = gap <= 30;
            st.accent = indexOf(next.color);
            st.courseName = next.name;
            st.room = s.effectiveRoom(next, w).trim();
            st.periodText = Store.periodText(next);
            st.startClock = clockAt(s.ps, next.from - 1);
            st.endClock = clockAt(s.pe, next.to - 1);
            st.title = next.name;
            if (st.rush) {
                st.pill = gap + " 分钟后出发 · " + st.startClock;
                st.badge = gap + " 分后";
                st.pct = Math.max(5, Math.min(100, Math.round((30 - gap) * 100f / 30f)));
                st.ringMain = String.valueOf(gap);
                st.ringSub = "分钟后";
                st.ringCompact = gap + "m";
            } else {
                st.pill = "还有 " + Store.human(gap) + " 上课";
                st.badge = "空 " + shortDur(gap);
                st.pct = 0;
                st.ringMain = st.startClock;
                st.ringSub = "下节课";
                st.ringCompact = st.startClock;
            }
            st.sub = (st.room.length() > 0 ? (st.room + "  ·  ") : "") + st.startClock + "–" + st.endClock;
            // 找再下一节
            Store.Course second = null;
            for (int i = 0; i < list.size(); i++) {
                Store.Course c = list.get(i);
                if (s.isCancelled(c, w)) continue;
                if (c != next && s.startMin(c) >= s.endMin(next)) {
                    second = c;
                    break;
                }
            }
            if (second != null) {
                String sr = s.effectiveRoom(second, w).trim();
                st.next = "随后  " + clockAt(s.ps, second.from - 1) + " " + second.name
                        + (sr.length() > 0 ? (" · " + sr) : "");
            } else {
                st.next = (st.room.length() > 0 ? (st.room + " · ") : "") + st.periodText + " · 今日最后一节";
            }
        } else if (activeCount > 0) {
            st.pill = "今天的课已结束";
            st.badge = "已下课";
            st.title = "可以休息了";
            st.sub = "今天共 " + activeCount + " 节课已全部结束";
            st.next = idleFooter(s, nu, nowMs);
            st.room = "已结束";
            st.courseName = "可以休息了";
            st.startClock = "--:--";
            st.endClock = "--:--";
            st.ringMain = "完";
            st.ringSub = "今日课程";
            st.ringCompact = "完";
            st.accent = 0;
        } else {
            String tag = overrideRule != null ? Store.overrideLabel(overrideRule) : "今天没课";
            st.pill = tag;
            st.badge = "无课";
            st.title = "全天自由";
            st.sub = overrideRule != null ? ("调休安排：" + tag) : "今天没有课程安排";
            st.next = idleFooter(s, nu, nowMs);
            st.room = "自由安排";
            st.courseName = "全天自由";
            st.startClock = "--:--";
            st.endClock = "--:--";
            st.ringMain = "0";
            st.ringSub = "今日课程";
            st.ringCompact = "休";
            st.accent = 0;
        }
        return st;
    }

    private static String clockAt(String[] arr, int idx) {
        if (arr == null || arr.length == 0) return "--:--";
        return arr[Math.max(0, Math.min(arr.length - 1, idx))];
    }

    private static String shortDur(int mins) {
        if (mins < 60) return mins + " 分";
        int h = mins / 60, m = mins % 60;
        return m == 0 ? (h + " 小时") : (h + "时" + m + "分");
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
        return nextLine(s, nu, nowMs);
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
        return nextLine(s, nu, 0L);
    }

    static String nextLine(Store s, Store.NextUp nu, long nowMs) {
        if (nu == null) return "本学期没有更多课了";
        Store.Course c = nu.course;
        String when = nu.offsetDays == 0 ? "今天"
                : (nu.offsetDays == 1 ? "明天" : Store.DAY_NAME[c.day - 1]);
        int idx = Math.max(0, Math.min(s.ps.length - 1, c.from - 1));
        String room = c.room == null ? "" : c.room;
        if (nowMs > 0L) {
            Calendar cal = Store.startOfDay(new Date(nowMs));
            cal.add(Calendar.DAY_OF_MONTH, nu.offsetDays);
            room = s.effectiveRoom(c, s.weekOf(cal.getTime()));
        }
        StringBuilder b = new StringBuilder();
        b.append("下节课  ").append(when).append(" ").append(s.ps[idx]).append("  ").append(c.name);
        if (room != null && room.length() > 0) b.append("  ·  ").append(room);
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
            if (s.isCancelled(c, w)) continue;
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
            if (s.isCancelled(c, w)) continue;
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
