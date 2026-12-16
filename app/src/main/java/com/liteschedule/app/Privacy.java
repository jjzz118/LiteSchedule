package com.liteschedule.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.view.accessibility.AccessibilityManager;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;

import java.util.List;

/**
 * 隐私相关的纯工具：脱敏、痕迹清理。
 *
 * 这个 App 只干一件事——把学校课表取到本机看，所以原则很简单：
 * 1. 能不存的就不存；非存不可的（教务密码、会话 Cookie、学号）用 Keystore 加密；
 * 2. 任何可能被看到、被复制、被导出的文本（失败原因、诊断、导出文件）先脱敏；
 * 3. 网页登录留下的痕迹（Cookie / localStorage / 表单）用完就清掉。
 */
public class Privacy {

    /* ---------------- 脱敏 ---------------- */

    /** 学号打码：保留前 4 后 2 */
    public static String maskAccount(String a) {
        if (a == null || a.length() == 0) return "";
        if (a.length() <= 6) return a.charAt(0) + "***";
        return a.substring(0, 4) + "****" + a.substring(a.length() - 2);
    }

    /**
     * 把一段文本里的凭据抹成 ***，用于失败提示、诊断、导出。
     * 处理三类：Cookie / Authorization 整行、key=value 形式的会话与账号参数、
     * JSON 里的密码字段。注意不碰裸数字——导出的 JSON 里有时间戳，抹了就不合法了。
     */
    public static String redact(String s) {
        if (s == null || s.length() == 0) return "";
        String t = s;

        // Cookie: xxx / Authorization: xxx 整行抹掉
        t = t.replaceAll("(?im)^(\\s*(?:cookie|set-cookie|authorization|proxy-authorization)\\s*:).*$", "$1 ***");

        // key=value / key: value 形式的会话与账号参数（URL query、header、表单都覆盖）
        t = t.replaceAll("(?i)\\b(jsessionid|jsession|phpsessid|sessionid|session_id|session|token|access_token|"
                + "refresh_token|ticket|pwd|passwd|password|pass|secret|sign|signature|auth|sid|xh|sno|"
                + "studentno|userid|user_id|username|yhm|account|jsbh|zjhm)"
                + "(\\s*[=:]\\s*)(\"?)([^&;,\\s\"'<>]{1,})", "$1$2$3***");

        // 正方登录表单的密码字段就叫 mm（yhm=学号&mm=密码）。只在 = 形式下抹，
        // 不动 JSON 里的 "mm":11 这种数字，免得导出再导入时坏格式。
        t = t.replaceAll("(?i)([?&;\\s]|^)(mm)(\\s*=\\s*)([^&;,\\s]{1,})", "$1$2$3***");

        // JSON："password":"xxx"（空值不动，否则会污染导出文件）
        t = t.replaceAll("(?i)\"(pwd|passwd|password|secret|token|jsessionid|account)\"\\s*:\\s*\"[^\"]+\"",
                "\"$1\":\"***\"");

        return t;
    }

    /** 从地址里取主机名（小写，去掉端口和 user:pass@）；取不到返回空串 */
    public static String hostOf(String url) {
        if (url == null) return "";
        String u = url.trim();
        int p = u.indexOf("://");
        if (p >= 0) u = u.substring(p + 3);
        // 先截到路径/查询/锚点为止，再剥账号、再剥端口——顺序反了会把密码当主机名
        int end = u.length();
        for (int i = 0; i < u.length(); i++) {
            char c = u.charAt(i);
            if (c == '/' || c == '?' || c == '#') { end = i; break; }
        }
        String h = u.substring(0, end);
        int at = h.lastIndexOf('@');      // 形如 user:pass@host
        if (at >= 0) h = h.substring(at + 1);
        int colon = h.indexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        return h.toLowerCase();
    }

    /**
     * 是不是学校自己的域名。
     * 用途：证书异常时只有学校页面允许用户自己决定是否继续，
     * 别的站点一律直接拦掉——那才是中间人最想拽你去的地方。
     */
    public static boolean isSchoolHost(String url) {
        String h = hostOf(url);
        return h.endsWith(".edu.cn");
    }

    /** 一行请求头里是否藏着会话凭据 */
    public static boolean hasSecret(String header) {
        if (header == null || header.length() == 0) return false;
        String h = header.toLowerCase();
        return h.indexOf("cookie") >= 0 || h.indexOf("authorization") >= 0
                || h.indexOf("jsessionid") >= 0 || h.indexOf("token") >= 0;
    }

    /**
     * 请求头在界面上怎么显示：只要含凭据，就整体只报「有 N 项，已加密保存」，
     * 一个字符都不回显，避免用户截图或旁人瞄一眼就把会话看走。
     */
    public static String headerHint(String header) {
        if (header == null || header.length() == 0) return "未设置";
        int n = 0;
        String[] lines = header.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().length() > 0) n++;
        }
        if (!hasSecret(header)) return n + " 项";
        return n + " 项 · 含登录凭据（已加密，不回显）";
    }

    /* ---------------- 无障碍 ---------------- */

    /**
     * 当前有多少个无障碍服务在运行。
     *
     * 注意 Android 的设计：无障碍是「用户主动授予」的高权限，拿到之后能读屏幕上
     * 所有窗口的节点文本，还能用 takeScreenshot 截图。系统不给应用查「是哪个 App」
     * 的接口，所以这里只能数个数，没法判断是不是恶意的。
     */
    public static int accessibilityCount(Context c) {
        try {
            AccessibilityManager am =
                    (AccessibilityManager) c.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null || !am.isEnabled()) return 0;
            List<AccessibilityServiceInfo> l =
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            return l == null ? 0 : l.size();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 一行状态文案 */
    public static String accessibilityText(Context c) {
        int n = accessibilityCount(c);
        if (n <= 0) return "未检测到 · 状态正常";
        return n + " 个在运行 · 点这里看影响";
    }

    /* ---------------- 痕迹清理 ---------------- */

    /**
     * 清掉网页登录留下的一切：Cookie、localStorage / IndexedDB、表单缓存。
     * 会话本身已经在清理前被加密存进 SecureStore，不会丢。
     */
    public static void clearWebData(WebView web) {
        try {
            if (web != null) {
                web.clearFormData();
                web.clearHistory();
                web.clearCache(true);
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable t) {
            /* 忽略 */
        }
        try {
            WebStorage.getInstance().deleteAllData();
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 没有 WebView 实例时也要能清（比如「清除登录信息」按钮） */
    public static void clearWebData() {
        clearWebData(null);
    }
}
