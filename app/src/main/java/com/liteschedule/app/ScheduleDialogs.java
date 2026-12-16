package com.liteschedule.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Build;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Map;

/**
 * 模块化弹窗与导出工具：
 * 1. 自有深浅色主题的更新下载进度弹窗（替代已废弃的 ProgressDialog）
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

    /* ================= 主题化更新进度弹窗 ================= */

    public static class DownloadDialog {
        public final AlertDialog dialog;
        private final BarView bar;
        private final TextView status;
        private final TextView pctText;

        private DownloadDialog(AlertDialog dialog, BarView bar, TextView status, TextView pctText) {
            this.dialog = dialog;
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
            try {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
            } catch (Throwable ignored) {
            }
        }

        private static String formatKb(long bytes) {
            if (bytes < 1024) return bytes + " B";
            if (bytes < 1024L * 1024L) return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
            return String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
    }

    public static DownloadDialog showDownloadProgress(Activity a, String versionLabel) {
        LinearLayout root = Ui.col(a);
        root.setPadding(Ui.dp(22), Ui.dp(18), Ui.dp(22), Ui.dp(18));
        root.setBackgroundColor(Theme.card());

        LinearLayout header = Ui.rowFull(a);
        String titleStr = (versionLabel != null && versionLabel.length() > 0)
                ? ("正在下载 v" + versionLabel) : "正在下载更新包";
        header.addView(Ui.tv(a, titleStr, 16f, Theme.text(), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pct = Ui.tv(a, "0%", 14f, Theme.accent(), true);
        header.addView(pct);
        root.addView(header);

        BarView bar = new BarView(a);
        bar.set(0f, Theme.accent());
        LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(14));
        blp.topMargin = Ui.dp(14);
        blp.bottomMargin = Ui.dp(10);
        root.addView(bar, blp);

        TextView status = Ui.tv(a, "正在择优连接国内加速线路…", 12.5f, Theme.text3(), false);
        root.addView(status);

        AlertDialog dlg = new AlertDialog.Builder(a)
                .setView(root)
                .setCancelable(false)
                .create();
        dlg.show();
        return new DownloadDialog(dlg, bar, status, pct);
    }

    /* ================= 多课表切换与管理 ================= */

    public static void showProfileManager(final Activity a, final Store s, final OnChanged cb) {
        final ArrayList<String> ids = new ArrayList<String>();
        final ArrayList<String> labels = new ArrayList<String>();
        ids.add(s.activeProfileId);
        labels.add("✓ " + s.activeProfileName + "（当前 · " + s.courses.size() + " 门课）");
        for (int i = 0; i < s.profiles.size(); i++) {
            Store.ScheduleProfile p = s.profiles.get(i);
            ids.add(p.id);
            labels.add(p.name + "（" + p.courses.size() + " 门课）");
        }
        String[] items = labels.toArray(new String[0]);

        new AlertDialog.Builder(a)
                .setTitle("切换课表")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String chosenId = ids.get(w);
                        if (chosenId.equals(s.activeProfileId)) {
                            showActiveProfileActions(a, s, cb);
                        } else if (s.switchProfile(chosenId)) {
                            Toast.makeText(a, "已切换到「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                            cb.refresh();
                        }
                    }
                })
                .setPositiveButton("新建课表", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        showCreateProfileDialog(a, s, cb);
                    }
                })
                .setNeutralButton("管理当前", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        showActiveProfileActions(a, s, cb);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private static void showCreateProfileDialog(final Activity a, final Store s, final OnChanged cb) {
        LinearLayout box = Ui.col(a);
        box.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(4));
        final EditText et = makeEditText(a, "", "例如：大二下学期 / 舍友课表");
        box.addView(et);

        new AlertDialog.Builder(a)
                .setTitle("新建课表")
                .setView(box)
                .setPositiveButton("空白创建", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        s.createProfile(et.getText().toString(), false);
                        Toast.makeText(a, "已新建并切换到「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                        cb.refresh();
                    }
                })
                .setNeutralButton("复制当前课程", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        s.createProfile(et.getText().toString(), true);
                        Toast.makeText(a, "已复制创建「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                        cb.refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void showActiveProfileActions(final Activity a, final Store s, final OnChanged cb) {
        LinearLayout box = Ui.col(a);
        box.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(4));
        final EditText et = makeEditText(a, s.activeProfileName, "课表名称");
        box.addView(et);

        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle("当前课表：「" + s.activeProfileName + "」")
                .setView(box)
                .setPositiveButton("保存名称", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String n = et.getText().toString().trim();
                        if (n.length() > 0) {
                            s.renameActiveProfile(n);
                            Toast.makeText(a, "已重命名为「" + n + "」", Toast.LENGTH_SHORT).show();
                            cb.refresh();
                        }
                    }
                })
                .setNegativeButton("取消", null);
        if (s.profileCount() > 1) {
            b.setNeutralButton("删除这份课表", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    if (s.deleteProfile(s.activeProfileId)) {
                        Toast.makeText(a, "已删除，当前课表：「" + s.activeProfileName + "」", Toast.LENGTH_SHORT).show();
                        cb.refresh();
                    }
                }
            });
        }
        b.show();
    }

    /* ================= 节假日调休 / 停课覆写 ================= */

    public static void showDayOverrideManager(final Activity a, final Store s, final OnChanged cb) {
        final ArrayList<String> keys = new ArrayList<String>();
        final ArrayList<String> labels = new ArrayList<String>();
        for (Map.Entry<String, String> entry : s.dayOverrides.entrySet()) {
            keys.add(entry.getKey());
            labels.add(entry.getKey() + "  →  " + Store.overrideLabel(entry.getValue()));
        }

        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle("节假日调休 / 停课");
        if (keys.isEmpty()) {
            b.setMessage("还没有设置调休或停课日期。\n\n例如国庆放假可把某天设为「放假停课」，周末补班可设为「按周三课表上课」，今日页、周课表、桌面卡片和提醒都会自动生效。");
        } else {
            b.setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    final String dateKey = keys.get(w);
                    new AlertDialog.Builder(a)
                            .setTitle("删除这条调休？")
                            .setMessage(labels.get(w))
                            .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface d2, int w2) {
                                    s.removeDayOverride(dateKey);
                                    s.save();
                                    Toast.makeText(a, "已恢复 " + dateKey + " 正常课表", Toast.LENGTH_SHORT).show();
                                    cb.refresh();
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }
            });
        }
        b.setPositiveButton("添加日期", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                pickOverrideDate(a, s, cb);
            }
        });
        b.setNegativeButton("关闭", null);
        b.show();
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
                new AlertDialog.Builder(a)
                        .setTitle(dateKey + " 怎么安排？")
                        .setItems(choices, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dlg, int idx) {
                                s.setDayOverride(dateKey, rules[idx]);
                                s.save();
                                Toast.makeText(a, "已设置 " + dateKey + "：" + Store.overrideLabel(rules[idx]),
                                        Toast.LENGTH_SHORT).show();
                                cb.refresh();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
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
        final int[] mins = {0, 10, 15, 30};
        int cur = 0;
        for (int i = 0; i < mins.length; i++) {
            if (mins[i] == s.reminderMinutes) {
                cur = i;
                break;
            }
        }
        new AlertDialog.Builder(a)
                .setTitle("课前通知提醒")
                .setSingleChoiceItems(names, cur, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        int chosen = mins[w];
                        s.reminderMinutes = chosen;
                        s.save();
                        d.dismiss();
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
                })
                .setNegativeButton("取消", null)
                .show();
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
        e.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        e.setBackground(Ui.bg(Theme.fillSoft(), 10));
        e.setLayoutParams(Ui.full());
        return e;
    }
}
