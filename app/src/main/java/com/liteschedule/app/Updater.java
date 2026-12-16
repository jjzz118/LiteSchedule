package com.liteschedule.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用内自动更新：
 * 1. 默认指向 GitHub 仓库（jjzz118/LiteSchedule），优先读取 Release 里的 version.json（绕开 api.github.com 403 限流）；
 * 2. 检查更新与下载安装包均内置国内多线路自动故障转移（gh-proxy.com / hk.gh-proxy.com / ghfast.top / 直连）；
 * 3. 下载完成后校验 ZIP 魔数、可选 SHA-256 及 APK 包名与签名证书，再通过 ApkProvider 拉起系统安装器。
 */
public class Updater {

    public static final String APK_NAME = "kcb-update.apk";

    /** 同一个版本点了「以后再说」后，多久内不再自动打扰（毫秒） */
    public static final long SNOOZE_MS = 24L * 3600L * 1000L;

    /** 自动检查的最小间隔：来回切前后台不算「进入软件」，10 分钟内不重复请求（毫秒） */
    public static final long CHECK_GAP_MS = 10L * 60L * 1000L;

    /** 默认 GitHub 更新仓库（可长按「检查新版本」修改为其他仓库或自定义 version.json 地址） */
    public static final String DEFAULT_UPDATE_SOURCE = "jjzz118/LiteSchedule";
    public static final String DEFAULT_UPDATE_URL = DEFAULT_UPDATE_SOURCE;

    /** 内置国内免代理加速线路（按顺序自动故障转移，最后回退直连） */
    public static final String[] DEFAULT_CHINA_PROXIES = {
            "https://gh-proxy.com/",
            "https://hk.gh-proxy.com/",
            "https://ghfast.top/"
    };

    private static final int CHECK_CONNECT_TIMEOUT_MS = 7000;
    private static final int CHECK_READ_TIMEOUT_MS = 10000;
    private static final int DOWNLOAD_CONNECT_TIMEOUT_MS = 10000;
    private static final int DOWNLOAD_READ_TIMEOUT_MS = 20000;
    private static final int MAX_REDIRECTS = 6;
    private static final int MAX_MANIFEST_BYTES = 2 * 1024 * 1024;
    private static final String USER_AGENT = "LiteSchedule-Android-Updater";

    private static final Pattern OWNER_REPO_PATTERN =
            Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final Pattern GITHUB_URL_PATTERN =
            Pattern.compile("^https?://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\\.git)?(?:/.*)?$",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern GITHUB_API_PATTERN =
            Pattern.compile("^https?://api\\.github\\.com/repos/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/releases",
                    Pattern.CASE_INSENSITIVE);

    public enum SourceType {
        GITHUB_RELEASES,
        CUSTOM_JSON
    }

    public static class Endpoint {
        public final String url;
        public final SourceType type;
        public final String githubRepo;

        public Endpoint(String url, SourceType type, String githubRepo) {
            this.url = url;
            this.type = type;
            this.githubRepo = githubRepo;
        }
    }

    public static class Candidate {
        public final String url;
        public final SourceType type;

        public Candidate(String url, SourceType type) {
            this.url = url;
            this.type = type;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Candidate)) return false;
            Candidate that = (Candidate) o;
            return url.equals(that.url) && type == that.type;
        }

