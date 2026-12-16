package com.liteschedule.app;

import android.content.Context;
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * 后台静默刷新教务登录态。
 *
 * 为什么需要它：从教务系统导入时保存下来的 Cookie（正方 session）通常几十分钟
 * 就失效了，之后每次自动同步都会被 302 回登录页——表现就是「一直自动更新失败」。
 * 这里用用户自己填过、存在 Keystore 里的学号密码，在一个不可见的 WebView 里
 * 重走一遍登录流程（和用户手动登录完全同一条路，加密、验证码、跳转都由学校页面
 * 自己处理），登录成功后立刻用页面自身的同源 fetch 拉课表。
 *
 * 登录成功 = 新的 Cookie + 课表 JSON 一起回传，主界面直接用它覆盖本地课表。
 */
public class AutoLogin {

    public interface Cb {
        void ok(String kbJson, String cookie);

        void fail(String msg);
    }

    private static final int TIMEOUT_MS = 35000;
    private static final int MAX_FORM_TRIES = 4;

    private final Context ctx;
    private final ViewGroup host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Cb cb;

    private WebView web;
    private boolean done = false;
    private String base = "";
    /**
     * 网页当前所在的地址。JS 桥跑在 WebView 的工作线程，
     * 那里不能安全地调 web.getUrl()，所以页面开始加载时先记下来。
     */
    private volatile String curUrl = "";
    private String user = "";
    private String pass = "";
    private int xnm = 0;
    private int xqm = 3;
    private int formTries = 0;
    private int kbTries = 0;

    public AutoLogin(Context c, ViewGroup host, Cb cb) {
        this.ctx = c;
        this.host = host;
        this.cb = cb;
    }

    /* ================= 对外 ================= */

