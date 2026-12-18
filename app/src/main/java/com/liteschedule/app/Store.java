package com.liteschedule.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 课表数据层：本地存储 + 周次计算。
 * 所有数据以一条 JSON 存在 SharedPreferences 里，替换数据源只需要改 fromJson 的调用方。
 */
public class Store {

    public static final String[] DAY_NAME = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    public static final String[] DAY_SHORT = {"一", "二", "三", "四", "五", "六", "日"};
    public static final String[] COLORS = {
            "#3B6FE0", "#E07B39", "#2E9E6B", "#9A5BD1",
            "#D9484B", "#2088B8", "#C79A22", "#6B7A8C"
    };

    public static class Course {
        public String id = "";
        public String name = "";
        public String teacher = "";
        public String room = "";
        public String color = COLORS[0];
        public int day = 1;
        public int from = 1;
        public int to = 2;
        public int[] weeks = new int[0];

        public boolean hasWeek(int w) {
            for (int i = 0; i < weeks.length; i++) {
                if (weeks[i] == w) return true;
            }
            return false;
        }

        public Course copy() {
            Course c = new Course();
            c.id = id;
            c.name = name;
            c.teacher = teacher;
            c.room = room;
            c.color = color;
            c.day = day;
            c.from = from;
            c.to = to;
            c.weeks = weeks.clone();
            return c;
        }
    }

    public static class NextUp {
        public Course course;
        public int offsetDays;
        public NextUp(Course c, int o) { course = c; offsetDays = o; }
    }

    /**
     * 一套作息时间：在「起始月/日 ~ 结束月/日」这段范围内，每节课的起止时间。
     * 起始月日晚于结束月日表示跨年（如 10/1 ~ 4/30）。
     */
    public static class Plan {
        public String name = "";
        public int fm = 1, fd = 1;
        public int tm = 12, td = 31;
        /** 一节课多少分钟，用来按开始时间推算结束时间 */
        public int lessonMin = 45;
        public String[] ps;
        public String[] pe;

        public Plan() { }

        public Plan(String name, int fm, int fd, int tm, int td, String[] ps, String[] pe) {
            this.name = name;
            this.fm = fm; this.fd = fd;
            this.tm = tm; this.td = td;
            this.ps = ps.clone();
            this.pe = pe.clone();
        }

        public int fromKey() { return fm * 100 + fd; }
        public int toKey() { return tm * 100 + td; }

        /** 是否跨年（起始晚于结束，例如 10/1 ~ 4/30） */
        public boolean wrap() { return fromKey() > toKey(); }

        /** 某月某日是否落在这套作息的生效范围内 */
        public boolean covers(int month, int day) {
            int cur = month * 100 + day;
            if (!wrap()) return cur >= fromKey() && cur <= toKey();
            return cur >= fromKey() || cur <= toKey();
        }

        public String rangeText() {
            String s = fm + "/" + fd + " – " + tm + "/" + td;
            return wrap() ? s + "（跨年）" : s;
        }

        public String nameOr() { return name.length() > 0 ? name : "未命名"; }

        public Plan copy() {
            Plan q = new Plan(name, fm, fd, tm, td, ps, pe);
            q.lessonMin = lessonMin;
            return q;
        }

        public int count() { return ps == null ? 0 : ps.length; }

        /** 末尾加一节：上一节结束后休息 10 分钟开始，结束时间按每节时长推算 */
        public void addPeriod() {
            int n = count();
            String[] a = new String[n + 1];
            String[] b = new String[n + 1];
            for (int i = 0; i < n; i++) {
                a[i] = ps[i];
                b[i] = pe[i];
            }
            int start = n > 0 ? minOf(pe[n - 1]) + 10 : 8 * 60;
            if (start > 23 * 60) start = 23 * 60;
            a[n] = hhmm(start);
            b[n] = endFrom(a[n], lessonMin);
            ps = a;
            pe = b;
        }

        /** 去掉最后一节（至少留 1 节） */
        public void removePeriod() {
            int n = count();
            if (n <= 1) return;
            String[] a = new String[n - 1];
            String[] b = new String[n - 1];
            for (int i = 0; i < n - 1; i++) {
                a[i] = ps[i];
                b[i] = pe[i];
            }
            ps = a;
            pe = b;
        }

        /** 把节数调整到 n（多了裁末尾，少了补末尾） */
        public void setCount(int n) {
            if (n < 1) n = 1;
            while (count() < n) addPeriod();
            while (count() > n) removePeriod();
        }

        public boolean sameTime(Plan o) {
            if (o == null || ps.length != o.ps.length) return false;
            for (int i = 0; i < ps.length; i++) {
                if (!ps[i].equals(o.ps[i]) || !pe[i].equals(o.pe[i])) return false;
            }
            return true;
        }
    }

    /**
     * 出厂作息（夏时制 5/1–9/30，一天 10 节、每节 45 分钟）。
     * 08:30 09:20 10:25 11:15 | 14:00 14:50 15:55 16:45 | 18:30 19:20
     */
    public static String[] defPs() {
        return new String[]{"08:30", "09:20", "10:25", "11:15", "14:00", "14:50",
                "15:55", "16:45", "18:30", "19:20"};
    }

    public static String[] defPe() {
        return new String[]{"09:15", "10:05", "11:10", "12:00", "14:45", "15:35",
                "16:40", "17:30", "19:15", "20:05"};
    }

    /** 出厂作息（冬时制 10/1–4/30）：上午同夏时制，下午整体提前 30 分钟 */
    public static String[] defWinterPs() {
        return new String[]{"08:30", "09:20", "10:25", "11:15", "13:30", "14:20",
                "15:25", "16:15", "18:00", "18:50"};
    }

    public static String[] defWinterPe() {
        return new String[]{"09:15", "10:05", "11:10", "12:00", "14:15", "15:05",
                "16:10", "17:00", "18:45", "19:35"};
    }

    /** 老版本出厂时间（08:00 那套），仅用于升级时识别「用户没改过」 */
    private static final String[] OLD_PS = {"08:00", "08:55", "10:00", "10:55", "14:00",
            "14:55", "16:00", "16:55", "19:00", "19:55"};
    private static final String[] OLD_PE = {"08:45", "09:40", "10:45", "11:40", "14:45",
            "15:40", "16:45", "17:40", "19:45", "20:40"};

    public String termStart;
    public int totalWeeks = 18;
    /** 周课表字号（百分比，100 = 默认；左侧时间轴 / 课程卡片 / 表头分开调） */
    public int weekTimeSize = 100;
    public int weekCourseSize = 100;
    public int weekHeadSize = 100;
    /**
     * 周课表格子的长宽倍数（百分比）：100 = 一屏正好铺满。
     * 调大后格子比屏幕大，课表页可以直接按住拖动查看。
     */
    public int weekRowScale = 100;   // 每节课的高度（长）
    public int weekColScale = 100;   // 每天的宽度（宽）
    /** 桌面卡片的字号（百分比，100 = 默认；70%–150%） */
    public int widgetSize = 100;
    /** 桌面卡片样式：0 时间轨 / 1 极简圆环 / 2 半透玻璃 / 3 登机牌 */
    public int widgetStyle = 0;
    /** 卡片里的留白：0 紧凑 / 1 标准 / 2 宽松 */
    public int widgetPad = 1;
    /** 卡片里内容的位置：0 靠上 / 1 居中 / 2 靠下 */
    public int widgetVPos = 1;
    /** 卡片里文字的对齐：0 靠左 / 1 居中 */
    public int widgetAlign = 0;
    /** 卡片里分隔线的位置：0 贴底 / 1 略上 / 2 居中 / 3 更上 / 4 隐藏 */
    public int widgetDiv = 0;
    /** 卡片底栏（分隔线 + 下节课那行）的位置：0 贴底 / 1 略上 / 2 居中 / 3 靠上 */
    public int widgetNext = 0;
    /** 防截屏：开启后系统截图/录屏/最近任务预览都拍不到内容 */
    public boolean secureScreen = false;
    /** 用户设定的一天节数（实际节数不会少于课程用到的最大节次） */
    public int minSections = 10;
    /** 作息默认值的迁移版本：1 = 已换成官方作息时间表 */
    public int scheduleVer = 0;
    /** 当前生效那套作息的时间（内容始终与生效 Plan 保持一致，外部只读） */
    public String[] ps;
    public String[] pe;
    /** 全部作息方案 */
    public ArrayList<Plan> plans = new ArrayList<Plan>();
    public ArrayList<Course> courses = new ArrayList<Course>();
    public boolean demo = false;

