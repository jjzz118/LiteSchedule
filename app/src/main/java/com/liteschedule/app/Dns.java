package com.liteschedule.app;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 域名解析，带兜底。
 *
 * 先问系统（正常路径，快、省电、支持私人 DNS 配置）。系统解析不到时 —— 常见于
 * 手机开了「私人 DNS」但没有对应记录、连校园网还没做认证、运营商 DNS 抽风 ——
 * 就直接找公共 DoH（DNS over HTTPS）要 IP。
 *
 * 为什么必须是 DoH 而不是明文 DNS：教务系统是 http 明文，如果解析结果被人改掉，
 * 手机就会把学号密码和 Cookie 送到假服务器上。明文 DNS 没法防这个，DoH 可以
 * —— 因为整条查询走 TLS，结果被改就会验签失败。
 *
 * 连 DoH 服务器本身也需要地址，所以它们的 IP 写死在下面的 BOOTSTRAP 里：
 * 这些 IP 不需要解析，直接连；连上以后仍然用域名做 SNI 和证书校验，
 * 假 IP 拿不到有效证书就握不上手。
 *
 * 结果缓存 5 分钟，避免每次同步都多打一次网络。IPv4 排在 IPv6 前面：
 * 教育网的 AAAA 记录常常只在学校网内可路由，手机在 4G 上连过去只会白等超时。
 */
public class Dns {

    public static class Hit {
        public List<String> ips = new ArrayList<String>();
        public String src = "";
        public String err = "";

        public boolean ok() {
            return !ips.isEmpty();
        }
    }

    /**
     * DoH 服务器的固定地址。这两个域名只用来做 SNI 和证书校验，
     * 真正连的是这里写死的 IP —— 不依赖任何域名解析，鸡生蛋的问题就解开了。
     */
    private static final String ALI_HOST = "dns.alidns.com";
    private static final String[] ALI_IPS = {"223.5.5.5", "223.6.6.6"};
    private static final String TENCENT_HOST = "doh.pub";
    private static final String[] TENCENT_IPS = {"1.12.12.12", "120.53.53.53"};

    private static final long TTL = 5L * 60L * 1000L;
    private static final HashMap<String, Item> CACHE = new HashMap<String, Item>();

    private static class Item {
        Hit hit;
        long at;
    }

    /** 连接用哪个 IP；解析不出来抛 UnknownHostException（消息里带域名） */
    public static String pick(String host) throws Exception {
        Hit h = lookup(host);
        if (!h.ok()) {
            throw new UnknownHostException(host);
        }
        return h.ips.get(0);
    }

    public static Hit lookup(String host) {
        String h = norm(host);
        Hit bad = new Hit();
        if (h.length() == 0) {
            bad.err = "主机名为空";
            return bad;
        }
        if (isIp(h)) {
            Hit one = new Hit();
            one.ips.add(h);
            one.src = "IP";
            return one;
        }
        // DoH 服务器自己：直接用内置地址，不能再去解析（会绕回来）
        Hit boot = bootstrap(h);
        if (boot != null) return boot;
        synchronized (CACHE) {
            Item it = CACHE.get(h);
            if (it != null && System.currentTimeMillis() - it.at < TTL && it.hit.ok()) return it.hit;
        }
        Hit hit = system(h);
        if (!hit.ok()) {
            Hit a = ali(h);
            if (a.ok()) {
                hit = a;
            } else {
                Hit d = tencentDns(h);
                if (d.ok()) {
                    hit = d;
                } else {
                    hit.err = a.err.length() > 0 ? a.err : d.err;
                }
            }
        }
        synchronized (CACHE) {
            Item it = new Item();
            it.hit = hit;
            it.at = System.currentTimeMillis();
            CACHE.put(h, it);
        }
        return hit;
    }

    /** 清缓存：网络切换后地址可能变了，让下次重新解析 */
    public static void flush() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    /** 只问系统 DNS，不走任何兜底（网络自检用） */
    public static Hit systemOnly(String host) {
        String h = norm(host);
        Hit bad = new Hit();
        if (h.length() == 0) {
            bad.err = "主机名为空";
            return bad;
        }
        if (isIp(h)) {
            Hit one = new Hit();
            one.ips.add(h);
            one.src = "IP";
            return one;
        }
        return system(h);
    }

    /** 只问加密 DNS（网络自检用，验证兜底这条路本身通不通） */
    public static Hit publicOnly(String host) {
        String h = norm(host);
        Hit hit = ali(h);
        if (!hit.ok()) {
            Hit d = tencentDns(h);
            if (d.ok()) hit = d;
            else if (hit.err.length() == 0) hit.err = d.err;
        }
        return hit;
    }

    /* ================= 三条路 ================= */

    private static Hit system(String host) {
        Hit hit = new Hit();
        try {
            InetAddress[] all = InetAddress.getAllByName(host);
            addAll(hit, all);
            if (hit.ok()) hit.src = "系统";
        } catch (Throwable t) {
            hit.err = "系统 DNS 解析不到 " + host;
        }
        return hit;
    }

    private static Hit bootstrap(String host) {
        String[] ips = null;
        if (ALI_HOST.equals(host)) {
            ips = ALI_IPS;
        } else if (TENCENT_HOST.equals(host)) {
            ips = TENCENT_IPS;
        }
        if (ips == null) return null;
        Hit hit = new Hit();
        for (int i = 0; i < ips.length; i++) {
            if (!hit.ips.contains(ips[i])) hit.ips.add(ips[i]);
        }
        hit.src = "内置";
        return hit;
    }

