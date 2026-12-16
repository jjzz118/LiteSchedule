package com.liteschedule.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 自己写的极简 HTTP 客户端，只在「系统 DNS 解析不到域名」时兜底。
 *
 * 为什么需要它：HttpURLConnection 把「连哪个 IP」和「请求哪个域名」绑死在一起，
 * 系统 DNS 一旦解析失败（私人 DNS、校园网认证前劫持、运营商故障），就完全没救。
 * 这里自己开 socket，先换一个公网 DNS 拿到 IP，再用原域名去连：
 * Host 头写原域名，HTTPS 的 SNI 和证书校验也都按原域名来，安全性不打折。
 *
 * 只做本次需要的场景：GET/POST、跟随跳转、chunked、gzip、进度回调。
 */
public class Http {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Mobile) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    /** 连接超时；DNS 探测会临时调小，别让用户干等 */
    public static volatile int connectMs = 12000;
    /** 单次读超时；大文件下载是「每次读的间隔」而不是总时长 */
    public static volatile int readMs = 25000;

    public static class R {
        public int code;
        public String location = "";
        public byte[] body = new byte[0];

        public String text() {
            try {
                return new String(body, "UTF-8");
            } catch (Exception e) {
                return "";
            }
        }
    }

    public interface Sink {
        void on(long done, long total);
    }

    public static R get(String url, String headers, long maxBytes, Sink sink) throws Exception {
        return req("GET", url, headers, null, maxBytes, sink);
    }

    public static R post(String url, String headers, String body, long maxBytes, Sink sink) throws Exception {
        return req("POST", url, headers, body == null ? "" : body, maxBytes, sink);
    }

    /** 发请求；跳转自己跟（最多 5 次）。失败一律抛异常，由调用方决定怎么说人话。 */
    public static R req(String method, String url, String headers, String body,
                        long maxBytes, Sink sink) throws Exception {
        String u = url;
        String m = method;
        String b = body;
        int hops = 0;
        while (true) {
            R r = once(m, u, headers, b, maxBytes, sink);
            boolean redirect = (r.code == 301 || r.code == 302 || r.code == 303
                    || r.code == 307 || r.code == 308);
            if (redirect && r.location.length() > 0 && hops < 5) {
                hops++;
                String next = abs(u, r.location);
                if (next.length() == 0) throw new IOException("服务器要求跳转，但没给合法地址");
                boolean tlsNow = isTls(u);
                // 不许被降级到明文：加密的连接突然要跳到 http，多半是被中间人改的
                if (tlsNow && !isTls(next)) {
                    throw new IOException("对方要求从 https 跳到 http（服务器自己不支持加密），已拒绝");
                }
                // 换站了就绝不带凭据：把 Cookie 发到另一个域名等于把登录态交出去
                if (!sameSite(u, next)) {
                    headers = stripCreds(headers);
                    m = "GET";
                    b = null;
                } else if (r.code == 303) {
                    m = "GET";
                    b = null;
                }
                u = next;
                continue;
            }
            return r;
        }
    }

    /* ================= 一次往返 ================= */

    private static R once(String method, String url, String headers, String body,
                          long maxBytes, Sink sink) throws Exception {
        URL u = new URL(url);
        String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.US);
        boolean tls = "https".equals(scheme);
        if (!tls && !"http".equals(scheme)) throw new IOException("不支持的协议：" + scheme);

        String host = stripBrackets(u.getHost());
        if (host == null || host.length() == 0) throw new IOException("地址里没有域名");
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        String file = u.getFile();
        if (file == null || file.length() == 0) file = "/";

        // 连接用的 IP：先问系统，问不到就换公共 DNS（Dns 里做）
        String ip = Dns.pick(host);

        Socket sock = new Socket();
        Socket s = sock;
        try {
            sock.connect(new InetSocketAddress(ip, port), connectMs);
            sock.setSoTimeout(readMs);
            if (tls) s = handshake(sock, host, port);

            StringBuilder req = new StringBuilder();
            req.append(method).append(' ').append(file).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host);
            if ((tls && port != 443) || (!tls && port != 80)) req.append(':').append(port);
            req.append("\r\n");
            req.append("User-Agent: ").append(UA).append("\r\n");
            req.append("Accept: application/json, text/plain, */*\r\n");
            req.append("Accept-Encoding: identity\r\n");
            req.append("Connection: close\r\n");
            String extra = customHeaders(headers);
            if (extra.length() > 0) req.append(extra);
            if (body != null) {
                byte[] bb = body.getBytes("UTF-8");
                req.append("Content-Type: application/x-www-form-urlencoded; charset=UTF-8\r\n");
                req.append("Content-Length: ").append(bb.length).append("\r\n");
                req.append("\r\n");
                OutputStream os = s.getOutputStream();
                os.write(req.toString().getBytes("UTF-8"));
                os.write(bb);
                os.flush();
            } else {
                req.append("\r\n");
                OutputStream os = s.getOutputStream();
                os.write(req.toString().getBytes("UTF-8"));
                os.flush();
            }

            return read(s, maxBytes, sink);
        } finally {
            try {
                s.close();
            } catch (Throwable t) {
                /* 忽略 */
            }
            if (s != sock) {
                try {
                    sock.close();
                } catch (Throwable t) {
                    /* 忽略 */
                }
            }
        }
    }

    /* ================= TLS ================= */

    private static Socket handshake(Socket raw, String host, int port) throws Exception {
        SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
        // 用原域名建 SSLSocket：SNI 走域名，不是 IP
        SSLSocket s = (SSLSocket) f.createSocket(raw, host, port, true);
        harden(s, host);
        s.startHandshake();
        // 系统信任链由默认 TrustManager 保证；域名匹配自己再核一遍，
        // 这样即使某个系统版本不认 endpointIdentificationAlgorithm 也不会被中间人顶掉
        verifyHost(s, host);
        return s;
    }

    /**
     * 打开 SNI 和标准的主机名校验。这两个 API 都是 7.0 以后才有的，
     * minSdk 是 23，所以用反射调：老系统上直接跳过，不跳过安全——
     * 下面的 verifyHost 会自己把证书域名核一遍。
     */
    private static void harden(SSLSocket s, String host) {
        try {
            SSLParameters p = s.getSSLParameters();
            try {
                SSLParameters.class.getMethod("setEndpointIdentificationAlgorithm", String.class)
                        .invoke(p, "HTTPS");
            } catch (Throwable t) {
                /* 老系统没有，靠 verifyHost */
            }
            try {
                Class<?> cn = Class.forName("javax.net.ssl.SNIHostName");
                Object name = cn.getConstructor(String.class).newInstance(host);
                List<Object> names = new ArrayList<Object>();
                names.add(name);
                SSLParameters.class.getMethod("setServerNames", List.class).invoke(p, names);
            } catch (Throwable t) {
                /* 同上 */
            }
            s.setSSLParameters(p);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 证书里的域名必须真的是这个域名（支持通配符 *.a.com，只许最左一段是 *） */
    static boolean hostMatches(String certName, String host) {
        if (certName == null || host == null) return false;
        String a = certName.trim().toLowerCase(Locale.US);
        String h = host.trim().toLowerCase(Locale.US);
        if (a.length() == 0 || h.length() == 0) return false;
        if (a.equals(h)) return true;
        if (a.startsWith("*.")) {
            String suffix = a.substring(1); // ".a.com"
            if (!h.endsWith(suffix)) return false;
            String left = h.substring(0, h.length() - suffix.length());
            return left.length() > 0 && left.indexOf('.') < 0;
        }
        return false;
    }

    private static void verifyHost(SSLSocket s, String host) throws Exception {
        Certificate[] certs = s.getSession().getPeerCertificates();
        if (certs == null || certs.length == 0) {
            throw new SSLPeerUnverifiedException("服务器没给证书");
        }
        X509Certificate x = (X509Certificate) certs[0];
        Collection<List<?>> san = null;
        try {
            san = x.getSubjectAlternativeNames();
        } catch (Throwable t) {
            /* 没有 SAN 就走 CN */
        }
        if (san != null) {
            for (List<?> item : san) {
                if (item == null || item.size() < 2) continue;
                Object type = item.get(0);
                Object val = item.get(1);
                if (!(type instanceof Integer) || ((Integer) type).intValue() != 2) continue;
                if (val != null && hostMatches(String.valueOf(val), host)) return;
            }
        }
        // 最后看 CN（老证书没有 SAN 时）
        String dn = x.getSubjectX500Principal().getName();
        int i = dn.indexOf("CN=");
        if (i >= 0) {
            String cn = dn.substring(i + 3);
            int comma = cn.indexOf(',');
            if (comma >= 0) cn = cn.substring(0, comma);
            if (hostMatches(cn, host)) return;
        }
        throw new SSLPeerUnverifiedException("证书和域名对不上：" + host);
    }

    /* ================= 读响应 ================= */

    private static R read(Socket s, long maxBytes, Sink sink) throws Exception {
        InputStream in = s.getInputStream();
        String status = line(in);
        R r = new R();
        r.code = statusCode(status);
        if (r.code <= 0) throw new IOException("服务器返回的内容不是 HTTP");

        long len = -1;
        boolean chunked = false;
        boolean gzip = false;
        while (true) {
            String h = line(in);
            if (h.length() == 0) break;
            int p = h.indexOf(':');
            if (p <= 0) continue;
            String k = h.substring(0, p).trim().toLowerCase(Locale.US);
            String v = h.substring(p + 1).trim();
            if ("content-length".equals(k)) {
                try {
                    len = Long.parseLong(v);
                } catch (Exception e) {
                    len = -1;
                }
            } else if ("transfer-encoding".equals(k)) {
                chunked = v.toLowerCase(Locale.US).indexOf("chunked") >= 0;
            } else if ("content-encoding".equals(k)) {
                gzip = v.toLowerCase(Locale.US).indexOf("gzip") >= 0;
            } else if ("location".equals(k)) {
                r.location = v;
            }
        }
        if (gzip) in = new GZIPInputStream(in);
        if (chunked) {
            r.body = chunked(in, maxBytes, sink, len);
        } else if (len >= 0) {
            r.body = fixed(in, len, maxBytes, sink);
        } else {
            r.body = rest(in, maxBytes, sink);
        }
        return r;
    }

    private static int statusCode(String status) {
        if (status == null || !status.startsWith("HTTP/")) return -1;
        int a = status.indexOf(' ');
        if (a < 0) return -1;
        int b = status.indexOf(' ', a + 1);
        String code = b > a ? status.substring(a + 1, b) : status.substring(a + 1);
        try {
            return Integer.parseInt(code.trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static byte[] fixed(InputStream in, long len, long maxBytes, Sink sink) throws Exception {
        if (maxBytes > 0 && len > maxBytes) throw new IOException("返回内容太大（" + len + " 字节）");
        ByteArrayOutputStream bo = new ByteArrayOutputStream(len > 0 && len < 1048576 ? (int) len : 8192);
        byte[] buf = new byte[16384];
        long done = 0;
        while (done < len) {
            int want = (int) Math.min(buf.length, len - done);
            int n = in.read(buf, 0, want);
            // 说好这么多字节却没给完：宁可报错，也不能把半截内容当成功
            if (n < 0) throw new IOException("连接断了，内容不完整");
            bo.write(buf, 0, n);
            done += n;
            if (sink != null) sink.on(done, len);
        }
        return bo.toByteArray();
    }

    private static byte[] rest(InputStream in, long maxBytes, Sink sink) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        long done = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            if (n == 0) continue;
            done += n;
            if (maxBytes > 0 && done > maxBytes) throw new IOException("返回内容太大");
            bo.write(buf, 0, n);
            if (sink != null) sink.on(done, -1);
        }
        return bo.toByteArray();
    }

    private static byte[] chunked(InputStream in, long maxBytes, Sink sink, long total) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        long done = 0;
        while (true) {
            String head = lineOrNull(in);
            // 读到断连还等不到下一块的大小：以前这里会一直空转，现在直接报错
            if (head == null) throw new IOException("连接断了，内容不完整");
            if (head.length() == 0) continue; // 丢掉多余空行
            int semi = head.indexOf(';');
            if (semi > 0) head = head.substring(0, semi);
            long size;
            try {
                size = Long.parseLong(head.trim(), 16);
            } catch (Exception e) {
                throw new IOException("分块编码坏了");
            }
            if (size == 0) {
                // 吃掉 trailer
                while (true) {
                    String t = lineOrNull(in);
                    if (t == null || t.length() == 0) break;
                }
                break;
            }
            long left = size;
            byte[] buf = new byte[16384];
            while (left > 0) {
                int want = (int) Math.min(buf.length, left);
                int n = in.read(buf, 0, want);
                if (n < 0) throw new IOException("内容没传完就断了");
                bo.write(buf, 0, n);
                left -= n;
                done += n;
                if (maxBytes > 0 && done > maxBytes) throw new IOException("返回内容太大");
                if (sink != null) sink.on(done, total);
            }
            line(in); // 每块后面的空行
        }
        return bo.toByteArray();
    }

    /** 读一行（到 \n 为止，去掉 \r）；按字节读，避免中文头被按 char 拆坏 */
    private static String line(InputStream in) throws Exception {
        String s = lineOrNull(in);
        return s == null ? "" : s;
    }

    /** 同 line，但连接已断时返回 null —— 用来区分「空行」和「没数据了」 */
    private static String lineOrNull(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') bo.write(c);
            if (bo.size() > 16384) break;
        }
        if (c < 0 && bo.size() == 0) return null;
        return new String(bo.toByteArray(), "UTF-8");
    }

    /* ================= 小工具 ================= */

    static boolean isTls(String url) {
        if (url == null) return false;
        String s = url.trim().toLowerCase(Locale.US);
        return s.startsWith("https://");
    }

    /** 跳转前后是不是同一个站（主机名 + 端口都要一致；换子域、换端口都算换站，保守） */
    static boolean sameSite(String a, String b) {
        String ha = hostKey(a);
        String hb = hostKey(b);
        if (ha.length() == 0 || hb.length() == 0) return false;
        return ha.equals(hb) && portKey(a) == portKey(b);
    }

    private static int portKey(String url) {
        try {
            URL u = new URL(url);
            int p = u.getPort();
            if (p > 0) return p;
            return isTls(url) ? 443 : 80;
        } catch (Exception e) {
            return -1;
        }
    }

    private static String hostKey(String url) {
        try {
            String h = new URL(url).getHost();
            if (h == null) return "";
            h = h.trim().toLowerCase(Locale.US);
            if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
            return h;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 去掉可能带凭据的头。跨站跳转时用，防止把登录态送到别的服务器上。
     */
    static String stripCreds(String headers) {
        if (headers == null || headers.trim().length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = headers.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0 || line.startsWith("#")) continue;
            int p = line.indexOf(':');
            String k = p > 0 ? line.substring(0, p).trim() : "Cookie";
            String lk = k.toLowerCase(Locale.US);
            if ("cookie".equals(lk) || "authorization".equals(lk)
                    || "proxy-authorization".equals(lk) || "referer".equals(lk)
                    || "origin".equals(lk)) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** 把自定义头转成请求头文本；只接受 k: v，纯 Cookie 串当 Cookie 用 */
    private static String customHeaders(String headers) {
        if (headers == null || headers.trim().length() == 0) return "";
        StringBuilder sb = new StringBuilder();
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
                k = "Cookie";
                v = line;
            }
            if (k.length() == 0 || v.length() == 0) continue;
            String lk = k.toLowerCase(Locale.US);
            // 这几个必须由我们自己算，别让用户填的值把请求搞坏
            if ("host".equals(lk) || "content-length".equals(lk) || "connection".equals(lk)
                    || "transfer-encoding".equals(lk) || "accept-encoding".equals(lk)
                    || "content-type".equals(lk)) {
                continue;
            }
            sb.append(k).append(": ").append(v).append("\r\n");
        }
        return sb.toString();
    }

    /** 相对地址补全 */
    static String abs(String base, String loc) {
        if (loc == null) return "";
        String l = loc.trim();
        if (l.length() == 0) return "";
        String low = l.toLowerCase(Locale.US);
        if (low.startsWith("http://") || low.startsWith("https://")) return l;
        try {
            URL b = new URL(base);
            if (l.startsWith("//")) return b.getProtocol() + ":" + l;
            if (l.startsWith("/")) {
                int port = b.getPort();
                return b.getProtocol() + "://" + b.getHost() + (port > 0 ? ":" + port : "") + l;
            }
            String file = b.getFile();
            if (file == null || file.length() == 0) file = "/";
            int slash = file.lastIndexOf('/');
            return b.getProtocol() + "://" + b.getHost() + (b.getPort() > 0 ? ":" + b.getPort() : "")
                    + file.substring(0, slash + 1) + l;
        } catch (Exception e) {
            return "";
        }
    }

    private static String stripBrackets(String h) {
        if (h == null) return "";
        String s = h.trim();
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        return s;
    }
}