    /* 软件内更新的相关配置 */
    public String syncUrl = "";        // 课表数据地址（教务接口 / 静态 JSON）
    public String syncHeader = "";     // 请求头，每行一个，如 Cookie: xxx
    public String syncBody = "";       // 非空则用 POST
    public boolean autoSync = true;    // 打开 App 时自动更新
    /** 自动登录（用保存的学号密码刷新教务登录态），密码本身存在 Keystore 里，不进这个 JSON */
    public boolean autoLogin = false;
    public String account = "";        // 学号
    public long lastAutoLogin = 0L;    // 上次自动登录尝试时间，防止密码错时反复试把号锁了
    /** 上次同步失败的原因（只在本次运行里展示，不落盘） */
    public String lastSyncError = "";
    public long lastSync = 0L;         // 上次成功更新时间（毫秒）
    public int lastSyncCount = 0;      // 上次同步到的课程数
    public String updateUrl = Updater.DEFAULT_UPDATE_URL;  // 检查新版本的 version.json 地址
    /** 每次打开 App 自动检查新版本（默认开），发现新版本才弹提醒 */
    public boolean autoUpdateCheck = true;
    /** 「以后再说」过的版本号与时间：同一个版本 24 小时内不再打扰 */
    public int skipUpdateCode = 0;
    public long skipUpdateAt = 0L;
    public String importUrl = "";      // 上次用的学校课表页地址（下次一键打开）
    public String syncMethod = "GET";  // 同步接口的请求方式（抓取时记下来的）

    /* 教务系统导入（正方 jwglxt）用到的参数 */
    public String eduBase = "";        // 教务系统根地址，如 https://jwglxt.example.edu.cn/jwglxt
    public int eduXnm = 0;             // 学年起始年，如 2026
    public int eduXqm = 3;             // 正方学期码：3 第一学期 / 12 第二学期 / 16 第三学期

    /** 课前提醒提前分钟数（0 = 关闭；常用 10 / 15 / 30） */
    public int reminderMinutes = 0;
    /** 周课表是否浅灰显示非本周课程（默认关，开启后方便查看全学期空档） */
    public boolean showGhostCourses = false;
    /** 当前激活的课表档案信息（支持多课表切换） */
    public String activeProfileId = "default";
    public String activeProfileName = "我的课表";
    /**
     * 临时调休/停课覆写：key = "yyyy-MM-dd"，value =
     * - "OFF"：当天放假停课
     * - "DAY:1".."DAY:7"：当天按本周星期 X 的课表上课
     * - "yyyy-MM-dd"：当天按指定源日期的课表上课
     */
    public LinkedHashMap<String, String> dayOverrides = new LinkedHashMap<String, String>();
    /** 其他未激活的课表档案（当前激活课表直接保存在主字段中以保持完全向后兼容） */
    public ArrayList<ScheduleProfile> profiles = new ArrayList<ScheduleProfile>();

    public static class ScheduleProfile {
        public String id = "";
        public String name = "课表";
        public String termStart = "";
        public int totalWeeks = 18;
        public ArrayList<Course> courses = new ArrayList<Course>();
        public LinkedHashMap<String, String> dayOverrides = new LinkedHashMap<String, String>();
        public LinkedHashMap<String, CoursePatch> coursePatches = new LinkedHashMap<String, CoursePatch>();
    }

    /** 轻量考试倒计时条目（考完自动归档隐藏，不打扰日常课表） */
    public static class Exam {
        public String id = "";
        public String name = "";
        public String dateTime = "";   // "yyyy-MM-dd HH:mm"
        public String room = "";
        public String seat = "";

        public long timeMs() {
            try {
                if (dateTime == null || dateTime.trim().length() < 10) return 0L;
                String s = dateTime.trim();
                String fmtStr = s.length() >= 16 ? "yyyy-MM-dd HH:mm" : "yyyy-MM-dd";
                return new SimpleDateFormat(fmtStr, Locale.US).parse(s).getTime();
            } catch (Exception e) {
                return 0L;
            }
        }

        public String countdownText(long nowMs) {
            long t = timeMs();
            if (t <= 0L) return "";
            long diffMin = (t - nowMs) / 60000L;
            if (diffMin < 0L) return "已结束";
            if (diffMin < 60L) return Math.max(1L, diffMin) + " 分钟后";
            long diffHours = diffMin / 60L;
            if (diffHours < 24L) return diffHours + " 小时后";
            long days = (t - startOfDay(new Date(nowMs)).getTimeInMillis()) / 86400000L;
            if (days == 1L) return "明天";
            if (days == 2L) return "后天";
            return days + " 天后";
        }
    }

    /** 考试倒计时列表 */
    public ArrayList<Exam> exams = new ArrayList<Exam>();

    /** 单节课仅本周临时调整与课程便签（下周自动恢复原课表，不污染基础课表） */
    public static class CoursePatch {
        public String room = "";
        public boolean cancelled = false;
        public String note = "";

        public boolean isEmpty() {
            return !cancelled
                    && (room == null || room.trim().length() == 0)
                    && (note == null || note.trim().length() == 0);
        }
    }

    /** key = week + ":" + courseId */
    public LinkedHashMap<String, CoursePatch> coursePatches = new LinkedHashMap<String, CoursePatch>();

    private final Context ctx;
    private final boolean skipSecrets;
    /** 敏感字段的加密存储键（会话 Cookie / 学号，都不进明文 JSON） */
    public static final String SK_HEADER = "sync_header";
    public static final String SK_ACCOUNT = "edu_account";
    /** 同步请求体：POST 方式时常带着 yhm/mm 等表单凭据，同样不能明文落盘 */
    public static final String SK_BODY = "sync_body";

    /* ================= 地址补全（救早期导入留下的相对路径） ================= */

    /**
     * 把「缺域名」的地址补成完整地址。
     *
     * 早期版本从教务页面抓课表接口，抓到的是页面自己用的相对路径，
     * 例如 /jwglxt/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151。存进去以后，
     * 每次请求都会被补成 https:///jwglxt/...——域名是空的，
     * 表现出来就是「域名解析失败」（v2.14）或「地址里没有域名」（v2.15）。
     *
     * base 传教务系统根地址（https://jwglxt.example.edu.cn/jwglxt/ 之类），
     * 取它的 scheme://host 来补。base 也给不出域名时原样返回，不乱改。
     */
    public static String fixUrl(String url, String base) {
        String u = url == null ? "" : url.trim();
        if (u.length() == 0) return "";
        String root = rootOf(base);
        if (root.length() == 0) return u;

        int p = u.indexOf("://");
        if (p > 0) {
            String rest = u.substring(p + 3);
            int slash = rest.indexOf('/');
            String host = slash >= 0 ? rest.substring(0, slash) : rest;
            int q = host.indexOf('?');
            if (q >= 0) host = host.substring(0, q);
            int h = host.indexOf('#');
            if (h >= 0) host = host.substring(0, h);
            if (host.length() > 0) return u;   // 本来就是完整地址，一个字都不动
            // https:///jwglxt/... 这种畸形：留下路径，换掉协议和空域名
            String path = slash >= 0 ? rest.substring(slash) : "";
            if (path.length() == 0 || path.charAt(0) != '/') path = "/" + path;
            return root + path;
        }
        // 相对路径：/jwglxt/kbcx/... 或 jwglxt/kbcx/...
        if (u.startsWith("/")) return root + u;
        return root + "/" + u;
    }

