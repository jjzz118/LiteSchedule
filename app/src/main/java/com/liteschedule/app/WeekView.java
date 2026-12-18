package com.liteschedule.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;

/**
 * 周课表网格（v4.0 单画布 120Hz 长卷引擎）：
 * - 左侧 1..N 节时间列纹丝不动，右侧 7 天表头与课程格子在同一张连续 Canvas 长卷上无缝平推；
 * - 使用原生 VelocityTracker + OverScroller 承接手指真实初速度，零残影、零重建顿挫；
 * - 支持双指捏合缩放 / 双击复位、点空白格加课、长按课程仅本周临时改教室/标停课/记便签。
 */
public class WeekView extends View {

    public interface OnCourseClick {
        void onClick(Store.Course c);
    }

    public interface OnCourseLongClick {
        void onLongClick(Store.Course c, int week);
    }

    public interface OnWeekChanged {
        void onChanged(int newWeek);
    }

    public interface OnEmptySlotClick {
        void onEmpty(int day, int period);
    }

    public interface OnZoomToToday {
        /** 双指放大进入今日页：focusDay 为双指落点所在星期（1..7，0 表示非日期列），week 为当前周 */
        void onZoomToToday(int focusDay, int week);
    }

    /** 单周预缓存快照：确保 120Hz 滑动绘制期间零 SimpleDateFormat / Calendar 分配 */
    private static class WeekSlice {
        int week = -1;
        int todayDow = 0;
        @SuppressWarnings("unchecked")
        final ArrayList<Store.Course>[] days = new ArrayList[7];
        final String[] dateMd = new String[7];
        ArrayList<ScheduleCompare.FreeSlot> compareSlots = null;
    }

    private Store S;
    private int week = 1;
    private Store.ScheduleProfile compareProfile = null;
    private OnCourseClick listener;
    private OnCourseLongClick longClickListener;
    private OnWeekChanged weekChangedListener;
    private OnEmptySlotClick emptyListener;
    private OnZoomToToday zoomToTodayListener;
    /** 空间缩放时联动放大整个周课表平面（含顶栏），未设置时退回缩放自身 */
    private View zoomTarget = null;

    private WeekSlice slicePrev = null;
    private WeekSlice sliceCurr = new WeekSlice();
    private WeekSlice sliceNext = null;
    private int customJumpTarget = -1;

    private final ScaleGestureDetector scaleDetector;
    private boolean didScale = false;
    private float zoomAcc = 1f;
    private boolean zoomTriggered = false;
    private int zoomFocusDay = 0;

    private final OverScroller scroller;
    private VelocityTracker velocityTracker;
    /** 右侧 7 天长卷的水平滚动偏移（px）：< 0 向左拉出下周，> 0 向右拉出上周 */
    private float swipeOffset = 0f;
    private int pendingDelta = 0;

    private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rc = new RectF();
    private final Calendar nowCal = Calendar.getInstance();

    private float leftW, headH, rowH, cellW;
    private float ts = 1f, cs = 1f, hs = 1f;

    private float offX = 0f, offY = 0f;
    private float maxOffX = 0f, maxOffY = 0f;
    private float downX, downY, lastX, lastY;
    private float downRawX, downRawY;
    private boolean dragging = false;
    private boolean swipingWeek = false;
    private boolean longPressed = false;
    private long lastTapAt = 0L;
    private float lastTapX, lastTapY;
    private final float slop;
    private final float flingMinVel;

    private int cText, cText2, cText3, cLine, cAccent, cBg;
    private int liveNowMin = -1;

    private int flashMode = 0;
    private final RectF flashRect = new RectF();
    private float flashAlpha = 0f;
    private ValueAnimator flashAnim;

    private final Runnable longPressRun = new Runnable() {
        public void run() {
            if (dragging || didScale || swipingWeek || longClickListener == null || S == null) return;
            Store.Course hit = courseAt(downX + offX, downY + offY);
            if (hit != null) {
                longPressed = true;
                Fx.haptic(WeekView.this);
                longClickListener.onLongClick(hit, week);
            }
        }
    };

