package com.liteschedule.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.TimePicker;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    private Store S;
    private FrameLayout body;
    private FrameLayout webHost;
    private AutoLogin autoLogin;
    private boolean autoLogging = false;
    private TextView hWeek, hDate, hSub, hBadge, hPrev, hNext, hBackWeek;
    private final ImageView[] navIcon = new ImageView[2];
    private final NavIconDrawable[] navDrawable = new NavIconDrawable[2];
    private final TextView[] navLabel = new TextView[2];
    /** 悬浮底栏容器与物理滑行胶囊背景（仅今日 / 周课表 2 个主 Tab） */
    private View dockWrapView;
    private View dockPill;
    private LinearLayout dockRow;
    /** 这一轮 showTab 要不要放入场动画（只有真的换页才放） */
    private boolean animIn = false;
    /** 冷启动后的第一屏也要放：否则进来就是「已经摆好」的静态页，看着像刚刷新 */
    private boolean firstPaint = true;
    /** 翻周方向：-1 上一周 / +1 下一周 / 0 不滑（跳周、定时重绘都不滑） */
    private int weekSlideDir = 0;
    /** 这一轮翻周要换网格：方向和上一张网格（showTab 开头会先把它从旧页里摘出来） */
    private int gridSwapDir = 0;
    private View gridOld = null;
    /** 周课表当前那张网格，翻周时拿它当「旧内容」 */
    private View lastGrid = null;
    /** 每换一屏 +1：滑动结束回调靠它判断「自己这一轮是否已经被更新的换页顶掉」 */
    private int pageSerial = 0;
    /** 「正在上课」红点与外圈波纹动画 */
    private android.animation.ObjectAnimator breatheAnim;
    private android.animation.ValueAnimator ringAnim;
    private View breatheDot;
    private View breatheRing;
    private int tab = 0;
    /** 进入设置页之前停留的主 Tab（0 = 今日，1 = 周课表） */
    private int lastMainTab = 0;
    /** 周课表原地双缓冲翻周器（避免每次翻周重建整页造成卡顿） */
    private interface WeekSwitcher {
        void go(int targetWeek);
    }
    private WeekSwitcher weekSwitcher = null;
    /** 周课表双人共同空闲高亮的目标课表（null = 未开启） */
    private Store.ScheduleProfile compareProfile = null;
    /** 设置页上一次的滚动位置：切主题/改档位重建时还原，不跳回顶部 */
    private int settingsScrollY = 0;
    /** 头部的「＋」只在看课表时有意义，设置页要藏起来 */
    private TextView btnPlus;
    /** 头部的「分享」图标按钮，只在周课表页出现 */
    private View btnShare;
    /** 头部右上角设置齿轮入口（替代旧底栏第 3 个设置 Tab） */
    private View btnSettings;
    public static final String ACTION_SHORTCUT_TODAY = "com.liteschedule.app.ACTION_SHORTCUT_TODAY";
    public static final String ACTION_SHORTCUT_WEEK = "com.liteschedule.app.ACTION_SHORTCUT_WEEK";
    public static final String ACTION_SHORTCUT_ADD = "com.liteschedule.app.ACTION_SHORTCUT_ADD";

    /** 今日页「现在该显示什么」的语义指纹：仅当实际显示内容变化时才刷新 */
    private String todayKey = "";
    /** 今日页当前绑定的「周/日/课表」指纹：跨零点或切换课表时才全量重建 */
    private String todayDayKey = "";
    /** 再点当前底栏 Tab 时执行的「回到原点」动作 */
    private Runnable todayRetapAction;
    private Runnable todayLiveRefreshAction;
    private Runnable weekRetapAction;
    private final Handler tick = new Handler(Looper.getMainLooper());
    private final Runnable tickRun = new Runnable() {
        public void run() {
            refreshTodayIfStale();
            if (navDrawable[0] != null) navDrawable[0].refreshDate();
            tick.postDelayed(this, 30000L);
        }
    };
    private int viewWeek = 1;
    /** 今日页当前查看的星期（0 = 今天，1..7 = 本周指定星期） */
    private int todayPickDow = 0;

    /** 上次「打开即更新」的时间，用于 60 秒内去重 */
    private long lastOpenSync = 0L;
    /** 上次自动检查新版本的时间，10 分钟内不重复请求 */
    private long lastUpdateCheck = 0L;
    /** 正在同步中，防止并发重复请求 */
    private boolean syncing = false;
    /** 本次运行是否已经提示过「登录过期」 */
    private boolean expiredPrompted = false;
    /** 网络类失败（解析不到/超时）是否已经自动重试过一次，防止无限重试 */
    private boolean netRetried = false;

    private int cBg, cCard, cText, cText2, cText3, cLine, cAccent, cDanger;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.density = getResources().getDisplayMetrics().density;
        Theme.init(this);          // 先定浅色/深色（App 内三档优先于系统），下面所有取色都走它
        reloadColors();
        applyWindowTheme();        // 系统给的资源主题未必对得上，运行时再纠一次

        S = new Store(this);
        viewWeek = S.weekOf(new Date());
        applySecureScreen();

        setContentView(buildShell());
        repairSyncUrl();
        applyLaunchIntent(getIntent(), true);
        // 桌面小组件重绘、提醒重排与静默网络任务延后到首帧渲染之后，冷启动直出画面不卡首帧
        getWindow().getDecorView().post(new Runnable() {
            public void run() {
                if (isFinishing()) return;
                Store.refreshSideEffectsAsync(MainActivity.this);
                autoSyncOnOpen();
                autoCheckUpdate();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (S != null && body != null) {
            applyLaunchIntent(intent, false);
        }
    }

    /** 处理桌面长按快捷方式（今日 / 周课表 / 快速添加课程） */
    private void applyLaunchIntent(Intent intent, boolean isColdStart) {
        String act = intent == null ? null : intent.getAction();
        if (ACTION_SHORTCUT_WEEK.equals(act)) {
            viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
            showTab(1);
        } else if (ACTION_SHORTCUT_ADD.equals(act)) {
            if (isColdStart) showTab(0);
            body.post(new Runnable() {
                public void run() {
                    if (!isFinishing()) editCourse(null);
                }
            });
        } else if (ACTION_SHORTCUT_TODAY.equals(act)) {
            todayPickDow = 0;
            showTab(0);
        } else if (isColdStart) {
            showTab(0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 回到前台：按用户设置决定能不能截图（默认能，方便截课表）
        applySecureScreen();
        // 可能换了网络（WiFi ↔ 流量），让下次请求重新走一遍系统 DNS
        Net.resetRoute();
        // 从后台切回来也算「打开一次」，同样拉最新课表
        autoSyncOnOpen();
        // 有新版本就提醒（同一个版本说过「以后再说」的，24 小时内不再弹）
        autoCheckUpdate();
        // 不管网络拉没拉到，先把页面按「此刻」重算一遍：自动更新关着 / 拉取失败时，
        // 以前会一直显示上次打开的时间，切回来还是旧的。
        refreshTodayIfStale();
        if (navDrawable[0] != null) navDrawable[0].refreshDate();
        tick.removeCallbacks(tickRun);
        tick.postDelayed(tickRun, 30000L);
        // 页面没重建的话，把「正在上课」红点与波纹呼吸接着跑起来
        if (breatheDot != null && breatheAnim == null && tab == 0) {
            breatheAnim = Fx.breathe(breatheDot);
        }
        if (breatheRing != null && ringAnim == null && tab == 0) {
            ringAnim = Fx.pulseRing(breatheRing);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // 只有「浅色 ↔ 深色」或动态壁纸强调色真的变了才重搭界面；
        // 只是转屏 / 弹出键盘的话，别把用户当前的页面和滚动位置拆掉重来。
        boolean wasDark = Theme.dark();
        int wasAccent = Theme.accent();
        Theme.init(this);
        if (Theme.dark() == wasDark && Theme.accent() == wasAccent) return;
        reloadColors();
        applyWindowTheme();
        setContentView(buildShell());
        showTab(tab);
        applySecureScreen();
        Store.refreshSideEffectsAsync(this);      // 系统换肤后后台刷新桌面卡片，不卡顿当前界面
    }

    /** 把 8 个缓存色从 Theme 重新取一遍（换主题 / 系统换肤后必须调） */
    private void reloadColors() {
        cBg = Theme.bg();
        cCard = Theme.card();
        cText = Theme.text();
        cText2 = Theme.text2();
        cText3 = Theme.text3();
        cLine = Theme.line();
        cAccent = Theme.accent();
        cDanger = Theme.danger();
    }

    /**
     * 窗口本身也要跟着换肤。
     *
     * values-night 只在「系统」深色时生效，而 App 内可以选「始终深色」——
     * 这时系统仍是浅色，资源给的还是浅色主题，弹窗、输入框、状态栏就会白一片。
     * 所以这里在运行时按 Theme.dark() 重新 setTheme，并补齐状态栏 / 导航栏。
     * 必须在 setContentView 之前调用。
     */
    private void applyWindowTheme() {
        // 用自绘主题，而不是裸的 Theme.Material：后者会把 colorAccent 换成系统青色，
        // 弹窗按钮、SeekBar、输入框光标全都会跑色。
        setTheme(Theme.dark() ? R.style.AppThemeDark : R.style.AppThemeLight);
        Window w = getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(cBg));
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Build.VERSION.SDK_INT >= 29 ? Color.TRANSPARENT : cBg);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }
        View dv = w.getDecorView();
        int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!Theme.dark()) {
            f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                f |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
        }
        dv.setSystemUiVisibility(f);
        preferHighRefreshRate(w);
    }

    /** 主动请求同分辨率下的最高屏幕刷新率（90/120/144Hz），避免部分 ROM 对原生 Activity 默认锁 60Hz */
    private void preferHighRefreshRate(Window w) {
        try {
            android.view.Display disp = Build.VERSION.SDK_INT >= 30
                    ? getDisplay()
                    : getWindowManager().getDefaultDisplay();
            if (disp == null) return;
            android.view.Display.Mode cur = disp.getMode();
            android.view.Display.Mode[] modes = disp.getSupportedModes();
            if (cur == null || modes == null || modes.length <= 1) return;
            android.view.Display.Mode best = cur;
            for (int i = 0; i < modes.length; i++) {
                android.view.Display.Mode m = modes[i];
                if (m.getPhysicalWidth() == cur.getPhysicalWidth()
                        && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate()) {
                    best = m;
                }
            }
            if (best.getModeId() != cur.getModeId()) {
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.preferredDisplayModeId = best.getModeId();
                w.setAttributes(lp);
            }
        } catch (Throwable ignored) {
            /* 不支持切刷新率的机型安全跳过 */
        }
    }

    /** 无闪屏换肤：截取旧画面盖在新壳上 220ms 柔和淡出 */
    private void rebuildShellCrossFade(int targetTab) {
        Bitmap snap = null;
        try {
            View oldRoot = findViewById(android.R.id.content);
            if (oldRoot != null && oldRoot.getWidth() > 0 && oldRoot.getHeight() > 0) {
                snap = Bitmap.createBitmap(oldRoot.getWidth(), oldRoot.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(snap);
                oldRoot.draw(cv);
            }
        } catch (Throwable ignored) {
            snap = null;
        }
        reloadColors();
        applyWindowTheme();
        View newShell = buildShell();
        setContentView(newShell);
        showTab(targetTab);
        applySecureScreen();
        if (snap != null && newShell instanceof FrameLayout) {
            final Bitmap bmp = snap;
            final FrameLayout host = (FrameLayout) newShell;
            final ImageView overlay = new ImageView(this);
            overlay.setScaleType(ImageView.ScaleType.FIT_XY);
            overlay.setImageBitmap(bmp);
            overlay.setClickable(false);
            overlay.setFocusable(false);
            host.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            overlay.animate()
                    .alpha(0f)
                    .setDuration(220L)
                    .setInterpolator(Fx.EASE)
                    .withLayer()
                    .withEndAction(new Runnable() {
                        public void run() {
                            host.removeView(overlay);
                            overlay.setImageDrawable(null);
                            if (!bmp.isRecycled()) bmp.recycle();
                        }
                    })
                    .start();
        } else if (snap != null && !snap.isRecycled()) {
            snap.recycle();
        }
    }

    /** 设置页里切主题色：存下来 → 无闪屏过渡重建 → 停在同一子页 */
    private void applyAccent(int idx) {
        if (Theme.accentIndex() == idx) return;
        View cur = body == null ? null : body.getChildAt(0);
        if (cur instanceof ScrollView) settingsScrollY = ((ScrollView) cur).getScrollY();
        Theme.setAccent(this, idx);
        rebuildShellCrossFade(2);
        Store.refreshSideEffectsAsync(this);
        if (idx == Theme.ACCENT_DYNAMIC && !Theme.supportsDynamicColor()) {
            toast("壁纸取色需 Android 12+，当前沿用克莱因蓝");
        } else {
            toast("已切换主题色：" + Theme.ACCENT_NAMES[Theme.accentIndex()]);
        }
    }

    /** 设置页里切主题：存下来 → 无闪屏过渡换肤 → 停在同一子页 */
    private void applyThemeMode(int m) {
        if (Theme.mode() == m) return;
        // 记下当前滚动位置，重建后还在原处，不会跳回顶部
        View cur = body == null ? null : body.getChildAt(0);
        if (cur instanceof ScrollView) settingsScrollY = ((ScrollView) cur).getScrollY();
        Theme.setMode(this, m);
        rebuildShellCrossFade(2);
        Store.refreshSideEffectsAsync(this);      // 后台刷新桌面卡片，切换主题零卡顿
        toast(m == Theme.MODE_LIGHT ? "已切到浅色"
                : m == Theme.MODE_DARK ? "已切到深色" : "跟随系统深浅色");
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 退到后台就停掉「每分钟对时」，不用在你看不见的时候空转
        tick.removeCallbacks(tickRun);
        // 呼吸动画同理：后台跑动画只是白耗电，回到前台 onResume 会接着跑
        if (breatheAnim != null) {
            breatheAnim.cancel();
            breatheAnim = null;
        }
        if (ringAnim != null) {
            ringAnim.cancel();
            ringAnim = null;
        }
        for (int i = 0; i < navDrawable.length; i++) {
            if (navDrawable[i] != null) navDrawable[i].cancel();
        }
        // 一旦切到后台就立刻封住画面：最近任务预览、后台截屏/录屏都拍不到内容。
        // 回到前台时 onResume 会按设置还原，所以不影响你在 App 里主动截图。
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 每次打开（含切回前台）都静默拉一次课表；60 秒内不重复，避免来回切屏反复请求 */
    private void autoSyncOnOpen() {        if (!S.autoSync || S.syncUrl.length() == 0) return;
        long now = System.currentTimeMillis();
        if (now - lastOpenSync > 60L * 1000L) {
            lastOpenSync = now;
            syncNow(true);
        }
    }

    /**
     * 每次进入 App 静默查一次新版本，有更新才弹提醒。
     *
     * 三条自律：
     * 1. 不弹「正在检查」的加载框——用户是来看课表的，不能一进来就被弹窗糊住；
     * 2. 查失败完全不吭声（学校网、路上信号差都很正常），想排查可以点设置里的「检查新版本」；
     * 3. 同一个版本点过「以后再说」的，24 小时内不再弹；10 分钟内切来切去不重复请求。
     */
    private void autoCheckUpdate() {
        if (!S.autoUpdateCheck || S.updateUrl.length() == 0) return;
        long now = System.currentTimeMillis();
        if (now - lastUpdateCheck < Updater.CHECK_GAP_MS) return;
        lastUpdateCheck = now;
        Updater.checkAsync(S.updateUrl, new Updater.CheckCb() {
            public void ok(Updater.Info info) {
                try {
                    int cur = Updater.currentCode(MainActivity.this);
                    String curName = Updater.currentName(MainActivity.this);
                    if (!Updater.shouldPrompt(info, cur, curName,
                            S.skipUpdateCode, S.skipUpdateAt, System.currentTimeMillis())) return;
                    if (isFinishing()) return;
                    showUpdate(info, cur, true);
                } catch (Exception e) {
                    /* 自动检查失败不打扰用户 */
                }
            }

            public void err(String msg) {
                /* 自动检查失败不打扰用户 */
            }
        });
    }

    /**
     * 修历史 bug：早期从教务页面导入时，存下来的接口地址可能是相对路径
     * （/jwglxt/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151），没有域名。
     * 之后每次请求都被补成 https:///jwglxt/...，表现出来就是一直「域名解析失败」。
     * 这里按教务根地址补全并写回，用户不用重新导入。地址本来就完整时什么都不做。
     */
    private void repairSyncUrl() {
        if (S == null || S.syncUrl.length() == 0) return;
        String base = S.eduBase.length() > 0 ? S.eduBase : DEFAULT_EDU;
        String fixed = Store.fixUrl(S.syncUrl, base);
        String hdr = Store.fixReferer(S.syncHeader, base);
        if (fixed.equals(S.syncUrl) && hdr.equals(S.syncHeader)) return;
        S.syncUrl = fixed;
        S.syncHeader = hdr;
        S.save();
        toast("已修好数据地址：" + hostOf(fixed));
    }

    @Override
    protected void onDestroy() {
        try {
            if (autoLogin != null) {
                autoLogin.cancel();
                autoLogin = null;
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
        super.onDestroy();
    }

    /* ================= 外壳 ================= */

    private View buildShell() {
        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundColor(cBg);

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(cBg);

        // 方案 A 极简 2 行全宽融合头栏（锁死高度，切页零抖动，彻底消除重复文字与窄屏截断）
        final LinearLayout hd = Ui.col(this);
        hd.setPadding(Ui.dp(18), Ui.dp(12), Ui.dp(14), Ui.dp(8));

        LinearLayout hMainRow = Ui.row(this);
        hMainRow.setGravity(Gravity.CENTER_VERTICAL);

        hPrev = Ui.tv(this, "‹", 17f, cText, true);
        hPrev.setGravity(Gravity.CENTER);
        hPrev.setBackground(Ui.bg(Theme.fillSoft(), 14));
        hPrev.setVisibility(View.GONE);
        Fx.press(hPrev);
        LinearLayout.LayoutParams hplp = Ui.lp(Ui.dp(28), Ui.dp(28));
        hplp.rightMargin = Ui.dp(6);
        hMainRow.addView(hPrev, hplp);

        hDate = Ui.tv(this, "", 20.5f, cText, true);
        hDate.setFontFeatureSettings("tnum");
        hDate.setSingleLine(true);
        hDate.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hDate.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        hMainRow.addView(hDate, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34)));

        hBadge = Ui.tv(this, "", 11.5f, cAccent, true);
        hBadge.setFontFeatureSettings("tnum");
        hBadge.setBackground(Ui.bg(Theme.accentSoft(), 8));
        hBadge.setPadding(Ui.dp(7), Ui.dp(2), Ui.dp(7), Ui.dp(2));
        hBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams hblp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hblp.leftMargin = Ui.dp(8);
        hMainRow.addView(hBadge, hblp);

        hNext = Ui.tv(this, "›", 17f, cText, true);
        hNext.setGravity(Gravity.CENTER);
        hNext.setBackground(Ui.bg(Theme.fillSoft(), 14));
        hNext.setVisibility(View.GONE);
        Fx.press(hNext);
        LinearLayout.LayoutParams hnlp = Ui.lp(Ui.dp(28), Ui.dp(28));
        hnlp.leftMargin = Ui.dp(6);
        hMainRow.addView(hNext, hnlp);

        hMainRow.addView(new View(this), Ui.lp(0, 1, 1f));

        // 轻盈圆润顶栏操作按钮（去除厚重方框描边）
        TextView plus = Ui.tv(this, "+", 20f, cText, false);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.bg(Theme.fillSoft(), 18));
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { editCourse(null); }
        });
        Fx.press(plus);
        LinearLayout.LayoutParams plBtnLp = Ui.lp(Ui.dp(34), Ui.dp(34));
        plBtnLp.leftMargin = Ui.dp(6);
        hMainRow.addView(plus, plBtnLp);
        btnPlus = plus;

        ImageView share = new ImageView(this);
        share.setImageResource(R.drawable.ic_share);
        share.setColorFilter(cText);
        share.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        share.setBackground(Ui.bg(Theme.fillSoft(), 18));
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareWeek(); }
        });
        Fx.press(share);
        LinearLayout.LayoutParams shlp = Ui.lp(Ui.dp(34), Ui.dp(34));
        shlp.leftMargin = Ui.dp(6);
        hMainRow.addView(share, shlp);
        btnShare = share;

        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setColorFilter(cText);
        gear.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        gear.setBackground(Ui.bg(Theme.fillSoft(), 18));
        gear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                if (tab == 0 || tab == 1) lastMainTab = tab;
                showTab(2);
            }
        });
        Fx.press(gear);
        LinearLayout.LayoutParams glpBtn = Ui.lp(Ui.dp(34), Ui.dp(34));
        glpBtn.leftMargin = Ui.dp(6);
        hMainRow.addView(gear, glpBtn);
        btnSettings = gear;

        hd.addView(hMainRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(36)));

        LinearLayout hSubRow = Ui.row(this);
        hSubRow.setGravity(Gravity.CENTER_VERTICAL);

        hWeek = Ui.tv(this, "", 12f, cText2, true);
        hWeek.setSingleLine(true);
        hWeek.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hWeek.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        hSubRow.addView(hWeek, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(22)));

        hSub = Ui.tv(this, "", 12f, cText3, false);
        hSub.setFontFeatureSettings("tnum");
        hSub.setSingleLine(true);
        hSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hSub.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hslp = Ui.lp(0, Ui.dp(22), 1f);
        hslp.leftMargin = Ui.dp(6);
        hSubRow.addView(hSub, hslp);

        hBackWeek = Ui.tv(this, "", 11.5f, cAccent, true);
        hBackWeek.setGravity(Gravity.CENTER);
        hBackWeek.setVisibility(View.GONE);
        LinearLayout.LayoutParams hbwLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hbwLp.leftMargin = Ui.dp(8);
        hSubRow.addView(hBackWeek, hbwLp);

        LinearLayout.LayoutParams subRowLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(22));
        subRowLp.topMargin = Ui.dp(4);
        hd.addView(hSubRow, subRowLp);

        root.addView(hd, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        body = new FrameLayout(this);
        root.addView(body, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 自动登录用的隐形 WebView 容器
        webHost = new FrameLayout(this);
        webHost.setAlpha(0f);
        webHost.setVisibility(View.INVISIBLE);
        root.addView(webHost, Ui.lp(Ui.dp(1), Ui.dp(1)));

        outer.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2-Tab 极简悬浮胶囊底栏（今日 | 周课表）
        final FrameLayout dockWrap = new FrameLayout(this);
        dockWrapView = dockWrap;
        dockWrap.setClipToPadding(false);
        dockWrap.setPadding(Ui.dp(56), Ui.dp(6), Ui.dp(56), Ui.dp(14));

        final int dockTouchSlop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        FrameLayout dockCard = new FrameLayout(this) {
            private float downX, downY, startPillX;
            private boolean swiping;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        startPillX = dockPill != null ? dockPill.getTranslationX() : 0f;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > dockTouchSlop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                            swiping = true;
                            if (dockPill != null) dockPill.animate().cancel();
                            return true;
                        }
                        return false;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        return false;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (!swiping) return super.onTouchEvent(ev);
                float slotW = (dockRow != null && dockRow.getWidth() > 0) ? dockRow.getWidth() / 2f : Ui.dp(96);
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_MOVE:
                        if (dockPill != null) {
                            float nx = startPillX + (ev.getX() - downX);
                            if (nx < 0f) nx = 0f;
                            if (nx > slotW) nx = slotW;
                            dockPill.setTranslationX(nx);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        float dx = ev.getX() - downX;
                        float curX = dockPill != null ? dockPill.getTranslationX() : startPillX;
                        int target = Math.abs(dx) > Ui.dp(18)
                                ? (dx > 0f ? 1 : 0)
                                : (curX >= slotW * 0.5f ? 1 : 0);
                        if (target != tab) {
                            Fx.haptic(this);
                            showTab(target);
                        } else {
                            if (dockPill != null) {
                                dockPill.animate().cancel();
                                dockPill.animate().translationX(tab * slotW)
                                        .setDuration(160L).setInterpolator(Fx.EASE).withLayer().start();
                            }
                            if (Math.abs(dx) > Ui.dp(12) && tab < 2 && navDrawable[tab] != null) {
                                Fx.haptic(this);
                                navDrawable[tab].play();
                            }
                        }
                        return true;
                }
                return true;
            }
        };
        dockCard.setBackground(Ui.bg(cCard, 28, 1, Theme.c("#14000000", "#22FFFFFF")));
        dockCard.setElevation(Ui.dp(8));
        Ui.shadow(dockCard, 28);
        dockCard.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));

        final View pill = new View(this);
        pill.setBackground(Ui.bg(Theme.accentSoft(), 22));
        dockPill = pill;
        dockCard.addView(pill, new FrameLayout.LayoutParams(
                Ui.dp(96), ViewGroup.LayoutParams.MATCH_PARENT));

        final LinearLayout nav = Ui.row(this);
        dockRow = nav;
        String[] names = {"今日", "周课表"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            LinearLayout it = Ui.row(this);
            it.setGravity(Gravity.CENTER);
            it.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));

            NavIconDrawable nd = new NavIconDrawable(i == 0
                    ? NavIconDrawable.TYPE_TODAY : NavIconDrawable.TYPE_WEEK);
            ImageView ic = new ImageView(this);
            ic.setImageDrawable(nd);
            ic.setColorFilter(cText3);
            it.addView(ic, Ui.lp(Ui.dp(20), Ui.dp(20)));

            TextView lb = Ui.tv(this, names[i], 13f, cText3, false);
            LinearLayout.LayoutParams llp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.leftMargin = Ui.dp(6);
            it.addView(lb, llp);

            it.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    if (idx == tab) {
                        if (idx == 0 && todayRetapAction != null) todayRetapAction.run();
                        else if (idx == 1 && weekRetapAction != null) weekRetapAction.run();
                        if (navDrawable[idx] != null) navDrawable[idx].play();
                        return;
                    }
                    showTab(idx);
                }
            });
            Fx.press(it);
            nav.addView(it, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navIcon[i] = ic;
            navDrawable[i] = nd;
            navLabel[i] = lb;
        }
        dockCard.addView(nav, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        nav.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                int w = r - l;
                int h = b - t;
                if (w > 0 && h > 0 && dockPill != null) {
                    int slotW = w / 2;
                    ViewGroup.LayoutParams lp = dockPill.getLayoutParams();
                    if (lp.width != slotW || lp.height != h) {
                        lp.width = slotW;
                        lp.height = h;
                        dockPill.setLayoutParams(lp);
                    }
                    int activeIdx = (tab == 1) ? 1 : 0;
                    dockPill.setTranslationX(activeIdx * (float) slotW);
                }
            }
        });

        dockWrap.addView(dockCard, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dockLp.gravity = Gravity.BOTTOM;
        outer.addView(dockWrap, dockLp);

        // Edge-to-Edge 系统安全区适配：顶部状态栏 & 底部手势导航条
        outer.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public android.view.WindowInsets onApplyWindowInsets(View v, android.view.WindowInsets insets) {
                int topInset = insets.getSystemWindowInsetTop();
                int bottomInset = insets.getSystemWindowInsetBottom();
                hd.setPadding(Ui.dp(18), Ui.dp(10) + topInset, Ui.dp(14), Ui.dp(10));
                dockWrap.setPadding(Ui.dp(56), Ui.dp(6), Ui.dp(56), Ui.dp(12) + bottomInset);
                return insets;
            }
        });
        return outer;
    }

    @Override
    public void onBackPressed() {
        if (tab == 2) {
            showTab(lastMainTab);
            return;
        }
        super.onBackPressed();
    }

    private View spacer(int h) {
        return Ui.space(this, h);
    }

    private void showTab(int t) {
        if (tab == 2 && body.getChildCount() > 0) {
            View cur = body.getChildAt(0);
            if (cur instanceof ScrollView) settingsScrollY = cur.getScrollY();
        }
        boolean tabChanged = (tab != t);
        animIn = tabChanged || firstPaint;
        firstPaint = false;
        stopLivePulse();
        tab = t;
        if (t == 0 || t == 1) lastMainTab = t;

        // 悬浮 2-Tab 胶囊底栏：在主页面滑行展示，进入设置页平滑收起
        if (dockWrapView != null) {
            if (t == 2) {
                if (tabChanged && dockWrapView.getVisibility() == View.VISIBLE) {
                    dockWrapView.animate().cancel();
                    dockWrapView.animate().translationY(Ui.dp(72)).alpha(0f)
                            .setDuration(180L).setInterpolator(Fx.EASE)
                            .withEndAction(new Runnable() {
                                public void run() {
                                    if (tab == 2 && dockWrapView != null) {
                                        dockWrapView.setVisibility(View.GONE);
                                    }
                                }
                            }).start();
                } else {
                    dockWrapView.setVisibility(View.GONE);
                }
            } else {
                dockWrapView.animate().cancel();
                boolean wasHidden = dockWrapView.getVisibility() != View.VISIBLE;
                dockWrapView.setVisibility(View.VISIBLE);
                if (wasHidden && tabChanged) {
                    dockWrapView.setTranslationY(Ui.dp(40));
                    dockWrapView.setAlpha(0f);
                    dockWrapView.animate().translationY(0f).alpha(1f)
                            .setDuration(210L).setInterpolator(Fx.EASE).start();
                } else {
                    dockWrapView.setTranslationY(0f);
                    dockWrapView.setAlpha(1f);
                }
            }
        }
        if (t < 2) {
            if (dockPill != null && dockRow != null && dockRow.getWidth() > 0) {
                float targetX = t * (dockRow.getWidth() / 2f);
                if (tabChanged) {
                    dockPill.animate().cancel();
                    dockPill.animate().translationX(targetX)
                            .setDuration(220L)
                            .setInterpolator(Fx.EASE)
                            .withLayer()
                            .start();
                } else {
                    dockPill.setTranslationX(targetX);
                }
            }
            for (int i = 0; i < 2; i++) {
                boolean on = (i == t);
                int c = on ? cAccent : cText3;
                int from = Fx.navFrom(navLabel[i]);
                navIcon[i].setColorFilter(c);
                navLabel[i].setTextColor(c);
                navLabel[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT,
                        on ? Typeface.BOLD : Typeface.NORMAL);
                if (navDrawable[i] != null) {
                    navDrawable[i].setSelectedState(on, on && tabChanged, 55L);
                }
                if (tabChanged) {
                    Fx.navTint(navIcon[i], navLabel[i], from, c);
                }
            }
        }
        if (btnPlus != null) btnPlus.setVisibility(t == 2 ? View.GONE : View.VISIBLE);
        if (btnShare != null) btnShare.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        if (btnSettings != null) btnSettings.setVisibility(t == 2 ? View.GONE : View.VISIBLE);
        hWeek.setPadding(0, 0, 0, 0);
        hWeek.setTextColor(cText2);
        hWeek.setOnClickListener(null);
        hDate.setOnClickListener(null);
        if (hBadge != null) hBadge.setVisibility(View.GONE);
        if (hPrev != null) { hPrev.setVisibility(View.GONE); hPrev.setOnClickListener(null); }
        if (hNext != null) { hNext.setVisibility(View.GONE); hNext.setOnClickListener(null); }
        if (hBackWeek != null) { hBackWeek.setVisibility(View.GONE); hBackWeek.setOnClickListener(null); }

        gridSwapDir = (t == 1) ? weekSlideDir : 0;
        if (t != 0) {
            todayRetapAction = null;
            todayLiveRefreshAction = null;
        }
        if (t != 1) {
            lastGrid = null;
            weekSwitcher = null;
            weekRetapAction = null;
        }
        weekSlideDir = 0;
        if (gridSwapDir != 0 && lastGrid != null && lastGrid.getParent() != null) {
            ((ViewGroup) lastGrid.getParent()).removeView(lastGrid);
            gridOld = lastGrid;
        } else {
            gridOld = null;
        }
        while (body.getChildCount() > 1) body.removeViewAt(body.getChildCount() - 1);
        final View old = body.getChildCount() > 0 ? body.getChildAt(0) : null;
        final boolean fadeSwap = tabChanged && old != null;
        if (!fadeSwap) body.removeAllViews();

        final View v;
        if (t == 0) v = buildToday();
        else if (t == 1) v = buildWeek();
        else v = buildSettings();
        body.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (t == 2) keepScroll(v, settingsScrollY);

        final int serial = ++pageSerial;
        if (fadeSwap) {
            final View out = old;
            Fx.fadeOut(out, new Runnable() {
                public void run() {
                    if (serial != pageSerial) return;
                    if (out.getParent() == body) body.removeView(out);
                }
            });
        }
        if (animIn) Fx.fadeIn(v, 0L);
        animIn = false;
    }

    private void stopLivePulse() {
        if (breatheAnim != null) {
            breatheAnim.cancel();
            breatheAnim = null;
        }
        if (ringAnim != null) {
            ringAnim.cancel();
            ringAnim = null;
        }
        breatheDot = null;
        breatheRing = null;
    }

    private void setHeaderText(String weekTxt, String dateTxt, String subTxt, boolean animate) {
        hWeek.animate().cancel();
        hDate.animate().cancel();
        hSub.animate().cancel();
        hWeek.setAlpha(1f);
        hDate.setAlpha(1f);
        hSub.setAlpha(1f);
        hWeek.setTranslationY(0f);
        hDate.setTranslationY(0f);
        hSub.setTranslationY(0f);
        hWeek.setText(weekTxt);
        hDate.setText(dateTxt);
        hSub.setText(subTxt);
    }

    /**
     * 重建后把滚动位置贴回去。
     * 必须等这一轮布局算完再滚：attached 时就滚会被当成越界，直接夹回 0。
     */
    private void keepScroll(View v, final int y) {
        if (y <= 0 || !(v instanceof ScrollView)) return;
        final ScrollView sv = (ScrollView) v;
        sv.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    public void onGlobalLayout() {
                        sv.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        sv.scrollTo(0, y);
                    }
                });
    }

    /** 当前日历日期与课表指纹（跨零点或切换课表时变化） */
    private String todayDayKeyOf(Date now) {
        return S.weekOf(now) + "/" + Store.dayIndex(now) + "/" + S.activeProfileId;
    }

    /**
     * 今日页「可见内容语义指纹」：
     * - 正在查看非今天日期时，分钟跳动不改变指纹，彻底避免看明天/后天时被整点重置；
     * - 当天全部下课或全天无课时，分钟跳动也不触发无意义重绘；
     * - 仅当「正在上课 / 即将上课」倒计时变化或跨零点时才刷新。
     */
    private String todayKeyOf() {
        Date now = new Date();
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int w = S.weekOf(now);
        int realDow = Store.dayIndex(now);
        String dayPart = todayDayKeyOf(now);
        if (todayPickDow >= 1 && todayPickDow <= 7 && todayPickDow != realDow) {
            return dayPart + "/other:" + todayPickDow;
        }
        if (!S.inTerm(w)) return dayPart + "/off";
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        ArrayList<Store.Course> list = S.coursesOn(realDow, w);
        Store.Course live = null;
        Store.Course next = null;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (S.isCancelled(c, w)) continue;
            int s = S.startMin(c), e = S.endMin(c);
            if (nowMin >= s && nowMin < e) {
                live = c;
                break;
            }
            if (next == null && s > nowMin) next = c;
        }
        if (live != null) return dayPart + "/live:" + live.id + ":" + (S.endMin(live) - nowMin);
        if (next != null) return dayPart + "/next:" + next.id + ":" + (S.startMin(next) - nowMin);
        return dayPart + "/done";
    }

    /** 只在今日页生效：跨零点全量重建，同日倒计时变化则就地局部刷新（不闪屏、不丢缓存） */
    private void refreshTodayIfStale() {
        if (S == null || tab != 0 || isFinishing()) return;
        String nextKey = todayKeyOf();
        if (nextKey.equals(todayKey)) return;
        String nextDayKey = todayDayKeyOf(new Date());
        if (!nextDayKey.equals(todayDayKey) || todayLiveRefreshAction == null) {
            int y = 0;
            if (body.getChildCount() > 0) {
                View cur = body.getChildAt(0);
                if (cur instanceof ScrollView) y = cur.getScrollY();
            }
            if (!nextDayKey.equals(todayDayKey)) todayPickDow = 0;
            showTab(0);
            if (body.getChildCount() > 0) keepScroll(body.getChildAt(0), y);
        } else {
            todayKey = nextKey;
            todayLiveRefreshAction.run();
        }
    }

    /* ================= 今日 ================= */

    private View buildToday() {
        final Date now = new Date();
        todayDayKey = todayDayKeyOf(now);
        todayKey = todayKeyOf();
        final Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        final int w = S.weekOf(now);
        final int realDow = Store.dayIndex(now);
        final int initialDow = (todayPickDow >= 1 && todayPickDow <= 7) ? todayPickDow : realDow;
        final int[] curDowRef = new int[]{initialDow};
        final int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);

        updateTodayHeader(nc, w, realDow, initialDow, animIn && !firstPaint);
        hWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        todayPickDow = 0;
                        showTab(0);
                    }
                });
            }
        });

        /* --- 7 天快捷日期条（独立高亮滑块丝滑滑动 + 下方内容支持左右轻滑切天） --- */
        final LinearLayout[] dayCells = new LinearLayout[7];
        final TextView[] dayTvDay = new TextView[7];
        final TextView[] dayTvNum = new TextView[7];
        final View[] dayDots = new View[7];
        final FrameLayout todayHost = new FrameLayout(this);
        todayHost.setClipChildren(false);
        todayHost.setClipToPadding(false);

        final View[] activeDayView = new View[1];
        final int todaySlop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final ScrollView sv = new ScrollView(this) {
            private float downX, downY;
            private boolean swiping;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > todaySlop && Math.abs(dx) > Math.abs(dy) * 1.55f) {
                            swiping = true;
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        break;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (!swiping) return super.onTouchEvent(ev);
                View cur = activeDayView[0];
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_MOVE:
                        if (cur != null) {
                            float dx = ev.getX() - downX;
                            float maxNudge = Ui.dp(22);
                            float tx = Math.max(-maxNudge, Math.min(maxNudge, dx * 0.14f));
                            cur.animate().cancel();
                            cur.setTranslationX(tx);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        float dx = ev.getX() - downX;
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(dx) > Ui.dp(42)) {
                            int nextDow = curDowRef[0] + (dx < 0f ? 1 : -1);
                            if (nextDow >= 1 && nextDow <= 7 && dayCells[nextDow - 1] != null) {
                                dayCells[nextDow - 1].performClick();
                                return true;
                            }
                            // 已到周一/周日边界：轻震回弹提示
                            Fx.haptic(this);
                        }
                        if (cur != null) {
                            cur.animate().cancel();
                            cur.animate().translationX(0f)
                                    .setDuration(160L).setInterpolator(Fx.EASE).start();
                        }
                        return true;
                }
                return true;
            }
        };
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipToPadding(false);
        sv.setClipChildren(false);
        LinearLayout col = Ui.col(this);
        col.setClipToPadding(false);
        col.setClipChildren(false);
        col.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(96));

        final LinearLayout stripBar = Ui.row(this);
        // 注意：stripPill 不设 elevation，保持与 stripBar 同层（Z=0），确保文字稳稳绘制在滑块上方
        final View stripPill = new View(this);
        stripPill.setBackground(Ui.bg(cAccent, 13));
        final boolean[] pillReady = new boolean[]{false};
        final int[] lastBarW = new int[]{0};
        final int[] swapSerial = new int[]{0};
        final View[] dayCache = new View[7];

        FrameLayout stripCard = new FrameLayout(this) {
            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                LinearLayout activeCell = dayCells[curDowRef[0] - 1];
                int barW = stripBar.getWidth();
                int barH = stripBar.getHeight();
                if (activeCell != null && activeCell.getWidth() > 0 && barH > 0) {
                    int padL = getPaddingLeft();
                    int padT = getPaddingTop();
                    // 直接在 onLayout 内按格子像素摆放滑块基准框，不触发二次 requestLayout，不打断滑行动画
                    stripPill.layout(padL, padT, padL + activeCell.getWidth(), padT + barH);
                    if (!pillReady[0] || barW != lastBarW[0]) {
                        pillReady[0] = true;
                        lastBarW[0] = barW;
                        stripPill.animate().cancel();
                        stripPill.setTranslationX(activeCell.getLeft());
                    }
                }
            }
        };
        // 方案 A：去外层白卡套娃，7 天日期直接贴背景通透排开
        stripCard.setBackground(null);
        stripCard.setElevation(0f);
        stripCard.setPadding(0, Ui.dp(2), 0, Ui.dp(2));
        stripCard.addView(stripPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        for (int d = 1; d <= 7; d++) {
            final int dayNum = d;
            final int idx = d - 1;
            Calendar dc = (Calendar) nc.clone();
            dc.add(Calendar.DAY_OF_MONTH, d - realDow);
            boolean hasCls = false;
            if (S.inTerm(w)) {
                ArrayList<Store.Course> dayList = S.coursesOn(d, w);
                for (int k = 0; k < dayList.size(); k++) {
                    if (!S.isCancelled(dayList.get(k), w)) {
                        hasCls = true;
                        break;
                    }
                }
            }

            LinearLayout cell = Ui.col(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, Ui.dp(7), 0, Ui.dp(7));

            TextView tvDay = Ui.tv(this, Store.DAY_SHORT[idx], 10.5f, cText3, true);
            tvDay.setGravity(Gravity.CENTER);
            cell.addView(tvDay);

            TextView tvNum = Ui.tv(this, String.valueOf(dc.get(Calendar.DAY_OF_MONTH)), 14f, cText, true);
            tvNum.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(2);
            cell.addView(tvNum, nlp);

            View dot = new View(this);
            dot.setVisibility(hasCls ? View.VISIBLE : View.INVISIBLE);
            LinearLayout.LayoutParams dotLp = Ui.lp(Ui.dp(4), Ui.dp(4));
            dotLp.topMargin = Ui.dp(3);
            cell.addView(dot, dotLp);

            dayCells[idx] = cell;
            dayTvDay[idx] = tvDay;
            dayTvNum[idx] = tvNum;
            dayDots[idx] = dot;

            cell.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (dayNum == curDowRef[0]) return;
                    Fx.haptic(v);
                    int dir = dayNum > curDowRef[0] ? 1 : -1;
                    curDowRef[0] = dayNum;
                    todayPickDow = (dayNum == realDow) ? 0 : dayNum;
                    styleDayStrip(dayCells, dayTvDay, dayTvNum, dayDots, realDow, dayNum);
                    LinearLayout targetCell = dayCells[dayNum - 1];
                    if (targetCell != null && targetCell.getWidth() > 0) {
                        stripPill.animate().cancel();
                        stripPill.animate()
                                .translationX(targetCell.getLeft())
                                .setDuration(240L)
                                .setInterpolator(Fx.EASE)
                                .withLayer()
                                .start();
                    }
                    updateTodayHeader(nc, w, realDow, dayNum, true);
                    todayKey = todayKeyOf();
                    Date freshNow = new Date();
                    Calendar freshCal = Calendar.getInstance();
                    freshCal.setTime(freshNow);
                    int freshMin = freshCal.get(Calendar.HOUR_OF_DAY) * 60 + freshCal.get(Calendar.MINUTE);
                    swapTodayContent(todayHost, swapSerial, dayCache, activeDayView,
                            freshNow, w, realDow, dayNum, freshMin, dir,
                            new Runnable() {
                                public void run() {
                                    if (curDowRef[0] != realDow) {
                                        dayCells[realDow - 1].performClick();
                                    }
                                }
                            });
                }
            });
            Fx.press(cell);
            stripBar.addView(cell, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        stripCard.addView(stripBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        styleDayStrip(dayCells, dayTvDay, dayTvNum, dayDots, realDow, initialDow);
        LinearLayout.LayoutParams sblp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.bottomMargin = Ui.dp(12);
        col.addView(stripCard, sblp);

        final Runnable backToTodayRun = new Runnable() {
            public void run() {
                if (curDowRef[0] != realDow) {
                    dayCells[realDow - 1].performClick();
                }
            }
        };
        View firstContent = buildTodayContent(now, w, realDow, initialDow, nowMin, animIn, backToTodayRun);
        if (initialDow != realDow) dayCache[initialDow - 1] = firstContent;
        activeDayView[0] = firstContent;
        todayHost.addView(firstContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(todayHost, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 再点底部「今日」：不在今天就滑回今天；已在今天且滚下去了就平滑滚回顶部
        todayRetapAction = new Runnable() {
            public void run() {
                if (curDowRef[0] != realDow && dayCells[realDow - 1] != null) {
                    dayCells[realDow - 1].performClick();
                } else if (sv.getScrollY() > 0) {
                    sv.smoothScrollTo(0, 0);
                }
            }
        };

        // 同日倒计时变化时的就地局部刷新（保留日期条、保留 dayCache、保留滚动位置）
        todayLiveRefreshAction = new Runnable() {
            public void run() {
                if (curDowRef[0] != realDow) return;
                swapSerial[0]++;
                stopLivePulse();
                Date freshNow = new Date();
                Calendar freshCal = Calendar.getInstance();
                freshCal.setTime(freshNow);
                int freshMin = freshCal.get(Calendar.HOUR_OF_DAY) * 60 + freshCal.get(Calendar.MINUTE);
                View updated = buildTodayContent(freshNow, w, realDow, realDow, freshMin, false, backToTodayRun);
                todayHost.removeAllViews();
                activeDayView[0] = updated;
                todayHost.addView(updated, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        };

        sv.addView(col);
        return sv;
    }

    private void updateTodayHeader(Calendar nc, int w, int realDow, int showDow, boolean animate) {
        Calendar showCal = (Calendar) nc.clone();
        showCal.add(Calendar.DAY_OF_MONTH, showDow - realDow);
        String dt = (showCal.get(Calendar.MONTH) + 1) + " 月 " + showCal.get(Calendar.DAY_OF_MONTH) + " 日";
        String wk = S.activeProfileName + " ▾";
        setHeaderText(wk, dt, "", animate);
        if (hBadge != null) {
            hBadge.setText(S.inTerm(w) ? ("第 " + w + " 周") : "假期中");
            hBadge.setVisibility(View.VISIBLE);
        }
    }

    private void styleDayStrip(LinearLayout[] cells, TextView[] tvDay, TextView[] tvNum, View[] dots,
                               int realDow, int selectedDow) {
        for (int i = 0; i < 7; i++) {
            int d = i + 1;
            boolean sel = (d == selectedDow);
            boolean isToday = (d == realDow);
            // 选中态底色交给独立滑块 stripPill，此处仅给非选中时的「今天」留柔和浅底
            if (!sel && isToday) cells[i].setBackground(Ui.bg(Theme.accentSoft(), 13));
            else cells[i].setBackground(null);

            tvDay[i].setTextColor(sel ? Theme.accentOn() : (isToday ? cAccent : cText3));
            tvNum[i].setTextColor(sel ? Theme.accentOn() : (isToday ? cAccent : cText));
            dots[i].setBackground(Ui.bg(sel ? Theme.accentOn() : cAccent, 2));
        }
    }

    private void swapTodayContent(final FrameLayout host, final int[] serialRef,
                                  final View[] dayCache, final View[] activeDayView,
                                  Date now, int w, int realDow, int showDow,
                                  int nowMin, final int dir, Runnable backToToday) {
        stopLivePulse();
        final int seq = ++serialRef[0];

        // 清理上一次未跑完动画的残留旧视图，只保留当前正在展示的那一份作为滑出对象
        final View old = activeDayView[0];
        for (int i = host.getChildCount() - 1; i >= 0; i--) {
            View ch = host.getChildAt(i);
            ch.animate().cancel();
            if (ch != old) {
                ch.setTranslationX(0f);
                ch.setAlpha(1f);
                host.removeViewAt(i);
            }
        }

        // 非当天视图走轻量懒缓存，切回已看过的日期零重建开销；当天实时重建保证进度条与红点呼吸最新
        View cached = (showDow != realDow) ? dayCache[showDow - 1] : null;
        final View next = cached != null
                ? cached
                : buildTodayContent(now, w, realDow, showDow, nowMin, true, backToToday);
        if (showDow != realDow) dayCache[showDow - 1] = next;
        if (next.getParent() instanceof ViewGroup) {
            ((ViewGroup) next.getParent()).removeView(next);
        }
        next.animate().cancel();
        next.setAlpha(1f);
        activeDayView[0] = next;

        int hostW = host.getWidth() > 0
                ? host.getWidth()
                : (getResources().getDisplayMetrics().widthPixels - Ui.dp(32));
        final float span = hostW + Ui.dp(24); // 24dp 隔离缝：全程零像素重叠、不透明整幅滑行，彻底零残影

        next.setTranslationX(dir > 0 ? span : -span);
        host.addView(next, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 等新视图完成 measure/layout 再同帧启动 GPU 硬件层推拉，避免首帧抢布局掉帧
        next.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                try {
                    next.getViewTreeObserver().removeOnPreDrawListener(this);
                } catch (Throwable ignored) {
                }
                if (seq != serialRef[0]) return true;
                if (old != null && old != next && old.getParent() == host) {
                    old.setAlpha(1f);
                    old.animate().cancel();
                    old.animate()
                            .translationX(dir > 0 ? -span : span)
                            .setDuration(240L)
                            .setInterpolator(Fx.EASE)
                            .withLayer()
                            .start();
                }
                next.animate().cancel();
                next.animate()
                        .translationX(0f)
                        .setDuration(240L)
                        .setInterpolator(Fx.EASE)
                        .withLayer()
                        .withEndAction(new Runnable() {
                            public void run() {
                                if (old != null && old != next && old.getParent() == host) {
                                    old.setTranslationX(0f);
                                    old.setAlpha(1f);
                                    host.removeView(old);
                                }
                            }
                        })
                        .start();
                return true;
            }
        });
    }

    private View buildTodayContent(final Date now, final int w, final int realDow, final int showDow,
                                   int nowMin, boolean animateItems, final Runnable backToToday) {
        final boolean isRealToday = (showDow == realDow);
        LinearLayout col = Ui.colFull(this);
        col.setClipChildren(false);
        col.setClipToPadding(false);

        final ArrayList<Store.Course> list = S.inTerm(w) ? S.coursesOn(showDow, w) : new ArrayList<Store.Course>();
        String overrideRule = S.inTerm(w) ? S.overrideOn(showDow, w) : null;

        Store.Course live = null, next = null, firstActive = null;
        int activeCount = 0;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (S.isCancelled(c, w)) continue;
            activeCount++;
            if (firstActive == null) firstActive = c;
            if (isRealToday) {
                int s = S.startMin(c), e = S.endMin(c);
                if (live == null && nowMin >= s && nowMin < e) live = c;
                if (next == null && nowMin < s) next = c;
            }
        }
        Store.NextUp nu = isRealToday ? S.nextUp(now) : null;

        /* --- 方案 A：按场景自适应，彻底砍掉非今天复读 Hero 卡与无课日双空卡 --- */
        if (isRealToday) {
            String accent = "#8A9099";
            if (live != null) accent = live.color;
            else if (next != null) accent = next.color;
            else if (nu != null) accent = "#3B6FE0";

            LinearLayout hero = Ui.row(this);
            hero.setBackground(new CardDrawable(cCard, Theme.course(Color.parseColor(accent)), 24, 0, true));
            hero.setElevation(Ui.dp(2));
            Ui.shadow(hero, 24);
            LinearLayout hc = Ui.col(this);
            hc.setPadding(Ui.dp(18), Ui.dp(16), Ui.dp(18), Ui.dp(16));
            hero.addView(hc, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Store.Course heroCourse = null;
            if (!S.inTerm(w)) {
                addPill(hc, "假期中", "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
                addTitle(hc, "现在没有课");
                addMeta(hc, "第 1 周从 " + S.termStart + " 开始，可在设置里调整");
            } else if (live != null) {
                heroCourse = live;
                int s = S.startMin(live), e = S.endMin(live);
                int pct = (int) Math.round((nowMin - s) * 100.0 / Math.max(1, e - s));
                pct = Math.max(0, Math.min(100, pct));
                addLivePill(hc, "正在上课 · 还剩 " + Store.human(e - nowMin));
                addTitle(hc, live.name);
                addMeta(hc, metaOf(live, w));
                BarView bv = new BarView(this);
                LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(12));
                blp.topMargin = Ui.dp(14);
                hc.addView(bv, blp);
                int lc = Theme.course(Color.parseColor(live.color));
                if (animateItems) {
                    bv.set(0f, lc);
                    Fx.bar(bv, pct / 100f, lc);
                } else {
                    bv.set(pct / 100f, lc);
                }
                LinearLayout hrow = Ui.rowFull(this);
                TextView h = Ui.tv(this, "已上 " + pct + "%", 12f, cText3, false);
                h.setFontFeatureSettings("tnum");
                hrow.addView(h, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView h2 = Ui.tv(this, clockOf(live, 1) + " 下课", 12f, cText3, false);
                h2.setFontFeatureSettings("tnum");
                hrow.addView(h2);
                LinearLayout.LayoutParams hlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hlp.topMargin = Ui.dp(7);
                hc.addView(hrow, hlp);
                if (next != null) {
                    addNextLine(hc, new Store.NextUp(next, 0), now);
                }
            } else if (next != null) {
                heroCourse = next;
                int gap = S.startMin(next) - nowMin;
                String effRoom = S.effectiveRoom(next, w).trim();
                boolean hasRoom = effRoom.length() > 0;
                if (gap <= 30) {
                    addPill(hc, "即将上课 · 还有 " + Store.human(gap) + " 出发",
                            "#FFF4E5", "#B85C00", "#382610", "#FFB76B");
                    addTitle(hc, hasRoom ? effRoom : next.name);
                    if (hasRoom) {
                        StringBuilder m = new StringBuilder();
                        m.append(next.name).append("  ·  ").append(S.timeText(next));
                        if (next.teacher != null && next.teacher.length() > 0) {
                            m.append("  ·  ").append(next.teacher);
                        }
                        addMeta(hc, m.toString());
                    } else {
                        addMeta(hc, metaOf(next, w));
                    }
                } else {
                    addPill(hc, "接下来有 " + Store.human(gap) + " 空闲",
                            "#E8F5EF", "#177A5C", "#142E26", "#5FD4AE");
                    addTitle(hc, next.name);
                    addMeta(hc, "下节  " + metaOf(next, w));
                }
            } else if (activeCount > 0) {
                heroCourse = nu != null ? nu.course : null;
                addPill(hc, "今天的课已结束", "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
                addTitle(hc, "可以休息了");
                addNextLine(hc, nu, now);
            } else {
                heroCourse = nu != null ? nu.course : null;
                String freeTag = overrideRule != null ? Store.overrideLabel(overrideRule)
                        : (list.isEmpty() ? "今天没课" : "本周已停课");
                addPill(hc, freeTag, "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
                addTitle(hc, "全天自由");
                if (S.courses.isEmpty()) {
                    addMeta(hc, "还没有课程，从教务导入或手动添加一门");
                    LinearLayout actions = Ui.rowFull(this);
                    LinearLayout.LayoutParams alp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    alp.topMargin = Ui.dp(14);
                    TextView btnImp = Ui.tv(this, "从教务导入", 13f, Theme.accentOn(), true);
                    btnImp.setGravity(Gravity.CENTER);
                    btnImp.setBackground(Ui.bg(cAccent, 12));
                    btnImp.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
                    btnImp.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { Fx.haptic(v); schoolDialog(); }
                    });
                    Fx.press(btnImp);
                    actions.addView(btnImp, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView btnAdd = Ui.tv(this, "+ 手动添加", 13f, cText, true);
                    btnAdd.setGravity(Gravity.CENTER);
                    btnAdd.setBackground(Ui.bg(Theme.fillSoft(), 12));
                    btnAdd.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
                    btnAdd.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { Fx.haptic(v); editCourseAt(showDow, 1); }
                    });
                    Fx.press(btnAdd);
                    LinearLayout.LayoutParams addLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    addLp.leftMargin = Ui.dp(10);
                    actions.addView(btnAdd, addLp);
                    hc.addView(actions, alp);
                } else {
                    if (nu == null) addMeta(hc, "好好放松，左右滑动可查看本周其他天");
                    addNextLine(hc, nu, now);
                }
            }
            final Store.Course tapHero = heroCourse;
            if (tapHero != null) {
                hero.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        courseDetail(tapHero);
                    }
                });
                Fx.press(hero);
            }
            col.addView(hero, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /* --- 轻量考试倒计时条（仅存在未考考试时出现，考完自动隐藏） --- */
        if (isRealToday) {
            long nowMs = now.getTime();
            ArrayList<Store.Exam> upcoming = S.upcomingExams(nowMs);
            if (!upcoming.isEmpty()) {
                LinearLayout exBox = Ui.colFull(this);
                exBox.setBackground(Ui.bg(cCard, 18, 1, Theme.c("#0D000000", "#1CFFFFFF")));
                exBox.setElevation(Ui.dp(1));
                exBox.setPadding(Ui.dp(14), Ui.dp(11), Ui.dp(14), Ui.dp(11));
                int showCnt = Math.min(3, upcoming.size());
                for (int i = 0; i < showCnt; i++) {
                    Store.Exam ex = upcoming.get(i);
                    LinearLayout er = Ui.rowFull(this);
                    if (i > 0) {
                        View dline = new View(this);
                        dline.setBackgroundColor(cLine);
                        LinearLayout.LayoutParams dlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
                        dlp.topMargin = Ui.dp(8);
                        dlp.bottomMargin = Ui.dp(8);
                        exBox.addView(dline, dlp);
                    }
                    TextView badge = Ui.tv(this, ex.countdownText(nowMs), 11.5f, cDanger, true);
                    badge.setFontFeatureSettings("tnum");
                    badge.setBackground(Ui.bg(Theme.soften(cDanger, Theme.dark() ? 0.22f : 0.12f), 8));
                    badge.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(8), Ui.dp(4));
                    LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.rightMargin = Ui.dp(10);
                    er.addView(badge, blp);

                    LinearLayout info = Ui.col(this);
                    info.addView(Ui.tv(this, ex.name, 13.5f, cText, true));
                    StringBuilder es = new StringBuilder();
                    es.append(ex.dateTime);
                    if (ex.room != null && ex.room.length() > 0) es.append("  ·  ").append(ex.room);
                    if (ex.seat != null && ex.seat.length() > 0) es.append("  座位 ").append(ex.seat);
                    TextView tvSub = Ui.tv(this, es.toString(), 11.5f, cText3, false);
                    tvSub.setFontFeatureSettings("tnum");
                    info.addView(tvSub);
                    er.addView(info, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    er.addView(Ui.tv(this, "›", 15f, cText3, false));
                    exBox.addView(er);
                }
                exBox.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        ScheduleDialogs.showExamManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(0); }
                        });
                    }
                });
                Fx.press(exBox);
                LinearLayout.LayoutParams exLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                exLp.topMargin = Ui.dp(11);
                col.addView(exBox, exLp);
            }
        }

        /* --- 首次使用两步欢迎卡片（示例态） --- */
        if (S.demo) {
            LinearLayout card = Ui.colFull(this);
            card.setBackground(Ui.bg(cCard, 18, 1, Theme.soften(cAccent, Theme.dark() ? 0.35f : 0.22f)));
            card.setElevation(Ui.dp(1));
            card.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
            card.addView(Ui.tv(this, "欢迎使用轻课表", 14.5f, cText, true));
            TextView sub = Ui.tv(this, "当前展示的是示例课程，两步导入你自己的课表即可开始使用。", 12f, cText2, false);
            LinearLayout.LayoutParams subLp = Ui.full();
            subLp.topMargin = Ui.dp(4);
            card.addView(sub, subLp);

            LinearLayout btns = Ui.rowFull(this);
            LinearLayout.LayoutParams btnsLp = Ui.full();
            btnsLp.topMargin = Ui.dp(12);
            TextView imp = Ui.tv(this, "从教务导入", 12.5f, Theme.accentOn(), true);
            imp.setGravity(Gravity.CENTER);
            imp.setBackground(Ui.bg(cAccent, 11));
            imp.setPadding(Ui.dp(12), Ui.dp(9), Ui.dp(12), Ui.dp(9));
            imp.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { Fx.haptic(v); schoolDialog(); }
            });
            Fx.press(imp);
            btns.addView(imp, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView clr = Ui.tv(this, "清空示例", 12.5f, cText, true);
            clr.setGravity(Gravity.CENTER);
            clr.setBackground(Ui.bg(Theme.fillSoft(), 11));
            clr.setPadding(Ui.dp(12), Ui.dp(9), Ui.dp(12), Ui.dp(9));
            clr.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    S.courses.clear();
                    S.demo = false;
                    S.save();
                    showTab(0);
                }
            });
            Fx.press(clr);
            LinearLayout.LayoutParams clrLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clrLp.leftMargin = Ui.dp(10);
            btns.addView(clr, clrLp);
            card.addView(btns, btnsLp);

            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(12);
            col.addView(card, slp);
        }

        /* --- 课程时间轴（今天无课时不再重复堆第二个空卡片！） --- */
        boolean showListBlock = !isRealToday || !list.isEmpty();
        if (showListBlock) {
            LinearLayout sec = Ui.row(this);
            sec.setGravity(Gravity.CENTER_VERTICAL);
            String secTitle;
            if (isRealToday) {
                secTitle = "今日课程";
            } else {
                String dayPrefix = (showDow == realDow + 1) ? "明天"
                        : (showDow == realDow - 1 ? "昨天" : Store.DAY_NAME[showDow - 1]);
                secTitle = dayPrefix + (overrideRule != null ? (" · " + Store.overrideLabel(overrideRule)) : "");
            }
            TextView st = Ui.tv(this, secTitle, 14f, Theme.c("#3A4048", "#DDE1E7"), true);
            String cntTxt = list.isEmpty() ? "  ·  无课" : ("  ·  " + activeCount + " 门");
            TextView cnt = Ui.tv(this, cntTxt, 12f, cText3, false);
            sec.addView(st);
            sec.addView(cnt);
            sec.addView(new View(this), Ui.lp(0, 1, 1f));

            if (!list.isEmpty()) {
                final TextView btnCopy = Ui.tv(this, "复制日程", 11.5f, isRealToday ? cAccent : cText2, true);
                if (isRealToday) {
                    btnCopy.setBackground(Ui.bg(Theme.accentSoft(), 99));
                    btnCopy.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(4));
                } else {
                    btnCopy.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(8), Ui.dp(4));
                }
                final Runnable resetCopy = new Runnable() {
                    public void run() {
                        if (!btnCopy.isAttachedToWindow()) return;
                        btnCopy.setText("复制日程");
                        btnCopy.setTextColor(isRealToday ? cAccent : cText2);
                        btnCopy.setBackground(isRealToday ? Ui.bg(Theme.accentSoft(), 99) : null);
                    }
                };
                btnCopy.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        copyDaySchedule(now, w, realDow, showDow, list);
                        btnCopy.removeCallbacks(resetCopy);
                        btnCopy.setText("✓ 已复制");
                        btnCopy.setTextColor(Theme.c("#177A5C", "#5FD4AE"));
                        btnCopy.setBackground(Ui.bg(Theme.c("#E8F5EF", "#142E26"), 99));
                        Fx.pop(btnCopy);
                        btnCopy.postDelayed(resetCopy, 1400L);
                    }
                });
                Fx.press(btnCopy);
                sec.addView(btnCopy);
            }

            if (!isRealToday) {
                TextView btnBack = Ui.tv(this, "回今天", 11.5f, cAccent, true);
                btnBack.setBackground(Ui.bg(Theme.accentSoft(), 99));
                btnBack.setPadding(Ui.dp(10), Ui.dp(4), Ui.dp(10), Ui.dp(4));
                btnBack.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        if (backToToday != null) backToToday.run();
                    }
                });
                Fx.press(btnBack);
                LinearLayout.LayoutParams bklp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bklp.leftMargin = Ui.dp(6);
                sec.addView(btnBack, bklp);
            }

            LinearLayout.LayoutParams seclp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            seclp.topMargin = isRealToday ? Ui.dp(18) : Ui.dp(4);
            seclp.bottomMargin = Ui.dp(10);
            col.addView(sec, seclp);

            if (list.isEmpty()) {
                LinearLayout e = Ui.colFull(this);
                e.setBackground(Ui.bg(cCard, 18, 1, Theme.c("#0D000000", "#1CFFFFFF")));
                e.setElevation(Ui.dp(1));
                e.setPadding(Ui.dp(20), Ui.dp(24), Ui.dp(20), Ui.dp(24));
                TextView t1 = Ui.tv(this, S.inTerm(w) ? "这天全天自由" : "假期中", 15f, cText, true);
                t1.setGravity(Gravity.CENTER);
                TextView t2 = Ui.tv(this, S.inTerm(w)
                        ? "没有排课，可以自由安排时间"
                        : "第 1 周从 " + S.termStart + " 开始", 12.5f, cText3, false);
                t2.setGravity(Gravity.CENTER);
                e.addView(t1);
                LinearLayout.LayoutParams t2lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                t2lp.topMargin = Ui.dp(6);
                e.addView(t2, t2lp);
                col.addView(e);
            } else {
                int effectiveNow = isRealToday ? nowMin : (showDow < realDow ? 9999 : -1);
                for (int i = 0; i < list.size(); i++) {
                    View card = todayItem(list.get(i), w, effectiveNow, i == 0, i == list.size() - 1);
                    col.addView(card, itemLp());
                }
            }
        }
        return col;
    }

    /** 一键复制当前所看日期的纯文本日程到剪贴板（自动跳过本周停课并带上临时教室/便签） */
    private void copyDaySchedule(Date now, int week, int realDow, int showDow, ArrayList<Store.Course> list) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(now);
        cal.add(Calendar.DAY_OF_MONTH, showDow - realDow);
        StringBuilder sb = new StringBuilder();
        sb.append("第 ").append(week).append(" 周 ")
                .append(Store.DAY_NAME[showDow - 1]).append("（")
                .append(cal.get(Calendar.MONTH) + 1).append("/")
                .append(cal.get(Calendar.DAY_OF_MONTH)).append("）课程安排\n");
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (S.isCancelled(c, week)) continue;
            count++;
            sb.append(count).append(". ")
                    .append(Store.periodText(c)).append(" ")
                    .append(S.timeText(c)).append("  ")
                    .append(c.name);
            String room = S.effectiveRoom(c, week).trim();
            if (room.length() > 0) sb.append(" · ").append(room);
            String note = S.noteOf(c, week);
            if (note.length() > 0) sb.append("（便签：").append(note).append("）");
            sb.append('\n');
        }
        if (count == 0) sb.append("当日课程均已标记停课\n");
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("LiteScheduleDay", sb.toString().trim()));
        }
    }

    private LinearLayout.LayoutParams itemLp() {
        LinearLayout.LayoutParams p = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = Ui.dp(9);
        return p;
    }

    private String metaOf(Store.Course c, int week) {
        StringBuilder sb = new StringBuilder();
        sb.append(Store.periodText(c)).append("  ").append(S.timeText(c));
        String room = S.effectiveRoom(c, week);
        if (room != null && room.length() > 0) sb.append("  ·  ").append(room);
        if (c.teacher != null && c.teacher.length() > 0) sb.append("  ·  ").append(c.teacher);
        return sb.toString();
    }

    /**
     * 状态小胶囊：没有底色，只有一圈文字同色的 1dp 细描边，圆角 9dp。
     *
     * 试过实色底（和卡片底色叠出第二种颜色）和羽化底（半透明不上不下，像一团脏雾），
     * 都不如描边干净：底色完全不填，就不会和卡片左上角那团课程色柔光打架。
     */
    private void addPill(LinearLayout parent, String text, String bg, String fg,
                         String bgDark, String fgDark) {
        int fgColor = Theme.c(fg, fgDark);
        TextView p = Ui.tv(this, text, 11.5f, fgColor, true);
        p.setFontFeatureSettings("tnum");
        // 描边压到四成不透明度：卡片底色会跟着课程色变，实色灰线会变成一道又黑又硬的框
        p.setBackground(Ui.bg(0x00000000, 9, 1f, Theme.soften(fgColor, Theme.PILL_LINE_ALPHA)));
        p.setPadding(Ui.dp(12), Ui.dp(5), Ui.dp(12), Ui.dp(5));
        parent.addView(p, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /**
     * 取「10:00 – 11:40」里的第 idx 段（0 = 开始，1 = 结束）。
     * 拆分失败就整串返回，避免作息方案被改坏时在这里抛异常。
     */
    private String clockOf(Store.Course c, int idx) {
        String[] p = S.timeText(c).split(" – ");
        return idx < p.length ? p[idx] : S.timeText(c);
    }

    /** 「正在上课」胶囊：红点 + 柔和扩散呼吸波纹环 */
    private void addLivePill(LinearLayout parent, String text) {
        LinearLayout p = Ui.row(this);
        int red = Theme.c("#D33A3A", "#FF8A8A");
        p.setBackground(Ui.bg(0x00000000, 9, 1f, Theme.soften(red, Theme.PILL_LINE_ALPHA)));
        p.setPadding(Ui.dp(10), Ui.dp(5), Ui.dp(13), Ui.dp(5));

        FrameLayout dotWrap = new FrameLayout(this);
        dotWrap.setClipChildren(false);
        View ring = new View(this);
        ring.setBackground(Ui.bg(Theme.soften(red, 0.45f), 7));
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(Ui.dp(9), Ui.dp(9));
        rlp.gravity = Gravity.CENTER;
        dotWrap.addView(ring, rlp);

        View dot = new View(this);
        dot.setBackground(Ui.bg(red, 4));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(Ui.dp(7), Ui.dp(7));
        dlp.gravity = Gravity.CENTER;
        dotWrap.addView(dot, dlp);

        LinearLayout.LayoutParams wlp = Ui.lp(Ui.dp(13), Ui.dp(13));
        wlp.rightMargin = Ui.dp(5);
        p.addView(dotWrap, wlp);
        TextView liveTv = Ui.tv(this, text, 11.5f, red, true);
        liveTv.setFontFeatureSettings("tnum");
        p.addView(liveTv);
        parent.addView(p, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        breatheDot = dot;
        breatheRing = ring;
        breatheAnim = Fx.breathe(dot);
        ringAnim = Fx.pulseRing(ring);
    }

    private void addTitle(LinearLayout parent, String text) {
        TextView t = Ui.tv(this, text, 24f, cText, true);
        t.setFontFeatureSettings("tnum");
        t.setLineSpacing(Ui.dp(2), 1f);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(12);
        parent.addView(t, lp);
    }

    private void addMeta(LinearLayout parent, String text) {
        TextView m = Ui.tv(this, text, 13f, cText2, false);
        m.setFontFeatureSettings("tnum");
        m.setLineSpacing(Ui.dp(4), 1f);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(7);
        parent.addView(m, lp);
    }

    private void addNextLine(LinearLayout parent, Store.NextUp nu, Date now) {
        if (nu == null) return;
        View div = new View(this);
        div.setBackgroundColor(Theme.fill());
        LinearLayout.LayoutParams dlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
        dlp.topMargin = Ui.dp(14);
        parent.addView(div, dlp);

        Calendar cal = Store.startOfDay(now);
        cal.add(Calendar.DAY_OF_MONTH, nu.offsetDays);
        String effRoom = S.effectiveRoom(nu.course, S.weekOf(cal.getTime()));
        String when = nu.offsetDays == 0 ? "今天" : (nu.offsetDays == 1 ? "明天" : Store.DAY_NAME[nu.course.day - 1]);
        String s = "下节课   " + when + " " + S.ps[nu.course.from - 1] + "   " + nu.course.name
                + (effRoom != null && effRoom.length() > 0 ? "   " + effRoom : "");
        TextView t = Ui.tv(this, s, 12.5f, cText2, false);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(12);
        parent.addView(t, lp);
    }

    private View todayItem(final Store.Course c, final int week, int nowMin, boolean isFirst, boolean isLast) {
        int s = S.startMin(c), e = S.endMin(c);
        boolean cancelled = S.isCancelled(c, week);
        boolean ended = !cancelled && nowMin >= e;
        boolean live = !cancelled && nowMin >= s && nowMin < e;
        boolean dimmed = cancelled || ended;
        String effRoom = S.effectiveRoom(c, week);
        String note = S.noteOf(c, week);
        int cc = dimmed ? Theme.c("#9AA0A8", "#6E747C") : Theme.course(Color.parseColor(c.color));
        int nameColor = dimmed ? Theme.c("#8A9099", "#6E747C") : cText;
        int metaColor = dimmed ? Theme.c("#A8AEB8", "#5E646C") : cText2;

        // 方案 A 极简课程卡：左侧等宽竖排起止时间 + 细竖彩条 + 右侧大课名与醒目教室（零时间重复）
        LinearLayout item = Ui.row(this);
        item.setGravity(Gravity.CENTER_VERTICAL);
        if (dimmed) {
            item.setBackground(Ui.bg(Theme.fillSoft(), 16, 1, Theme.line()));
            item.setElevation(0f);
        } else {
            item.setBackground(Ui.bg(cCard, 16, 1, live ? Theme.soften(cDanger, 0.35f) : Theme.c("#0D000000", "#1CFFFFFF")));
            item.setElevation(Ui.dp(1.5f));
            Ui.shadow(item, 16);
        }
        item.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));

        LinearLayout tc = Ui.col(this);
        tc.setGravity(Gravity.END);
        TextView tStart = Ui.tv(this, clockOf(c, 0), 13.5f, dimmed ? metaColor : cText, true);
        tStart.setFontFeatureSettings("tnum");
        tStart.setGravity(Gravity.END);
        TextView tEnd = Ui.tv(this, clockOf(c, 1), 11.5f, cText3, false);
        tEnd.setFontFeatureSettings("tnum");
        tEnd.setGravity(Gravity.END);
        tc.addView(tStart);
        LinearLayout.LayoutParams telp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        telp.topMargin = Ui.dp(2);
        tc.addView(tEnd, telp);
        LinearLayout.LayoutParams tclp = Ui.lp(Ui.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT);
        tclp.rightMargin = Ui.dp(11);
        item.addView(tc, tclp);

        View bar = new View(this);
        bar.setBackground(Ui.bg(live ? cDanger : cc, 3));
        LinearLayout.LayoutParams barLp = Ui.lp(Ui.dp(3.5f), Ui.dp(34));
        barLp.rightMargin = Ui.dp(12);
        item.addView(bar, barLp);

        LinearLayout cc2 = Ui.col(this);
        LinearLayout nameRow = Ui.rowFull(this);
        TextView nm = Ui.tv(this, c.name, 15f, nameColor, true);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (dimmed) {
            nm.setPaintFlags(nm.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        nameRow.addView(nm, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (cancelled) {
            TextView tag = Ui.tv(this, "本周停课", 10.5f, Theme.c("#5A626D", "#C2C8D0"), true);
            tag.setBackground(Ui.bg(Theme.c("#E4E7EC", "#333941"), 6));
            tag.setPadding(Ui.dp(7), Ui.dp(2), Ui.dp(7), Ui.dp(2));
            nameRow.addView(tag);
        } else if (live) {
            TextView tag = Ui.tv(this, "进行中", 10.5f, cDanger, true);
            tag.setBackground(Ui.bg(Theme.c("#FDECEC", "#3A1E1E"), 6));
            tag.setPadding(Ui.dp(7), Ui.dp(2), Ui.dp(7), Ui.dp(2));
            nameRow.addView(tag);
        } else if (ended) {
            TextView tag = Ui.tv(this, "已结束", 10.5f, Theme.c("#5A626D", "#C2C8D0"), true);
            tag.setBackground(Ui.bg(Theme.c("#E4E7EC", "#333941"), 6));
            tag.setPadding(Ui.dp(7), Ui.dp(2), Ui.dp(7), Ui.dp(2));
            nameRow.addView(tag);
        }
        cc2.addView(nameRow);

        // 教室用课程色醒目突出，后面轻接节次与老师（不再重复写时间）
        LinearLayout metaRow = Ui.row(this);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        boolean hasRoom = effRoom != null && effRoom.trim().length() > 0;
        if (hasRoom) {
            TextView tvRoom = Ui.tv(this, effRoom.trim(), 12.5f, dimmed ? metaColor : cc, true);
            tvRoom.setSingleLine(true);
            metaRow.addView(tvRoom);
        }
        StringBuilder tail = new StringBuilder();
        if (hasRoom) tail.append("  ·  ");
        tail.append(Store.periodText(c));
        if (c.teacher != null && c.teacher.length() > 0) {
            tail.append("  ·  ").append(c.teacher);
        }
        TextView tvTail = Ui.tv(this, tail.toString(), 12f, metaColor, false);
        tvTail.setSingleLine(true);
        tvTail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        metaRow.addView(tvTail, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams mlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(4);
        cc2.addView(metaRow, mlp);

        if (note.length() > 0) {
            TextView tvNote = Ui.tv(this, "便签 · " + note, 11.5f,
                    Theme.c("#B85C00", "#F5B87A"), false);
            tvNote.setSingleLine(true);
            tvNote.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tvNote.setBackground(Ui.bg(Theme.c("#FFF4E5", "#2E2112"), 6));
            tvNote.setPadding(Ui.dp(7), Ui.dp(3), Ui.dp(7), Ui.dp(3));
            LinearLayout.LayoutParams nlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(5);
            cc2.addView(tvNote, nlp);
        }
        item.addView(cc2, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        item.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { courseDetail(c); }
        });
        item.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showCoursePatchDialog(MainActivity.this, S, c, week, new ScheduleDialogs.OnChanged() {
                    public void refresh() { showTab(tab); }
                });
                return true;
            }
        });
        Fx.press(item);
        return item;
    }

    /* ================= 周课表（方案 A：‹ 第 X 周 ▾ › 融进顶栏，彻底消灭重复白条） ================= */

    private View buildWeek() {
        final int cur = S.weekOf(new Date());
        String dateSpan = "·  " + Store.mdText(S.dateOf(viewWeek, 1)) + " – "
                + Store.mdText(S.dateOf(viewWeek, 7));
        setHeaderText(S.activeProfileName + " ▾", "第 " + viewWeek + " 周 ▾", dateSpan, false);

        hWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        showTab(1);
                    }
                });
            }
        });
        hDate.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                pickWeek();
            }
        });
        if (hPrev != null) {
            hPrev.setVisibility(View.VISIBLE);
            hPrev.setAlpha(viewWeek > 1 ? 1f : 0.35f);
            hPrev.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (viewWeek > 1) {
                        Fx.haptic(v);
                        viewWeek--;
                        weekSlideDir = -1;
                        showTab(1);
                    }
                }
            });
        }
        if (hNext != null) {
            hNext.setVisibility(View.VISIBLE);
            hNext.setAlpha(viewWeek < S.totalWeeks ? 1f : 0.35f);
            hNext.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (viewWeek < S.totalWeeks) {
                        Fx.haptic(v);
                        viewWeek++;
                        weekSlideDir = 1;
                        showTab(1);
                    }
                }
            });
        }
        if (hBackWeek != null) {
            hBackWeek.setVisibility(View.VISIBLE);
            if (viewWeek == cur) {
                hBackWeek.setText("本周");
                hBackWeek.setBackground(null);
                hBackWeek.setPadding(Ui.dp(4), Ui.dp(2), Ui.dp(2), Ui.dp(2));
                hBackWeek.setOnClickListener(null);
            } else {
                hBackWeek.setText("回本周");
                hBackWeek.setBackground(Ui.bg(Theme.accentSoft(), 99));
                hBackWeek.setPadding(Ui.dp(9), Ui.dp(2), Ui.dp(9), Ui.dp(2));
                hBackWeek.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        int cw = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        weekSlideDir = cw > viewWeek ? 1 : -1;
                        viewWeek = cw;
                        showTab(1);
                    }
                });
                Fx.press(hBackWeek);
            }
        }

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(12), Ui.dp(2), Ui.dp(12), Ui.dp(86));

        // 校验当前双人对比课表是否仍有效
        if (compareProfile != null) {
            boolean found = false;
            for (int i = 0; i < S.profiles.size(); i++) {
                if (S.profiles.get(i).id.equals(compareProfile.id)) {
                    compareProfile = S.profiles.get(i);
                    found = true;
                    break;
                }
            }
            if (!found) compareProfile = null;
        }
        ArrayList<ScheduleCompare.FreeSlot> compareSlots = compareProfile != null
                ? ScheduleCompare.findCommonFree(S, compareProfile, viewWeek) : null;
        final TextView[] compareTvRef = new TextView[1];
        if (compareProfile != null) {
            LinearLayout cb = Ui.rowFull(this);
            cb.setBackground(Ui.bg(Theme.c("#E8F5EF", "#142E26"), 12, 1,
                    Theme.c("#9AD6C2", "#26594A")));
            cb.setPadding(Ui.dp(12), Ui.dp(7), Ui.dp(10), Ui.dp(7));
            int slotCnt = compareSlots == null ? 0 : compareSlots.size();
            TextView cbt = Ui.tv(this,
                    "共同空闲对比 · " + compareProfile.name + "（本周 " + slotCnt + " 段）",
                    12f, Theme.c("#167358", "#6BE0BE"), true);
            compareTvRef[0] = cbt;
            cb.addView(cbt, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView cbx = Ui.tv(this, "退出", 11.5f, Theme.c("#167358", "#6BE0BE"), true);
            cbx.setBackground(Ui.bg(Theme.c("#22167358", "#336BE0BE"), 8));
            cbx.setPadding(Ui.dp(9), Ui.dp(3), Ui.dp(9), Ui.dp(3));
            cbx.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    compareProfile = null;
                    showTab(1);
                }
            });
            cb.addView(cbx);
            LinearLayout.LayoutParams cblp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cblp.topMargin = Ui.dp(8);
            col.addView(cb, cblp);
        }

        // 完全还原 v3.0.1 周课表跟手翻周手感（配预缓存绘制优化）
        weekSwitcher = null;
        final WeekView wv = new WeekView(this);
        wv.bind(S, viewWeek, new WeekView.OnCourseClick() {
            public void onClick(Store.Course c) { courseDetail(c); }
        });
        if (compareSlots != null) wv.setCompareFreeSlots(compareSlots);
        wv.setOnWeekSwipe(new WeekView.OnWeekSwipe() {
            public void onSwipe(int delta) {
                int target = viewWeek + delta;
                if (target >= 1 && target <= S.totalWeeks) {
                    viewWeek = target;
                    weekSlideDir = delta;
                    showTab(1);
                }
            }
        });
        wv.setOnEmptySlotClick(new WeekView.OnEmptySlotClick() {
            public void onEmpty(int day, int period) {
                editCourseAt(day, period);
            }
        });
        wv.setOnCourseLongClick(new WeekView.OnCourseLongClick() {
            public void onLongClick(Store.Course c, int wk) {
                ScheduleDialogs.showCoursePatchDialog(MainActivity.this, S, c, wk,
                        new ScheduleDialogs.OnChanged() {
                            public void refresh() { wv.refreshData(); }
                        });
            }
        });
        final FrameLayout grid = new FrameLayout(this);
        LinearLayout.LayoutParams glp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        glp.topMargin = Ui.dp(4);
        col.addView(grid, glp);

        // 再点底部「周课表」：不在本周就切回本周；已放大格子则一键恢复 100% 一屏铺满
        weekRetapAction = new Runnable() {
            public void run() {
                int cw = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                if (viewWeek != cw) {
                    weekSlideDir = cw > viewWeek ? 1 : -1;
                    viewWeek = cw;
                    showTab(1);
                } else if (S.weekRowScale != 100 || S.weekColScale != 100) {
                    S.weekRowScale = 100;
                    S.weekColScale = 100;
                    S.save();
                    wv.resetZoom();
                    toast("已恢复一屏显示");
                }
            }
        };

        final View oldGrid = gridOld;
        gridOld = null;
        final int dir = gridSwapDir;
        gridSwapDir = 0;
        lastGrid = wv;
        if (oldGrid != null && dir != 0) {
            grid.addView(oldGrid, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            grid.addView(wv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            float w = Math.max(getResources().getDisplayMetrics().widthPixels * 0.25f,
                    Math.abs(oldGrid.getTranslationX()) + Ui.dp(64));
            Fx.swap(oldGrid, wv, dir, w, 240L, new Runnable() {
                public void run() {
                    if (oldGrid.getParent() == grid) grid.removeView(oldGrid);
                }
            });
        } else {
            grid.addView(wv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        return col;
    }

    /** 点「第 N 周」弹底部抽屉周次网格：一次跳到任意周 */
    private void pickWeek() {
        final int total = Math.max(1, S.totalWeeks);
        final int cur = S.weekOf(new Date());
        final int cols = 5;

        final BottomSheet bs = BottomSheet.create(this, "选择周次",
                "当前第 " + cur + " 周 · 共 " + total + " 周", true, true);

        LinearLayout row = null;
        int inRow = 0;
        for (int i = 1; i <= total; i++) {
            if (inRow == 0) {
                row = Ui.row(this);
                bs.body.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final int wk = i;
            final LinearLayout rr = row;
            boolean sel = i == viewWeek;
            TextView t = Ui.tv(this, String.valueOf(i), 14.5f,
                    sel ? Theme.accentOn() : (i == cur ? cAccent : cText), sel || i == cur);
            t.setFontFeatureSettings("tnum");
            t.setGravity(Gravity.CENTER);
            t.setBackground(Ui.bg(sel ? cAccent : (i == cur ? Theme.accentSoft() : Theme.fillSoft()), 14));
            LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(44), 1f);
            lp.setMargins(Ui.dp(3.5f), Ui.dp(3.5f), Ui.dp(3.5f), Ui.dp(3.5f));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    bs.dismiss();
                    if (weekSwitcher != null) {
                        weekSwitcher.go(wk);
                    } else if (wk != viewWeek) {
                        weekSlideDir = wk > viewWeek ? 1 : -1;
                        viewWeek = wk;
                        showTab(1);
                    }
                }
            });
            Fx.press(t);
            rr.addView(t, lp);
            inRow = (inRow + 1) % cols;
        }
        if (row != null && inRow != 0) {
            for (int k = inRow; k < cols; k++) {
                View pad = new View(this);
                LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(44), 1f);
                lp.setMargins(Ui.dp(3.5f), Ui.dp(3.5f), Ui.dp(3.5f), Ui.dp(3.5f));
                row.addView(pad, lp);
            }
        }
        bs.addButton(this, "回到本周", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                int target = Math.max(1, Math.min(total, cur));
                bs.dismiss();
                if (weekSwitcher != null) {
                    weekSwitcher.go(target);
                } else {
                    viewWeek = target;
                    showTab(1);
                }
            }
        });
        bs.show();
    }

    private TextView navBtn(String s, boolean accent) {
        TextView t = Ui.tv(this, s, 17f, accent ? cAccent : Theme.c("#3A4048", "#DDE1E7"), true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.bg(Theme.fillSoft(), 10));
        return t;
    }

    /**
     * 把当前这一周画成图片，走系统分享面板发出去。
     * 复用 WeekView 自己的绘制：临时按 100% 铺满画一张「标准版」课表，
     * 免得用户放大过格子、分享出去却是被裁掉一半的。
     */
    private void shareWeek() {
        int oldRow = S.weekRowScale, oldCol = S.weekColScale;
        Bitmap bmp = null;
        try {
            S.weekRowScale = 100;
            S.weekColScale = 100;

            WeekView v = new WeekView(this);
            v.bind(S, viewWeek, null);

            int w = getResources().getDisplayMetrics().widthPixels;
            int h = body.getHeight() > 0 ? body.getHeight() : w * 3 / 2;
            v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, w, h);

            // 顶部留一条标题带：图是离开 App 单独流转的，不写周次对方存下来就不知道是哪周
            int titleH = Ui.dp(44);
            bmp = Bitmap.createBitmap(w, h + titleH, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            cv.drawColor(cBg);
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(cText);
            tp.setTypeface(Typeface.DEFAULT_BOLD);
            tp.setTextSize(Ui.dp(17));
            cv.drawText("第 " + viewWeek + " 周课表", Ui.dp(16),
                    titleH - Ui.dp(13), tp);
            tp.setTypeface(Typeface.DEFAULT);
            tp.setColor(cText3);
            tp.setTextSize(Ui.dp(12));
            tp.setTextAlign(Paint.Align.RIGHT);
            String shareMeta = S.activeProfileName + " · "
                    + Store.mdText(S.dateOf(viewWeek, 1)) + " – "
                    + Store.mdText(S.dateOf(viewWeek, 7));
            cv.drawText(shareMeta, w - Ui.dp(16), titleH - Ui.dp(14), tp);
            // 课表本体整体下移一条标题带
            cv.save();
            cv.translate(0, titleH);
            v.draw(cv);
            cv.restore();

            // 老图先清掉，别让缓存目录越攒越多
            File dir = getCacheDir();
            File[] olds = dir.listFiles();
            if (olds != null) {
                for (int i = 0; i < olds.length; i++) {
                    if (olds[i].getName().startsWith("kcb-week-")) olds[i].delete();
                }
            }
            File f = new File(dir, "kcb-week-" + viewWeek + ".png");
            FileOutputStream out = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();

            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, ApkProvider.uriFor(f.getName()));
            i.putExtra(Intent.EXTRA_TEXT, "第 " + viewWeek + " 周课表");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享课表"));
        } catch (Throwable t) {
            toast("分享失败：" + t.getMessage());
        } finally {
            S.weekRowScale = oldRow;
            S.weekColScale = oldCol;
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    /* ================= 设置（分层精简：总卡 + 3 分组 + 抽屉收拢低频项） ================= */

    private View buildSettings() {
        setHeaderText(S.activeProfileName, "设置", "·  数据仅存本机", animIn && !firstPaint);
        if (hPrev != null) {
            hPrev.setVisibility(View.VISIBLE);
            hPrev.setAlpha(1f);
            hPrev.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    showTab(lastMainTab);
                }
            });
        }
        hDate.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showTab(lastMainTab);
            }
        });

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipToPadding(false);
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(16), Ui.dp(6), Ui.dp(16), Ui.dp(48));

        /* ---- 顶部：当前课表与同步总卡 ---- */
        LinearLayout cTop = cardBox();
        cTop.setPadding(Ui.dp(16), Ui.dp(15), Ui.dp(16), Ui.dp(15));

        LinearLayout topHead = Ui.rowFull(this);
        LinearLayout topInfo = Ui.col(this);
        TextView tvProf = Ui.tv(this, S.activeProfileName, 16f, cText, true);
        tvProf.setSingleLine(true);
        tvProf.setEllipsize(android.text.TextUtils.TruncateAt.END);
        topInfo.addView(tvProf);

        int nowWk = S.weekOf(new Date());
        String syncHint = S.syncUrl.length() > 0 ? S.lastSyncText() : "未连接教务";
        String metaStr = (S.inTerm(nowWk) ? ("第 " + nowWk + " 周") : ("共 " + S.totalWeeks + " 周"))
                + " · " + S.courses.size() + " 门课 · " + syncHint;
        TextView tvMeta = Ui.tv(this, metaStr, 12f, cText3, false);
        tvMeta.setFontFeatureSettings("tnum");
        tvMeta.setSingleLine(true);
        tvMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tmlp = Ui.full();
        tmlp.topMargin = Ui.dp(3);
        topInfo.addView(tvMeta, tmlp);
        topHead.addView(topInfo, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String swLabel = S.profileCount() > 1 ? ("切换课表 (" + S.profileCount() + ")") : "切换课表";
        TextView btnProf = Ui.tv(this, swLabel, 11.5f, cAccent, true);
        btnProf.setBackground(Ui.bg(Theme.accentSoft(), 99));
        btnProf.setPadding(Ui.dp(11), Ui.dp(5), Ui.dp(11), Ui.dp(5));
        btnProf.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        todayPickDow = 0;
                        showTab(tab);
                    }
                });
            }
        });
        Fx.press(btnProf);
        LinearLayout.LayoutParams bplp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bplp.leftMargin = Ui.dp(10);
        topHead.addView(btnProf, bplp);
        cTop.addView(topHead);

        LinearLayout topBtns = Ui.rowFull(this);
        LinearLayout.LayoutParams tblp = Ui.full();
        tblp.topMargin = Ui.dp(13);

        final boolean hasSync = S.syncUrl.length() > 0;
        TextView btnPrimary = Ui.tv(this, hasSync ? "立即更新课表" : "从教务系统导入",
                13f, Theme.accentOn(), true);
        btnPrimary.setGravity(Gravity.CENTER);
        btnPrimary.setBackground(Ui.bg(cAccent, 14));
        btnPrimary.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        btnPrimary.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                if (hasSync) syncNow(false);
                else schoolDialog();
            }
        });
        Fx.press(btnPrimary);
        topBtns.addView(btnPrimary, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnSyncMgr = Ui.tv(this, "教务与同步设置", 13f, cText, true);
        btnSyncMgr.setGravity(Gravity.CENTER);
        btnSyncMgr.setBackground(Ui.bg(Theme.fillSoft(), 14));
        btnSyncMgr.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        btnSyncMgr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showEduSyncSheet();
            }
        });
        Fx.press(btnSyncMgr);
        LinearLayout.LayoutParams bsmlp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bsmlp.leftMargin = Ui.dp(9);
        topBtns.addView(btnSyncMgr, bsmlp);
        cTop.addView(topBtns, tblp);
        col.addView(cTop);

        /* ---- 1. 常用工具 ---- */
        col.addView(sectionTitle("常用工具"));
        LinearLayout cTools = cardBox();
        cTools.addView(rowItem("管理课程", S.courses.size() + " 门", false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showCourseManagerSheet();
            }
        }));
        cTools.addView(sep());
        cTools.addView(rowItem("课前提醒", ScheduleDialogs.reminderLabel(S.reminderMinutes), false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        ScheduleDialogs.showReminderPicker(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
                    }
                }));
        cTools.addView(sep());
        int upExamCnt = S.upcomingExams(System.currentTimeMillis()).size();
        cTools.addView(rowItem("考试倒计时",
                upExamCnt > 0 ? ("近期 " + upExamCnt + " 场") : "考完自动归档",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        ScheduleDialogs.showExamManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
                    }
                }));
        cTools.addView(sep());
        cTools.addView(rowItem("调休 / 停课",
                S.dayOverrides.isEmpty() ? "未设置" : ("已设 " + S.dayOverrides.size() + " 天"),
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        ScheduleDialogs.showDayOverrideManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
                    }
                }));
        cTools.addView(sep());
        String cmpVal = compareProfile != null ? ("对比中 · " + compareProfile.name)
                : (S.profileCount() > 1 ? "寻找两人空档" : "需 2 份课表");
        cTools.addView(rowItem("双人共同空闲", cmpVal, false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showCommonFreeCompare(MainActivity.this, S, viewWeek, compareProfile,
                        new ScheduleDialogs.OnCompareSelect() {
                            public void onSelect(Store.ScheduleProfile other) {
                                compareProfile = other;
                                if (other != null) {
                                    toast("已在第 " + viewWeek + " 周高亮「" + other.name + "」共同空闲");
                                    showTab(1);
                                } else {
                                    toast("已关闭共同空闲高亮");
                                    showTab(tab);
                                }
                            }
                        },
                        new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
            }
        }));
        cTools.addView(sep());
        cTools.addView(rowItem("好友课表口令", "生成口令或导入对比", false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                ScheduleDialogs.showShareCodeExchange(MainActivity.this, S, viewWeek,
                        new ScheduleDialogs.OnCompareSelect() {
                            public void onSelect(Store.ScheduleProfile other) {
                                compareProfile = other;
                                if (other != null) {
                                    toast("已在第 " + viewWeek + " 周高亮「" + other.name + "」共同空闲");
                                    showTab(1);
                                }
                            }
                        },
                        new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
            }
        }));
        col.addView(cTools);

        /* ---- 2. 外观与显示 ---- */
        col.addView(sectionTitle("外观与显示"));
        LinearLayout cLook = cardBox();
        cLook.addView(themeSegmentRow());
        cLook.addView(sep());
        cLook.addView(accentRow());
        cLook.addView(sep());
        Store.Plan curPlan = S.planToday();
        cLook.addView(rowItem("学期与作息",
                S.termStart + " · " + S.totalWeeks + " 周 · " + curPlan.count() + " 节",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        Fx.haptic(v);
                        showTermAndPlanSheet();
                    }
                }));
        cLook.addView(sep());
        String[] fontTiers = {"紧凑字号", "标准字号", "大号字号"};
        String dispSummary = fontTiers[currentFontTier()] + " · "
                + Widget.STYLE_NAMES[Widget.clampStyle(S.widgetStyle)];
        cLook.addView(rowItem("周课表与桌面卡片", dispSummary, false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showDisplayAndWidgetSheet();
            }
        }));
        col.addView(cLook);
        col.addView(noteText("周课表支持双指捏合缩放与双击复位，无需手动调格子大小。"));

        /* ---- 3. 数据与关于 ---- */
        col.addView(sectionTitle("数据与关于"));
        LinearLayout cData = cardBox();
        cData.addView(rowItem("备份与日历导出", "JSON · .ics 系统日历", false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showBackupExportSheet();
            }
        }));
        cData.addView(sep());
        String privVal = S.secureScreen ? "防截屏已开 · 凭据管理" : secretHint();
        cData.addView(rowItem("隐私与安全", privVal, false, new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                showPrivacySheet();
            }
        }));
        cData.addView(sep());
        final View upRow = rowItem("检查新版本",
                "v" + Updater.currentName(this) + (S.autoUpdateCheck ? " · 自动检查" : " · 手动"),
                false, new View.OnClickListener() {
                    public void onClick(View v) { Fx.haptic(v); checkUpdate(); }
                });
        upRow.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                Fx.haptic(v);
                showUpdateOptionsSheet();
                return true;
            }
        });
        cData.addView(upRow);
        col.addView(cData);

        /* ---- 独立危险操作区（与常规设置隔离，红字警示） ---- */
        LinearLayout cDangerBox = cardBox();
        LinearLayout.LayoutParams dLp = Ui.full();
        dLp.topMargin = Ui.dp(16);
        LinearLayout wipeRow = Ui.rowFull(this);
        wipeRow.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        wipeRow.addView(Ui.tv(this, "清除全部本地数据", 14f, cDanger, true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wipeRow.addView(Ui.tv(this, "重置课表与凭据", 12.5f, cText3, false));
        wipeRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { Fx.haptic(v); confirmWipe(); }
        });
        Fx.press(wipeRow);
        cDangerBox.addView(wipeRow);
        col.addView(cDangerBox, dLp);

        TextView foot = Ui.tv(this, "轻课表 v" + Updater.currentName(this) + " · 长按「检查新版本」管理更新设置",
                11f, Theme.c("#B0B6BE", "#6E747C"), false);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Ui.dp(18);
        col.addView(foot, flp);

        sv.addView(col);
        return sv;
    }

    /** 深浅色三段式直选胶囊（跟随系统 / 浅色 / 深色） */
    private View themeSegmentRow() {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(11), Ui.dp(12), Ui.dp(11));
        r.addView(Ui.tv(this, "深浅色", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout seg = Ui.row(this);
        seg.setBackground(Ui.bg(Theme.fillSoft(), 99));
        seg.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        String[] labels = {"跟随系统", "浅色", "深色"};
        int[] modes = {Theme.MODE_SYSTEM, Theme.MODE_LIGHT, Theme.MODE_DARK};
        for (int i = 0; i < labels.length; i++) {
            final int m = modes[i];
            boolean on = (Theme.mode() == m);
            TextView pill = Ui.tv(this, labels[i], 12f, on ? Theme.accentOn() : cText2, on);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(Ui.dp(11), Ui.dp(6), Ui.dp(11), Ui.dp(6));
            if (on) pill.setBackground(Ui.bg(cAccent, 99));
            pill.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    applyThemeMode(m);
                }
            });
            Fx.press(pill);
            seg.addView(pill);
        }
        r.addView(seg);
        return r;
    }

    /** 带原生感丝滑胶囊滑块的开关行 */
    private View toggleRow(String label, final boolean initialOn, final Runnable onToggle) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        r.addView(Ui.tv(this, label, 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final boolean[] state = new boolean[]{initialOn};
        final BottomSheet.SwitchPill sw = new BottomSheet.SwitchPill(this, initialOn);
        r.addView(sw, Ui.lp(Ui.dp(44), Ui.dp(26)));
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                state[0] = !state[0];
                sw.setChecked(state[0], true);
                if (onToggle != null) onToggle.run();
            }
        });
        Fx.press(r);
        return r;
    }

    /** 教务导入与同步设置抽屉 */
    private void showEduSyncSheet() {
        final BottomSheet bs = BottomSheet.create(this, "教务导入与同步",
                S.syncUrl.length() > 0 ? ("当前接口：" + hostOf(S.syncUrl) + " · " + S.lastSyncText())
                        : "登录一次学校教务即可自动抓取课表",
                true, true);

        bs.body.addView(BottomSheet.optionRow(this, "从教务系统导入",
                S.importUrl.length() > 0 ? "已连接 · 可切换学期重新抓取" : "登录一次自动抓课表",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        schoolDialog();
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "立即更新课表",
                S.syncUrl.length() > 0 ? S.lastSyncText() : "未配置接口",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        syncNow(false);
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "每次打开自动更新",
                S.autoSync ? "已开启 · 回到前台自动静默拉取" : "已关闭 · 仅手动更新",
                S.autoSync, new View.OnClickListener() {
                    public void onClick(View v) {
                        S.autoSync = !S.autoSync;
                        S.save();
                        bs.dismiss();
                        if (S.autoSync) {
                            lastOpenSync = 0L;
                            autoSyncOnOpen();
                        }
                        toast(S.autoSync ? "已开启每次打开自动更新" : "已关闭自动更新");
                        showTab(tab);
                    }
                }));
        String accTip = (S.autoLogin && S.account.length() > 0 && SecureStore.get(this, "edu_pwd").length() > 0)
                ? ("已开启 · " + maskAccount(S.account))
                : "未开启 · 会话过期时自动重登";
        bs.body.addView(BottomSheet.optionRow(this, "学号 + 密码（自动重登）",
                accTip, S.autoLogin, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        autoLoginDialog();
                    }
                }));
        TextView advLink = Ui.tv(this,
                S.syncUrl.length() > 0
                        ? ("高级：手动配置 cURL / JSON 接口（" + hostOf(S.syncUrl) + "） ›")
                        : "高级：手动配置 cURL / JSON 接口 ›",
                12f, cText3, false);
        advLink.setGravity(Gravity.CENTER);
        advLink.setPadding(Ui.dp(8), Ui.dp(12), Ui.dp(8), Ui.dp(4));
        advLink.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                syncDialog();
            }
        });
        Fx.press(advLink);
        bs.body.addView(advLink, Ui.full());
        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    /** 长按「检查新版本」打开：自动检查开关 + 自定义更新源 */
    private void showUpdateOptionsSheet() {
        final BottomSheet bs = BottomSheet.create(this, "更新设置",
                "当前版本 v" + Updater.currentName(this) + "（build " + Updater.currentCode(this) + "）",
                false, true);
        bs.body.addView(BottomSheet.optionRow(this, "每次打开自动检查更新",
                S.autoUpdateCheck ? "已开启 · 发现新版本时轻提醒" : "已关闭 · 仅手动检查更新",
                S.autoUpdateCheck, new View.OnClickListener() {
                    public void onClick(View v) {
                        S.autoUpdateCheck = !S.autoUpdateCheck;
                        S.save();
                        bs.dismiss();
                        if (S.autoUpdateCheck) {
                            lastUpdateCheck = 0L;
                            autoCheckUpdate();
                        }
                        toast(S.autoUpdateCheck ? "已开启自动检查更新" : "已关闭自动检查更新");
                        showTab(tab);
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "修改更新源地址",
                S.updateUrl.length() > 0 ? hostOf(S.updateUrl) : "默认 GitHub Releases",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        updateUrlDialog();
                    }
                }));
        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    /** 学期日期、总周数与作息方案抽屉 */
    private void showTermAndPlanSheet() {
        Store.Plan curPlan = S.planToday();
        final BottomSheet bs = BottomSheet.create(this, "学期与作息",
                "开学一次设好，整个学期自动算周次与上下课时间", false, true);
        bs.body.addView(BottomSheet.optionRow(this, "第 1 周周一", S.termStart, false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        pickTermStart();
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "学期总周数", S.totalWeeks + " 周", false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        pickTotalWeeks();
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "作息方案",
                curPlan.nameOr() + " · " + curPlan.count() + " 节", false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        planListDialog();
                    }
                }));
        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    /** 周课表显示与桌面卡片设置抽屉 */
    private void showDisplayAndWidgetSheet() {
        final BottomSheet bs = BottomSheet.create(this, "周课表与桌面卡片",
                "调整课表字号、非本周课程显示与 4 套原创桌面小组件", true, true);

        LinearLayout inner = cardBox();
        inner.setBackground(Ui.bg(Theme.fillSoft(), 14));
        inner.setElevation(0f);
        inner.addView(choiceRow("课表字号", new String[]{"紧凑", "标准", "大号"},
                new int[]{0, 1, 2}, currentFontTier(), new Pick() {
                    public void on(int v) { applyScheduleFontTier(v); }
                }));
        inner.addView(sep());
        inner.addView(toggleRow("显示非本周课程", S.showGhostCourses, new Runnable() {
            public void run() {
                S.showGhostCourses = !S.showGhostCourses;
                S.save();
            }
        }));
        inner.addView(sep());
        inner.addView(choiceRow("桌面卡片样式", Widget.STYLE_NAMES,
                new int[]{Widget.STYLE_TIMELINE, Widget.STYLE_RING, Widget.STYLE_GLASS, Widget.STYLE_TICKET},
                Widget.clampStyle(S.widgetStyle), new Pick() {
                    public void on(int v) {
                        S.widgetStyle = Widget.clampStyle(v);
                        S.save();
                        toast("已切换桌面卡片样式：" + Widget.STYLE_NAMES[S.widgetStyle]);
                    }
                }));
        inner.addView(sep());
        inner.addView(choiceRow("卡片字号与边距", new String[]{"紧凑", "标准", "舒展"},
                new int[]{0, 1, 2}, currentWidgetPreset(), new Pick() {
                    public void on(int v) { applyWidgetPreset(v); }
                }));
        bs.body.addView(inner);

        bs.addButton(this, "完成", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                showTab(tab);
            }
        });
        bs.addButton(this, "添加到桌面", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                pinWidget();
            }
        });
        bs.show();
    }

    /** 数据备份与系统日历导出抽屉 */
    private void showBackupExportSheet() {
        final BottomSheet bs = BottomSheet.create(this, "备份与日历导出",
                "本地 JSON 换机恢复，或导出标准 .ics 同步系统日历/手表", false, true);
        bs.body.addView(BottomSheet.optionRow(this, "导出 / 导入数据",
                "JSON 完整备份与换机恢复", false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        dataDialog();
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "导出为系统日历（.ics）",
                "同步到手机系统日历、手表或电脑日历", false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        ScheduleDialogs.exportIcs(MainActivity.this, S);
                    }
                }));
        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    private int currentFontTier() {
        if (S.weekCourseSize <= 92) return 0;
        if (S.weekCourseSize >= 112) return 2;
        return 1;
    }

    private void applyScheduleFontTier(int tier) {
        if (tier == 0) {
            S.weekTimeSize = 85;
            S.weekCourseSize = 88;
            S.weekHeadSize = 90;
        } else if (tier == 2) {
            S.weekTimeSize = 115;
            S.weekCourseSize = 118;
            S.weekHeadSize = 115;
        } else {
            S.weekTimeSize = 100;
            S.weekCourseSize = 100;
            S.weekHeadSize = 100;
        }
        S.save();
    }

    private int currentWidgetPreset() {
        if (S.widgetPad == 0) return 0;
        if (S.widgetPad == 2) return 2;
        return 1;
    }

    private void applyWidgetPreset(int preset) {
        if (preset == 0) {
            S.widgetSize = 92;
            S.widgetPad = 0;
        } else if (preset == 2) {
            S.widgetSize = 112;
            S.widgetPad = 2;
        } else {
            S.widgetSize = 100;
            S.widgetPad = 1;
        }
        S.widgetVPos = 1;
        S.widgetAlign = 0;
        S.widgetDiv = 0;
        S.widgetNext = 0;
        S.save();
    }

    /** 课程管理底部抽屉：内置拼音首字母搜索 + 全部课程列表 + 一键加课 */
    private void showCourseManagerSheet() {
        final BottomSheet bs = BottomSheet.create(this, "管理课程",
                "当前共 " + S.courses.size() + " 门课，支持课程名/老师/教室或拼音首字母搜索", true, true);
        final LinearLayout listBox = Ui.colFull(this);
        if (S.courses.size() >= 6) {
            EditText search = new EditText(this);
            search.setHint("搜索课程 / 老师 / 教室，或首字母 gs");
            search.setSingleLine(true);
            search.setTextSize(14f);
            search.setTextColor(cText);
            search.setHintTextColor(cText3);
            search.setBackground(Ui.bg(Theme.fillSoft(), 12));
            search.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.bottomMargin = Ui.dp(10);
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                public void onTextChanged(CharSequence s, int a, int b, int c) { }
                public void afterTextChanged(Editable s) {
                    fillCourseSheet(listBox, s.toString(), bs);
                }
            });
            bs.body.addView(search, slp);
        }
        fillCourseSheet(listBox, "", bs);
        bs.body.addView(listBox);

        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "+ 添加课程", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                editCourse(null);
            }
        });
        bs.show();
    }

    private void fillCourseSheet(LinearLayout box, String q, final BottomSheet bs) {
        box.removeAllViews();
        String key = q == null ? "" : q.trim().toLowerCase();
        ArrayList<Store.Course> sorted = new ArrayList<Store.Course>(S.courses);
        for (int i = 0; i < sorted.size(); i++) {
            for (int j = i + 1; j < sorted.size(); j++) {
                if (sorted.get(j).day < sorted.get(i).day
                        || (sorted.get(j).day == sorted.get(i).day
                        && sorted.get(j).from < sorted.get(i).from)) {
                    Store.Course tmp = sorted.get(i);
                    sorted.set(i, sorted.get(j));
                    sorted.set(j, tmp);
                }
            }
        }
        int shown = 0;
        for (int i = 0; i < sorted.size(); i++) {
            final Store.Course c = sorted.get(i);
            if (key.length() > 0 && !hit(c, key)) continue;
            shown++;
            String sub = Store.DAY_NAME[c.day - 1] + " " + Store.periodText(c)
                    + (c.room != null && c.room.length() > 0 ? " · " + c.room : "");
            box.addView(BottomSheet.optionRow(this, c.name, sub, false, new View.OnClickListener() {
                public void onClick(View v) {
                    bs.dismiss();
                    editCourse(c);
                }
            }));
        }
        if (shown == 0) {
            TextView empty = Ui.tv(this,
                    S.courses.isEmpty() ? "还没有课程，点下方添加或从教务导入" : "没找到「" + q.trim() + "」",
                    13f, cText3, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(18), 0, Ui.dp(18));
            box.addView(empty);
        }
    }

    /** 隐私与安全管理底部抽屉（收拢防截屏、隐私说明与凭据清理） */
    private void showPrivacySheet() {
        final BottomSheet bs = BottomSheet.create(this, "隐私与已保存凭据",
                "密码、学号与会话 Cookie 均由系统 Keystore 加密存储", false, true);
        bs.body.addView(BottomSheet.optionRow(this, "防截屏 / 隐藏最近任务预览",
                S.secureScreen ? "已开启 · 禁止应用内截屏录屏" : "已关闭 · 仅切到后台时遮挡预览",
                S.secureScreen, new View.OnClickListener() {
                    public void onClick(View v) {
                        S.secureScreen = !S.secureScreen;
                        S.save();
                        applySecureScreen();
                        bs.dismiss();
                        toast(S.secureScreen ? "已开启防截屏保护" : "已关闭应用内防截屏");
                        showTab(tab);
                    }
                }));
        bs.body.addView(BottomSheet.optionRow(this, "查看完整隐私说明",
                "数据存在哪、何时联网、如何脱敏与加密", false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        privacyDialog();
                    }
                }));
        boolean hasSec = SecureStore.has(this, "edu_pwd")
                || S.syncHeader.length() > 0 || S.account.length() > 0;
        bs.body.addView(BottomSheet.optionRow(this, "清除已保存的教务凭据",
                hasSec ? secretHint() : "当前未保存任何凭据", false, new View.OnClickListener() {
                    public void onClick(View v) {
                        bs.dismiss();
                        if (hasSec) confirmClearLogin();
                        else toast("当前没有已保存的凭据");
                    }
                }));
        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    private boolean hit(Store.Course c, String key) {
        if (lower(c.name).contains(key)
                || lower(c.teacher).contains(key)
                || lower(c.room).contains(key)) return true;
        if (key.matches("[a-z]+")) {
            return initials(c.name).contains(key)
                    || initials(c.teacher).contains(key);
        }
        return false;
    }

    /* ---------- 拼音首字母（不引第三方库：按 GB2312 区位码分档） ---------- */

    private static final int[] PY_SEC = {
            1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787, 3106, 3212, 3472,
            3635, 3722, 3730, 3858, 4027, 4086, 4390, 4558, 4684, 4925, 5249, 5600};
    private static final char[] PY_LETTER = {
            'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j', 'k', 'l', 'm',
            'n', 'o', 'p', 'q', 'r', 's', 't', 'w', 'x', 'y', 'z'};

    private static String initials(String s) {
        if (s == null || s.length() == 0) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x80) {
                b.append(Character.toLowerCase(ch));
                continue;
            }
            int code = gbCode(ch);
            char out = ch;
            for (int k = 0; k < PY_LETTER.length; k++) {
                if (code >= PY_SEC[k] && code < PY_SEC[k + 1]) {
                    out = PY_LETTER[k];
                    break;
                }
            }
            b.append(out);
        }
        return b.toString();
    }

    private static int gbCode(char ch) {
        try {
            byte[] bs = String.valueOf(ch).getBytes("GBK");
            if (bs.length < 2) return -1;
            int hi = bs[0] & 0xFF, lo = bs[1] & 0xFF;
            if (hi < 0xB0 || hi > 0xF7 || lo < 0xA1) return -1;
            return (hi - 0xA0) * 100 + (lo - 0xA0);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase();
    }

    /** 「点一下换下一档」那一行的回调 */
    private interface Pick {
        void on(int value);
    }

    /**
     * 一行「点一下换下一档」：左边标题，右边当前档位 + ›，点一次往下循环。
     * 三档以内用这个比滑条省事，一眼能看出现在选的是哪档。
     */
    private View choiceRow(String title, final String[] names, final int[] values,
                           int cur, final Pick pick) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        r.addView(Ui.tv(this, title, 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int idx = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == cur) idx = i;
        final TextView val = Ui.tv(this, names[idx] + "  ›", 13f, cText3, false);
        r.addView(val);

        final int[] at = new int[]{idx};
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                at[0] = (at[0] + 1) % values.length;
                Fx.swapText(val, names[at[0]] + "  ›");
                pick.on(values[at[0]]);
            }
        });
        Fx.press(r);
        return r;
    }

    /** 把桌面卡片「钉」到桌面：Android 8+ 直接弹系统确认框，更老的系统给手动步骤 */
    private void pinWidget() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                AppWidgetManager m = AppWidgetManager.getInstance(this);
                if (m.isRequestPinAppWidgetSupported()) {
                    m.requestPinAppWidget(new ComponentName(this, WidgetProvider.class), null, null);
                    toast("按屏幕上的提示把卡片放好");
                    return;
                }
            } catch (Throwable t) {
                /* 落到下面的手动说明 */
            }
        }
        BottomSheet.info(this, "添加到桌面",
                "这个桌面不支持从应用内直接添加，手动加一下：\n\n"
                        + "1. 长按桌面空白处\n"
                        + "2. 选「小组件 / 微件 / 卡片」\n"
                        + "3. 找到「轻课表」，选「轻课表 · 今日」拖到桌面\n\n"
                        + "放好后长按卡片还能改它自己的长宽。",
                "知道了");
    }

    private View sectionTitle(String s) {
        TextView t = Ui.tv(this, s, 13f, Theme.c("#3A4048", "#DDE1E7"), true);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(18);
        lp.bottomMargin = Ui.dp(9);
        lp.leftMargin = Ui.dp(2);
        t.setLayoutParams(lp);
        return t;
    }

    private LinearLayout cardBox() {
        LinearLayout l = Ui.colFull(this);
        l.setBackground(Ui.bg(cCard, 18, 1, Theme.c("#0D000000", "#1CFFFFFF")));
        l.setElevation(Ui.dp(1));
        return l;
    }

    private View sep() {
        View v = new View(this);
        v.setBackgroundColor(Theme.fill());
        LinearLayout.LayoutParams p = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
        p.leftMargin = Ui.dp(16);
        v.setLayoutParams(p);
        return v;
    }

    private View rowItem(String label, String value, boolean accentColor, View.OnClickListener click) {
        return rowItem(label, value, accentColor, click, null);
    }

    /**
     * 一行「标题 + 值」。
     *
     * valOut 非空时把值那个 TextView 交给调用方：开关类行改状态时直接原地换字 + 淡入，
     * 不用再 showTab() 把整页重建一遍（整页重建就是硬切，点了像闪一下）。
     *
     * 能点的行一律挂按压反馈 —— 以前这些行点了没有任何反应。
     */
    private View rowItem(String label, String value, boolean accentColor,
                         View.OnClickListener click, TextView[] valOut) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        TextView k = Ui.tv(this, label, 14f, accentColor ? cAccent : Theme.c("#3A4048", "#DDE1E7"), true);
        r.addView(k, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (value != null && value.length() > 0) {
            TextView v = Ui.tv(this, rowVal(value, accentColor, click != null), 13f, cText3, false);
            r.addView(v);
            if (valOut != null && valOut.length > 0) valOut[0] = v;
        }
        if (click != null) {
            r.setOnClickListener(click);
            Fx.press(r);
        }
        return r;
    }

    /** 行尾的值文字：能点且不是强调色时补一个 › */
    private static String rowVal(String value, boolean accentColor, boolean clickable) {
        return value + (clickable && !accentColor ? "  ›" : "");
    }

    private View courseRow(final Store.Course c) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        View dot = new View(this);
        dot.setBackground(Ui.bg(Theme.course(Color.parseColor(c.color)), 2));
        LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(8), Ui.dp(8));
        dlp.rightMargin = Ui.dp(9);
        r.addView(dot, dlp);
        TextView k = Ui.tv(this, c.name, 14f, Theme.c("#3A4048", "#DDE1E7"), true);
        r.addView(k, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String v = Store.DAY_NAME[c.day - 1] + " " + (c.from == c.to ? String.valueOf(c.from) : (c.from + "-" + c.to)) + " 节";
        r.addView(Ui.tv(this, v + "  ›", 13f, cText3, false));
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { editCourse(c); }
        });
        Fx.press(r);
        return r;
    }

    /* ================= 弹窗：课程 ================= */

    private void courseDetail(final Store.Course c) {
        final int detailWeek = (tab == 1)
                ? viewWeek
                : Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
        Store.CoursePatch patch = S.patchOf(c, detailWeek);
        String effRoom = S.effectiveRoom(c, detailWeek);
        boolean tempRoom = patch != null && patch.room != null && patch.room.trim().length() > 0;
        boolean cancelled = S.isCancelled(c, detailWeek);
        String note = S.noteOf(c, detailWeek);

        int col = Theme.course(Color.parseColor(c.color));
        // 副标题只展示周次与教师，避免和下方时间行重复复读
        StringBuilder subLine = new StringBuilder(S.weeksText(c));
        if (c.teacher != null && c.teacher.length() > 0) {
            subLine.append(" · ").append(c.teacher);
        }
        final BottomSheet bs = BottomSheet.create(this, c.name, subLine.toString(), false, true);

        LinearLayout infoCard = Ui.colFull(this);
        infoCard.setBackground(Ui.bg(Theme.soften(col, Theme.dark() ? 0.14f : 0.08f), 18, 1,
                Theme.soften(col, 0.24f)));
        infoCard.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));

        if (effRoom != null && effRoom.length() > 0) {
            addSheetMetaRow(infoCard, "教室",
                    tempRoom ? (effRoom + "（第 " + detailWeek + " 周临时）") : effRoom, col);
        }
        addSheetMetaRow(infoCard, "时间",
                Store.DAY_NAME[c.day - 1] + " " + Store.periodText(c) + " · " + S.timeText(c), cText);
        if (cancelled) addSheetMetaRow(infoCard, "状态", "第 " + detailWeek + " 周已标记停课", cDanger);
        if (note.length() > 0) addSheetMetaRow(infoCard, "便签", note, Theme.c("#B85C00", "#F5B87A"));
        bs.body.addView(infoCard);

        bs.addButton(this, "本周调整 / 便签", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                ScheduleDialogs.showCoursePatchDialog(MainActivity.this, S, c, detailWeek,
                        new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
            }
        });
        bs.addButton(this, "编辑课程", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                editCourse(c);
            }
        });
        bs.show();
    }

    private void addSheetMetaRow(LinearLayout parent, String label, String value, int valueColor) {
        LinearLayout row = Ui.rowFull(this);
        if (parent.getChildCount() > 0) {
            LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(9);
            row.setLayoutParams(lp);
        }
        TextView k = Ui.tv(this, label, 13f, cText3, false);
        row.addView(k, Ui.lp(Ui.dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = Ui.tv(this, value, 13.5f, valueColor, true);
        v.setFontFeatureSettings("tnum");
        row.addView(v, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
    }

    /** 设置页里的 6 套主题色圆点选择器（含 Android 12+ 壁纸动态取色） */
    private View accentRow() {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(13), Ui.dp(16), Ui.dp(13));
        r.addView(Ui.tv(this, "主题色", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout dots = Ui.row(this);
        for (int i = 0; i < Theme.ACCENT_NAMES.length; i++) {
            final int idx = i;
            boolean sel = (i == Theme.accentIndex());
            int col = Theme.accentOf(i);
            View dot;
            if (i == Theme.ACCENT_DYNAMIC) {
                TextView dyn = Ui.tv(this, "壁", 10f, Theme.dark() ? 0xFF0E1013 : Color.WHITE, true);
                dyn.setGravity(Gravity.CENTER);
                dot = dyn;
            } else {
                dot = new View(this);
            }
            dot.setBackground(sel ? Ui.bg(col, 14, 3, cCard) : Ui.bg(col, 12));
            LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(sel ? 26 : 22), Ui.dp(sel ? 26 : 22));
            if (i > 0) dlp.leftMargin = Ui.dp(8);
            dot.setElevation(sel ? Ui.dp(3) : 0f);
            dot.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    Fx.pop(v);
                    applyAccent(idx);
                }
            });
            Fx.press(dot);
            dots.addView(dot, dlp);
        }
        r.addView(dots);
        return r;
    }

    /** 点周课表空白格子快速加课：自动预填星期与节次 */
    private void editCourseAt(int day, int period) {
        Store.Course preset = new Store.Course();
        preset.day = Math.max(1, Math.min(7, day));
        preset.from = Math.max(1, Math.min(S.rows(), period));
        preset.to = Math.min(S.rows(), preset.from + 1);
        editCourseWithPreset(null, preset);
    }

    private EditText field(String value, int inputType) {
        final EditText e = new EditText(this);
        e.setText(value);
        e.setInputType(inputType);
        e.setTextSize(14.5f);
        e.setTextColor(cText);
        e.setHintTextColor(cText3);
        e.setBackground(Ui.bg(Theme.fillSoft(), 14));
        e.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        e.setIncludeFontPadding(false);
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean hasFocus) {
                e.setBackground(hasFocus
                        ? Ui.bg(Theme.fillSoft(), 14, 1.5f, Theme.soften(cAccent, 0.72f))
                        : Ui.bg(Theme.fillSoft(), 14));
            }
        });
        e.setLayoutParams(Ui.full());
        return e;
    }

    private View label(String s) {
        TextView t = Ui.tv(this, s, 12f, cText3, true);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(12);
        lp.bottomMargin = Ui.dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private Spinner spinner(String[] items) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        sp.setBackground(Ui.bg(Theme.fillSoft(), 14));
        sp.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(10), Ui.dp(6));
        sp.setLayoutParams(Ui.full());
        return sp;
    }

    private void editCourse(final Store.Course existing) {
        editCourseWithPreset(existing, null);
    }

    private void editCourseWithPreset(final Store.Course existing, final Store.Course preset) {
        final Store.Course c = existing == null
                ? (preset != null ? preset : new Store.Course())
                : existing.copy();
        if (existing == null) c.id = "c" + System.currentTimeMillis();

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(2), Ui.dp(18), Ui.dp(6));

        col.addView(label("课程名称"));
        final EditText eName = field(c.name, InputType.TYPE_CLASS_TEXT);
        eName.setHint("例如：高等数学");
        col.addView(eName);

        LinearLayout twoRow = Ui.rowFull(this);
        LinearLayout leftHalf = Ui.col(this);
        leftHalf.addView(label("教室"));
        final EditText eRoom = field(c.room, InputType.TYPE_CLASS_TEXT);
        eRoom.setHint("教三-201");
        leftHalf.addView(eRoom);

        LinearLayout rightHalf = Ui.col(this);
        rightHalf.addView(label("老师"));
        final EditText eTeacher = field(c.teacher, InputType.TYPE_CLASS_TEXT);
        eTeacher.setHint("李老师");
        rightHalf.addView(eTeacher);

        LinearLayout.LayoutParams half = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half.rightMargin = Ui.dp(10);
        twoRow.addView(leftHalf, half);
        twoRow.addView(rightHalf, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(twoRow);

        // 7 天横排胶囊选择器（取代老旧下拉 Spinner，一键点选周一～周日）
        col.addView(label("星期"));
        final int[] pickedDay = new int[]{Math.max(1, Math.min(7, c.day))};
        final TextView[] dayBtns = new TextView[7];
        LinearLayout dayBar = Ui.rowFull(this);
        dayBar.setBackground(Ui.bg(Theme.fillSoft(), 14));
        dayBar.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        for (int i = 0; i < 7; i++) {
            final int dVal = i + 1;
            boolean on = (dVal == pickedDay[0]);
            TextView db = Ui.tv(this, Store.DAY_SHORT[i], 13f, on ? Theme.accentOn() : cText2, on);
            db.setGravity(Gravity.CENTER);
            db.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            if (on) db.setBackground(Ui.bg(cAccent, 11));
            db.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (pickedDay[0] == dVal) return;
                    Fx.haptic(v);
                    pickedDay[0] = dVal;
                    for (int k = 0; k < 7; k++) {
                        boolean sel = (k + 1 == pickedDay[0]);
                        dayBtns[k].setTextColor(sel ? Theme.accentOn() : cText2);
                        dayBtns[k].setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT,
                                sel ? Typeface.BOLD : Typeface.NORMAL);
                        dayBtns[k].setBackground(sel ? Ui.bg(cAccent, 11) : null);
                        if (sel) Fx.pop(dayBtns[k]);
                    }
                }
            });
            Fx.press(db);
            dayBtns[i] = db;
            dayBar.addView(db, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        col.addView(dayBar);

        LinearLayout perRow = Ui.rowFull(this);
        LinearLayout pl = Ui.col(this);
        pl.addView(label("开始节次"));
        String[] pers = new String[S.rows()];
        for (int i = 0; i < pers.length; i++) {
            pers[i] = "第 " + (i + 1) + " 节" + (i < S.ps.length ? "  " + S.ps[i] : "");
        }
        final Spinner spFrom = spinner(pers);
        spFrom.setSelection(Math.max(0, Math.min(pers.length - 1, c.from - 1)));
        pl.addView(spFrom);

        LinearLayout pr = Ui.col(this);
        pr.addView(label("结束节次"));
        final Spinner spTo = spinner(pers);
        spTo.setSelection(Math.max(0, Math.min(pers.length - 1, c.to - 1)));
        pr.addView(spTo);
        LinearLayout.LayoutParams half2 = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half2.rightMargin = Ui.dp(10);
        perRow.addView(pl, half2);
        perRow.addView(pr, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(perRow);

        // 胶囊三段周次模式（取代老旧原生 RadioButton）
        col.addView(label("上课周次"));
        boolean all = c.weeks.length >= S.totalWeeks;
        boolean odd = true, even = true;
        for (int i = 0; i < c.weeks.length; i++) {
            if (c.weeks[i] % 2 == 0) odd = false;
            else even = false;
        }
        final int[] pickedMode = new int[]{all ? 0 : (odd ? 1 : (even ? 2 : 0))};
        final TextView[] modeBtns = new TextView[3];
        LinearLayout modeSeg = Ui.rowFull(this);
        modeSeg.setBackground(Ui.bg(Theme.fillSoft(), 99));
        modeSeg.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        String[] modes = {"每周", "单周", "双周"};
        for (int i = 0; i < 3; i++) {
            final int mVal = i;
            boolean on = (mVal == pickedMode[0]);
            TextView mb = Ui.tv(this, modes[i], 13f, on ? Theme.accentOn() : cText2, on);
            mb.setGravity(Gravity.CENTER);
            mb.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
            if (on) mb.setBackground(Ui.bg(cAccent, 99));
            mb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (pickedMode[0] == mVal) return;
                    Fx.haptic(v);
                    pickedMode[0] = mVal;
                    for (int k = 0; k < 3; k++) {
                        boolean sel = (k == pickedMode[0]);
                        modeBtns[k].setTextColor(sel ? Theme.accentOn() : cText2);
                        modeBtns[k].setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT,
                                sel ? Typeface.BOLD : Typeface.NORMAL);
                        modeBtns[k].setBackground(sel ? Ui.bg(cAccent, 99) : null);
                        if (sel) Fx.pop(modeBtns[k]);
                    }
                }
            });
            Fx.press(mb);
            modeBtns[i] = mb;
            modeSeg.addView(mb, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        col.addView(modeSeg);

        LinearLayout wRow = Ui.rowFull(this);
        LinearLayout wl = Ui.col(this);
        wl.addView(label("从第几周"));
        final EditText eWf = field(String.valueOf(c.weeks.length > 0 ? c.weeks[0] : 1), InputType.TYPE_CLASS_NUMBER);
        wl.addView(eWf);
        LinearLayout wr = Ui.col(this);
        wr.addView(label("到第几周"));
        final EditText eWt = field(String.valueOf(c.weeks.length > 0 ? c.weeks[c.weeks.length - 1] : S.totalWeeks), InputType.TYPE_CLASS_NUMBER);
        wr.addView(eWt);
        LinearLayout.LayoutParams half3 = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        half3.rightMargin = Ui.dp(10);
        wRow.addView(wl, half3);
        wRow.addView(wr, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(wRow);

        col.addView(label("颜色"));
        final LinearLayout chips = Ui.rowFull(this);
        final String[] chosen = {c.color};
        for (int i = 0; i < Store.COLORS.length; i++) {
            final String hex = Store.COLORS[i];
            boolean on0 = hex.equals(chosen[0]);
            final TextView dot = Ui.tv(this, on0 ? "✓" : "", 13f, Color.WHITE, true);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(on0 ? Ui.bg(Color.parseColor(hex), 15, 2.5f, cCard) : Ui.bg(Color.parseColor(hex), 14));
            dot.setElevation(on0 ? Ui.dp(3) : 0f);
            LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(30), Ui.dp(30));
            dlp.rightMargin = Ui.dp(9);
            dot.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    chosen[0] = hex;
                    for (int k = 0; k < chips.getChildCount(); k++) {
                        TextView ch = (TextView) chips.getChildAt(k);
                        String h = (String) ch.getTag();
                        boolean on = h.equals(chosen[0]);
                        ch.setText(on ? "✓" : "");
                        ch.setBackground(on ? Ui.bg(Color.parseColor(h), 15, 2.5f, cCard) : Ui.bg(Color.parseColor(h), 14));
                        ch.setElevation(on ? Ui.dp(3) : 0f);
                        if (on) Fx.pop(ch);
                    }
                }
            });
            Fx.press(dot);
            dot.setTag(hex);
            chips.addView(dot, dlp);
        }
        col.addView(chips);

        final BottomSheet bs = BottomSheet.create(this,
                existing == null ? "添加课程" : "编辑课程",
                existing == null ? "填写课程信息并选择色标" : "修改课程时间、教室或周次",
                true, true);
        col.setPadding(0, Ui.dp(2), 0, Ui.dp(4));
        bs.body.addView(col);

        if (existing != null) {
            bs.addButton(this, "删除", false, true, new View.OnClickListener() {
                public void onClick(View v) {
                    S.courses.remove(existing);
                    S.clearPatchesFor(existing.id);
                    S.demo = false;
                    S.save();
                    bs.dismiss();
                    showTab(tab);
                }
            });
        } else {
            bs.addButton(this, "取消", false, false, new View.OnClickListener() {
                public void onClick(View v) { bs.dismiss(); }
            });
        }
        bs.addButton(this, "保存课程", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String nm = eName.getText().toString().trim();
                if (nm.length() == 0) {
                    eName.setError("填一下课程名");
                    return;
                }
                int from = spFrom.getSelectedItemPosition() + 1;
                int to = spTo.getSelectedItemPosition() + 1;
                if (to < from) { int tmp = from; from = to; to = tmp; }
                int wf = parseInt(eWf.getText().toString(), 1);
                int wt = parseInt(eWt.getText().toString(), S.totalWeeks);
                wf = Math.max(1, Math.min(S.totalWeeks, wf));
                wt = Math.max(1, Math.min(S.totalWeeks, wt));
                if (wt < wf) { int tmp = wf; wf = wt; wt = tmp; }
                int mode = pickedMode[0];
                ArrayList<Integer> wks = new ArrayList<Integer>();
                for (int i = wf; i <= wt; i++) {
                    if (mode == 1 && i % 2 == 0) continue;
                    if (mode == 2 && i % 2 == 1) continue;
                    wks.add(i);
                }
                if (wks.isEmpty()) wks.add(wf);

                c.name = nm;
                c.room = eRoom.getText().toString().trim();
                c.teacher = eTeacher.getText().toString().trim();
                c.day = pickedDay[0];
                c.from = from;
                c.to = to;
                c.color = chosen[0];
                c.weeks = new int[wks.size()];
                for (int i = 0; i < wks.size(); i++) c.weeks[i] = wks.get(i);

                // 撞车先问一句：同一天 + 节次相交 + 周次有交集
                String clash = S.clashOf(c, existing);
                if (clash != null) {
                    confirmClash(clash, c, existing, bs.dialog);
                    return;
                }
                saveCourse(c, existing);
                bs.dismiss();
            }
        });
        bs.show();
    }

    /** 课程落库：新增就 append，编辑就原地替换，然后刷新当前页 */
    private void saveCourse(Store.Course c, Store.Course existing) {
        if (existing == null) S.courses.add(c);
        else {
            int idx = S.courses.indexOf(existing);
            if (idx >= 0) S.courses.set(idx, c);
        }
        S.demo = false;
        S.save();
        showTab(tab);
    }

    /** 保存时和别的课撞了：说清撞哪门，让用户自己决定要不要留 */
    private void confirmClash(String other, final Store.Course c,
                              final Store.Course existing, final android.app.Dialog dlg) {
        BottomSheet.confirm(this, "这节课已经有课了",
                "周" + Store.DAY_SHORT[c.day - 1] + " 第 " + c.from + "–" + c.to
                        + " 节已经有「" + other + "」，周次也重叠。\n\n仍要保存吗？",
                "改一下", "仍然保存", false, new Runnable() {
                    public void run() {
                        saveCourse(c, existing);
                        dlg.dismiss();
                    }
                });
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    /* ================= 弹窗：其它 ================= */

    private void pickTermStart() {
        final Calendar c = Store.startOfDay(Store.parseDate(S.termStart));
        DatePickerDialog d = new DatePickerDialog(this, new DatePickerDialog.OnDateSetListener() {
            public void onDateSet(DatePicker v, int y, int m, int day) {
                Calendar n = Calendar.getInstance();
                n.set(y, m, day);
                S.termStart = Store.fmt(Store.monOf(n.getTime()).getTime());
                S.save();
                showTab(tab);
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        d.setTitle("本学期第 1 周的周一");
        d.show();
    }

    private void pickTotalWeeks() {
        final BottomSheet bs = BottomSheet.create(this, "学期总周数", "一般为 16–20 周（范围 1–30 周）", false, true);
        final EditText e = field(String.valueOf(S.totalWeeks), InputType.TYPE_CLASS_NUMBER);
        bs.body.addView(e);
        bs.addButton(this, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "保存", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                S.totalWeeks = Math.max(1, Math.min(30, parseInt(e.getText().toString(), 18)));
                S.save();
                bs.dismiss();
                showTab(tab);
            }
        });
        bs.show();
    }

    /* ================= 弹窗：作息方案 ================= */

    private interface OnMd { void onMd(int month, int day); }

    private void pickMonthDay(String title, int m, int d, final OnMd cb) {
        Calendar c = Calendar.getInstance();
        c.set(c.get(Calendar.YEAR), Math.max(0, Math.min(11, m - 1)), 1);
        c.set(Calendar.DAY_OF_MONTH, Math.max(1, Math.min(c.getActualMaximum(Calendar.DAY_OF_MONTH), d)));
        DatePickerDialog dp = new DatePickerDialog(this, new DatePickerDialog.OnDateSetListener() {
            public void onDateSet(DatePicker v, int y, int mm, int day) {
                cb.onMd(mm + 1, day);
            }
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH));
        dp.setTitle(title);
        dp.show();
    }

    private TextView chipBtn(String s, View.OnClickListener l) {
        TextView t = Ui.tv(this, s, 13f, cAccent, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.bg(Theme.c("#EAF0FD", "#1C2A44"), 10));
        t.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        t.setOnClickListener(l);
        return t;
    }

    /** 方形小按钮，用来做 + / − */
    private TextView miniBtn(String s) {
        TextView t = Ui.tv(this, s, 17f, cAccent, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.bg(Theme.c("#F0F2F5", "#2A2E35"), 8));
        LinearLayout.LayoutParams lp = Ui.lp(Ui.dp(38), Ui.dp(32));
        lp.leftMargin = Ui.dp(6);
        t.setLayoutParams(lp);
        Fx.press(t);
        return t;
    }

    /** 作息方案列表 */
    private void planListDialog() {
        final BottomSheet[] holder = new BottomSheet[1];

        LinearLayout col = Ui.col(this);

        Store.Plan today = S.planToday();
        col.addView(noteText("今天用「" + today.nameOr() + "」（" + today.rangeText() + "）。"
                + "日期范围重叠时，按列表里靠前的那套算。"));

        LinearLayout box = cardBox();
        box.setBackground(Ui.bg(Theme.fillSoft(), 14));
        box.setElevation(0f);
        for (int i = 0; i < S.plans.size(); i++) {
            final Store.Plan p = S.plans.get(i);
            if (i > 0) box.addView(sep());
            boolean on = (p == today);
            String val = p.rangeText() + " · " + p.ps[0] + " 起" + (on ? " · 当前" : "");
            box.addView(rowItem(p.nameOr(), val, on, new View.OnClickListener() {
                public void onClick(View v) {
                    if (holder[0] != null) holder[0].dismiss();
                    editPlan(p);
                }
            }));
        }
        box.addView(sep());
        box.addView(rowItem("恢复全部默认时间", "夏/冬各按自己的表归位", false, new View.OnClickListener() {
            public void onClick(View v) { confirmResetAll(holder); }
        }));
        box.addView(sep());
        box.addView(rowItem("+ 新增一套作息", "", true, new View.OnClickListener() {
            public void onClick(View v) {
                Store.Plan p = S.addPlan();
                S.save();
                if (holder[0] != null) holder[0].dismiss();
                editPlan(p);
            }
        }));
        LinearLayout.LayoutParams blp = Ui.full();
        blp.topMargin = Ui.dp(10);
        col.addView(box, blp);

        final BottomSheet bs = BottomSheet.create(this, "作息方案 · " + S.plans.size() + " 套",
                "点击任意方案修改生效日期与每节课起止时间", true, true);
        bs.body.addView(col);
        bs.addButton(this, "完成", true, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        holder[0] = bs;
        bs.dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface x) { if (tab == 2) showTab(tab); }
        });
        bs.show();
    }

    /** 编辑一套作息：名称 + 生效日期 + 逐节时间 */
    private void editPlan(final Store.Plan p) {
        final BottomSheet[] holder = new BottomSheet[1];

        LinearLayout col = Ui.col(this);

        col.addView(smallLabel("名称"));
        final EditText eName = field(p.name, InputType.TYPE_CLASS_TEXT);
        eName.setSingleLine(true);
        eName.setHint("比如 夏季作息");
        col.addView(eName);

        col.addView(smallLabel("生效日期（只取月 / 日，年份随便选）"));
        final TextView rangeTv = Ui.tv(this, "", 13f, cText2, false);
        LinearLayout rRow = Ui.rowFull(this);
        TextView bFrom = chipBtn("", null);
        TextView bTo = chipBtn("", null);
        TextView dot = Ui.tv(this, "→", 13f, cText3, false);
        dot.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        LinearLayout.LayoutParams flp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bFrom.setLayoutParams(flp);
        LinearLayout.LayoutParams tlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bTo.setLayoutParams(tlp);
        rRow.addView(bFrom);
        rRow.addView(dot);
        rRow.addView(bTo);
        col.addView(rRow);
        LinearLayout.LayoutParams nlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = Ui.dp(6);
        rangeTv.setLayoutParams(nlp);
        col.addView(rangeTv);

        final Runnable refresh = new Runnable() {
            public void run() {
                bFrom.setText("开始  " + p.fm + "/" + p.fd);
                bTo.setText("结束  " + p.tm + "/" + p.td);
                String base = p.wrap() ? "跨年生效：从 " + p.fm + " 月 " + p.fd + " 日到次年 " + p.tm + " 月 " + p.td + " 日"
                        : "同年生效：" + p.fm + " 月 " + p.fd + " 日 至 " + p.tm + " 月 " + p.td + " 日";
                String hint = S.overlapHint(p);
                rangeTv.setText(hint.length() > 0 ? base + "\n" + hint : base);
            }
        };
        bFrom.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickMonthDay("这套作息从哪天开始", p.fm, p.fd, new OnMd() {
                    public void onMd(int m, int d) {
                        p.fm = m; p.fd = d;
                        S.save(); S.syncPlan();
                        refresh.run();
                    }
                });
            }
        });
        bTo.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickMonthDay("这套作息到哪天结束", p.tm, p.td, new OnMd() {
                    public void onMd(int m, int d) {
                        p.tm = m; p.td = d;
                        S.save(); S.syncPlan();
                        refresh.run();
                    }
                });
            }
        });
        refresh.run();

        col.addView(smallLabel("每节时长与节次"));
        LinearLayout dBox = cardBox();
        dBox.setBackground(Ui.bg(Theme.fillSoft(), 14));
        dBox.setElevation(0f);
        LinearLayout dRow = Ui.rowFull(this);
        dRow.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        dRow.addView(Ui.tv(this, "一节课多少分钟", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView dVal = Ui.tv(this, p.lessonMin + " 分钟  ›", 13f, cText3, false);
        dRow.addView(dVal);
        dBox.addView(dRow);

        dBox.addView(sep());
        LinearLayout sRow = Ui.rowFull(this);
        sRow.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
        sRow.addView(Ui.tv(this, "一天几节", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView sVal = Ui.tv(this, p.count() + " 节", 13f, cText3, false);
        LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = Ui.dp(4);
        sRow.addView(sVal, slp);
        final TextView minus = miniBtn("−");
        final TextView plus = miniBtn("+");
        sRow.addView(minus);
        sRow.addView(plus);
        dBox.addView(sRow);
        col.addView(dBox);
        col.addView(noteText("默认 10 节，可用 − / + 增减。新加的一节从上一节结束后 10 分钟开始，"
                + "结束时间按每节时长推算。所有作息方案的节数会一起调整。"));

        col.addView(smallLabel("每节课时间"));
        final LinearLayout timeBox = cardBox();
        timeBox.setBackground(Ui.bg(Theme.fillSoft(), 14));
        timeBox.setElevation(0f);
        final Runnable rebuild = new Runnable() {
            public void run() {
                dVal.setText(p.lessonMin + " 分钟  ›");
                sVal.setText(p.count() + " 节");
                timeBox.removeAllViews();
                for (int i = 0; i < p.ps.length; i++) {
                    if (i > 0) timeBox.addView(sep());
                    timeBox.addView(periodRow(p, i, new Runnable() {
                        public void run() { /* 行内文字自己刷新 */ }
                    }));
                }
            }
        };
        col.addView(timeBox);

        dRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                askLessonMin(p, new Runnable() {
                    public void run() { rebuild.run(); }
                });
            }
        });

        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                S.minSections = p.count() + 1;
                S.fitSections();
                S.save();
                rebuild.run();
            }
        });
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                int need = S.maxSection();
                if (p.count() - 1 < need) {
                    toast("有课程排到第 " + need + " 节，最多减到 " + need + " 节");
                    return;
                }
                if (p.count() <= 1) return;
                S.minSections = p.count() - 1;
                S.fitSections();
                S.save();
                rebuild.run();
            }
        });
        rebuild.run();

        LinearLayout foot = Ui.colFull(this);
        foot.setPadding(0, Ui.dp(10), 0, 0);
        TextView reset = Ui.tv(this, "恢复默认时间（" + Store.defTableName(p) + "）", 12f, cAccent, true);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmReset(p, rebuild);
            }
        });
        foot.addView(reset, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView del = Ui.tv(this, S.plans.size() > 1 ? "删除这套作息" : "只剩一套，不能删", 12f,
                S.plans.size() > 1 ? cDanger : cText3, true);
        del.setGravity(Gravity.CENTER);
        del.setPadding(0, Ui.dp(10), 0, Ui.dp(4));
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (S.plans.size() <= 1) { toast("至少保留一套作息"); return; }
                S.plans.remove(p);
                S.save(); S.syncPlan();
                if (holder[0] != null) holder[0].dismiss();
                planListDialog();
            }
        });
        foot.addView(del, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(foot);

        boolean live = (p == S.planToday());
        final BottomSheet bs = BottomSheet.create(this,
                (live ? "编辑 · " : "编辑（今天不用这套）· ") + p.nameOr(),
                "修改后立即生效", true, true);
        bs.body.addView(col);
        bs.addButton(this, "全部方案", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                p.name = eName.getText().toString().trim();
                if (p.name.length() == 0) p.name = "未命名";
                S.save(); S.syncPlan();
                bs.dismiss();
                planListDialog();
            }
        });
        bs.addButton(this, "完成", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                p.name = eName.getText().toString().trim();
                if (p.name.length() == 0) p.name = "未命名";
                S.save(); S.syncPlan();
                bs.dismiss();
                if (tab == 2) showTab(tab);
            }
        });
        holder[0] = bs;
        bs.dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface x) { if (tab == 2) showTab(tab); }
        });
        bs.show();
    }

    /** 把一套作息的时间恢复成出厂表（名称、日期范围不动） */
    private void confirmReset(final Store.Plan p, final Runnable after) {
        final String tn = Store.defTableName(p);
        BottomSheet.confirm(this, "恢复默认时间",
                "把「" + p.nameOr() + "」恢复成" + tn + "时间表：一天 10 节、每节 45 分钟。\n\n"
                        + "你改过的这些时间会被覆盖。名称和生效日期保持不变。",
                "取消", "恢复", true, new Runnable() {
                    public void run() {
                        S.resetPlanAndFit(p);
                        if (after != null) after.run();
                        toast("已恢复" + tn + "默认时间");
                    }
                });
    }

    /** 全部方案各自恢复成对应季节的出厂表 */
    private void confirmResetAll(final BottomSheet[] holder) {
        BottomSheet.confirm(this, "恢复全部默认时间",
                "每一套作息都按自己的季节恢复成出厂时间表（夏时制 5/1–9/30、冬时制 10/1–4/30）。\n\n"
                        + "名称和生效日期不变，改过的时间会被覆盖。",
                "取消", "恢复", true, new Runnable() {
                    public void run() {
                        for (int i = 0; i < S.plans.size(); i++) Store.resetPlan(S.plans.get(i));
                        S.minSections = 10;
                        S.fitSections();
                        S.save();
                        if (holder[0] != null) holder[0].dismiss();
                        planListDialog();
                        toast("已恢复全部方案的默认时间");
                    }
                });
    }

    private void pickPeriodFor(final Store.Plan p, final int idx, final Runnable after) {
        final Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, Store.minOf(p.ps[idx]) / 60);
        c.set(Calendar.MINUTE, Store.minOf(p.ps[idx]) % 60);
        new TimePickerDialog(this, new TimePickerDialog.OnTimeSetListener() {
            public void onTimeSet(TimePicker v, int h, int m) {
                p.ps[idx] = Store.hhmm(h * 60 + m);
                p.pe[idx] = Store.endFrom(p.ps[idx], p.lessonMin);
                S.save();
                S.syncPlan();
                if (after != null) after.run();
            }
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
    }

    private interface OnHm { void onHm(int hour, int minute); }

    private void pickTime(String cur, final OnHm cb) {
        int v = Store.minOf(cur);
        new TimePickerDialog(this, new TimePickerDialog.OnTimeSetListener() {
            public void onTimeSet(TimePicker view, int h, int m) {
                cb.onHm(h, m);
            }
        }, v / 60, v % 60, true).show();
    }

    /** 一行「第 N 节  08:00 – 08:45」，点开能分别改开始 / 结束 */
    private View periodRow(final Store.Plan p, final int idx, final Runnable onChanged) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));
        r.addView(Ui.tv(this, "第 " + (idx + 1) + " 节", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView val = Ui.tv(this, p.ps[idx] + " – " + p.pe[idx] + "  ›", 13f, cText3, false);
        r.addView(val);
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                editPeriod(p, idx, new Runnable() {
                    public void run() {
                        val.setText(p.ps[idx] + " – " + p.pe[idx] + "  ›");
                        if (onChanged != null) onChanged.run();
                    }
                });
            }
        });
        return r;
    }

    /** 单独一节的开始 / 结束时间 */
    private void editPeriod(final Store.Plan p, final int idx, final Runnable onChanged) {
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(6), Ui.dp(18), Ui.dp(2));

        final TextView hdr = Ui.tv(this, "", 12f, cText3, false);
        col.addView(hdr);

        LinearLayout row = Ui.rowFull(this);
        final TextView bS = chipBtn("", null);
        final TextView bE = chipBtn("", null);
        TextView dash = Ui.tv(this, "–", 13f, cText3, false);
        dash.setPadding(Ui.dp(8), 0, Ui.dp(8), 0);
        bS.setLayoutParams(Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bE.setLayoutParams(Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(bS);
        row.addView(dash);
        row.addView(bE);
        LinearLayout.LayoutParams rlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(10);
        row.setLayoutParams(rlp);
        col.addView(row);

        final Runnable refresh = new Runnable() {
            public void run() {
                bS.setText("开始\n" + p.ps[idx]);
                bE.setText("结束\n" + p.pe[idx]);
                int used = Math.max(0, Store.minOf(p.pe[idx]) - Store.minOf(p.ps[idx]));
                hdr.setText("这节上 " + used + " 分钟。改开始时间会按「每节 " + p.lessonMin + " 分钟」自动算结束时间；"
                        + "改结束时间只动这一节。");
            }
        };
        refresh.run();

        bS.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickTime(p.ps[idx], new OnHm() {
                    public void onHm(int h, int m) {
                        p.ps[idx] = Store.hhmm(h * 60 + m);
                        p.pe[idx] = Store.endFrom(p.ps[idx], p.lessonMin);
                        S.save();
                        S.syncPlan();
                        refresh.run();
                        if (onChanged != null) onChanged.run();
                    }
                });
            }
        });
        bE.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickTime(p.pe[idx], new OnHm() {
                    public void onHm(int h, int m) {
                        p.pe[idx] = Store.hhmm(h * 60 + m);
                        S.save();
                        S.syncPlan();
                        refresh.run();
                        if (onChanged != null) onChanged.run();
                    }
                });
            }
        });

        final BottomSheet bs = BottomSheet.create(this, "第 " + (idx + 1) + " 节", null, false, true);
        col.setPadding(0, 0, 0, 0);
        bs.body.addView(col);
        bs.addButton(this, "完成", true, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }

    /** 改每节时长，可选是否按新时长重算全部结束时间 */
    private void askLessonMin(final Store.Plan p, final Runnable onDone) {
        final BottomSheet bs = BottomSheet.create(this, "每节时长",
                "一节课多少分钟。改开始时间时，结束时间按这个自动算。", false, true);
        final EditText e = field(String.valueOf(p.lessonMin), InputType.TYPE_CLASS_NUMBER);
        bs.body.addView(e);
        bs.addButton(this, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "保存", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                p.lessonMin = Math.max(5, Math.min(180, parseInt(e.getText().toString(), 45)));
                S.save();
                bs.dismiss();
                recalcAsk(p, onDone);
            }
        });
        bs.show();
    }

    private void recalcAsk(final Store.Plan p, final Runnable onDone) {
        final BottomSheet bs = BottomSheet.create(this, "重算结束时间？", null, false, true);
        TextView tv = Ui.tv(this,
                "按「开始时间 + " + p.lessonMin + " 分钟」重算全部 " + p.pe.length + " 节的结束时间。\n\n"
                        + "手动改过的结束时间会被覆盖。", 13.5f, cText2, false);
        tv.setLineSpacing(Ui.dp(4), 1f);
        tv.setBackground(Ui.bg(Theme.fillSoft(), 14));
        tv.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        bs.body.addView(tv, Ui.full());
        bs.addButton(this, "只改时长", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                S.save();
                bs.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bs.addButton(this, "重算全部", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                for (int i = 0; i < p.pe.length; i++) p.pe[i] = Store.endFrom(p.ps[i], p.lessonMin);
                S.save();
                S.syncPlan();
                bs.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bs.show();
    }

    /* ================= 软件内更新 ================= */

    private String hostOf(String url) {
        String u = url == null ? "" : url.replace("https://", "").replace("http://", "");
        int p = u.indexOf('/');
        return p > 0 ? u.substring(0, p) : u;
    }

    private View smallLabel(String s) {
        TextView t = Ui.tv(this, s, 12f, cText2, true);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(13);
        lp.bottomMargin = Ui.dp(5);
        t.setLayoutParams(lp);
        return t;
    }

    private View noteText(String s) {
        TextView t = Ui.tv(this, s, 11.5f, Theme.c("#9AA0A8", "#78808A"), false);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(4);
        lp.rightMargin = Ui.dp(4);
        lp.topMargin = Ui.dp(9);
        t.setLayoutParams(lp);
        return t;
    }

    private void alert(String title, String msg) {
        BottomSheet.info(this, title, msg, "知道了");
    }

    private BottomSheet busyDialog(String msg) {
        return BottomSheet.loading(this, msg);
    }

    private void dismiss(BottomSheet d) {
        try {
            if (d != null) d.dismiss();
        } catch (Exception e) {
            /* 忽略 */
        }
    }

    /* ================= 从学校系统导入 ================= */

    private static final int REQ_SCHOOL = 1001;

    /** 默认教务系统地址（留空，首次导入时由用户填写本校教务地址并记住） */
    private static final String DEFAULT_EDU = "";

    private void schoolDialog() {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(2));

        box.addView(noteText("直接在 App 里登录教务系统，登录后自动取本学期课表，不用手抄、不用抓包。\n"
                + "课表走的是学校官方的接口（正方教务 kbList），节次、周次、单双周都是原样的。"));

        box.addView(smallLabel("教务系统地址"));
        final EditText eUrl = field(S.eduBase.length() > 0 ? S.eduBase : DEFAULT_EDU,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        eUrl.setSingleLine(true);
        eUrl.setHint("https://jwglxt.example.edu.cn/jwglxt/");
        box.addView(eUrl);

        box.addView(smallLabel("学年 / 学期（要哪学期的课表）"));
        LinearLayout row = Ui.rowFull(this);

        final EditText eYear = field(String.valueOf(S.eduXnm > 0 ? S.eduXnm : thisYear()),
                InputType.TYPE_CLASS_NUMBER);
        eYear.setSingleLine(true);
        eYear.setLayoutParams(Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(eYear);

        TextView yearTip = Ui.tv(this, "学年", 12f, cText3, false);
        yearTip.setPadding(Ui.dp(6), 0, Ui.dp(10), 0);
        row.addView(yearTip);

        final int[] codes = {3, 12, 16};
        final int[] pick = {0};
        for (int i = 0; i < codes.length; i++) if (S.eduXqm == codes[i]) pick[0] = i;

        final TextView tTerm = Ui.tv(this, termName(String.valueOf(codes[pick[0]])) + " ▾", 13.5f, cAccent, true);
        tTerm.setBackground(Ui.bg(Theme.accentSoft(), 10));
        tTerm.setPadding(Ui.dp(12), Ui.dp(11), Ui.dp(12), Ui.dp(11));
        row.addView(tTerm);
        tTerm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                final String[] items = {"第一学期（秋）", "第二学期（春）", "第三学期（夏）"};
                final BottomSheet tbs = BottomSheet.create(MainActivity.this, "选择学期", null, false, true);
                for (int i = 0; i < items.length; i++) {
                    final int wi = i;
                    tbs.body.addView(BottomSheet.optionRow(MainActivity.this, items[i], "", pick[0] == wi,
                            new View.OnClickListener() {
                                public void onClick(View v2) {
                                    pick[0] = wi;
                                    tTerm.setText(termName(String.valueOf(codes[wi])) + " ▾");
                                    tbs.dismiss();
                                }
                            }));
                }
                tbs.show();
            }
        });
        Fx.press(tTerm);
        box.addView(row);

        box.addView(noteText("提示：登录页若要求验证码，就在弹出的网页里自己填，填完进到首页就会自动抓课表。"));

        final BottomSheet bs = BottomSheet.create(this, "从教务系统导入",
                "登录一次学校教务，自动抓取完整课表与周次", true, true);
        box.setPadding(0, 0, 0, 0);
        bs.body.addView(box);
        bs.addButton(this, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "打开并登录", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String u = eUrl.getText().toString().trim();
                if (!u.startsWith("http")) {
                    toast("这不像一个网址，要 http:// 或 https:// 开头");
                    return;
                }
                int y = 0;
                try {
                    y = Integer.parseInt(eYear.getText().toString().trim());
                } catch (Exception ex) {
                    toast("学年要填四位数字，比如 2026");
                    return;
                }
                bs.dismiss();
                startSchool(u, y, codes[pick[0]]);
            }
        });
        bs.show();
    }

    private int thisYear() {
        Calendar c = Calendar.getInstance();
        int y = c.get(Calendar.YEAR);
        int m = c.get(Calendar.MONTH) + 1;      // 1-12
        // 学年按 9 月切：1-8 月还属于上一学年的第二学期
        return m >= 9 ? y : y - 1;
    }

    private String termName(String code) {
        if ("12".equals(code)) return "第二学期";
        if ("16".equals(code)) return "第三学期";
        return "第一学期";
    }

    private void startSchool(String url, int xnm, int xqm) {
        S.importUrl = url;
        S.eduBase = url;
        S.eduXnm = xnm;
        S.eduXqm = xqm;
        S.save();
        Intent i = new Intent(this, WebImport.class);
        i.putExtra(WebImport.EXTRA_URL, url);
        i.putExtra(WebImport.EXTRA_SECURE, S.secureScreen);
        // 只有正方教务（jwglxt）才走「登录后主动拉 kbList」这条路，别的地址保持原来的抓取模式
        if (url.indexOf("jwglxt") >= 0) {
            i.putExtra(WebImport.EXTRA_XNM, xnm);
            i.putExtra(WebImport.EXTRA_XQM, xqm);
        }
        startActivityForResult(i, REQ_SCHOOL);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SCHOOL || res != RESULT_OK || data == null) return;

        final String resp = data.getStringExtra(WebImport.RES_RESP);
        final String api = data.getStringExtra(WebImport.RES_URL);
        String method = data.getStringExtra(WebImport.RES_METHOD);
        String body = data.getStringExtra(WebImport.RES_BODY);
        String cookie = data.getStringExtra(WebImport.RES_COOKIE);
        int count = data.getIntExtra(WebImport.RES_COUNT, 0);

        ArrayList<Store.Course> list;
        try {
            list = KcbJson.parse(resp, S.totalWeeks);
        } catch (Exception e) {
            alert("导入失败", "抓到的内容解析不了：" + e.getMessage());
            return;
        }
        if (list.isEmpty()) {
            alert("导入失败", "抓到了 " + count + " 门课，但解析后是空的，换个课表页面再试一次。");
            return;
        }

        S.courses.clear();
        S.courses.addAll(list);
        S.demo = false;
        // 课程可能排到作息节数之外，补齐，免得画到框外
        S.fitSections();
        if (api != null && api.length() > 0) S.syncUrl = api;
        if (method != null && method.length() > 0) S.syncMethod = method;
        S.syncBody = body == null ? "" : body;
        if (cookie != null && cookie.length() > 0) {
            StringBuilder h = new StringBuilder("Cookie: ").append(cookie);
            // 正方这两个头是必须的，少了会被当外链拒掉
            if (api != null && api.indexOf("/kbcx/") >= 0) {
                h.append("\nReferer: ").append(api.substring(0, api.indexOf("/kbcx/")))
                        .append("/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151");
                h.append("\nContent-Type: application/x-www-form-urlencoded");
            }
            S.syncHeader = h.toString();
        }
        S.lastSync = System.currentTimeMillis();
        S.lastSyncCount = list.size();
        // 课表里最大的周次就是这个学期的周数，按它来算，别老按 18 周
        int maxW = 0;
        for (int i = 0; i < list.size(); i++) {
            int[] w = list.get(i).weeks;
            if (w != null && w.length > 0) maxW = Math.max(maxW, w[w.length - 1]);
        }
        if (maxW >= 10 && maxW <= 30) S.totalWeeks = maxW;
        S.autoSync = true;
        S.save();

        viewWeek = S.weekOf(new Date());
        toast("已导入 " + list.size() + " 门课");
        showTab(tab);

        final String warn = KcbJson.suspicious(list);
        final String diag = Privacy.redact("【课表解析诊断】\n" + KcbJson.describe(resp));

        final BottomSheet bs = BottomSheet.create(this,
                warn == null ? "导入成功" : "导入完成，但可能不对",
                "已同步 " + list.size() + " 门课到本地", true, true);
        String msg = warn == null
                ? ("抓到 " + list.size() + " 门课，并且记住了这个接口和登录状态。\n\n"
                        + "教务登录态通常几小时到几天就会过期；填一次学号密码开启「自动登录」，"
                        + "以后每次打开 App 都会自动重新登录再取课表。")
                : ("抓到 " + list.size() + " 门课，但看着不对：" + warn + "。\n\n"
                        + "可以复制脱敏诊断信息排查解析问题（不含密码）。");
        TextView tvMsg = Ui.tv(this, msg, 13.5f, cText2, false);
        tvMsg.setLineSpacing(Ui.dp(4), 1f);
        tvMsg.setBackground(Ui.bg(Theme.fillSoft(), 14));
        tvMsg.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        bs.body.addView(tvMsg, Ui.full());
        if (warn != null) {
            TextView cpBtn = Ui.tv(this, "复制诊断信息（已脱敏） ›", 12.5f, cAccent, true);
            cpBtn.setGravity(Gravity.CENTER);
            cpBtn.setPadding(Ui.dp(8), Ui.dp(12), Ui.dp(8), Ui.dp(2));
            cpBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Fx.haptic(v);
                    copy(diag);
                }
            });
            Fx.press(cpBtn);
            bs.body.addView(cpBtn, Ui.full());
        }
        bs.addButton(this, "先这样", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "开启自动登录", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                autoLoginDialog();
            }
        });
        bs.show();
    }

    /** 数据地址 / 请求头配置 */
    private void syncDialog() {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(2));

        box.addView(smallLabel("课表数据地址（接口或任意 JSON）"));
        final EditText eUrl = field(S.syncUrl, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        eUrl.setHint("https://jw.example.edu.cn/api/kbc");
        eUrl.setSingleLine(true);
        box.addView(eUrl);

        // 请求头里有会话 Cookie，界面上绝不回显原文：已有的只报「有几项、已加密」，
        // 留空保存就等于不变，想换就整段重新粘（比如从 cURL）。
        final boolean hadHdr = S.syncHeader.length() > 0;
        final boolean[] keepHdr = {hadHdr};
        box.addView(smallLabel("请求头（每行一个，如 Cookie: xxx；不需要就留空）"));
        final EditText eHdr = field("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        eHdr.setHint(hadHdr
                ? "已有 " + Privacy.headerHint(S.syncHeader) + "\n留空 = 保持不变"
                : "Cookie: JSESSIONID=…\nReferer: …");
        eHdr.setMinLines(2);
        eHdr.setTextSize(12f);
        noAutofill(eHdr);
        box.addView(eHdr);

        // 请求体里可能带着 yhm=学号&mm=密码，和 Cookie 一样不回显
        final boolean hadBody = S.syncBody.length() > 0;
        final boolean[] keepBody = {hadBody};
        box.addView(smallLabel("POST 内容（留空则用 GET）"));
        final EditText eBody = field("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        eBody.setHint(hadBody
                ? "已有 " + S.syncBody.length() + " 个字符 · 含提交参数（已加密，不回显）\n留空 = 保持不变"
                : "xnxq01id=2026-1&zc=");
        eBody.setMinLines(1);
        eBody.setTextSize(12f);
        noAutofill(eBody);
        box.addView(eBody);

        LinearLayout quickRow = Ui.rowFull(this);
        LinearLayout.LayoutParams qlp = Ui.full();
        qlp.topMargin = Ui.dp(14);
        TextView paste = Ui.tv(this, "粘贴 cURL / 地址", 12.5f, cAccent, true);
        paste.setGravity(Gravity.CENTER);
        paste.setBackground(Ui.bg(Theme.accentSoft(), 10));
        paste.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        paste.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                String t = clip();
                if (t.length() == 0) {
                    toast("剪贴板是空的");
                    return;
                }
                if (Curl.looksLikeCurl(t)) {
                    Curl cu = Curl.parse(t);
                    if (cu.url.length() > 0) eUrl.setText(cu.url);
                    if (cu.headers.length() > 0) eHdr.setText(cu.headers);
                    if (cu.body.length() > 0) eBody.setText(cu.body);
                    toast("已从 cURL 填入地址和请求头");
                } else if (t.indexOf("http") >= 0) {
                    String u = Curl.parse(t).url;
                    if (u.length() > 0) {
                        eUrl.setText(u);
                        toast("已填入地址");
                    } else {
                        eUrl.setText(t.trim());
                        toast("已填入首行内容");
                    }
                } else {
                    eHdr.setText(t.trim());
                    toast("当作请求头填入");
                }
            }
        });
        Fx.press(paste);
        quickRow.addView(paste, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView help = Ui.tv(this, "怎么找地址 ›", 12.5f, cText2, true);
        help.setGravity(Gravity.CENTER);
        help.setBackground(Ui.bg(Theme.fillSoft(), 10));
        help.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        help.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                syncHelp();
            }
        });
        Fx.press(help);
        LinearLayout.LayoutParams hlp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = Ui.dp(10);
        quickRow.addView(help, hlp);
        box.addView(quickRow, qlp);

        TextView clear = Ui.tv(this, "清除已保存的地址、请求头和请求体", 12f, cDanger, false);
        clear.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(12);
        clp.bottomMargin = Ui.dp(2);
        clear.setLayoutParams(clp);
        clear.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Fx.haptic(v);
                eUrl.setText("");
                eHdr.setText("");
                eBody.setText("");
                keepHdr[0] = false;
                keepBody[0] = false;
                toast("点「仅保存」生效");
            }
        });
        Fx.press(clear);
        box.addView(clear);

        final BottomSheet bs = BottomSheet.create(this, "手动配置数据接口",
                "支持直接粘贴浏览器 Copy as cURL 或自定义 JSON 地址", true, true);
        box.setPadding(0, 0, 0, 0);
        bs.body.addView(box);
        bs.addButton(this, "仅保存", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                saveSync(eUrl.getText().toString(),
                        headerForSave(eHdr.getText().toString(), keepHdr[0], S.syncHeader),
                        bodyForSave(eBody.getText().toString(), keepBody[0], S.syncBody));
                bs.dismiss();
                toast("已保存");
                showTab(tab);
            }
        });
        bs.addButton(this, "保存并更新", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                saveSync(eUrl.getText().toString(),
                        headerForSave(eHdr.getText().toString(), keepHdr[0], S.syncHeader),
                        bodyForSave(eBody.getText().toString(), keepBody[0], S.syncBody));
                bs.dismiss();
                if (S.syncUrl.length() == 0) {
                    toast("已清空");
                    showTab(tab);
                } else {
                    syncNow(false);
                }
            }
        });
        bs.show();
    }

    /** 请求头留空 = 保持原值（界面本来就故意不回显已存的凭据） */
    private static String headerForSave(String typed, boolean keep, String old) {
        String t = typed == null ? "" : typed.trim();
        if (t.length() == 0) return keep ? (old == null ? "" : old) : "";
        return t;
    }

    /** 请求体同理：留空 = 保持原值，只有点过「清除」才会真删 */
    private static String bodyForSave(String typed, boolean keep, String old) {
        String t = typed == null ? "" : typed.trim();
        if (t.length() == 0) return keep ? (old == null ? "" : old) : "";
        return t;
    }

    private void saveSync(String url, String hdr, String body) {
        String base = S.eduBase.length() > 0 ? S.eduBase : DEFAULT_EDU;
        // 用户手填的地址也过一遍：少了域名的话，这里就补上，别等到请求时才失败
        S.syncUrl = Store.fixUrl(url == null ? "" : url.trim(), base);
        String h = hdr == null ? "" : hdr.trim();
        S.syncHeader = Store.fixReferer(h, base);
        S.syncBody = body == null ? "" : body.trim();
        S.save();
    }

    private void syncHelp() {
        String msg = "课表数据不在企业微信里，它在你们学校的教务系统。\n\n"
                + "在电脑浏览器里：\n"
                + "1. 打开教务系统并登录\n"
                + "2. 按 F12 → Network（网络）→ 筛 Fetch/XHR\n"
                + "3. 刷新课表页\n"
                + "4. 逐个点请求，在 Response 里找能看到课程名的那个\n"
                + "5. 右键 → Copy → Copy as cURL，从里面取出地址和 Cookie\n\n"
                + "把这些填到上一页，点「保存并更新」就能拉进来。\n"
                + "Cookie 会过期，过期后重新抓一次即可。";
        BottomSheet.info(this, "怎么找数据地址", msg, "知道了");
    }

    /** 拉取并覆盖课表；silent=true 时不弹框（打开 App 自动更新用，只弹个结果提示） */
    private void syncNow(final boolean silent) {
        if (S.syncUrl.length() == 0) {
            if (!silent) syncDialog();
            return;
        }
        if (syncing) {
            if (!silent) toast("正在更新，请稍候…");
            return;
        }
        // 每次请求前兜一道：地址没有域名的话，先补好再发，别等报错
        repairSyncUrl();
        syncing = true;
        final BottomSheet busy = silent ? null : busyDialog("正在获取课表…");
        if (silent) hSub.setText("正在更新课表…");
        Net.Cb cb = new Net.Cb() {
            public void ok(String body) {
                syncing = false;
                netRetried = false;
                dismiss(busy);
                try {
                    ArrayList<Store.Course> list = KcbJson.parse(body, S.totalWeeks);
                    S.courses.clear();
                    S.courses.addAll(list);
                    S.demo = false;
                    S.fitSections();
                    S.lastSync = System.currentTimeMillis();
                    S.lastSyncCount = list.size();
                    S.save();
                    viewWeek = S.weekOf(new Date());
                    toast(list.size() > 0 ? "课表已更新 · " + list.size() + " 门课" : "已更新，暂未取到课程");
                    showTab(tab);
                } catch (Exception e) {
                    failSync(e.getMessage(), silent);
                }
            }

            public void err(String msg) {
                syncing = false;
                dismiss(busy);
                failSync(msg, silent);
            }
        };
        boolean post = S.syncBody.length() > 0 || "POST".equalsIgnoreCase(S.syncMethod);
        if (post) {
            Net.post(S.syncUrl, S.syncHeader, S.syncBody, cb);
        } else {
            Net.get(S.syncUrl, S.syncHeader, cb);
        }
    }

    /**
     * 同步失败的处理。教务系统的 Cookie 通常几十分钟就过期，所以「失败」九成是登录态没了。
     * 存过学号密码的，这里直接静默重登一次；成功了用户根本不会看到失败提示。
     */
    private void failSync(final String msg, final boolean silent) {
        S.lastSyncError = Privacy.redact(msg == null ? "未知原因" : msg);
        if (canAutoLogin()) {
            if (!silent) toast("登录态过期了，正在自动登录…");
            autoLoginAndApply(silent, msg);
            return;
        }
        // 纯网络问题（解析不到域名、连不上）先自动重试一次：
        // 刚连上 WiFi / 刚从电梯里出来时，头一次请求失败第二次就好，很常见
        if (!netRetried && isNetTrouble(msg)) {
            netRetried = true;
            if (hSub != null) hSub.setText("网络不通，4 秒后自动重试…");
            toast("网络不通，正在重试…");
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    Net.resetRoute();
                    syncNow(silent);
                }
            }, 4000);
            return;
        }
        if (!silent) {
            showFailDialog(msg);
            return;
        }
        // 静默模式：登录过期时，每次运行只引导一次，别一直弹
        if (looksExpired(msg) && !expiredPrompted) {
            expiredPrompted = true;
            showTab(tab);
            showExpiredPrompt(msg);
            return;
        }
        if (isNetTrouble(msg)) {
            // 网络类的失败不要只闪一句 toast——用户根本来不及看清
            showTab(tab);
            showNetDialog(msg);
            return;
        }
        toast("课表更新失败：" + brief(S.lastSyncError, 40));
        showTab(tab);
    }

    /** 是不是「这台手机这会儿连不上」这一类错误（和登录态无关） */
    private static boolean isNetTrouble(String msg) {
        if (msg == null) return false;
        return msg.indexOf("域名解析") >= 0 || msg.indexOf("解析不到") >= 0
                || msg.indexOf("超时") >= 0 || msg.indexOf("连不上") >= 0
                || msg.indexOf("UnknownHost") >= 0 || msg.indexOf("Connect") >= 0
                || msg.indexOf("网络") >= 0;
    }

    /** 网络类失败的说明框：把排查步骤写清楚，别让用户干瞪眼 */
    private void showNetDialog(String msg) {
        BottomSheet.confirm(this, "课表没能更新：网络不通",
                "App 已经试过手机自带域名解析与加密 DNS（阿里 dns.alidns.com / 腾讯 doh.pub），均未连通，通常是当前网络环境问题。\n\n"
                        + "建议按顺序排查：\n"
                        + "1. 将系统「私人 DNS」改为「自动」\n"
                        + "2. 切换 WiFi 与手机移动数据\n"
                        + "3. 校园网 / 公共 WiFi 请先在浏览器完成认证\n"
                        + "4. 暂时关闭 VPN 或代理后重试\n\n"
                        + "原因：" + brief(msg, 120),
                "知道了", "再试一次", false, new Runnable() {
                    public void run() {
                        netRetried = false;
                        Net.resetRoute();
                        syncNow(false);
                    }
                });
    }

    private void showFailDialog(String msg) {
        boolean expired = looksExpired(msg);
        final BottomSheet bs = BottomSheet.create(this,
                expired ? "登录已过期" : "课表更新失败",
                expired ? "教务登录态通常几小时到几天会失效" : "同步课表时遇到异常",
                true, true);
        String bodyTxt = (expired
                ? "开启「自动登录」后，每次打开会自动使用本机加密保存的学号密码重新登录，不用再反复手动登录。\n\n"
                : "")
                + "原因：" + (msg == null ? "未知原因" : msg);
        TextView tv = Ui.tv(this, bodyTxt, 13.5f, cText2, false);
        tv.setLineSpacing(Ui.dp(4), 1f);
        tv.setBackground(Ui.bg(Theme.fillSoft(), 14));
        tv.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        bs.body.addView(tv, Ui.full());

        bs.addButton(this, "重新登录一次", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                if (S.eduBase.length() == 0) {
                    schoolDialog();
                } else {
                    startSchool(S.eduBase, eduXnmNow(), S.eduXqm);
                }
            }
        });
        bs.addButton(this, "开启自动登录", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                autoLoginDialog();
            }
        });
        bs.show();
    }

    private void showExpiredPrompt(String msg) {
        BottomSheet.confirm(this, "登录已过期，未能自动更新",
                "教务登录态通常几小时到几天就会过期。\n\n"
                        + "填一次学号密码开启「自动登录」，以后每次打开都会自动重新登录再同步课表（密码由本机 Keystore 芯片级加密保存）。\n\n"
                        + "原因：" + brief(msg, 80),
                "稍后", "开启自动登录", false, new Runnable() {
                    public void run() { autoLoginDialog(); }
                });
    }

    /** 敏感输入框：不让自动填充服务（含第三方密码管理器）保存或回填 */
    private static void noAutofill(View v) {
        try {
            if (v != null && Build.VERSION.SDK_INT >= 26) {
                v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 学号打码（实现在 Privacy，和导出/诊断用同一套规则） */
    private static String maskAccount(String a) {
        return Privacy.maskAccount(a);
    }

    /** 防截屏：挡住系统截图、录屏和最近任务预览 */
    private void applySecureScreen() {
        try {
            if (S.secureScreen) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 把一串错误压成一句话 */
    private static String brief(String s, int max) {
        if (s == null) return "";
        String t = s.replace("\n", " ").trim();
        if (t.length() > max) t = t.substring(0, max) + "…";
        return t;
    }

    /** 判断是不是「登录态没了」这一类错误 */
    private static boolean looksExpired(String msg) {
        if (msg == null) return false;
        String m = msg.toLowerCase();
        return m.indexOf("登录") >= 0 || m.indexOf("跳转") >= 0 || m.indexOf("cookie") >= 0
                || m.indexOf("网页") >= 0 || m.indexOf("login") >= 0;
    }

    private boolean canAutoLogin() {
        if (!S.autoLogin || S.account.length() == 0) return false;
        if (SecureStore.get(this, "edu_pwd").length() == 0) return false;
        // 密码错时别每开一次就试一次，容易被学校锁号
        return System.currentTimeMillis() - S.lastAutoLogin > 5L * 60L * 1000L;
    }

    /** 静默重登教务，成功后直接用拿到的课表覆盖本地 */
    private void autoLoginAndApply(final boolean silent, final String failMsg) {
        if (autoLogging) return;
        if (autoLogin != null) {
            autoLogin.cancel();
            autoLogin = null;
        }
        autoLogging = true;
        S.lastAutoLogin = System.currentTimeMillis();
        S.save();
        if (hSub != null) hSub.setText("正在自动登录教务…");
        autoLogin = new AutoLogin(this, webHost, new AutoLogin.Cb() {
            public void ok(String kb, String cookie) {
                autoLogging = false;
                autoLogin = null;
                try {
                    ArrayList<Store.Course> list = KcbJson.parse(kb, S.totalWeeks);
                    if (list.isEmpty()) throw new Exception("登录成功但没解析到课程");
                    S.courses.clear();
                    S.courses.addAll(list);
                    S.demo = false;
                    S.fitSections();
                    S.lastSync = System.currentTimeMillis();
                    S.lastSyncCount = list.size();
                    S.lastSyncError = "";
                    if (cookie != null && cookie.length() > 0) {
                        StringBuilder h = new StringBuilder("Cookie: ").append(cookie);
                        if (S.syncUrl.indexOf("/kbcx/") >= 0) {
                            h.append("\nReferer: ")
                                    .append(S.syncUrl.substring(0, S.syncUrl.indexOf("/kbcx/")))
                                    .append("/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151");
                            h.append("\nContent-Type: application/x-www-form-urlencoded");
                        }
                        S.syncHeader = h.toString();
                    }
                    S.save();
                    viewWeek = S.weekOf(new Date());
                    toast("已自动登录，课表更新 " + list.size() + " 门课");
                    showTab(tab);
                } catch (Exception e) {
                    autoLoginFailed("自动登录成功，但课表解析失败：" + e.getMessage(), silent, failMsg);
                }
            }

            public void fail(String msg) {
                autoLogging = false;
                autoLogin = null;
                autoLoginFailed(msg, silent, failMsg);
            }
        });
        autoLogin.start(eduBaseForLogin(), S.account,
                SecureStore.get(this, "edu_pwd"), eduXnmNow(), S.eduXqm);
    }

    private void autoLoginFailed(String msg, boolean silent, String original) {
        S.lastSyncError = Privacy.redact(msg == null ? original : msg);
        if (silent) {
            toast("自动登录没成功：" + brief(msg, 40));
            showTab(tab);
            return;
        }
        final BottomSheet bs = BottomSheet.create(this, "自动登录失败",
                "请检查学号密码，或手动打开网页登录一次", true, true);
        TextView tv = Ui.tv(this, (msg == null ? "未知原因" : msg)
                + "\n\n可以修改学号密码重试，或点「重新登录一次」在网页里手动登录。",
                13.5f, cText2, false);
        tv.setLineSpacing(Ui.dp(4), 1f);
        tv.setBackground(Ui.bg(Theme.fillSoft(), 14));
        tv.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        bs.body.addView(tv, Ui.full());
        bs.addButton(this, "重新登录一次", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                startSchool(eduBaseForLogin(), eduXnmNow(), S.eduXqm);
            }
        });
        bs.addButton(this, "改学号密码", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                autoLoginDialog();
            }
        });
        bs.show();
    }

    /** 登录要用的教务根地址：优先 eduBase，没有就从数据地址/导入地址推 */
    private String eduBaseForLogin() {
        if (S.eduBase.length() > 0) return S.eduBase;
        if (S.importUrl.length() > 0) return S.importUrl;
        if (S.syncUrl.length() > 0) return S.syncUrl;
        return DEFAULT_EDU;
    }

    private int eduXnmNow() {
        return S.eduXnm > 0 ? S.eduXnm : AutoLogin.guessXnm();
    }

    /* ---------------- 自动登录设置 ---------------- */

    private void autoLoginDialog() {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(2));
        box.addView(smallLabel("学号"));
        final EditText u = field(S.account, InputType.TYPE_CLASS_TEXT);
        u.setHint("例如 2023001234");
        u.setSingleLine(true);
        box.addView(u);
        box.addView(smallLabel("密码"));
        final EditText p = field("", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        p.setHint(SecureStore.get(this, "edu_pwd").length() > 0 ? "已保存，不改就留空" : "教务系统密码");
        p.setSingleLine(true);
        // 密码框不进无障碍节点树：开了读屏或某些辅助 App 时也读不到这里的内容
        p.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        noAutofill(p);
        noAutofill(u);
        box.addView(p);
        box.addView(noteText("密码用本机 Android Keystore 的 AES-256 密钥加密后保存，密钥不出芯片、"
                + "拷到别的手机也解不开；只用来登录学校教务系统，卸载 App 即删除。\n"
                + "登录态通常几小时到几天就过期，开启后每次打开都会自动重新登录再取课表。"));

        final BottomSheet bs = BottomSheet.create(this, "学号 + 密码（自动重登）",
                "本机 Keystore AES-256 芯片加密保存，密钥不可导出", true, true);
        box.setPadding(0, 0, 0, 0);
        bs.body.addView(box);
        if (S.autoLogin || SecureStore.has(this, "edu_pwd")) {
            bs.addButton(this, "关闭自动登录", false, true, new View.OnClickListener() {
                public void onClick(View v) {
                    S.autoLogin = false;
                    SecureStore.clear(MainActivity.this, "edu_pwd");
                    S.save();
                    bs.dismiss();
                    toast("已关闭并删除保存的密码");
                    showTab(tab);
                }
            });
        } else {
            bs.addButton(this, "取消", false, false, new View.OnClickListener() {
                public void onClick(View v) { bs.dismiss(); }
            });
        }
        bs.addButton(this, "保存并登录", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String acc = u.getText().toString().trim();
                String pwd = p.getText().toString();
                if (acc.length() == 0) {
                    toast("学号没填");
                    return;
                }
                if (pwd.length() == 0 && SecureStore.get(MainActivity.this, "edu_pwd").length() == 0) {
                    toast("密码没填");
                    return;
                }
                S.account = acc;
                if (pwd.length() > 0) SecureStore.put(MainActivity.this, "edu_pwd", pwd);
                S.autoLogin = true;
                S.lastAutoLogin = 0L;
                S.save();
                bs.dismiss();
                toast("正在验证登录…");
                autoLoginAndApply(false, null);
            }
        });
        bs.show();
    }

    /* ---------------- 应用自身更新 ---------------- */

    private void updateUrlDialog() {
        final BottomSheet bs = BottomSheet.create(this, "更新源设置",
                "支持填 GitHub 仓库或自定义 HTTPS version.json 地址，留空恢复默认源", false, true);
        final EditText e = field(S.updateUrl, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setHint(Updater.DEFAULT_UPDATE_SOURCE);
        e.setSingleLine(true);
        bs.body.addView(e);
        bs.body.addView(noteText("默认源：" + Updater.DEFAULT_UPDATE_SOURCE + "（内置国内多线路免代理加速）"));
        bs.addButton(this, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "保存", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                String val = e.getText().toString().trim();
                S.updateUrl = val.length() == 0 ? Updater.DEFAULT_UPDATE_URL : val;
                S.save();
                bs.dismiss();
                toast("已保存更新源");
                showTab(tab);
            }
        });
        bs.show();
    }

    /** 网络自检：分别问系统 DNS 和公共 DNS，把卡在哪一步直接摊给用户看 */
    private void netCheck() {
        final String edu = Privacy.hostOf(S.syncUrl.length() > 0 ? S.syncUrl : S.eduBase);
        final String up = Privacy.hostOf(Updater.primaryCheckUrl(S.updateUrl));
        final BottomSheet busy = busyDialog("正在自检…");
        new Thread(new Runnable() {
            public void run() {
                final String text = NetDiagnostics.dnsReport(edu, up);
                runOnUiThread(new Runnable() {
                    public void run() {
                        dismiss(busy);
                        BottomSheet.confirm(MainActivity.this, "网络自检", text,
                                "关闭", "再试一次更新", false, new Runnable() {
                                    public void run() {
                                        netRetried = false;
                                        Net.resetRoute();
                                        syncNow(false);
                                    }
                                });
                    }
                });
            }
        }, "kcb-check").start();
    }

    private void checkUpdate() {
        if (S.updateUrl.length() == 0) {
            S.updateUrl = Updater.DEFAULT_UPDATE_URL;
            S.save();
        }
        final BottomSheet busy = busyDialog("正在检查新版本…");
        Updater.checkAsync(S.updateUrl, new Updater.CheckCb() {
            public void ok(Updater.Info info) {
                dismiss(busy);
                try {
                    final int cur = Updater.currentCode(MainActivity.this);
                    final String curName = Updater.currentName(MainActivity.this);
                    if (Updater.isNewerVersion(info.name, info.code, curName, cur)) {
                        showUpdate(info, cur, false);
                    } else {
                        String remoteDesc = (info.name.length() > 0 ? "v" + info.name : "")
                                + (info.code > 0 ? (info.name.length() > 0 ? "（build " + info.code + "）" : "build " + info.code) : "");
                        alert("已是最新版本", "当前 v" + curName + "（build " + cur + "），"
                                + "线上最新为 " + remoteDesc + "。");
                    }
                } catch (Exception e) {
                    alert("检查失败", e.getMessage());
                }
            }

            public void err(String msg) {
                dismiss(busy);
                alert("检查失败", msg);
            }
        });
    }

    private void showUpdate(final Updater.Info info, int cur, final boolean auto) {
        String latestLabel = (info.name.length() > 0 ? "v" + info.name : "")
                + (info.code > 0 ? (info.name.length() > 0 ? "（build " + info.code + "）" : "build " + info.code) : "");
        final BottomSheet bs = BottomSheet.create(this,
                auto ? "发现新版本 " + latestLabel : "新版本 " + latestLabel,
                "当前版本 v" + Updater.currentName(this) + "（build " + cur + "）",
                true, true);

        if (info.note != null && info.note.length() > 0) {
            TextView tvNote = Ui.tv(this, info.note, 13.5f, cText2, false);
            tvNote.setLineSpacing(Ui.dp(4), 1f);
            tvNote.setBackground(Ui.bg(Theme.fillSoft(), 14));
            tvNote.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
            bs.body.addView(tvNote);
        }

        bs.addButton(this, "以后再说", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                if (!auto) return;
                S.skipUpdateCode = Updater.skipTokenFor(info);
                S.skipUpdateAt = System.currentTimeMillis();
                S.save();
            }
        });
        bs.addButton(this, "下载并安装", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                startDownload(info);
            }
        });
        bs.show();
    }

    private void startDownload(final Updater.Info info) {
        // 明文下载等于把安装包交给网络上的任何人，签名校验只是最后一道，这一刀先砍掉
        if (!Updater.isHttps(info.url)) {
            alert("更新地址不安全", "这个更新包的下载地址不是 HTTPS：\n" + info.url
                    + "\n\n明文传输时，途中的任何人都能替换安装包。为安全起见已拒绝下载。\n\n"
                    + "请把更新地址改成 https 开头的，或直接卸载后装新版。");
            return;
        }
        if (!Updater.canInstall(this)) {
            BottomSheet.confirm(this, "需要允许安装应用",
                    "首次在 App 内更新，需要给「轻课表」打开「安装未知应用」权限，否则系统不会让你安装。",
                    "取消", "去设置", false, new Runnable() {
                        public void run() { Updater.openInstallSetting(MainActivity.this); }
                    });
            return;
        }
        final ScheduleDialogs.DownloadDialog pd =
                ScheduleDialogs.showDownloadProgress(this, info.name);

        Updater.downloadAsync(this, info,
                new Updater.DownloadProgress() {
                    public void on(long done, long total) {
                        pd.update(done, total);
                    }
                },
                new Updater.DownloadCb() {
                    public void ok(java.io.File f) {
                        pd.dismissSafe();
                        // 过一道签名与包名校验：不是同一把私钥签的包一律不装
                        String bad = Updater.verifyApk(MainActivity.this, f);
                        if (bad != null) {
                            f.delete();
                            alert("安装包校验未通过", bad + "\n\n文件已删除，没有安装。");
                            return;
                        }
                        if (!Updater.install(MainActivity.this, f)) {
                            alert("安装失败", "系统没有响应该安装请求，可在文件管理器里手动安装：" + f.getAbsolutePath());
                        }
                    }

                    public void err(String msg) {
                        pd.dismissSafe();
                        alert("下载失败", msg);
                    }
                });
    }

    private void dataDialog() {
        final String json = S.exportJson();
        final BottomSheet bs = BottomSheet.create(this, "导出 / 导入数据",
                "复制下方 JSON 完整备份，换机时粘贴回来即可一键恢复", true, true);
        final EditText e = field(json, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setTextSize(10.5f);
        e.setMinLines(6);
        e.setMaxLines(10);
        bs.body.addView(e);
        bs.addButton(this, "粘贴导入", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                importJson(e.getText().toString());
            }
        });
        bs.addButton(this, "复制备份", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                copy(json);
                bs.dismiss();
            }
        });
        bs.show();
    }

    private String clip() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData.Item it = cm.getPrimaryClip().getItemAt(0);
            CharSequence t = it == null ? null : it.coerceToText(this);
            return t == null ? "" : t.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void copy(String s) {
        try {
            ClipData cd = ClipData.newPlainText("kcb", s);
            // 标成敏感内容：Android 13+ 的剪贴板预览不再显示原文，
            // 系统也会拦住后台应用自动读取。粘贴照旧，只是别人看不到。
            if (Build.VERSION.SDK_INT >= 24) {
                android.os.PersistableBundle b = new android.os.PersistableBundle();
                b.putBoolean("android.content.extra.IS_SENSITIVE", true);
                cd.getDescription().setExtras(b);
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(cd);
            toast("已复制");
        } catch (Exception e) {
            toast("复制失败");
        }
    }

    private void importJson(String raw) {
        try {
            String txt = raw.trim();
            // 备份里带回来的主题档位与强调色（老备份没有这两个字段，-1 表示别动当前设置）
            int themeMode = -1;
            int accentIndex = -1;
            try {
                JSONObject meta = new JSONObject(txt);
                themeMode = meta.optInt("themeMode", -1);
                accentIndex = meta.optInt("accentIndex", -1);
            } catch (Exception ignore) {
                /* 不是对象或格式不对，就当没带 */
            }
            getSharedPreferences("kcb", MODE_PRIVATE).edit().putString("data", txt).apply();
            S.load();
            S.save();
            boolean themeChanged = false;
            if (themeMode >= Theme.MODE_SYSTEM && themeMode <= Theme.MODE_DARK
                    && themeMode != Theme.mode()) {
                Theme.setMode(this, themeMode);
                themeChanged = true;
            }
            if (accentIndex >= 0 && accentIndex < Theme.ACCENT_NAMES.length
                    && accentIndex != Theme.accentIndex()) {
                Theme.setAccent(this, accentIndex);
                themeChanged = true;
            }
            String extra = "";
            if (themeChanged) {
                reloadColors();
                applyWindowTheme();
                setContentView(buildShell());
                applySecureScreen();
                Store.refreshSideEffectsAsync(this);
                extra = "，外观主题已跟着恢复";
            }
            toast("已导入 " + S.courses.size() + " 门课" + extra);
            showTab(tab);
        } catch (Exception e) {
            toast("导入失败：" + e.getMessage());
        }
    }

    /** 设置页「已保存的凭据」那一行显示什么——只报类型，不报内容 */
    private String secretHint() {
        boolean pwd = SecureStore.has(this, "edu_pwd");
        boolean ck = S.syncHeader.length() > 0;
        boolean acc = S.account.length() > 0;
        if (!pwd && !ck && !acc) return "无 · 点这里查看";
        StringBuilder b = new StringBuilder();
        if (pwd) b.append("密码");
        if (acc) b.append(b.length() > 0 ? " + 学号" : "学号");
        if (ck) b.append(b.length() > 0 ? " + 会话 Cookie" : "会话 Cookie");
        return b + "（已加密）";
    }

    private void confirmClearLogin() {
        BottomSheet.confirm(this, "清除已保存的登录信息？",
                "会删掉：教务密码、学号、会话 Cookie 和网页登录痕迹。\n\n"
                        + "课表、作息和设置不受影响。删掉之后「自动登录」要重新填一次密码。",
                "取消", "确认清除", true, new Runnable() {
                    public void run() {
                        SecureStore.clear(MainActivity.this, "edu_pwd");
                        SecureStore.clear(MainActivity.this, Store.SK_HEADER);
                        SecureStore.clear(MainActivity.this, Store.SK_ACCOUNT);
                        S.account = "";
                        S.syncHeader = "";
                        S.autoLogin = false;
                        S.lastSyncError = "";
                        S.save();
                        Privacy.clearWebData();
                        toast("已清除登录信息");
                        showTab(tab);
                    }
                });
    }

    /**
     * 清空全部数据：光点「确定」太容易误触，要求手打「清除」两个字。
     * 保留点「取消」的退路，输入不对就只提示、不关窗、不删任何东西。
     */
    private void confirmWipe() {
        final BottomSheet bs = BottomSheet.create(this, "清除全部本地数据？",
                "课表、作息、设置与已保存凭据会全部清空且无法撤销", false, true);
        final EditText input = field("", InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        input.setHint("请输入「清除」两个字确认");
        bs.body.addView(input);

        bs.addButton(this, "取消", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "全部清除", true, true, new View.OnClickListener() {
            public void onClick(View v) {
                if (!"清除".equals(input.getText().toString().trim())) {
                    toast("要输入「清除」两个字才会删");
                    return;
                }
                bs.dismiss();
                S.wipeAll();
                toast("已清除");
                recreate();
            }
        });
        bs.show();
    }

    private void privacyDialog() {
        PrivacyDialogs.showPrivacyPolicy(this);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
