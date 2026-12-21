package com.liteschedule.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;

/**
 * 轻量课前通知提醒：零常驻后台，复用 AlarmManager 仅在下一节课前触发一次并滚动排程。
 */
public class ReminderReceiver extends BroadcastReceiver {

    public static final String ACTION_REMIND = "com.liteschedule.app.CLASS_REMINDER";
    private static final String CHANNEL_ID = "class_reminder";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_BODY = "body";
    private static final String EXTRA_ID = "nid";
    private static final String EXTRA_TIMEOUT = "timeout_ms";

    public static class NextReminder {
        public final long triggerAtMs;
        public final long classEndMs;
        public final Store.Course course;
        public final String startTime;
        public final String endTime;
        public final int minutesBefore;
        public final String room;

        public NextReminder(long triggerAtMs, long classEndMs, Store.Course course,
                            String startTime, String endTime, int minutesBefore) {
            this(triggerAtMs, classEndMs, course, startTime, endTime, minutesBefore,
                    course != null && course.room != null ? course.room : "");
        }

        public NextReminder(long triggerAtMs, long classEndMs, Store.Course course,
                            String startTime, String endTime, int minutesBefore, String room) {
            this.triggerAtMs = triggerAtMs;
            this.classEndMs = classEndMs;
            this.course = course;
            this.startTime = startTime;
            this.endTime = endTime;
            this.minutesBefore = minutesBefore;
            this.room = room == null ? "" : room;
        }
    }

    /** 计算从 nowMs 起的下一次课前提醒时刻（纯计算，可在 JVM 单元测试） */
    public static NextReminder nextReminder(Store s, long nowMs) {
        if (s == null || s.reminderMinutes <= 0 || s.ps == null || s.ps.length == 0) {
            return null;
        }
        int leadMin = s.reminderMinutes;
        Date now = new Date(nowMs);
        for (int offset = 0; offset <= 14; offset++) {
            Calendar dayCal = Store.startOfDay(now);
            dayCal.add(Calendar.DAY_OF_MONTH, offset);
            Date targetDate = dayCal.getTime();
            int week = s.weekOf(targetDate);
            if (!s.inTerm(week)) continue;
            int dow = Store.dayIndex(targetDate);
            ArrayList<Store.Course> list = s.coursesOn(dow, week);
            for (int i = 0; i < list.size(); i++) {
                Store.Course c = list.get(i);
                if (s.isCancelled(c, week)) continue;
                int startMin = s.startMin(c);
                Calendar triggerCal = (Calendar) dayCal.clone();
                triggerCal.add(Calendar.MINUTE, startMin - leadMin);
                long triggerAt = triggerCal.getTimeInMillis();
                if (triggerAt > nowMs + 15_000L) {
                    Calendar endCal = (Calendar) dayCal.clone();
                    endCal.add(Calendar.MINUTE, s.endMin(c));
                    int idxA = Math.max(0, Math.min(s.ps.length - 1, c.from - 1));
                    int idxB = Math.max(0, Math.min(s.pe.length - 1, c.to - 1));
                    return new NextReminder(triggerAt, endCal.getTimeInMillis(), c,
                            s.ps[idxA], s.pe[idxB], leadMin, s.effectiveRoom(c, week));
                }
            }
        }
        return null;
    }

    public static void schedule(Context c, Store passed) {
        if (c == null) return;
        try {
            Store s = passed != null ? passed : Store.forWidget(c);
            if (s == null || s.reminderMinutes <= 0) {
                cancel(c);
                return;
            }
            NextReminder nr = nextReminder(s, System.currentTimeMillis());
            if (nr == null) {
                cancel(c);
                return;
            }
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            // 出发态灵动通知：优先把「教室」放在最显眼位置，锁屏一眼看清
            String roomPart = (nr.room != null && nr.room.trim().length() > 0)
                    ? (nr.room.trim() + " · ") : "";
            String title = nr.minutesBefore + " 分钟后 · " + roomPart + nr.course.name;
            String body = Store.periodText(nr.course) + "  " + nr.startTime + "–" + nr.endTime
                    + (nr.course.teacher != null && nr.course.teacher.trim().length() > 0
                    ? ("  ·  " + nr.course.teacher.trim()) : "");
            long timeoutMs = Math.max(15L * 60_000L, nr.classEndMs - nr.triggerAtMs);

            Intent intent = new Intent(c, ReminderReceiver.class);
            intent.setAction(ACTION_REMIND);
            intent.putExtra(EXTRA_TITLE, title);
            intent.putExtra(EXTRA_BODY, body);
            intent.putExtra(EXTRA_ID, (int) ((nr.triggerAtMs / 60000L) & 0x7FFFFFFF));
            intent.putExtra(EXTRA_TIMEOUT, timeoutMs);

            PendingIntent pi = PendingIntent.getBroadcast(c, 2, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nr.triggerAtMs, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, nr.triggerAtMs, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void cancel(Context c) {
        if (c == null) return;
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(c, ReminderReceiver.class);
            intent.setAction(ACTION_REMIND);
            PendingIntent pi = PendingIntent.getBroadcast(c, 2, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancelAll();
        } catch (Throwable ignored) {
        }
    }

    public static boolean hasNotificationPermission(Context c) {
        if (Build.VERSION.SDK_INT < 33) return true;
        return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        if (c == null || intent == null || !ACTION_REMIND.equals(intent.getAction())) return;
        try {
            Store s = Store.forWidget(c);
            if (s != null && s.reminderMinutes > 0 && hasNotificationPermission(c)) {
                String title = intent.getStringExtra(EXTRA_TITLE);
                String body = intent.getStringExtra(EXTRA_BODY);
                int nid = intent.getIntExtra(EXTRA_ID, 1001);
                long timeoutMs = intent.getLongExtra(EXTRA_TIMEOUT, 60L * 60_000L);
                if (title != null && title.length() > 0) {
                    showNotification(c, nid, title, body == null ? "" : body, timeoutMs);
                }
            }
            schedule(c, s);
        } catch (Throwable ignored) {
        }
    }

    private static void showNotification(Context c, int nid, String title, String body, long timeoutMs) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "课前灵动提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("课前在锁屏与通知栏常驻展示教室与节次，下课自动消失");
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }

        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 10, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL_ID)
                : new Notification.Builder(c);
        nb.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 26 && timeoutMs > 0L) {
            nb.setTimeoutAfter(timeoutMs);
        }
        if (Build.VERSION.SDK_INT < 26) {
            nb.setPriority(Notification.PRIORITY_HIGH);
        }
        nm.notify(nid, nb.build());
    }
}