    public WeekView(Context c) {
        super(c);
        cText = Theme.c("#2A2F36", "#E6E9EE");
        cText2 = Theme.c("#8F959E", "#8A9099");
        cText3 = Theme.c("#B8BFC8", "#6E747C");
        cLine = Theme.c("#EAEDF2", "#262B33");
        cAccent = Theme.accent();
        cBg = Theme.bg();
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setColor(cLine);
        dashPaint.setStrokeWidth(Math.max(1f, Ui.density * 0.6f));
        dashPaint.setPathEffect(new DashPathEffect(new float[]{Ui.dp(3.5f), Ui.dp(4.5f)}, 0f));

        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        flingMinVel = Ui.dp(240);
        scroller = new OverScroller(c, Fx.EASE);

        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                if (S == null) return false;
                removeCallbacks(longPressRun);
                View zt = zoomView();
                zt.animate().cancel();
                if (swipingWeek && swipeOffset != 0f) {
                    swipeOffset = 0f;
                    invalidate();
                }
                didScale = true;
                dragging = false;
                swipingWeek = false;
                zoomAcc = 1f;
                zoomTriggered = false;
                zoomFocusDay = 0;
                float fx = d.getFocusX();
                float fy = d.getFocusY();
                if (fx > leftW && cellW > 0f) {
                    int day = (int) ((fx + offX - leftW) / cellW) + 1;
                    if (day >= 1 && day <= 7) zoomFocusDay = day;
                }
                zt.setPivotX(zt == WeekView.this ? fx : (getLeft() + fx));
                zt.setPivotY(zt == WeekView.this ? fy : (getTop() + fy));
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (S == null || zoomTriggered) return true;
                View zt = zoomView();
                zoomAcc = Math.max(0.92f, Math.min(1.42f, zoomAcc * d.getScaleFactor()));
                if (zoomAcc >= 1f) {
                    float vis = 1f + (zoomAcc - 1f) * 0.65f;
                    zt.setScaleX(vis);
                    zt.setScaleY(vis);
                    float progress = Math.min(1f, (zoomAcc - 1f) / 0.24f);
                    zt.setAlpha(1f - progress * 0.30f);
                    if (zoomAcc >= 1.22f && zoomToTodayListener != null) {
                        zoomTriggered = true;
                        Fx.haptic(WeekView.this);
                        zoomToTodayListener.onZoomToToday(zoomFocusDay, week);
                    }
                } else {
                    float vis = 1f - (1f - zoomAcc) * 0.16f;
                    zt.setScaleX(vis);
                    zt.setScaleY(vis);
                    zt.setAlpha(1f);
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (zoomTriggered) return;
                if (zoomAcc >= 1.13f && zoomToTodayListener != null) {
                    zoomTriggered = true;
                    Fx.haptic(WeekView.this);
                    zoomToTodayListener.onZoomToToday(zoomFocusDay, week);
                } else {
                    zoomView().animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(180L).setInterpolator(Fx.EASE).start();
                }
            }
        });
    }

    private View zoomView() {
        return zoomTarget != null ? zoomTarget : this;
    }

    public void setZoomTarget(View target) {
        this.zoomTarget = target;
    }

    public void setOnWeekChanged(OnWeekChanged l) {
        this.weekChangedListener = l;
    }

    public void setOnCourseLongClick(OnCourseLongClick l) {
        this.longClickListener = l;
    }

    public void setOnEmptySlotClick(OnEmptySlotClick l) {
        this.emptyListener = l;
    }

    public void setOnZoomToToday(OnZoomToToday l) {
        this.zoomToTodayListener = l;
    }

    public void setCompareProfile(Store.ScheduleProfile p) {
        this.compareProfile = p;
        rebuildSlices();
        invalidate();
    }

    public void bind(Store s, int week, OnCourseClick l) {
        this.S = s;
        if (s != null && (s.weekRowScale != 100 || s.weekColScale != 100)) {
            s.weekRowScale = 100;
            s.weekColScale = 100;
        }
        this.week = Math.max(1, Math.min(s.totalWeeks, week));
        this.listener = l;
        this.offX = 0f;
        this.offY = 0f;
        this.swipeOffset = 0f;
        this.pendingDelta = 0;
        this.customJumpTarget = -1;
        this.zoomTriggered = false;
        this.zoomAcc = 1f;
        setScaleX(1f);
        setScaleY(1f);
        setAlpha(1f);
        scroller.forceFinished(true);
        rebuildSlices();
        invalidate();
    }

    public void refreshData() {
        rebuildSlices();
        invalidate();
    }

    /** 按钮点击或周次选择器平滑滑到指定周（与手势共用同一单画布 120Hz 引擎） */
    public void animateToWeek(int targetWeek) {
        if (S == null) return;
        int clamped = Math.max(1, Math.min(S.totalWeeks, targetWeek));
        finishScrollImmediately();
        if (clamped == week) return;
        float gridW = Math.max(1f, getWidth() - leftW);
        if (gridW <= 10f) {
            week = clamped;
            rebuildSlices();
            invalidate();
            if (weekChangedListener != null) weekChangedListener.onChanged(week);
            return;
        }
        int dir = clamped > week ? 1 : -1;
        if (dir > 0) {
            sliceNext = buildSlice(clamped);
        } else {
            slicePrev = buildSlice(clamped);
        }
        customJumpTarget = clamped;
        pendingDelta = dir;
        int targetX = dir > 0 ? -Math.round(gridW) : Math.round(gridW);
        scroller.startScroll(0, 0, targetX, 0, 220);
        postInvalidateOnAnimation();
    }

    public void resetZoom() {
        offX = 0f;
        offY = 0f;
        invalidate();
    }

    private void rebuildSlices() {
        if (S == null) return;
        sliceCurr = buildSlice(week);
        slicePrev = week > 1 ? buildSlice(week - 1) : null;
        sliceNext = week < S.totalWeeks ? buildSlice(week + 1) : null;
    }

    private WeekSlice buildSlice(int wk) {
        WeekSlice sl = new WeekSlice();
        sl.week = wk;
        Date now = new Date();
        int todayWk = S.weekOf(now);
        sl.todayDow = (todayWk == wk) ? Store.dayIndex(now) : 0;
        for (int d = 1; d <= 7; d++) {
            sl.days[d - 1] = S.coursesOn(d, wk);
            sl.dateMd[d - 1] = Store.mdText(S.dateOf(wk, d));
        }
        if (compareProfile != null) {
            sl.compareSlots = ScheduleCompare.findCommonFree(S, compareProfile, wk);
        }
        return sl;
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            swipeOffset = scroller.getCurrX();
            postInvalidateOnAnimation();
        } else if (pendingDelta != 0) {
            commitWeekTurn();
        }
    }

    private void finishScrollImmediately() {
        if (!scroller.isFinished()) {
            scroller.abortAnimation();
        }
        if (pendingDelta != 0) {
            commitWeekTurn();
        } else if (Math.abs(swipeOffset) > 0.5f) {
            swipeOffset = 0f;
            invalidate();
        }
    }

    private void commitWeekTurn() {
        int delta = pendingDelta;
        pendingDelta = 0;
        swipeOffset = 0f;
        if (customJumpTarget >= 1 && customJumpTarget <= S.totalWeeks) {
            week = customJumpTarget;
            customJumpTarget = -1;
            rebuildSlices();
        } else if (delta > 0 && week < S.totalWeeks) {
            week++;
            slicePrev = sliceCurr;
            sliceCurr = sliceNext != null ? sliceNext : buildSlice(week);
            sliceNext = week < S.totalWeeks ? buildSlice(week + 1) : null;
        } else if (delta < 0 && week > 1) {
            week--;
            sliceNext = sliceCurr;
            sliceCurr = slicePrev != null ? slicePrev : buildSlice(week);
            slicePrev = week > 1 ? buildSlice(week - 1) : null;
        }
        invalidate();
        if (weekChangedListener != null) weekChangedListener.onChanged(week);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (S == null) return;
        if (sliceCurr == null || sliceCurr.week != week) rebuildSlices();
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        ts = clampScale(S.weekTimeSize);
        cs = clampScale(S.weekCourseSize);
        hs = clampScale(S.weekHeadSize);

        tp.setTypeface(Typeface.DEFAULT);
        tp.setTextSize(sp(7f * ts));
        leftW = Math.max(Ui.dp(34), tp.measureText("00:00") + Ui.dp(9));

        float daySize = sp(10f * hs);
        float mdSize = sp(7.5f * hs);
        float gapH = Ui.dp(1);
        tp.setTextSize(daySize);
        Paint.FontMetrics fd = tp.getFontMetrics();
        tp.setTextSize(mdSize);
        Paint.FontMetrics fm = tp.getFontMetrics();
        float dayH = fd.descent - fd.ascent;
        float mdH = fm.descent - fm.ascent;
        headH = Math.max(Ui.dp(34), dayH + gapH + mdH + Ui.dp(7));
        float headTop = (headH - (dayH + gapH + mdH)) / 2f;
        float dayBase = headTop - fd.ascent;
        float mdBase = headTop + dayH + gapH - fm.ascent;

        float rowPct = pct(S.weekRowScale);
        float colPct = pct(S.weekColScale);

        int rows = S.rows();
        float gridW = w - leftW;
        cellW = gridW / 7f * colPct;
        float fitRow = (h - headH) / (float) Math.max(1, rows);
        rowH = fitRow * rowPct;
        if (rowH < Ui.dp(32)) rowH = Ui.dp(32);

        float contentW = leftW + cellW * 7f;
        float contentH = headH + rowH * rows;
        maxOffX = Math.max(0f, contentW - w);
        maxOffY = Math.max(0f, contentH - h);
        clampOffsets();

        nowCal.setTimeInMillis(System.currentTimeMillis());
        liveNowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE);

        /* ---------- 1. 右侧 7 天表头（随长卷平滑平推，左列下方被裁切遮住） ---------- */
        c.save();
        c.clipRect(leftW, 0f, w, headH);
        drawHeaderSlice(c, sliceCurr, swipeOffset - offX, dayBase, mdBase, daySize, mdSize);
        if (swipeOffset < -0.5f && sliceNext != null) {
            drawHeaderSlice(c, sliceNext, swipeOffset + gridW - offX, dayBase, mdBase, daySize, mdSize);
        } else if (swipeOffset > 0.5f && slicePrev != null) {
            drawHeaderSlice(c, slicePrev, swipeOffset - gridW - offX, dayBase, mdBase, daySize, mdSize);
        }
        c.restore();

        // 左上角留白盖板
        fp.setColor(cBg);
        c.drawRect(0f, 0f, leftW, headH, fp);

        /* ---------- 2. 右侧 7 天课程区（单画布无缝拼接长卷，零残影） ---------- */
        c.save();
        c.clipRect(leftW, headH, w, h);

        // 水平参考虚线固定在课程视口中，纵向跟随滚动
        c.save();
        c.translate(0f, -offY);
        dashPaint.setColor(cLine);
        for (int i = 0; i <= rows; i++) {
            float y = headH + i * rowH;
            c.drawLine(leftW, y, w, y, dashPaint);
        }
        c.restore();

        drawGridSlice(c, sliceCurr, swipeOffset - offX, -offY, rows, true);
        if (swipeOffset < -0.5f && sliceNext != null) {
            drawGridSlice(c, sliceNext, swipeOffset + gridW - offX, -offY, rows, false);
        } else if (swipeOffset > 0.5f && slicePrev != null) {
            drawGridSlice(c, slicePrev, swipeOffset - gridW - offX, -offY, rows, false);
        }
        c.restore();

        /* ---------- 3. 左侧固定时间列（翻周时纹丝不动） ---------- */
        c.save();
        c.clipRect(0f, headH, leftW, h);
        c.translate(0f, -offY);

        fp.setColor(cBg);
        c.drawRect(0f, headH, leftW, headH + rowH * rows + Ui.dp(4), fp);

        dashPaint.setColor(cLine);
        for (int i = 0; i <= rows; i++) {
            float y = headH + i * rowH;
            c.drawLine(0f, y, leftW, y, dashPaint);
        }

        float sNum = sp(8.5f * ts);
        float sStart = sp(7f * ts);
        float sEnd = sp(6.8f * ts);
        float lineH = Math.max(sNum, Math.max(sStart, sEnd)) * 1.15f;
        tp.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < rows; i++) {
            float cy = headH + i * rowH + rowH / 2f;
            tp.setColor(cText2);
            tp.setTextSize(sNum);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText(String.valueOf(i + 1), leftW / 2f, cy - lineH * 0.72f, tp);
            tp.setTypeface(Typeface.DEFAULT);
            if (i < S.ps.length) {
                tp.setColor(cText3);
                tp.setTextSize(sStart);
                c.drawText(S.ps[i], leftW / 2f, cy + lineH * 0.42f, tp);
                if (i < S.pe.length) {
                    tp.setColor(Theme.c("#B4BAC2", "#5A6068"));
                    tp.setTextSize(sEnd);
                    c.drawText(S.pe[i], leftW / 2f, cy + lineH * 1.3f, tp);
                }
            }
        }
        c.restore();
    }

    private void drawHeaderSlice(Canvas c, WeekSlice sl, float tx,
                                 float dayBase, float mdBase, float daySize, float mdSize) {
        c.save();
        c.translate(tx, 0f);
        if (sl.todayDow >= 1) {
            fp.setColor(Theme.soften(cAccent, Theme.dark() ? 0.14f : 0.06f));
            float x0 = leftW + (sl.todayDow - 1) * cellW;
            c.drawRect(x0, 0f, x0 + cellW, headH, fp);
        }
        tp.setTextAlign(Paint.Align.CENTER);
        float headMaxW = cellW - Ui.dp(6);
        for (int d = 1; d <= 7; d++) {
            boolean isToday = d == sl.todayDow;
            float cx = leftW + (d - 1) * cellW + cellW / 2f;
            drawFit(c, Store.DAY_NAME[d - 1], cx, dayBase, headMaxW, daySize,
                    isToday ? cAccent : cText2, isToday);
            drawFit(c, sl.dateMd[d - 1], cx, mdBase, headMaxW, mdSize,
                    isToday ? cAccent : cText3, false);
        }
        tp.setTypeface(Typeface.DEFAULT);
        c.restore();
    }

    private void drawGridSlice(Canvas c, WeekSlice sl, float tx, float ty, int rows, boolean isCurrent) {
        c.save();
        c.translate(tx, ty);

        if (sl.todayDow >= 1) {
            fp.setColor(Theme.soften(cAccent, Theme.dark() ? 0.10f : 0.05f));
            float x0 = leftW + (sl.todayDow - 1) * cellW;
            c.drawRect(x0, headH, x0 + cellW, headH + rowH * rows, fp);
        }

        if (sl.compareSlots != null && !sl.compareSlots.isEmpty()) {
            drawCompareSlots(c, sl.compareSlots);
        }

        for (int d = 1; d <= 7; d++) {
            ArrayList<Store.Course> active = sl.days[d - 1];
            if (active == null) continue;
            if (S.showGhostCourses) {
                drawGhostDay(c, active, d, sl.week);
            }
            drawDay(c, active, d, sl);
        }

        if (sl.todayDow >= 1) {
            drawNowLine(c, rows, sl.todayDow);
        }

        if (isCurrent && flashMode != 0 && flashAlpha > 0.01f) {
            drawTapFlash(c);
        }
        c.restore();
    }

    private void clampOffsets() {
        if (offX < 0f) offX = 0f;
        if (offX > maxOffX) offX = maxOffX;
        if (offY < 0f) offY = 0f;
        if (offY > maxOffY) offY = maxOffY;
    }

    private void drawFit(Canvas c, String s, float cx, float baseY, float maxW,
                         float size, int color, boolean bold) {
        if (s == null || s.length() == 0) return;
        tp.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tp.setColor(color);
        tp.setTextSize(size);
        float tw = tp.measureText(s);
        if (tw > maxW && tw > 0) {
            float k = Math.max(0.55f, maxW / tw);
            tp.setTextSize(size * k);
        }
        c.drawText(s, cx, baseY, tp);
    }

    private static float clampScale(int pct) {
        if (pct <= 0) return 1f;
        return Math.max(0.6f, Math.min(2f, pct / 100f));
    }

    private static float pct(int p) {
        float v = (p <= 0 ? 100 : p) / 100f;
        return Math.max(1f, Math.min(2.5f, v));
    }

    private void drawDay(Canvas c, ArrayList<Store.Course> list, int day, WeekSlice sl) {
        int n = list.size();
        if (n == 0) return;
        int[] col = new int[n];
        ArrayList<Integer> colEnd = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            Store.Course co = list.get(i);
            int k = 0;
            while (k < colEnd.size() && colEnd.get(k) >= co.from) k++;
            if (k == colEnd.size()) colEnd.add(0);
            colEnd.set(k, co.to);
            col[i] = k;
        }
        for (int i = 0; i < n; i++) {
            Store.Course a = list.get(i);
            int maxCol = col[i];
            for (int j = 0; j < n; j++) {
                Store.Course b = list.get(j);
                if (b.from <= a.to && b.to >= a.from) maxCol = Math.max(maxCol, col[j]);
            }
            drawBlock(c, a, day, col[i], maxCol + 1, sl);
        }
    }

    private void drawBlock(Canvas c, Store.Course co, int day, int colIdx, int colCount, WeekSlice sl) {
        float cellL = leftW + (day - 1) * cellW + Ui.dp(1.5f);
        float cellR = leftW + day * cellW - Ui.dp(1.5f);
        float gap = Math.min(Ui.dp(1.5f), Math.max(1f, cellW * 0.08f));
        float bw = Math.max(Ui.dp(8), (cellR - cellL - gap * (colCount - 1)) / colCount);
        float x0 = cellL + colIdx * (bw + gap);
        float x1 = Math.min(cellR, x0 + bw);
        float y0 = headH + (co.from - 1) * rowH + Ui.dp(2);
        float y1 = headH + co.to * rowH - Ui.dp(2);
        if (y1 <= y0) return;

        Store.CoursePatch patch = S.patchOf(co.id, sl.week);
        boolean cancelled = patch != null && patch.cancelled;
        boolean hasNoteOrRoom = patch != null && (patch.note.length() > 0 || patch.room.length() > 0);
        String effRoom = S.effectiveRoom(co, sl.week);

        int baseCol;
        try {
            baseCol = Color.parseColor(co.color);
        } catch (Throwable t) {
            baseCol = 0xFF3B6FE0;
        }
        int col = cancelled ? Theme.c("#9AA0A8", "#5E646E") : Theme.course(baseCol);
        boolean isLive = !cancelled && (day == sl.todayDow && liveNowMin >= 0
                && liveNowMin >= S.startMin(co) && liveNowMin < S.endMin(co));
        float radius = Ui.dp(9);

        if (isLive) {
            rc.set(x0 - Ui.dp(1.2f), y0 - Ui.dp(1.2f), x1 + Ui.dp(1.2f), y1 + Ui.dp(1.2f));
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(Theme.soften(col, Theme.dark() ? 0.24f : 0.15f));
            c.drawRoundRect(rc, radius + Ui.dp(1.5f), radius + Ui.dp(1.5f), fp);
        }

        rc.set(x0, y0, x1, y1);
        fp.setStyle(Paint.Style.FILL);
        int fillAlpha = cancelled ? (Theme.dark() ? 26 : 20)
                : (isLive ? (Theme.dark() ? 76 : 48) : (Theme.dark() ? 46 : 30));
        fp.setColor(Color.argb(fillAlpha, Color.red(col), Color.green(col), Color.blue(col)));
        c.drawRoundRect(rc, radius, radius, fp);

        fp.setStyle(Paint.Style.STROKE);
        fp.setStrokeWidth(isLive ? Ui.dp(1.6f) : Math.max(1f, Ui.density * 0.75f));
        fp.setColor(Color.argb(isLive ? (Theme.dark() ? 225 : 200) : (Theme.dark() ? 88 : 56),
                Color.red(col), Color.green(col), Color.blue(col)));
        c.drawRoundRect(rc, radius, radius, fp);
        fp.setStyle(Paint.Style.FILL);

        // 左侧圆角色条
        rc.set(x0 + Ui.dp(0.8f), y0 + Ui.dp(4), x0 + Ui.dp(3.4f), y1 - Ui.dp(4));
        fp.setColor(col);
        c.drawRoundRect(rc, Ui.dp(2), Ui.dp(2), fp);

        // 右上角临时便签/换教室提示橙点
        if (hasNoteOrRoom && !cancelled) {
            fp.setColor(Theme.c("#E07B39", "#F5A664"));
            c.drawCircle(x1 - Ui.dp(5), y0 + Ui.dp(5.5f), Ui.dp(2.6f), fp);
        }

        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.DEFAULT_BOLD);
        tp.setTextSize(sp(9.5f * cs));
        if (cancelled) tp.setFlags(tp.getFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        float nameLine = tp.getTextSize() * 1.18f;

        float padT = Ui.dp(2.5f);
        float tx = x0 + Ui.dp(5);
        float maxW = Math.max(Ui.dp(12), (x1 - x0) - Ui.dp(9));

        float roomSize = sp(8f * cs);
        float roomLine = roomSize * 1.18f;
        String subText = cancelled ? "本周停课" : effRoom;
        boolean hasSub = subText != null && subText.length() > 0;

        float avail = (y1 - y0) - padT * 2;
        int maxName = Math.max(1, Math.min(6, (int) (avail / nameLine)));
        if (hasSub && maxName > 1) {
            while (maxName > 1 && avail - (maxName - 1) * nameLine < roomLine) maxName--;
        }

        tp.setColor(cancelled ? cText3 : cText);
        float base = y0 + padT + tp.getTextSize() * 0.92f;
        int lines = drawWrap(c, co.name, tx, base, maxW, nameLine, maxName, tp);
        tp.setFlags(tp.getFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        tp.setTypeface(Typeface.DEFAULT);

        if (!hasSub) return;
        float used = lines * nameLine;
        float remain = avail - used;
        if (remain < sp(6f * cs)) return;

        float rs = 8f * cs;
        int canLines;
        int needLines;
        while (true) {
            tp.setTextSize(sp(rs));
            roomLine = tp.getTextSize() * 1.18f;
            canLines = (int) (remain / roomLine);
            needLines = wrapCount(subText, maxW, tp);
            if (canLines >= needLines || rs <= 6f * cs + 0.05f) break;
            rs -= 0.4f;
        }
        if (canLines < 1) return;
        tp.setColor(cancelled ? Theme.c("#B4BAC2", "#5E646E") : Theme.c("#7A818A", "#9AA0A8"));
        drawWrap(c, subText, tx, base + used + tp.getTextSize() * 0.9f,
                maxW, roomLine, Math.min(canLines, 3), tp);
    }

    private int wrapCount(String s, float maxW, Paint p) {
        if (s == null || s.length() == 0) return 0;
        int n = 0, start = 0;
        while (start < s.length()) {
            start = breakAt(s, start, maxW, p);
            n++;
            if (n > 12) break;
        }
        return n;
    }

    private int breakAt(String s, int start, float maxW, Paint p) {
        int end = start + 1;
        while (end < s.length() && p.measureText(s.substring(start, end + 1)) <= maxW) end++;
        if (end >= s.length()) return s.length();
        int hy = s.lastIndexOf('-', end - 1);
        if (hy > start && onlyDigits(s.substring(hy + 1))) return hy;
        return end;
    }

    private boolean onlyDigits(String s) {
        if (s == null || s.length() == 0) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private int drawWrap(Canvas c, String s, float x, float y, float maxW, float lineH, int maxLines, Paint p) {
        if (s == null) s = "";
        int n = 0, start = 0;
        while (start < s.length() && n < maxLines) {
            int end = breakAt(s, start, maxW, p);
            String line = s.substring(start, end);
            if (n == maxLines - 1 && end < s.length()) {
                line = ellipsis(line + s.substring(end), maxW, p);
            }
            c.drawText(line, x, y + n * lineH, p);
            n++;
            start = end;
        }
        return Math.max(n, 1);
    }

    private String ellipsis(String s, float maxW, Paint p) {
        if (p.measureText(s) <= maxW) return s;
        String out = s;
        while (out.length() > 1 && p.measureText(out + "…") > maxW) {
            out = out.substring(0, out.length() - 1);
        }
        return out + "…";
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (S == null) return false;
        scaleDetector.onTouchEvent(e);
        if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
            removeCallbacks(longPressRun);
            didScale = true;
            dragging = false;
            swipingWeek = false;
            return true;
        }

        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        // 用屏幕绝对坐标写入 VelocityTracker，完全避免视图位置干扰
        MotionEvent rawEv = MotionEvent.obtain(e);
        rawEv.setLocation(e.getRawX(), e.getRawY());
        velocityTracker.addMovement(rawEv);
        rawEv.recycle();

        float gridW = Math.max(1f, getWidth() - leftW);

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                finishScrollImmediately();
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                dragging = false;
                swipingWeek = false;
                didScale = false;
                longPressed = false;
                removeCallbacks(longPressRun);
                if (longClickListener != null) {
                    postDelayed(longPressRun, ViewConfiguration.getLongPressTimeout());
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (didScale || longPressed) return true;
                float rawDx = e.getRawX() - downRawX;
                float rawDy = e.getRawY() - downRawY;
                if (!dragging && (Math.abs(rawDx) > slop || Math.abs(rawDy) > slop)) {
                    removeCallbacks(longPressRun);
                    dragging = true;
                    lastX = e.getX();
                    lastY = e.getY();
                    if (maxOffX <= 2f && Math.abs(rawDx) > Math.abs(rawDy) * 1.05f) {
                        swipingWeek = true;
                    }
                    return true;
                }
                if (swipingWeek) {
                    boolean atEdge = (rawDx > 0f && week <= 1) || (rawDx < 0f && week >= S.totalWeeks);
                    swipeOffset = atEdge
                            ? (rawDx * 0.24f)
                            : Math.max(-gridW, Math.min(gridW, rawDx));
                    invalidate();
                    return true;
                }
                if (dragging && (maxOffX > 1f || maxOffY > 1f)) {
                    offX -= (e.getX() - lastX);
                    offY -= (e.getY() - lastY);
                    clampOffsets();
                    lastX = e.getX();
                    lastY = e.getY();
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPressRun);
                if (didScale || longPressed) {
                    didScale = false;
                    longPressed = false;
                    recycleVelocity();
                    return true;
                }
                if (swipingWeek) {
                    velocityTracker.computeCurrentVelocity(1000);
                    float vx = velocityTracker.getXVelocity();
                    recycleVelocity();
                    float threshold = Math.min(Ui.dp(48), gridW * 0.16f);
                    boolean next = (swipeOffset <= -threshold || (swipeOffset < -Ui.dp(14) && vx <= -flingMinVel))
                            && week < S.totalWeeks;
                    boolean prev = (swipeOffset >= threshold || (swipeOffset > Ui.dp(14) && vx >= flingMinVel))
                            && week > 1;
                    pendingDelta = next ? 1 : (prev ? -1 : 0);
                    customJumpTarget = -1;
                    float targetX = pendingDelta > 0 ? -gridW : (pendingDelta < 0 ? gridW : 0f);
                    float remain = Math.abs(targetX - swipeOffset);
                    float speedPxMs = Math.max(1.2f, Math.abs(vx) / 1000f);
                    int dur = Math.max(140, Math.min(240, Math.round(remain / speedPxMs)));
                    if (pendingDelta != 0) Fx.haptic(this);
                    scroller.startScroll(Math.round(swipeOffset), 0,
                            Math.round(targetX - swipeOffset), 0, dur);
                    postInvalidateOnAnimation();
                    swipingWeek = false;
                    dragging = false;
                    return true;
                }
                recycleVelocity();
                if (dragging) {
                    dragging = false;
                } else {
                    onTap(e.getX(), e.getY());
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPressRun);
                recycleVelocity();
                if (swipingWeek) {
                    pendingDelta = 0;
                    scroller.startScroll(Math.round(swipeOffset), 0, -Math.round(swipeOffset), 0, 180);
                    postInvalidateOnAnimation();
                }
                View zt = zoomView();
                if (!zoomTriggered && (zt.getScaleX() != 1f || zt.getAlpha() != 1f)) {
                    zt.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(180L).setInterpolator(Fx.EASE).start();
                }
                swipingWeek = false;
                dragging = false;
                didScale = false;
                longPressed = false;
                return true;
        }
        return true;
    }

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void onTap(float x, float y) {
        long now = System.currentTimeMillis();
        boolean dbl = (now - lastTapAt < 320L)
                && Math.abs(x - lastTapX) < slop * 2f
                && Math.abs(y - lastTapY) < slop * 2f;
        lastTapAt = now;
        lastTapX = x;
        lastTapY = y;
        if (dbl) {
            lastTapAt = 0L;
            if (S.weekRowScale != 100 || S.weekColScale != 100) {
                Fx.haptic(this);
                S.weekRowScale = 100;
                S.weekColScale = 100;
                offX = 0f;
                offY = 0f;
                S.save();
                invalidate();
            }
            return;
        }
        clickAt(x + offX, y + offY);
    }

    private Store.Course courseAt(float cx, float cy) {
        if (cx <= leftW || cy <= headH || sliceCurr == null) return null;
        int day = (int) ((cx - leftW) / cellW) + 1;
        int row = (int) ((cy - headH) / rowH) + 1;
        if (day < 1 || day > 7) return null;
        ArrayList<Store.Course> list = sliceCurr.days[day - 1];
        if (list == null) return null;
        for (int i = 0; i < list.size(); i++) {
            Store.Course co = list.get(i);
            if (row >= co.from && row <= co.to) return co;
        }
        return null;
    }

    private void clickAt(float cx, float cy) {
        if (listener == null) return;
        if (cx <= leftW || cy <= headH) return;
        int day = (int) ((cx - leftW) / cellW) + 1;
        int row = (int) ((cy - headH) / rowH) + 1;
        if (day < 1 || day > 7) return;
        Store.Course co = courseAt(cx, cy);
        if (co != null) {
            Fx.haptic(this);
            triggerFlash(1,
                    leftW + (day - 1) * cellW + Ui.dp(1.5f),
                    headH + (co.from - 1) * rowH + Ui.dp(2),
                    leftW + day * cellW - Ui.dp(1.5f),
                    headH + co.to * rowH - Ui.dp(2));
            listener.onClick(co);
            return;
        }
        int rows = S.rows();
        if (emptyListener != null && row >= 1 && row <= rows) {
            Fx.haptic(this);
            triggerFlash(2,
                    leftW + (day - 1) * cellW + Ui.dp(2),
                    headH + (row - 1) * rowH + Ui.dp(2),
                    leftW + day * cellW - Ui.dp(2),
                    headH + row * rowH - Ui.dp(2));
            emptyListener.onEmpty(day, row);
        }
    }

    private void triggerFlash(int mode, float l, float t, float r, float b) {
        if (flashAnim != null) flashAnim.cancel();
        flashMode = mode;
        flashRect.set(l, t, r, b);
        flashAlpha = 1f;
        flashAnim = ValueAnimator.ofFloat(1f, 0f);
        flashAnim.setDuration(220L);
        flashAnim.setInterpolator(Fx.EASE);
        flashAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator an) {
                flashAlpha = (Float) an.getAnimatedValue();
                if (flashAlpha <= 0.01f) flashMode = 0;
                invalidate();
            }
        });
        flashAnim.start();
    }

    private void drawTapFlash(Canvas c) {
        float rad = Ui.dp(8);
        if (flashMode == 1) {
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(Theme.soften(cAccent, (Theme.dark() ? 0.28f : 0.18f) * flashAlpha));
            c.drawRoundRect(flashRect, rad, rad, fp);
        } else if (flashMode == 2) {
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(Theme.soften(cAccent, (Theme.dark() ? 0.20f : 0.12f) * flashAlpha));
            c.drawRoundRect(flashRect, rad, rad, fp);
            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeWidth(Math.max(1.5f, Ui.dp(1.2f)));
            fp.setColor(Theme.soften(cAccent, 0.7f * flashAlpha));
            c.drawRoundRect(flashRect, rad, rad, fp);
            fp.setStyle(Paint.Style.FILL);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            tp.setTextSize(sp(14f));
            tp.setColor(Theme.soften(cAccent, 0.85f * flashAlpha));
            Paint.FontMetrics fm = tp.getFontMetrics();
            float cy = flashRect.centerY() - (fm.ascent + fm.descent) / 2f;
            c.drawText("+", flashRect.centerX(), cy, tp);
            tp.setTypeface(Typeface.DEFAULT);
        }
    }

    private void drawCompareSlots(Canvas c, ArrayList<ScheduleCompare.FreeSlot> slots) {
        int fill = Theme.c("#1C1D8F6E", "#283DD6A8");
        int stroke = Theme.c("#6B1D8F6E", "#753DD6A8");
        int textCol = Theme.c("#167358", "#6BE0BE");
        for (int i = 0; i < slots.size(); i++) {
            ScheduleCompare.FreeSlot slot = slots.get(i);
            if (slot.day < 1 || slot.day > 7) continue;
            float x0 = leftW + (slot.day - 1) * cellW + Ui.dp(2);
            float x1 = leftW + slot.day * cellW - Ui.dp(2);
            float y0 = headH + (slot.from - 1) * rowH + Ui.dp(2);
            float y1 = headH + slot.to * rowH - Ui.dp(2);
            if (y1 <= y0) continue;

            rc.set(x0, y0, x1, y1);
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(fill);
            c.drawRoundRect(rc, Ui.dp(8), Ui.dp(8), fp);

            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeWidth(Math.max(1f, Ui.density * 0.9f));
            fp.setColor(stroke);
            c.drawRoundRect(rc, Ui.dp(8), Ui.dp(8), fp);
            fp.setStyle(Paint.Style.FILL);

            if (y1 - y0 >= Ui.dp(26)) {
                tp.setTextAlign(Paint.Align.CENTER);
                tp.setTypeface(Typeface.DEFAULT_BOLD);
                tp.setColor(textCol);
                tp.setTextSize(sp(8.2f * cs));
                Paint.FontMetrics fm = tp.getFontMetrics();
                float cy = (y0 + y1) / 2f - (fm.ascent + fm.descent) / 2f;
                c.drawText("空闲", (x0 + x1) / 2f, cy, tp);
                tp.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private void drawGhostDay(Canvas c, ArrayList<Store.Course> active, int day, int wk) {
        for (int i = 0; i < S.courses.size(); i++) {
            Store.Course co = S.courses.get(i);
            if (co.day != day || co.hasWeek(wk)) continue;
            boolean clash = false;
            for (int k = 0; k < active.size(); k++) {
                Store.Course a = active.get(k);
                if (a.from <= co.to && a.to >= co.from) {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;

            float x0 = leftW + (day - 1) * cellW + Ui.dp(1.5f);
            float x1 = leftW + day * cellW - Ui.dp(1.5f);
            float y0 = headH + (co.from - 1) * rowH + Ui.dp(2);
            float y1 = headH + co.to * rowH - Ui.dp(2);
            if (y1 <= y0) continue;

            rc.set(x0, y0, x1, y1);
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(Theme.c("#146B7280", "#1F9AA0A8"));
            c.drawRoundRect(rc, Ui.dp(7), Ui.dp(7), fp);

            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeWidth(Math.max(1f, Ui.density * 0.6f));
            fp.setColor(Theme.c("#286B7280", "#309AA0A8"));
            c.drawRoundRect(rc, Ui.dp(7), Ui.dp(7), fp);
            fp.setStyle(Paint.Style.FILL);

            float padH = Ui.dp(4.5f);
            float maxW = Math.max(Ui.dp(8), (x1 - x0) - padH * 2);
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.DEFAULT);
            tp.setColor(Theme.c("#9AA0A8", "#5E646E"));
            tp.setTextSize(sp(7.8f * cs));
            drawWrap(c, "[非本周] " + co.name, x0 + padH, y0 + Ui.dp(4) + tp.getTextSize(),
                    maxW, tp.getTextSize() * 1.2f,
                    Math.max(1, (int) ((y1 - y0 - Ui.dp(8)) / (tp.getTextSize() * 1.25f))), tp);
        }
    }

    private void drawNowLine(Canvas c, int rows, int todayDow) {
        if (S.ps == null || S.pe == null || S.ps.length == 0 || S.pe.length == 0) return;
        int nowMin = liveNowMin;
        if (nowMin < 0) return;
        int maxIdx = Math.min(rows, Math.min(S.ps.length, S.pe.length));
        if (maxIdx <= 0) return;

        int firstStart = Store.minOf(S.ps[0]);
        int lastEnd = Store.minOf(S.pe[maxIdx - 1]);
        if (nowMin < firstStart - 30 || nowMin > lastEnd + 30) return;

        float fracRow = -1f;
        if (nowMin <= firstStart) {
            fracRow = 0f;
        } else if (nowMin >= lastEnd) {
            fracRow = maxIdx;
        } else {
            for (int i = 0; i < maxIdx; i++) {
                int sMin = Store.minOf(S.ps[i]);
                int eMin = Store.minOf(S.pe[i]);
                if (nowMin >= sMin && nowMin <= eMin) {
                    fracRow = i + (nowMin - sMin) / (float) Math.max(1, eMin - sMin);
                    break;
                }
                if (i + 1 < maxIdx) {
                    int nextStart = Store.minOf(S.ps[i + 1]);
                    if (nowMin > eMin && nowMin < nextStart) {
                        fracRow = i + 1f;
                        break;
                    }
                }
            }
        }
        if (fracRow < 0f) return;

        float y = headH + fracRow * rowH;
        float x0 = leftW + (todayDow - 1) * cellW;
        float x1 = x0 + cellW;
        int lineColor = Theme.danger();

        fp.setStyle(Paint.Style.FILL);
        fp.setColor(lineColor);
        fp.setStrokeWidth(Math.max(2f, Ui.dp(1.6f)));
        c.drawLine(x0 + Ui.dp(3), y, x1 - Ui.dp(1), y, fp);
        c.drawCircle(x0 + Ui.dp(3.5f), y, Ui.dp(3.2f), fp);
    }
}
