package com.liteschedule.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.provider.Settings;
import android.widget.Toast;

/**
 * 隐私说明与无障碍安全提示弹窗。
 */
public class PrivacyDialogs {

    public static void showAccessibility(final Activity a) {
        int n = Privacy.accessibilityCount(a);
        String head = n <= 0
                ? "现在没有无障碍服务在运行。\n\n"
                : "现在有 " + n + " 个无障碍服务在运行（可能是系统读屏 TalkBack、输入法的辅助功能、"
                  + "或者别的 App）。系统不告诉我具体是哪个，所以只能你自己确认一下。\n\n";
        String msg = head
                + "【无障碍到底能读到什么】\n"
                + "· 能读：窗口里每个文字控件的文本——「今日」页和设置页的课程名、教室、时间都在里面\n"
                + "· 能读：网页里的表单（登录页的密码框系统会给掩码，看不到明文）\n"
                + "· 能截图：Android 11 起无障碍可以申请截屏权限\n"
                + "· 不能读：周课表那张表格。它是用 Canvas 一笔一笔画出来的，没有文字控件，"
                + "节点树里不存在这些字——这一块天然免疫\n"
                + "· 不能读：加密存在 Keystore 里的密码、Cookie。它读的是「屏幕」，不是「本机存储」\n\n"
                + "【App 这边做的防御】\n"
                + "· 密码输入框对无障碍隐藏（标了 importantForAccessibility=no）\n"
                + "· 切到后台立刻封画面，无障碍截屏会失败\n"
                + "· 周课表自绘，不进节点树\n\n"
                + "【做不到的部分，得说清】\n"
                + "无障碍是「你自己授权的最高权限」。拿到它的 App 理论上可以看到所有窗口的内容，"
                + "也能申请截图。开发者没有接口去禁用别人的无障碍服务，也没法阻止它读系统级内容——"
                + "这是 Android 权限模型决定的：用户授权高于应用防御。\n\n"
                + "所以真正有效的做法是：只给你信得过的 App 开无障碍。不用了就去系统设置里关掉。";
        new AlertDialog.Builder(a)
                .setTitle("无障碍服务")
                .setMessage(msg)
                .setPositiveButton("去系统设置查看", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        } catch (Throwable t) {
                            Toast.makeText(a, "这台手机没有开放无障碍设置页", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    public static void showPrivacyPolicy(Activity a) {
        String msg = "这个 App 只做一件事：把教务系统里的课表取到这台手机上。\n\n"
                + "【存在手机里的】\n"
                + "· 课表、作息时间、字号设置 —— 明文存在 App 私有目录，别的应用读不到\n"
                + "· 教务密码 —— 用手机芯片里的密钥（Android Keystore）加密，密钥无法导出，"
                + "连 App 自己都拿不到，只能请求它解密\n"
                + "· 学号、会话 Cookie —— 同样加密保存\n"
                + "· 这些都不会上传到任何服务器；卸载 App 时一并删除，密钥也一起销毁\n\n"
                + "【什么时候联网】\n"
                + "· 打开 App 时拉一次课表（连的是你填写的教务系统地址）\n"
                + "· 登录态过期时，用你填的学号密码在后台重新登录一次\n"
                + "· 你点「检查新版本」时，连的是 GitHub Releases 更新源\n"
                + "除此之外不联网。没有统计、没有广告、没有第三方 SDK——整个 App 零第三方依赖。\n\n"
                + "【手机解析不到域名时】\n"
                + "偶尔会遇到网络把学校域名解析不出来（开了私人 DNS、校园网没认证）。"
                + "这时 App 会改用加密 DNS（DoH）要地址：阿里 dns.alidns.com、腾讯 doh.pub，"
                + "整条查询走 https，只发「xxx.edu.cn 的 IP 是多少」这一个查询，不携带任何关于你的信息。"
                + "解析结果被改过就过不了证书校验，改不了。"
                + "拿到 IP 后连的还是原域名，https 仍然逐项校验证书，不会因为换了路就被降级。\n\n"
                + "【看不到你的东西的地方】\n"
                + "· 设置里的请求头不再回显 Cookie，只显示「已加密」\n"
                + "· 失败原因、诊断文本、导出文件里的 Cookie / 密码 / 学号都替换成 ***\n"
                + "· 登录网页关掉后，Cookie、localStorage、表单缓存全部清掉\n"
                + "· 开启「防截屏」后，系统截图、录屏、最近任务预览都拍不到内容\n\n"
                + "【无障碍（辅助功能）】\n"
                + "· 拿到无障碍权限的 App 能读屏幕上所有文字控件的文本，也能申请截图\n"
                + "· 周课表是 Canvas 一笔一笔画的，没有文字控件，它读不到——这一块天然免疫\n"
                + "· 密码框对它隐藏；切到后台会封画面，无障碍截屏会失败\n"
                + "· 但「今日」页和设置页的文字它能读。无障碍是用户授予的最高权限，"
                + "应用没有接口去禁用别人的无障碍服务——只能靠你少给乱七八糟的 App 开这个权限\n\n"
                + "【你可以随时】\n"
                + "· 清除已保存的凭据：只删密码 / 学号 / Cookie，课表保留\n"
                + "· 清除全部本地数据：什么都不剩\n\n"
                + "【一点说明】\n"
                + "部分高校教务只提供 http 登录页，这一段链路由学校网页自己负责加密；"
                + "App 不截留、不上传你的密码，也没法替你改变学校的传输方式。"
                + "如果学校支持 https 地址，换成 https 会更安全。";
        new AlertDialog.Builder(a)
                .setTitle("隐私说明")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show();
    }
}
