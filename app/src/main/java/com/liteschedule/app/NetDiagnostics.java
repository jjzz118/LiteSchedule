package com.liteschedule.app;

import java.util.List;

/**
 * 网络与 DNS 诊断报告生成器：分别测试系统 DNS 与加密 DoH，用于向用户直观展示网络问题所在。
 */
public class NetDiagnostics {

    public static String dnsReport(String edu, String up) {
        StringBuilder sb = new StringBuilder();
        sb.append("更新课表前，App 得先知道服务器对应的 IP 是多少。"
                + "下面把两条路各问一遍，就能看出卡在哪。\n\n");
        sb.append(one(edu, "课表服务器"));
        if (up != null && up.length() > 0 && !up.equals(edu)) {
            sb.append("\n").append(one(up, "更新服务器"));
        }
        return sb.toString();
    }

    private static String one(String host, String label) {
        if (host == null || host.length() == 0) return "【" + label + "】还没设置地址\n";
        StringBuilder sb = new StringBuilder();
        sb.append("【").append(label).append("】").append(host).append("\n");
        Dns.Hit sys = Dns.systemOnly(host);
        Dns.Hit pub = Dns.publicOnly(host);
        sb.append("· 手机自带的解析：").append(sys.ok() ? "正常 → " + join(sys.ips) : "解析不到").append("\n");
        sb.append("· 加密 DNS（DoH）：").append(pub.ok() ? "正常 → " + join(pub.ips) : "也失败").append("\n");
        if (sys.ok()) {
            sb.append("结论：这一项没问题。\n");
        } else if (pub.ok()) {
            sb.append("结论：手机自己的 DNS 有问题，但 App 会走加密 DNS 兜底，课表能正常更新。\n")
                    .append("想彻底修好：设置 → 网络和互联网 → 私人 DNS → 改成「自动」（或「关闭」）。\n");
        } else {
            sb.append("结论：这台手机现在完全解析不了域名。先确认能上网：\n")
                    .append("WiFi 是否要先做登录认证、是不是开了飞行模式、有没有挂 VPN。\n");
        }
        return sb.toString();
    }

    private static String join(List<String> ips) {
        if (ips == null || ips.isEmpty()) return "（空）";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ips.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(ips.get(i));
        }
        return sb.toString();
    }
}
