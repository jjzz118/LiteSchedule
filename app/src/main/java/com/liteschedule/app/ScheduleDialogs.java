package com.liteschedule.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;

/**
 * 统一底部抽屉（BottomSheet）风格的模块化弹窗与导出工具：
 * 1. 自有深浅色主题的更新下载进度抽屉
 * 2. 多课表切换与管理（新建 / 复制 / 切换 / 重命名 / 删除）
 * 3. 节假日调休 / 停课覆写管理
 * 4. 课前通知提醒配置（Android 13+ 自动申请通知权限）
 * 5. 标准 .ics 日历文件导出与系统分享
 */
public class ScheduleDialogs {

    public static final int REQ_NOTIF_PERM = 2001;

    public interface OnChanged {
        void refresh();
    }

    public interface OnCompareSelect {
        void onSelect(Store.ScheduleProfile other);
    }

    /* ================= 主题化更新进度抽屉 ================= */

    public static class DownloadDialog {
        public final BottomSheet sheet;
        private final BarView bar;
        private final TextView status;
        private final TextView pctText;

        private DownloadDialog(BottomSheet sheet, BarView bar, TextView status, TextView pctText) {
            this.sheet = sheet;
            this.bar = bar;
            this.status = status;
            this.pctText = pctText;
        }

        public void update(long done, long total) {
            if (total > 0) {
                float p = Math.max(0f, Math.min(1f, done / (float) total));
                bar.set(p, Theme.accent());
                pctText.setText(Math.round(p * 100f) + "%");
                status.setText(formatKb(done) + " / " + formatKb(total));
            } else {
                bar.set(0.35f, Theme.accent());
                pctText.setText("下载中");
                status.setText("已下载 " + formatKb(done));
            }
        }

        public void dismissSafe() {
            sheet.dismiss();
        }

        private static String formatKb(long bytes) {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024L * 1024L) return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
            return String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
    }

    public static DownloadDialog showDownloadProgress(Activity a, String versionLabel) {
        String titleStr = (versionLabel != null && versionLabel.length() > 0)
                ? ("正在下载 v" + versionLabel) : "正在下载更新包";
        BottomSheet bs = BottomSheet.create(a, titleStr, "自动择优连接国内加速线路", false, false);

        LinearLayout header = Ui.rowFull(a);
        TextView status = Ui.tv(a, "正在连接服务器…", 13f, Theme.text2(), false);
        header.addView(status, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pct = Ui.tv(a, "0%", 15f, Theme.accent(), true);
        header.addView(pct);
        bs.body.addView(header);

        BarView bar = new BarView(a);
        bar.set(0f, Theme.accent());
        LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(14));
        blp.topMargin = Ui.dp(12);
        blp.bottomMargin = Ui.dp(6);
        bs.body.addView(bar, blp);

        bs.show();
        return new DownloadDialog(bs, bar, status, pct);
    }

    /* ================= 多课表切换与管理 ================= */

    public static void showProfileManager(final Activity a, final Store s, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "切换课表",
                "当前共 " + s.profileCount() + " 份课表，可分别维护学期与课程", true, true);

