package com.liteschedule.app;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ScheduleFeaturesTest {

    private static Store createMemoryStore() {
        Store s = new Store(null);
        s.termStart = "2026-09-07"; // Monday
        s.totalWeeks = 18;
        s.sample();
        return s;
    }

    @Test
    public void dayOverrides_supportHolidayOffAndWeekdaySwap() {
        Store s = createMemoryStore();
        // Week 1 Monday (2026-09-07) has courses by default; Week 1 Saturday (2026-09-12) has none
        assertFalse(s.coursesOn(1, 1).isEmpty());
        assertTrue(s.coursesOn(6, 1).isEmpty());

        // Holiday OFF on Monday
        s.setDayOverride("2026-09-07", "OFF");
        assertTrue(s.coursesOn(1, 1).isEmpty());

        // Swap Saturday to follow Monday's schedule
        s.setDayOverride("2026-09-12", "DAY:1");
        ArrayList<Store.Course> sat = s.coursesOn(6, 1);
        assertEquals(s.rawCoursesOn(1, 1).size(), sat.size());
        assertEquals("高等数学", sat.get(0).name);

        // Removing override restores normal schedule
        s.removeDayOverride("2026-09-07");
        assertFalse(s.coursesOn(1, 1).isEmpty());
    }

    @Test
    public void multiScheduleProfiles_createSwitchRenameAndDelete() {
        Store s = createMemoryStore();
        assertEquals(1, s.profileCount());
        assertEquals("我的课表", s.activeProfileName);
        int origCount = s.courses.size();

        Store.ScheduleProfile p2 = s.createProfile("舍友课表", false);
        assertEquals(2, s.profileCount());
        assertEquals("舍友课表", s.activeProfileName);
        assertEquals(0, s.courses.size());

        // Switch back to original profile
        assertTrue(s.switchProfile("default"));
        assertEquals("我的课表", s.activeProfileName);
        assertEquals(origCount, s.courses.size());

        // Rename & delete secondary profile
        s.renameActiveProfile("主课表");
        assertEquals("主课表", s.activeProfileName);
        assertTrue(s.deleteProfile(p2.id));
        assertEquals(1, s.profileCount());
        assertFalse(s.deleteProfile(s.activeProfileId));
    }

    @Test
    public void icsExporter_outputsValidRfc5545CalendarRespectingOverrides() {
        Store s = createMemoryStore();
        s.totalWeeks = 1;
        s.reminderMinutes = 15;
        s.setDayOverride("2026-09-07", "OFF"); // Monday holiday

        String ics = IcsExporter.export(s);
        assertTrue(ics.startsWith("BEGIN:VCALENDAR\r\n"));
        assertTrue(ics.contains("END:VCALENDAR\r\n"));
        assertTrue(ics.contains("TZID=Asia/Shanghai"));
        assertTrue(ics.contains("TRIGGER:-PT15M"));
        // Monday courses skipped due to OFF override
        assertFalse(ics.contains("DTSTART;TZID=Asia/Shanghai:20260907T"));
        // Tuesday course exported
        assertTrue(ics.contains("DTSTART;TZID=Asia/Shanghai:20260908T"));
        assertTrue(ics.contains("SUMMARY:数据结构"));
    }

    @Test
    public void reminderReceiver_calculatesNextUpcomingReminder() {
        Store s = createMemoryStore();
        s.reminderMinutes = 0;
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.SEPTEMBER, 7, 7, 30, 0);
        c.set(Calendar.MILLISECOND, 0);
        assertNull(ReminderReceiver.nextReminder(s, c.getTimeInMillis()));

        s.reminderMinutes = 15;
        ReminderReceiver.NextReminder nr = ReminderReceiver.nextReminder(s, c.getTimeInMillis());
        assertNotNull(nr);
        assertEquals("高等数学", nr.course.name);
        assertEquals(15, nr.minutesBefore);
        // 08:30 minus 15 min = 08:15
        Calendar expected = Calendar.getInstance();
        expected.set(2026, Calendar.SEPTEMBER, 7, 8, 15, 0);
        expected.set(Calendar.MILLISECOND, 0);
        assertEquals(expected.getTimeInMillis(), nr.triggerAtMs);
        // 1-2 节连堂，第 2 节 10:05 结束
        Calendar expectedEnd = Calendar.getInstance();
        expectedEnd.set(2026, Calendar.SEPTEMBER, 7, 10, 5, 0);
        expectedEnd.set(Calendar.MILLISECOND, 0);
        assertEquals(expectedEnd.getTimeInMillis(), nr.classEndMs);
    }

    @Test
    public void scheduleCompare_findsCommonFreeSlotsRespectingBothSchedules() {
        Store s = createMemoryStore();
        // Create a second profile with a course on Monday 5-6
        Store.ScheduleProfile other = new Store.ScheduleProfile();
        other.id = "p_friend";
        other.name = "舍友课表";
        Store.Course c = new Store.Course();
        c.id = "f1";
        c.name = "选修课";
        c.day = 1;
        c.from = 5;
        c.to = 6;
        c.weeks = new int[]{1};
        other.courses.add(c);

        // On Monday week 1: active has 1-2 & 3-4; other has 5-6 -> common free on Monday should be 7-10
        ArrayList<ScheduleCompare.FreeSlot> slots = ScheduleCompare.findCommonFree(s, other, 1);
        ArrayList<ScheduleCompare.FreeSlot> mon = new ArrayList<ScheduleCompare.FreeSlot>();
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).day == 1) mon.add(slots.get(i));
        }
        assertEquals(1, mon.size());
        assertEquals(7, mon.get(0).from);
        assertEquals(10, mon.get(0).to);
        assertTrue(mon.get(0).timeRange(s).contains("第 7-10 节"));

        // Saturday has no courses in either schedule -> full day 1-10
        ArrayList<ScheduleCompare.FreeSlot> sat = new ArrayList<ScheduleCompare.FreeSlot>();
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).day == 6) sat.add(slots.get(i));
        }
        assertEquals(1, sat.size());
        assertEquals(1, sat.get(0).from);
        assertEquals(10, sat.get(0).to);
    }

    @Test
    public void examModel_sortsUpcomingAndAutoArchivesFinished() {
        Store s = createMemoryStore();
        Calendar base = Calendar.getInstance();
        base.set(2026, Calendar.JUNE, 10, 12, 0, 0);
        base.set(Calendar.MILLISECOND, 0);
        long now = base.getTimeInMillis();

        // Past exam (> 2h ago) -> should be auto-archived from upcomingExams
        s.addExam("已考科目", "2026-06-10 08:00", "教一-101", "1");
        // Later exam (5 days later)
        s.addExam("大学物理", "2026-06-15 14:00", "理科楼-210", "22");
        // Closer exam (tomorrow morning)
        s.addExam("高等数学", "2026-06-11 09:00", "教三-201", "08");

        ArrayList<Store.Exam> upcoming = s.upcomingExams(now);
        assertEquals(2, upcoming.size());
        assertEquals("高等数学", upcoming.get(0).name);
        assertEquals("大学物理", upcoming.get(1).name);
        assertEquals("21 小时后", upcoming.get(0).countdownText(now));
        assertEquals("5 天后", upcoming.get(1).countdownText(now));

        assertTrue(s.removeExam(upcoming.get(0).id));
        assertEquals(1, s.upcomingExams(now).size());
    }

    @Test
    public void widgetState_supportsAllFourStylesAndHolidayOverrides() {
        Store s = createMemoryStore();
        assertEquals(Widget.STYLE_TIMELINE, Widget.clampStyle(-1));
        assertEquals(Widget.STYLE_TIMELINE, Widget.clampStyle(99));
        assertEquals(Widget.STYLE_TICKET, Widget.clampStyle(Widget.STYLE_TICKET));

        // Monday 2026-09-07: 高等数学 08:30-10:05 (教三-201), 大学英语 10:25-12:00 (外语楼-105)
        Calendar c = Calendar.getInstance();
        c.set(Calendar.MILLISECOND, 0);

        // 07:30 -> 60 min before class, nextChange hits 08:00 (start - 30)
        c.set(2026, Calendar.SEPTEMBER, 7, 7, 30, 0);
        Widget.State beforeSt = Widget.state(s, c.getTimeInMillis());
        assertFalse(beforeSt.live);
        assertFalse(beforeSt.rush);
        assertEquals("高等数学", beforeSt.title);
        assertEquals("教三-201", beforeSt.room);
        assertEquals("08:30", beforeSt.startClock);
        assertEquals("10:05", beforeSt.endClock);
        assertEquals(2, beforeSt.daySegs.size());
        assertEquals("08:30", beforeSt.ringMain);
        long nextCh = Widget.nextChange(s, c.getTimeInMillis());
        Calendar expectRushAt = Calendar.getInstance();
        expectRushAt.set(2026, Calendar.SEPTEMBER, 7, 8, 0, 0);
        expectRushAt.set(Calendar.MILLISECOND, 0);
        assertEquals(expectRushAt.getTimeInMillis(), nextCh);

        // 08:15 -> 15 min before class -> rush mode
        c.set(2026, Calendar.SEPTEMBER, 7, 8, 15, 0);
        Widget.State soonSt = Widget.state(s, c.getTimeInMillis());
        assertTrue(soonSt.rush);
        assertEquals("15", soonSt.ringMain);
        assertEquals("15m", soonSt.ringCompact);
        assertTrue(soonSt.pill.contains("15 分钟后出发"));

        // 09:00 -> LIVE mode
        c.set(2026, Calendar.SEPTEMBER, 7, 9, 0, 0);
        Widget.State liveSt = Widget.state(s, c.getTimeInMillis());
        assertTrue(liveSt.live);
        assertEquals("高等数学", liveSt.title);
        assertEquals("教三-201", liveSt.room);
        assertTrue(liveSt.sub.contains("10:05 下课") && liveSt.sub.contains("教三-201"));
        assertTrue(liveSt.next.contains("大学英语"));
        assertTrue(liveSt.daySegs.get(0).live);

        // Holiday override -> OFF displays 放假停课
        s.setDayOverride("2026-09-07", "OFF");
        Widget.State offSt = Widget.state(s, c.getTimeInMillis());
        assertFalse(offSt.live);
        assertEquals("放假停课", offSt.pill);
        assertEquals(0, offSt.daySegs.size());
    }

    @Test
    public void coursePatch_isolatesTemporaryRoomCancelAndNotePerWeek() {
        Store s = createMemoryStore();
        Store.Course math = s.coursesOn(1, 1).get(0);
        assertEquals("教三-201", s.effectiveRoom(math, 1));
        assertFalse(s.isCancelled(math, 1));
        assertEquals("", s.noteOf(math, 1));

        // Patch week 1 only: room override + note + cancel
        s.setCoursePatch(math.id, 1, "实验楼-402", true, "下节课交实验报告");
        assertEquals("实验楼-402", s.effectiveRoom(math, 1));
        assertTrue(s.isCancelled(math, 1));
        assertEquals("下节课交实验报告", s.noteOf(math, 1));

        // Week 2 remains completely untouched
        assertEquals("教三-201", s.effectiveRoom(math, 2));
        assertFalse(s.isCancelled(math, 2));
        assertEquals("", s.noteOf(math, 2));

        // Widget and reminder skip the cancelled week 1 math class and advance to 大学英语
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.SEPTEMBER, 7, 9, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        Widget.State st = Widget.state(s, c.getTimeInMillis());
        assertFalse(st.live);
        assertEquals("大学英语", st.title);

        // Clearing patch restores week 1
        s.setCoursePatch(math.id, 1, "", false, "");
        assertNull(s.patchOf(math.id, 1));
        assertEquals("教三-201", s.effectiveRoom(math, 1));
    }

    @Test
    public void scheduleCodec_roundTripsCompactShareCodeAndImportsFriendProfile() throws Exception {
        Store s = createMemoryStore();
        s.activeProfileName = "我的主课表";
        String code = ScheduleCodec.encode(s);
        assertTrue(code.startsWith(ScheduleCodec.PREFIX));
        assertTrue("Share code should stay compact (< 900 chars), actual: " + code.length(),
                code.length() < 900);

        // Simulate pasting a chat message containing prose around the code
        String chatMsg = "【轻课表分享口令】复制整段打开轻课表导入：\n" + code + "\n快来对比共同空闲吧！";
        assertEquals(code, ScheduleCodec.PREFIX + ScheduleCodec.extractCode(chatMsg));

        ScheduleCodec.Decoded d = ScheduleCodec.decode(chatMsg);
        assertEquals("我的主课表", d.name);
        assertEquals(s.termStart, d.termStart);
        assertEquals(s.totalWeeks, d.totalWeeks);
        assertEquals(s.courses.size(), d.courses.size());
        assertEquals(s.courses.get(0).name, d.courses.get(0).name);

        // Import into a target store as a new friend profile without overwriting active profile
        Store target = createMemoryStore();
        int beforeProfiles = target.profileCount();
        Store.ScheduleProfile imported = target.importDecodedProfile(d, "舍友课表");
        assertEquals(beforeProfiles + 1, target.profileCount());
        assertEquals("舍友课表", imported.name);
        assertEquals(s.courses.size(), imported.courses.size());
    }
}
