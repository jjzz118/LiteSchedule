package com.liteschedule.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把各种学校接口返回的 JSON 变成 {@link Store.Course} 列表。
 *
 * 不同教务系统字段名完全不一样（正方 kcmc/xqj/jc、强智 kcmc/xq/jcs、自研系统直接 name/day），
 * 这里用「别名表 + 容器自动查找」来兜住常见情况，尽量不需要为每所学校写死解析。
 */
public class KcbJson {

    private static final String[] K_NAME = {
            "name", "courseName", "course_name", "coursename", "cname", "kcmc", "KCMC",
            "kcmcname", "title", "课程名称"
    };
    private static final String[] K_TEACHER = {
            "teacher", "teacherName", "teacher_name", "teachername", "tname",
            "jsxm", "JSXM", "skjs", "xm", "js"
    };
    private static final String[] K_ROOM = {
            "room", "roomName", "roomname", "classroom", "classRoom", "place", "location",
            "cdmc", "CDMC", "jsmc", "jxdd", "address"
    };
    /**
     * 星期的字段优先级。`xqj` 必须排在 `day` 前面：
     * 正方 kbList 里同时有 xqj=3（星期）和 day=14（日期里的"日"），
     * 按原来 day 在前的顺序会取到 14，越界后回落成 1 —— 表现就是所有课堆在周一。
     */
    private static final String[] K_DAY_ORDER = {
            "xqj", "xqjmc", "xq", "weekDay", "weekday", "dayOfWeek", "day_of_week",
            "xingqi", "weekDayNum", "day"
    };
    private static final String[] K_FROM = {
            "from", "startSection", "start", "startPeriod", "start_period", "start_section",
            "qsjc", "QSJC", "djc", "DJC", "begin", "qssj", "ksjc", "startJc", "startJcNum",
            "jcStart", "startNode", "kssjj", "sj1"
    };
    private static final String[] K_TO = {
            "to", "endSection", "end", "endPeriod", "end_period", "end_section",
            "jsjc", "JSJC", "finish", "jssj", "zzjc", "endJc", "endJcNum", "jcEnd",
            "endNode", "jssjj", "sj2"
    };
    private static final String[] K_JC = {
            "jc", "JC", "jcs", "JCS", "jcsstr", "jcstr", "jcStr", "sections", "period", "periodText",
            "jcinfo", "jcInfo", "skjc", "jc_text", "jcmc", "jcms", "jcsjmc", "sjjc",
            "jcmcstr", "sectionText", "skjcsj"
    };
    private static final String[] K_WEEKS_A = {
            "weeks", "weekList", "week_list", "zcList", "zclist", "zcs", "weekNumbers", "week_nums"
    };
    private static final String[] K_WEEKS_T = {
            "weekStr", "weekstr", "weeksText", "weeks_text", "weekText", "weekRange",
            "zcd", "zcmc", "zcstr", "zctext", "zc"
    };
    private static final String[] K_ID = {
            "id", "courseId", "course_id", "kch", "kcdm", "jx0404id", "jxid", "classId"
    };

    private static final Pattern RANGE =
            Pattern.compile("(\\d+)\\s*[-–—~至到]\\s*(\\d+)|(\\d+)");

