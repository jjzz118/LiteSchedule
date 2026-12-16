package com.liteschedule.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 零依赖纯原生底部抽屉（Bottom Sheet）：
 * - 统一全机型弹窗风格（顶部拖拽把手、大圆角、柔和底栏按钮）
 * - 完整物理闭环：上滑淡入、下滑退场、按住顶部拖拽直接关闭
 */
public class BottomSheet {

    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);

    public final Dialog dialog;
    public final LinearLayout body;
    private final LinearLayout sheet;
    private final LinearLayout footer;
    private final boolean cancelable;
    private boolean dismissing = false;

    private BottomSheet(Activity a, String title, String subtitle, boolean scrollable, final boolean cancelable) {
        this.cancelable = cancelable;
        dialog = new Dialog(a) {
            @Override
            public void onBackPressed() {
                if (cancelable) BottomSheet.this.dismiss();
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (cancelable && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    int[] loc = new int[2];
                    sheet.getLocationOnScreen(loc);
                    if (event.getRawY() < loc[1]) {
                        BottomSheet.this.dismiss();
                        return true;
                    }
                }
                return super.onTouchEvent(event);
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(false);

        LinearLayout container = Ui.col(a);
        container.setGravity(Gravity.BOTTOM);
        container.setBackgroundColor(Color.TRANSPARENT);

        sheet = Ui.col(a);
        sheet.setBackground(Ui.bgRadii(Theme.card(), 24, 24, 0, 0));
        sheet.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), Ui.dp(20));

        // 顶部拖拽区：把手 + 标题（支持按住往下拖直接关闭）
        LinearLayout dragHeader = Ui.colFull(a);
        dragHeader.setPadding(0, Ui.dp(4), 0, Ui.dp(2));

        View handle = new View(a);
        handle.setBackground(Ui.bg(Theme.c("#D8DCE2", "#3A404A"), 2));
        LinearLayout.LayoutParams hlp = Ui.lp(Ui.dp(38), Ui.dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Ui.dp(14);
        dragHeader.addView(handle, hlp);

        if (title != null && title.length() > 0) {
            TextView tvTitle = Ui.tv(a, title, 18f, Theme.text(), true);
            dragHeader.addView(tvTitle, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (subtitle != null && subtitle.length() > 0) {
            TextView tvSub = Ui.tv(a, subtitle, 12.5f, Theme.text3(), false);
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(4);
            dragHeader.addView(tvSub, slp);
        }
        if (cancelable) attachDragToDismiss(dragHeader);
        sheet.addView(dragHeader);

        body = Ui.colFull(a);
        if (scrollable) {
            ScrollView sv = new ScrollView(a);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body);
            final int maxH = Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.64f);
            LinearLayout.LayoutParams svLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            svLp.topMargin = Ui.dp(14);
            sv.setLayoutParams(svLp);
            sv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b,
                                           int ol, int ot, int or, int ob) {
                    if (b - t > maxH) {
                        ViewGroup.LayoutParams lp = v.getLayoutParams();
                        lp.height = maxH;
                        v.setLayoutParams(lp);
                    }
                }
            });
            sheet.addView(sv);
        } else {
            LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(14);
            sheet.addView(body, blp);
        }

        footer = Ui.rowFull(a);
        footer.setVisibility(View.GONE);
        LinearLayout.LayoutParams flp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Ui.dp(18);
        sheet.addView(footer, flp);

        container.addView(sheet, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(container);

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(Theme.dark() ? 0.62f : 0.42f);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void attachDragToDismiss(View dragArea) {
        dragArea.setOnTouchListener(new View.OnTouchListener() {
            private float startY;
            private long startAt;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = e.getRawY();
                        startAt = System.currentTimeMillis();
                        sheet.animate().cancel();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = e.getRawY() - startY;
                        if (dy > 0f) {
                            sheet.setTranslationY(dy);
                            float h = Math.max(Ui.dp(200), sheet.getHeight());
                            sheet.setAlpha(Math.max(0.35f, 1f - dy / (h * 1.4f)));
                        } else {
                            // 向上拉给予轻阻尼，手感更物理
                            sheet.setTranslationY(dy * 0.14f);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float totalDy = e.getRawY() - startY;
                        long dt = Math.max(1L, System.currentTimeMillis() - startAt);
                        float velocity = totalDy / dt; // px/ms
                        if (totalDy > Ui.dp(72) || (totalDy > Ui.dp(28) && velocity > 0.55f)) {
                            Fx.haptic(v);
                            dismiss();
                        } else {
                            sheet.animate().translationY(0f).alpha(1f)
                                    .setDuration(180L).setInterpolator(EASE).start();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    public static BottomSheet create(Activity a, String title) {
        return new BottomSheet(a, title, null, true, true);
    }

    public static BottomSheet create(Activity a, String title, String subtitle, boolean scrollable, boolean cancelable) {
        return new BottomSheet(a, title, subtitle, scrollable, cancelable);
    }

    /** 往底栏添加一个等宽胶囊按钮（primary=true 走主题强调色，danger=true 走警示色，否则次要柔和底） */
    public TextView addButton(Activity a, String label, boolean primary, boolean danger,
                              final View.OnClickListener click) {
        footer.setVisibility(View.VISIBLE);
        int bg = primary ? (danger ? Theme.danger() : Theme.accent()) : Theme.fillSoft();
        int fg = primary ? (danger ? Color.WHITE : Theme.accentOn())
                : (danger ? Theme.danger() : Theme.text());
        TextView btn = Ui.tv(a, label, 14f, fg, true);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.bg(bg, 14));
        btn.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(12), Ui.dp(12));
        LinearLayout.LayoutParams lp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (footer.getChildCount() > 0) lp.leftMargin = Ui.dp(10);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                if (click != null) click.onClick(v);
            }
        });
        Fx.press(btn);
        footer.addView(btn, lp);
        return btn;
    }

    /** 往列表区加一行清爽可点选项 */
    public static View optionRow(Activity a, String title, String sub, boolean active,
                                 final View.OnClickListener click) {
        LinearLayout row = Ui.rowFull(a);
        row.setBackground(Ui.bg(active ? Theme.accentSoft() : Theme.fillSoft(), 14));
        row.setPadding(Ui.dp(14), Ui.dp(13), Ui.dp(14), Ui.dp(13));

        LinearLayout left = Ui.col(a);
        left.addView(Ui.tv(a, title, 14.5f, active ? Theme.accent() : Theme.text(), true));
        if (sub != null && sub.length() > 0) {
            TextView tvSub = Ui.tv(a, sub, 12f, Theme.text3(), false);
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(2);
            left.addView(tvSub, slp);
        }
        row.addView(left, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (active) {
            TextView chk = Ui.tv(a, "✓", 15f, Theme.accent(), true);
            row.addView(chk);
        }
        LinearLayout.LayoutParams rlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Ui.dp(8);
        row.setLayoutParams(rlp);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                if (click != null) click.onClick(v);
            }
        });
        Fx.press(row);
        return row;
    }

    public void show() {
        dismissing = false;
        sheet.setAlpha(0f);
        sheet.setTranslationY(Ui.dp(42));
        dialog.show();
        sheet.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(EASE)
                .withLayer()
                .start();
    }

    public void dismiss() {
        if (dismissing) return;
        if (!dialog.isShowing()) return;
        dismissing = true;
        float targetY = Math.max(Ui.dp(96), sheet.getHeight() * 0.45f);
        sheet.animate().cancel();
        sheet.animate()
                .translationY(targetY)
                .alpha(0f)
                .setDuration(175L)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        try {
                            if (dialog.isShowing()) dialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                    }
                })
                .start();
    }
}
