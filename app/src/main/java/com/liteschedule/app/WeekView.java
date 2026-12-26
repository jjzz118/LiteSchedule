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

/**
 * 周课表网格：自绘。
 * 100% 时一屏正好铺满全部节次；把格子放大（Store.weekRowScale / weekColScale）后
 * 内容比屏幕大，可以直接按住拖动查看，表头和左侧时间列固定不动；双击回到 100%。
 */
public class WeekView extends View {

    public interface OnCourseClick {
        void onClick(Store.Course c);
    }

    public interface OnCourseLongClick {
        void onLongClick(Store.Course c, int week);
    }

    public interface OnWeekSwipe {
        /** delta: -1 上一周，+1 下一周 */
        void onSwipe(int delta);
    }

    /** 实时 1:1 双缓冲跟手拖拽翻周回调（类似 ViewPager，无重建卡顿） */
    public interface OnWeekDrag {
        void onDragStart();
        void onDrag(float dx);
        void onRelease(int delta, float dx);
    }

    public interface OnEmptySlotClick {
        /** day: 1..7, period: 1..rows */
        void onEmpty(int day, int period);
    }

    private Store S;
    private int week = 1;
    private int todayDow = 0;
    private OnCourseClick listener;
    private OnCourseLongClick longClickListener;
    private OnWeekSwipe swipeListener;
    private OnWeekDrag dragListener;
    private OnEmptySlotClick emptyListener;
    /** 预缓存当前周 7 天的课程与日期文字，避免 onDraw() 每帧重复解析日期分配对象 */
    @SuppressWarnings("unchecked")
    private final ArrayList<Store.Course>[] cachedDays = new ArrayList[7];
    private final String[] cachedDateMd = new String[7];
    private int cachedWeek = -1;
    private final java.util.Calendar nowCal = java.util.Calendar.getInstance();
    private final ScaleGestureDetector scaleDetector;
    private boolean didScale = false;
    private float scaleRowAcc = 100f, scaleColAcc = 100f;

    private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rc = new RectF();

    private float leftW, headH, rowH, cellW;
    private float ts = 1f;   // 左侧时间轴字号比例
    private float cs = 1f;   // 课程卡片字号比例
    private float hs = 1f;   // 表头（星期 / 月日）字号比例

    /** 拖动偏移：内容坐标相对视口左上角 */
    private float offX = 0f, offY = 0f;
    private float maxOffX = 0f, maxOffY = 0f;
    private float downX, downY, lastX, lastY;
    /** 屏幕坐标系起手点与时间：避免 translationX 改变本地 getX() 引发拖拽抖动 */
    private float downRawX, downRawY;
    private boolean dragging = false;
    private boolean longPressed = false;
    private final Runnable longPressRun = new Runnable() {
        @Override
        public void run() {
            if (S == null || longClickListener == null || dragging || swipingWeek || didScale) return;
            float cx = downX + offX;
            float cy = downY + offY;
            Store.Course hit = courseAt(cx, cy);
            if (hit != null) {
                longPressed = true;
                int day = (int) ((cx - leftW) / cellW) + 1;
                if (day >= 1 && day <= 7) {
                    triggerFlash(1,
                            leftW + (day - 1) * cellW + Ui.dp(1.5f),
                            headH + (hit.from - 1) * rowH + Ui.dp(2),
                            leftW + day * cellW - Ui.dp(1.5f),
                            headH + hit.to * rowH - Ui.dp(2));
                }
                Fx.haptic(WeekView.this);
                longClickListener.onLongClick(hit, week);
            }
        }
    };
    /** 未横向放大时的跟手翻周状态 */
    private boolean swipingWeek = false;
    private boolean dragHwLayer = false;
    private final OverScroller panScroller;
    private VelocityTracker velocityTracker;
    private final float flingSwipeVel;
    private final float minFlingVel;
    private long lastTapAt = 0L;
    private float lastTapX, lastTapY;
    private final float slop;

    private int cText, cText2, cText3, cLine, cAccent, cBg;
    /** 本周今日当前分钟数，用于给正在进行的课程块加光晕高亮 */
    private int liveNowMin = -1;
    /** 双人课表共同空闲高亮层 */
    private ArrayList<ScheduleCompare.FreeSlot> compareSlots = null;

