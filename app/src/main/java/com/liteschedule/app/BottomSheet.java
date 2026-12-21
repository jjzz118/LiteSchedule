package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 零依赖纯原生底部抽屉（Bottom Sheet）：
 * - 统一全机型弹窗风格（顶部拖拽把手、大圆角、柔和底栏按钮）
 * - 完整物理闭环：上滑淡入、下滑退场、背景蒙层 1:1 实时联动透明度、跟手下拉关闭
 * - 内置零依赖原生感胶囊滑块开关（SwitchPill）
 */
public class BottomSheet {

    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);

    public interface OnSwitchChange {
        void onChange(boolean checked);
    }

    public final Dialog dialog;
    public final LinearLayout body;
    private final View scrim;
    private final LinearLayout sheet;
    private final LinearLayout footer;
    private final boolean cancelable;
    private final float maxDim;
    private boolean dismissing = false;

    private BottomSheet(Activity a, String title, String subtitle, boolean scrollable, final boolean cancelable) {
        this.cancelable = cancelable;
        this.maxDim = Theme.dark() ? 0.60f : 0.40f;
        dialog = new Dialog(a, Theme.dark() ? R.style.BottomSheetDialogDark : R.style.BottomSheetDialogLight) {
            @Override
            public void onBackPressed() {
                if (cancelable) BottomSheet.this.dismiss();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(false);

        final FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setFitsSystemWindows(false);

        // 全屏半透背景遮罩：与抽屉上滑/下滑/跟手拖拽 1:1 同步联动透明度
        scrim = new View(a);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (cancelable) BottomSheet.this.dismiss();
            }
        });
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sheet = Ui.col(a);
        sheet.setBackground(Ui.bgRadii(Theme.card(), 24, 24, 0, 0));
        sheet.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), Ui.dp(20));
        sheet.setClickable(true);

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

        final int screenH = a.getResources().getDisplayMetrics().heightPixels;
        final int baseMaxH = Math.round(screenH * 0.64f);
        final int[] curMaxH = new int[]{baseMaxH};
        final ScrollView[] svRef = new ScrollView[1];

        body = Ui.colFull(a);
        if (scrollable) {
            ScrollView sv = new ScrollView(a);
            svRef[0] = sv;
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body);
            LinearLayout.LayoutParams svLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            svLp.topMargin = Ui.dp(14);
            sv.setLayoutParams(svLp);
            sv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b,
                                           int ol, int ot, int or, int ob) {
                    int limit = curMaxH[0];
                    if (b - t > limit) {
                        ViewGroup.LayoutParams lp = v.getLayoutParams();
                        if (lp.height != limit) {
                            lp.height = limit;
                            v.setLayoutParams(lp);
                        }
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

        FrameLayout.LayoutParams shLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shLp.gravity = Gravity.BOTTOM;
        root.addView(sheet, shLp);

        // 全面屏安全区：背景遮罩铺满顶底全屏（含状态栏与挖孔区），抽屉本体自动避让底部手势条与软键盘
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int topInset = insets.getSystemWindowInsetTop();
                int bottomInset = insets.getSystemWindowInsetBottom();
                sheet.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), Ui.dp(20) + bottomInset);
                // 键盘弹起时动态收敛可滚动区高度，避免抽屉顶部被顶出屏幕上沿
                if (svRef[0] != null) {
                    int totalH = v.getHeight() > 0 ? v.getHeight() : screenH;
                    int avail = Math.max(Ui.dp(140), totalH - topInset - bottomInset - Ui.dp(190));
                    int nextMax = Math.min(baseMaxH, avail);
                    if (nextMax != curMaxH[0]) {
                        curMaxH[0] = nextMax;
                        ViewGroup.LayoutParams lp = svRef[0].getLayoutParams();
                        if (lp.height > nextMax || (lp.height > 0 && bottomInset < Ui.dp(100))) {
                            lp.height = (bottomInset < Ui.dp(100))
                                    ? ViewGroup.LayoutParams.WRAP_CONTENT : nextMax;
                            svRef[0].setLayoutParams(lp);
                        }
                    }
                }
                return insets;
            }
        });
        dialog.setContentView(root);

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.BOTTOM);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                w.setNavigationBarContrastEnforced(false);
            }
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(lp);
            }
            View dv = w.getDecorView();
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!Theme.dark()) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            dv.setSystemUiVisibility(flags);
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
                        scrim.animate().cancel();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = e.getRawY() - startY;
                        if (dy > 0f) {
                            sheet.setTranslationY(dy);
                            float h = Math.max(Ui.dp(200), sheet.getHeight());
                            float progress = Math.min(1f, dy / h);
                            scrim.setAlpha(maxDim * Math.max(0f, 1f - progress));
                        } else {
                            // 向上拉给予轻阻尼，手感更物理
                            sheet.setTranslationY(dy * 0.14f);
                            scrim.setAlpha(maxDim);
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
                            sheet.animate().translationY(0f)
                                    .setDuration(180L).setInterpolator(EASE).withLayer().start();
                            scrim.animate().alpha(maxDim)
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

    /** 统一风格的确认底部抽屉（替代系统 AlertDialog） */
    public static BottomSheet confirm(Activity a, String title, String message,
                                      String cancelText, String okText, boolean danger,
                                      final Runnable onOk) {
        final BottomSheet bs = create(a, title, null, true, true);
        if (message != null && message.length() > 0) {
            TextView tv = Ui.tv(a, message, 13.5f, Theme.text2(), false);
            tv.setLineSpacing(Ui.dp(4), 1f);
            tv.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tv.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tv, Ui.full());
        }
        if (cancelText != null && cancelText.length() > 0) {
            bs.addButton(a, cancelText, false, false, new View.OnClickListener() {
                public void onClick(View v) { bs.dismiss(); }
            });
        }
        bs.addButton(a, okText, true, danger, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                if (onOk != null) onOk.run();
            }
        });
        bs.show();
        return bs;
    }

    /** 统一风格的信息提示抽屉 */
    public static BottomSheet info(Activity a, String title, String message, String okText) {
        return confirm(a, title, message, null, okText != null ? okText : "知道了", false, null);
    }

    /** 统一风格的加载中底部抽屉 */
    public static BottomSheet loading(Activity a, String message) {
        BottomSheet bs = create(a, null, null, false, false);
        LinearLayout row = Ui.rowFull(a);
        row.setPadding(Ui.dp(4), Ui.dp(8), Ui.dp(4), Ui.dp(8));
        ProgressBar pb = new ProgressBar(a);
        row.addView(pb, Ui.lp(Ui.dp(26), Ui.dp(26)));
        TextView tv = Ui.tv(a, message, 14.5f, Theme.text(), true);
        LinearLayout.LayoutParams tlp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(14);
        row.addView(tv, tlp);
        bs.body.addView(row);
        bs.show();
        return bs;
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

    /** 往列表区加一行原地丝滑切换的开关行（零重建闪烁） */
    public static View switchRow(Activity a, final String titleOn, final String titleOff,
                                 final String subOn, final String subOff,
                                 boolean initialOn, final OnSwitchChange cb) {
        final boolean[] state = new boolean[]{initialOn};
        final LinearLayout row = Ui.rowFull(a);
        row.setBackground(Ui.bg(initialOn ? Theme.accentSoft() : Theme.fillSoft(), 14));
        row.setPadding(Ui.dp(14), Ui.dp(13), Ui.dp(14), Ui.dp(13));

        LinearLayout left = Ui.col(a);
        final TextView tvTitle = Ui.tv(a, initialOn ? titleOn : titleOff, 14.5f,
                initialOn ? Theme.accent() : Theme.text(), true);
        left.addView(tvTitle);
        final TextView tvSub = Ui.tv(a, initialOn ? subOn : subOff, 12f, Theme.text3(), false);
        LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(2);
        left.addView(tvSub, slp);
        row.addView(left, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final SwitchPill sw = new SwitchPill(a, initialOn);
        LinearLayout.LayoutParams swLp = Ui.lp(Ui.dp(44), Ui.dp(26));
        swLp.leftMargin = Ui.dp(12);
        row.addView(sw, swLp);

        LinearLayout.LayoutParams rlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Ui.dp(8);
        row.setLayoutParams(rlp);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                state[0] = !state[0];
                boolean on = state[0];
                sw.setChecked(on, true);
                row.setBackground(Ui.bg(on ? Theme.accentSoft() : Theme.fillSoft(), 14));
                tvTitle.setText(on ? titleOn : titleOff);
                tvTitle.setTextColor(on ? Theme.accent() : Theme.text());
                tvSub.setText(on ? subOn : subOff);
                if (cb != null) cb.onChange(on);
            }
        });
        Fx.press(row);
        return row;
    }

    /** 零依赖原生感胶囊滑块开关（轨道渐变 + 滑块圆点 190ms 丝滑滑动，深浅色均高对比） */
    public static class SwitchPill extends FrameLayout {
        private final GradientDrawable track;
        private final GradientDrawable thumbBg;
        private final View thumb;
        private final float travel;
        private float progress;
        private boolean checked;
        private ValueAnimator anim;

        public SwitchPill(Context c, boolean initialOn) {
            super(c);
            this.checked = initialOn;
            this.progress = initialOn ? 1f : 0f;
            this.travel = Ui.dp(18);
            this.track = new GradientDrawable();
            this.track.setShape(GradientDrawable.RECTANGLE);
            this.track.setCornerRadius(Ui.dp(13));
            setBackground(track);

            this.thumbBg = new GradientDrawable();
            this.thumbBg.setShape(GradientDrawable.OVAL);
            thumb = new View(c);
            thumb.setBackground(thumbBg);
            thumb.setElevation(Ui.dp(1.5f));
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(Ui.dp(20), Ui.dp(20));
            tlp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
            tlp.leftMargin = Ui.dp(3);
            addView(thumb, tlp);
            applyVisual(progress);
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean on, boolean animate) {
            checked = on;
            float target = on ? 1f : 0f;
            if (anim != null) anim.cancel();
            if (!animate) {
                progress = target;
                applyVisual(progress);
                return;
            }
            anim = ValueAnimator.ofFloat(progress, target);
            anim.setDuration(190L);
            anim.setInterpolator(EASE);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(ValueAnimator an) {
                    progress = (Float) an.getAnimatedValue();
                    applyVisual(progress);
                }
            });
            anim.start();
        }

        private void applyVisual(float p) {
            int offCol = Theme.c("#D4D9E1", "#353B45");
            int onCol = Theme.accent();
            track.setColor(blendColor(offCol, onCol, p));
            int offThumb = Theme.dark() ? 0xFFDCE1EA : Color.WHITE;
            int onThumb = Theme.accentOn();
            thumbBg.setColor(blendColor(offThumb, onThumb, p));
            thumb.setTranslationX(travel * p);
            float bump = 1f + 0.08f * (float) Math.sin(p * Math.PI);
            thumb.setScaleX(bump);
            thumb.setScaleY(bump);
        }

        private static int blendColor(int c0, int c1, float t) {
            int a = Math.round(Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * t);
            int r = Math.round(Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t);
            int g = Math.round(Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t);
            int b = Math.round(Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t);
            return Color.argb(a, r, g, b);
        }
    }

    public void show() {
        dismissing = false;
        scrim.setVisibility(View.VISIBLE);
        sheet.setVisibility(View.VISIBLE);
        scrim.setAlpha(0f);
        sheet.setAlpha(1f);
        sheet.setTranslationY(Ui.dp(240));
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        sheet.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                try {
                    sheet.getViewTreeObserver().removeOnPreDrawListener(this);
                } catch (Throwable ignored) {
                }
                if (dismissing) return true;
                int h = sheet.getHeight();
                sheet.setTranslationY(h > 0 ? h : Ui.dp(240));
                scrim.animate()
                        .alpha(maxDim)
                        .setDuration(210L)
                        .setInterpolator(EASE)
                        .start();
                sheet.animate()
                        .translationY(0f)
                        .setDuration(230L)
                        .setInterpolator(EASE)
                        .withLayer()
                        .start();
                return true;
            }
        });
    }

    public void dismiss() {
        if (dismissing) return;
        if (!dialog.isShowing()) return;
        dismissing = true;
        // 整块不透明滑出屏幕底边 + 遮罩淡出，避免半透明卡片滞留半空造成关闭残影
        float targetY = Math.max(sheet.getHeight() + Ui.dp(24), Ui.dp(280));
        scrim.animate().cancel();
        scrim.animate()
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(EASE)
                .start();
        sheet.animate().cancel();
        sheet.setAlpha(1f);
        sheet.animate()
                .translationY(targetY)
                .setDuration(175L)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        sheet.setVisibility(View.INVISIBLE);
                        scrim.setVisibility(View.INVISIBLE);
                        try {
                            if (dialog.isShowing()) dialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                    }
                })
                .start();
    }
}
