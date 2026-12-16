package com.liteschedule.app;

import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;

/**
 * 极简 HTTP 工具：只在后台线程发请求，结果回调回主线程。
 * 不引第三方库，够用就行。
 *
 * 走两条路：
 *   1) 系统连接器（HttpURLConnection）—— 正常情况，带系统代理、连接池
 *   2) 自己开 socket（Http）—— 系统 DNS 解析不到域名，或连过去连不上时兜底：
 *      换公共 DNS 拿 IP，再用原域名连（Host/SNI/证书校验都按原域名）
 */
public class Net {

    public interface Cb {
        void ok(String body);
        void err(String msg);
    }

    public interface FileCb {
        void ok(File f);
        void err(String msg);
    }

    public interface Progress {
        void on(long done, long total);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Mobile) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    /** 最近一次「系统 DNS 不通」的时间；5 分钟内直接走兜底，不再白等一次 */
    private static volatile long systemDownAt = 0L;
    private static final long DOWN_TTL = 5L * 60L * 1000L;

    /** HTTP 状态码错误：网络是通的，只是服务器不高兴，这种不该再走兜底重试 */
    static class StatusError extends Exception {
        final int code;
        final String preview;

        StatusError(int code, String body) {
            super("服务器返回 HTTP " + code + preview(body));
            this.code = code;
            this.preview = preview(body);
        }

        private static String preview(String s) {
            if (s == null) return "";
            String t = s.replace("\n", " ").replace("\r", " ").trim();
            if (t.startsWith("<")) return "\n返回的是一个网页（多半是登录页或错误页），不是数据";
            if (t.length() > 110) t = t.substring(0, 110) + "…";
            return t.length() == 0 ? "" : "\n返回内容：" + t;
        }
    }

    public static void get(final String url, final String headers, final Cb cb) {
        text(url, headers, null, cb);
    }

    public static void post(final String url, final String headers, final String body, final Cb cb) {
        text(url, headers, body == null ? "" : body, cb);
    }

