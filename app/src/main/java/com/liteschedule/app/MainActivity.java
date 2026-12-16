package com.liteschedule.app;

import android.app.Activity;
import android.app.AlertDialog;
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
    private TextView hWeek, hDate, hSub;
    private final ImageView[] navIcon = new ImageView[3];
    private final TextView[] navLabel = new TextView[3];
    /** 底栏选中指示条：只在当前页显示 */
    private final View[] navInd = new View[3];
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
    /** 设置页进子页 / 返回的方向：+1 推进（子页从右边来）/ -1 返回（首页从左边来）/ 0 不滑 */
    private int settingsSlideDir = 0;
    /** 每换一屏 +1：滑动结束回调靠它判断「自己这一轮是否已经被更新的换页顶掉」 */
    private int pageSerial = 0;
    /** 「正在上课」红点的呼吸动画，页面重建时先停掉，别让旧 View 一直跑 */
    private android.animation.ObjectAnimator breatheAnim;
    /** 红点本身：切后台时停动画，回前台再接着呼吸 */
    private View breatheDot;
    private int tab = 0;
    /** 设置页当前在哪一屏：默认停在入口列表 */
    private SettingsPage settingsPage = SettingsPage.HOME;
    /** 「诊断与高级」是否展开 */
    private boolean syncAdvOpen = false;
    /** 「外观微调」是否展开 */
    private boolean cardLookOpen = false;
    /** 设置页上一次的滚动位置：改字号、展开折叠都是整页重建，不记住就会弹回顶部 */
    private int settingsScrollY = 0;
    /** 这个滚动位置属于哪一屏（换屏时不还原，避免串位） */
    private SettingsPage settingsScrollPage = null;
    /** 头部的「＋」只在看课表时有意义，设置页要藏起来 */
    private TextView btnPlus;
    /** 头部的「分享」图标按钮，只在周课表页出现 */
    private View btnShare;
    /** 今日页「现在该显示什么」的指纹：周 / 日 / 分钟变了才重绘，不变就不动 */
    private String todayKey = "";
    private final Handler tick = new Handler(Looper.getMainLooper());
    private final Runnable tickRun = new Runnable() {
        public void run() {
            refreshTodayIfStale();
            tick.postDelayed(this, 30000L);
        }
    };
    private int viewWeek = 1;
    /** 今日页当前查看的星期（0 = 今天，1..7 = 本周指定星期） */
    private int todayPickDow = 0;
    /** 课程管理是否展开全部 */
    private boolean showAllCourses = false;

    /** 课程管理默认只露这几门，剩下的折叠起来 */
    private static final int COURSE_PREVIEW = 5;
    /** 课程到这么多门才给搜索框 */
    private static final int COURSE_SEARCH_MIN = 10;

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
        showTab(0);
        // 打开 App 顺手把桌面卡片刷到最新（没放过卡片时这里什么也不做）
        WidgetProvider.refresh(this);
        ReminderReceiver.schedule(this, S);
        autoSyncOnOpen();
        autoCheckUpdate();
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
        tick.removeCallbacks(tickRun);
        tick.postDelayed(tickRun, 30000L);
        // 页面没重建的话，把「正在上课」红点的呼吸接着跑起来（后台期间是停着的）
        if (breatheDot != null && breatheAnim == null && tab == 0) {
            breatheAnim = Fx.breathe(breatheDot);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // 只有「浅色 ↔ 深色」真的变了才重搭界面；
        // 只是转屏 / 弹出键盘的话，别把用户当前的页面和滚动位置拆掉重来。
        boolean wasDark = Theme.dark();
        Theme.init(this);
        if (Theme.dark() == wasDark) return;
        reloadColors();
        applyWindowTheme();
        setContentView(buildShell());
        showTab(tab);
        applySecureScreen();
        WidgetProvider.refresh(this);      // 系统换肤后，桌面卡片的底图也要换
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
    }

    /** 设置页里切主题色：存下来 → 全壳重建 → 停在同一子页 */
    private void applyAccent(int idx) {
        if (Theme.accentIndex() == idx) return;
        View cur = body == null ? null : body.getChildAt(0);
        if (cur instanceof ScrollView) settingsScrollY = ((ScrollView) cur).getScrollY();
        Theme.setAccent(this, idx);
        reloadColors();
        applyWindowTheme();
        setContentView(buildShell());
        showTab(2);
        applySecureScreen();
        toast("已切换主题色：" + Theme.ACCENT_NAMES[Theme.accentIndex()]);
    }

    /** 设置页里切主题：存下来 → 换肤 → 整壳重建 → 停在同一子页 */
    private void applyThemeMode(int m) {
        if (Theme.mode() == m) return;
        // 记下当前滚动位置，重建后还在原处，不会跳回顶部
        View cur = body == null ? null : body.getChildAt(0);
        if (cur instanceof ScrollView) settingsScrollY = ((ScrollView) cur).getScrollY();
        Theme.setMode(this, m);
        reloadColors();
        applyWindowTheme();
        setContentView(buildShell());
        showTab(2);
        applySecureScreen();
        WidgetProvider.refresh(this);      // 桌面卡片也是浅色底图，跟着换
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

        final LinearLayout hd = Ui.row(this);
        hd.setPadding(Ui.dp(18), Ui.dp(14), Ui.dp(14), Ui.dp(10));

        LinearLayout hl = Ui.col(this);
        // 头部三行一律锁死高度 + 单行省略，点进子页整页不会挪。
        hWeek = Ui.tv(this, "", 11.5f, cAccent, true);
        hDate = Ui.tv(this, "", 22f, cText, true);
        hSub = Ui.tv(this, "", 12f, cText3, false);
        for (TextView t : new TextView[]{hWeek, hDate, hSub}) {
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        }
        hl.addView(hWeek, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(17)));
        hl.addView(spacer(4));
        hl.addView(hDate, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(29)));
        hl.addView(spacer(2));
        hl.addView(hSub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(17)));
        hd.addView(hl, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView plus = Ui.tv(this, "+", 22f, cText, false);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.bg(cCard, 12, 1, cLine));
        plus.setElevation(Ui.dp(1));
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { editCourse(null); }
        });
        Fx.press(plus);
        hd.addView(plus, Ui.lp(Ui.dp(38), Ui.dp(38)));
        btnPlus = plus;

        ImageView share = new ImageView(this);
        share.setImageResource(R.drawable.ic_share);
        share.setColorFilter(cText);
        share.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        share.setBackground(Ui.bg(cCard, 12, 1, cLine));
        share.setElevation(Ui.dp(1));
        share.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { shareWeek(); }
        });
        Fx.press(share);
        LinearLayout.LayoutParams shlp = Ui.lp(Ui.dp(38), Ui.dp(38));
        shlp.leftMargin = Ui.dp(8);
        hd.addView(share, shlp);
        btnShare = share;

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

        // 悬浮圆角胶囊底栏（Floating Pill Dock）
        final FrameLayout dockWrap = new FrameLayout(this);
        dockWrap.setClipToPadding(false);
        dockWrap.setPadding(Ui.dp(24), Ui.dp(6), Ui.dp(24), Ui.dp(14));

        LinearLayout nav = Ui.row(this);
        nav.setBackground(Ui.bg(cCard, 28, 1, Theme.c("#14000000", "#22FFFFFF")));
        nav.setElevation(Ui.dp(8));
        Ui.shadow(nav, 28);
        nav.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));

        String[] names = {"今日", "周课表", "设置"};
        int[] icons = {R.drawable.ic_today, R.drawable.ic_week, R.drawable.ic_more};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout it = Ui.row(this);
            it.setGravity(Gravity.CENTER);
            it.setPadding(Ui.dp(8), Ui.dp(10), Ui.dp(8), Ui.dp(10));
            navInd[i] = it;

            ImageView ic = new ImageView(this);
            ic.setImageResource(icons[i]);
            ic.setColorFilter(cText3);
            it.addView(ic, Ui.lp(Ui.dp(19), Ui.dp(19)));

            TextView lb = Ui.tv(this, names[i], 12.5f, cText3, false);
            LinearLayout.LayoutParams llp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.leftMargin = Ui.dp(6);
            it.addView(lb, llp);

            it.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (idx == 2 && tab == 2 && settingsPage != SettingsPage.HOME) {
                        settingsSlideDir = -1;
                    }
                    if (idx == 2) settingsPage = SettingsPage.HOME;
                    showTab(idx);
                }
            });
            Fx.press(it);
            nav.addView(it, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navIcon[i] = ic;
            navLabel[i] = lb;
        }
        dockWrap.addView(nav, new FrameLayout.LayoutParams(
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
                dockWrap.setPadding(Ui.dp(24), Ui.dp(6), Ui.dp(24), Ui.dp(12) + bottomInset);
                return insets;
            }
        });
        return outer;
    }

    @Override
    public void onBackPressed() {
        if (tab == 2 && settingsPage != SettingsPage.HOME) {
            openSettings(SettingsPage.HOME);
            return;
        }
        super.onBackPressed();
    }

    private View spacer(int h) {
        return Ui.space(this, h);
    }

    private void showTab(int t) {
        // 设置页的展开 / 加减字号都是「整页重建」，先记下滚动位置，
        // 重建完再贴回去，否则每点一次「−」页面就弹回顶部。
        if (tab == 2 && body.getChildCount() > 0) {
            View cur = body.getChildAt(0);
            if (cur instanceof ScrollView) {
                settingsScrollY = cur.getScrollY();
                settingsScrollPage = settingsPage;
            }
        }
        boolean tabChanged = (tab != t);
        // 冷启动第一屏也放入场：否则一进来就是摆好的静态页，看起来像刚刷新。
        // 30 秒对时、对齐分钟那类重绘 tabChanged=false、firstPaint 也早就是 false，不会放。
        animIn = tabChanged || firstPaint;
        firstPaint = false;
        // 旧页面的呼吸动画要先停，否则被移掉的 View 还挂着一个无限循环的动画器
        if (breatheAnim != null) {
            breatheAnim.cancel();
            breatheAnim = null;
        }
        breatheDot = null;
        tab = t;
        for (int i = 0; i < 3; i++) {
            boolean on = (i == t);
            int c = on ? cAccent : cText3;
            int from = Fx.navFrom(navLabel[i]);
            navIcon[i].setColorFilter(c);
            navLabel[i].setTextColor(c);
            navLabel[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT,
                    on ? Typeface.BOLD : Typeface.NORMAL);
            navInd[i].setBackground(on ? Ui.bg(Theme.accentSoft(), 22) : null);
            if (tabChanged) {
                Fx.navTint(navIcon[i], navLabel[i], from, c);
            }
        }
        if (btnPlus != null) btnPlus.setVisibility(t == 2 ? View.GONE : View.VISIBLE);
        if (btnShare != null) btnShare.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        if (t != 2) {
            hWeek.setPadding(0, 0, 0, 0);
            hWeek.setOnClickListener(null);
            hDate.setOnClickListener(null);
        }

        // 整屏推拉只剩「设置进子页 / 返回」一种。
        // 翻周不再推整页：头部和翻周条必须原地不动，只让课表网格换（见 buildWeek）。
        int slide = 0;
        if (t == 2 && settingsSlideDir != 0) slide = settingsSlideDir;
        gridSwapDir = (t == 1) ? weekSlideDir : 0;
        if (t != 1) lastGrid = null;
        weekSlideDir = 0;
        settingsSlideDir = 0;
        final boolean cross = slide != 0 && body.getChildCount() > 0;
        // 翻周：把上一张网格从旧页里摘出来，等会儿和新网格叠在一起做短距离交叉
        if (gridSwapDir != 0 && lastGrid != null && lastGrid.getParent() != null) {
            ((ViewGroup) lastGrid.getParent()).removeView(lastGrid);
            gridOld = lastGrid;
        } else {
            gridOld = null;
        }
        // 连点底栏时上一轮动画可能还没收尾，body 里会叠着不止一页。
        // 只留最底下那一页当「旧页」参与过渡，其余的先摘掉，别让它们叠着一起滑。
        while (body.getChildCount() > 1) body.removeViewAt(body.getChildCount() - 1);
        final View old = body.getChildCount() > 0 ? body.getChildAt(0) : null;
        // 换页但不是横向推拉（底栏切今日 ↔ 周课表 ↔ 设置首页）：旧页淡出、新页同时淡入，
        // 两段动画叠在一起，中间没有「旧页先没、新页才来」的空档。
        final boolean fadeSwap = !cross && tabChanged && old != null;
        if (!cross && !fadeSwap) body.removeAllViews();

        final View v;
        if (t == 0) v = buildToday();
        else if (t == 1) v = buildWeek();
        else v = buildSettings();
        body.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 只有还是原来那一屏才还原滚动；换屏（进子页 / 回列表）一律从头看。
        if (t == 2 && settingsScrollPage == settingsPage) keepScroll(v, settingsScrollY);

        // 入场动画只给「真的换了一页」放；同一页内的重绘（对时、改字号、展开折叠）
        // 画面本来就该原地不动，加动画只会显得晃。
        final int serial = ++pageSerial;
        if (cross) {
            float w = body.getWidth();
            if (w <= 0f) w = getResources().getDisplayMetrics().widthPixels;
            Fx.cross(old, v, slide, w, new Runnable() {
                public void run() {
                    // 滑到一半又换页了：新一轮 showTab 自己会清，这一轮别去动别人的 View
                    if (serial != pageSerial) return;
                    for (int i = body.getChildCount() - 1; i >= 0; i--) {
                        if (body.getChildAt(i) != v) body.removeViewAt(i);
                    }
                }
            });
        } else {
            if (fadeSwap) {
                final View out = old;
                Fx.fadeOut(out, new Runnable() {
                    public void run() {
                        if (serial != pageSerial) return;
                        if (out.getParent() == body) body.removeView(out);
                    }
                });
            }
            // 透明度整页只做这一次（开一层硬件层），页内任何东西都不再单独动
            if (animIn) Fx.fadeIn(v, 0L);
        }
        animIn = false;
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

    /** 今日页「现在该显示什么」：周 / 日 / 分钟，任一变了就得重绘 */
    private String todayKeyOf() {
        Date now = new Date();
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        return S.weekOf(now) + "/" + Store.dayIndex(now) + "/"
                + (nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE));
    }

    /** 只在今日页生效：时间往前走了就重算一次，滚动位置保持不动 */
    private void refreshTodayIfStale() {
        if (S == null || tab != 0 || isFinishing()) return;
        if (todayKeyOf().equals(todayKey)) return;
        int y = 0;
        if (body.getChildCount() > 0) {
            View cur = body.getChildAt(0);
            if (cur instanceof ScrollView) y = cur.getScrollY();
        }
        showTab(0);
        if (body.getChildCount() > 0) keepScroll(body.getChildAt(0), y);
    }

    /* ================= 今日 ================= */

    private View buildToday() {
        Date now = new Date();
        todayKey = todayKeyOf();
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        int w = S.weekOf(now);
        int realDow = Store.dayIndex(now);
        final int showDow = (todayPickDow >= 1 && todayPickDow <= 7) ? todayPickDow : realDow;
        final boolean isRealToday = (showDow == realDow);
        int nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);

        Calendar showCal = (Calendar) nc.clone();
        showCal.add(Calendar.DAY_OF_MONTH, showDow - realDow);

        if (!S.inTerm(w)) {
            hWeek.setText("假期中 · " + S.activeProfileName + " ▾");
            hSub.setText("第 1 周从 " + S.termStart + " 开始");
        } else {
            hWeek.setText("第 " + w + " 周 · " + S.activeProfileName + " ▾");
            hSub.setText("本学期第 " + w + " / " + S.totalWeeks + " 周"
                    + (isRealToday ? "" : " · 查看周" + Store.DAY_SHORT[showDow - 1]));
        }
        hWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        todayPickDow = 0;
                        showTab(0);
                    }
                });
            }
        });
        hDate.setText("周" + Store.DAY_SHORT[showDow - 1] + " · "
                + (showCal.get(Calendar.MONTH) + 1) + " 月 " + showCal.get(Calendar.DAY_OF_MONTH) + " 日");

        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(16), Ui.dp(4), Ui.dp(16), Ui.dp(96));

        /* --- 7 天快捷日期条 --- */
        LinearLayout stripBar = Ui.row(this);
        stripBar.setBackground(Ui.bg(cCard, 18, 1, Theme.c("#0D000000", "#1CFFFFFF")));
        stripBar.setElevation(Ui.dp(1));
        stripBar.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        for (int d = 1; d <= 7; d++) {
            final int dayNum = d;
            Calendar dc = (Calendar) nc.clone();
            dc.add(Calendar.DAY_OF_MONTH, d - realDow);
            boolean sel = (d == showDow);
            boolean isTodayCell = (d == realDow);
            boolean hasCls = S.inTerm(w) && !S.coursesOn(d, w).isEmpty();

            LinearLayout cell = Ui.col(this);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, Ui.dp(7), 0, Ui.dp(7));
            if (sel) {
                cell.setBackground(Ui.bg(cAccent, 13));
            } else if (isTodayCell) {
                cell.setBackground(Ui.bg(Theme.accentSoft(), 13));
            }
            TextView tvDay = Ui.tv(this, Store.DAY_SHORT[d - 1], 10.5f,
                    sel ? Theme.accentOn() : (isTodayCell ? cAccent : cText3), isTodayCell || sel);
            tvDay.setGravity(Gravity.CENTER);
            cell.addView(tvDay);

            TextView tvNum = Ui.tv(this, String.valueOf(dc.get(Calendar.DAY_OF_MONTH)), 14f,
                    sel ? Theme.accentOn() : (isTodayCell ? cAccent : cText), true);
            tvNum.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(2);
            cell.addView(tvNum, nlp);

            View dot = new View(this);
            dot.setBackground(Ui.bg(sel ? Theme.accentOn() : cAccent, 2));
            dot.setVisibility(hasCls ? View.VISIBLE : View.INVISIBLE);
            LinearLayout.LayoutParams dotLp = Ui.lp(Ui.dp(4), Ui.dp(4));
            dotLp.topMargin = Ui.dp(3);
            cell.addView(dot, dotLp);

            cell.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    todayPickDow = (dayNum == realDow) ? 0 : dayNum;
                    showTab(0);
                }
            });
            Fx.press(cell);
            stripBar.addView(cell, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams sblp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.bottomMargin = Ui.dp(12);
        col.addView(stripBar, sblp);

        ArrayList<Store.Course> list = S.inTerm(w) ? S.coursesOn(showDow, w) : new ArrayList<Store.Course>();
        String overrideRule = S.inTerm(w) ? S.overrideOn(showDow, w) : null;

        Store.Course live = null, next = null;
        if (isRealToday) {
            for (int i = 0; i < list.size(); i++) {
                Store.Course c = list.get(i);
                int s = S.startMin(c), e = S.endMin(c);
                if (live == null && nowMin >= s && nowMin < e) live = c;
                if (next == null && nowMin < s) next = c;
            }
        }
        Store.NextUp nu = isRealToday ? S.nextUp(now) : null;

        /* --- 主卡片 --- */
        String accent = "#8A9099";
        if (isRealToday) {
            if (live != null) accent = live.color;
            else if (next != null) accent = next.color;
            else if (nu != null) accent = "#3B6FE0";
        } else if (!list.isEmpty()) {
            accent = list.get(0).color;
        }

        LinearLayout hero = Ui.row(this);
        hero.setBackground(new CardDrawable(cCard, Theme.course(Color.parseColor(accent)), 26, 0, true));
        hero.setElevation(Ui.dp(3));
        Ui.shadow(hero, 26);
        LinearLayout hc = Ui.col(this);
        hc.setPadding(Ui.dp(20), Ui.dp(18), Ui.dp(18), Ui.dp(18));
        hero.addView(hc, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Store.Course heroCourse = null;
        if (!S.inTerm(w)) {
            addPill(hc, "假期", "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
            addTitle(hc, "现在没有课");
            addMeta(hc, "不在学期范围内，去设置里调整第 1 周日期");
        } else if (!isRealToday) {
            String dayTag = (showDow == realDow + 1) ? "明天" : Store.DAY_NAME[showDow - 1];
            if (overrideRule != null) dayTag = dayTag + " · " + Store.overrideLabel(overrideRule);
            addPill(hc, dayTag, "#EAF0FD", "#2C5FCE", "#1C2A44", "#7FA6FF");
            if (list.isEmpty()) {
                addTitle(hc, "全天无课");
                addMeta(hc, "这天可以自由安排");
            } else {
                heroCourse = list.get(0);
                addTitle(hc, "共 " + list.size() + " 门课");
                addMeta(hc, "第一节  " + S.timeText(heroCourse) + "  " + heroCourse.name);
            }
            TextView backToday = Ui.tv(this, "回到今天 ›", 12f, cAccent, true);
            LinearLayout.LayoutParams btlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            btlp.topMargin = Ui.dp(10);
            backToday.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { todayPickDow = 0; showTab(0); }
            });
            hc.addView(backToday, btlp);
        } else if (live != null) {
            heroCourse = live;
            int s = S.startMin(live), e = S.endMin(live);
            int pct = (int) Math.round((nowMin - s) * 100.0 / Math.max(1, e - s));
            pct = Math.max(0, Math.min(100, pct));
            addLivePill(hc, "正在上课 · 还剩 " + Store.human(e - nowMin));
            addTitle(hc, live.name);
            addMeta(hc, metaOf(live));
            BarView bv = new BarView(this);
            LinearLayout.LayoutParams blp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(13));
            blp.topMargin = Ui.dp(16);
            hc.addView(bv, blp);
            int lc = Theme.course(Color.parseColor(live.color));
            if (animIn) {
                bv.set(0f, lc);
                Fx.bar(bv, pct / 100f, lc);
            } else {
                bv.set(pct / 100f, lc);
            }
            LinearLayout hrow = Ui.rowFull(this);
            TextView h = Ui.tv(this, "已上 " + pct + "%", 12f, cText3, false);
            hrow.addView(h, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView h2 = Ui.tv(this, clockOf(live, 1) + " 下课", 12f, cText3, false);
            hrow.addView(h2);
            LinearLayout.LayoutParams hlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = Ui.dp(8);
            hc.addView(hrow, hlp);
        } else if (next != null) {
            heroCourse = next;
            addPill(hc, "还有 " + Store.human(S.startMin(next) - nowMin) + " 上课", "#EAF0FD", "#2C5FCE", "#1C2A44", "#7FA6FF");
            addTitle(hc, next.name);
            addMeta(hc, metaOf(next));
        } else if (!list.isEmpty()) {
            heroCourse = nu != null ? nu.course : null;
            addPill(hc, "今天的课已结束", "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
            addTitle(hc, "可以休息了");
            addMeta(hc, "今天共 " + list.size() + " 节");
            addNextLine(hc, nu);
        } else {
            heroCourse = nu != null ? nu.course : null;
            String freeTag = overrideRule != null ? Store.overrideLabel(overrideRule) : "今天没课";
            addPill(hc, freeTag, "#F0F2F5", "#8A9099", "#2A2E35", "#9AA0A8");
            addTitle(hc, "全天自由");
            if (nu == null) addMeta(hc, "好好安排时间");
            addNextLine(hc, nu);
        }
        final Store.Course tapHero = heroCourse;
        if (tapHero != null) {
            hero.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { courseDetail(tapHero); }
            });
            Fx.press(hero);
        }
        col.addView(hero, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        /* --- 示例提示 --- */
        if (S.demo) {
            LinearLayout strip = Ui.row(this);
            strip.setBackground(Ui.bg(Theme.c("#FFF7E8", "#2E2712"), 14, 1,
                    Theme.c("#F5E3BF", "#4A3D1C")));
            strip.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
            LinearLayout sc = Ui.col(this);
            TextView t1 = Ui.tv(this, "这些是示例课程", 11.5f, Theme.c("#6E5314", "#F0C674"), true);
            TextView t2 = Ui.tv(this, "点右上角或下方可直接导入自己的课表", 11f,
                    Theme.c("#8A6A1F", "#C9A24A"), false);
            sc.addView(t1);
            sc.addView(spacer(2));
            sc.addView(t2);
            strip.addView(sc, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView clr = Ui.tv(this, "清空", 11f, Theme.c("#4A3708", "#2A2103"), true);
            clr.setBackground(Ui.bg(Theme.c("#F0C674", "#D9A845"), 8));
            clr.setPadding(Ui.dp(10), Ui.dp(6), Ui.dp(10), Ui.dp(6));
            clr.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    S.courses.clear();
                    S.demo = false;
                    S.save();
                    showTab(0);
                }
            });
            strip.addView(clr);
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(12);
            col.addView(strip, slp);
        }

        /* --- 课程时间轴 --- */
        LinearLayout sec = Ui.row(this);
        String secTitle = isRealToday ? "今日课程" : (Store.DAY_NAME[showDow - 1] + "课程");
        TextView st = Ui.tv(this, secTitle, 14f, Theme.c("#3A4048", "#DDE1E7"), true);
        TextView cnt = Ui.tv(this, list.isEmpty() ? "" : ("  " + list.size() + " 节"), 12f, cText3, false);
        sec.addView(st);
        sec.addView(cnt);
        View secLine = new View(this);
        secLine.setBackgroundColor(cLine);
        LinearLayout.LayoutParams sllp = Ui.lp(0, Math.max(1, Ui.dp(1)), 1f);
        sllp.leftMargin = Ui.dp(10);
        sec.addView(secLine, sllp);
        LinearLayout.LayoutParams seclp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seclp.topMargin = Ui.dp(20);
        seclp.bottomMargin = Ui.dp(11);
        col.addView(sec, seclp);

        if (list.isEmpty()) {
            LinearLayout e = Ui.colFull(this);
            e.setBackground(Ui.bg(cCard, 18, 1, Theme.c("#0D000000", "#1CFFFFFF")));
            e.setElevation(Ui.dp(1));
            e.setPadding(Ui.dp(20), Ui.dp(24), Ui.dp(20), Ui.dp(24));
            TextView t1 = Ui.tv(this, S.inTerm(w) ? (isRealToday ? "今天没有课" : "这天没有课") : "假期中", 15.5f, cText, true);
            t1.setGravity(Gravity.CENTER);
            TextView t2 = Ui.tv(this, S.inTerm(w)
                    ? (S.courses.isEmpty() ? "还没有课程，从教务导入或手动添加一门" : "好好休息，或滑到其他日期查看")
                    : "把「第 1 周周一」改成本学期真实开学日", 12.5f, cText3, false);
            t2.setGravity(Gravity.CENTER);
            t2.setLineSpacing(Ui.dp(3), 1f);
            e.addView(t1);
            LinearLayout.LayoutParams t2lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            t2lp.topMargin = Ui.dp(6);
            e.addView(t2, t2lp);

            if (S.courses.isEmpty()) {
                LinearLayout actions = Ui.rowFull(this);
                LinearLayout.LayoutParams alp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                alp.topMargin = Ui.dp(16);
                TextView btnImp = Ui.tv(this, "从教务导入", 13f, Theme.accentOn(), true);
                btnImp.setGravity(Gravity.CENTER);
                btnImp.setBackground(Ui.bg(cAccent, 12));
                btnImp.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
                btnImp.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { schoolDialog(); }
                });
                Fx.press(btnImp);
                actions.addView(btnImp, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView btnAdd = Ui.tv(this, "+ 手动添加", 13f, cText, true);
                btnAdd.setGravity(Gravity.CENTER);
                btnAdd.setBackground(Ui.bg(Theme.fillSoft(), 12));
                btnAdd.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
                btnAdd.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { editCourseAt(showDow, 1); }
                });
                Fx.press(btnAdd);
                LinearLayout.LayoutParams addLp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                addLp.leftMargin = Ui.dp(10);
                actions.addView(btnAdd, addLp);
                e.addView(actions, alp);
            }
            col.addView(e);
        } else {
            int effectiveNow = isRealToday ? nowMin : (showDow < realDow ? 9999 : -1);
            for (int i = 0; i < list.size(); i++) {
                col.addView(todayItem(list.get(i), effectiveNow, i == 0, i == list.size() - 1), itemLp());
            }
        }

        sv.addView(col);
        return sv;
    }

    private LinearLayout.LayoutParams itemLp() {
        LinearLayout.LayoutParams p = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = Ui.dp(9);
        return p;
    }

    private String metaOf(Store.Course c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Store.periodText(c)).append("  ").append(S.timeText(c));
        if (c.room != null && c.room.length() > 0) sb.append("  ·  ").append(c.room);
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

    /** 「正在上课」胶囊：前面带一颗会呼吸的红点，其余和普通胶囊一样 */
    private void addLivePill(LinearLayout parent, String text) {
        LinearLayout p = Ui.row(this);
        int red = Theme.c("#D33A3A", "#FF8A8A");
        // 和普通胶囊同一套：没有底色，只有一圈红色细描边
        p.setBackground(Ui.bg(0x00000000, 9, 1f, Theme.soften(red, Theme.PILL_LINE_ALPHA)));
        p.setPadding(Ui.dp(11), Ui.dp(5), Ui.dp(13), Ui.dp(5));
        View dot = new View(this);
        dot.setBackground(Ui.bg(red, 4));
        LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(7), Ui.dp(7));
        dlp.rightMargin = Ui.dp(6);
        p.addView(dot, dlp);
        p.addView(Ui.tv(this, text, 11.5f, red, true));
        parent.addView(p, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        breatheDot = dot;
        breatheAnim = Fx.breathe(dot);
    }

    private void addTitle(LinearLayout parent, String text) {
        TextView t = Ui.tv(this, text, 24f, cText, true);
        t.setLineSpacing(Ui.dp(2), 1f);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(12);
        parent.addView(t, lp);
    }

    private void addMeta(LinearLayout parent, String text) {
        TextView m = Ui.tv(this, text, 13f, cText2, false);
        m.setLineSpacing(Ui.dp(4), 1f);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(7);
        parent.addView(m, lp);
    }

    private void addNextLine(LinearLayout parent, Store.NextUp nu) {
        if (nu == null) return;
        View div = new View(this);
        div.setBackgroundColor(Theme.fill());
        LinearLayout.LayoutParams dlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
        dlp.topMargin = Ui.dp(14);
        parent.addView(div, dlp);

        String when = nu.offsetDays == 0 ? "今天" : (nu.offsetDays == 1 ? "明天" : Store.DAY_NAME[nu.course.day - 1]);
        String s = "下节课   " + when + " " + S.ps[nu.course.from - 1] + "   " + nu.course.name
                + (nu.course.room != null && nu.course.room.length() > 0 ? "   " + nu.course.room : "");
        TextView t = Ui.tv(this, s, 12.5f, cText2, false);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(12);
        parent.addView(t, lp);
    }

    private View todayItem(final Store.Course c, int nowMin, boolean isFirst, boolean isLast) {
        int s = S.startMin(c), e = S.endMin(c);
        boolean ended = nowMin >= e;
        boolean live = nowMin >= s && nowMin < e;
        int cc = ended ? Theme.c("#9AA0A8", "#6E747C") : Theme.course(Color.parseColor(c.color));
        int nameColor = ended ? Theme.c("#8A9099", "#6E747C") : cText;
        int metaColor = ended ? Theme.c("#A8AEB8", "#5E646C") : cText2;

        // 外层：左侧垂直时间轴 + 右侧圆角课程卡片
        LinearLayout wrap = Ui.row(this);
        wrap.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout rail = Ui.col(this);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        View topLine = new View(this);
        topLine.setBackgroundColor(isFirst ? Color.TRANSPARENT : cLine);
        rail.addView(topLine, Ui.lp(Ui.dp(1.5f), Ui.dp(22)));

        View node = new View(this);
        int nodeSize = live ? Ui.dp(11) : Ui.dp(9);
        if (live) {
            node.setBackground(Ui.bg(cDanger, 6, 2, Theme.soften(cDanger, 0.35f)));
        } else if (ended) {
            node.setBackground(Ui.bg(Theme.c("#C5CBD3", "#4B525C"), 5));
        } else {
            node.setBackground(Ui.bg(cCard, 5, 2, cc));
        }
        rail.addView(node, Ui.lp(nodeSize, nodeSize));

        View botLine = new View(this);
        botLine.setBackgroundColor(isLast ? Color.TRANSPARENT : cLine);
        rail.addView(botLine, Ui.lp(Ui.dp(1.5f), Ui.dp(22)));

        LinearLayout.LayoutParams railLp = Ui.lp(Ui.dp(18), ViewGroup.LayoutParams.WRAP_CONTENT);
        railLp.rightMargin = Ui.dp(8);
        wrap.addView(rail, railLp);

        LinearLayout item = Ui.row(this);
        if (ended) {
            item.setBackground(Ui.bg(Theme.fillSoft(), 18, 1, Theme.line()));
            item.setElevation(0f);
        } else {
            item.setBackground(Ui.bg(cCard, 18, 1, live ? Theme.soften(cDanger, 0.35f) : Theme.c("#0D000000", "#1CFFFFFF")));
            item.setElevation(Ui.dp(2));
            Ui.shadow(item, 18);
        }
        item.setPadding(Ui.dp(12), Ui.dp(12), Ui.dp(14), Ui.dp(12));

        // 左侧时间块：课程色浅底 + 课程色字
        LinearLayout tc = Ui.col(this);
        tc.setGravity(Gravity.CENTER_HORIZONTAL);
        tc.setBackground(Ui.bg(ended ? Theme.fill() : Theme.soften(cc, 0.13f), 13));
        tc.setPadding(0, Ui.dp(9), 0, Ui.dp(9));
        TextView st = Ui.tv(this, c.from == c.to ? String.valueOf(c.from) : (c.from + "-" + c.to),
                15f, cc, true);
        st.setGravity(Gravity.CENTER);
        TextView pt = Ui.tv(this, clockOf(c, 0), 10.5f, cc, false);
        pt.setGravity(Gravity.CENTER);
        pt.setAlpha(0.78f);
        tc.addView(st);
        LinearLayout.LayoutParams ptlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ptlp.topMargin = Ui.dp(2);
        tc.addView(pt, ptlp);
        LinearLayout.LayoutParams tclp = Ui.lp(Ui.dp(58), ViewGroup.LayoutParams.WRAP_CONTENT);
        tclp.rightMargin = Ui.dp(12);
        item.addView(tc, tclp);

        LinearLayout cc2 = Ui.col(this);
        LinearLayout nameRow = Ui.rowFull(this);
        TextView nm = Ui.tv(this, c.name, 15.5f, nameColor, true);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (ended) {
            nm.setPaintFlags(nm.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        nameRow.addView(nm, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (live) {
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

        StringBuilder sb = new StringBuilder();
        if (c.room != null && c.room.length() > 0) sb.append(c.room);
        if (c.teacher != null && c.teacher.length() > 0) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(c.teacher);
        }
        if (sb.length() > 0) sb.append("  ·  ");
        sb.append(S.timeText(c));
        TextView meta = Ui.tv(this, sb.toString(), 12.5f, metaColor, false);
        LinearLayout.LayoutParams mlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(5);
        cc2.addView(meta, mlp);
        item.addView(cc2, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        item.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { courseDetail(c); }
        });
        Fx.press(item);
        wrap.addView(item, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return wrap;
    }

    /* ================= 周课表 ================= */

    private View buildWeek() {
        int cur = S.weekOf(new Date());
        hWeek.setText("周课表 · " + S.activeProfileName + " ▾");
        hWeek.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        showTab(1);
                    }
                });
            }
        });
        hDate.setText(viewWeek == cur ? "第 " + viewWeek + " 周 · 本周" : "第 " + viewWeek + " 周");
        hDate.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickWeek(); }
        });
        Store.Plan curPlan = S.planToday();
        hSub.setText("共 " + S.totalWeeks + " 周 · "
                + (curPlan == null ? "默认作息" : curPlan.nameOr()) + " · 左右滑翻周 / 点空白加课");

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(16), Ui.dp(2), Ui.dp(16), Ui.dp(88));

        // 翻周条用 FrameLayout：「第 N 周」按整条栏的水平中线**绝对居中**，
        // 左右两侧的按钮只是浮在它上面。用 LinearLayout + weight 的话，
        // 中间那块的可用宽度是「总宽 − 左34 − 右(44+34)」，中心本身就偏左 22dp，
        // 「本周」在不在都居中不到正中间。
        FrameLayout bar = new FrameLayout(this);
        bar.setBackground(Ui.bg(cCard, 14));
        bar.setElevation(Ui.dp(1));
        bar.setPadding(Ui.dp(10), Ui.dp(8), Ui.dp(10), Ui.dp(8));

        // 中间标签铺满整行：文字居中，空白处也能点开周次网格。
        // 它先加、按钮后加，所以按钮盖在上面、点击优先。
        TextView lbl = Ui.tv(this, "第 " + viewWeek + " 周  ▾", 14f, cText, true);
        lbl.setGravity(Gravity.CENTER);
        lbl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickWeek(); }
        });
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(34));
        llp.gravity = Gravity.CENTER_VERTICAL;
        bar.addView(lbl, llp);

        TextView prev = navBtn("‹", false);
        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (viewWeek > 1) { viewWeek--; weekSlideDir = -1; showTab(1); }
            }
        });
        Fx.press(prev);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(Ui.dp(34), Ui.dp(34));
        plp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        bar.addView(prev, plp);

        // 「本周」不在当前周时只是 INVISIBLE，位置恒定，不会让中间那行字动。
        FrameLayout backWrap = new FrameLayout(this);
        TextView back = Ui.tv(this, "本周", 12.5f, cAccent, true);
        back.setGravity(Gravity.CENTER);
        backWrap.addView(back, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (viewWeek == cur) {
            backWrap.setVisibility(View.INVISIBLE);
        } else {
            backWrap.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    // 跳回本周：从哪边滑取决于原来在本周的哪一侧
                    weekSlideDir = S.weekOf(new Date()) > viewWeek ? 1 : -1;
                    viewWeek = S.weekOf(new Date());
                    showTab(1);
                }
            });
            Fx.press(backWrap);
        }

        TextView nxt = navBtn("›", false);
        nxt.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (viewWeek < S.totalWeeks) { viewWeek++; weekSlideDir = 1; showTab(1); }
            }
        });
        Fx.press(nxt);

        // 「本周」和「›」拼成一组贴右边，整组宽度变化也只在右边缘，不影响中间
        LinearLayout rightGroup = Ui.row(this);
        rightGroup.addView(backWrap, Ui.lp(Ui.dp(44), Ui.dp(34)));
        rightGroup.addView(nxt, Ui.lp(Ui.dp(34), Ui.dp(34)));
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34));
        rlp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        bar.addView(rightGroup, rlp);

        col.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 课表网格单独放在一个 FrameLayout 里：翻周时头部和翻周条原地不动，
        // 只有这个容器里的新旧网格做短距离交叉（滑 12% 屏宽 + 淡入淡出）。
        // 以前是整页推拉，连翻周条一起带走，两张整屏各开一层硬件层，位移还是整屏宽，
        // 看着像整屏被推走而不是「换了一周」。
        final WeekView wv = new WeekView(this);
        wv.bind(S, viewWeek, new WeekView.OnCourseClick() {
            public void onClick(Store.Course c) { courseDetail(c); }
        });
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
        final FrameLayout grid = new FrameLayout(this);
        LinearLayout.LayoutParams glp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        glp.topMargin = Ui.dp(12);
        col.addView(grid, glp);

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
            float w = getResources().getDisplayMetrics().widthPixels * 0.12f;
            Fx.swap(oldGrid, wv, dir, w, 260L, new Runnable() {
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
        final int cols = 6;

        final BottomSheet bs = BottomSheet.create(this, "跳到第几周",
                "当前本周为第 " + cur + " 周，共 " + total + " 周", true, true);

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
            TextView t = Ui.tv(this, String.valueOf(i), 14f,
                    sel ? Theme.accentOn() : (i == cur ? cAccent : cText), sel || i == cur);
            t.setGravity(Gravity.CENTER);
            t.setBackground(Ui.bg(sel ? cAccent : (i == cur ? Theme.accentSoft() : Theme.fillSoft()), 12));
            LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(44), 1f);
            lp.setMargins(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    viewWeek = wk;
                    bs.dismiss();
                    showTab(1);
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
                lp.setMargins(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
                row.addView(pad, lp);
            }
        }
        bs.addButton(this, "回到本周", false, false, new View.OnClickListener() {
            public void onClick(View v) {
                viewWeek = Math.max(1, Math.min(total, cur));
                bs.dismiss();
                showTab(1);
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
            cv.drawText("共 " + S.totalWeeks + " 周", w - Ui.dp(16), titleH - Ui.dp(14), tp);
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

    /* ================= 设置 ================= */

    /* ================= 设置（首页入口 + 子页） ================= */

    private enum SettingsPage {
        HOME("设置", ""),
        COURSES("课程与作息", "学期、课程和上课时间"),
        SYNC("教务与自动更新", "导入课表、同步和登录"),
        DISPLAY("显示与桌面卡片", "周课表字号、格子大小、卡片样式"),
        DATA("数据与隐私", "备份还原、防截屏、清除数据"),
        ABOUT("关于与更新", "版本号、检查更新");

        final String title;
        final String summary;

        SettingsPage(String title, String summary) {
            this.title = title;
            this.summary = summary;
        }
    }

    private View buildSettings() {
        boolean home = settingsPage == SettingsPage.HOME;
        applySettingsHeader(home);

        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout col = Ui.col(this);
        // 顶部内边距首页 / 子页必须一样，否则点进去整页会往上蹿 4dp
        col.setPadding(Ui.dp(16), Ui.dp(8), Ui.dp(16), Ui.dp(96));

        if (home) {
            SettingsPage[] order = {SettingsPage.COURSES, SettingsPage.SYNC,
                    SettingsPage.DISPLAY, SettingsPage.DATA, SettingsPage.ABOUT};
            LinearLayout menu = cardBox();
            for (int i = 0; i < order.length; i++) {
                if (i > 0) menu.addView(sep());
                menu.addView(settingsMenuRow(order[i]));
            }
            col.addView(menu);

            TextView foot = Ui.tv(this, "轻课表 · 零依赖纯原生 · 数据保存在本机", 11f, Theme.c("#B0B6BE", "#6E747C"), false);
            foot.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams flp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = Ui.dp(18);
            col.addView(foot, flp);
        } else {
            switch (settingsPage) {
                case COURSES: addCourseSettings(col); break;
                case SYNC: addSyncSettings(col); break;
                case DISPLAY: addDisplaySettings(col); break;
                case DATA: addDataSettings(col); break;
                case ABOUT: addAboutSettings(col); break;
                default: break;
            }
        }
        sv.addView(col);
        return sv;
    }

    /**
     * 顶部标题：子页把「‹ 设置」做进小标题（可点返回），正文就不用再占一行返回行，
     * 第一屏多出约 30dp 给真正的设置项。
     */
    private void applySettingsHeader(boolean home) {
        // 两态的布局完全一样，只换文字和点击——头部高度被锁死，点进子页整页不会挪。
        // 「‹ 设置」整行都能点返回，不再靠加内边距去撑点击区。
        if (home) {
            hWeek.setText("设置");
            hWeek.setOnClickListener(null);
        } else {
            hWeek.setText("‹ 设置");
            hWeek.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { openSettings(SettingsPage.HOME); }
            });
        }
        hDate.setText(home ? "全部设置" : settingsPage.title);
        hSub.setText(home ? "数据存在本机，也可联网更新" : settingsPage.summary);
    }

    private void openSettings(SettingsPage p) {
        // 进子页：新页从右边推过来；回首页：首页从左边退回来。
        // 同一页内的重建（改字号、展开折叠）不会走到这里，所以不会误放动画。
        if (p != settingsPage) {
            settingsSlideDir = (p == SettingsPage.HOME) ? -1 : 1;
        }
        settingsPage = p;
        showTab(2);
    }

    /** 设置首页的一行入口：标题 + 只描述当前状态的一行小字 */
    private View settingsMenuRow(final SettingsPage page) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(13), Ui.dp(16), Ui.dp(13));
        LinearLayout labels = Ui.col(this);
        labels.addView(Ui.tv(this, page.title, 15f, Theme.c("#2A3038", "#E6E9EE"), true));
        String sub = settingsSummary(page);
        if (sub.length() > 0) {
            LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Ui.dp(3);
            labels.addView(Ui.tv(this, sub, 12.5f, cText3, false), slp);
        }
        r.addView(labels, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(Ui.tv(this, "›", 17f, Theme.c("#C4CAD2", "#5A6068"), false));
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openSettings(page); }
        });
        Fx.press(r);
        return r;
    }

    /** 首页每行的小字：只说有信息量的状态，不写固定宣传语 */
    private String settingsSummary(SettingsPage p) {
        if (p == SettingsPage.COURSES) {
            return S.totalWeeks + " 周 · " + S.courses.size() + " 门课 · " + S.planToday().nameOr();
        }
        if (p == SettingsPage.SYNC) {
            if (S.importUrl.length() == 0 && S.syncUrl.length() == 0) return "未连接教务";
            String t = S.autoSync ? "自动更新已开" : "自动更新已关";
            if (S.lastSync > 0) t = S.lastSyncText() + " · " + t;
            return t;
        }
        if (p == SettingsPage.DISPLAY) {
            return "课表 " + S.weekRowScale + "% · 卡片 " + S.widgetSize + "%";
        }
        if (p == SettingsPage.DATA) {
            return S.secureScreen ? "防截屏已开启" : "防截屏已关闭";
        }
        if (p == SettingsPage.ABOUT) {
            return "v" + Updater.currentName(this) + " · build " + Updater.currentCode(this);
        }
        return p.summary;
    }

    /** 折叠区展开 / 收起后把新状态存回字段 */
    private interface Fold {
        void on(boolean open);
    }

    /**
     * 折叠区标题行。内容放在 inner 里：open 时调用方把 inner 挂到本行下面，
     * 没 open 时不挂。点一下只在原地做高度动画（撑开 / 压回），
     * 以前是 showTab(tab) 整页重建，内容瞬间出现、整页还会闪一下。
     */
    private View foldRow(String label, boolean open, final LinearLayout inner, final Fold fold) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(13), Ui.dp(16), Ui.dp(13));
        r.addView(Ui.tv(this, label, 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView hint = Ui.tv(this, open ? "收起 ▴" : "展开 ▾", 12.5f, cText3, false);
        r.addView(hint);
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final ViewGroup parent = (ViewGroup) r.getParent();
                if (parent == null) return;
                boolean nowOpen = inner.getParent() == null;
                if (nowOpen) {
                    parent.addView(inner, parent.indexOfChild(r) + 1);
                    Fx.expand(inner);
                } else {
                    Fx.collapse(inner, new Runnable() {
                        public void run() {
                            if (inner.getParent() == parent) parent.removeView(inner);
                        }
                    });
                }
                Fx.swapText(hint, nowOpen ? "收起 ▴" : "展开 ▾");
                fold.on(nowOpen);
            }
        });
        Fx.press(r);
        return r;
    }

    /* ---------- 子页：课程与作息 ---------- */

    private void addCourseSettings(LinearLayout col) {
        col.addView(sectionTitle("学期"));
        LinearLayout c1 = cardBox();
        c1.addView(rowItem("第 1 周周一", S.termStart, false, new View.OnClickListener() {
            public void onClick(View v) { pickTermStart(); }
        }));
        c1.addView(sep());
        c1.addView(rowItem("学期总周数", S.totalWeeks + " 周", false, new View.OnClickListener() {
            public void onClick(View v) { pickTotalWeeks(); }
        }));
        c1.addView(sep());
        String profSub = S.profileCount() > 1
                ? (S.activeProfileName + " · 共 " + S.profileCount() + " 份")
                : S.activeProfileName;
        c1.addView(rowItem("切换课表", profSub, false, new View.OnClickListener() {
            public void onClick(View v) {
                ScheduleDialogs.showProfileManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() {
                        viewWeek = Math.max(1, Math.min(S.totalWeeks, S.weekOf(new Date())));
                        showTab(tab);
                    }
                });
            }
        }));
        c1.addView(sep());
        String ovSub = S.dayOverrides.isEmpty()
                ? "未设置"
                : ("已设 " + S.dayOverrides.size() + " 天");
        c1.addView(rowItem("调休 / 停课", ovSub, false, new View.OnClickListener() {
            public void onClick(View v) {
                ScheduleDialogs.showDayOverrideManager(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                    public void refresh() { showTab(tab); }
                });
            }
        }));
        c1.addView(sep());
        c1.addView(rowItem("课前提醒", ScheduleDialogs.reminderLabel(S.reminderMinutes), false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        ScheduleDialogs.showReminderPicker(MainActivity.this, S, new ScheduleDialogs.OnChanged() {
                            public void refresh() { showTab(tab); }
                        });
                    }
                }));
        col.addView(c1);

        col.addView(sectionTitle("课程 · " + S.courses.size() + " 门"));
        final LinearLayout c2 = cardBox();
        if (S.courses.size() >= COURSE_SEARCH_MIN) {
            // 课多了才给搜索框：少的时候反而是累赘
            col.addView(courseSearchRow(c2));
        }
        fillCourseList(c2, "");
        col.addView(c2);

        col.addView(sectionTitle("作息"));
        LinearLayout c5 = cardBox();
        Store.Plan cur = S.planToday();
        c5.addView(rowItem("作息方案",
                cur.nameOr() + " · " + cur.count() + " 节 · " + cur.rangeText(),
                true,
                new View.OnClickListener() {
                    public void onClick(View v) { planListDialog(); }
                }));
        col.addView(c5);
        col.addView(noteText("可以建多套作息按日期自动切换，点进去逐节改时间。"));
    }

    /** 课程搜索框：边打边筛，只重填列表容器，不重建整页（否则输入会丢焦点） */
    private View courseSearchRow(final LinearLayout box) {
        LinearLayout r = Ui.rowFull(this);
        r.setBackground(Ui.bg(cCard, 12));
        r.setPadding(Ui.dp(13), Ui.dp(2), Ui.dp(13), Ui.dp(2));
        EditText e = new EditText(this);
        e.setHint("课程 / 老师 / 教室，或首字母 gs");
        e.setSingleLine(true);
        e.setTextSize(14f);
        e.setBackground(null);
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) {
                box.removeAllViews();
                fillCourseList(box, s.toString());
                // 筛选结果整块淡入。逐条入场在打字时太晃，这里只做一次整块透明度。
                Fx.fadeIn(box, 0L);
            }
        });
        r.addView(e, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(10);
        r.setLayoutParams(lp);
        return r;
    }

    /** 把课程行填进容器；q 非空时按课程名 / 老师 / 教室过滤 */
    private void fillCourseList(LinearLayout box, String q) {
        String key = q == null ? "" : q.trim().toLowerCase();
        if (S.courses.isEmpty()) {
            box.addView(rowItem("还没有课程", "到「教务与自动更新」导入", false, null));
            box.addView(sep());
            box.addView(addCourseRow());
            return;
        }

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

        ArrayList<Store.Course> hit = new ArrayList<Store.Course>();
        for (int i = 0; i < sorted.size(); i++) {
            Store.Course c = sorted.get(i);
            if (key.length() == 0 || hit(c, key)) hit.add(c);
        }

        if (hit.isEmpty()) {
            box.addView(rowItem("没找到「" + q.trim() + "」", "换个关键词，或看看是不是还没导入", false, null));
            box.addView(sep());
            box.addView(addCourseRow());
            return;
        }

        // 搜索时不分页，全部平铺；没搜索时沿用「先露 5 门」
        int limit = (key.length() > 0 || showAllCourses)
                ? hit.size() : Math.min(COURSE_PREVIEW, hit.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) box.addView(sep());
            box.addView(courseRow(hit.get(i)));
        }
        if (key.length() == 0 && hit.size() > COURSE_PREVIEW) {
            box.addView(sep());
            box.addView(rowItem(showAllCourses
                            ? "收起（只看前 " + COURSE_PREVIEW + " 门）  ▴"
                            : "查看全部 " + hit.size() + " 门  ▾",
                    "", true, new View.OnClickListener() {
                        public void onClick(View v) {
                            showAllCourses = !showAllCourses;
                            showTab(tab);
                        }
                    }));
        }
        box.addView(sep());
        box.addView(addCourseRow());
    }

    private boolean hit(Store.Course c, String key) {
        if (lower(c.name).contains(key)
                || lower(c.teacher).contains(key)
                || lower(c.room).contains(key)) return true;
        // 只输拼音首字母也能找：gs → 高等数学。
        // 只在查询是纯字母时才算，汉字查询没必要（也不会命中）。
        if (key.matches("[a-z]+")) {
            return initials(c.name).contains(key)
                    || initials(c.teacher).contains(key);
        }
        return false;
    }

    /* ---------- 拼音首字母（不引第三方库：按 GB2312 区位码分档） ---------- */

    /** 一级汉字的区位码分档下界，对应下面 23 个首字母 */
    private static final int[] PY_SEC = {
            1601, 1637, 1833, 2078, 2274, 2302, 2433, 2594, 2787, 3106, 3212, 3472,
            3635, 3722, 3730, 3858, 4027, 4086, 4390, 4558, 4684, 4925, 5249, 5600};
    private static final char[] PY_LETTER = {
            'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'j', 'k', 'l', 'm',
            'n', 'o', 'p', 'q', 'r', 's', 't', 'w', 'x', 'y', 'z'};

    /** 取字符串的拼音首字母串；非汉字原样保留（字母统一小写） */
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

    /** 汉字的区位码（高 = 2463）；GBK 扩展区 / 编码不支持时返回 -1，调用方原样保留 */
    private static int gbCode(char ch) {
        try {
            // 用 GBK 而不是 GB2312：Android 上 GBK 一定有，一级汉字的字节与 GB2312 相同
            byte[] bs = String.valueOf(ch).getBytes("GBK");
            if (bs.length < 2) return -1;
            int hi = bs[0] & 0xFF, lo = bs[1] & 0xFF;
            // 一级汉字固定在 B0A1–F7FE，再往外是二级字 / 扩展区，不在这张表能覆盖的范围
            if (hi < 0xB0 || hi > 0xF7 || lo < 0xA1) return -1;
            return (hi - 0xA0) * 100 + (lo - 0xA0);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase();
    }

    private View addCourseRow() {
        return rowItem("+ 添加课程", "", true, new View.OnClickListener() {
            public void onClick(View v) { editCourse(null); }
        });
    }

    /* ---------- 子页：教务与自动更新 ---------- */

    private void addSyncSettings(LinearLayout col) {
        col.addView(sectionTitle("从教务更新"));
        LinearLayout c3 = cardBox();
        c3.addView(rowItem("从教务系统导入",
                S.importUrl.length() > 0 ? "已连接 · 可换学期或重新登录" : "登录一次，以后自动有课表",
                true,
                new View.OnClickListener() {
                    public void onClick(View v) { schoolDialog(); }
                }));
        c3.addView(sep());
        c3.addView(rowItem("立即更新课表",
                S.syncUrl.length() > 0 ? S.lastSyncText() : "先填数据地址",
                S.syncUrl.length() > 0,
                new View.OnClickListener() {
                    public void onClick(View v) { syncNow(false); }
                }));
        c3.addView(sep());
        final TextView[] autoVal = new TextView[1];
        c3.addView(rowItem("每次打开自动更新",
                S.autoSync ? "已开启 · 打开就拉最新" : "已关闭", false, new View.OnClickListener() {
            public void onClick(View v) {
                S.autoSync = !S.autoSync;
                S.save();
                // 开关只改这一行的字：旧字淡出、新字淡入上移，不再整页重建
                Fx.swapText(autoVal[0], rowVal(
                        S.autoSync ? "已开启 · 打开就拉最新" : "已关闭", false, true));
                if (S.autoSync) {
                    lastOpenSync = 0L;
                    autoSyncOnOpen();
                }
            }
        }, autoVal));
        col.addView(c3);

        col.addView(sectionTitle("自动登录"));
        LinearLayout c3b = cardBox();
        String accTip;
        if (S.autoLogin && S.account.length() > 0
                && SecureStore.get(this, "edu_pwd").length() > 0) {
            accTip = "已开启 · " + maskAccount(S.account);
        } else if (S.account.length() > 0) {
            accTip = "未完成 · 点这里补密码";
        } else {
            accTip = "未开启 · 登录过期会更新失败";
        }
        c3b.addView(rowItem("学号 + 密码", accTip, true,
                new View.OnClickListener() {
                    public void onClick(View v) { autoLoginDialog(); }
                }));
        col.addView(c3b);
        col.addView(noteText("登录态过期后自动更新会失败，填一次学号密码就会自动重新登录。"));

        LinearLayout diag = cardBox();
        final LinearLayout diagInner = Ui.colFull(this);
        diag.addView(foldRow("诊断与高级", syncAdvOpen, diagInner, new Fold() {
            public void on(boolean open) { syncAdvOpen = open; }
        }));
        diagInner.addView(sep());
        diagInner.addView(rowItem("数据地址",
                S.syncUrl.length() > 0 ? hostOf(S.syncUrl) : "未设置",
                false,
                new View.OnClickListener() {
                    public void onClick(View v) { syncDialog(); }
                }));
        diagInner.addView(sep());
        diagInner.addView(rowItem("立即重新登录并更新", "", false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (!canAutoLogin()) { autoLoginDialog(); return; }
                        S.lastAutoLogin = 0L;
                        autoLoginAndApply(false, null);
                    }
                }));
        diagInner.addView(sep());
        diagInner.addView(rowItem("网络自检", "域名解析和连通性", false,
                new View.OnClickListener() {
                    public void onClick(View v) { netCheck(); }
                }));
        if (S.lastSyncError != null && S.lastSyncError.length() > 0) {
            diagInner.addView(sep());
            diagInner.addView(rowItem("上次失败原因", brief(S.lastSyncError, 26), false,
                    new View.OnClickListener() {
                        public void onClick(View v) {
                            alert("上次更新失败的原因", S.lastSyncError);
                        }
                    }));
        }
        if (syncAdvOpen) diag.addView(diagInner);
        LinearLayout.LayoutParams dlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(12);
        col.addView(diag, dlp);
    }

    /* ---------- 子页：显示与桌面卡片 ---------- */

    private void addDisplaySettings(LinearLayout col) {
        col.addView(sectionTitle("主题"));
        LinearLayout c6 = cardBox();
        c6.addView(choiceRow("深浅色", new String[]{"跟随系统", "浅色", "深色"},
                new int[]{Theme.MODE_SYSTEM, Theme.MODE_LIGHT, Theme.MODE_DARK},
                Theme.mode(), new Pick() {
                    public void on(int v) { applyThemeMode(v); }
                }));
        c6.addView(sep());
        c6.addView(accentRow());
        col.addView(c6);

        col.addView(sectionTitle("周课表字号"));
        LinearLayout c7 = cardBox();
        c7.addView(sizeRow("左侧时间字号", 0));
        c7.addView(sep());
        c7.addView(sizeRow("课程字号", 1));
        c7.addView(sep());
        c7.addView(sizeRow("表头字号（星期 / 月日）", 2));
        col.addView(c7);

        col.addView(sectionTitle("周课表格子"));
        LinearLayout c8 = cardBox();
        c8.addView(zoomRow("格子高度（上下）", 0));
        c8.addView(sep());
        c8.addView(zoomRow("格子宽度（左右）", 1));
        c8.addView(sep());
        c8.addView(rowItem("复位到 100%（一屏铺满）", "", true,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        S.weekRowScale = 100;
                        S.weekColScale = 100;
                        S.save();
                        showTab(tab);
                    }
                }));
        c8.addView(sep());
        final TextView[] ghostVal = new TextView[1];
        c8.addView(rowItem("显示非本周课程",
                S.showGhostCourses ? "已开启 · 浅灰显示" : "已关闭", false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        S.showGhostCourses = !S.showGhostCourses;
                        S.save();
                        Fx.swapText(ghostVal[0], rowVal(
                                S.showGhostCourses ? "已开启 · 浅灰显示" : "已关闭", false, true));
                    }
                }, ghostVal));
        col.addView(c8);
        col.addView(noteText("100% 正好铺满一屏；放大后在课表页按住拖动，双击回到 100%。"));

        col.addView(sectionTitle("桌面卡片"));
        LinearLayout c10 = cardBox();
        c10.addView(rowItem("添加到桌面", "和「今日」页顶部同一张卡片", true,
                new View.OnClickListener() {
                    public void onClick(View v) { pinWidget(); }
                }));
        c10.addView(sep());
        c10.addView(widgetSizeRow());
        col.addView(c10);

        LinearLayout look = cardBox();
        final LinearLayout lookInner = Ui.colFull(this);
        look.addView(foldRow("外观微调", cardLookOpen, lookInner, new Fold() {
            public void on(boolean open) { cardLookOpen = open; }
        }));
        lookInner.addView(sep());
        lookInner.addView(choiceRow("留白", new String[]{"紧凑", "标准", "宽松"},
                new int[]{0, 1, 2}, S.widgetPad, new Pick() {
                    public void on(int v) { S.widgetPad = v; S.save(); }
                }));
        lookInner.addView(sep());
        lookInner.addView(choiceRow("内容位置", new String[]{"靠上", "居中", "靠下"},
                new int[]{0, 1, 2}, S.widgetVPos, new Pick() {
                    public void on(int v) { S.widgetVPos = v; S.save(); }
                }));
        lookInner.addView(sep());
        lookInner.addView(choiceRow("文字对齐", new String[]{"靠左", "居中"},
                new int[]{0, 1}, S.widgetAlign, new Pick() {
                    public void on(int v) { S.widgetAlign = v; S.save(); }
                }));
        lookInner.addView(sep());
        lookInner.addView(choiceRow("分隔线", new String[]{"贴底", "略上", "居中", "更上", "隐藏"},
                new int[]{0, 1, 2, 3, 4}, S.widgetDiv, new Pick() {
                    public void on(int v) { S.widgetDiv = v; S.save(); }
                }));
        lookInner.addView(sep());
        lookInner.addView(choiceRow("底栏位置", new String[]{"贴底", "略上", "居中", "靠上"},
                new int[]{0, 1, 2, 3}, S.widgetNext, new Pick() {
                    public void on(int v) { S.widgetNext = v; S.save(); }
                }));
        if (cardLookOpen) look.addView(lookInner);
        // 「恢复默认」常驻，不藏在折叠里：调坏了就靠它一键回去
        look.addView(sep());
        look.addView(rowItem("恢复默认外观", "字号 · 格子 · 卡片样式回到初始值", true,
                new View.OnClickListener() {
                    public void onClick(View v) { confirmResetLook(); }
                }));
        LinearLayout.LayoutParams llp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = Ui.dp(12);
        col.addView(look, llp);
        col.addView(noteText("卡片显示今天有没有课和下节课时间，改完立刻生效；"
                + "4×1 单行卡片字号最多到 115%，想更大就长按卡片拉成 4×2。"));
    }

    /** 外观调坏了的一键还原；只碰显示参数，课表、作息、账号密码都不动 */
    private void confirmResetLook() {
        new AlertDialog.Builder(this)
                .setTitle("恢复默认外观？")
                .setMessage("周课表字号、格子大小、卡片字号和留白 / 位置 / 对齐 / 分隔线 / 底栏"
                        + "都会回到刚装好的样子。\n\n课表和作息不受影响。")
                .setPositiveButton("恢复默认", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { resetLook(); }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void resetLook() {
        // 与 Store 里各字段的初始值保持一致
        S.weekTimeSize = 100;
        S.weekCourseSize = 100;
        S.weekHeadSize = 100;
        S.weekRowScale = 100;
        S.weekColScale = 100;
        S.widgetSize = 100;
        S.widgetPad = 1;
        S.widgetVPos = 1;
        S.widgetAlign = 0;
        S.widgetDiv = 0;
        S.widgetNext = 0;
        S.save();
        WidgetProvider.refresh(this);
        showTab(tab);
        toast("已恢复默认外观");
    }

    /* ---------- 子页：数据与隐私 ---------- */

    private void addDataSettings(LinearLayout col) {
        col.addView(sectionTitle("备份与还原"));
        LinearLayout c4 = cardBox();
        c4.addView(rowItem("导出 / 导入数据", "整份课表和作息", false, new View.OnClickListener() {
            public void onClick(View v) { dataDialog(); }
        }));
        c4.addView(sep());
        c4.addView(rowItem("导出为系统日历（.ics）", "可导入手机日历或手表", false, new View.OnClickListener() {
            public void onClick(View v) { ScheduleDialogs.exportIcs(MainActivity.this, S); }
        }));
        c4.addView(sep());
        c4.addView(rowItem("恢复示例课程", "", false, new View.OnClickListener() {
            public void onClick(View v) { confirmSample(); }
        }));
        col.addView(c4);

        col.addView(sectionTitle("隐私"));
        LinearLayout c9 = cardBox();
        final TextView[] secVal = new TextView[1];
        c9.addView(rowItem("防截屏 / 隐藏最近任务预览",
                S.secureScreen ? "已开启 · 截图是黑的" : "已关闭", false,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        S.secureScreen = !S.secureScreen;
                        S.save();
                        applySecureScreen();
                        Fx.swapText(secVal[0], rowVal(
                                S.secureScreen ? "已开启 · 截图是黑的" : "已关闭", false, true));
                        toast(S.secureScreen ? "已开启防截屏" : "已关闭，可以正常截图");
                    }
                }, secVal));
        c9.addView(sep());
        c9.addView(rowItem("已保存的凭据", secretHint(), false,
                new View.OnClickListener() {
                    public void onClick(View v) { confirmClearLogin(); }
                }));
        c9.addView(sep());
        c9.addView(rowItem("无障碍服务检测", Privacy.accessibilityText(this), false,
                new View.OnClickListener() {
                    public void onClick(View v) { accessibilityDialog(); }
                }));
        c9.addView(sep());
        c9.addView(rowItem("隐私说明", "存在哪 · 什么时候联网", false,
                new View.OnClickListener() {
                    public void onClick(View v) { privacyDialog(); }
                }));
        col.addView(c9);
        col.addView(noteText("课表和作息只存在这台手机；学号、密码、Cookie 用本机密钥加密保存。"));

        col.addView(sectionTitle("危险操作"));
        LinearLayout c4b = cardBox();
        c4b.addView(rowItem("清空所有课程", "保留学期和作息", true, new View.OnClickListener() {
            public void onClick(View v) { confirmClear(); }
        }));
        c4b.addView(sep());
        c4b.addView(rowItem("清除全部本地数据", "课表、作息、凭据一起删", true,
                new View.OnClickListener() {
                    public void onClick(View v) { confirmWipe(); }
                }));
        col.addView(c4b);
    }

    /* ---------- 子页：关于与更新 ---------- */

    private void addAboutSettings(LinearLayout col) {
        LinearLayout c6 = cardBox();
        c6.addView(rowItem("当前版本",
                "v" + Updater.currentName(this) + " · build " + Updater.currentCode(this),
                false, null));
        c6.addView(sep());
        final View upRow = rowItem("检查新版本",
                S.updateUrl.length() > 0 ? "" : "先填版本地址",
                false,
                new View.OnClickListener() {
                    public void onClick(View v) { checkUpdate(); }
                });
        upRow.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                updateUrlDialog();
                return true;
            }
        });
        c6.addView(upRow);
        c6.addView(sep());
        final TextView[] chkVal = new TextView[1];
        c6.addView(rowItem("每次打开自动检查更新",
                S.autoUpdateCheck ? "已开启 · 有新版本才提醒" : "已关闭",
                false, new View.OnClickListener() {
                    public void onClick(View v) {
                        S.autoUpdateCheck = !S.autoUpdateCheck;
                        S.save();
                        if (S.autoUpdateCheck) lastUpdateCheck = 0L;
                        Fx.swapText(chkVal[0], rowVal(
                                S.autoUpdateCheck ? "已开启 · 有新版本才提醒" : "已关闭", false, true));
                        if (S.autoUpdateCheck) autoCheckUpdate();
                    }
                }, chkVal));
        col.addView(c6);
        col.addView(noteText("长按「检查新版本」可改版本地址；有新版本时在 App 内直接下载安装，不用连电脑。"));
    }

    /** 周课表字号调节行（±5%，70%–160%）；kind：0 左侧时间 / 1 课程 / 2 表头 */
    private View sizeRow(String name, final int kind) {
        LinearLayout r = Ui.rowFull(this);
        r.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
        r.addView(Ui.tv(this, name, 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView val = Ui.tv(this, sizePct(kind) + "%", 13f, cText3, false);
        LinearLayout.LayoutParams vlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.rightMargin = Ui.dp(4);
        r.addView(val, vlp);
        TextView minus = miniBtn("−");
        TextView plus = miniBtn("+");
        minus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stepSize(kind, -5);
                Fx.swapText(val, sizePct(kind) + "%");
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                stepSize(kind, 5);
                Fx.swapText(val, sizePct(kind) + "%");
            }
        });
        r.addView(minus);
        r.addView(plus);
        return r;
    }

    private int sizePct(int kind) {
        if (kind == 0) return S.weekTimeSize;
        if (kind == 2) return S.weekHeadSize;
        return S.weekCourseSize;
    }

    private void stepSize(int kind, int d) {
        int v = sizePct(kind) + d;
        if (v < 70) v = 70;
        if (v > 160) v = 160;
        if (kind == 0) S.weekTimeSize = v;
        else if (kind == 2) S.weekHeadSize = v;
        else S.weekCourseSize = v;
        S.save();
    }

    /** 周课表格子的长宽滑块（100%–250%）；kind：0 高度 / 1 宽度 */
    private View zoomRow(String name, final int kind) {
        LinearLayout box = Ui.colFull(this);
        box.setPadding(Ui.dp(16), Ui.dp(11), Ui.dp(16), Ui.dp(4));

        LinearLayout head = Ui.rowFull(this);
        head.addView(Ui.tv(this, name, 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView val = Ui.tv(this, zoomPct(kind) + "%", 13f, cText3, false);
        head.addView(val);
        box.addView(head);

        SeekBar sb = new SeekBar(this);
        sb.setMax(150);                       // 100% – 250%
        sb.setProgress(Math.max(0, zoomPct(kind) - 100));
        sb.setPadding(Ui.dp(2), Ui.dp(4), Ui.dp(2), Ui.dp(4));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                setZoom(kind, 100 + p);
                val.setText(zoomPct(kind) + "%");
            }

            public void onStartTrackingTouch(SeekBar s) { }

            /** 松手才落盘：拖动过程中不反复写存储 */
            public void onStopTrackingTouch(SeekBar s) {
                S.save();
            }
        });
        box.addView(sb, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    private int zoomPct(int kind) {
        return kind == 0 ? S.weekRowScale : S.weekColScale;
    }

    private void setZoom(int kind, int v) {
        v = Store.clampScale(v);
        if (kind == 0) S.weekRowScale = v;
        else S.weekColScale = v;
    }

    /** 桌面卡片字号滑块（70%–150%，100% 是默认） */
    private View widgetSizeRow() {
        LinearLayout box = Ui.colFull(this);
        box.setPadding(Ui.dp(16), Ui.dp(11), Ui.dp(16), Ui.dp(4));

        LinearLayout head = Ui.rowFull(this);
        head.addView(Ui.tv(this, "卡片字号", 14f, Theme.c("#3A4048", "#DDE1E7"), true),
                Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView val = Ui.tv(this, S.widgetSize + "%", 13f, cText3, false);
        head.addView(val);
        box.addView(head);

        SeekBar sb = new SeekBar(this);
        sb.setMax(Widget.SIZE_MAX - Widget.SIZE_MIN);          // 70% – 150%
        sb.setProgress(Math.max(0, S.widgetSize - Widget.SIZE_MIN));
        sb.setPadding(Ui.dp(2), Ui.dp(4), Ui.dp(2), Ui.dp(4));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (!fromUser) return;
                S.widgetSize = Widget.clampSize(Widget.SIZE_MIN + p);
                val.setText(S.widgetSize + "%");
            }

            public void onStartTrackingTouch(SeekBar s) { }

            /** 松手才落盘：save() 里会顺手把桌面上的卡片刷一遍 */
            public void onStopTrackingTouch(SeekBar s) {
                S.save();
            }
        });
        box.addView(sb, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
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
                at[0] = (at[0] + 1) % values.length;
                // 换档：旧字淡出、新字淡入上移，不再 setText 硬切
                Fx.swapText(val, names[at[0]] + "  ›");
                pick.on(values[at[0]]);     // save() 里会顺手刷一遍桌面卡片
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
        new AlertDialog.Builder(this)
                .setTitle("添加到桌面")
                .setMessage("这个桌面不支持从应用内直接添加，手动加一下：\n\n"
                        + "1. 长按桌面空白处\n"
                        + "2. 选「小组件 / 微件 / 卡片」\n"
                        + "3. 找到「轻课表」，选「轻课表 · 今日」拖到桌面\n\n"
                        + "放好后长按卡片还能改它自己的长宽。")
                .setPositiveButton("知道了", null)
                .show();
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
        l.setBackground(Ui.bg(cCard, 16));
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
        int col = Theme.course(Color.parseColor(c.color));
        final BottomSheet bs = BottomSheet.create(this, c.name,
                Store.DAY_NAME[c.day - 1] + " · " + Store.periodText(c) + " · " + S.timeText(c),
                false, true);

        LinearLayout infoCard = Ui.colFull(this);
        infoCard.setBackground(Ui.bg(Theme.soften(col, Theme.dark() ? 0.14f : 0.08f), 16, 1,
                Theme.soften(col, 0.28f)));
        infoCard.setPadding(Ui.dp(16), Ui.dp(14), Ui.dp(16), Ui.dp(14));

        addSheetMetaRow(infoCard, "时间", Store.DAY_NAME[c.day - 1] + " " + Store.periodText(c) + "（" + S.timeText(c) + "）");
        if (c.room != null && c.room.length() > 0) addSheetMetaRow(infoCard, "教室", c.room);
        if (c.teacher != null && c.teacher.length() > 0) addSheetMetaRow(infoCard, "教师", c.teacher);
        addSheetMetaRow(infoCard, "周次", S.weeksText(c));
        bs.body.addView(infoCard);

        bs.addButton(this, "关闭", false, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.addButton(this, "编辑课程", true, false, new View.OnClickListener() {
            public void onClick(View v) {
                bs.dismiss();
                editCourse(c);
            }
        });
        bs.show();
    }

    private void addSheetMetaRow(LinearLayout parent, String label, String value) {
        LinearLayout row = Ui.rowFull(this);
        if (parent.getChildCount() > 0) {
            LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(8);
            row.setLayoutParams(lp);
        }
        TextView k = Ui.tv(this, label, 13f, cText3, false);
        row.addView(k, Ui.lp(Ui.dp(48), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = Ui.tv(this, value, 13.5f, cText, true);
        row.addView(v, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(row);
    }

    /** 设置页里的 5 套主题色圆点选择器 */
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
            View dot = new View(this);
            dot.setBackground(sel ? Ui.bg(col, 14, 3, cCard) : Ui.bg(col, 12));
            LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(sel ? 26 : 22), Ui.dp(sel ? 26 : 22));
            if (i > 0) dlp.leftMargin = Ui.dp(10);
            dot.setElevation(sel ? Ui.dp(3) : 0f);
            dot.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { applyAccent(idx); }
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
        EditText e = new EditText(this);
        e.setText(value);
        e.setInputType(inputType);
        e.setTextSize(15f);
        e.setBackground(Ui.bg(Theme.fillSoft(), 10));
        e.setPadding(Ui.dp(12), Ui.dp(11), Ui.dp(12), Ui.dp(11));
        e.setIncludeFontPadding(false);
        e.setLayoutParams(Ui.full());
        return e;
    }

    private View label(String s) {
        TextView t = Ui.tv(this, s, 12f, cText3, false);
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
        sp.setBackground(Ui.bg(Theme.fillSoft(), 10));
        sp.setPadding(Ui.dp(8), Ui.dp(4), Ui.dp(8), Ui.dp(4));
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

        col.addView(label("星期"));
        final Spinner spDay = spinner(Store.DAY_NAME);
        spDay.setSelection(Math.max(0, Math.min(6, c.day - 1)));
        col.addView(spDay);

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

        col.addView(label("上课周次"));
        final RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        rg.setLayoutParams(Ui.full());
        String[] modes = {"每周", "单周", "双周"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(modes[i]);
            rb.setId(1000 + i);
            rb.setTextSize(14f);
            rb.setTextColor(cText);
            rb.setPadding(0, Ui.dp(2), Ui.dp(14), Ui.dp(2));
            rg.addView(rb);
        }
        boolean all = c.weeks.length >= S.totalWeeks;
        boolean odd = true, even = true;
        for (int i = 0; i < c.weeks.length; i++) {
            if (c.weeks[i] % 2 == 0) odd = false;
            else even = false;
        }
        rg.check(all ? 1000 : (odd ? 1001 : (even ? 1002 : 1000)));
        col.addView(rg);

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
            final TextView dot = new TextView(this);
            dot.setBackground(Ui.bg(Color.parseColor(hex), 20));
            LinearLayout.LayoutParams dlp = Ui.lp(Ui.dp(28), Ui.dp(28));
            dlp.rightMargin = Ui.dp(9);
            if (hex.equals(chosen[0])) {
                dot.setBackground(Ui.bg(Color.parseColor(hex), 20, 2.5f, Theme.c("#14161A", "#F2F4F7")));
            }
            dot.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    chosen[0] = hex;
                    for (int k = 0; k < chips.getChildCount(); k++) {
                        View ch = chips.getChildAt(k);
                        String h = (String) ch.getTag();
                        boolean on = h.equals(chosen[0]);
                        ch.setBackground(Ui.bg(Color.parseColor(h), 20, 2.5f,
                                on ? Theme.c("#14161A", "#F2F4F7") : 0));
                        // 刚被选中的那一颗从 0.82 弹回 1，选中环是「跳」出来的不是硬切
                        if (on) Fx.pop(ch);
                    }
                }
            });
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
                int mode = rg.getCheckedRadioButtonId() - 1000;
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
                c.day = spDay.getSelectedItemPosition() + 1;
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
        new AlertDialog.Builder(this)
                .setTitle("这节课已经有课了")
                .setMessage("周" + Store.DAY_SHORT[c.day - 1] + " 第 " + c.from + "–" + c.to
                        + " 节已经有「" + other + "」，周次也重叠。\n\n仍要保存吗？")
                .setPositiveButton("仍然保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        saveCourse(c, existing);
                        dlg.dismiss();
                    }
                })
                .setNegativeButton("改一下", null)
                .show();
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
        final EditText e = field(String.valueOf(S.totalWeeks), InputType.TYPE_CLASS_NUMBER);
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(4));
        col.addView(Ui.tv(this, "一般 16-20 周", 12f, cText3, false));
        col.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("学期总周数")
                .setView(col)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.totalWeeks = Math.max(1, Math.min(30, parseInt(e.getText().toString(), 18)));
                        S.save();
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
        final AlertDialog[] holder = new AlertDialog[1];

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(2), Ui.dp(18), Ui.dp(2));

        Store.Plan today = S.planToday();
        col.addView(noteText("今天用「" + today.nameOr() + "」（" + today.rangeText() + "）。"
                + "日期范围重叠时，按列表里靠前的那套算。"));

        LinearLayout box = cardBox();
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
        col.addView(box);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("作息方案 · " + S.plans.size() + " 套")
                .setView(sv)
                .setPositiveButton("完成", null)
                .show();
        holder[0] = d;
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface x) { if (tab == 2) showTab(tab); }
        });
    }

    /** 编辑一套作息：名称 + 生效日期 + 逐节时间 */
    private void editPlan(final Store.Plan p) {
        final AlertDialog[] holder = new AlertDialog[1];

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(2), Ui.dp(18), Ui.dp(2));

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
                boolean live = (p == S.planToday());
                if (holder[0] != null) holder[0].setTitle((live ? "编辑 · " : "编辑（今天不用这套）· ") + p.nameOr());
            }
        };
        bFrom.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickMonthDay("这套作息从哪天开始", p.fm, p.fd, new OnMd() {
                    public void onMd(int m, int d) {
                        p.fm = m; p.fd = d;
                        S.save(); S.syncPlan();
                        refresh.run();
                        if (holder[0] != null) holder[0].setTitle("编辑 · " + p.nameOr());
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

        ScrollView sv = new ScrollView(this);
        sv.addView(col);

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

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("编辑 · " + p.nameOr())
                .setView(sv)
                .setPositiveButton("完成", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface x, int w) {
                        p.name = eName.getText().toString().trim();
                        if (p.name.length() == 0) p.name = "未命名";
                        S.save(); S.syncPlan();
                        if (tab == 2) showTab(tab);
                    }
                })
                .setNeutralButton("全部方案", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface x, int w) {
                        p.name = eName.getText().toString().trim();
                        if (p.name.length() == 0) p.name = "未命名";
                        S.save(); S.syncPlan();
                        planListDialog();
                    }
                })
                .show();
        holder[0] = d;
        refresh.run();   // 补一次：标题里要标出「今天不用这套」
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface x) { if (tab == 2) showTab(tab); }
        });
    }

    /** 把一套作息的时间恢复成出厂表（名称、日期范围不动） */
    private void confirmReset(final Store.Plan p, final Runnable after) {
        final String tn = Store.defTableName(p);
        new AlertDialog.Builder(this)
                .setTitle("恢复默认时间")
                .setMessage("把「" + p.nameOr() + "」恢复成" + tn + "时间表：一天 10 节、每节 45 分钟。\n\n"
                        + "你改过的这些时间会被覆盖。名称和生效日期保持不变。")
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.resetPlanAndFit(p);
                        if (after != null) after.run();
                        toast("已恢复" + tn + "默认时间");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 全部方案各自恢复成对应季节的出厂表 */
    private void confirmResetAll(final AlertDialog[] holder) {
        new AlertDialog.Builder(this)
                .setTitle("恢复全部默认时间")
                .setMessage("每一套作息都按自己的季节恢复成出厂时间表（夏时制 5/1–9/30、冬时制 10/1–4/30）。\n\n"
                        + "名称和生效日期不变，改过的时间会被覆盖。")
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        for (int i = 0; i < S.plans.size(); i++) Store.resetPlan(S.plans.get(i));
                        S.minSections = 10;
                        S.fitSections();
                        S.save();
                        if (holder[0] != null) holder[0].dismiss();
                        planListDialog();
                        toast("已恢复全部方案的默认时间");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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

        new AlertDialog.Builder(this)
                .setTitle("第 " + (idx + 1) + " 节")
                .setView(col)
                .setPositiveButton("完成", null)
                .show();
    }

    /** 改每节时长，可选是否按新时长重算全部结束时间 */
    private void askLessonMin(final Store.Plan p, final Runnable onDone) {
        final EditText e = field(String.valueOf(p.lessonMin), InputType.TYPE_CLASS_NUMBER);
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(8), Ui.dp(18), Ui.dp(2));
        col.addView(Ui.tv(this, "一节课多少分钟。改开始时间时，结束时间按这个自动算。", 12f, cText3, false));
        col.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("每节时长")
                .setView(col)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        p.lessonMin = Math.max(5, Math.min(180, parseInt(e.getText().toString(), 45)));
                        S.save();
                        recalcAsk(p, onDone);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void recalcAsk(final Store.Plan p, final Runnable onDone) {
        new AlertDialog.Builder(this)
                .setTitle("重算结束时间？")
                .setMessage("按「开始时间 + " + p.lessonMin + " 分钟」重算全部 " + p.pe.length + " 节的结束时间。\n\n"
                        + "手动改过的结束时间会被覆盖。")
                .setPositiveButton("重算全部", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        for (int i = 0; i < p.pe.length; i++) p.pe[i] = Store.endFrom(p.ps[i], p.lessonMin);
                        S.save();
                        S.syncPlan();
                        if (onDone != null) onDone.run();
                    }
                })
                .setNegativeButton("只改时长", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.save();
                        if (onDone != null) onDone.run();
                    }
                })
                .show();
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
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    private AlertDialog busyDialog(String msg) {
        LinearLayout box = Ui.row(this);
        box.setPadding(Ui.dp(22), Ui.dp(20), Ui.dp(22), Ui.dp(20));
        ProgressBar pb = new ProgressBar(this);
        box.addView(pb, Ui.lp(Ui.dp(22), Ui.dp(22)));
        TextView t = Ui.tv(this, msg, 14f, cText, false);
        LinearLayout.LayoutParams lp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Ui.dp(14);
        t.setLayoutParams(lp);
        box.addView(t);
        AlertDialog d = new AlertDialog.Builder(this).setView(box).setCancelable(false).create();
        d.show();
        return d;
    }

    private void dismiss(AlertDialog d) {
        try {
            if (d != null && d.isShowing()) d.dismiss();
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

        final TextView tTerm = Ui.tv(this, termName(String.valueOf(codes[pick[0]])), 13f, cAccent, true);
        tTerm.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
        row.addView(tTerm);
        tTerm.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String[] items = {"第一学期（秋）", "第二学期（春）", "第三学期（夏）"};
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("选哪个学期")
                        .setItems(items, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                pick[0] = w;
                                tTerm.setText(items[w]);
                            }
                        })
                        .show();
            }
        });
        box.addView(row);

        box.addView(noteText("提示：登录页若要求验证码，就在弹出的网页里自己填，填完进到首页就会自动抓课表。"));

        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("从教务系统导入")
                .setView(sv)
                .setPositiveButton("打开并登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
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
                        startSchool(u, y, codes[pick[0]]);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(warn == null ? "导入成功" : "导入完成，但可能不对")
                .setPositiveButton("开启自动登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { autoLoginDialog(); }
                })
                .setNegativeButton("先这样", null);
        if (warn == null) {
            b.setMessage("抓到 " + list.size() + " 门课，并且记住了这个接口和登录状态。\n\n"
                    + "注意：教务的登录态几小时到几天就会过期，过期后自动更新会一直失败。"
                    + "填一次学号密码开启「自动登录」，以后每次打开都会自动重新登录再取课表。");
        } else {
            b.setMessage("抓到 " + list.size() + " 门课，但看着不对：" + warn + "。\n\n"
                    + "点「复制诊断」把识别结果发我，我照着改解析。\n"
                    + "（接口地址和内容都在里面，不含密码。）");
            b.setNeutralButton("复制诊断", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { copy(diag); }
            });
        }
        b.show();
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

        TextView paste = Ui.tv(this, "从剪贴板填入（可直接粘 cURL）", 12f, cAccent, true);
        LinearLayout.LayoutParams plp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(16);
        paste.setLayoutParams(plp);
        paste.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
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
        box.addView(paste);

        TextView help = Ui.tv(this, "不知道填什么？点这里看怎么找 ›", 12f, cAccent, true);
        LinearLayout.LayoutParams hlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.dp(16);
        help.setLayoutParams(hlp);
        help.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { syncHelp(); }
        });
        box.addView(help);

        TextView clear = Ui.tv(this, "清除已保存的地址、请求头和请求体", 12f, cDanger, false);
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(14);
        clp.bottomMargin = Ui.dp(4);
        clear.setLayoutParams(clp);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                eUrl.setText("");
                eHdr.setText("");
                eBody.setText("");
                keepHdr[0] = false;
                keepBody[0] = false;
                toast("点「仅保存」生效");
            }
        });
        box.addView(clear);

        ScrollView sv = new ScrollView(this);
        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("课表数据地址")
                .setView(sv)
                .setPositiveButton("保存并更新", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        saveSync(eUrl.getText().toString(),
                                headerForSave(eHdr.getText().toString(), keepHdr[0], S.syncHeader),
                                bodyForSave(eBody.getText().toString(), keepBody[0], S.syncBody));
                        if (S.syncUrl.length() == 0) {
                            toast("已清空");
                            showTab(tab);
                        } else {
                            syncNow(false);
                        }
                    }
                })
                .setNeutralButton("仅保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        saveSync(eUrl.getText().toString(),
                                headerForSave(eHdr.getText().toString(), keepHdr[0], S.syncHeader),
                                bodyForSave(eBody.getText().toString(), keepBody[0], S.syncBody));
                        toast("已保存");
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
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
        new AlertDialog.Builder(this)
                .setTitle("怎么找数据地址")
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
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
        final AlertDialog busy = silent ? null : busyDialog("正在获取课表…");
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
        new AlertDialog.Builder(this)
                .setTitle("课表没能更新：网络不通")
                .setMessage("App 已经试过：手机自带的域名解析、以及加密 DNS（阿里 dns.alidns.com / "
                        + "腾讯 doh.pub，都走 https）。两次都没拿到地址，说明是当前网络的问题，不是课表坏了。\n\n"
                        + "按顺序试这几招：\n"
                        + "1. 关掉「私人 DNS」：设置 → 网络和互联网 → 私人 DNS → 改成「自动」\n"
                        + "2. 换个网络：WiFi 和手机流量互相切一下\n"
                        + "3. 连的是学校/酒店/公司 WiFi 时，先用浏览器打开任意网页，把登录认证做完\n"
                        + "4. 挂了 VPN 或代理就先断开\n\n"
                        + "原因：" + brief(msg, 120))
                .setPositiveButton("再试一次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        netRetried = false;
                        Net.resetRoute();
                        syncNow(false);
                    }
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    private void showFailDialog(String msg) {
        boolean expired = looksExpired(msg);
        new AlertDialog.Builder(this)
                .setTitle(expired ? "登录已过期" : "更新失败")
                .setMessage((expired
                        ? "教务系统的登录态失效了（正常，一般几小时到几天就过期）。\n\n"
                        + "开启「自动登录」后，以后每次打开会自动用你的学号密码重新登录，不用再管。\n\n"
                        : "")
                        + "原因：" + (msg == null ? "未知原因" : msg))
                .setPositiveButton("开启自动登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { autoLoginDialog(); }
                })
                .setNegativeButton("重新登录一次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (S.eduBase.length() == 0) {
                            schoolDialog();
                        } else {
                            startSchool(S.eduBase, eduXnmNow(), S.eduXqm);
                        }
                    }
                })
                .show();
    }

    private void showExpiredPrompt(String msg) {
        new AlertDialog.Builder(this)
                .setTitle("课表没能更新：登录已过期")
                .setMessage("教务系统的登录态失效了（一般几小时到几天就过期），所以自动更新一直在失败。\n\n"
                        + "填一次学号密码开启「自动登录」，以后每次打开 App 都会自动重新登录再取课表，"
                        + "不用再管；密码用本机 Keystore 加密保存。\n\n"
                        + "原因：" + brief(msg, 80))
                .setPositiveButton("开启自动登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { autoLoginDialog(); }
                })
                .setNegativeButton("稍后", null)
                .show();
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
        new AlertDialog.Builder(this)
                .setTitle("自动登录失败")
                .setMessage((msg == null ? "未知原因" : msg)
                        + "\n\n可以检查学号密码，或者点「重新登录一次」在网页里手动登录。")
                .setPositiveButton("改学号密码", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { autoLoginDialog(); }
                })
                .setNegativeButton("重新登录一次", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        startSchool(eduBaseForLogin(), eduXnmNow(), S.eduXqm);
                    }
                })
                .show();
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

        new AlertDialog.Builder(this)
                .setTitle("自动登录")
                .setView(box)
                .setPositiveButton("保存并登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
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
                        toast("正在验证登录…");
                        autoLoginAndApply(false, null);
                    }
                })
                .setNeutralButton("关闭自动登录", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.autoLogin = false;
                        SecureStore.clear(MainActivity.this, "edu_pwd");
                        S.save();
                        toast("已关闭并删除保存的密码");
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ---------------- 应用自身更新 ---------------- */

    private void updateUrlDialog() {
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(20), Ui.dp(2), Ui.dp(20), Ui.dp(2));
        box.addView(smallLabel("更新源（GitHub 仓库或 version.json 地址）"));
        final EditText e = field(S.updateUrl, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setHint(Updater.DEFAULT_UPDATE_SOURCE);
        e.setSingleLine(true);
        box.addView(e);
        box.addView(noteText("支持直接填 GitHub 仓库（如 " + Updater.DEFAULT_UPDATE_SOURCE
                + "，内置国内多线路免代理加速），或填自定义 HTTPS version.json 地址。留空则恢复默认源。"));

        new AlertDialog.Builder(this)
                .setTitle("更新源设置")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String val = e.getText().toString().trim();
                        S.updateUrl = val.length() == 0 ? Updater.DEFAULT_UPDATE_URL : val;
                        S.save();
                        toast("已保存");
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 网络自检：分别问系统 DNS 和公共 DNS，把卡在哪一步直接摊给用户看 */
    private void netCheck() {
        final String edu = Privacy.hostOf(S.syncUrl.length() > 0 ? S.syncUrl : S.eduBase);
        final String up = Privacy.hostOf(Updater.primaryCheckUrl(S.updateUrl));
        final AlertDialog busy = busyDialog("正在自检…");
        new Thread(new Runnable() {
            public void run() {
                final String text = NetDiagnostics.dnsReport(edu, up);
                runOnUiThread(new Runnable() {
                    public void run() {
                        dismiss(busy);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("网络自检")
                                .setMessage(text)
                                .setPositiveButton("再试一次更新", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) {
                                        netRetried = false;
                                        Net.resetRoute();
                                        syncNow(false);
                                    }
                                })
                                .setNegativeButton("关闭", null)
                                .show();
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
        final AlertDialog busy = busyDialog("正在检查新版本…");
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
            new AlertDialog.Builder(this)
                    .setTitle("需要允许安装应用")
                    .setMessage("首次在 App 内更新，需要给「轻课表」打开「安装未知应用」权限，否则系统不会让你安装。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { Updater.openInstallSetting(MainActivity.this); }
                    })
                    .setNegativeButton("取消", null)
                    .show();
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
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(18), Ui.dp(8), Ui.dp(18), Ui.dp(4));
        col.addView(Ui.tv(this, "复制下面这段保存，换手机时粘回来即可恢复。", 12f, cText3, false));
        final EditText e = field(json, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setTextSize(10f);
        e.setMinLines(6);
        col.addView(e);
        new AlertDialog.Builder(this)
                .setTitle("导出 / 导入")
                .setView(col)
                .setPositiveButton("复制", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { copy(json); }
                })
                .setNeutralButton("粘贴导入", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { importJson(e.getText().toString()); }
                })
                .setNegativeButton("关闭", null)
                .show();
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
            // 备份里带回来的主题档位（老备份没有这个字段，-1 表示别动当前设置）
            int themeMode = -1;
            try {
                themeMode = new JSONObject(txt).optInt("themeMode", -1);
            } catch (Exception ignore) {
                /* 不是对象或格式不对，就当没带 */
            }
            getSharedPreferences("kcb", MODE_PRIVATE).edit().putString("data", txt).apply();
            S.load();
            S.save();
            String extra = "";
            if (themeMode >= Theme.MODE_SYSTEM && themeMode <= Theme.MODE_DARK
                    && themeMode != Theme.mode()) {
                Theme.setMode(this, themeMode);
                reloadColors();
                applyWindowTheme();
                setContentView(buildShell());
                applySecureScreen();
                WidgetProvider.refresh(this);
                extra = "，主题已跟着恢复";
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
        new AlertDialog.Builder(this)
                .setTitle("清除已保存的登录信息？")
                .setMessage("会删掉：教务密码、学号、会话 Cookie 和网页登录痕迹。\n\n"
                        + "课表、作息和设置不受影响。删掉之后「自动登录」要重新填一次密码。")
                .setPositiveButton("清除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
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
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 清空全部数据：光点「确定」太容易误触，要求手打「清除」两个字。
     * 保留点「取消」的退路，输入不对就只提示、不关窗、不删任何东西。
     */
    private void confirmWipe() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("在这里输入「清除」");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(22), Ui.dp(6), Ui.dp(22), 0);
        box.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("清除全部本地数据？")
                .setMessage("课表、作息方案、字号设置、学号密码、会话 Cookie 会全部删除，"
                        + "App 回到刚装好的样子。\n\n这个操作没法撤销。确定请输入「清除」。")
                .setView(box)
                .setPositiveButton("全部清除", null)
                .setNegativeButton("取消", null)
                .create();
        d.setOnShowListener(new DialogInterface.OnShowListener() {
            public void onShow(DialogInterface dlg) {
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                        new View.OnClickListener() {
                            public void onClick(View v) {
                                if (!"清除".equals(input.getText().toString().trim())) {
                                    toast("要输入「清除」两个字才会删");
                                    return;
                                }
                                d.dismiss();
                                S.wipeAll();
                                toast("已清除");
                                recreate();
                            }
                        });
            }
        });
        d.show();
    }

    private void accessibilityDialog() {
        PrivacyDialogs.showAccessibility(this);
    }

    private void privacyDialog() {
        PrivacyDialogs.showPrivacyPolicy(this);
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空所有课程？")
                .setMessage("课表会变空，学期设置保留。")
                .setPositiveButton("确认清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.courses.clear();
                        S.demo = false;
                        S.save();
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmSample() {
        new AlertDialog.Builder(this)
                .setTitle("恢复示例课程？")
                .setMessage("会用 8 门示例课程覆盖当前课表。")
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        S.sample();
                        S.save();
                        showTab(tab);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
