package com.liteschedule.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 好友课表极速口令编解码器（纯 Java，零依赖，可 JVM 单元测试）：
 * 将整份课表（名称、开学日、总周数、全部课程）经精简 JSON + GZIP + Base64 压缩成短口令（LS1:...），
 * 方便微信/QQ 一键发给对象或舍友，导入为独立课表档案并直接开启双人共同空闲对比。
 */
public class ScheduleCodec {

    public static final String PREFIX = "LS1:";

    public static class Decoded {
        public String name = "好友课表";
        public String termStart = "";
        public int totalWeeks = 18;
        public ArrayList<Store.Course> courses = new ArrayList<Store.Course>();
    }

    /** 将当前激活课表编码为 LS1: 紧凑分享口令 */
    public static String encode(Store s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("n", s.activeProfileName == null ? "我的课表" : s.activeProfileName);
        o.put("t", s.termStart == null ? "" : s.termStart);
        o.put("w", s.totalWeeks);
        JSONArray arr = new JSONArray();
        for (int i = 0; i < s.courses.size(); i++) {
            Store.Course c = s.courses.get(i);
            JSONArray row = new JSONArray();
            row.put(c.name == null ? "" : c.name);
            row.put(c.room == null ? "" : c.room);
            row.put(c.teacher == null ? "" : c.teacher);
            row.put(c.day);
            row.put(c.from);
            row.put(c.to);
            row.put(colorIdx(c.color));
            row.put(packWeeks(c.weeks));
            arr.put(row);
        }
        o.put("c", arr);

        byte[] raw = o.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bos);
        try {
            gz.write(raw);
        } finally {
            gz.close();
        }
        return PREFIX + encodeBase64Url(bos.toByteArray());
    }

    /** 从任意包含 LS1:... 的粘贴文本中提取并解码课表 */
    public static Decoded decode(String text) throws Exception {
        if (text == null) throw new IllegalArgumentException("口令不能为空");
        String payload = extractCode(text);
        if (payload == null) throw new IllegalArgumentException("未识别到有效的轻课表口令（需以 LS1: 开头）");
        byte[] gzBytes = decodeBase64Url(payload);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gzBytes));
        try {
            byte[] buf = new byte[1024];
            int n;
            int total = 0;
            while ((n = gis.read(buf)) != -1) {
                total += n;
                if (total > 512 * 1024) throw new IllegalArgumentException("口令数据过大");
                out.write(buf, 0, n);
            }
        } finally {
            gis.close();
        }

        JSONObject o = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        Decoded d = new Decoded();
        String nm = o.optString("n", "好友课表").trim();
        d.name = nm.length() > 0 ? nm : "好友课表";
        d.termStart = o.optString("t", "");
        d.totalWeeks = Math.max(1, Math.min(30, o.optInt("w", 18)));
        JSONArray arr = o.optJSONArray("c");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONArray row = arr.optJSONArray(i);
                if (row == null || row.length() < 8) continue;
                Store.Course c = new Store.Course();
                c.id = "imp" + i + "_" + System.currentTimeMillis();
                c.name = row.optString(0, "");
                c.room = row.optString(1, "");
                c.teacher = row.optString(2, "");
                c.day = Math.max(1, Math.min(7, row.optInt(3, 1)));
                c.from = Math.max(1, row.optInt(4, 1));
                c.to = Math.max(c.from, row.optInt(5, c.from));
                int ci = row.optInt(6, i);
                c.color = Store.COLORS[Math.abs(ci) % Store.COLORS.length];
                c.weeks = unpackWeeks(row.optString(7, "1-18"));
                d.courses.add(c);
            }
        }
        return d;
    }

    /** 从带说明文字的聊天消息中提取 LS1: 后的 Base64URL 载荷 */
    public static String extractCode(String text) {
        if (text == null) return null;
        int idx = text.indexOf(PREFIX);
        if (idx < 0) return null;
        int start = idx + PREFIX.length();
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9') || ch == '-' || ch == '_' || ch == '=' || ch == '+' || ch == '/') {
                sb.append(ch);
            } else if (Character.isWhitespace(ch)) {
                if (sb.length() > 0) break;
            } else {
                break;
            }
        }
        return sb.length() >= 8 ? sb.toString() : null;
    }

    private static int colorIdx(String hex) {
        if (hex == null) return 0;
        for (int i = 0; i < Store.COLORS.length; i++) {
            if (Store.COLORS[i].equalsIgnoreCase(hex.trim())) return i;
        }
        return 0;
    }

    private static String packWeeks(int[] weeks) {
        if (weeks == null || weeks.length == 0) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < weeks.length) {
            int s = weeks[i], e = s;
            while (i + 1 < weeks.length && weeks[i + 1] == e + 1) {
                e = weeks[++i];
            }
            if (sb.length() > 0) sb.append(',');
            if (s == e) sb.append(s);
            else sb.append(s).append('-').append(e);
            i++;
        }
        return sb.toString();
    }

    private static int[] unpackWeeks(String s) {
        if (s == null || s.trim().length() == 0) return new int[0];
        ArrayList<Integer> list = new ArrayList<Integer>();
        String[] parts = s.split(",");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.length() == 0) continue;
            int dash = p.indexOf('-');
            try {
                if (dash > 0) {
                    int a = Integer.parseInt(p.substring(0, dash).trim());
                    int b = Integer.parseInt(p.substring(dash + 1).trim());
                    for (int k = a; k <= b && list.size() < 40; k++) list.add(k);
                } else {
                    list.add(Integer.parseInt(p));
                }
            } catch (Exception ignored) {
            }
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static String encodeBase64Url(byte[] bytes) {
        // 兼容 Android API 23+ 与标准 JVM（不依赖 java.util.Base64 API 26 限制）
        final char[] tbl = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
        StringBuilder sb = new StringBuilder((bytes.length * 4 + 2) / 3);
        int i = 0;
        while (i < bytes.length) {
            int b0 = bytes[i++] & 0xFF;
            int b1 = i < bytes.length ? (bytes[i++] & 0xFF) : -1;
            int b2 = i < bytes.length ? (bytes[i++] & 0xFF) : -1;
            sb.append(tbl[b0 >>> 2]);
            sb.append(tbl[((b0 & 3) << 4) | (b1 < 0 ? 0 : (b1 >>> 4))]);
            if (b1 >= 0) sb.append(tbl[((b1 & 0xF) << 2) | (b2 < 0 ? 0 : (b2 >>> 6))]);
            if (b2 >= 0) sb.append(tbl[b2 & 0x3F]);
        }
        return sb.toString();
    }

    private static byte[] decodeBase64Url(String s) {
        int[] inv = new int[128];
        for (int i = 0; i < 128; i++) inv[i] = -1;
        for (int i = 'A'; i <= 'Z'; i++) inv[i] = i - 'A';
        for (int i = 'a'; i <= 'z'; i++) inv[i] = i - 'a' + 26;
        for (int i = '0'; i <= '9'; i++) inv[i] = i - '0' + 52;
        inv['-'] = 62; inv['+'] = 62;
        inv['_'] = 63; inv['/'] = 63;

        ByteArrayOutputStream out = new ByteArrayOutputStream((s.length() * 3) / 4);
        int buf = 0, bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '=') break;
            int v = ch < 128 ? inv[ch] : -1;
            if (v < 0) continue;
            buf = (buf << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buf >>> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }
}