        bs.body.addView(BottomSheet.optionRow(a,
                s.activeProfileName,
                "当前使用中 · " + s.courses.size() + " 门课 · " + s.termStart,
                true,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        showActiveProfileActions(a, s, cb);
                    }
                }));

        for (int i = 0; i < s.profiles.size(); i++) {
            final Store.ScheduleProfile p = s.profiles.get(i);
            bs.body.addView(BottomSheet.optionRow(a,
                    p.name,
                    p.courses.size() + " 门课 · " + (p.termStart.length() > 0 ? p.termStart : s.termStart),
                    false,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            bs.dismiss();
                            if (s.switchProfile(p.id)) {
                                Toast.makeText(a, "已切换到「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                                cb.refresh();
                            }
                        }
                    }));
        }

        bs.addButton(a, "重命名当前", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                showActiveProfileActions(a, s, cb);
            }
        });
        bs.addButton(a, "+ 新建课表", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                showCreateProfileDialog(a, s, cb);
            }
        });
        bs.show();
    }

    private static void showCreateProfileDialog(final Activity a, final Store s, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "新建课表",
                "适合区分不同学期或收藏舍友/对象课表", false, true);
        final EditText et = makeEditText(a, "", "例如：大二下学期 / 舍友课表");
        bs.body.addView(et);

        bs.addButton(a, "复制当前课程", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                s.createProfile(et.getText().toString(), true);
                bs.dismiss();
                Toast.makeText(a, "已复制创建「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                cb.refresh();
            }
        });
        bs.addButton(a, "空白创建", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                s.createProfile(et.getText().toString(), false);
                bs.dismiss();
                Toast.makeText(a, "已新建并切换到「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                cb.refresh();
            }
        });
        bs.show();
    }

    private static void showActiveProfileActions(final Activity a, final Store s, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "管理当前课表",
                "修改课表名称" + (s.profileCount() > 1 ? "或删除这份课表" : ""), false, true);
        final EditText et = makeEditText(a, s.activeProfileName, "课表名称");
        bs.body.addView(et);

        if (s.profileCount() > 1) {
            bs.addButton(a, "删除课表", false, true, new View.OnClickListener() {
                public void onClick(View v) {
                    if (s.deleteProfile(s.activeProfileId)) {
                        bs.dismiss();
                        Toast.makeText(a, "已删除，当前课表：「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                        cb.refresh();
                    }
                }
            });
        }
        bs.addButton(a, "保存名称", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String n = et.getText().toString().trim();
                if (n.length() > 0) {
                    s.renameActiveProfile(n);
                    bs.dismiss();
                    Toast.makeText(a, "已重命名为「" + n + "」", Toast.LENGTH_SHORT).show();
                    cb.refresh();
                }
            }
        });
        bs.show();
    }

    /* ================= 节假日调休 / 停课覆写 ================= */

    public static void showDayOverrideManager(final Activity a, final Store s, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "节假日调休 / 停课",
                "今日页、周课表、桌面卡片、提醒与日历导出均自动生效", true, true);

        if (s.dayOverrides.isEmpty()) {
            TextView tip = Ui.tv(a, "还没有设置调休或停课日期。\n例如国庆可把某天设为「放假停课」，周末补课可设为「按周三课表上课」。",
                    13f, Theme.text2(), false);
            tip.setLineSpacing(Ui.dp(4), 1f);
            tip.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tip.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tip);
        } else {
            for (Map.Entry<String, String> entry : s.dayOverrides.entrySet()) {
                final String dateKey = entry.getKey();
                final String desc = Store.overrideLabel(entry.getValue());
                bs.body.addView(BottomSheet.optionRow(a,
                        dateKey + "  ·  " + desc,
                        "点击删除这条调休并恢复原课表",
                        false,
                        new View.OnClickListener() {
                            public void onClick(View v) {
                                s.removeDayOverride(dateKey);
                                s.save();
                                bs.dismiss();
                                Toast.makeText(a, "已恢复 " + dateKey + " 正常课表", Toast.LENGTH_SHORT).show();
                                cb.refresh();
                            }
                        }));
            }
        }

        bs.addButton(a, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(a, "+ 添加日期", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                pickOverrideDate(a, s, cb);
            }
        });
        bs.show();
    }

    private static void pickOverrideDate(final Activity a, final Store s, final OnChanged cb) {
        Calendar c = Calendar.getInstance();
        new DatePickerDialog(a, new DatePickerDialog.OnDateSetListener() {
            public void onDateSet(DatePicker view, int y, int m, int d) {
                Calendar picked = Calendar.getInstance();
                picked.set(y, m, d, 0, 0, 0);
                final String dateKey = Store.fmt(picked.getTime());
                final String[] choices = {
                        "放假停课（全天无课）",
                        "按周一课表上课",
                        "按周二课表上课",
                        "按周三课表上课",
                        "按周四课表上课",
                        "按周五课表上课",
                        "按周六课表上课",
                        "按周日课表上课"
                };
                final String[] rules = {"OFF", "DAY:1", "DAY:2", "DAY:3", "DAY:4", "DAY:5", "DAY:6", "DAY:7"};
                final BottomSheet bs = BottomSheet.create(a, dateKey + " 怎么安排？",
                        "选择当天的临时课表规则", true, true);
                for (int i = 0; i < choices.length; i++) {
                    final String rule = rules[i];
                    bs.body.addView(BottomSheet.optionRow(a, choices[i], "", false,
                            new View.OnClickListener() {
                                public void onClick(View v) {
                                    s.setDayOverride(dateKey, rule);
                                    s.save();
                                    bs.dismiss();
                                    Toast.makeText(a, "已设置 " + dateKey + "：" + Store.overrideLabel(rule),
                                            Toast.LENGTH_SHORT).show();
                                    cb.refresh();
                                }
                            }));
                }
                bs.show();
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    /* ================= 课前提醒配置 ================= */

    public static String reminderLabel(int minutes) {
        if (minutes <= 0) return "已关闭";
        return "提前 " + minutes + " 分钟提醒";
    }

    public static void showReminderPicker(final Activity a, final Store s, final OnChanged cb) {
        final String[] names = {"关闭提醒", "提前 10 分钟", "提前 15 分钟", "提前 30 分钟"};
        final String[] subs = {"不发送课前通知", "上课前 10 分钟推送课程与教室", "上课前 15 分钟推送课程与教室", "上课前 30 分钟推送课程与教室"};
        final int[] mins = {0, 10, 15, 30};

        final BottomSheet bs = BottomSheet.create(a, "课前通知提醒",
                "零后台常驻，由系统闹钟按需准时唤醒提醒", false, true);
        for (int i = 0; i < names.length; i++) {
            final int chosen = mins[i];
            bs.body.addView(BottomSheet.optionRow(a, names[i], subs[i], s.reminderMinutes == chosen,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            s.reminderMinutes = chosen;
                            s.save();
                            bs.dismiss();
                            if (chosen > 0 && Build.VERSION.SDK_INT >= 33
                                    && !ReminderReceiver.hasNotificationPermission(a)) {
                                a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},
                                        REQ_NOTIF_PERM);
                            }
                            Toast.makeText(a, chosen > 0
                                    ? ("已开启：课前 " + chosen + " 分钟通知提醒")
                                    : "已关闭课前提醒", Toast.LENGTH_SHORT).show();
                            cb.refresh();
                        }
                    }));
        }
        bs.show();
    }

    /* ================= 轻量考试倒计时管理 ================= */

    public static void showExamManager(final Activity a, final Store s, final OnChanged cb) {
        long now = System.currentTimeMillis();
        ArrayList<Store.Exam> upcoming = s.upcomingExams(now);
        final BottomSheet bs = BottomSheet.create(a, "考试倒计时",
                upcoming.isEmpty() ? "添加期末或测验日期，考完自动归档隐藏"
                        : ("近期共有 " + upcoming.size() + " 场考试，点击可删除"), true, true);

        if (s.exams.isEmpty()) {
            TextView tip = Ui.tv(a, "还没有添加考试安排。\n添加后将在今日页顶部轻巧展示倒计时、考场与座位号，考完自动消失不占空间。",
                    13f, Theme.text2(), false);
            tip.setLineSpacing(Ui.dp(4), 1f);
            tip.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tip.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tip);
        } else {
            ArrayList<Store.Exam> ordered = new ArrayList<Store.Exam>(s.exams);
            for (int i = 0; i < ordered.size(); i++) {
                for (int j = i + 1; j < ordered.size(); j++) {
                    if (ordered.get(j).timeMs() < ordered.get(i).timeMs()) {
                        Store.Exam t = ordered.get(i);
                        ordered.set(i, ordered.get(j));
                        ordered.set(j, t);
                    }
                }
            }
            for (int i = 0; i < ordered.size(); i++) {
                final Store.Exam ex = ordered.get(i);
                String cd = ex.countdownText(now);
                String title = ex.name + (cd.length() > 0 ? ("  ·  " + cd) : "");
                StringBuilder sub = new StringBuilder();
                sub.append(ex.dateTime);
                if (ex.room != null && ex.room.length() > 0) sub.append("  ·  ").append(ex.room);
                if (ex.seat != null && ex.seat.length() > 0) sub.append("  座位 ").append(ex.seat);
                sub.append("（点按删除）");
                boolean active = ex.timeMs() >= now - 2L * 3600L * 1000L;
                bs.body.addView(BottomSheet.optionRow(a, title, sub.toString(), active,
                        new View.OnClickListener() {
                            public void onClick(View v) {
                                s.removeExam(ex.id);
                                s.save();
                                bs.dismiss();
                                Toast.makeText(a, "已移除考试「" + ex.name + "」", Toast.LENGTH_SHORT).show();
                                cb.refresh();
                            }
                        }));
            }
        }

        bs.addButton(a, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(a, "+ 添加考试", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                showAddExamDialog(a, s, cb);
            }
        });
        bs.show();
    }

    private static void showAddExamDialog(final Activity a, final Store s, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "添加考试倒计时",
                "仅展示在今日页顶部，考完后自动隐藏", false, true);

        final Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_MONTH, 7);
        cal.set(Calendar.HOUR_OF_DAY, 9);
        cal.set(Calendar.MINUTE, 0);
        final int[] picked = new int[]{
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH),
                9, 0
        };

        final EditText etName = makeEditText(a, "", "考试科目（例如：高等数学期末）");
        bs.body.addView(etName);

        final TextView tvTime = Ui.tv(a, "", 14f, Theme.accent(), true);
        tvTime.setBackground(Ui.bg(Theme.accentSoft(), 12));
        tvTime.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        final Runnable refreshTime = new Runnable() {
            public void run() {
                String dt = String.format(Locale.US, "%04d-%02d-%02d %02d:%02d",
                        picked[0], picked[1] + 1, picked[2], picked[3], picked[4]);
                tvTime.setText("考试时间：" + dt + "  （点此修改）");
            }
        };
        refreshTime.run();
        tvTime.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new DatePickerDialog(a, new DatePickerDialog.OnDateSetListener() {
                    public void onDateSet(DatePicker view, int y, int m, int d) {
                        picked[0] = y;
                        picked[1] = m;
                        picked[2] = d;
                        new TimePickerDialog(a, new TimePickerDialog.OnTimeSetListener() {
                            public void onTimeSet(TimePicker tp, int hh, int mm) {
                                picked[3] = hh;
                                picked[4] = mm;
                                refreshTime.run();
                            }
                        }, picked[3], picked[4], true).show();
                    }
                }, picked[0], picked[1], picked[2]).show();
            }
        });
        Fx.press(tvTime);
        LinearLayout.LayoutParams tlp = Ui.full();
        tlp.topMargin = Ui.dp(10);
        bs.body.addView(tvTime, tlp);

        final EditText etRoom = makeEditText(a, "", "考场地点（选填，例如：教三-201）");
        LinearLayout.LayoutParams rlp = Ui.full();
        rlp.topMargin = Ui.dp(10);
        bs.body.addView(etRoom, rlp);

        final EditText etSeat = makeEditText(a, "", "座位号（选填，例如：18 号）");
        LinearLayout.LayoutParams slp = Ui.full();
        slp.topMargin = Ui.dp(10);
        bs.body.addView(etSeat, slp);

        bs.addButton(a, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(a, "保存考试", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String nm = etName.getText().toString().trim();
                if (nm.length() == 0) {
                    Toast.makeText(a, "请先填写考试科目", Toast.LENGTH_SHORT).show();
                    return;
                }
                String dt = String.format(Locale.US, "%04d-%02d-%02d %02d:%02d",
                        picked[0], picked[1] + 1, picked[2], picked[3], picked[4]);
                s.addExam(nm, dt, etRoom.getText().toString(), etSeat.getText().toString());
                s.save();
                bs.dismiss();
                Toast.makeText(a, "已添加考试「" + nm + "」", Toast.LENGTH_SHORT).show();
                cb.refresh();
            }
        });
        bs.show();
    }

    /* ================= 双人课表共同空闲对比 ================= */

    public static void showCommonFreeCompare(
            final Activity a, final Store s, final int week,
            final Store.ScheduleProfile currentCompare,
            final OnCompareSelect onCompare, final OnChanged onProfileChanged) {
        if (s.profiles.isEmpty()) {
            final BottomSheet bs = BottomSheet.create(a, "双人共同空闲对比",
                    "需要至少 2 份课表才能寻找两人的共同空闲时段", false, true);
            TextView tip = Ui.tv(a, "让好友在「设置 → 好友课表口令」里复制口令发给你，直接粘贴导入就能找出两人本周所有共同空档；也可以手动新建一份课表。",
                    13f, Theme.text2(), false);
            tip.setLineSpacing(Ui.dp(4), 1f);
            tip.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tip.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tip);
            bs.addButton(a, "+ 手动新建", false, false, new View.OnClickListener() {
                public void onClick(View v) {
                    bs.dismiss();
                    showCreateProfileDialog(a, s, onProfileChanged);
                }
            });
            bs.addButton(a, "导入好友口令", true, false, new View.OnClickListener() {
                public void onClick(View v) {
                    bs.dismiss();
                    showImportShareCodeDialog(a, s, week, onCompare, onProfileChanged);
                }
            });
            bs.show();
            return;
        }
        if (s.profiles.size() == 1) {
            showCommonFreeResult(a, s, s.profiles.get(0), week, currentCompare, onCompare);
            return;
        }
        final BottomSheet bs = BottomSheet.create(a, "选择对比课表",
                "将与当前「" + s.activeProfileName + "」在第 " + week + " 周叠加计算共同空闲", true, true);
        for (int i = 0; i < s.profiles.size(); i++) {
            final Store.ScheduleProfile p = s.profiles.get(i);
            boolean isOn = currentCompare != null && p.id.equals(currentCompare.id);
            bs.body.addView(BottomSheet.optionRow(a, p.name,
                    p.courses.size() + " 门课" + (isOn ? " · 正在周课表高亮对比" : ""),
                    isOn, new View.OnClickListener() {
                        public void onClick(View v) {
                            bs.dismiss();
                            showCommonFreeResult(a, s, p, week, currentCompare, onCompare);
                        }
                    }));
        }
        if (currentCompare != null) {
            bs.addButton(a, "关闭高亮对比", false, true, new View.OnClickListener() {
                public void onClick(View v) {
                    bs.dismiss();
                    if (onCompare != null) onCompare.onSelect(null);
                }
            });
        }
        bs.show();
    }

    private static void showCommonFreeResult(
            final Activity a, final Store s, final Store.ScheduleProfile other,
            final int week, final Store.ScheduleProfile currentCompare,
            final OnCompareSelect onCompare) {
        ArrayList<ScheduleCompare.FreeSlot> slots = ScheduleCompare.findCommonFree(s, other, week);
        final BottomSheet bs = BottomSheet.create(a,
                "第 " + week + " 周共同空闲",
                s.activeProfileName + "  ×  " + other.name + " · 共 " + slots.size() + " 个时段",
                true, true);

        if (slots.isEmpty()) {
            TextView tip = Ui.tv(a, "这周两人的课表排得太满啦，暂时没有共同空闲节次。",
                    13f, Theme.text2(), false);
            tip.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tip.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tip);
        } else {
            int rows = Math.max(s.rows(), Store.maxSectionOf(other.courses));
            for (int d = 1; d <= 7; d++) {
                StringBuilder dayBuf = new StringBuilder();
                boolean fullDay = false;
                for (int i = 0; i < slots.size(); i++) {
                    ScheduleCompare.FreeSlot sl = slots.get(i);
                    if (sl.day != d) continue;
                    if (sl.from == 1 && sl.to >= rows) {
                        fullDay = true;
                        break;
                    }
                    if (dayBuf.length() > 0) dayBuf.append(" / ");
                    dayBuf.append(sl.timeRange(s));
                }
                String desc = fullDay ? "全天均有空" : (dayBuf.length() > 0 ? dayBuf.toString() : "无共同空闲");
                bs.body.addView(BottomSheet.optionRow(a,
                        Store.DAY_NAME[d - 1], desc, fullDay, null));
            }
        }

        final boolean alreadyActive = currentCompare != null && other.id.equals(currentCompare.id);
        bs.addButton(a, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        if (onCompare != null) {
            bs.addButton(a, alreadyActive ? "取消周课表高亮" : "在周课表高亮显示", true, false,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            bs.dismiss();
                            onCompare.onSelect(alreadyActive ? null : other);
                        }
                    });
        }
        bs.show();
    }

    /* ================= 单节课本周临时调整与课程便签 ================= */

    public static void showCoursePatchDialog(
            final Activity a, final Store s, final Store.Course c,
            final int week, final OnChanged cb) {
        if (c == null) return;
        final Store.CoursePatch cur = s.patchOf(c, week);
        final boolean hasExisting = cur != null && !cur.isEmpty();
        final boolean[] cancelState = new boolean[]{cur != null && cur.cancelled};

        final BottomSheet bs = BottomSheet.create(a,
                "第 " + week + " 周调整 · " + c.name,
                "仅对第 " + week + " 周生效，下周自动恢复原课表",
                false, true);

        final EditText etRoom = makeEditText(a,
                cur != null ? cur.room : "",
                "本周临时教室（留空沿用" + (c.room != null && c.room.length() > 0 ? ("：" + c.room) : "原教室") + "）");
        bs.body.addView(etRoom);

        final EditText etNote = makeEditText(a,
                cur != null ? cur.note : "",
                "本周便签（选填，如：交实验报告 / 带计算器）");
        LinearLayout.LayoutParams nlp = Ui.full();
        nlp.topMargin = Ui.dp(10);
        bs.body.addView(etNote, nlp);

        final LinearLayout cancelHost = Ui.col(a);
        LinearLayout.LayoutParams clp = Ui.full();
        clp.topMargin = Ui.dp(10);
        bs.body.addView(cancelHost, clp);

        final Runnable[] renderCancel = new Runnable[1];
        renderCancel[0] = new Runnable() {
            public void run() {
                cancelHost.removeAllViews();
                cancelHost.addView(BottomSheet.optionRow(a,
                        cancelState[0] ? "本周已标记停课" : "标记本周停课",
                        cancelState[0]
                                ? "今日页、桌面卡片与课前提醒将跳过本节课（点此取消）"
                                : "仅本周划掉不计入进度与提醒，不影响后续周次",
                        cancelState[0],
                        new View.OnClickListener() {
                            public void onClick(View v) {
                                cancelState[0] = !cancelState[0];
                                renderCancel[0].run();
                            }
                        }));
            }
        };
        renderCancel[0].run();

        if (hasExisting) {
            bs.addButton(a, "恢复原状", false, true, new View.OnClickListener() {
                public void onClick(View v) {
                    s.setCoursePatch(c, week, "", false, "");
                    s.save();
                    bs.dismiss();
                    Toast.makeText(a, "已恢复第 " + week + " 周原课程安排", Toast.LENGTH_SHORT).show();
                    if (cb != null) cb.refresh();
                }
            });
        } else {
            bs.addButton(a, "取消", false, false, new View.OnClickListener() {
                public void onClick(View v) { bs.dismiss(); }
            });
        }
        bs.addButton(a, "保存本周调整", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                s.setCoursePatch(c, week,
                        etRoom.getText().toString(),
                        cancelState[0],
                        etNote.getText().toString());
                s.save();
                bs.dismiss();
                Toast.makeText(a, "已保存第 " + week + " 周调整", Toast.LENGTH_SHORT).show();
                if (cb != null) cb.refresh();
            }
        });
        bs.show();
    }

    /* ================= 好友课表口令互传（LS1:...） ================= */

    public static void showShareCodeExchange(
            final Activity a, final Store s, final int week,
            final OnCompareSelect onCompare, final OnChanged cb) {
        final BottomSheet bs = BottomSheet.create(a, "好友课表口令",
                "纯本地离线压缩口令，发给对象或舍友即可一键导入对比空闲", false, true);

        bs.body.addView(BottomSheet.optionRow(a,
                "复制我的课表口令",
                "包含「" + s.activeProfileName + "」的 " + s.courses.size() + " 门课与开学周次",
                false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (s.courses.isEmpty()) {
                            Toast.makeText(a, "当前课表还没有课程，先导入或添加课程吧", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            String code = ScheduleCodec.encode(s);
                            String text = "【轻课表口令】" + s.activeProfileName
                                    + "（共 " + s.courses.size() + " 门课）\n"
                                    + code + "\n复制整段消息，在轻课表「好友课表口令」里粘贴即可导入对比空闲";
                            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("LiteSchedule", text));
                            }
                            bs.dismiss();
                            Toast.makeText(a, "课表口令已复制，可直接发给好友", Toast.LENGTH_SHORT).show();
                        } catch (Exception e) {
                            Toast.makeText(a, "生成口令失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                }));

        bs.body.addView(BottomSheet.optionRow(a,
                "发送给微信 / QQ 好友",
                "调用系统分享把口令直接发出去",
                false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (s.courses.isEmpty()) {
                            Toast.makeText(a, "当前课表还没有课程", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        try {
                            String code = ScheduleCodec.encode(s);
                            String text = "【轻课表口令】" + s.activeProfileName
                                    + "（共 " + s.courses.size() + " 门课）\n"
                                    + code + "\n复制整段消息，在轻课表「好友课表口令」里粘贴即可导入对比空闲";
                            Intent share = new Intent(Intent.ACTION_SEND);
                            share.setType("text/plain");
                            share.putExtra(Intent.EXTRA_TEXT, text);
                            bs.dismiss();
                            a.startActivity(Intent.createChooser(share, "分享轻课表口令"));
                        } catch (Exception e) {
                            Toast.makeText(a, "分享失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                }));

        bs.body.addView(BottomSheet.optionRow(a,
                "导入好友课表口令",
                "自动识别剪贴板中的 LS1: 口令，存为独立课表档案",
                false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        showImportShareCodeDialog(a, s, week, onCompare, cb);
                    }
                }));

        bs.addButton(a, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    public static void showImportShareCodeDialog(
            final Activity a, final Store s, final int week,
            final OnCompareSelect onCompare, final OnChanged cb) {
        String detected = "";
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(a);
                if (cs != null && ScheduleCodec.extractCode(cs.toString()) != null) {
                    detected = cs.toString();
                }
            }
        } catch (Throwable ignored) {
        }

        final BottomSheet bs = BottomSheet.create(a, "导入好友口令",
                detected.length() > 0
                        ? "已自动识别剪贴板里的轻课表口令，不会覆盖你自己的课表"
                        : "粘贴好友发来的整段消息或 LS1: 口令，将存为独立课表档案",
                false, true);

        final EditText etCode = makeEditText(a, detected, "粘贴包含 LS1:... 的消息");
        etCode.setSingleLine(false);
        etCode.setMinLines(2);
        etCode.setMaxLines(4);
        bs.body.addView(etCode);

        final EditText etNick = makeEditText(a, "", "备注名称（选填，例如：舍友 / TA 的课表）");
        LinearLayout.LayoutParams nlp = Ui.full();
        nlp.topMargin = Ui.dp(10);
        bs.body.addView(etNick, nlp);

        bs.addButton(a, "仅导入保存", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    ScheduleCodec.Decoded d = ScheduleCodec.decode(etCode.getText().toString());
                    Store.ScheduleProfile p = s.importDecodedProfile(d, etNick.getText().toString());
                    s.save();
                    bs.dismiss();
                    Toast.makeText(a, "已导入「" + p.name + "」（" + p.courses.size() + " 门课）",
                            Toast.LENGTH_SHORT).show();
                    if (cb != null) cb.refresh();
                } catch (Exception e) {
                    Toast.makeText(a, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });

        bs.addButton(a, onCompare != null ? "导入并对比空闲" : "确定导入", true, false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        try {
                            ScheduleCodec.Decoded d = ScheduleCodec.decode(etCode.getText().toString());
                            Store.ScheduleProfile p = s.importDecodedProfile(d, etNick.getText().toString());
                            s.save();
                            bs.dismiss();
                            Toast.makeText(a, "已导入「" + p.name + "」，共 " + p.courses.size() + " 门课",
                                    Toast.LENGTH_SHORT).show();
                            if (cb != null) cb.refresh();
                            if (onCompare != null) onCompare.onSelect(p);
                        } catch (Exception e) {
                            Toast.makeText(a, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                });
        bs.show();
    }

    /* ================= 导出 .ics 日历文件 ================= */

    public static void exportIcs(Activity a, Store s) {
        try {
            String ics = IcsExporter.export(s);
            File f = new File(a.getCacheDir(), "liteschedule.ics");
            FileOutputStream out = new FileOutputStream(f);
            try {
                out.write(ics.getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/calendar");
            share.putExtra(Intent.EXTRA_STREAM, ApkProvider.uriFor(f.getName()));
            share.putExtra(Intent.EXTRA_SUBJECT, "轻课表 - " + s.activeProfileName);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(share, "导出课表到日历（.ics）"));
        } catch (Exception e) {
            Toast.makeText(a, "导出日历失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static EditText makeEditText(Activity a, String text, String hint) {
        EditText e = new EditText(a);
        e.setText(text);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setTextSize(14f);
        e.setTextColor(Theme.text());
        e.setHintTextColor(Theme.text3());
        e.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        e.setBackground(Ui.bg(Theme.fillSoft(), 12));
        e.setLayoutParams(Ui.full());
        return e;
    }
}
