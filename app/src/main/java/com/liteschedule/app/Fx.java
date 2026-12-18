package com.liteschedule.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * 动效工具：全 App 统一的几套入场 / 按压 / 进度 / 底栏动画。
 *
 * 2.32.18 起针对「每段动画单独看没问题、连起来就卡」做了五件事：
 *
 *  1. 只有一条缓动曲线（Material 标准减速 0.2,0,0,1）和几档固定时长。
 *     以前入场、翻周、按压各用各的插值器，交界处速度对不上就显得一顿一顿。
 *
 *  2. 动属性动画一律开硬件层（withLayer / LAYER_TYPE_HARDWARE）。
 *     动画期间内容只栅格化一次，之后每帧只是合成一张贴图，
 *     阴影、圆角、文字都不用重画。
 *
 *  3. 入场动画等这一轮布局算完（OnPreDraw）再启动。
 *     以前在 addView 之前就 start，头几帧要和新页的 measure/layout 抢同一帧，开场必掉帧。
 *
 *  4. 透明度整页只做一次，页内条目只位移。
 *     透明度小于 1 的 ViewGroup 会被整棵子树离屏渲染，列表一多就是一帧里叠七八层。
 *
 *  5. 按压缩放改用独立的 ValueAnimator。
 *     以前和入场动画共用 ViewPropertyAnimator，手指按下时会把入场动画重置到新时长。
 *
 * 全部走系统动画器，不依赖任何动画库。
 * 入场动画只做「透明度 + 位移」，不动尺寸，所以不会影响布局测量。
 */
public class Fx {

