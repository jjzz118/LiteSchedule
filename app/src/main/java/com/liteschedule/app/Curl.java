package com.liteschedule.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把浏览器里「Copy as cURL」的文本拆成 地址 / 请求头 / POST 内容。
 * 手机上打一长串 Cookie 不现实，所以给个粘贴入口。
 */
public class Curl {

    public String url = "";
    public String headers = "";
    public String body = "";

    private static final Pattern URL_P =
            Pattern.compile("https?://[^\\s'\"`]+");

    private static final Pattern HDR_P =
            Pattern.compile("(?:-H|--header)\\s+(['\"])(.*?)\\1", Pattern.DOTALL);

    private static final Pattern DATA_P =
            Pattern.compile("(?:--data-raw|--data-binary|--data|-d)\\s+(['\"])(.*?)\\1", Pattern.DOTALL);

    public static Curl parse(String raw) {
        Curl c = new Curl();
        if (raw == null) return c;
        String s = raw.replace("\r", "").trim();

        Matcher um = URL_P.matcher(s);
        if (um.find()) c.url = um.group();

        StringBuilder hb = new StringBuilder();
        Matcher hm = HDR_P.matcher(s);
        while (hm.find()) {
            String h = hm.group(2).trim();
            if (h.length() == 0) continue;
            // 去掉浏览器自动加的、对我们没用的头
            String low = h.toLowerCase();
            if (low.startsWith("accept-encoding:") || low.startsWith("content-length:")
                    || low.startsWith(":authority") || low.startsWith("sec-fetch")
                    || low.startsWith("sec-ch-ua") || low.startsWith("priority:")) {
                continue;
            }
            if (hb.length() > 0) hb.append('\n');
            hb.append(h);
        }
        c.headers = hb.toString();

        Matcher dm = DATA_P.matcher(s);
        if (dm.find()) c.body = dm.group(2).trim();
        return c;
    }

    /** 粘贴进来的是不是 cURL 命令 */
    public static boolean looksLikeCurl(String s) {
        if (s == null) return false;
        String t = s.trim().toLowerCase();
        return t.startsWith("curl ") || t.contains("curl 'http") || t.contains("curl \"http");
    }
}
