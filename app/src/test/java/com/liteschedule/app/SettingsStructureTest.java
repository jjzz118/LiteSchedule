package com.liteschedule.app;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * Verifies settings page navigation structure, theme storage consistency,
 * and dark-mode widget drawable assets.
 */
public class SettingsStructureTest {

    private static Path resolveMainDir() {
        Path fromApp = Paths.get("src/main");
        if (Files.isDirectory(fromApp)) return fromApp;
        return Paths.get("app/src/main");
    }

    private static String readSrc(String name) throws Exception {
        Path p = resolveMainDir().resolve("java/com/liteschedule/app/" + name);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static String seg(String src, String from, String to) {
        int a = src.indexOf(from);
        if (a < 0) return "";
        int b = src.indexOf(to, a + 1);
        return b < 0 ? src.substring(a) : src.substring(a, b);
    }

    private static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    @Test
    public void settingsAndThemeStructure_remainsIntact() throws Exception {
        String src = readSrc("MainActivity.java");
        String block = seg(src, "private View buildSettings()", "周课表字号调节行");
        assertTrue("Settings block should be locatable", block.length() > 2000);

        String order = seg(src, "SettingsPage[] order = {", "};");
        assertTrue("Settings home should expose 5 sub-pages", count(order, "SettingsPage.") == 5);
        for (String k : new String[]{"COURSES", "SYNC", "DISPLAY", "DATA", "ABOUT"}) {
            assertTrue("Missing settings page: " + k, order.contains("SettingsPage." + k));
        }

        String[] requiredEntries = {
                "第 1 周周一", "学期总周数", "+ 添加课程",
                "从教务系统导入", "立即更新课表", "每次打开自动更新",
                "导出 / 导入数据", "恢复示例课程", "清空所有课程",
                "防截屏 / 隐藏最近任务预览", "已保存的凭据", "清除全部本地数据",
                "作息方案", "添加到桌面",
                "当前版本", "检查新版本", "每次打开自动检查更新"
        };
        for (String entry : requiredEntries) {
            assertTrue("Missing required settings entry: " + entry, src.contains(entry));
        }

        assertTrue("Theme and Store should share the same preferences file",
                readSrc("Theme.java").contains("\"kcb\"") && readSrc("Store.java").contains("\"kcb\""));

        Path resDrawable = resolveMainDir().resolve("res/drawable");
        for (int i = 0; i < 8; i++) {
            assertTrue("Missing dark widget card drawable wg_card_d" + i + ".xml",
                    Files.exists(resDrawable.resolve("wg_card_d" + i + ".xml")));
        }
    }
}
