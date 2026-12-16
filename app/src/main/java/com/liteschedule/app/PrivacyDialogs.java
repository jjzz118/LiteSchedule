package com.liteschedule.app;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

/**
 * 隐私说明底部抽屉。
 */
public class PrivacyDialogs {

    public static void showPrivacyPolicy(Activity a) {
        String msg = "轻课表只做一件事：把教务系统里的课表取到这台手机上。\n\n"
                + "【存在手机里的】\n"
                + "· 课表、作息时间、主题设置 —— 存在 App 私有目录，别的应用读不到\n"
                + "· 教务密码、学号、会话 Cookie —— 使用 Android Keystore 芯片级加密保存，密钥不可导出\n"
                + "· 数据不会上传到任何自建服务器；卸载 App 时本地数据与密钥一并销毁\n\n"
                + "【什么时候联网】\n"
                + "· 打开 App 时按需同步你填写的教务系统地址\n"
                + "· 开启自动登录且会话过期时，在隐藏 WebView 中重新登录\n"
                + "· 检查新版本时访问 GitHub Releases 更新源\n"
                + "除此之外不联网。无广告、无统计、零第三方运行时依赖。\n\n"
                + "【隐私保护机制】\n"
                + "· 设置页不回显明文 Cookie，诊断与导出自动脱敏\n"
                + "· 教务登录页关闭后自动清除 WebView Cookie、缓存与表单痕迹\n"
                + "· 支持开启防截屏/隐藏最近任务预览，并可随时一键清除凭据或重置全部数据";

        final BottomSheet bs = BottomSheet.create(a, "隐私说明", "零广告 · 零统计 · 零第三方依赖", true, true);
        TextView tv = Ui.tv(a, msg, 13.5f, Theme.text2(), false);
        tv.setLineSpacing(Ui.dp(4), 1f);
        bs.body.addView(tv);
        bs.addButton(a, "知道了", true, false, new View.OnClickListener() {
            public void onClick(View v) { bs.dismiss(); }
        });
        bs.show();
    }
}