    public void start(String baseUrl, String account, String password, int xnm, int xqm) {
        base = baseOf(baseUrl);
        user = account == null ? "" : account.trim();
        pass = password == null ? "" : password;
        this.xnm = xnm;
        this.xqm = xqm;
        if (base.length() == 0) {
            finishFail("没有记下教务系统地址，先回设置里重新导入一次");
            return;
        }
        if (user.length() == 0 || pass.length() == 0) {
            finishFail("还没填学号密码");
            return;
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true);
            web = new WebView(ctx);
            WebSettings s = web.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setDatabaseEnabled(true);
            s.setLoadWithOverviewMode(true);
            s.setUseWideViewPort(true);
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            // 隐私：这个 WebView 只用来登一次录，不读本地文件、不记住表单
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setGeolocationEnabled(false);
            s.setSaveFormData(false);
            try {
                s.setSavePassword(false);
            } catch (Throwable t) {
                /* 忽略 */
            }
            if (Build.VERSION.SDK_INT >= 21) {
                s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
                CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
            }
            web.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onJsAlert(WebView v, String url, String msg,
                                         android.webkit.JsResult r) {
                    // 隐形 WebView 里不能弹原生对话框，否则登录流程会卡死
                    r.confirm();
                    return true;
                }
            });
            web.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                    // 尽早记下当前地址：JS 桥靠它判断这次调用来自哪个站点
                    curUrl = url == null ? "" : url;
                }

                @Override
                public void onPageFinished(WebView v, String url) {
                    if (url != null) curUrl = url;
                    onLoaded(url);
                }

                @Override
                public void onReceivedSslError(WebView v, final SslErrorHandler h, SslError e) {
                    // 隐形界面里没有地方给用户点「继续」，所以这里一律按最保守处理：
                    // 只放过「学校自己的域名 + 证书过期/未生效」这类配置问题，其余直接拒。
                    String url = e == null ? "" : e.getUrl();
                    int kind = e == null ? WebGuard.INVALID : e.getPrimaryError();
                    boolean ok = WebGuard.sslAction(base, url, kind) == WebGuard.ASK;
                    if (ok) h.proceed();
                    else h.cancel();
                    if (!ok) {
                        ui.post(new Runnable() {
                            public void run() {
                                finishFail("学校的网页证书有问题，为安全起见没有自动登录");
                            }
                        });
                    }
                }
            });
            try {
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    web.setImportantForAutofill(
                            android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                }
            } catch (Throwable t) {
                /* 忽略 */
            }
            web.addJavascriptInterface(new Bridge(), "KCB");

            // 必须挂进窗口才保证 JS 正常跑。容器只有 1dp（肉眼看不见），
            // 但 WebView 自己按 900×1400 布局，避免视口太窄把登录表单挤变形。
            host.addView(web, new ViewGroup.LayoutParams(900, 1400));
            web.setAlpha(0f);

            web.loadUrl(loginUrl(base));

            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!done) finishFail("自动登录超时（学校服务器没响应）");
                }
            }, TIMEOUT_MS);
        } catch (Throwable t) {
            finishFail("自动登录启动失败：" + t.getMessage());
        }
    }

    /** 用户中途离开界面时收尾 */
    public void cancel() {
        if (!done) finishFail("已取消");
    }

    /* ================= 流程 ================= */

    private void onLoaded(final String url) {
        if (done || web == null) return;
        String u = url == null ? "" : url;
        // 最关键的一道闸：只有在教务系统自己的域名上，才允许把学号和密码填进去。
        // 光看「像不像登录页」是不够的——任何页面只要路径里带 login_slogin 都会被认成
        // 登录页，被劫持到假站点时密码就送出去了。
        if (!WebGuard.sameRoot(base, u)) {
            if (isLoginPage(u)) {
                finishFail("登录页被跳到了非学校域名（" + Privacy.hostOf(u) + "），已停止自动登录");
            }
            return;
        }
        if (isLoginPage(u)) {
            if (formTries >= MAX_FORM_TRIES) {
                // 还停在登录页 = 没登进去。把页面上的错误提示抠出来，好告诉用户到底哪不对
                if (web != null) web.evaluateJavascript(pageTextJs(), null);
                ui.postDelayed(new Runnable() {
                    public void run() {
                        if (!done) finishFail("登录没成功：学号或密码可能不对");
                    }
                }, 1800);
                return;
            }
            formTries++;
            ui.postDelayed(new Runnable() {
                public void run() {
                    if (!done && web != null) web.evaluateJavascript(fillJs(), null);
                }
            }, 900L * formTries);
            return;
        }
        // 已经不是登录页 = 进了教务首页，可以拉课表
        if (u.indexOf("/jwglxt/") >= 0 || u.indexOf("/xtgl/") >= 0) {
            fetchKb();
        }
    }

    private void fetchKb() {
        if (done || web == null) return;
        if (kbTries > 4) {
            finishFail("登录成功，但取课表超时");
            return;
        }
        kbTries++;
        ui.postDelayed(new Runnable() {
            public void run() {
                if (!done && web != null) web.evaluateJavascript(kbJs(), null);
            }
        }, 800L * kbTries);
    }

    private class Bridge {
        @JavascriptInterface
        public void onKb(String url, String body) {
            // 只认这台教务自己的页面：登录页被跳到别处时，那边的脚本
            // 也能调到这里来，能塞一份假课表让我们当成真的存下来
            if (!WebGuard.bridgeAllowed(base, curUrl)) return;
            if (done) return;
            if (body == null || body.length() < 20) {
                fetchKb();
                return;
            }
            String cookie = "";
            try {
                CookieManager cm = CookieManager.getInstance();
                cookie = cm.getCookie(base + "/");
                if (cookie == null || cookie.length() == 0) cookie = cm.getCookie(base);
            } catch (Throwable t) {
                /* 忽略 */
            }
            final String k = body;
            final String ck = cookie == null ? "" : cookie;
            ui.post(new Runnable() {
                public void run() { finishOk(k, ck); }
            });
        }

        @JavascriptInterface
        public void onErr(String msg) {
            if (!WebGuard.bridgeAllowed(base, curUrl)) return;
            if (!done) fetchKb();
        }

        /** 登录失败时页面上的一句话错误提示 */
        @JavascriptInterface
        public void onPage(String text) {
            // 别处的页面不该能替教务处宣布「密码错了」
            if (!WebGuard.bridgeAllowed(base, curUrl)) return;
            if (done) return;
            String t = text == null ? "" : text.trim();
            String hit = pickError(t);
            finishFail(hit.length() > 0 ? "登录没成功：" + hit : "登录没成功：学号或密码可能不对");
        }

        @JavascriptInterface
        public void onLog(String tag) {
            /* 预留 */
        }
    }

    private void finishOk(String kb, String cookie) {
        if (done) return;
        done = true;
        kill();
        wipeMem();
        try {
            cb.ok(kb, cookie);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    private void finishFail(String msg) {
        if (done) return;
        done = true;
        kill();
        wipeMem();
        try {
            cb.fail(msg);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    /** 用完立刻把内存里的账号密码抹掉，并清掉网页留下的 Cookie / 表单 */
    private void wipeMem() {
        user = "";
        pass = "";
        xnm = 0;
        Privacy.clearWebData();
    }

    private void kill() {
        try {
            if (web != null) {
                web.stopLoading();
                if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
                web.destroy();
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
        web = null;
    }

    /* ================= 纯函数（可单测） ================= */

    /** 从任意教务地址推出「协议 + 主机 + /jwglxt」这个根 */
    public static String baseOf(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.length() == 0) return "";
        if (u.indexOf("://") < 0) u = "http://" + u;
        int schemeEnd = u.indexOf("://") + 3;
        int slash = u.indexOf('/', schemeEnd);
        String origin = slash < 0 ? u : u.substring(0, slash);
        String path = slash < 0 ? "" : u.substring(slash);
        // 去掉 query / fragment
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        int i = path.indexOf("/jwglxt");
        if (i >= 0) return origin + path.substring(0, i + 7);
        if (path.endsWith("/jwglxt/")) return origin + path.substring(0, path.length() - 1);
        return origin + "/jwglxt";
    }

    public static String loginUrl(String base) {
        return base + "/xtgl/login_slogin.html";
    }

    public static boolean isLoginPage(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        return u.indexOf("login_slogin") >= 0 || u.indexOf("/cas/login") >= 0
                || u.indexOf("login.xtgly") >= 0;
    }

    /** 把密码安全地塞进 JS 单引号字符串 */
    public static String escapeJs(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '\'') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c == '<') b.append("\\u003c");
            else if (c == '>') b.append("\\u003e");
            else b.append(c);
        }
        return b.toString();
    }

    private String fillJs() {
        String u = escapeJs(user), p = escapeJs(pass);
        return "(function(){"
                + "function q(s){try{return document.querySelector(s);}catch(e){return null;}}"
                + "var u=q('#yhm')||q('input[name=\"yhm\"]')||q('input[name=\"userName\"]')||q('input[type=\"text\"]');"
                + "var p=q('#mm')||q('input[name=\"mm\"]')||q('input[type=\"password\"]');"
                + "if(!u||!p){KCB.onLog('noform');return 'noform';}"
                + "u.value='" + u + "';p.value='" + p + "';"
                + "try{u.dispatchEvent(new Event('input',{bubbles:true}));}catch(e){}"
                + "try{p.dispatchEvent(new Event('input',{bubbles:true}));}catch(e){}"
                + "try{u.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}"
                + "try{p.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}"
                + "var b=q('#dl')||q('#loginButton')||q('#login')||q('button[type=\"submit\"]')"
                + "||q('input[type=\"submit\"]')||q('.btn-login')||q('.login-btn');"
                + "if(b){b.click();KCB.onLog('click');return 'click';}"
                + "try{var els=document.querySelectorAll('a,button,input,div,span');"
                + "for(var i=0;i<els.length;i++){var t=(els[i].innerText||els[i].value||'')"
                + ".replace(/\\s/g,'');if(t==='登录'||t==='立即登录'||t==='登入'){"
                + "els[i].click();KCB.onLog('txt');return 'txt';}}}catch(e){}"
                + "try{if(typeof window.login==='function'){window.login();KCB.onLog('fn');return 'fn';}}catch(e){}"
                + "if(u.form){u.form.submit();KCB.onLog('submit');return 'submit';}"
                + "KCB.onLog('nobtn');return 'nobtn';"
                + "})();";
    }

    private String kbJs() {
        if (xnm <= 0) xnm = guessXnm();
        String body = "xnm=" + xnm + "&xqm=" + xqm + "&kzlx=ck";
        return "(function(){try{"
                + "var p=location.pathname.split('/');var ctx='/'+p[1];"
                + "var u=ctx+'/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151';"
                + "fetch(u,{method:'POST',credentials:'include',"
                + "headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'" + body + "'})"
                + ".then(function(r){return r.text();})"
                + ".then(function(t){KCB.onKb(u,t);})"
                + ".catch(function(e){KCB.onErr(''+e);});"
                + "}catch(e){KCB.onErr(''+e);}})();";
    }

    private String pageTextJs() {
        return "(function(){try{var t=document.body?document.body.innerText:'';"
                + "t=t.replace(/\\s+/g,' ').slice(0,300);KCB.onPage(''+t);"
                + "}catch(e){KCB.onPage('');}})();";
    }

    /**
     * 从登录页的整页文字里挑出真正的错误提示。
     * 登录页本身全是「用户名 密码 登录」这类字样，不能整段拿去当错误。
     */
    public static String pickError(String pageText) {
        if (pageText == null) return "";
        String t = pageText.replaceAll("\\s+", " ").trim();
        if (t.length() == 0) return "";
        String[] keys = {"密码不正确", "密码错误", "用户名或密码", "用户名不存在", "账号不存在",
                "账号或密码", "登录失败", "验证码", "已锁定", "被锁定", "禁止登录", "无效"};
        for (int i = 0; i < keys.length; i++) {
            int p = t.indexOf(keys[i]);
            if (p < 0) continue;
            int s = Math.max(0, p - 12);
            int e = Math.min(t.length(), p + keys[i].length() + 24);
            return t.substring(s, e).trim();
        }
        return "";
    }

    /** 没记下学年时按 9 月开学推：9 月及以后算今年，否则算去年 */
    public static int guessXnm() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int y = c.get(java.util.Calendar.YEAR);
        return c.get(java.util.Calendar.MONTH) + 1 >= 9 ? y : y - 1;
    }
}
