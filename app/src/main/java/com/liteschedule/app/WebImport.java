package com.liteschedule.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.net.URL;
import java.util.ArrayList;

/**
 * 在 App 内打开学校的课表页面，你自己登录，登录后的课表请求被自动截获并解析。
 *
 * 为什么这么做：课表数据在教务系统里，必须有登录态才能读。与其让你在电脑上 F12
 * 复制 cURL，不如把「登录 + 抓取」都放进 App —— 一次登录，之后自动同步。
 *
 * 抓到的不只是课程，还有接口地址、请求方式、POST 内容和 Cookie，
 * 全部回传给设置页保存，以后「打开时自动更新」就靠这套去拉。
 */
public class WebImport extends Activity {

    public static final String EXTRA_URL = "url";
    /** 教务模式：学年 + 正方学期码。大于 0 表示登录后主动去拉课表接口 */
    public static final String EXTRA_XNM = "xnm";
    public static final String EXTRA_XQM = "xqm";
    /** 主界面开了「防截屏」的话，登录页也别让人截 */
    public static final String EXTRA_SECURE = "secure";
    /** 回传：接口地址 / 请求方式 / POST 内容 / 响应体 / Cookie */
    public static final String RES_URL = "res_url";
    public static final String RES_METHOD = "res_method";
    public static final String RES_BODY = "res_body";
    public static final String RES_RESP = "res_resp";
    public static final String RES_COOKIE = "res_cookie";
    public static final String RES_COUNT = "res_count";

    private static final String UA_DEFAULT = null; // 用系统默认
    private static final String UA_WECHAT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36 "
                    + "MMWEBID/2345 MicroMessenger/8.0.40.2420(0x28002837) WeChat/arm64 Weixin "
                    + "NetType/WIFI Language/zh_CN ABI/arm64";
    private static final String UA_WXWORK =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Version/4.0 Chrome/116.0.0.0 Mobile Safari/537.36 "
                    + "wxwork/4.1.26 MicroMessenger/7.0.1 Language/zh ColorScheme/Light";

    private WebView web;
    private TextView status;
    private TextView btn;
    private ProgressBar bar;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String ua = UA_DEFAULT;
    private String defaultUa = "";
    private String startUrl = "";
    private int xnm = 0;
    private int xqm = 3;
    private int bestCount = 0;
    private String bestResp = "";
    private String bestUrl = "";
    private String bestMethod = "GET";
    private String bestBody = "";
    /** 抓到过的每个候选：{url, 方法, 课程数, 响应长度} */
    private final ArrayList<String[]> cands = new ArrayList<String[]>();
    /**
     * 网页当前所在的地址。JS 桥在 WebView 的工作线程被调用，
     * 那里不能安全地调 web.getUrl()，所以在页面开始加载时先记下来。
     */
    private volatile String curUrl = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.density = getResources().getDisplayMetrics().density;

        final String start = getIntent().getStringExtra(EXTRA_URL);
        if (start == null || start.trim().length() == 0) {
            finish();
            return;
        }
        startUrl = start;
        xnm = getIntent().getIntExtra(EXTRA_XNM, 0);
        xqm = getIntent().getIntExtra(EXTRA_XQM, 3);
        if (getIntent().getBooleanExtra(EXTRA_SECURE, false)) {
            try {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } catch (Throwable t) {
                /* 忽略 */
            }
        }

        CookieManager.getInstance().setAcceptCookie(true);

