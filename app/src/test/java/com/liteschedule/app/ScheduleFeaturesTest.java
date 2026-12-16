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
    }
}