    /** 全 App 唯一的缓动曲线：起步快、收尾长 */
    public static final Interpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);

    /** 换页 / 入场 */
    public static final long D_IN = 200L;
    /** 跨页推拉 */
    public static final long D_PAGE = 280L;
    /** 按压：按下 */
    public static final long D_PRESS_DOWN = 70L;
    /** 按压：松开 */
    public static final long D_PRESS_UP = 150L;
    /** 底栏换色 */
    public static final long D_NAV = 160L;

    /* ------------------------------------------------------------------ */
    /* 入场                                                                  */
    /* ------------------------------------------------------------------ */

    /** 整页淡入。透明度一整页只做这一次，页内任何东西都不再单独动。 */
    public static void fadeIn(final View v, final long delayMs) {
        if (v == null) return;
        v.setAlpha(0f);
        afterLayout(v, delayMs, new Runnable() {
            public void run() {
                v.animate().alpha(1f)
                        .setDuration(D_IN)
                        .setInterpolator(EASE)
                        .withLayer()
                        .start();
            }
        }, null);
        safety(v, delayMs + D_IN + 250L);
    }

    /** 整页淡出，结束后回调（调用方在回调里摘掉旧页） */
    public static void fadeOut(final View v, final Runnable end) {
        if (v == null) {
            if (end != null) end.run();
            return;
        }
        v.animate().cancel();
        v.animate().alpha(0f)
                .setDuration(D_IN)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        v.setAlpha(1f);      // 万一这页又被复用，别留一个透明的
                        if (end != null) end.run();
                    }
                })
                .start();
    }

    /**
     * 空间层级缩放转场（今日 ↔ 周课表）：
     * - zoomOut = true（今日 → 周课表，视角拉远）：旧页顺势缩小淡出，新页从 1.07x 轻落到 1.0x 并淡入；
     * - zoomOut = false（周课表 → 今日，视角拉近）：旧页顺势放大淡出，新页从 0.93x 轻展到 1.0x 并淡入。
     */
    public static void zoomSwap(final View old, final View nv, final boolean zoomOut, final Runnable end) {
        if (nv == null) {
            if (end != null) end.run();
            return;
        }
        final float inStart = zoomOut ? 1.07f : 0.93f;
        final float curOldScale = (old != null && old.getScaleX() > 0.1f) ? old.getScaleX() : 1f;
        final float outEnd = zoomOut
                ? Math.min(0.88f, curOldScale * 0.92f)
                : Math.max(1.12f, curOldScale * 1.08f);
        nv.setAlpha(0f);
        nv.setScaleX(inStart);
        nv.setScaleY(inStart);
        afterLayout(nv, 0L, new Runnable() {
            public void run() {
                if (old != null) {
                    old.animate().cancel();
                    old.animate()
                            .scaleX(outEnd).scaleY(outEnd)
                            .alpha(0f)
                            .setDuration(200L)
                            .setInterpolator(EASE)
                            .withLayer()
                            .withEndAction(new Runnable() {
                                public void run() {
                                    old.setScaleX(1f);
                                    old.setScaleY(1f);
                                    old.setAlpha(1f);
                                    if (end != null) end.run();
                                }
                            }).start();
                } else if (end != null) {
                    end.run();
                }
                nv.animate()
                        .scaleX(1f).scaleY(1f)
                        .alpha(1f)
                        .setDuration(230L)
                        .setInterpolator(EASE)
                        .withLayer()
                        .start();
            }
        }, new Runnable() {
            public void run() {
                nv.setAlpha(1f);
                nv.setScaleX(1f);
                nv.setScaleY(1f);
                if (old != null) {
                    old.setScaleX(1f);
                    old.setScaleY(1f);
                    old.setAlpha(1f);
                }
                if (end != null) end.run();
            }
        });
    }

    /**
     * 跨页推拉：旧页按方向滑出，新页从同一侧滑进来，结束后回调。
     *
     * 两页都开硬件层，滑的过程中不再重画内容，只合成贴图；
     * 旧页上残留的入场动画先清掉，免得它一边滑一边还在淡入。
     *
     * @param dir +1 表示新页从右边来（旧页往左走），-1 相反
     */
    public static void cross(final View old, final View nv, final int dir,
                             final float shift, final Runnable end) {
        nv.setAlpha(1f);
        nv.setTranslationX(dir > 0 ? shift : -shift);
        if (old != null) {
            old.animate().cancel();
            old.animate().translationX(dir > 0 ? -shift : shift)
                    .setDuration(D_PAGE)
                    .setInterpolator(EASE)
                    .withLayer()
                    .start();
        }
        nv.animate().translationX(0f)
                .setDuration(D_PAGE)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        if (end != null) end.run();
                    }
                })
                .start();
    }

    /**
     * 同层内容换一批：旧内容往一侧滑出一小段并淡出，新内容从另一侧滑入并淡入。
     *
     * 给「翻周」用。整屏推拉会把翻周条和头部一起带走，两张整屏各开一层硬件层，
     * 位移又是整屏宽，看着像整屏被推走，而不是「换了一周」。
     * 这里只动内容本身，位移只有一小段、重叠面积大，轻得多也顺得多。
     *
     * @param dir +1 表示新内容从右边来，-1 相反
     */
    public static void swap(final View old, final View nv, final int dir,
                            final float shift, final long dur, final Runnable end) {
        if (old == null) {
            if (end != null) end.run();
            return;
        }
        nv.setAlpha(0f);
        nv.setTranslationX(dir > 0 ? shift : -shift);
        afterLayout(nv, 0L, new Runnable() {
            public void run() {
                old.animate().cancel();
                old.animate().translationX(dir > 0 ? -shift : shift).alpha(0f)
                        .setDuration(dur).setInterpolator(EASE).withLayer().start();
                nv.animate().translationX(0f).alpha(1f)
                        .setDuration(dur).setInterpolator(EASE).withLayer()
                        .withEndAction(new Runnable() {
                            public void run() {
                                old.setAlpha(1f);
                                old.setTranslationX(0f);
                                if (end != null) end.run();
                            }
                        }).start();
            }
        }, new Runnable() {
            public void run() {
                // 一直没被画出来：别留一个透明的新内容
                nv.setAlpha(1f);
                nv.setTranslationX(0f);
                if (end != null) end.run();
            }
        });
    }

    /* ------------------------------------------------------------------ */
    /* 折叠展开                                                              */
    /* ------------------------------------------------------------------ */

    /**
     * 展开一块内容：高度从 0 撑到实际高度，同时淡入。
     *
     * 以前点「展开」是整页重建，内容瞬间出现、整页还会闪一下。
     * 这里先把 View 按原样量一遍拿到目标高度，再把高度压回 0 往上撑，
     * 撑完把 LayoutParams 还原成 WRAP_CONTENT，免得以后内容变了高度还锁着。
     */
    public static void expand(final View v) {
        if (v == null) return;
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null) return;
        // 页面刚重建完时这一块还没量过，先等布局走完再量，不然量出来是 0
        afterLayout(v, 0L, new Runnable() {
            public void run() {
                int w = v.getWidth();
                if (w <= 0) w = Ui.dp(360);
                v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                final int target = v.getMeasuredHeight();
                if (target <= 0) return;
                lp.height = 0;
                v.setAlpha(0f);
                v.requestLayout();
                ValueAnimator a = ValueAnimator.ofInt(0, target);
                a.setDuration(D_PAGE);
                a.setInterpolator(EASE);
                a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(ValueAnimator an) {
                        int h = (Integer) an.getAnimatedValue();
                        lp.height = h;
                        v.setAlpha(Math.min(1f, h / (float) target * 1.4f));
                        v.requestLayout();
                    }
                });
                a.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator an) {
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        v.setAlpha(1f);
                        v.requestLayout();
                    }

                    @Override
                    public void onAnimationCancel(Animator an) {
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        v.setAlpha(1f);
                        v.requestLayout();
                    }
                });
                a.start();
            }
        }, new Runnable() {
            public void run() {
                // 一直没被画出来：保持原样，别留一个高度为 0 的空块
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setAlpha(1f);
            }
        });
    }

    /** 收起一块内容：高度压到 0，结束后回调（调用方在回调里摘掉内容） */
    public static void collapse(final View v, final Runnable end) {
        if (v == null) {
            if (end != null) end.run();
            return;
        }
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        final int from = v.getHeight();
        if (lp == null || from <= 0) {
            if (end != null) end.run();
            return;
        }
        ValueAnimator a = ValueAnimator.ofInt(from, 0);
        a.setDuration(D_PAGE - 60L);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                int h = (Integer) an.getAnimatedValue();
                lp.height = h;
                v.setAlpha(Math.max(0f, h / (float) from));
                v.requestLayout();
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setAlpha(1f);
                if (end != null) end.run();
            }

            @Override
            public void onAnimationCancel(Animator an) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setAlpha(1f);
                if (end != null) end.run();
            }
        });
        a.start();
    }

    /* ------------------------------------------------------------------ */
    /* 局部小动效                                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 文字换值：旧字淡出、新字淡入并上移一小段。
     *
     * 设置页里的开关状态、档位名、百分比以前都是 setText 硬切，
     * 数字一跳一跳的；换成这一下才像「值变了」。
     */
    public static void swapText(final TextView tv, final String to) {
        if (tv == null || to == null) return;
        if (to.equals(tv.getText().toString())) return;
        tv.animate().cancel();
        tv.animate().alpha(0f)
                .setDuration(90L)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        tv.setText(to);
                        tv.setTranslationY(Ui.dp(5));
                        tv.animate().alpha(1f).translationY(0f)
                                .setDuration(D_IN)
                                .setInterpolator(EASE)
                                .withLayer()
                                .start();
                    }
                })
                .start();
    }

    /** 选中反馈：从 0.82 弹回 1。用在颜色圆点、选项这一类「刚被选中」的控件上 */
    public static void pop(final View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(0.82f);
        v.setScaleY(0.82f);
        v.animate().scaleX(1f).scaleY(1f)
                .setDuration(D_PRESS_UP + 60L)
                .setInterpolator(EASE)
                .withLayer()
                .start();
    }

    /**
     * 等这一轮布局算完再启动动画。
     * 直接 start 的话，动画的头几帧要和新页的 measure/layout 抢同一帧，一开场就掉帧。
     *
     * 视图还没挂到窗口上时（页面是先搭好再 addView 的），监听器先挂在游离的
     * ViewTreeObserver 上，attach 时系统会把它并进窗口的那一棵，不用手动搬。
     *
     * @param bail 视图一直没被画出来时走的兜底
     */
    private static void afterLayout(final View v, final long delayMs, final Runnable start,
                                    final Runnable bail) {
        v.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            private int frames = 0;

            public boolean onPreDraw() {
                if (v.getParent() == null || !v.isAttachedToWindow() || ++frames > 6) {
                    // 已经被摘掉了 / 一直没被画：直接落终态，别留一个透明的 View 在页面上
                    if (bail != null) bail.run();
                    else {
                        v.setAlpha(1f);
                        v.setTranslationY(0f);
                    }
                    detach(v, this);
                    return true;
                }
                if (v.getWidth() <= 0 && v.getHeight() <= 0) return true;   // 还没量过，再等一帧
                detach(v, this);
                if (delayMs > 0) v.postDelayed(start, delayMs);
                else start.run();
                return true;
            }
        });
    }

    private static void detach(View v, ViewTreeObserver.OnPreDrawListener l) {
        try {
            v.getViewTreeObserver().removeOnPreDrawListener(l);
        } catch (Throwable ignored) {
            // 观察器已经被系统回收：监听器随之失效，不用管
        }
    }

    /**
     * 兜底：万一这个 View 一直没被绘制（父级 GONE、或者页面立刻又被换掉），
     * onPreDraw 永远不触发，透明度就会永远停在 0。延时把它落回终态。
     */
    private static void safety(final View v, long atMs) {
        v.postDelayed(new Runnable() {
            public void run() {
                if (v.getAlpha() < 0.999f) v.setAlpha(1f);
                if (Math.abs(v.getTranslationY()) > 0.01f) v.setTranslationY(0f);
            }
        }, atMs);
    }

    /* ------------------------------------------------------------------ */
    /* 底栏                                                                  */
    /* ------------------------------------------------------------------ */

    /**
     * 底栏图标 + 文字换色。
     * 调用方先调 begin 取走旧色、再直接 set 成目标色，最后调 play 补上过渡，
     * 让底栏和正在换的页面是同一个节奏，而不是页面还在滑、底栏已经跳完。
     */
    public static int navFrom(TextView label) {
        return label == null ? 0 : label.getCurrentTextColor();
    }

    public static void navTint(final ImageView icon, final TextView label, final int from, final int to) {
        if (icon == null || label == null || from == to) return;
        ValueAnimator a = ValueAnimator.ofArgb(from, to);
        a.setDuration(D_NAV);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                int c = (Integer) an.getAnimatedValue();
                icon.setColorFilter(c);
                label.setTextColor(c);
            }
        });
        a.start();
    }

    /** 底栏选中指示条：从中间往两边拉出来 */
    public static void navInd(final View ind) {
        if (ind == null) return;
        ind.animate().cancel();
        ind.setScaleX(0.2f);
        ind.setAlpha(0.3f);
        ind.animate().scaleX(1f).alpha(1f)
                .setDuration(D_NAV + 40L)
                .setInterpolator(EASE)
                .withLayer()
                .start();
    }

    /* ------------------------------------------------------------------ */
    /* 按压                                                                  */
    /* ------------------------------------------------------------------ */

    /** 正在跑的按压缩放，每个 View 记一份，重入时打断上一段 */
    private static final WeakHashMap<View, ValueAnimator> PRESS =
            new WeakHashMap<View, ValueAnimator>();

    /**
     * 按压反馈：按下缩到 0.975，松开回到 1。
     *
     * 不走 ViewPropertyAnimator —— 那个和入场动画共用一套动画器，
     * 手指按下时会把正在跑的入场动画重置到新时长，画面会跳一下。
     * 这里用独立的 ValueAnimator 只改 scaleX/scaleY，谁也不干扰谁。
     *
     * 手指一旦滑出触摸容差（说明用户在滚动列表），立刻收回缩放，不再跟着手指抖。
     *
     * 返回 false 不吃掉事件，onClick 照常触发，滚动也不受影响。
     */
    public static void press(final View v) {
        if (v == null) return;
        final int slop = ViewConfiguration.get(v.getContext()).getScaledTouchSlop();
        v.setOnTouchListener(new View.OnTouchListener() {
            private float x0, y0;
            private boolean armed;

            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x0 = e.getRawX();
                        y0 = e.getRawY();
                        armed = true;
                        scaleTo(view, 0.975f, D_PRESS_DOWN);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (armed && (Math.abs(e.getRawX() - x0) > slop
                                || Math.abs(e.getRawY() - y0) > slop)) {
                            armed = false;
                            scaleTo(view, 1f, D_PRESS_UP);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        armed = false;
                        scaleTo(view, 1f, D_PRESS_UP);
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    private static void scaleTo(final View v, float to, long dur) {
        ValueAnimator prev = PRESS.get(v);
        if (prev != null) prev.cancel();
        float from = v.getScaleX();
        if (Math.abs(from - to) < 0.0005f) return;
        // 缩放期间挂一层硬件层：内容只栅格化一次，不然每帧都要连阴影一起重画
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(dur);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                float f = (Float) an.getAnimatedValue();
                v.setScaleX(f);
                v.setScaleY(f);
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                // 只收层，不要把 scale 拉回 1：按下那一段结束时手指还按着，缩放必须停在 0.975
                v.setLayerType(View.LAYER_TYPE_NONE, null);
            }

            @Override
            public void onAnimationCancel(Animator an) {
                v.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        PRESS.put(v, a);
        a.start();
    }

    /* ------------------------------------------------------------------ */
    /* 进度 / 呼吸                                                          */
    /* ------------------------------------------------------------------ */

    /** 进度条从 0 走到 to。调用方负责把 View 高度留够。 */
    public static void bar(final BarView bv, final float to, final int color) {
        if (bv == null) return;
        ValueAnimator a = ValueAnimator.ofFloat(0f, Math.max(0f, Math.min(1f, to)));
        a.setDuration(420L);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                bv.set((Float) an.getAnimatedValue(), color);
            }
        });
        a.start();
    }

    /** 轻触觉震动反馈（切换 Tab、选择日期、开关与选项点按） */
    public static void haptic(View v) {
        if (v == null) return;
        try {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK,
                    HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Throwable ignored) {
        }
    }

    /** 图标/按钮轻弹性回弹：0.86 → 1.07 → 1.0 */
    public static void bounce(final View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(0.86f);
        v.setScaleY(0.86f);
        v.animate().scaleX(1.07f).scaleY(1.07f)
                .setDuration(110L)
                .setInterpolator(EASE)
                .withLayer()
                .withEndAction(new Runnable() {
                    public void run() {
                        v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(140L)
                                .setInterpolator(EASE)
                                .withLayer()
                                .start();
                    }
                })
                .start();
    }

    /** 卡片错峰轻浮入场：轻微上移 10dp + 淡入 */
    public static void stagger(final View v, final long delayMs) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationY(Ui.dp(10));
        afterLayout(v, delayMs, new Runnable() {
            public void run() {
                v.animate().alpha(1f).translationY(0f)
                        .setDuration(220L)
                        .setInterpolator(EASE)
                        .withLayer()
                        .start();
            }
        }, null);
        safety(v, delayMs + 480L);
    }

    /** 正在上课红点外圈的扩散呼吸波纹 */
    public static ValueAnimator pulseRing(final View ring) {
        ring.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(1700L);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                float p = (Float) an.getAnimatedValue();
                float s = 1f + p * 1.15f;
                ring.setScaleX(s);
                ring.setScaleY(s);
                ring.setAlpha((1f - p) * 0.55f);
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                ring.setScaleX(1f);
                ring.setScaleY(1f);
                ring.setAlpha(0f);
                ring.setLayerType(View.LAYER_TYPE_NONE, null);
            }

            @Override
            public void onAnimationCancel(Animator an) {
                ring.setScaleX(1f);
                ring.setScaleY(1f);
                ring.setAlpha(0f);
                ring.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        a.start();
        return a;
    }

    /**
     * 无限循环的呼吸闪烁，返回动画对象以便页面重建时停掉。
     *
     * 红点单独挂一层硬件层：呼吸期间只有这张小贴图在变，
     * 整个窗口不用每帧重画。
     */
    public static ObjectAnimator breathe(final View v) {
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        ObjectAnimator a = ObjectAnimator.ofFloat(v, "alpha", 1f, 0.3f, 1f);
        a.setDuration(1700L);
        a.setRepeatCount(ObjectAnimator.INFINITE);
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                v.setAlpha(1f);
                v.setLayerType(View.LAYER_TYPE_NONE, null);
            }

            @Override
            public void onAnimationCancel(Animator an) {
                v.setAlpha(1f);
                v.setLayerType(View.LAYER_TYPE_NONE, null);
            }
        });
        a.start();
        return a;
    }
}