    /** 问 DNS 服务器时用短超时：用户的耐心只够等几秒 */
    private static synchronized Http.R quick(String url) throws Exception {
        int c = Http.connectMs;
        int r = Http.readMs;
        Http.connectMs = 6000;
        Http.readMs = 8000;
        try {
            return Http.get(url, "", 262144, null);
        } finally {
            Http.connectMs = c;
            Http.readMs = r;
        }
    }

    /** 阿里 DoH 的查询地址；单拎出来是为了能单独测「必须走 https」 */
    static String aliUrl(String host) {
        return "https://" + ALI_HOST + "/resolve?name=" + enc(host) + "&type=1";
    }

    /** 腾讯 DoH 的查询地址 */
    static String tencentUrl(String host) {
        return "https://" + TENCENT_HOST + "/dns-query?name=" + enc(host) + "&type=1";
    }

    /**
     * 阿里 DoH。走 TLS，证书按 dns.alidns.com 校验；两个 IP 轮流试，
     * 一个不通还有另一个。
     */
    private static Hit ali(String host) {
        Hit hit = new Hit();
        String url = aliUrl(host);
        String last = "";
        for (int i = 0; i < ALI_IPS.length; i++) {
            try {
                Http.R r = quick(url);
                if (r.code != 200) {
                    last = "加密 DNS 返回 HTTP " + r.code;
                    continue;
                }
                scanData(r.text(), hit);
                if (hit.ok()) {
                    hit.src = "加密DNS";
                    return hit;
                }
                last = "加密 DNS 没有 " + host + " 的记录";
            } catch (Throwable t) {
                last = "加密 DNS 连不上（" + brief(t) + "）";
            }
        }
        hit.err = last;
        return hit;
    }

    /** 腾讯 DoH，第二备胎（同样走 TLS） */
    private static Hit tencentDns(String host) {
        Hit hit = new Hit();
        String url = tencentUrl(host);
        String last = "";
        for (int i = 0; i < TENCENT_IPS.length; i++) {
            try {
                Http.R r = quick(url);
                if (r.code != 200) {
                    last = "备用加密 DNS 返回 HTTP " + r.code;
                    continue;
                }
                scanData(r.text(), hit);
                if (hit.ok()) {
                    hit.src = "备用加密DNS";
                    return hit;
                }
                last = "备用加密 DNS 没有 " + host + " 的记录";
            } catch (Throwable t) {
                last = "备用加密 DNS 也连不上（" + brief(t) + "）";
            }
        }
        hit.err = last;
        return hit;
    }

    /**
     * 从 DoH 的 JSON 里抠出所有 A 记录。
     * 只认 "data":"x.x.x.x" 这种形状，手写扫描，省得依赖 JSON 库。
     */
    private static void scanData(String body, Hit hit) {
        if (body == null || body.length() == 0) return;
        int p = 0;
        while (true) {
            int i = body.indexOf("\"data\"", p);
            if (i < 0) break;
            int q1 = body.indexOf('"', i + 6);
            if (q1 < 0) break;
            int q2 = body.indexOf('"', q1 + 1);
            if (q2 < 0) break;
            String v = body.substring(q1 + 1, q2).trim();
            if (isIpv4(v) && !hit.ips.contains(v)) hit.ips.add(v);
            p = q2 + 1;
        }
    }

    /* ================= 工具 ================= */

    private static void addAll(Hit hit, InetAddress[] all) {
        if (all == null) return;
        List<String> v6 = new ArrayList<String>();
        for (int i = 0; i < all.length; i++) {
            if (all[i] == null) continue;
            String ip = clean(all[i].getHostAddress());
            if (ip.length() == 0) continue;
            if (ip.indexOf(':') >= 0) {
                if (!v6.contains(ip)) v6.add(ip);
            } else if (!hit.ips.contains(ip)) {
                hit.ips.add(ip);
            }
        }
        hit.ips.addAll(v6); // IPv4 优先
    }

    /** 去掉 IPv6 的 %scope 和方括号 */
    static String clean(String ip) {
        if (ip == null) return "";
        String s = ip.trim();
        int p = s.indexOf('%');
        if (p > 0) s = s.substring(0, p);
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        return s;
    }

    static String norm(String host) {
        if (host == null) return "";
        String s = host.trim().toLowerCase(Locale.US);
        if (s.startsWith("[")) {
            int e = s.indexOf(']');
            if (e > 0) return s.substring(1, e);
        }
        // 只会传域名进来，端口在 Http 里已经拆掉了；保险起见再剥一层
        int c = s.indexOf(':');
        if (c > 0 && s.indexOf(':') == s.lastIndexOf(':')) s = s.substring(0, c);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static boolean isIp(String s) {
        if (s == null || s.length() == 0) return false;
        return isIpv4(s) || s.indexOf(':') >= 0;
    }

    static boolean isIpv4(String s) {
        if (s == null || s.length() < 7 || s.length() > 15) return false;
        int dots = 0;
        int part = -1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (part < 0 || part > 255) return false;
                part = -1;
                dots++;
            } else if (c >= '0' && c <= '9') {
                part = (part < 0 ? 0 : part * 10) + (c - '0');
                if (part > 255) return false;
            } else {
                return false;
            }
        }
        return dots == 3 && part >= 0 && part <= 255;
    }

    private static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String brief(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.length() == 0) return t.getClass().getSimpleName();
        return m.length() > 40 ? m.substring(0, 40) : m;
    }
}