        @Override
        public int hashCode() {
            return url.hashCode() * 31 + type.hashCode();
        }
    }

    public static class Info {
        public int code;
        public String name = "";
        public String url = "";
        public String note = "";
        /** 可选：发布方声明的安装包 sha256（version.json 里写了才校验） */
        public String sha = "";
        public String publishedAt = "";
    }

    public interface CheckCb {
        void ok(Info info);
        void err(String msg);
    }

    public interface DownloadProgress {
        void on(long done, long total);
    }

    public interface DownloadCb {
        void ok(File apk);
        void err(String msg);
    }

    /* ================= 线路解析与多镜构建 ================= */

    /**
     * 解析用户配置的更新源：
     * - "owner/repo" 或 "https://github.com/owner/repo" -> GitHub Releases
     * - 其他 http(s) URL -> 自定义 version.json
     */
    public static Endpoint resolveEndpoint(String rawSource) {
        String trimmed = rawSource == null ? "" : rawSource.trim();
        if (trimmed.isEmpty()) return null;

        if (OWNER_REPO_PATTERN.matcher(trimmed).matches()) {
            return new Endpoint(
                    "https://api.github.com/repos/" + trimmed + "/releases/latest",
                    SourceType.GITHUB_RELEASES,
                    trimmed
            );
        }

        Matcher ghMatch = GITHUB_URL_PATTERN.matcher(trimmed);
        String lower = trimmed.toLowerCase(Locale.US);
        if (ghMatch.find() && !lower.contains("/raw/") && !lower.endsWith(".json")) {
            String repo = ghMatch.group(1);
            return new Endpoint(
                    "https://api.github.com/repos/" + repo + "/releases/latest",
                    SourceType.GITHUB_RELEASES,
                    repo
            );
        }

        Matcher apiMatch = GITHUB_API_PATTERN.matcher(trimmed);
        if (apiMatch.find()) {
            return new Endpoint(trimmed, SourceType.GITHUB_RELEASES, apiMatch.group(1));
        }

        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return new Endpoint(trimmed, SourceType.CUSTOM_JSON, null);
        }

        return null;
    }

    /**
     * 生成有序的检查更新候选线路：
     * GitHub 仓库优先走 Release 的 version.json（免 API 403 限流）：
     *   国内加速镜像 -> GitHub 直连 version.json -> GitHub Releases API 兜底
     */
    public static List<Candidate> buildCheckCandidates(Endpoint endpoint, String customProxyPrefix) {
        LinkedHashSet<Candidate> out = new LinkedHashSet<Candidate>();
        List<String> proxies = buildProxyList(customProxyPrefix);

        if (endpoint.type == SourceType.GITHUB_RELEASES
                && endpoint.githubRepo != null && !endpoint.githubRepo.trim().isEmpty()) {
            String manifestUrl = "https://github.com/" + endpoint.githubRepo + "/releases/latest/download/version.json";
            for (String proxy : proxies) {
                out.add(new Candidate(applyProxyPrefix(manifestUrl, proxy), SourceType.CUSTOM_JSON));
            }
            out.add(new Candidate(manifestUrl, SourceType.CUSTOM_JSON));
            out.add(new Candidate(endpoint.url, SourceType.GITHUB_RELEASES));
        } else {
            if (isGitHubDownloadableUrl(endpoint.url)) {
                for (String proxy : proxies) {
                    out.add(new Candidate(applyProxyPrefix(endpoint.url, proxy), SourceType.CUSTOM_JSON));
                }
            }
            out.add(new Candidate(endpoint.url, SourceType.CUSTOM_JSON));
        }

        return new ArrayList<Candidate>(out);
    }

    /** 生成有序的 APK 下载候选线路（自定义代理 -> 内置国内代理 -> 直连） */
    public static List<String> buildDownloadCandidates(String rawApkUrl, String customProxyPrefix) {
        String cleanUrl = stripKnownProxyPrefix(rawApkUrl == null ? "" : rawApkUrl.trim());
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        if (isGitHubDownloadableUrl(cleanUrl)) {
            for (String proxy : buildProxyList(customProxyPrefix)) {
                out.add(applyProxyPrefix(cleanUrl, proxy));
            }
        }
        if (!cleanUrl.isEmpty()) {
            out.add(cleanUrl);
        }
        return new ArrayList<String>(out);
    }

    public static String applyProxyPrefix(String downloadUrl, String proxyPrefix) {
        String url = downloadUrl == null ? "" : downloadUrl.trim();
        String prefix = proxyPrefix == null ? "" : proxyPrefix.trim();
        if (prefix.isEmpty() || !isGitHubDownloadableUrl(url)) {
            return url;
        }
        String normalized = prefix.endsWith("/") ? prefix : (prefix + "/");
        return normalized + url;
    }

    public static String stripKnownProxyPrefix(String url) {
        if (url == null) return "";
        String lower = url.toLowerCase(Locale.US);
        int idx = lower.indexOf("https://github.com/", 1);
        if (idx > 0) return url.substring(idx);
        int rawIdx = lower.indexOf("https://raw.githubusercontent.com/", 1);
        if (rawIdx > 0) return url.substring(rawIdx);
        return url;
    }

    public static boolean isGitHubDownloadableUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.startsWith("https://github.com/")
                || lower.startsWith("https://raw.githubusercontent.com/");
    }

    /** 返回用于网络自检展示的主检查 URL */
    public static String primaryCheckUrl(String rawSource) {
        String src = (rawSource == null || rawSource.trim().isEmpty()) ? DEFAULT_UPDATE_SOURCE : rawSource.trim();
        Endpoint ep = resolveEndpoint(src);
        if (ep == null) return "";
        List<Candidate> list = buildCheckCandidates(ep, "");
        return list.isEmpty() ? ep.url : list.get(0).url;
    }

    private static List<String> buildProxyList(String customProxyPrefix) {
        LinkedHashSet<String> list = new LinkedHashSet<String>();
        String custom = customProxyPrefix == null ? "" : customProxyPrefix.trim();
        if (!custom.isEmpty()) {
            list.add(custom.endsWith("/") ? custom : (custom + "/"));
        }
        for (String p : DEFAULT_CHINA_PROXIES) {
            list.add(p);
        }
        return new ArrayList<String>(list);
    }

    /* ================= 版本解析与比较 ================= */

    public static Info parse(String raw) throws Exception {
        return parseCustomManifestJson(raw);
    }

    public static Info parseCustomManifestJson(String raw) throws Exception {
        String s = raw == null ? "" : raw.trim();
        int b = s.indexOf('{');
        if (b < 0) throw new Exception("更新信息格式不对");
        s = s.substring(b);
        JSONObject o = new JSONObject(s);
        JSONObject d = o.optJSONObject("data");
        if (d != null) o = d;

        Info in = new Info();
        in.code = o.optInt("versionCode", o.optInt("version_code", o.optInt("code", 0)));
        String name = firstNonEmpty(
                o.optString("versionName", ""),
                o.optString("version_name", ""),
                o.optString("version", ""),
                o.optString("tag_name", ""),
                o.optString("name", "")
        );
        in.name = cleanVersionLabel(name);
        String url = firstNonEmpty(
                o.optString("apkUrl", ""),
                o.optString("downloadUrl", ""),
                o.optString("url", ""),
                o.optString("apk", "")
        );
        in.url = stripKnownProxyPrefix(url);
        in.note = firstNonEmpty(
                o.optString("changelog", ""),
                o.optString("releaseNotes", ""),
                o.optString("note", ""),
                o.optString("desc", ""),
                o.optString("body", "")
        );
        in.sha = firstNonEmpty(o.optString("sha256", ""), o.optString("sha", ""));
        in.publishedAt = o.optString("publishedAt", "").trim();

        if (in.url.isEmpty()) throw new Exception("更新信息里没有下载地址（apkUrl / url）");
        if (in.code <= 0 && in.name.isEmpty()) throw new Exception("更新信息里缺少版本号");
        return in;
    }

    public static Info parseGitHubReleaseJson(String raw) throws Exception {
        String s = raw == null ? "" : raw.trim();
        int b = s.indexOf('{');
        if (b < 0) throw new Exception("GitHub Release 返回格式不对");
        JSONObject root = new JSONObject(s.substring(b));
        String versionName = firstNonEmpty(root.optString("tag_name", ""), root.optString("name", ""));
        if (versionName.isEmpty()) throw new Exception("Release 缺少版本号");

        JSONArray assets = root.optJSONArray("assets");
        if (assets == null) throw new Exception("Release 还没有上传 APK 安装包");

        String fallbackApkUrl = "";
        String preferredApkUrl = "";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String assetName = asset.optString("name", "").toLowerCase(Locale.US);
            String downloadUrl = asset.optString("browser_download_url", "").trim();
            if (assetName.endsWith(".apk") && !downloadUrl.isEmpty()) {
                if (fallbackApkUrl.isEmpty()) fallbackApkUrl = downloadUrl;
                if (assetName.contains("release") || !assetName.contains("debug")) {
                    preferredApkUrl = downloadUrl;
                    break;
                }
            }
        }
        String apkUrl = !preferredApkUrl.isEmpty() ? preferredApkUrl : fallbackApkUrl;
        if (apkUrl.isEmpty()) throw new Exception("Release 中未找到 .apk 安装包");

        Info in = new Info();
        in.code = 0;
        in.name = cleanVersionLabel(versionName);
        in.url = stripKnownProxyPrefix(apkUrl);
        in.note = root.optString("body", "").trim();
        if (in.note.isEmpty()) in.note = "新版本已发布，建议更新。";
        in.publishedAt = root.optString("published_at", "").trim();
        return in;
    }

    public static boolean isNewerVersion(String remoteName, int remoteCode,
                                         String currentName, int currentCode) {
        if (remoteCode > 0) {
            return remoteCode > currentCode;
        }
        return compareSemVer(remoteName, currentName) > 0;
    }

    public static int compareSemVer(String remote, String current) {
        List<Integer> rParts = parseNumericParts(remote);
        List<Integer> cParts = parseNumericParts(current);
        int maxLen = Math.max(rParts.size(), cParts.size());
        for (int i = 0; i < maxLen; i++) {
            int rv = i < rParts.size() ? rParts.get(i) : 0;
            int cv = i < cParts.size() ? cParts.get(i) : 0;
            if (rv != cv) return rv < cv ? -1 : 1;
        }
        return 0;
    }

    public static String cleanVersionLabel(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        return s.trim();
    }

    private static List<Integer> parseNumericParts(String version) {
        String core = cleanVersionLabel(version);
        int dash = core.indexOf('-');
        if (dash >= 0) core = core.substring(0, dash);
        int plus = core.indexOf('+');
        if (plus >= 0) core = core.substring(0, plus);
        ArrayList<Integer> parts = new ArrayList<Integer>();
        if (core.isEmpty()) return parts;
        String[] segs = core.split("\\.");
        for (String seg : segs) {
            StringBuilder digits = new StringBuilder();
            for (int i = 0; i < seg.length(); i++) {
                char ch = seg.charAt(i);
                if (ch >= '0' && ch <= '9') digits.append(ch);
                else break;
            }
            if (digits.length() > 0) {
                try {
                    parts.add(Integer.parseInt(digits.toString()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return parts;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null) {
                String t = v.trim();
                if (!t.isEmpty()) return t;
            }
        }
        return "";
    }

    /** 自动检查拿到版本信息后，是否需要弹提醒 */
    public static boolean shouldPrompt(int infoCode, int curCode,
                                       int skipCode, long skipAt, long now) {
        if (infoCode <= curCode) return false;
        if (infoCode == skipCode && now - skipAt < SNOOZE_MS) return false;
        return true;
    }

    public static boolean shouldPrompt(Info info, int curCode, String curName,
                                       int skipCode, long skipAt, long now) {
        if (info == null) return false;
        if (!isNewerVersion(info.name, info.code, curName, curCode)) return false;
        int token = info.code > 0 ? info.code : versionHashToken(info.name);
        if (token != 0 && token == skipCode && now - skipAt < SNOOZE_MS) return false;
        return true;
    }

    public static int skipTokenFor(Info info) {
        if (info == null) return 0;
        return info.code > 0 ? info.code : versionHashToken(info.name);
    }

    private static int versionHashToken(String name) {
        if (name == null || name.isEmpty()) return 0;
        int h = name.hashCode() & 0x7FFFFFFF;
        return h == 0 ? 1 : h;
    }

    /**
     * 把 version.json 里的相对地址补全成绝对地址。
     */
    public static String resolve(String base, String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.length() == 0) return "";
        String b = base == null ? "" : base.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        if (b.length() == 0) return u;
        if (u.startsWith("//")) {
            return (b.startsWith("https") ? "https:" : "http:") + u;
        }
        int q = b.indexOf('?');
        String baseQuery = "";
        if (q >= 0) {
            baseQuery = b.substring(q);
            b = b.substring(0, q);
        }
        String out;
        if (u.startsWith("/")) {
            int p = b.indexOf("://");
            if (p < 0) {
                out = b + u;
            } else {
                int slash = b.indexOf('/', p + 3);
                out = (slash > 0 ? b.substring(0, slash) : b) + u;
            }
        } else {
            int slash = b.lastIndexOf('/');
            out = (slash > 0 ? b.substring(0, slash + 1) : b + "/") + u;
        }
        if (baseQuery.length() > 0 && out.indexOf('?') < 0) out = out + baseQuery;
        return out;
    }

    /* ================= 多线路自动故障转移网络请求 ================= */

    public static void checkAsync(final String rawSource, final CheckCb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                String src = (rawSource == null || rawSource.trim().isEmpty())
                        ? DEFAULT_UPDATE_SOURCE : rawSource.trim();
                Endpoint endpoint = resolveEndpoint(src);
                if (endpoint == null) {
                    postMain(new Runnable() {
                        @Override
                        public void run() { cb.err("更新源格式不正确，请填写如 jjzz118/LiteSchedule 或 https://.../version.json"); }
                    });
                    return;
                }

                List<Candidate> candidates = buildCheckCandidates(endpoint, "");
                String lastError = null;
                for (Candidate c : candidates) {
                    try {
                        String json = fetchJsonText(c.url);
                        final Info info = (c.type == SourceType.GITHUB_RELEASES)
                                ? parseGitHubReleaseJson(json)
                                : parseCustomManifestJson(json);
                        if (!info.url.startsWith("http://") && !info.url.startsWith("https://")) {
                            info.url = resolve(c.url, info.url);
                        }
                        postMain(new Runnable() {
                            @Override
                            public void run() { cb.ok(info); }
                        });
                        return;
                    } catch (Exception e) {
                        lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    }
                }
                final String finalErr = lastError != null
                        ? "所有更新线路均连接失败：" + lastError
                        : "所有更新线路均连接失败，请稍后重试";
                postMain(new Runnable() {
                    @Override
                    public void run() { cb.err(finalErr); }
                });
            }
        }, "kcb-update-check").start();
    }

    public static void downloadAsync(final Context ctx, final Info info,
                                     final DownloadProgress progress, final DownloadCb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String> candidates = buildDownloadCandidates(info.url, "");
                if (candidates.isEmpty()) {
                    postMain(new Runnable() {
                        @Override
                        public void run() { cb.err("更新包下载地址为空"); }
                    });
                    return;
                }

                File finalFile = new File(ctx.getCacheDir(), APK_NAME);
                File tempFile = new File(ctx.getCacheDir(), APK_NAME + ".part");
                String lastError = null;

                for (String candidateUrl : candidates) {
                    if (!isHttps(candidateUrl)) {
                        lastError = "拒绝不安全的非 HTTPS 下载地址：" + candidateUrl;
                        continue;
                    }
                    if (tempFile.exists()) tempFile.delete();
                    try {
                        downloadSingleUrl(candidateUrl, tempFile, progress);
                        if (!isValidApkZip(tempFile)) {
                            tempFile.delete();
                            throw new IOException("当前线路返回的不是有效 APK，切换下一条线路");
                        }
                        if (info.sha != null && !info.sha.isEmpty()) {
                            String got = sha256(tempFile);
                            if (!info.sha.equalsIgnoreCase(got)) {
                                tempFile.delete();
                                throw new IOException("安装包 SHA-256 校验未通过，切换下一条线路");
                            }
                        }
                        if (finalFile.exists()) finalFile.delete();
                        if (!tempFile.renameTo(finalFile)) {
                            copyFile(tempFile, finalFile);
                            tempFile.delete();
                        }
                        final long size = finalFile.length();
                        if (progress != null) {
                            postMain(new Runnable() {
                                @Override
                                public void run() { progress.on(size, size); }
                            });
                        }
                        final File ready = finalFile;
                        postMain(new Runnable() {
                            @Override
                            public void run() { cb.ok(ready); }
                        });
                        return;
                    } catch (Exception e) {
                        if (tempFile.exists()) tempFile.delete();
                        lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    }
                }

                final String finalErr = lastError != null
                        ? "所有下载线路均失败：" + lastError
                        : "所有下载线路均失败，请检查网络后重试";
                postMain(new Runnable() {
                    @Override
                    public void run() { cb.err(finalErr); }
                });
            }
        }, "kcb-update-dl").start();
    }

    private static String fetchJsonText(String urlString) throws IOException {
        HttpURLConnection conn = openConnectionFollowingRedirects(
                urlString, CHECK_CONNECT_TIMEOUT_MS, CHECK_READ_TIMEOUT_MS);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) continue;
                bo.write(buf, 0, n);
                if (bo.size() > MAX_MANIFEST_BYTES) {
                    throw new IOException("更新描述文件过大");
                }
            }
            in.close();
            String text = new String(bo.toByteArray(), "UTF-8");
            if (!text.trim().startsWith("{")) {
                throw new IOException("返回的不是 JSON 格式");
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadSingleUrl(String urlString, File tempFile,
                                          final DownloadProgress progress) throws IOException {
        HttpURLConnection conn = openConnectionFollowingRedirects(
                urlString, DOWNLOAD_CONNECT_TIMEOUT_MS, DOWNLOAD_READ_TIMEOUT_MS);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("下载失败（HTTP " + code + "）");
            }
            final long totalBytes = Build.VERSION.SDK_INT >= 24
                    ? conn.getContentLengthLong()
                    : conn.getContentLength();
            long downloadedBytes = 0L;
            long lastReportedBytes = -1L;

            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tempFile);
            try {
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n == 0) continue;
                    out.write(buf, 0, n);
                    downloadedBytes += n;
                    if (progress != null
                            && (downloadedBytes - lastReportedBytes >= 64 * 1024 || downloadedBytes == totalBytes)) {
                        lastReportedBytes = downloadedBytes;
                        final long doneNow = downloadedBytes;
                        postMain(new Runnable() {
                            @Override
                            public void run() { progress.on(doneNow, totalBytes); }
                        });
                    }
                }
                out.flush();
            } finally {
                try { out.close(); } catch (Throwable ignored) { }
                try { in.close(); } catch (Throwable ignored) { }
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openConnectionFollowingRedirects(
            String initialUrl, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String currentUrl = initialUrl;
        for (int hop = 0; hop < MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(currentUrl).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/vnd.github+json, application/json, */*");
            conn.setRequestProperty("Accept-Encoding", "identity");

            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("重定向缺少目标地址");
                }
                currentUrl = new URL(new URL(currentUrl), location).toString();
            } else {
                return conn;
            }
        }
        throw new IOException("重定向次数过多");
    }

    public static boolean isValidApkZip(File file) {
        if (file == null || !file.isFile() || file.length() < 1024) return false;
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            byte[] header = new byte[4];
            if (in.read(header) < 4) return false;
            return header[0] == 0x50
                    && header[1] == 0x4B
                    && header[2] == 0x03
                    && header[3] == 0x04;
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        } finally {
            try { out.close(); } catch (Throwable ignored) { }
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    private static void postMain(Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    /* ================= 本机版本与权限 ================= */

    /** 当前已安装的 versionCode */
    public static int currentCode(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String currentName(Activity a) {
        try {
            PackageInfo pi = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    public static File apkFile(Activity a) {
        return new File(a.getCacheDir(), APK_NAME);
    }

    /** 系统是否允许本应用安装 APK（Android 8.0+ 需要用户单独授权） */
    public static boolean canInstall(Activity a) {
        if (Build.VERSION.SDK_INT >= 26) {
            return a.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    public static void openInstallSetting(Activity a) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
                return;
            } catch (Exception e) {
                /* 落到下面 */
            }
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        } catch (Exception e) {
            /* 忽略 */
        }
    }

    /** 更新包下载地址必须是 https——明文下载等于把安装包交给路上的任何人 */
    public static boolean isHttps(String url) {
        if (url == null) return false;
        return url.trim().toLowerCase(Locale.US).startsWith("https://");
    }

    /* ================= 安装包校验（防替换） ================= */

    private static byte[][] toBytes(Signature[] ss) {
        if (ss == null || ss.length == 0) return null;
        byte[][] out = new byte[ss.length][];
        for (int i = 0; i < ss.length; i++) out[i] = ss[i] == null ? new byte[0] : ss[i].toByteArray();
        return out;
    }

    /** 当前已安装版本的签名证书；读不到返回 null */
    public static byte[][] installedCerts(Activity a) {
        try {
            PackageManager pm = a.getPackageManager();
            String pkg = a.getPackageName();
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi != null && pi.signingInfo != null) {
                    byte[][] r = toBytes(pi.signingInfo.getApkContentsSigners());
                    if (r != null) return r;
                }
            }
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            return pi == null ? null : toBytes(pi.signatures);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 某个 APK 文件里的签名证书；读不到返回 null */
    public static byte[][] apkCerts(Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            String path = apk.getAbsolutePath();
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo pi = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi != null && pi.signingInfo != null) {
                    byte[][] r = toBytes(pi.signingInfo.getApkContentsSigners());
                    if (r != null) return r;
                }
            }
            PackageInfo pi = pm.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
            return pi == null ? null : toBytes(pi.signatures);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 两组证书是否完全一致（顺序无关） */
    public static boolean sameCerts(byte[][] a, byte[][] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) return false;
        ArrayList<String> left = new ArrayList<String>();
        for (int i = 0; i < a.length; i++) left.add(hex(a[i]));
        for (int i = 0; i < b.length; i++) {
            if (!left.remove(hex(b[i]))) return false;
        }
        return left.isEmpty();
    }

    public static String hex(byte[] b) {
        if (b == null) return "";
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    /** 证书指纹（给人看的短串） */
    public static String fingerprint(byte[][] certs) {
        if (certs == null || certs.length == 0) return "";
        String h = hex(certs[0]);
        return h.length() <= 16 ? h : h.substring(0, 16);
    }

    /** 文件的 sha256（小写十六进制）；失败返回空串 */
    public static String sha256(File f) {
        if (f == null || !f.isFile()) return "";
        InputStream in = null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            in = new FileInputStream(f);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n == 0) continue;
                md.update(buf, 0, n);
            }
            return hex(md.digest());
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Throwable t) { }
        }
    }

    /**
     * 装之前先把关：包名必须是本应用，签名证书必须和当前版本一模一样。
     *
     * @return null 表示通过；否则返回不能装的原因
     */
    public static String verifyApk(Activity a, File apk) {
        if (apk == null || !apk.isFile() || apk.length() < 1024) return "安装包不完整";
        try {
            PackageManager pm = a.getPackageManager();
            PackageInfo np = pm.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (np == null) return "安装包已损坏，系统认不出来";
            if (np.packageName == null || !a.getPackageName().equals(np.packageName)) {
                return "这个包不是「轻课表」（包名 " + np.packageName + "），已拒绝";
            }
        } catch (Throwable t) {
            return "安装包已损坏（" + t.getClass().getSimpleName() + "）";
        }
        byte[][] mine = installedCerts(a);
        byte[][] theirs = apkCerts(a, apk);
        if (mine == null || theirs == null) return "读不到签名，为安全起见不装";
        if (!sameCerts(mine, theirs)) {
            return "签名对不上：当前 " + fingerprint(mine) + "，安装包 " + fingerprint(theirs)
                    + "。这个包不是用同一把私钥签的，可能是被替换过的，已拒绝安装。";
        }
        return null;
    }

    public static boolean install(Activity a, File apk) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(ApkProvider.uriFor(apk.getName()),
                    "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