    /** 从任意地址里取出 scheme://host[:port]，取不到返回空串 */
    public static String rootOf(String base) {
        String b = base == null ? "" : base.trim();
        int p = b.indexOf("://");
        if (p <= 0) return "";
        int start = p + 3;
        int end = b.length();
        for (int i = start; i < b.length(); i++) {
            char c = b.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        if (end <= start) return "";
        return b.substring(0, end);
    }

    /** 地址里到底有没有域名（给人看的判断，和 fixUrl 配套） */
    public static boolean hasHost(String url) {
        String u = url == null ? "" : url.trim();
        int p = u.indexOf("://");
        if (p <= 0) return false;
        String rest = u.substring(p + 3);
        int i = 0;
        while (i < rest.length()) {
            char c = rest.charAt(i);
            if (c == '/' || c == '?' || c == '#') break;
            i++;
        }
        return i > 0;
    }

    /**
     * 请求头里的 Referer 也可能是相对路径（同一批老数据），一起补全。
     * 只改 Referer 那一行，Cookie 等原样保留。
     */
    public static String fixReferer(String headers, String base) {
        if (headers == null || headers.length() == 0) return headers == null ? "" : headers;
        String root = rootOf(base);
        if (root.length() == 0) return headers;
        String[] lines = headers.replace("\r", "").split("\n");
        StringBuilder sb = new StringBuilder();
        boolean changed = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int c = line.indexOf(':');
            String k = c > 0 ? line.substring(0, c).trim() : "";
            if ("referer".equalsIgnoreCase(k) || "referrer".equalsIgnoreCase(k)) {
                String v = line.substring(c + 1).trim();
                if (v.length() > 0 && !v.startsWith("http://") && !v.startsWith("https://")) {
                    String fixed = v.startsWith("/") ? root + v : root + "/" + v;
                    line = line.substring(0, c) + ": " + fixed;
                    changed = true;
                }
            }
            if (sb.length() > 0) sb.append("\n");
            sb.append(line);
        }
        return changed ? sb.toString() : headers;
    }

    /** 上次加密写入的值：没变化就不动 Keystore，避免调字号也去解密一次 */
    private String secHeaderCached = null;    private String secAccountCached = null;
    private String secBodyCached = null;
    /** 读到过明文的老数据，需要立刻重存一次把明文抹掉 */
    private boolean privacyClean = false;

    public Store(Context c) {
        this(c, false);
    }

    /** 供桌面小组件与提醒广播使用的轻量只读加载：跳过 Keystore 凭据解密，降低唤醒耗时与耗电 */
    public static Store forWidget(Context c) {
        return new Store(c, true);
    }

    private Store(Context c, boolean skipSecrets) {
        ctx = c == null ? null : c.getApplicationContext();
        this.skipSecrets = skipSecrets;
        ps = defPs();
        pe = defPe();
        termStart = fmt(monOf(new Date()).getTime());
        load();
    }

    /* ---------------- 作息方案 ---------------- */

    /**
     * 保证至少有一套方案。
     * 老数据（只有 ps/pe、没有 plans）在这里被包装成「夏季 5/1–9/30 / 冬季 10/1–4/30」两套，
     * 两套时间都沿用原有设定，行为与升级前完全一致，用户只需按需改其中一套。
     */
    private void ensurePlans() {
        if (plans.size() > 0) {
            for (int i = 0; i < plans.size(); i++) {
                Plan p = plans.get(i);
                if (p.ps == null || p.ps.length == 0) p.ps = ps.clone();
                if (p.pe == null || p.pe.length == 0) p.pe = pe.clone();
                // ps / pe 长度必须一致，否则逐节编辑会越界
                if (p.pe.length != p.ps.length) {
                    String[] n = new String[p.ps.length];
                    for (int k = 0; k < n.length; k++) {
                        n[k] = (k < p.pe.length && p.pe[k] != null) ? p.pe[k] : endFrom(p.ps[k], p.lessonMin);
                    }
                    p.pe = n;
                }
            }
            return;
        }
        String[] a = defPs(), b = defPe();
        String[] c = defWinterPs(), d = defWinterPe();
        plans.add(new Plan("夏季作息", 5, 1, 9, 30, a, b));
        plans.add(new Plan("冬季作息", 10, 1, 4, 30, c, d));
    }

    /**
     * 把老版本的出厂时间（08:00 那套）换成本次的官方作息。
     * 只替换「逐节与老出厂完全一致」的方案——用户自己调过的时间一律不动。
     */
    private boolean migrateSchedule() {
        if (scheduleVer >= 1) return false;
        boolean changed = false;
        for (int i = 0; i < plans.size(); i++) {
            Plan p = plans.get(i);
            if (!isOldDefault(p.ps, p.pe)) continue;
            boolean winter = winterTable(p);
            p.ps = (winter ? defWinterPs() : defPs());
            p.pe = (winter ? defWinterPe() : defPe());
            p.lessonMin = 45;
            changed = true;
        }
        scheduleVer = 1;
        return changed;
    }

    static boolean isOldDefault(String[] ps, String[] pe) {
        if (ps == null || pe == null || ps.length < OLD_PS.length || pe.length < OLD_PE.length) {
            return false;
        }
        for (int i = 0; i < OLD_PS.length; i++) {
            if (!OLD_PS[i].equals(ps[i]) || !OLD_PE[i].equals(pe[i])) return false;
        }
        return true;
    }

    /**
     * 这套方案对应的出厂时间表：看它覆盖了哪几个月。
     * 只覆盖冬季（跨年的 10/1–4/30）→ 冬时制；只覆盖夏季 → 夏时制；
     * 全年或都不覆盖 → 按今天属于哪个季节。
     */
    public static String[][] defTimesFor(Plan p) {
        return winterTable(p) ? new String[][]{defWinterPs(), defWinterPe()}
                : new String[][]{defPs(), defPe()};
    }

    /** 该方案该用冬时制表还是夏时制表 */
    public static boolean winterTable(Plan p) {
        boolean jan = p != null && p.covers(1, 15);
        boolean jul = p != null && p.covers(7, 15);
        if (jan && !jul) return true;
        if (jul && !jan) return false;
        int m = Calendar.getInstance().get(Calendar.MONTH) + 1;
        return m >= 10 || m <= 4;
    }

    /** 「冬时制」/「夏时制」，用于界面文案 */
    public static String defTableName(Plan p) {
        return winterTable(p) ? "冬时制" : "夏时制";
    }

    /** 把一套方案的时间恢复成出厂表（节数 10、每节 45 分钟） */
    public static void resetPlan(Plan p) {
        if (p == null) return;
        String[][] t = defTimesFor(p);
        p.ps = t[0];
        p.pe = t[1];
        p.lessonMin = 45;
    }

    /** 恢复出厂表之后需要同步节数（课程排得靠后时会自动补出来） */
    public void resetPlanAndFit(Plan p) {
        resetPlan(p);
        minSections = Math.max(1, p.ps.length);
        fitSections();
        save();
    }

