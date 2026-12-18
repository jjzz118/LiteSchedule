package com.liteschedule.app;

import java.util.ArrayList;

/**
 * 双人课表共同空闲计算引擎（纯逻辑，零 Android 依赖，可 JVM 单元测试）：
 * 将当前课表与另一份课表在指定周叠加，输出周一至周日两人均无课的连续节次区间。
 */
public class ScheduleCompare {

    public static class FreeSlot {
        public final int day;   // 1..7
        public final int from;  // 1..rows
        public final int to;    // 1..rows

        public FreeSlot(int day, int from, int to) {
            this.day = day;
            this.from = from;
            this.to = to;
        }

        public String timeRange(Store s) {
            if (s == null || s.ps == null || s.pe == null || s.ps.length == 0) {
                return from == to ? ("第 " + from + " 节") : ("第 " + from + "-" + to + " 节");
            }
            int a = Math.max(0, Math.min(s.ps.length - 1, from - 1));
            int b = Math.max(0, Math.min(s.pe.length - 1, to - 1));
            return (from == to ? ("第 " + from + " 节") : ("第 " + from + "-" + to + " 节"))
                    + "  " + s.ps[a] + "–" + s.pe[b];
        }
    }

    /** 计算当前课表与 other 课表在第 week 周的共同空闲节次 */
    public static ArrayList<FreeSlot> findCommonFree(Store active, Store.ScheduleProfile other, int week) {
        ArrayList<FreeSlot> out = new ArrayList<FreeSlot>();
        if (active == null || other == null) return out;
        int rows = Math.max(active.rows(), Store.maxSectionOf(other.courses));
        if (rows <= 0) return out;

        for (int day = 1; day <= 7; day++) {
            boolean[] busy = new boolean[rows + 1];

            // 1. 当前课表占用（含调休覆写，自动跳过本周停课课程）
            ArrayList<Store.Course> c1 = active.coursesOn(day, week);
            markBusyActive(busy, active, c1, week, rows);

            // 2. 对比课表占用（含对比课表自己的调休覆写）
            ArrayList<Store.Course> c2 = coursesOfProfile(active, other, day, week);
            markBusy(busy, c2, rows);

            // 合并连续空闲节次
            int start = -1;
            for (int r = 1; r <= rows; r++) {
                if (!busy[r]) {
                    if (start < 0) start = r;
                } else if (start > 0) {
                    out.add(new FreeSlot(day, start, r - 1));
                    start = -1;
                }
            }
            if (start > 0) {
                out.add(new FreeSlot(day, start, rows));
            }
        }
        return out;
    }

    private static void markBusyActive(boolean[] busy, Store active,
                                       ArrayList<Store.Course> list, int week, int rows) {
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (active.isCancelled(c, week)) continue;
            int a = Math.max(1, c.from);
            int b = Math.min(rows, c.to);
            for (int r = a; r <= b; r++) busy[r] = true;
        }
    }

    private static void markBusy(boolean[] busy, ArrayList<Store.Course> list, int rows) {
        if (list == null) return;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            int a = Math.max(1, c.from);
            int b = Math.min(rows, c.to);
            for (int r = a; r <= b; r++) busy[r] = true;
        }
    }

    private static ArrayList<Store.Course> coursesOfProfile(
            Store active, Store.ScheduleProfile p, int day, int week) {
        String dateKey = Store.fmt(active.dateOf(week, day));
        String rule = p.dayOverrides != null ? p.dayOverrides.get(dateKey) : null;
        int queryDay = day;
        int queryWeek = week;
        if (rule != null) {
            String trimmed = rule.trim();
            if ("OFF".equalsIgnoreCase(trimmed) || trimmed.length() == 0) {
                return new ArrayList<Store.Course>();
            }
            if (trimmed.startsWith("DAY:")) {
                try {
                    int td = Integer.parseInt(trimmed.substring(4).trim());
                    if (td >= 1 && td <= 7) queryDay = td;
                } catch (Exception ignored) {
                }
            }
        }
        ArrayList<Store.Course> res = new ArrayList<Store.Course>();
        if (p.courses == null) return res;
        for (int i = 0; i < p.courses.size(); i++) {
            Store.Course c = p.courses.get(i);
            if (c.day == queryDay && c.hasWeek(queryWeek)) res.add(c);
        }
        return res;
    }
}
