package com.liteschedule.app;

/**
 * 网页侧的安全判断。纯静态，不碰 Android API，可以单独跑测试。
 *
 * 两件事：
 *
 * 1. **JS 桥该不该响应**。WebView 里挂了 KCB 接口，本来是给教务页面回传课表用的。
 *    但 WebView 会跟着跳转走，一旦被带到别的站点（钓鱼页、被挂马的页面、302 出去），
 *    那边的脚本也能调 KCB —— 能伪造课表、伪造「密码错误」、提前结束登录流程。
 *    所以桥接口只认这台教务自己的域名，其他来源一律不响应。
 *
 * 2. **证书异常能不能放行**。学校站点证书过期很常见，全拒掉用户就没法登录；
 *    但「证书域名和访问的域名对不上」是中间人最典型的特征，这种一律不给继续。
 */
public class WebGuard {

    /* 与 android.net.http.SslError 的错误码一一对应，单拎出来是为了能脱离手机测 */
    public static final int NOT_YET_VALID = 0;
    public static final int EXPIRED = 1;
    public static final int ID_MISMATCH = 2;
    public static final int UNTRUSTED = 3;
    public static final int DATE_INVALID = 4;
    public static final int INVALID = 5;

    public static final int DENY = 0;
    public static final int ASK = 1;

    /** 页面是不是这台教务系统自己的（同主机，或同一个根域下的兄弟主机） */
    public static boolean sameRoot(String baseUrl, String pageUrl) {
        String b = Privacy.hostOf(baseUrl);
        String p = Privacy.hostOf(pageUrl);
        if (b.length() == 0 || p.length() == 0) return false;
        if (b.equals(p)) return true;
        // 用 IP 访问时不做任何放宽：换个 IP 就是另一台机器
        if (isIp(b) || isIp(p)) return false;
        String root = rootOf(b);
        if (root.length() == 0) return false;
        return p.equals(root) || p.endsWith("." + root);
    }

    /**
     * 取可注册根域：jwglxt.example.edu.cn → example.edu.cn（去掉最左一段）。
     *
     * 去掉后如果只剩一段（a.com → com），就不放宽，仍用完整主机名，
     * 免得 a.com 跟 b.com 被认成一家。
     *
     * 注意：如果用户把地址填成学校裸域名（example.edu.cn），这里会算成 edu.cn，
     * 等于放宽到「同一个 edu.cn 下」。edu.cn 是教育网专属、只给教育机构，
     * 外人注册不到，所以实际风险可以忽略。
     */
    static String rootOf(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase();
        int first = h.indexOf('.');
        if (first <= 0) return h;            // 没有点，或者以点开头
        String rest = h.substring(first + 1);
        if (rest.indexOf('.') < 0) return h; // 只剩一段，别放宽
        return rest;
    }

    /** JS 桥要不要响应这次调用 */
    public static boolean bridgeAllowed(String baseUrl, String pageUrl) {
        return sameRoot(baseUrl, pageUrl);
    }

    /**
     * 证书异常时怎么处理：DENY 直接拒，ASK 让用户自己决定。
     * 取值参考 android.net.http.SslError 的 getPrimaryError()。
     */
    public static int sslAction(String baseUrl, String pageUrl, int primaryError) {
        // 不是这台教务的域名：证书有问题还主动往外跳，正是中间人想要的效果
        if (!sameRoot(baseUrl, pageUrl)) return DENY;
        // 域名不符 / 一般性错误：典型劫持特征，不给继续
        if (primaryError == ID_MISMATCH || primaryError == INVALID) return DENY;
        // 过期、未生效、链不受信任：学校配置问题居多，让用户看到风险自己定
        return ASK;
    }

    /** 给用户看的错误原因 */
    public static String sslReason(int primaryError) {
        if (primaryError == NOT_YET_VALID) return "证书还没到生效时间";
        if (primaryError == EXPIRED) return "证书过期了";
        if (primaryError == ID_MISMATCH) return "证书上的域名和实际访问的域名不一致";
        if (primaryError == UNTRUSTED) return "证书不是受信任的机构签发的";
        if (primaryError == DATE_INVALID) return "证书的有效期不对";
        if (primaryError == INVALID) return "证书本身不合法";
        return "证书有未知问题";
    }

    static boolean isIp(String s) {
        if (s == null || s.length() == 0) return false;
        if (s.indexOf(':') >= 0) return true;   // IPv6
        int dots = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') dots++;
            else if (c < '0' || c > '9') return false;
        }
        return dots == 3;
    }
}