    /** 解析失败会抛异常，message 直接给用户看 */
    public static ArrayList<Store.Course> parse(String raw, int totalWeeks) throws Exception {
        String text = clean(raw);
        JSONArray arr = findCourseArray(text);
        if (arr == null) {
            throw new Exception("没找到课程列表。返回内容不是课表 JSON" + Net.preview(text));
        }
        int tw = Math.max(1, totalWeeks);
        LinkedHashMap<String, Store.Course> map = new LinkedHashMap<String, Store.Course>();
        int anon = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Store.Course c = toCourse(o, tw, anon);
            if (c == null || c.name.length() == 0) continue;
            anon++;
            String key = c.name + "|" + c.day + "|" + c.from + "|" + c.to + "|" + c.room;
            Store.Course old = map.get(key);
            if (old == null) {
                c.color = Store.COLORS[map.size() % Store.COLORS.length];
                map.put(key, c);
            } else {
                // 同一门课按周拆成多行返回时合并周次
                old.weeks = union(old.weeks, c.weeks);
            }
        }
        if (map.isEmpty()) {
            throw new Exception("接口通了，但没解析出课程。可能是学期还没开始、返回结构特殊，"
                    + "或者课表是空的。" + Net.preview(text));
        }
        ArrayList<Store.Course> out = new ArrayList<Store.Course>(map.values());
        for (int i = 0; i < out.size(); i++) out.get(i).id = "n" + i;
        return out;
    }

    /* ---------------- JSON 预处理 ---------------- */

    private static String clean(String raw) throws Exception {
        if (raw == null) throw new Exception("返回内容为空");
        String s = raw.trim();
        if (s.length() > 0 && s.charAt(0) == '\uFEFF') s = s.substring(1).trim();
        // JSONP: callback({...})
        int brace = s.indexOf('{');
        int bracket = s.indexOf('[');
        int start = brace < 0 ? bracket : (bracket < 0 ? brace : Math.min(brace, bracket));
        if (start > 0) {
            String head = s.substring(0, start).trim();
            if (head.endsWith("(") || head.endsWith("=")) s = s.substring(start);
        }
        if (s.length() > 0 && s.charAt(0) == '<') {
            throw new Exception("返回的是网页（HTML），不是数据。" +
                    "通常说明 Cookie 过期、被跳到了登录页，或者地址填错了。" + Net.preview(s));
        }
        return s;
    }

    /** 广度优先找出「看起来像课程列表」的数组 */
    private static JSONArray findCourseArray(String text) throws Exception {
        Found f = findFound(text);
        return f == null ? null : f.arr;
    }

    /** 找到的数组 + 它在 JSON 里的位置（诊断用） */
    private static final class Found {
        JSONArray arr;
        String path;
        int score;
    }

    private static Found findFound(String text) throws Exception {
        Object root;
        if (text.startsWith("[")) {
            root = new JSONArray(text);
        } else if (text.startsWith("{")) {
            root = new JSONObject(text);
        } else {
            throw new Exception("返回内容不是 JSON" + Net.preview(text));
        }
        ArrayList<JSONArray> cand = new ArrayList<JSONArray>();
        ArrayList<Integer> score = new ArrayList<Integer>();
        ArrayList<String> paths = new ArrayList<String>();
        walk(root, 0, "", cand, score, paths);
        int best = -1, bestScore = 0;
        for (int i = 0; i < cand.size(); i++) {
            int sc = score.get(i);
            if (best < 0 || sc > bestScore
                    || (sc == bestScore && cand.get(i).length() > cand.get(best).length())) {
                best = i;
                bestScore = sc;
            }
        }
        if (best < 0) return null;
        Found f = new Found();
        f.arr = cand.get(best);
        f.path = paths.get(best);
        f.score = bestScore;
        return f;
    }

    private static void walk(Object node, int depth, String path,
                             ArrayList<JSONArray> cand, ArrayList<Integer> score,
                             ArrayList<String> paths) {
        if (depth > 5 || node == null) return;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            // 空数组也收着（可能确实没课，交给上层报"没解析出课程"而不是"找不到列表"）
            if (a.length() == 0 || a.optJSONObject(0) != null) {
                cand.add(a);
                score.add(Integer.valueOf(scoreOf(a)));
                paths.add(path.length() == 0 ? "(根)" : path);
            }
            for (int i = 0; i < Math.min(a.length(), 20); i++) {
                Object v = a.opt(i);
                if (v instanceof JSONObject || v instanceof JSONArray) {
                    walk(v, depth + 1, path + "[" + i + "]", cand, score, paths);
                }
            }
            return;
        }
        JSONObject o = (JSONObject) node;
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = o.opt(k);
            if (v instanceof JSONObject || v instanceof JSONArray) {
                walk(v, depth + 1, path.length() == 0 ? k : path + "." + k, cand, score, paths);
            }
        }
    }

    private static int scoreOf(JSONArray a) {
        int sc = 0;
        int n = Math.min(a.length(), 5);
        for (int i = 0; i < n; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (hasStr(o, K_NAME)) sc += 4;
            if (hasAny(o, K_DAY_ORDER)) sc += 2;
            if (hasAny(o, K_WEEKS_A) || hasAny(o, K_WEEKS_T)) sc += 2;
            if (hasStr(o, K_ROOM)) sc += 1;
        }
        return sc;
    }

    /* ---------------- 单条课程 ---------------- */

    private static Store.Course toCourse(JSONObject o, int totalWeeks, int idx) {
        Store.Course c = new Store.Course();
        c.id = str(o, K_ID);
        c.name = str(o, K_NAME).trim();
        if (c.name.length() == 0) return null;
        c.teacher = str(o, K_TEACHER).trim();
        c.room = str(o, K_ROOM).trim();
        c.day = dayOf(o);

        int f = toInt(o.opt(firstKey(o, K_FROM)));
        int t = toInt(o.opt(firstKey(o, K_TO)));
        // 有些系统把时间("08:00")放在 qssj，会被数字化成 8，这里按节次范围过滤
        if (f < 1 || f > 12) f = 0;
        if (t < 1 || t > 12) t = 0;
        if (f <= 0 || t <= 0) {
            int[] r = range(str(o, K_JC));
            if (r != null) {
                if (f <= 0) f = r[0];
                if (t <= 0) t = r[1];
            }
        }
        if (f <= 0) f = 1;
        if (t < f) t = f;
        if (t > 12) t = 12;
        if (f > 12) f = 12;
        c.from = f;
        c.to = t;

        int[] w = weeksOf(o, totalWeeks);
        c.weeks = w;
        if (c.day < 1 || c.day > 7) c.day = Math.max(1, Math.min(7, c.day));

        // 过滤明显是表头/空行的记录
        if (c.name.equals("课程名称") || c.name.equals("暂无课程")) return null;
        return c;
    }

    private static int[] weeksOf(JSONObject o, int totalWeeks) {
        String ak = firstKey(o, K_WEEKS_A);
        if (ak != null) {
            Object v = o.opt(ak);
            if (v instanceof JSONArray) {
                JSONArray a = (JSONArray) v;
                TreeSet<Integer> set = new TreeSet<Integer>();
                for (int i = 0; i < a.length(); i++) {
                    int n = toInt(a.opt(i));
                    if (n >= 1 && n <= 60) set.add(Integer.valueOf(n));
                }
                if (!set.isEmpty()) return toArray(set);
            } else if (v != null && v != JSONObject.NULL) {
                int[] r = parseWeeks(String.valueOf(v), totalWeeks);
                if (r.length > 0) return r;
            }
        }
        String tk = firstKey(o, K_WEEKS_T);
        if (tk != null) {
            String s = String.valueOf(o.opt(tk));
            if (s.length() > 0 && !s.equals("null")) {
                int[] r = parseWeeks(s, totalWeeks);
                if (r.length > 0) return r;
            }
        }
        return allWeeks(totalWeeks);
    }

    /** "1-16周(单)" / "1-8,10-16周" / "3-15" / "0102" 之类 */
    public static int[] parseWeeks(String raw, int totalWeeks) {
        String s = raw == null ? "" : raw.trim();
        if (s.length() == 0) return allWeeks(totalWeeks);
        boolean oddOnly = s.indexOf('单') >= 0;
        boolean evenOnly = s.indexOf('双') >= 0;
        s = s.replace('（', '(').replace('）', ')')
                .replace('，', ',').replace('、', ',')
                .replace('－', '-').replace('—', '-').replace('–', '-')
                .replace('~', '-').replace('至', '-').replace('到', '-')
                .replace(" ", "").replace("周", "");
        TreeSet<Integer> set = new TreeSet<Integer>();
        Matcher m = RANGE.matcher(s);
        while (m.find()) {
            if (m.group(1) != null) {
                int a = toInt(m.group(1)), b = toInt(m.group(2));
                if (a > b) { int x = a; a = b; b = x; }
                if (b - a > 40) continue;
                for (int i = Math.max(1, a); i <= Math.min(40, b); i++) set.add(Integer.valueOf(i));
            } else {
                int a = toInt(m.group(3));
                if (a >= 1 && a <= 40) set.add(Integer.valueOf(a));
            }
        }
        if (set.isEmpty()) return allWeeks(totalWeeks);
        if (oddOnly || evenOnly) {
            TreeSet<Integer> f = new TreeSet<Integer>();
            for (Integer v : set) {
                int n = v.intValue();
                if (oddOnly && n % 2 == 1) f.add(v);
                if (evenOnly && n % 2 == 0) f.add(v);
            }
            if (!f.isEmpty()) set = f;
        }
        return toArray(set);
    }

    private static int[] allWeeks(int totalWeeks) {
        int n = Math.max(1, Math.min(60, totalWeeks));
        int[] w = new int[n];
        for (int i = 0; i < n; i++) w[i] = i + 1;
        return w;
    }

    private static int[] toArray(TreeSet<Integer> set) {
        int[] w = new int[set.size()];
        int i = 0;
        for (Integer v : set) w[i++] = v.intValue();
        return w;
    }

    private static int[] union(int[] a, int[] b) {
        TreeSet<Integer> set = new TreeSet<Integer>();
        for (int i = 0; i < a.length; i++) set.add(Integer.valueOf(a[i]));
        for (int i = 0; i < b.length; i++) set.add(Integer.valueOf(b[i]));
        return toArray(set);
    }

    /* ---------------- 小工具 ---------------- */

    private static String firstKey(JSONObject o, String[] keys) {
        for (int i = 0; i < keys.length; i++) {
            if (o.has(keys[i])) {
                Object v = o.opt(keys[i]);
                if (v != null && v != JSONObject.NULL) return keys[i];
            }
        }
        return null;
    }

    private static String str(JSONObject o, String[] keys) {
        String k = firstKey(o, keys);
        if (k == null) return "";
        Object v = o.opt(k);
        if (v instanceof JSONObject || v instanceof JSONArray) return "";
        String s = String.valueOf(v);
        return s.equals("null") ? "" : s;
    }

    private static boolean hasStr(JSONObject o, String[] keys) {
        String k = firstKey(o, keys);
        if (k == null) return false;
        Object v = o.opt(k);
        return v instanceof String && ((String) v).trim().length() > 0;
    }

    private static boolean hasAny(JSONObject o, String[] keys) {
        return firstKey(o, keys) != null;
    }

    private static int toInt(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        if (v instanceof Number) return ((Number) v).intValue();
        String s = String.valueOf(v).trim();
        StringBuilder d = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') d.append(ch);
            else if (d.length() > 0) break;
        }
        if (d.length() == 0) return 0;
        try {
            return Integer.parseInt(d.toString());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 1=周一 … 7=周日；支持数字、"周一"、"星期一" */
    static int toDay(Object v) {
        if (v == null || v == JSONObject.NULL) return 1;
        int n = toInt(v);
        if (n >= 1 && n <= 7) return n;
        if (n == 0 && !(v instanceof String)) return 7;   // 有些系统 0=周日
        String s = String.valueOf(v);
        String[] cn = {"一", "二", "三", "四", "五", "六", "日"};
        String[] cn2 = {"一", "二", "三", "四", "五", "六", "天"};
        for (int i = 0; i < 7; i++) {
            if (s.indexOf(cn[i]) >= 0) return i + 1;
            if (s.indexOf(cn2[i]) >= 0) return i + 1;
        }
        if (s.indexOf("Sunday") >= 0 || s.equalsIgnoreCase("sun")) return 7;
        String[] en = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        for (int i = 0; i < 7; i++) {
            if (s.toLowerCase().indexOf(en[i]) >= 0) return i + 1;
        }
        return n >= 1 && n <= 7 ? n : 1;
    }

    /**
     * 严格版：认不出就返回 0，绝不瞎猜。
     * 用来按优先级试多个字段——「14」这种日期数字必须被判定为无效，
     * 这样才会继续去试下一个字段（xqj=3）。
     */
    static int toDayStrict(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        if (v instanceof Number) {
            int n = ((Number) v).intValue();
            if (n >= 1 && n <= 7) return n;
            return n == 0 ? 7 : 0;
        }
        String s = String.valueOf(v).trim();
        if (s.length() == 0) return 0;
        if (s.matches("\\d+")) {
            int n = Integer.parseInt(s);
            if (n >= 1 && n <= 7) return n;
            return n == 0 ? 7 : 0;
        }
        String[] cn = {"一", "二", "三", "四", "五", "六", "日"};
        String[] cn2 = {"一", "二", "三", "四", "五", "六", "天"};
        for (int i = 0; i < 7; i++) {
            if (s.indexOf(cn[i]) >= 0 || s.indexOf(cn2[i]) >= 0) return i + 1;
        }
        String low = s.toLowerCase();
        String[] en = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        for (int i = 0; i < 7; i++) {
            if (low.indexOf(en[i]) >= 0) return i + 1;
        }
        return 0;
    }

    /** 按优先级挑第一个「能解析成合法星期」的字段，全都不行才回落周一 */
    private static int dayOf(JSONObject o) {
        for (int i = 0; i < K_DAY_ORDER.length; i++) {
            String k = K_DAY_ORDER[i];
            if (!o.has(k)) continue;
            int d = toDayStrict(o.opt(k));
            if (d >= 1 && d <= 7) return d;
        }
        return 1;
    }

    /** "1-2节" / "0102" / "3" → [from, to] */
    static int[] range(String s) {
        if (s == null) return null;
        String t = s.trim().replace("节", "").replace("第", "").replace(" ", "");
        if (t.length() == 0) return null;
        if (t.matches("0\\d0\\d")) {
            int a = toInt(t.substring(0, 2)), b = toInt(t.substring(2, 4));
            if (a >= 1 && b >= a) return new int[]{a, b};
        }
        Matcher m = RANGE.matcher(t);
        if (m.find()) {
            int a = m.group(1) != null ? toInt(m.group(1)) : toInt(m.group(3));
            int b = m.group(1) != null ? toInt(m.group(2)) : a;
            if (a >= 1) return new int[]{a, Math.max(a, b)};
        }
        return null;
    }

    /* ================= 诊断 ================= */

    /**
     * 把「这份 JSON 长什么样」说清楚：根是什么、课程数组在哪、第一条有哪些字段。
     * 解析结果不对时用它把结构发出来，比截几万字符的原文高效得多。
     */
    public static String describe(String raw) {
        StringBuilder sb = new StringBuilder();
        try {
            String text = clean(raw);
            sb.append("原文长度：").append(text.length()).append(" 字符\n");
            Object root;
            if (text.startsWith("[")) {
                root = new JSONArray(text);
                sb.append("根：数组，").append(((JSONArray) root).length()).append(" 条\n");
            } else {
                JSONObject o = new JSONObject(text);
                root = o;
                sb.append("根：对象，键=").append(keysOf(o)).append("\n");
                // 顺手把外层状态码之类的短字段打出来，排错时很有用
                sb.append("外层：").append(dumpObject(o, 8, 40)).append("\n");
            }
            Found f = findFound(text);
            if (f == null) {
                sb.append("⚠ 没找到像课程列表的数组\n");
                return sb.toString();
            }
            sb.append("课程数组：").append(f.path)
                    .append("，").append(f.arr.length()).append(" 条，字段得分 ").append(f.score).append("\n");
            int n = Math.min(f.arr.length(), 2);
            for (int i = 0; i < n; i++) {
                JSONObject o = f.arr.optJSONObject(i);
                if (o == null) continue;
                sb.append("第 ").append(i + 1).append(" 条：")
                        .append(dumpObject(o, 80, 60)).append("\n");
            }
        } catch (Exception e) {
            sb.append("读不出来：").append(e.getMessage());
        }
        return sb.toString();
    }

    private static String keysOf(JSONObject o) {
        StringBuilder sb = new StringBuilder("[");
        Iterator<String> it = o.keys();
        int n = 0;
        while (it.hasNext() && n < 40) {
            if (n > 0) sb.append(", ");
            sb.append(it.next());
            n++;
        }
        return sb.append("]").toString();
    }

    /** 这些字段的值在诊断里打码：学号、姓名、身份证、手机号之类，排错用不到 */
    private static final String[] SENSITIVE = {
            "xh", "xm", "sfzh", "sfz", "sfzjh", "idcard", "idno", "mobile", "phone",
            "tel", "email", "mail", "sno", "studentno", "account", "pwd", "password", "token"
    };

    private static boolean sensitive(String k) {
        String s = k.toLowerCase();
        for (int i = 0; i < SENSITIVE.length; i++) {
            if (s.equals(SENSITIVE[i]) || s.endsWith(SENSITIVE[i])) return true;
        }
        return false;
    }

    private static String mask(String v) {
        return "***(" + v.length() + "位)";
    }

    private static String dumpObject(JSONObject o, int maxKeys, int maxVal) {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = o.keys();
        int n = 0;
        while (it.hasNext() && n < maxKeys) {
            String k = it.next();
            Object v = o.opt(k);
            String s;
            if (v == null || v == JSONObject.NULL) {
                s = "null";
            } else if (v instanceof JSONObject) {
                s = "{…" + keysOf((JSONObject) v) + "}";
            } else if (v instanceof JSONArray) {
                // 只报条数：数组里往往就是课程/学生记录，直接截出来会漏出学号姓名
                s = "[" + ((JSONArray) v).length() + "条]";
            } else {
                s = String.valueOf(v);
                // 学号/姓名这类打码；纯数字且很长（学号、手机号）也打码
                if (sensitive(k) || s.matches("\\d{10,}")) s = mask(s);
            }
            if (s.length() > maxVal) s = s.substring(0, maxVal) + "…";
            sb.append(k).append("=").append(s);
            n++;
            if (it.hasNext() && n < maxKeys) sb.append(" | ");
        }
        return sb.toString();
    }

    /**
     * 解析出来的结果明显不对时给一句人话提示（节次全一样 / 只有一周 / 星期全一样）。
     * 返回 null 表示看着正常。
     */
    public static String suspicious(ArrayList<Store.Course> list) {
        if (list == null || list.isEmpty()) return null;
        boolean allFrom1 = true, allOneWeek = true;
        int sameDayCount = 0, firstDay = list.get(0).day;
        for (int i = 0; i < list.size(); i++) {
            Store.Course c = list.get(i);
            if (c.from != 1) allFrom1 = false;
            if (c.weeks == null || c.weeks.length != 1) allOneWeek = false;
            if (c.day == firstDay) sameDayCount++;
        }
        if (allFrom1 && list.size() >= 2) return "所有课都落在第 1 节，节次多半没认对";
        if (allOneWeek && list.size() >= 2) return "所有课都只有 1 周，周次多半没认对";
        if (sameDayCount == list.size() && list.size() >= 3) return "所有课都在星期" + firstDay + "，星期没认对";
        return null;
    }
}