    /** 某一天该用哪套作息 */
    public Plan planFor(Date d) {
        if (plans.isEmpty()) ensurePlans();
        Calendar c = Calendar.getInstance();
        c.setTime(d == null ? new Date() : d);
        return pickPlan(plans, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** 按「月/日」从方案列表里挑一套；都不覆盖时退回第一套 */
    public static Plan pickPlan(ArrayList<Plan> list, int month, int day) {
        if (list == null || list.isEmpty()) return null;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).covers(month, day)) return list.get(i);
        }
        return list.get(0);
    }

    /** 今天生效的作息 */
    public Plan planToday() {
        return planFor(new Date());
    }

    /** 把「今天生效的那套」同步到 ps/pe */
    public void syncPlan() {
        Plan p = planToday();
        if (p == null) return;
        ps = p.ps.clone();
        pe = p.pe.clone();
    }

    /** 课程实际用到的最大节次（没有课程时返回 0） */
    public int maxSection() {
        return maxSectionOf(courses);
    }

    public static int maxSectionOf(ArrayList<Course> list) {
        int m = 0;
        if (list == null) return 0;
        for (int i = 0; i < list.size(); i++) {
            Course c = list.get(i);
            if (c.to > m) m = c.to;
            if (c.from > m) m = c.from;
        }
        return m;
    }

    /** 一周视图要画多少行：作息节数与课程最大节次取大 */
    public int rows() {
        int m = maxSection();
        return m > ps.length ? m : ps.length;
    }

    /**
     * 把所有方案的节数统一到「用户设定值」和「课程实际需要」的较大者。
     * 这样默认 10 节，但课程排到第 11 节时会自动补出来，不会画到框外。
     */
    public void fitSections() {
        int need = Math.max(Math.max(1, minSections), maxSection());
        if (need > 20) need = 20;
        for (int i = 0; i < plans.size(); i++) {
            plans.get(i).setCount(need);
        }
        syncPlan();
    }

    private static void copyInto(String[] dst, String[] src) {
        for (int i = 0; i < dst.length; i++) {
            if (src != null && i < src.length && src[i] != null) dst[i] = src[i];
        }
    }

    /** 新增一套方案：日期范围默认全年，时间抄当前生效那套 */
    public Plan addPlan() {
        Plan cur = planToday();
        String[] a = cur != null ? cur.ps.clone() : ps.clone();
        String[] b = cur != null ? cur.pe.clone() : pe.clone();
        Plan p = new Plan("方案 " + (plans.size() + 1), 1, 1, 12, 31, a, b);
        plans.add(p);
        return p;
    }

    /** 两套方案日期范围重叠时返回提示语 */
    public String overlapHint(Plan self) {
        for (int i = 0; i < plans.size(); i++) {
            Plan o = plans.get(i);
            if (o == self) continue;
            if (overlaps(self, o)) {
                return "与「" + o.nameOr() + "」的日期范围重叠，重叠的日子按列表里靠前的方案算。";
            }
        }
        return "";
    }

    private static boolean overlaps(Plan x, Plan y) {
        for (int m = 1; m <= 12; m++) {
            for (int d = 1; d <= 31; d++) {
                if (x.covers(m, d) && y.covers(m, d)) return true;
            }
        }
        return false;
    }

    /* ---------------- 日期工具 ---------------- */

    private static final ThreadLocal<SimpleDateFormat> FMT_YMD = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        }
    };

    private static volatile String cachedTermKey = null;
    private static volatile long cachedTermMidnightMs = 0L;

    private static long termMidnightMs(String ts) {
        if (ts == null || ts.length() < 8) return startOfDay(new Date()).getTimeInMillis();
        if (ts.equals(cachedTermKey)) return cachedTermMidnightMs;
        long ms = startOfDay(parseDate(ts)).getTimeInMillis();
        cachedTermMidnightMs = ms;
        cachedTermKey = ts;
        return ms;
    }

    public static String fmt(Date d) {
        return FMT_YMD.get().format(d);
    }

    public static Date parseDate(String s) {
        try {
            if (s == null || s.length() < 8) return new Date();
            return FMT_YMD.get().parse(s);
        } catch (Exception e) {
            return new Date();
        }
    }

    /** 归一到当天 0 点 */
    public static Calendar startOfDay(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    /** 该日期所在周的周一（0 点） */
    public static Calendar monOf(Date d) {
        Calendar c = startOfDay(d);
        int dow = c.get(Calendar.DAY_OF_WEEK);
        int shift = (dow == Calendar.SUNDAY) ? 6 : dow - 2;
        c.add(Calendar.DAY_OF_MONTH, -shift);
        return c;
    }

    /** 1=周一 … 7=周日 */
    public static int dayIndex(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        int dow = c.get(Calendar.DAY_OF_WEEK);
        return dow == Calendar.SUNDAY ? 7 : dow - 1;
    }

    public int weekOf(Date d) {
        long mMs = termMidnightMs(termStart);
        Calendar t = startOfDay(d);
        long diff = Math.round((t.getTimeInMillis() - mMs) / 86400000.0);
        return (int) Math.floor(diff / 7.0) + 1;
    }

    /** 第 week 周、星期 day（1=周一）对应的具体日期 */
    public Date dateOf(int week, int day) {
        return dateOf(termStart, week, day);
    }

    public static Date dateOf(String termStart, int week, int day) {
        Calendar m = Calendar.getInstance();
        m.setTimeInMillis(termMidnightMs(termStart));
        m.add(Calendar.DAY_OF_MONTH, (Math.max(1, week) - 1) * 7 + Math.max(0, day - 1));
        return m.getTime();
    }

    /** 「11/9」这种月/日文本 */
    public static String mdText(Date d) {
        if (d == null) return "";
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        return (c.get(Calendar.MONTH) + 1) + "/" + c.get(Calendar.DAY_OF_MONTH);
    }

    public boolean inTerm(int w) {
        return w >= 1 && w <= totalWeeks;
    }

    /** 零分配时间解析（"08:30" → 510），避免热路径正则 split 产生垃圾对象 */
    public static int minOf(String hm) {
        if (hm == null) return 0;
        int len = hm.length();
        if (len == 0) return 0;
        int colon = hm.indexOf(':');
        if (colon < 0) return parseDigits(hm, 0, len) * 60;
        int h = parseDigits(hm, 0, colon);
        int m = parseDigits(hm, colon + 1, len);
        return h * 60 + m;
    }

    private static int parseDigits(String s, int start, int end) {
        int val = 0;
        boolean seen = false;
        for (int i = start; i < end; i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') {
                val = val * 10 + (ch - '0');
                seen = true;
            } else if (seen) {
                break;
            }
        }
        return val;
    }

    public static String hhmm(int min) {
        if (min < 0) min = 0;
        return String.format(Locale.US, "%02d:%02d", (min / 60) % 24, min % 60);
    }

    /** 开始时间 + 时长（分钟）→ 结束时间 */
    public static String endFrom(String start, int lessonMin) {
        return hhmm(minOf(start) + Math.max(1, Math.min(300, lessonMin)));
    }

    public static String human(int min) {
        if (min < 1) return "不到 1 分钟";
        if (min < 60) return min + " 分钟";
        int h = min / 60, m = min % 60;
        return m == 0 ? h + " 小时" : h + " 小时 " + m + " 分";
    }

    /* ---------------- 课程工具 ---------------- */

    public int startMin(Course c) {
        int i = Math.max(0, Math.min(ps.length - 1, c.from - 1));
        return minOf(ps[i]);
    }

    public int endMin(Course c) {
        int i = Math.max(0, Math.min(pe.length - 1, c.to - 1));
        return minOf(pe[i]);
    }

    public String timeText(Course c) {
        int a = Math.max(0, Math.min(ps.length - 1, c.from - 1));
        int b = Math.max(0, Math.min(pe.length - 1, c.to - 1));
        return ps[a] + " – " + pe[b];
    }

    public static String periodText(Course c) {
        return c.from == c.to ? ("第 " + c.from + " 节") : ("第 " + c.from + "-" + c.to + " 节");
    }

    /**
     * 保存前查冲突：同一天、节次区间相交、周次有交集，就算撞了。
     * @param c      要保存的课
     * @param ignore 编辑原来的那门课（要跳过它自己）
     * @return 撞上的那门课的名字；没撞返回 null
     */
    public String clashOf(Course c, Course ignore) {
        for (int i = 0; i < courses.size(); i++) {
            Course o = courses.get(i);
            if (o == c) continue;
            if (ignore != null && (o == ignore || o.id.equals(ignore.id))) continue;
            if (o.day != c.day) continue;
            if (o.from > c.to || o.to < c.from) continue;
            if (!weekShare(o, c)) continue;
            return o.name;
        }
        return null;
    }

    /** 两门课的周次是否有交集（空 weeks 当作「每周都有」） */
    private static boolean weekShare(Course a, Course b) {
        if (a.weeks.length == 0 || b.weeks.length == 0) return true;
        for (int i = 0; i < a.weeks.length; i++) {
            if (b.hasWeek(a.weeks[i])) return true;
        }
        return false;
    }

    public ArrayList<Course> coursesOn(int day, int week) {
        if (dayOverrides.isEmpty()) return rawCoursesOn(day, week);
        String dateKey = fmt(dateOf(week, day));
        String rule = dayOverrides.get(dateKey);
        if (rule != null) {
            String trimmed = rule.trim();
            if ("OFF".equalsIgnoreCase(trimmed) || trimmed.length() == 0) {
                return new ArrayList<Course>();
            }
            if (trimmed.startsWith("DAY:")) {
                try {
                    int targetDay = Integer.parseInt(trimmed.substring(4).trim());
                    if (targetDay >= 1 && targetDay <= 7) {
                        return rawCoursesOn(targetDay, week);
                    }
                } catch (Exception ignored) {
                }
            } else if (trimmed.length() >= 8) {
                Date srcDate = parseDate(trimmed);
                int srcWeek = weekOf(srcDate);
                int srcDay = dayIndex(srcDate);
                if (inTerm(srcWeek)) {
                    return rawCoursesOn(srcDay, srcWeek);
                }
                return new ArrayList<Course>();
            }
        }
        return rawCoursesOn(day, week);
    }

    /** 不经调休覆写的原始周课表查询 */
    public ArrayList<Course> rawCoursesOn(int day, int week) {
        ArrayList<Course> out = new ArrayList<Course>();
        for (int i = 0; i < courses.size(); i++) {
            Course c = courses.get(i);
            if (c.day == day && c.hasWeek(week)) out.add(c);
        }
        for (int i = 0; i < out.size(); i++) {
            for (int j = i + 1; j < out.size(); j++) {
                if (out.get(j).from < out.get(i).from) {
                    Course t = out.get(i);
                    out.set(i, out.get(j));
                    out.set(j, t);
                }
            }
        }
        return out;
    }

    public String overrideOn(int day, int week) {
        return dayOverrides.get(fmt(dateOf(week, day)));
    }

    public void setDayOverride(String dateStr, String rule) {
        if (dateStr == null || dateStr.trim().length() < 8) return;
        dayOverrides.put(dateStr.trim(), rule == null ? "OFF" : rule.trim());
    }

    public void removeDayOverride(String dateStr) {
        if (dateStr == null) return;
        dayOverrides.remove(dateStr.trim());
    }

    public static String overrideLabel(String rule) {
        if (rule == null || rule.trim().length() == 0 || "OFF".equalsIgnoreCase(rule.trim())) {
            return "放假停课";
        }
        String t = rule.trim();
        if (t.startsWith("DAY:")) {
            try {
                int d = Integer.parseInt(t.substring(4).trim());
                if (d >= 1 && d <= 7) return "按" + DAY_NAME[d - 1] + "课表上课";
            } catch (Exception ignored) {
            }
        }
        return "按 " + t + " 课表上课";
    }

    /* ---------------- 多课表档案 ---------------- */

    public int profileCount() {
        return 1 + profiles.size();
    }

    private ScheduleProfile snapshotCurrent() {
        ScheduleProfile p = new ScheduleProfile();
        p.id = activeProfileId != null && activeProfileId.length() > 0 ? activeProfileId : "default";
        p.name = activeProfileName != null && activeProfileName.length() > 0 ? activeProfileName : "我的课表";
        p.termStart = termStart;
        p.totalWeeks = totalWeeks;
        for (int i = 0; i < courses.size(); i++) p.courses.add(courses.get(i).copy());
        p.dayOverrides.putAll(dayOverrides);
        p.coursePatches = copyPatches(coursePatches);
        return p;
    }

    private void applyProfile(ScheduleProfile p) {
        activeProfileId = p.id;
        activeProfileName = p.name;
        if (p.termStart != null && p.termStart.length() >= 8) termStart = p.termStart;
        totalWeeks = Math.max(1, Math.min(30, p.totalWeeks));
        courses.clear();
        for (int i = 0; i < p.courses.size(); i++) courses.add(p.courses.get(i).copy());
        dayOverrides.clear();
        if (p.dayOverrides != null) dayOverrides.putAll(p.dayOverrides);
        coursePatches.clear();
        if (p.coursePatches != null) coursePatches.putAll(copyPatches(p.coursePatches));
        demo = false;
        fitSections();
    }

    private static LinkedHashMap<String, CoursePatch> copyPatches(LinkedHashMap<String, CoursePatch> src) {
        LinkedHashMap<String, CoursePatch> out = new LinkedHashMap<String, CoursePatch>();
        if (src == null) return out;
        for (Map.Entry<String, CoursePatch> e : src.entrySet()) {
            CoursePatch v = e.getValue();
            if (v == null || v.isEmpty()) continue;
            CoursePatch cp = new CoursePatch();
            cp.room = v.room;
            cp.cancelled = v.cancelled;
            cp.note = v.note;
            out.put(e.getKey(), cp);
        }
        return out;
    }

    public ScheduleProfile createProfile(String name, boolean copyCurrent) {
        String cleanName = (name == null || name.trim().length() == 0)
                ? ("课表 " + (profileCount() + 1)) : name.trim();
        profiles.add(snapshotCurrent());
        ScheduleProfile created = new ScheduleProfile();
        created.id = "p" + System.currentTimeMillis();
        created.name = cleanName;
        created.termStart = termStart;
        created.totalWeeks = totalWeeks;
        if (copyCurrent) {
            for (int i = 0; i < courses.size(); i++) created.courses.add(courses.get(i).copy());
            created.dayOverrides.putAll(dayOverrides);
            created.coursePatches = copyPatches(coursePatches);
        }
        applyProfile(created);
        save();
        return created;
    }

    public boolean switchProfile(String targetId) {
        if (targetId == null || targetId.equals(activeProfileId)) return false;
        int idx = -1;
        for (int i = 0; i < profiles.size(); i++) {
            if (targetId.equals(profiles.get(i).id)) {
                idx = i;
                break;
            }
        }
        if (idx < 0) return false;
        ScheduleProfile target = profiles.remove(idx);
        profiles.add(snapshotCurrent());
        applyProfile(target);
        save();
        return true;
    }

    public void renameActiveProfile(String name) {
        if (name == null || name.trim().length() == 0) return;
        activeProfileName = name.trim();
        save();
    }

    public boolean deleteProfile(String targetId) {
        if (targetId == null) return false;
        if (targetId.equals(activeProfileId)) {
            if (profiles.isEmpty()) return false;
            ScheduleProfile next = profiles.remove(0);
            applyProfile(next);
            save();
            return true;
        }
        for (int i = 0; i < profiles.size(); i++) {
            if (targetId.equals(profiles.get(i).id)) {
                profiles.remove(i);
                save();
                return true;
            }
        }
        return false;
    }

    /* ---------------- 考试倒计时 ---------------- */

    /** 返回尚未结束（开始后 2 小时内仍显示）的考试，按时间由近到远排序 */
    public ArrayList<Exam> upcomingExams(long nowMs) {
        ArrayList<Exam> out = new ArrayList<Exam>();
        long cutoff = nowMs - 2L * 3600L * 1000L;
        for (int i = 0; i < exams.size(); i++) {
            Exam ex = exams.get(i);
            if (ex.timeMs() >= cutoff) out.add(ex);
        }
        for (int i = 0; i < out.size(); i++) {
            for (int j = i + 1; j < out.size(); j++) {
                if (out.get(j).timeMs() < out.get(i).timeMs()) {
                    Exam t = out.get(i);
                    out.set(i, out.get(j));
                    out.set(j, t);
                }
            }
        }
        return out;
    }

    private static int examSeq = 0;

    public void addExam(String name, String dateTime, String room, String seat) {
        Exam ex = new Exam();
        ex.id = "ex" + System.currentTimeMillis() + "_" + (++examSeq);
        ex.name = name == null ? "" : name.trim();
        ex.dateTime = dateTime == null ? "" : dateTime.trim();
        ex.room = room == null ? "" : room.trim();
        ex.seat = seat == null ? "" : seat.trim();
        exams.add(ex);
    }

    public boolean removeExam(String id) {
        if (id == null) return false;
        for (int i = 0; i < exams.size(); i++) {
            if (id.equals(exams.get(i).id)) {
                exams.remove(i);
                return true;
            }
        }
        return false;
    }

    public static String patchKey(String courseId, int week) {
        return week + ":" + (courseId == null ? "" : courseId);
    }

    public CoursePatch patchOf(String courseId, int week) {
        if (courseId == null || courseId.length() == 0 || week < 1) return null;
        return coursePatches.get(patchKey(courseId, week));
    }

    public CoursePatch patchOf(Course c, int week) {
        return c == null ? null : patchOf(c.id, week);
    }

    public void setCoursePatch(String courseId, int week, String room, boolean cancelled, String note) {
        if (courseId == null || courseId.length() == 0 || week < 1) return;
        CoursePatch p = new CoursePatch();
        p.room = room == null ? "" : room.trim();
        p.cancelled = cancelled;
        p.note = note == null ? "" : note.trim();
        String key = patchKey(courseId, week);
        if (p.isEmpty()) coursePatches.remove(key);
        else coursePatches.put(key, p);
    }

    public void setCoursePatch(Course c, int week, String room, boolean cancelled, String note) {
        if (c == null) return;
        setCoursePatch(c.id, week, room, cancelled, note);
    }

    public String effectiveRoom(Course c, int week) {
        if (c == null) return "";
        CoursePatch p = patchOf(c.id, week);
        if (p != null && p.room.length() > 0) return p.room;
        return c.room == null ? "" : c.room;
    }

    public boolean isCancelled(Course c, int week) {
        if (c == null) return false;
        CoursePatch p = patchOf(c.id, week);
        return p != null && p.cancelled;
    }

    public String noteOf(Course c, int week) {
        if (c == null) return "";
        CoursePatch p = patchOf(c.id, week);
        return p == null ? "" : p.note;
    }

    /** 删除课程时清理其关联的所有单周临时调整，避免残留无效键 */
    public void clearPatchesFor(String courseId) {
        if (courseId == null || courseId.length() == 0) return;
        String suffix = ":" + courseId;
        Iterator<String> it = coursePatches.keySet().iterator();
        while (it.hasNext()) {
            if (it.next().endsWith(suffix)) it.remove();
        }
    }

    /** 通过好友分享口令导入为独立对比课表档案（不覆盖当前正在使用的课表） */
    public ScheduleProfile importDecodedProfile(ScheduleCodec.Decoded d, String customName) {
        ScheduleProfile p = new ScheduleProfile();
        p.id = "pf" + System.currentTimeMillis();
        String nm = (customName != null && customName.trim().length() > 0)
                ? customName.trim()
                : (d.name.equals(activeProfileName) ? (d.name + "（好友）") : d.name);
        p.name = nm;
        p.termStart = (d.termStart != null && d.termStart.length() >= 8) ? d.termStart : termStart;
        p.totalWeeks = d.totalWeeks > 0 ? d.totalWeeks : totalWeeks;
        p.courses = new ArrayList<Course>();
        if (d.courses != null) {
            for (int i = 0; i < d.courses.size(); i++) p.courses.add(d.courses.get(i).copy());
        }
        p.dayOverrides = new LinkedHashMap<String, String>();
        profiles.add(p);
        save();
        return p;
    }

    public Course byId(String id) {
        for (int i = 0; i < courses.size(); i++) {
            if (courses.get(i).id.equals(id)) return courses.get(i);
        }
        return null;
    }

    public NextUp nextUp(Date now) {
        int nowMin = 0;
        Calendar nc = Calendar.getInstance();
        nc.setTime(now);
        nowMin = nc.get(Calendar.HOUR_OF_DAY) * 60 + nc.get(Calendar.MINUTE);
        for (int k = 0; k <= 8; k++) {
            Calendar d = startOfDay(now);
            d.add(Calendar.DAY_OF_MONTH, k);
            int w = weekOf(d.getTime());
            if (!inTerm(w)) continue;
            ArrayList<Course> list = coursesOn(dayIndex(d.getTime()), w);
            for (int i = 0; i < list.size(); i++) {
                Course c = list.get(i);
                if (isCancelled(c, w)) continue;
                if (k == 0 && endMin(c) <= nowMin) continue;
                return new NextUp(c, k);
            }
        }
        return null;
    }

    public String weeksText(Course c) {
        if (c.weeks.length == 0) return "-";
        if (c.weeks.length == totalWeeks) return "全学期 1-" + totalWeeks + " 周";
        boolean odd = true, even = true;
        for (int i = 0; i < c.weeks.length; i++) {
            if (c.weeks[i] % 2 == 0) odd = false;
            else even = false;
        }
        String base = c.weeks[0] + "-" + c.weeks[c.weeks.length - 1] + " 周";
        if (odd) return base + " 单周";
        if (even) return base + " 双周";
        return base;
    }

    /* ---------------- 持久化 ---------------- */

    private SharedPreferences sp() {
        return ctx.getSharedPreferences("kcb", Context.MODE_PRIVATE);
    }

    /** 敏感值写进 Keystore 加密存储；值没变就跳过（不重复动芯片） */
    private void saveSecret(String name, String v) {
        String cached = SK_HEADER.equals(name) ? secHeaderCached
                : SK_BODY.equals(name) ? secBodyCached : secAccountCached;
        if (cached != null && cached.equals(v)) return;
        if (v == null || v.length() == 0) SecureStore.clear(ctx, name);
        else SecureStore.put(ctx, name, v);
        String nv = v == null ? "" : v;
        if (SK_HEADER.equals(name)) secHeaderCached = nv;
        else if (SK_BODY.equals(name)) secBodyCached = nv;
        else secAccountCached = nv;
    }

    /** 清掉所有本地数据（课表、作息、凭据、网页痕迹），回到刚装好的状态 */
    public void wipeAll() {
        try {
            sp().edit().clear().commit();
        } catch (Throwable t) {
            /* 忽略 */
        }
        SecureStore.wipe(ctx);
        Privacy.clearWebData();
        syncHeader = "";
        account = "";
        secHeaderCached = "";
        secAccountCached = "";
        secBodyCached = "";
        syncBody = "";
        autoLogin = false;
        autoSync = false;
        syncUrl = "";
        courses.clear();
        coursePatches.clear();
        demo = true;
    }

    /** 格子长宽倍数只允许放大：100%–250%，坏数据一律回到 100% */
    public static int clampScale(int pct) {
        if (pct < 100) return 100;
        if (pct > 250) return 250;
        return pct;
    }

    public void save() {
        try {
            JSONObject o = new JSONObject();
            o.put("termStart", termStart);
            o.put("totalWeeks", totalWeeks);
            o.put("weekTimeSize", weekTimeSize);
            o.put("weekCourseSize", weekCourseSize);
            o.put("weekHeadSize", weekHeadSize);
            o.put("weekRowScale", weekRowScale);
            o.put("weekColScale", weekColScale);
            o.put("widgetSize", widgetSize);
            o.put("widgetStyle", widgetStyle);
            o.put("widgetPad", widgetPad);
            o.put("widgetVPos", widgetVPos);
            o.put("widgetAlign", widgetAlign);
            o.put("widgetDiv", widgetDiv);
            o.put("widgetNext", widgetNext);
            o.put("secureScreen", secureScreen);
            o.put("minSections", minSections);
            o.put("scheduleVer", scheduleVer);
            JSONArray a1 = new JSONArray();
            for (int i = 0; i < ps.length; i++) a1.put(ps[i]);
            JSONArray a2 = new JSONArray();
            for (int i = 0; i < pe.length; i++) a2.put(pe[i]);
            o.put("ps", a1);
            o.put("pe", a2);
            JSONArray pa = new JSONArray();
            for (int i = 0; i < plans.size(); i++) {
                Plan p = plans.get(i);
                JSONObject j = new JSONObject();
                j.put("name", p.name);
                j.put("fm", p.fm);
                j.put("fd", p.fd);
                j.put("tm", p.tm);
                j.put("td", p.td);
                j.put("lessonMin", p.lessonMin);
                JSONArray x1 = new JSONArray();
                for (int k = 0; k < p.ps.length; k++) x1.put(p.ps[k]);
                JSONArray x2 = new JSONArray();
                for (int k = 0; k < p.pe.length; k++) x2.put(p.pe[k]);
                j.put("ps", x1);
                j.put("pe", x2);
                pa.put(j);
            }
            o.put("plans", pa);
            o.put("demo", demo);
            o.put("syncUrl", syncUrl);
            // 会话 Cookie / 学号不写进明文 JSON，改成 Keystore 加密后单独存
            if (!skipSecrets) {
                saveSecret(SK_HEADER, syncHeader);
                saveSecret(SK_ACCOUNT, account);
                saveSecret(SK_BODY, syncBody);
            }
            o.put("syncHeader", "");
            o.put("syncBody", "");
            o.put("autoSync", autoSync);
            o.put("autoLogin", autoLogin);
            o.put("account", "");
            o.put("lastAutoLogin", lastAutoLogin);
            o.put("lastSync", lastSync);
            o.put("lastSyncCount", lastSyncCount);
            o.put("updateUrl", updateUrl);
            o.put("autoUpdateCheck", autoUpdateCheck);
            o.put("skipUpdateCode", skipUpdateCode);
            o.put("skipUpdateAt", skipUpdateAt);
            o.put("importUrl", importUrl);
            o.put("syncMethod", syncMethod);
            o.put("eduBase", eduBase);
            o.put("eduXnm", eduXnm);
            o.put("eduXqm", eduXqm);
            o.put("reminderMinutes", reminderMinutes);
            o.put("showGhostCourses", showGhostCourses);
            o.put("activeProfileId", activeProfileId);
            o.put("activeProfileName", activeProfileName);
            o.put("dayOverrides", overridesToJson(dayOverrides));
            o.put("profiles", profilesToJson(profiles));
            o.put("exams", examsToJson(exams));
            o.put("coursePatches", patchesToJson(coursePatches));
            o.put("courses", coursesToJson(courses));
            sp().edit().putString("data", o.toString()).apply();
        } catch (Exception e) {
            /* ignore */
        }
        // 数据一变，把桌面卡片重绘与课前提醒闹钟移到后台单线程防抖队列，彻底不阻塞 UI 主线程
        if (ctx != null && !skipSecrets) {
            refreshSideEffectsAsync(ctx);
        }
    }

    private static final Object BG_LOCK = new Object();
    private static ScheduledExecutorService bgExec;
    private static ScheduledFuture<?> pendingRefresh;

    /** 后台单线程 + 180ms 防抖刷新桌面小组件与课前提醒，避免主线程绘制 Bitmap / Binder IPC 掉帧 */
    public static void refreshSideEffectsAsync(Context c) {
        if (c == null) return;
        final Context appCtx = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        synchronized (BG_LOCK) {
            if (bgExec == null) {
                bgExec = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "kcb-bg-sync");
                        t.setDaemon(true);
                        t.setPriority(Thread.NORM_PRIORITY - 1);
                        return t;
                    }
                });
            }
            if (pendingRefresh != null) pendingRefresh.cancel(false);
            pendingRefresh = bgExec.schedule(new Runnable() {
                @Override
                public void run() {
                    try {
                        WidgetProvider.refresh(appCtx);
                    } catch (Throwable t) {
                        /* 卡片刷新失败不能影响存盘 */
                    }
                    try {
                        ReminderReceiver.schedule(appCtx, null);
                    } catch (Throwable t) {
                        /* 提醒调度失败不能影响存盘 */
                    }
                }
            }, 180L, TimeUnit.MILLISECONDS);
        }
    }

    private static JSONArray coursesToJson(ArrayList<Course> list) throws Exception {
        JSONArray cs = new JSONArray();
        for (int i = 0; i < list.size(); i++) {
            Course c = list.get(i);
            JSONObject j = new JSONObject();
            j.put("id", c.id);
            j.put("name", c.name);
            j.put("teacher", c.teacher);
            j.put("room", c.room);
            j.put("color", c.color);
            j.put("day", c.day);
            j.put("from", c.from);
            j.put("to", c.to);
            JSONArray w = new JSONArray();
            for (int k = 0; k < c.weeks.length; k++) w.put(c.weeks[k]);
            j.put("weeks", w);
            cs.put(j);
        }
        return cs;
    }

    private static ArrayList<Course> coursesFromJson(JSONArray cs) throws Exception {
        ArrayList<Course> out = new ArrayList<Course>();
        if (cs == null) return out;
        for (int i = 0; i < cs.length(); i++) {
            JSONObject j = cs.getJSONObject(i);
            Course c = new Course();
            c.id = j.optString("id", "c" + i);
            c.name = j.optString("name", "");
            c.teacher = j.optString("teacher", "");
            c.room = j.optString("room", "");
            c.color = j.optString("color", COLORS[i % COLORS.length]);
            c.day = j.optInt("day", 1);
            c.from = j.optInt("from", 1);
            c.to = j.optInt("to", c.from);
            JSONArray w = j.optJSONArray("weeks");
            if (w != null) {
                c.weeks = new int[w.length()];
                for (int k = 0; k < w.length(); k++) c.weeks[k] = w.getInt(k);
            }
            out.add(c);
        }
        return out;
    }

    private static JSONObject overridesToJson(LinkedHashMap<String, String> map) throws Exception {
        JSONObject jo = new JSONObject();
        for (Map.Entry<String, String> entry : map.entrySet()) {
            jo.put(entry.getKey(), entry.getValue());
        }
        return jo;
    }

    private static LinkedHashMap<String, String> overridesFromJson(JSONObject jo) {
        LinkedHashMap<String, String> out = new LinkedHashMap<String, String>();
        if (jo == null) return out;
        Iterator<String> it = jo.keys();
        while (it.hasNext()) {
            String k = it.next();
            String v = jo.optString(k, "OFF");
            if (k != null && k.trim().length() >= 8) out.put(k.trim(), v);
        }
        return out;
    }

    private static JSONArray profilesToJson(ArrayList<ScheduleProfile> list) throws Exception {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.size(); i++) {
            ScheduleProfile p = list.get(i);
            JSONObject j = new JSONObject();
            j.put("id", p.id);
            j.put("name", p.name);
            j.put("termStart", p.termStart);
            j.put("totalWeeks", p.totalWeeks);
            j.put("courses", coursesToJson(p.courses));
            j.put("dayOverrides", overridesToJson(p.dayOverrides));
            if (p.coursePatches != null && !p.coursePatches.isEmpty()) {
                j.put("coursePatches", patchesToJson(p.coursePatches));
            }
            arr.put(j);
        }
        return arr;
    }

    private static ArrayList<ScheduleProfile> profilesFromJson(JSONArray arr) throws Exception {
        ArrayList<ScheduleProfile> out = new ArrayList<ScheduleProfile>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject j = arr.optJSONObject(i);
            if (j == null) continue;
            ScheduleProfile p = new ScheduleProfile();
            p.id = j.optString("id", "p" + i);
            p.name = j.optString("name", "课表 " + (i + 2));
            p.termStart = j.optString("termStart", "");
            p.totalWeeks = j.optInt("totalWeeks", 18);
            p.courses = coursesFromJson(j.optJSONArray("courses"));
            p.dayOverrides = overridesFromJson(j.optJSONObject("dayOverrides"));
            p.coursePatches = patchesFromJson(j.optJSONObject("coursePatches"));
            out.add(p);
        }
        return out;
    }

    private static JSONObject patchesToJson(LinkedHashMap<String, CoursePatch> map) throws Exception {
        JSONObject jo = new JSONObject();
        for (Map.Entry<String, CoursePatch> entry : map.entrySet()) {
            CoursePatch p = entry.getValue();
            if (p == null || p.isEmpty()) continue;
            JSONObject item = new JSONObject();
            if (p.room != null && p.room.length() > 0) item.put("r", p.room);
            if (p.cancelled) item.put("x", true);
            if (p.note != null && p.note.length() > 0) item.put("n", p.note);
            jo.put(entry.getKey(), item);
        }
        return jo;
    }

    private static LinkedHashMap<String, CoursePatch> patchesFromJson(JSONObject jo) {
        LinkedHashMap<String, CoursePatch> out = new LinkedHashMap<String, CoursePatch>();
        if (jo == null) return out;
        Iterator<String> it = jo.keys();
        while (it.hasNext()) {
            String k = it.next();
            JSONObject item = jo.optJSONObject(k);
            if (item == null) continue;
            CoursePatch p = new CoursePatch();
            p.room = item.optString("r", "").trim();
            p.cancelled = item.optBoolean("x", false);
            p.note = item.optString("n", "").trim();
            if (!p.isEmpty()) out.put(k, p);
        }
        return out;
    }

    private static JSONArray examsToJson(ArrayList<Exam> list) throws Exception {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < list.size(); i++) {
            Exam ex = list.get(i);
            JSONObject j = new JSONObject();
            j.put("id", ex.id);
            j.put("name", ex.name);
            j.put("dateTime", ex.dateTime);
            j.put("room", ex.room);
            j.put("seat", ex.seat);
            arr.put(j);
        }
        return arr;
    }

    private static ArrayList<Exam> examsFromJson(JSONArray arr) {
        ArrayList<Exam> out = new ArrayList<Exam>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject j = arr.optJSONObject(i);
            if (j == null) continue;
            Exam ex = new Exam();
            ex.id = j.optString("id", "ex" + i);
            ex.name = j.optString("name", "");
            ex.dateTime = j.optString("dateTime", "");
            ex.room = j.optString("room", "");
            ex.seat = j.optString("seat", "");
            if (ex.name.length() > 0 && ex.dateTime.length() >= 10) out.add(ex);
        }
        return out;
    }

    public void load() {
        if (ctx == null) return;     // 桌面单测里没有 Context，只取默认字段
        String raw = sp().getString("data", null);
        if (raw == null) {
            sample();
            ensurePlans();
            migrateSchedule();
            fitSections();
            save();
            return;
        }
        try {
            JSONObject o = new JSONObject(raw);
            termStart = o.optString("termStart", termStart);
            totalWeeks = o.optInt("totalWeeks", 18);
            weekTimeSize = o.optInt("weekTimeSize", 100);
            weekCourseSize = o.optInt("weekCourseSize", 100);
            weekHeadSize = o.optInt("weekHeadSize", 100);
            if (weekTimeSize < 60 || weekTimeSize > 200) weekTimeSize = 100;
            if (weekCourseSize < 60 || weekCourseSize > 200) weekCourseSize = 100;
            if (weekHeadSize < 60 || weekHeadSize > 200) weekHeadSize = 100;
            weekRowScale = clampScale(o.optInt("weekRowScale", 100));
            weekColScale = clampScale(o.optInt("weekColScale", 100));
            widgetSize = Widget.clampSize(o.optInt("widgetSize", 100));
            widgetStyle = Widget.clampStyle(o.optInt("widgetStyle", 0));
            widgetPad = Widget.clampPad(o.optInt("widgetPad", 1));
            widgetVPos = Widget.clampVPos(o.optInt("widgetVPos", 1));
            widgetAlign = Widget.clampAlign(o.optInt("widgetAlign", 0));
            widgetDiv = Widget.clampDiv(o.optInt("widgetDiv", 0));
            widgetNext = Widget.clampNext(o.optInt("widgetNext", 0));
            secureScreen = o.optBoolean("secureScreen", false);
            minSections = o.optInt("minSections", 10);
            scheduleVer = o.optInt("scheduleVer", 0);
            demo = o.optBoolean("demo", false);
            syncUrl = o.optString("syncUrl", o.optString("apiUrl", ""));
            // 凭据优先取加密存储；桌面小组件轻量加载模式跳过 Keystore 解密以降低唤醒耗电
            if (!skipSecrets) {
                String plainHeader = o.optString("syncHeader", o.optString("apiHeader", ""));
                String plainAccount = o.optString("account", "");
                if (plainHeader.length() > 0) {
                    SecureStore.put(ctx, SK_HEADER, plainHeader);
                    syncHeader = plainHeader;
                    privacyClean = true;
                } else {
                    syncHeader = SecureStore.get(ctx, SK_HEADER);
                }
                if (plainAccount.length() > 0) {
                    SecureStore.put(ctx, SK_ACCOUNT, plainAccount);
                    account = plainAccount;
                    privacyClean = true;
                } else {
                    account = SecureStore.get(ctx, SK_ACCOUNT);
                }
                String plainBody = o.optString("syncBody", "");
                if (plainBody.length() > 0) {
                    SecureStore.put(ctx, SK_BODY, plainBody);
                    syncBody = plainBody;
                    privacyClean = true;
                } else {
                    syncBody = SecureStore.get(ctx, SK_BODY);
                }
                secHeaderCached = syncHeader;
                secAccountCached = account;
                secBodyCached = syncBody;
            }
            autoSync = o.optBoolean("autoSync", true);
            autoLogin = o.optBoolean("autoLogin", false);
            lastAutoLogin = o.optLong("lastAutoLogin", 0L);
            lastSync = o.optLong("lastSync", 0L);
            lastSyncCount = o.optInt("lastSyncCount", 0);
            updateUrl = o.optString("updateUrl", Updater.DEFAULT_UPDATE_URL);
            if (updateUrl.length() == 0) updateUrl = Updater.DEFAULT_UPDATE_URL;
            autoUpdateCheck = o.optBoolean("autoUpdateCheck", true);
            skipUpdateCode = o.optInt("skipUpdateCode", 0);
            skipUpdateAt = o.optLong("skipUpdateAt", 0L);
            importUrl = o.optString("importUrl", "");
            syncMethod = o.optString("syncMethod", "GET");
            eduBase = o.optString("eduBase", "");
            eduXnm = o.optInt("eduXnm", 0);
            eduXqm = o.optInt("eduXqm", 3);
            reminderMinutes = Math.max(0, Math.min(60, o.optInt("reminderMinutes", 0)));
            showGhostCourses = o.optBoolean("showGhostCourses", false);
            activeProfileId = o.optString("activeProfileId", "default");
            if (activeProfileId.length() == 0) activeProfileId = "default";
            activeProfileName = o.optString("activeProfileName", "我的课表");
            if (activeProfileName.length() == 0) activeProfileName = "我的课表";
            dayOverrides = overridesFromJson(o.optJSONObject("dayOverrides"));
            profiles = profilesFromJson(o.optJSONArray("profiles"));
            exams = examsFromJson(o.optJSONArray("exams"));
            coursePatches = patchesFromJson(o.optJSONObject("coursePatches"));
            JSONArray a1 = o.optJSONArray("ps");
            if (a1 != null && a1.length() == ps.length) {
                for (int i = 0; i < a1.length(); i++) ps[i] = a1.getString(i);
            }
            JSONArray a2 = o.optJSONArray("pe");
            if (a2 != null && a2.length() == pe.length) {
                for (int i = 0; i < a2.length(); i++) pe[i] = a2.getString(i);
            }
            plans.clear();
            JSONArray pa = o.optJSONArray("plans");
            if (pa != null) {
                for (int i = 0; i < pa.length(); i++) {
                    JSONObject j = pa.optJSONObject(i);
                    if (j == null) continue;
                    Plan p = new Plan();
                    p.name = j.optString("name", "方案 " + (i + 1));
                    p.fm = j.optInt("fm", 1);
                    p.fd = j.optInt("fd", 1);
                    p.tm = j.optInt("tm", 12);
                    p.td = j.optInt("td", 31);
                    p.lessonMin = j.optInt("lessonMin", 45);
                    JSONArray x1 = j.optJSONArray("ps");
                    if (x1 != null && x1.length() > 0) {
                        p.ps = new String[x1.length()];
                        for (int k = 0; k < x1.length(); k++) p.ps[k] = x1.getString(k);
                    } else {
                        p.ps = ps.clone();
                    }
                    JSONArray x2 = j.optJSONArray("pe");
                    if (x2 != null && x2.length() > 0) {
                        p.pe = new String[x2.length()];
                        for (int k = 0; k < x2.length(); k++) p.pe[k] = x2.getString(k);
                    } else {
                        p.pe = pe.clone();
                    }
                    plans.add(p);
                }
            }
            ensurePlans();
            boolean sc = migrateSchedule();
            syncPlan();
            courses = coursesFromJson(o.optJSONArray("courses"));
            fitSections();
            if (!skipSecrets) {
                if (privacyClean) {
                    privacyClean = false;
                    save();          // 把老版本残留的明文凭据覆盖掉
                } else if (sc) {
                    save();
                }
            }
        } catch (Exception e) {
            sample();
            ensurePlans();
            migrateSchedule();
            fitSections();
        }
    }

    public String lastSyncText() {
        if (lastSync <= 0) return "还没更新过";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.US);
        return f.format(new Date(lastSync)) + " · " + lastSyncCount + " 门课";
    }

    /** 距上次更新超过 hours 小时（没更新过也算） */
    public boolean stale(int hours) {
        if (lastSync <= 0) return true;
        return System.currentTimeMillis() - lastSync > hours * 3600L * 1000L;
    }

    public String exportJson() {
        save();
        // 导出的文件会离开手机，再过一道脱敏（凭据本来就不落盘，这里兜住 URL / body 里的意外）
        String json = Privacy.redact(sp().getString("data", "{}"));
        // 主题档位不在那条 JSON 里（它单独存一个键），换机恢复后不该变回「跟随系统」，
        // 所以这里补进去；导入端读出来再写回。老备份没有这个字段，按「跟随系统」处理。
        try {
            JSONObject o = new JSONObject(json);
            o.put("themeMode", Theme.mode());
            o.put("accentIndex", Theme.accentIndex());
            return o.toString();
        } catch (Exception e) {
            return json;
        }
    }

    public void sample() {
        courses.clear();
        demo = true;
        int[] all = new int[totalWeeks];
        for (int i = 0; i < totalWeeks; i++) all[i] = i + 1;
        add("高等数学", "李老师", "教三-201", 1, 1, 2, 0, all);
        add("大学英语", "王老师", "外语楼-105", 1, 3, 4, 1, all);
        add("数据结构", "张老师", "计算机楼-302", 2, 1, 2, 2, all);
        add("线性代数", "陈老师", "教二-408", 3, 3, 4, 3, all);
        add("体育（篮球）", "刘老师", "体育馆", 3, 7, 8, 6, all);
        add("大学物理", "赵老师", "理科楼-210", 4, 1, 2, 4, all);
        add("马克思主义基本原理", "孙老师", "文科楼-101", 4, 5, 6, 7, all);
        add("程序设计实验", "张老师", "机房-5", 5, 5, 6, 5, all);
    }

    private void add(String n, String t, String r, int day, int f, int to, int ci, int[] w) {
        Course c = new Course();
        c.id = "s" + courses.size();
        c.name = n;
        c.teacher = t;
        c.room = r;
        c.day = day;
        c.from = f;
        c.to = to;
        c.color = COLORS[ci % COLORS.length];
        c.weeks = w;
        courses.add(c);
    }
}
