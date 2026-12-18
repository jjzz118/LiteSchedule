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
    public void fastTimeAndDateHelpers_handleEdgeInputsAndTermSwitch() {
        assertEquals(0, Store.minOf(null));
        assertEquals(0, Store.minOf(""));
        assertEquals(510, Store.minOf("08:30"));
        assertEquals(510, Store.minOf(" 8 : 30 "));
        assertEquals(1385, Store.minOf("23:05"));
        assertEquals(480, Store.minOf("08"));

        Store s = createMemoryStore();
        assertEquals("2026-09-07", Store.fmt(s.dateOf(1, 1)));
        assertEquals("2026-09-14", Store.fmt(s.dateOf(2, 1)));
        assertEquals(2, s.weekOf(s.dateOf(2, 3)));

        // Switching termStart invalidates cached midnight cleanly
        s.termStart = "2026-03-02";
        assertEquals("2026-03-02", Store.fmt(s.dateOf(1, 1)));
        assertEquals("2026-03-09", Store.fmt(s.dateOf(2, 1)));
        assertEquals(1, s.weekOf(s.dateOf(1, 5)));
    }

    @Test
    public void coursePatch_isolatesTemporaryRoomCancelAndNotePerWeek() {
        Store s = createMemoryStore();
        ArrayList<Store.Course> monW1 = s.coursesOn(1, 1);
        assertTrue(monW1.size() >= 2);
        Store.Course math = monW1.get(0); // 高等数学 08:30-10:05 教三-201
        Store.Course eng = monW1.get(1);  // 大学英语 10:25-12:00 外语楼-105

        // Week 1 only: move math to temp room + attach homework note
        s.setCoursePatch(math, 1, "实验楼-402", false, "带高数作业本");
        assertEquals("实验楼-402", s.effectiveRoom(math, 1));
        assertEquals("教三-201", s.effectiveRoom(math, 2)); // Week 2 auto-reverts
        assertEquals("带高数作业本", s.noteOf(math, 1));
        assertEquals("", s.noteOf(math, 2));
        assertFalse(s.isCancelled(math, 1));

        // Widget & ReminderReceiver pick up the temporary room on Week 1
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.SEPTEMBER, 7, 7, 30, 0);
        c.set(Calendar.MILLISECOND, 0);
        Widget.State wSt = Widget.state(s, c.getTimeInMillis());
        assertEquals("高等数学", wSt.title);
        assertEquals("实验楼-402", wSt.room);

        s.reminderMinutes = 15;
        ReminderReceiver.NextReminder nr = ReminderReceiver.nextReminder(s, c.getTimeInMillis());
        assertNotNull(nr);
        assertEquals("实验楼-402", nr.room);

        // Cancel math on Week 1 only -> Widget, nextUp, and Reminder skip straight to 大学英语
        s.setCoursePatch(math, 1, "", true, "");
        assertTrue(s.isCancelled(math, 1));
        assertFalse(s.isCancelled(math, 2));

        Widget.State afterCancel = Widget.state(s, c.getTimeInMillis());
        assertEquals("大学英语", afterCancel.title);
        assertEquals("外语楼-105", afterCancel.room);
        assertEquals(1, afterCancel.daySegs.size());

        ReminderReceiver.NextReminder nr2 = ReminderReceiver.nextReminder(s, c.getTimeInMillis());
        assertNotNull(nr2);
        assertEquals("大学英语", nr2.course.name);

        Store.NextUp nu = s.nextUp(c.getTime());
        assertNotNull(nu);
        assertEquals("大学英语", nu.course.name);
        assertEquals(eng.id, nu.course.id);

        // Clearing patch restores clean state
        s.setCoursePatch(math, 1, "", false, "");
        assertNull(s.patchOf(math, 1));
        assertEquals("教三-201", s.effectiveRoom(math, 1));
    }

    @Test
    public void coursePatch_syncsWithIcsExportCompareAndProfileSwitch() {
        Store s = createMemoryStore();
        s.totalWeeks = 1;
        ArrayList<Store.Course> monW1 = s.coursesOn(1, 1);
        Store.Course math = monW1.get(0); // 1-2 高等数学
        Store.Course eng = monW1.get(1);  // 3-4 大学英语

        // Cancel math on week 1, override eng room + note on week 1
        s.setCoursePatch(math, 1, "", true, "");
        s.setCoursePatch(eng, 1, "新教学楼-508", false, "带耳机");

        // 1. ICS export skips cancelled math and includes eng temp room & note
        String ics = IcsExporter.export(s);
        assertFalse(ics.contains("SUMMARY:高等数学"));
        assertTrue(ics.contains("SUMMARY:大学英语"));
        assertTrue(ics.contains("LOCATION:新教学楼-508"));
        assertTrue(ics.contains("带耳机"));

        // 2. ScheduleCompare treats cancelled math (1-2) as FREE!
        Store.ScheduleProfile emptyFriend = new Store.ScheduleProfile();
        emptyFriend.id = "pf_empty";
        emptyFriend.name = "空闲好友";
        ArrayList<ScheduleCompare.FreeSlot> slots = ScheduleCompare.findCommonFree(s, emptyFriend, 1);
        boolean mon12Free = false;
        for (int i = 0; i < slots.size(); i++) {
            ScheduleCompare.FreeSlot sl = slots.get(i);
            if (sl.day == 1 && sl.from == 1 && sl.to >= 2) mon12Free = true;
        }
        assertTrue("Cancelled course slot 1-2 should be free in ScheduleCompare", mon12Free);

        // 3. Profile switching isolates coursePatches and clearPatchesFor cleans up
        s.createProfile("第二课表", false);
        assertTrue(s.coursePatches.isEmpty());
        assertTrue(s.switchProfile("default"));
        assertTrue(s.isCancelled(math, 1));
        assertEquals("新教学楼-508", s.effectiveRoom(eng, 1));

        s.clearPatchesFor(eng.id);
        assertNull(s.patchOf(eng, 1));
        assertTrue(s.isCancelled(math, 1));
    }

    @Test
    public void scheduleCodec_roundTripsCompactShareCodeAndImportsFriendProfile() throws Exception {
        Store s = createMemoryStore();
        s.activeProfileName = "测试主课表";
        String code = ScheduleCodec.encode(s);
        assertTrue(code.startsWith(ScheduleCodec.PREFIX));

        String chatMsg = "这是我的课表，粘贴就能对比空闲：\n" + code + "\n快来试试";
        String extracted = ScheduleCodec.extractCode(chatMsg);
        assertNotNull(extracted);
        assertEquals(code, ScheduleCodec.PREFIX + extracted);

        ScheduleCodec.Decoded decoded = ScheduleCodec.decode(chatMsg);
        assertEquals("测试主课表", decoded.name);
        assertEquals(s.termStart, decoded.termStart);
        assertEquals(s.totalWeeks, decoded.totalWeeks);
        assertEquals(s.courses.size(), decoded.courses.size());
        assertEquals(s.courses.get(0).name, decoded.courses.get(0).name);

        int beforeProfiles = s.profileCount();
        Store.ScheduleProfile imported = s.importDecodedProfile(decoded, "好友小李");
        assertEquals(beforeProfiles + 1, s.profileCount());
        assertEquals("好友小李", imported.name);
        assertEquals(s.courses.size(), imported.courses.size());
        assertFalse(ScheduleCompare.findCommonFree(s, imported, 1).isEmpty());
    }
}