        setContentView(buildUi(start));
        if (Build.VERSION.SDK_INT >= 21) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        }
        web.loadUrl(start);
    }

    /* ================= 界面 ================= */

    private View buildUi(final String start) {
        LinearLayout root = Ui.colFull(this);
        root.setBackgroundColor(Color.WHITE);

        /* 顶栏 */
        LinearLayout bar = Ui.rowFull(this);
        bar.setBackgroundColor(Color.parseColor("#F5F6F8"));
        bar.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(8), Ui.dp(10));

        TextView back = Ui.tv(this, "‹", 24f, Color.parseColor("#14161A"), false);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        bar.addView(back, Ui.lp(Ui.dp(36), Ui.dp(36)));

        LinearLayout titles = Ui.col(this);
        TextView t1 = Ui.tv(this, "登录学校系统", 15f, Color.parseColor("#14161A"), true);
        TextView t2 = Ui.tv(this, "登录后课表会被自动识别", 11f, Color.parseColor("#8A9099"), false);
        titles.addView(t1);
        titles.addView(t2);
        LinearLayout.LayoutParams tlp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(6);
        titles.setLayoutParams(tlp);
        bar.addView(titles);

        TextView uaBtn = Ui.tv(this, "UA", 12f, Color.parseColor("#3B6FE0"), true);
        uaBtn.setGravity(Gravity.CENTER);
        uaBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickUa(); }
        });
        bar.addView(uaBtn, Ui.lp(Ui.dp(40), Ui.dp(36)));

        TextView re = Ui.tv(this, "刷新", 12f, Color.parseColor("#3B6FE0"), true);
        re.setGravity(Gravity.CENTER);
        re.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { web.reload(); }
        });
        bar.addView(re, Ui.lp(Ui.dp(44), Ui.dp(36)));
        root.addView(bar);

        /* 进度条 */
        addProgress(root);

        /* 网页 */
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        // 隐私：不让网页读本地文件、不记住学号密码、不定位
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        try {
            s.setSavePassword(false);   // 老系统上才生效，新系统已由 setSaveFormData 兜住
        } catch (Throwable t) {
            /* 忽略 */
        }
        try {
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
        } catch (Throwable t) {
            /* 忽略 */
        }
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        defaultUa = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                // 尽早记下当前地址：JS 桥靠它判断这次调用来自哪个站点
                curUrl = url == null ? "" : url;
            }

            @Override
            public void onPageFinished(final WebView v, final String url) {
                if (url != null) curUrl = url;
                // 每次页面加载完都注入一次（内部有幂等判断，不会重复挂钩）
                v.evaluateJavascript(HOOK_JS, null);
                // 教务模式：登录进正方之后，主动去拉一次课表接口。
                // 不靠页面自己发请求——课表页可能根本没打开过，主动拉更稳，拿到的也是标准 kbList。
                if (xnm > 0 && url != null && url.indexOf("/jwglxt/") >= 0
                        && WebGuard.sameRoot(startUrl, url)) {
                    final String js = fetchKbJs();
                    v.postDelayed(new Runnable() {
                        public void run() {
                            if (!isFinishing()) v.evaluateJavascript(js, null);
                        }
                    }, 700);
                    v.postDelayed(new Runnable() {
                        public void run() {
                            if (!isFinishing()) v.evaluateJavascript(js, null);
                        }
                    }, 2600);
                }
            }

            @Override
            public void onReceivedSslError(WebView v, final SslErrorHandler h, SslError e) {
                String url = e == null ? "" : e.getUrl();
                int kind = e == null ? WebGuard.INVALID : e.getPrimaryError();
                if (WebGuard.sslAction(startUrl, url, kind) == WebGuard.DENY) {
                    h.cancel();
                    alert("已拦截不安全的连接",
                            "「" + Privacy.hostOf(url) + "」" + WebGuard.sslReason(kind) + "。\n"
                                    + "这种连接没法确认对面真的是学校，已阻止。\n\n" + url
                                    + "\n\n如果这是学校要求跳转的页面，把地址发给开发者确认。");
                    return;
                }
                // 学校自己的证书过期确实常见，这种才让你自己决定
                new AlertDialog.Builder(WebImport.this)
                        .setTitle("学校证书有问题")
                        .setMessage("「" + Privacy.hostOf(url) + "」" + WebGuard.sslReason(kind) + "。\n\n"
                                + "继续登录有被中间人窃听的风险。若不确定，点取消。")
                        .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) { h.proceed(); }
                        })
                        .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) { h.cancel(); }
                        })
                        .show();
            }
        });
        // 网页里的密码框同样会被自动填充服务读取/保存，整个 WebView 一并排除
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                web.setImportantForAutofill(
                        android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
        web.addJavascriptInterface(new Bridge(), "KCB");
        root.addView(web, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        /* 底栏 */
        LinearLayout foot = Ui.rowFull(this);
        foot.setBackgroundColor(Color.parseColor("#F5F6F8"));
        foot.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));

        status = Ui.tv(this, xnm > 0
                ? "登录教务系统，进首页后自动抓课表"
                : "在下面登录，登录后会自动识别课表", 12f, Color.parseColor("#6B7280"), false);
        LinearLayout.LayoutParams slp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        status.setLayoutParams(slp);
        foot.addView(status);

        btn = Ui.tv(this, "还没抓到", 13f, Color.parseColor("#9AA0A8"), true);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(Ui.bg(Color.parseColor("#E4E7EC"), 10));
        btn.setPadding(Ui.dp(16), Ui.dp(9), Ui.dp(16), Ui.dp(9));
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doImport(); }
        });

        TextView diag = Ui.tv(this, "诊断", 12f, Color.parseColor("#6B7280"), false);
        diag.setGravity(Gravity.CENTER);
        diag.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
        diag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { diagnose(); }
        });
        foot.addView(diag);

        foot.addView(btn);
        root.addView(foot);

        return root;
    }

    private void addProgress(LinearLayout root) {
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        root.addView(bar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(2)));
    }

    private void pickUa() {
        final String[] items = {"默认（浏览器）", "微信内置浏览器", "企业微信"};
        new AlertDialog.Builder(this)
                .setTitle("用哪个身份打开")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ua = w == 1 ? UA_WECHAT : (w == 2 ? UA_WXWORK : UA_DEFAULT);
                        web.getSettings().setUserAgentString(ua == null ? defaultUa : ua);
                        web.reload();
                    }
                })
                .show();
    }

    /* ================= 抓取 ================= */

    /**
     * 每个网络响应都会走到这里。用现成的解析器试一遍：能解析出课程的就是课表接口。
     * 注意：这个方法在 JS 桥线程被调用，不能碰界面。
     */
    private class Bridge {
        @JavascriptInterface
        public void onData(String url, String method, String postBody, String resp) {
            // 只认这台教务自己的页面。WebView 会跟着跳转走，被带到别的站点时
            // 那边的脚本也能调到这里来，能伪造课表、也能把我们带偏。
            if (!WebGuard.bridgeAllowed(startUrl, curUrl)) return;
            if (resp == null || resp.length() < 40) return;
            if (resp.length() > 4000000) resp = resp.substring(0, 4000000);
            int n;
            try {
                ArrayList<Store.Course> list = KcbJson.parse(resp, 30);
                n = list.size();
            } catch (Exception e) {
                return;
            }
            String m = (method == null || method.length() == 0) ? "GET" : method.toUpperCase();
            addCand(url, m, n, resp.length());
            if (n <= bestCount) return;
            bestCount = n;
            bestResp = resp;
            bestUrl = Store.fixUrl(url == null ? "" : url, startUrl);
            bestMethod = m;
            bestBody = postBody == null ? "" : postBody;

            ui.post(new Runnable() {
                public void run() {
                    if (isFinishing()) return;
                    status.setText("已识别到 " + bestCount + " 门课");
                    btn.setText("导入 " + bestCount + " 门课");
                    btn.setTextColor(Color.WHITE);
                    btn.setBackground(Ui.bg(Color.parseColor("#3B6FE0"), 10));
                }
            });
        }

        @JavascriptInterface
        public void log(String s) {
            /* 预留，暂时不用 */
        }
    }

    private void addCand(String url, String method, int n, int len) {
        String u = url == null ? "" : url;
        synchronized (cands) {
            for (int i = 0; i < cands.size(); i++) {
                if (cands.get(i)[0].equals(u)) return;
            }
            if (cands.size() >= 40) return;
            cands.add(new String[]{u, method, String.valueOf(n), String.valueOf(len)});
        }
    }

    /* ---------------- 诊断：把抓到的结构说出来 ---------------- */

    private void diagnose() {
        StringBuilder sb = new StringBuilder();
        sb.append("【课表抓取诊断】\n");
        sb.append("起始地址：").append(startUrl).append("\n");
        sb.append("候选接口：").append(cands.size()).append(" 个\n");

        if (bestCount > 0) {
            sb.append("当前最佳：").append(bestCount).append(" 门课 · ").append(bestMethod)
                    .append(" ").append(bestUrl).append("\n");
            sb.append("\n=== 结构 ===\n").append(KcbJson.describe(bestResp));
        } else {
            sb.append("\n还没有任何一个返回能被解析成课程列表。\n");
            sb.append("可能原因：还没进到课表页 / 课表是 HTML 表格 / 走的是 WebSocket。\n");
        }

        if (cands.size() > 0) {
            sb.append("\n=== 抓到过的接口 ===\n");
            int n = Math.min(cands.size(), 12);
            for (int i = 0; i < n; i++) {
                String[] c = cands.get(i);
                sb.append(i + 1).append(". ").append(c[2]).append("门/").append(c[3]).append("字符 ")
                        .append(c[1]).append(" ").append(c[0]).append("\n");
            }
        }

        if (bestCount > 0 && bestResp.length() > 0) {
            sb.append("\n=== 原文开头 ===\n");
            String head = bestResp.length() > 1500 ? bestResp.substring(0, 1500) + "…" : bestResp;
            // 学号、手机号这种长数字串在发出去之前先打掉
            head = head.replaceAll("\\d{10,}", "***");
            sb.append(head).append("\n");
        }

        showReport(Privacy.redact(sb.toString()));
    }

    private void showReport(final String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setTextColor(Color.parseColor("#14161A"));
        tv.setTextIsSelectable(true);
        tv.setPadding(Ui.dp(14), Ui.dp(10), Ui.dp(14), Ui.dp(10));

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("抓取诊断")
                .setView(sv)
                .setPositiveButton("复制全部", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        copy(text);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void copy(String s) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("kcb-diag", s));
            toast("已复制，粘贴到聊天里发给我");
        } catch (Throwable t) {
            toast("复制失败，可以长按文字手动选中");
        }
    }

    private void doImport() {
        if (bestCount <= 0) {
            toast("还没识别到课表，先在页面里打开课表看一下");
            return;
        }
        String cookie = "";
        try {
            String u = bestUrl.length() > 0 ? bestUrl : web.getUrl();
            URL p = new URL(u);
            String origin = p.getProtocol() + "://" + p.getHost()
                    + (p.getPort() > 0 && p.getPort() != 80 && p.getPort() != 443 ? ":" + p.getPort() : "");
            cookie = CookieManager.getInstance().getCookie(origin);
            if (cookie == null || cookie.length() == 0) cookie = CookieManager.getInstance().getCookie(u);
        } catch (Exception e) {
            /* 忽略 */
        }
        if (cookie == null) cookie = "";

        Intent out = new Intent();
        out.putExtra(RES_URL, bestUrl);
        out.putExtra(RES_METHOD, bestMethod);
        out.putExtra(RES_BODY, bestBody);
        out.putExtra(RES_RESP, bestResp);
        out.putExtra(RES_COOKIE, cookie);
        out.putExtra(RES_COUNT, bestCount);
        setResult(RESULT_OK, out);
        finish();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** 出了需要用户知道的事（比如拦下不安全连接）时用，别只闪一个 toast */
    private void alert(String title, String msg) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton("好", null)
                    .show();
        } catch (Throwable t) {
            toast(title);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 登录页里可能有明文密码，切后台一律封画面（最近任务预览也拍不到）
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            if (getIntent().getBooleanExtra(EXTRA_SECURE, false)) {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            } else {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        } catch (Throwable t) {
            /* 忽略 */
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        try {
            // 离开这个页面就把网页痕迹清掉：Cookie、localStorage、表单缓存。
            // 要用的会话早在导入成功那一刻就以密文存进 Keystore 了，清掉不影响更新。
            Privacy.clearWebData(web);
        } catch (Throwable t) {
            /* 忽略 */
        }
        try {
            if (web != null) {
                web.loadUrl("about:blank");
                web.removeAllViews();
                web.destroy();
            }
        } catch (Exception e) {
            /* 忽略 */
        }
        super.onDestroy();
    }

    /* ================= 注入脚本 ================= */

    /**
     * 正方教务（jwglxt）的课表接口。在页面里发同源 POST，好处是：
     * cookie 自动带上（登录态就在 WebView 里）、Referer 正确、不会被当外链拦。
     * 返回 JSON 里的 kbList 是标准课表结构，kcmc/xqj/jc/zcd/cdmc 这套字段
     * 国内的 Classy、上课、下节啥课 等开源课表都在用。
     */
    private String fetchKbJs() {
        return "(function(){try{"
                + "var p=location.pathname.split('/');"
                + "var ctx='/'+p[1];"
                + "var u=location.protocol+'//'+location.host+ctx+'/kbcx/xskbcx_cxXsKb.html?gnmkdm=N2151';"
                + "var b='xnm=" + xnm + "&xqm=" + xqm + "&kzlx=ck';"
                + "fetch(u,{method:'POST',credentials:'include',"
                + "headers:{'Content-Type':'application/x-www-form-urlencoded'},body:b})"
                + ".then(function(r){return r.text();})"
                + ".then(function(t){try{"
                + "if(t&&t.replace(/^\\s+/,'').charAt(0)==='{'){KCB.onData(u,'POST',b,t);}"
                + "}catch(e){}})"
                + ".catch(function(){});"
                + "}catch(e){}})();";
    }

    /**
     * 挂钩 fetch / XHR，把每个响应原样回传给原生层判断；
     * 再粗扫一遍页面 HTML，兜住「数据直接渲染在页面里」的老系统。
     */
    private static final String HOOK_JS =
            "(function(){"
            + "if(window.__kcbHooked){return 'skip';}window.__kcbHooked=1;"
            // 页面自己可能用相对路径发请求（'/jwglxt/kbcx/...'），存下来就成了没有域名的地址。
            // 这里统一转成绝对地址再回传，否则以后每次更新都会「解析不到域名」。
            + "function ab(u){try{var s=String(u||'');if(!s){return '';}"
            + "var a=document.createElement('a');a.href=s;"
            + "if(a.protocol&&a.host&&(a.protocol==='http:'||a.protocol==='https:')){return a.href;}"
            + "}catch(e){}return String(u||'');}"
            + "function rep(u,m,p,b){try{if(!b||b.length<40){return;}KCB.onData(ab(u),String(m||''),String(p||''),String(b));}catch(e){}}"
            + "try{var XO=XMLHttpRequest.prototype.open,XS=XMLHttpRequest.prototype.send;"
            + "XMLHttpRequest.prototype.open=function(m,u){try{this.__ku=u;this.__km=m;}catch(e){}return XO.apply(this,arguments);};"
            + "XMLHttpRequest.prototype.send=function(p){var s=this;try{s.addEventListener('load',function(){try{var t=s.responseText;"
            + "if(typeof t==='string'){rep(s.__ku||s.responseURL,s.__km||'GET',typeof p==='string'?p:'',t);}}catch(e){}});}catch(e){}"
            + "return XS.apply(this,arguments);};}catch(e){}"
            + "try{var F=window.fetch;if(F){window.fetch=function(input,init){"
            + "var u=(input&&input.url)||String(input||'');var m=(init&&init.method)||'GET';var pb=(init&&typeof init.body==='string')?init.body:'';"
            + "return F.apply(this,arguments).then(function(r){try{r.clone().text().then(function(t){rep(u,m,pb,t);});}catch(e){}return r;});};}}catch(e){}"
            + "function scan(){try{var h=document.documentElement?document.documentElement.innerHTML:'';if(!h){return;}"
            + "var i=h.indexOf('{');var n=0;while(i>=0&&n<3){rep(location.href+'#inline','GET','',h.substring(i,Math.min(h.length,i+300000)));"
            + "i=h.indexOf('{',i+30000);n++;}}catch(e){}}"
            + "setTimeout(scan,2200);setTimeout(scan,5000);"
            + "return 'ok';})();";
}
