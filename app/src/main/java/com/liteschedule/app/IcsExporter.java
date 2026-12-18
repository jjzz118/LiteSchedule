package com.liteschedule.app;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/**
 * 将当前课表导出为标准 RFC 5545 (.ics) 日历文件，
 * 可直接导入系统日历、手表/手环或分享给他人，并自动遵循调休与停课设置。
 */
public class IcsExporter {

    public static String export(Store s) {
        StringBuilder sb = new StringBuilder();
        String calName = (s.activeProfileName != null && s.activeProfileName.length() > 0)
                ? ("轻课表 - " + s.activeProfileName) : "轻课表";
        line(sb, "BEGIN:VCALENDAR");
        line(sb, "VERSION:2.0");
        line(sb, "PRODID:-//LiteSchedule//Android//ZH");
        line(sb, "CALSCALE:GREGORIAN");
        line(sb, "METHOD:PUBLISH");
        line(sb, "X-WR-CALNAME:" + escape(calName));
        line(sb, "X-WR-TIMEZONE:Asia/Shanghai");

        line(sb, "BEGIN:VTIMEZONE");
        line(sb, "TZID:Asia/Shanghai");
        line(sb, "BEGIN:STANDARD");
        line(sb, "TZOFFSETFROM:+0800");
        line(sb, "TZOFFSETTO:+0800");
        line(sb, "TZNAME:CST");
        line(sb, "DTSTART:19700101T000000");
        line(sb, "END:STANDARD");
        line(sb, "END:VTIMEZONE");

        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        SimpleDateFormat stampFmt = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US);
        String dtStamp = stampFmt.format(new Date());

        int totalWeeks = Math.max(1, s.totalWeeks);
        for (int w = 1; w <= totalWeeks; w++) {
            for (int d = 1; d <= 7; d++) {
                Date date = s.dateOf(w, d);
                String ymd = dayFmt.format(date);
                ArrayList<Store.Course> list = s.coursesOn(d, w);
                for (int i = 0; i < list.size(); i++) {
                    Store.Course c = list.get(i);
                    if (s.isCancelled(c, w)) continue;
                    int idxA = Math.max(0, Math.min(s.ps.length - 1, c.from - 1));
                    int idxB = Math.max(0, Math.min(s.pe.length - 1, c.to - 1));
                    String start = toIcsTime(s.ps[idxA]);
                    String end = toIcsTime(s.pe[idxB]);

                    line(sb, "BEGIN:VEVENT");
                    line(sb, "UID:liteschedule-" + ymd + "-" + c.from + "-" + i + "@liteschedule.app");
                    line(sb, "DTSTAMP:" + dtStamp);
                    line(sb, "DTSTART;TZID=Asia/Shanghai:" + ymd + "T" + start);
                    line(sb, "DTEND;TZID=Asia/Shanghai:" + ymd + "T" + end);
                    line(sb, "SUMMARY:" + escape(c.name));
                    String effRoom = s.effectiveRoom(c, w).trim();
                    if (effRoom.length() > 0) {
                        line(sb, "LOCATION:" + escape(effRoom));
                    }
                    StringBuilder desc = new StringBuilder();
                    desc.append("第 ").append(w).append(" 周 · ").append(Store.periodText(c));
                    if (c.teacher != null && c.teacher.trim().length() > 0) {
                        desc.append(" · ").append(c.teacher.trim());
                    }
                    String note = s.noteOf(c, w);
                    if (note.length() > 0) {
                        desc.append(" · 便签：").append(note);
                    }
                    line(sb, "DESCRIPTION:" + escape(desc.toString()));
                    if (s.reminderMinutes > 0) {
                        line(sb, "BEGIN:VALARM");
                        line(sb, "TRIGGER:-PT" + s.reminderMinutes + "M");
                        line(sb, "ACTION:DISPLAY");
                        line(sb, "DESCRIPTION:" + escape(c.name));
                        line(sb, "END:VALARM");
                    }
                    line(sb, "END:VEVENT");
                }
            }
        }

        line(sb, "END:VCALENDAR");
        return sb.toString();
    }

    private static String toIcsTime(String hm) {
        int m = Store.minOf(hm);
        int hh = (m / 60) % 24;
        int mm = m % 60;
        return String.format(Locale.US, "%02d%02d00", hh, mm);
    }

    private static void line(StringBuilder sb, String text) {
        sb.append(text).append("\r\n");
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n");
    }
}