    /** 点按瞬间高光反馈：1 = 课程块高光，2 = 空白格 + 预览框 */
    private int flashMode = 0;
    private final RectF flashRect = new RectF();
    private float flashAlpha = 0f;
    private ValueAnimator flashAnim;

    public WeekView(Context c) {
        super(c);
        cText = Theme.c("#2A2F36", "#E6E9EE");
        cText2 = Theme.c("#8F959E", "#8A9099");
        cText3 = Theme.c("#B8BFC8", "#6E747C");
        cLine = Theme.c("#EAEDF2", "#262B33");
        cAccent = Theme.accent();
        cBg = Theme.bg();   // 与窗口背景同色：拖动时盖住漏过来的内容
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setColor(cLine);
        dashPaint.setStrokeWidth(Math.max(1f, Ui.density * 0.6f));
        dashPaint.setPathEffect(new DashPathEffect(new float[]{Ui.dp(3.5f), Ui.dp(4.5f)}, 0f));
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        minFlingVel = vc.getScaledMinimumFlingVelocity();
        flingSwipeVel = Ui.dp(260);
        panScroller = new OverScroller(c);
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                if (S == null) return false;
                cancelCourseLongPress();
                panScroller.forceFinished(true);
                clearDragLayer();
                didScale = true;
                dragging = false;
                swipingWeek = false;
                scaleRowAcc = S.weekRowScale;
                scaleColAcc = S.weekColScale;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (S == null) return false;
                float f = d.getScaleFactor();
                scaleRowAcc = Math.max(100f, Math.min(250f, scaleRowAcc * f));
                scaleColAcc = Math.max(100f, Math.min(250f, scaleColAcc * f));
                int nr = Math.round(scaleRowAcc);
                int nc = Math.round(scaleColAcc);
                if (nr != S.weekRowScale || nc != S.weekColScale) {
                    S.weekRowScale = nr;
                    S.weekColScale = nc;
                    clampOffsets();
                    invalidate();
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                if (S != null) S.save();
            }
        });
    }

    public void setOnCourseLongClick(OnCourseLongClick l) {
        this.longClickListener = l;
    }

    public void setOnWeekSwipe(OnWeekSwipe l) {
        this.swipeListener = l;
    }

    public void setOnWeekDrag(OnWeekDrag l) {
        this.dragListener = l;
    }

    public void setOnEmptySlotClick(OnEmptySlotClick l) {
        this.emptyListener = l;
    }

    /** 设置双人课表共同空闲高亮区间（传 null 关闭） */
    public void setCompareFreeSlots(ArrayList<ScheduleCompare.FreeSlot> slots) {
        this.compareSlots = slots;
        invalidate();
    }

    public void bind(Store s, int week, OnCourseClick l) {
        this.S = s;
        this.week = week;
        this.listener = l;
        rebuildCache();
        invalidate();
    }

    public void setWeek(int w) {
        week = w;
        rebuildCache();
        invalidate();
    }

    public void refreshData() {
        rebuildCache();
        invalidate();
    }

    private void rebuildCache() {
        if (S == null) return;
        java.util.Date now = new java.util.Date();
        int today = S.weekOf(now);
        todayDow = (today == week) ? Store.dayIndex(now) : 0;
        for (int d = 1; d <= 7; d++) {
            cachedDays[d - 1] = S.coursesOn(d, week);
            cachedDateMd[d - 1] = Store.mdText(S.dateOf(week, d));
        }
        cachedWeek = week;
    }

    /** 回到一屏铺满 */
    public void resetZoom() {
        offX = 0f;
        offY = 0f;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (S == null) return;
        if (cachedWeek != week) rebuildCache();
        float w = getWidth(), h = getHeight();
        ts = clampScale(S.weekTimeSize);
        cs = clampScale(S.weekCourseSize);
        hs = clampScale(S.weekHeadSize);

        // 左列宽度随字号走，字号调大也不会把时间挤掉
        tp.setTypeface(Typeface.DEFAULT);
        tp.setTextSize(sp(7f * ts));
        leftW = Math.max(Ui.dp(34), tp.measureText("00:00") + Ui.dp(9));

        // 表头高度随表头字号走，两行文字始终放得下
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
        cellW = (w - leftW) / 7f * colPct;
        float fitRow = (h - headH) / (float) Math.max(1, rows);
        rowH = fitRow * rowPct;
        if (rowH < Ui.dp(32)) rowH = Ui.dp(32);

        // 内容比屏幕大多少 → 允许拖动的范围
        float contentW = leftW + cellW * 7f;
        float contentH = headH + rowH * rows;
        maxOffX = Math.max(0f, contentW - w);
        maxOffY = Math.max(0f, contentH - h);
        clampOffsets();

        tp.setTypeface(Typeface.DEFAULT);

        /* ---------- 1. 表头：横向跟着列走，纵向固定（与今日页同款圆角主题色胶囊高亮今天） ---------- */
        c.save();
        c.clipRect(0f, 0f, w, headH);
        c.translate(-offX, 0f);
        tp.setTextAlign(Paint.Align.CENTER);
        float headMaxW = cellW - Ui.dp(6);
        int accentOn = Theme.accentOn();
        for (int d = 1; d <= 7; d++) {
            boolean isToday = d == todayDow;
            float x0 = leftW + (d - 1) * cellW;
            float cx = x0 + cellW / 2f;
            if (isToday) {
                float padX = Math.min(Ui.dp(3), cellW * 0.08f);
                float padY = Ui.dp(2);
                rc.set(x0 + padX, padY, x0 + cellW - padX, headH - padY);
                fp.setColor(cAccent);
                c.drawRoundRect(rc, Ui.dp(10), Ui.dp(10), fp);
            }
            drawFit(c, Store.DAY_SHORT[d - 1], cx, dayBase, headMaxW, daySize,
                    isToday ? accentOn : cText2, isToday);
            drawFit(c, cachedDateMd[d - 1], cx, mdBase, headMaxW, mdSize,
                    isToday ? Theme.soften(accentOn, 0.85f) : cText3, false);
        }
        tp.setTypeface(Typeface.DEFAULT);
        c.restore();

        // 左上角空格：盖掉横向滚动漏过来的表头字
        fp.setColor(cBg);
        c.drawRect(0f, 0f, leftW, headH, fp);

        /* ---------- 2. 课程区（两轴都要能拖） ---------- */
        c.save();
        c.clipRect(leftW, headH, w, h);
        c.translate(-offX, -offY);

        if (todayDow >= 1) {
            nowCal.setTimeInMillis(System.currentTimeMillis());
            liveNowMin = nowCal.get(java.util.Calendar.HOUR_OF_DAY) * 60
                    + nowCal.get(java.util.Calendar.MINUTE);
            fp.setColor(Theme.soften(cAccent, Theme.dark() ? 0.10f : 0.05f));
            float x0 = leftW + (todayDow - 1) * cellW;
            c.drawRect(x0, headH, x0 + cellW, headH + rowH * rows, fp);
        } else {
            liveNowMin = -1;
        }

        // 无框呼吸感：极淡虚线参考线替代生硬实线网格
        dashPaint.setColor(cLine);
        for (int i = 0; i <= rows; i++) {
            float y = headH + i * rowH;
            c.drawLine(leftW, y, leftW + cellW * 7f, y, dashPaint);
        }

        // 双人共同空闲高亮底块
        if (compareSlots != null && !compareSlots.isEmpty()) {
            drawCompareSlots(c);
        }

        for (int d = 1; d <= 7; d++) {
            ArrayList<Store.Course> active = cachedDays[d - 1];
            if (active == null) continue;
            if (S.showGhostCourses) {
                drawGhostDay(c, active, d);
            }
            drawDay(c, active, d);
        }

        // 本周今日列的实时当前时刻线
        if (todayDow >= 1) {
            drawNowLine(c, rows);
        }

        // 点按反馈高光 / 空白格「+」预览框
        if (flashMode != 0 && flashAlpha > 0.01f) {
            drawTapFlash(c);
        }
        c.restore();

        /* ---------- 3. 左侧时间列：纵向跟着走，横向固定 ---------- */
        c.save();
        c.clipRect(0f, headH, leftW, h);
        c.translate(0f, -offY);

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
            boolean liveRow = false;
            if (todayDow >= 1 && liveNowMin >= 0 && S.ps != null && S.pe != null
                    && i < S.ps.length && i < S.pe.length) {
                liveRow = liveNowMin >= Store.minOf(S.ps[i]) && liveNowMin <= Store.minOf(S.pe[i]);
            }
            tp.setColor(liveRow ? cAccent : cText2);
            tp.setTextSize(sNum);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText(String.valueOf(i + 1), leftW / 2f, cy - lineH * 0.72f, tp);
            tp.setTypeface(Typeface.DEFAULT);
            if (i < S.ps.length) {
                tp.setColor(liveRow ? Theme.soften(cAccent, 0.85f) : cText3);
                tp.setTextSize(sStart);
                c.drawText(S.ps[i], leftW / 2f, cy + lineH * 0.42f, tp);
                if (i < S.pe.length) {
                    tp.setColor(liveRow ? Theme.soften(cAccent, 0.65f) : Theme.c("#B4BAC2", "#5A6068"));
                    tp.setTextSize(sEnd);
                    c.drawText(S.pe[i], leftW / 2f, cy + lineH * 1.3f, tp);
                }
            }
        }
        c.restore();
    }

    private void clampOffsets() {
        if (offX < 0f) offX = 0f;
        if (offX > maxOffX) offX = maxOffX;
        if (offY < 0f) offY = 0f;
        if (offY > maxOffY) offY = maxOffY;
    }

    /** 居中画一行表头字；宽度不够就把这一行的字号等比缩小 */
    private void drawFit(Canvas c, String s, float cx, float baseY, float maxW,
                         float size, int color, boolean bold) {
        if (s == null || s.length() == 0) return;
        tp.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tp.setColor(color);
        tp.setTextSize(size);
        float tw = tp.measureText(s);
        if (tw > maxW && tw > 0) {
            float k = maxW / tw;
            if (k < 0.55f) k = 0.55f;
            tp.setTextSize(size * k);
        }
        c.drawText(s, cx, baseY, tp);
    }

    private static float clampScale(int pct) {
        if (pct <= 0) return 1f;
        float v = pct / 100f;
        if (v < 0.6f) v = 0.6f;
        if (v > 2f) v = 2f;
        return v;
    }

    /** 格子长宽倍数：100% = 一屏铺满，只放大不缩小，封顶 250% */
    private static float pct(int p) {
        float v = (p <= 0 ? 100 : p) / 100f;
        if (v < 1f) v = 1f;
        if (v > 2.5f) v = 2.5f;
        return v;
    }

    /**
     * 一天里的课排成一列画会互相盖住（同一格有两门课时文字糊成一团）。
     * 这里按「时间是否相交」把课分到并列的几栏里，相交的并排显示。
     */
    private void drawDay(Canvas c, ArrayList<Store.Course> list, int day) {
        int n = list.size();
        if (n == 0) return;

        int[] col = new int[n];
        ArrayList<Integer> colEnd = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            Store.Course co = list.get(i);
            int k = 0;
            while (k < colEnd.size() && colEnd.get(k) >= co.from) k++;
            if (k == colEnd.size()) colEnd.add(Integer.valueOf(0));
            colEnd.set(k, Integer.valueOf(co.to));
            col[i] = k;
        }

        for (int i = 0; i < n; i++) {
            Store.Course a = list.get(i);
            int maxCol = col[i];
            for (int j = 0; j < n; j++) {
                Store.Course b = list.get(j);
                if (b.from <= a.to && b.to >= a.from) maxCol = Math.max(maxCol, col[j]);
            }
            drawBlock(c, a, day, col[i], maxCol + 1);
        }
    }

    private void drawBlock(Canvas c, Store.Course co, int day, int colIdx, int colCount) {
        float cellL = leftW + (day - 1) * cellW + Ui.dp(1.5f);
        float cellR = leftW + day * cellW - Ui.dp(1.5f);
        float gap = Ui.dp(1.5f);
        if (gap > cellW * 0.08f) gap = Math.max(1f, cellW * 0.08f);
        float bw = (cellR - cellL - gap * (colCount - 1)) / colCount;
        if (bw < Ui.dp(8)) bw = Ui.dp(8);
        float x0 = cellL + colIdx * (bw + gap);
        float x1 = Math.min(cellR, x0 + bw);
        float y0 = headH + (co.from - 1) * rowH + Ui.dp(2);
        float y1 = headH + co.to * rowH - Ui.dp(2);
        if (y1 <= y0) return;

        boolean cancelled = S.isCancelled(co, week);
        String effRoom = S.effectiveRoom(co, week);
        String note = S.noteOf(co, week);
        Store.CoursePatch patch = S.patchOf(co, week);
        boolean hasPatchDot = note.length() > 0
                || (patch != null && patch.room != null && patch.room.trim().length() > 0);
        int col = cancelled ? Theme.c("#8F959E", "#6E747C") : Theme.course(Color.parseColor(co.color));
        boolean isLive = !cancelled && (day == todayDow && liveNowMin >= 0
                && liveNowMin >= S.startMin(co) && liveNowMin < S.endMin(co));
        float radius = Ui.dp(9);

        // 正在上的课：外圈柔和光晕 + 更鲜明的实色描边，一眼聚焦
        if (isLive) {
            rc.set(x0 - Ui.dp(1.2f), y0 - Ui.dp(1.2f), x1 + Ui.dp(1.2f), y1 + Ui.dp(1.2f));
            fp.setStyle(Paint.Style.FILL);
            fp.setColor(Theme.soften(col, Theme.dark() ? 0.24f : 0.15f));
            c.drawRoundRect(rc, radius + Ui.dp(1.5f), radius + Ui.dp(1.5f), fp);
        }

        rc.set(x0, y0, x1, y1);
        // 深色底上同样的透明度更看不清，块面稍微补一点
        fp.setStyle(Paint.Style.FILL);
        int fillAlpha = cancelled
                ? (Theme.dark() ? 24 : 18)
                : (isLive ? (Theme.dark() ? 76 : 48) : (Theme.dark() ? 46 : 30));
        fp.setColor(Color.argb(fillAlpha,
                Color.red(col), Color.green(col), Color.blue(col)));
        c.drawRoundRect(rc, radius, radius, fp);

        // 极淡同色描边，正在上的课加粗强调
        fp.setStyle(Paint.Style.STROKE);
        fp.setStrokeWidth(isLive ? Ui.dp(1.6f) : Math.max(1f, Ui.density * 0.75f));
        int strokeAlpha = cancelled
                ? (Theme.dark() ? 58 : 44)
                : (isLive ? (Theme.dark() ? 225 : 200) : (Theme.dark() ? 88 : 56));
        fp.setColor(Color.argb(strokeAlpha,
                Color.red(col), Color.green(col), Color.blue(col)));
        c.drawRoundRect(rc, radius, radius, fp);
        fp.setStyle(Paint.Style.FILL);

        // 左侧纤细内嵌高光色条（与今日页课程卡风格呼应）
        rc.set(x0 + Ui.dp(2.2f), y0 + Ui.dp(4.5f), x0 + Ui.dp(4.4f), y1 - Ui.dp(4.5f));
        fp.setColor(cancelled ? Theme.soften(col, 0.45f) : col);
        c.drawRoundRect(rc, Ui.dp(1.5f), Ui.dp(1.5f), fp);

        // 临时改教室或有课程便签时，右上角画一颗克制的暖琥珀提示点
        if (hasPatchDot && (x1 - x0) >= Ui.dp(16) && (y1 - y0) >= Ui.dp(16)) {
            fp.setColor(Theme.c("#E07B39", "#F5A664"));
            c.drawCircle(x1 - Ui.dp(5f), y0 + Ui.dp(5.5f), Ui.dp(2.5f), fp);
        }

        // 课程名（行数按可用高度定，字号由用户设定）
        tp.setColor(cancelled ? cText2 : cText);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(cancelled ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        tp.setTextSize(sp(9.5f * cs));
        float nameLine = tp.getTextSize() * 1.18f;

        float padT = Ui.dp(2.5f);
        float tx = x0 + Ui.dp(6.2f);
        float maxW = (x1 - x0) - Ui.dp(9.5f);
        if (maxW < Ui.dp(12)) maxW = Ui.dp(12);

        String subText = cancelled ? "本周停课" : effRoom;
        tp.setTextSize(sp(8f * cs));
        float roomSize = sp(8f * cs);
        float roomLine = roomSize * 1.18f;
        boolean hasRoom = subText != null && subText.length() > 0;

        float avail = (y1 - y0) - padT * 2;
        int maxName = (int) (avail / nameLine);
        if (maxName < 1) maxName = 1;
        if (hasRoom && maxName > 1) {
            // 给教室留至少一行
            while (maxName > 1 && avail - (maxName - 1) * nameLine < roomLine) maxName--;
        }
        if (maxName > 6) maxName = 6;

        tp.setTypeface(cancelled ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD);
        tp.setStrikeThruText(cancelled);
        tp.setTextSize(sp(9.5f * cs));
        tp.setColor(cancelled ? cText2 : cText);
        float base = y0 + padT + tp.getTextSize() * 0.92f;
        int lines = drawWrap(c, co.name, tx, base, maxW, nameLine, maxName, tp);
        tp.setStrikeThruText(false);
        tp.setTypeface(Typeface.DEFAULT);

        // 教室 / 停课提示：换行显示，空间不够就逐步缩小字号，尽量把名字完整放出来
        if (!hasRoom) return;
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
        tp.setColor(cancelled
                ? Theme.c("#B4BAC2", "#6E747C")
                : Theme.soften(col, Theme.dark() ? 0.88f : 0.82f));
        drawWrap(c, subText, tx, base + used + tp.getTextSize() * 0.9f,
                maxW, roomLine, Math.min(canLines, 3), tp);
    }

    /** 需要几行才放得下 */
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

    /** 这一行最多能放到第几个字符：走原生 Skia Paint.breakText，零临时 String 分配 */
    private int breakAt(String s, int start, float maxW, Paint p) {
        int len = s.length();
        int count = p.breakText(s, start, len, true, maxW, null);
        if (count < 1) count = 1;
        int end = start + count;
        if (end >= len) return len;
        int hy = s.lastIndexOf('-', end - 1);
        if (hy > start && onlyDigits(s, hy + 1, len)) return hy;
        return end;
    }

    /** 剩下的是不是纯数字（楼号 105 / 302 这种），零 substring 分配 */
    private boolean onlyDigits(String s, int from, int to) {
        if (s == null || from >= to) return false;
        for (int i = from; i < to; i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') return false;
        }
        return true;
    }

    private int drawWrap(Canvas c, String s, float x, float y, float maxW, float lineH, int maxLines, Paint p) {
        if (s == null) return 1;
        int len = s.length();
        int n = 0;
        int start = 0;
        while (start < len && n < maxLines) {
            int end = breakAt(s, start, maxW, p);
            if (n == maxLines - 1 && end < len) {
                String line = ellipsis(s, start, len, maxW, p);
                c.drawText(line, x, y + n * lineH, p);
            } else {
                c.drawText(s, start, end, x, y + n * lineH, p);
            }
            n++;
            start = end;
        }
        return Math.max(n, 1);
    }

    private String ellipsis(String s, int start, int len, float maxW, Paint p) {
        if (p.measureText(s, start, len) <= maxW) return s.substring(start, len);
        float ellW = p.measureText("…");
        float avail = Math.max(0f, maxW - ellW);
        int count = p.breakText(s, start, len, true, avail, null);
        if (count < 1) count = 1;
        return s.substring(start, Math.min(len, start + count)) + "…";
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    @Override
    public void computeScroll() {
        if (panScroller.computeScrollOffset()) {
            offX = panScroller.getCurrX();
            offY = panScroller.getCurrY();
            clampOffsets();
            postInvalidateOnAnimation();
        }
    }

    private void enableDragLayer() {
        if (!dragHwLayer) {
            dragHwLayer = true;
            setLayerType(LAYER_TYPE_HARDWARE, null);
        }
    }

    private void clearDragLayer() {
        if (dragHwLayer) {
            dragHwLayer = false;
            setLayerType(LAYER_TYPE_NONE, null);
        }
    }

    private void recycleVelocity() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void cancelCourseLongPress() {
        removeCallbacks(longPressRun);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelCourseLongPress();
        panScroller.forceFinished(true);
        clearDragLayer();
        recycleVelocity();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (S == null) return false;
        scaleDetector.onTouchEvent(e);
        if (scaleDetector.isInProgress() || e.getPointerCount() > 1) {
            cancelCourseLongPress();
            panScroller.forceFinished(true);
            clearDragLayer();
            didScale = true;
            dragging = false;
            swipingWeek = false;
            return true;
        }
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        MotionEvent rawEv = MotionEvent.obtain(e);
        rawEv.setLocation(e.getRawX(), e.getRawY());
        velocityTracker.addMovement(rawEv);
        rawEv.recycle();

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                animate().cancel();
                panScroller.forceFinished(true);
                clearDragLayer();
                cancelCourseLongPress();
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                dragging = false;
                swipingWeek = false;
                didScale = false;
                longPressed = false;
                if (longClickListener != null) {
                    postDelayed(longPressRun, ViewConfiguration.getLongPressTimeout());
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (didScale || longPressed) return true;
                float rawDx = e.getRawX() - downRawX;
                float rawDy = e.getRawY() - downRawY;
                if (!dragging && (Math.abs(rawDx) > slop || Math.abs(rawDy) > slop)) {
                    cancelCourseLongPress();
                    dragging = true;
                    lastX = e.getX();
                    lastY = e.getY();
                    if (swipeListener != null && maxOffX <= 2f
                            && Math.abs(rawDx) > Math.abs(rawDy) * 1.05f) {
                        swipingWeek = true;
                        enableDragLayer();
                    }
                    return true;
                }
                if (swipingWeek) {
                    boolean atEdge = (rawDx > 0f && week <= 1) || (rawDx < 0f && week >= S.totalWeeks);
                    float tx = atEdge ? (rawDx * 0.22f) : (rawDx * 0.82f);
                    float maxDrag = Math.max(Ui.dp(120), getWidth() * 0.45f);
                    if (tx > maxDrag) tx = maxDrag;
                    if (tx < -maxDrag) tx = -maxDrag;
                    setTranslationX(tx);
                    float fade = Math.min(0.20f, Math.abs(tx) / Math.max(1f, getWidth()));
                    setAlpha(1f - fade);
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
                cancelCourseLongPress();
                if (longPressed) {
                    longPressed = false;
                    recycleVelocity();
                    return true;
                }
                if (didScale) {
                    didScale = false;
                    recycleVelocity();
                    return true;
                }
                velocityTracker.computeCurrentVelocity(1000);
                float vx = velocityTracker.getXVelocity();
                float vy = velocityTracker.getYVelocity();
                recycleVelocity();
                if (swipingWeek) {
                    float dx = e.getRawX() - downRawX;
                    boolean sameDirFlick = Math.abs(dx) >= Ui.dp(20)
                            && Math.abs(vx) >= flingSwipeVel
                            && Math.signum(vx) == Math.signum(dx);
                    boolean triggered = Math.abs(dx) >= Ui.dp(44) || sameDirFlick;
                    boolean canPrev = triggered && dx > 0f && week > 1;
                    boolean canNext = triggered && dx < 0f && week < S.totalWeeks;
                    swipingWeek = false;
                    dragging = false;
                    clearDragLayer();
                    if (swipeListener != null && (canPrev || canNext)) {
                        Fx.haptic(this);
                        swipeListener.onSwipe(canNext ? 1 : -1);
                    } else {
                        springBack();
                    }
                    return true;
                }
                if (dragging) {
                    if (maxOffX > 1f || maxOffY > 1f) {
                        if (Math.abs(vx) >= minFlingVel || Math.abs(vy) >= minFlingVel) {
                            panScroller.fling(
                                    Math.round(offX), Math.round(offY),
                                    Math.round(-vx), Math.round(-vy),
                                    0, Math.round(maxOffX),
                                    0, Math.round(maxOffY));
                            postInvalidateOnAnimation();
                        }
                    } else {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (swipeListener != null
                                && Math.abs(dx) >= Ui.dp(44)
                                && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                            boolean canPrev = dx > 0f && week > 1;
                            boolean canNext = dx < 0f && week < S.totalWeeks;
                            if (canPrev || canNext) {
                                Fx.haptic(this);
                                swipeListener.onSwipe(canNext ? 1 : -1);
                            }
                        }
                    }
                    dragging = false;
                } else {
                    onTap(e.getX(), e.getY());
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelCourseLongPress();
                longPressed = false;
                recycleVelocity();
                clearDragLayer();
                if (swipingWeek) springBack();
                swipingWeek = false;
                dragging = false;
                didScale = false;
                return true;
        }
        return true;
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
            // 双击：放大过的格子回到一屏铺满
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

    /** 按内容坐标定位课程（供点击与长按共用） */
    private Store.Course courseAt(float cx, float cy) {
        if (S == null || cx <= leftW || cy <= headH || cellW <= 0f || rowH <= 0f) return null;
        int day = (int) ((cx - leftW) / cellW) + 1;
        int row = (int) ((cy - headH) / rowH) + 1;
        if (day < 1 || day > 7) return null;
        ArrayList<Store.Course> list = (cachedWeek == week && cachedDays[day - 1] != null)
                ? cachedDays[day - 1] : S.coursesOn(day, week);
        for (int i = 0; i < list.size(); i++) {
            Store.Course co = list.get(i);
            if (row >= co.from && row <= co.to) return co;
        }
        return null;
    }

    /** 视口坐标 → 内容坐标，再判断点在哪节课上 */
    private void clickAt(float cx, float cy) {
        if (listener == null) return;
        if (cx <= leftW || cy <= headH) return;     // 表头 / 时间列不响应
        int day = (int) ((cx - leftW) / cellW) + 1;
        int row = (int) ((cy - headH) / rowH) + 1;
        if (day < 1 || day > 7) return;
        ArrayList<Store.Course> list = (cachedWeek == week && cachedDays[day - 1] != null)
                ? cachedDays[day - 1] : S.coursesOn(day, week);
        for (int i = 0; i < list.size(); i++) {
            Store.Course co = list.get(i);
            if (row >= co.from && row <= co.to) {
                Fx.haptic(this);
                triggerFlash(1,
                        leftW + (day - 1) * cellW + Ui.dp(1.5f),
                        headH + (co.from - 1) * rowH + Ui.dp(2),
                        leftW + day * cellW - Ui.dp(1.5f),
                        headH + co.to * rowH - Ui.dp(2));
                listener.onClick(co);
                return;
            }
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
        flashAnim.setDuration(240L);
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
            // 居中柔和「+」号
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

    private void springBack() {
        animate().cancel();
        animate().translationX(0f).alpha(1f)
                .setDuration(220L)
                .setInterpolator(Fx.EASE)
                .withLayer()
                .start();
    }

    /** 双人课表共同空闲高亮块（浅青绿柔光卡片 + 轻描边） */
    private void drawCompareSlots(Canvas c) {
        int fill = Theme.c("#1C1D8F6E", "#283DD6A8");
        int stroke = Theme.c("#6B1D8F6E", "#753DD6A8");
        int textCol = Theme.c("#167358", "#6BE0BE");
        for (int i = 0; i < compareSlots.size(); i++) {
            ScheduleCompare.FreeSlot slot = compareSlots.get(i);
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

    /** 浅灰绘制非本周课程（跳过已被本周课程占用的格子，方便查看整学期空档） */
    private void drawGhostDay(Canvas c, ArrayList<Store.Course> active, int day) {
        for (int i = 0; i < S.courses.size(); i++) {
            Store.Course co = S.courses.get(i);
            if (co.day != day || co.hasWeek(week)) continue;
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
                    maxW, tp.getTextSize() * 1.2f, Math.max(1, (int) ((y1 - y0 - Ui.dp(8)) / (tp.getTextSize() * 1.25f))), tp);
        }
    }

    /** 在本周今日列画出当前实时时刻红线与左侧圆点 */
    private void drawNowLine(Canvas c, int rows) {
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