    private static void text(final String url, final String headers, final String body, final Cb cb) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    String u = checkUrl(url);
                    ok(cb, fetchText(u, headers, body));
                } catch (Exception e) {
                    fail(cb, friendly(e, url));
                }
            }
        }, "kcb-http").start();
    }

    /** 先系统连接器，不行再兜底；两次都失败就把兜底的原因报上去（更具体） */
    private static String fetchText(String u, String headers, String body) throws Exception {
        if (!recentlyDown()) {
            try {
                return viaConn(u, headers, body);
            } catch (StatusError e) {
                throw e;
            } catch (Exception e) {
                markDown();
            }
        }
        try {
            String t = viaRaw(u, headers, body, null);
            return t;
        } catch (StatusError e) {
            throw e;
        } catch (Exception e) {
            throw e;
        }
    }

    /* ================= 路线一：系统连接器 ================= */

    private static String viaConn(String u, String headers, String body) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("User-Agent", UA);
            applyHeaders(conn, headers);
            if (body != null) {
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "application/x-www-form-urlencoded; charset=UTF-8");
                OutputStream os = conn.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.flush();
                os.close();
            }
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                if (loc != null && loc.length() > 0) {
                    throw new IOException("被跳转到 " + loc + "（多半是登录页，需要有效的 Cookie）");
                }
            }
            InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
            String text = readAll(is);
            if (code >= 400) throw new StatusError(code, text);
            return text;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /* ================= 路线二：自己开 socket ================= */

    private static String viaRaw(String u, String headers, String body, Http.Sink sink) throws Exception {
        boolean post = body != null;
        Http.R r = post
                ? Http.post(u, headers, body, 32L * 1024L * 1024L, sink)
                : Http.get(u, headers, 32L * 1024L * 1024L, sink);
        if (r.code >= 400) throw new StatusError(r.code, r.text());
        if (r.code >= 300 && r.code < 400) {
            throw new IOException("被跳转到 " + r.location + "（多半是登录页，需要有效的 Cookie）");
        }
        return r.text();
    }

    /* ================= 下载（应用自身更新） ================= */

    public static void download(final String url, final String headers, final File dst,
                                final Progress p, final FileCb cb) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    File f = fetchFile(checkUrl(url), headers, dst, p);
                    final File out = f;
                    UI.post(new Runnable() {
                        public void run() { cb.ok(out); }
                    });
                } catch (Exception e) {
                    failFile(cb, friendly(e, url));
                }
            }
        }, "kcb-dl").start();
    }

    private static File fetchFile(String u, String headers, File dst, Progress p) throws Exception {
        if (!recentlyDown()) {
            try {
                return viaConnFile(u, headers, dst, p);
            } catch (StatusError e) {
                throw e;
            } catch (Exception e) {
                markDown();
            }
        }
        Http.R r = Http.get(u, headers, 128L * 1024L * 1024L, sinkOf(p));
        if (r.code != 200) throw new StatusError(r.code, r.text());
        write(dst, r.body);
        return dst;
    }

    private static File viaConnFile(String u, String headers, File dst, final Progress p) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(u).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept-Encoding", "identity");
            applyHeaders(conn, headers);
            int code = conn.getResponseCode();
            if (code != 200) {
                InputStream es = conn.getErrorStream();
                throw new StatusError(code, readAll(es));
            }
            long total = conn.getContentLength();
            InputStream is = conn.getInputStream();
            File tmp = new File(dst.getAbsolutePath() + ".part");
            if (tmp.exists() && !tmp.delete()) { /* 忽略 */ }
            FileOutputStream fo = new FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            long done = 0;
            int n;
            while ((n = is.read(buf)) != -1) {
                if (n == 0) continue;
                fo.write(buf, 0, n);
                done += n;
                report(p, done, total);
            }
            fo.flush();
            fo.close();
            is.close();
            if (dst.exists() && !dst.delete()) { /* 忽略 */ }
            if (!tmp.renameTo(dst)) throw new IOException("写入文件失败");
            return dst;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void write(File dst, byte[] data) throws Exception {
        File tmp = new File(dst.getAbsolutePath() + ".part");
        if (tmp.exists() && !tmp.delete()) { /* 忽略 */ }
        FileOutputStream fo = new FileOutputStream(tmp);
        try {
            fo.write(data);
            fo.flush();
        } finally {
            fo.close();
        }
        if (dst.exists() && !dst.delete()) { /* 忽略 */ }
        if (!tmp.renameTo(dst)) throw new IOException("写入文件失败");
    }

    private static Http.Sink sinkOf(final Progress p) {
        if (p == null) return null;
        return new Http.Sink() {
            public void on(final long done, final long total) {
                report(p, done, total);
            }
        };
    }

    private static void report(final Progress p, final long done, final long total) {
        if (p == null) return;
        UI.post(new Runnable() {
            public void run() { p.on(done, total); }
        });
    }

    /* ================= 状态标记 ================= */

    private static boolean recentlyDown() {
        return systemDownAt > 0 && System.currentTimeMillis() - systemDownAt < DOWN_TTL;
    }

    private static void markDown() {
        systemDownAt = System.currentTimeMillis();
    }

    /** 网络变了就让下次重新试系统路径（也可能是从坏 WiFi 切到流量） */
    public static void resetRoute() {
        systemDownAt = 0L;
        Dns.flush();
    }

    /* ================= 杂项 ================= */

    private static String checkUrl(String url) {
        String u = url == null ? "" : url.trim();
        if (u.length() == 0) throw new IllegalArgumentException("地址为空");
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        // 光有路径没有域名（https:///jwglxt/...）的话，连 DNS 都没得问，
        // 早点说清楚，别让用户以为是网络问题
        if (!Store.hasHost(u)) {
            throw new IllegalArgumentException("这个地址里没有域名：" + noQuery(u)
                    + "\n完整地址要带 http:// 或 https:// 加域名，例如 "
                    + "https://jwglxt.example.edu.cn/jwglxt/kbcx/xskbcx_cxXsKb.html");
        }
        return u;
    }

    /** 给用户看的地址：去掉查询串，太长的截断 */
    private static String noQuery(String u) {
        String s = u;
        int q = s.indexOf('?');
        if (q > 0) s = s.substring(0, q);
        if (s.length() > 80) s = s.substring(0, 80) + "…";
        return s;
    }

    /** 请求头按行写：Cookie: xxx / Authorization: Bearer xxx */
    private static void applyHeaders(HttpURLConnection conn, String headers) {
        if (headers == null || headers.trim().length() == 0) return;
        String[] lines = headers.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            int p = line.indexOf(':');
            String k, v;
            if (p > 0) {
                k = line.substring(0, p).trim();
                v = line.substring(p + 1).trim();
            } else {
                // 允许只写一串 Cookie
                k = "Cookie";
                v = line;
            }
            if (k.length() == 0 || v.length() == 0) continue;
            try {
                conn.setRequestProperty(k, v);
            } catch (Exception e) {
                /* 少数受限头会被系统拒绝，忽略 */
            }
        }
    }

    /** 单次响应最多读这么多：对方返回一个超大文件时别把内存吃光 */
    private static final int MAX_TEXT = 32 * 1024 * 1024;

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) {
            if (n == 0) continue;
            bo.write(buf, 0, n);
            if (bo.size() > MAX_TEXT) break;
        }
        is.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    static String preview(String s) {
        return StatusError.preview(s);
    }

    private static String hostOf(String url) {
        try {
            String h = new URL(checkUrl(url)).getHost();
            return h == null ? "" : h;
        } catch (Exception e) {
            return "";
        }
    }

    private static String friendly(Exception e, String url) {
        if (e instanceof StatusError) return e.getMessage();
        String host = hostOf(url);
        if (e instanceof UnknownHostException) {
            return "域名解析不到 " + (host.length() == 0 ? "服务器" : host)
                    + "\n系统 DNS 和公共 DNS 都问了，都没有结果。多半是这几种情况："
                    + "\n· 手机开了「私人 DNS」（设置 → 网络 → 私人 DNS）→ 关掉或改成「自动」"
                    + "\n· 连的 WiFi 需要先登录认证（学校/酒店/公司网络）→ 先用浏览器打开任意网页认证"
                    + "\n· 挂了 VPN 或代理 → 断开后重试，或换手机流量试试";
        }
        if (e instanceof SocketTimeoutException) {
            return "连接超时：连不上 " + (host.length() == 0 ? "服务器" : host)
                    + "\n· 学校教务一般只在校内网或 VPN 里能连，试试换网络"
                    + "\n· 也可能是服务器这会儿不稳定，过会儿再试";
        }
        String m = e.getMessage();
        if (m != null && m.contains("SSL")) return "证书校验失败，为安全起见已中止：" + m;
        if (m != null && m.contains("Permission denied")) return "缺少联网权限";
        return "请求失败：" + (m == null ? e.getClass().getSimpleName() : m);
    }

    private static void ok(final Cb cb, final String s) {
        UI.post(new Runnable() {
            public void run() { cb.ok(s); }
        });
    }

    private static void fail(final Cb cb, final String msg) {
        UI.post(new Runnable() {
            public void run() { cb.err(msg); }
        });
    }

    private static void failFile(final FileCb cb, final String msg) {
        UI.post(new Runnable() {
            public void run() { cb.err(msg); }
        });
    }
}
