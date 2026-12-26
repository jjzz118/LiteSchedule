package com.liteschedule.app;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * Verifies the streamlined single-page settings structure, theme storage consistency,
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

    @Test
    public void settingsAndThemeStructure_remainsIntact() throws Exception {
        String src = readSrc("MainActivity.java");
        assertTrue("Settings builder should exist", src.contains("private View buildSettings()"));

        String[] sections = {"常用工具", "外观与显示", "数据与关于"};
        for (String sec : sections) {
            assertTrue("Missing settings section: " + sec, src.contains("sectionTitle(\"" + sec + "\")"));
        }

        String[] requiredEntries = {
                "切换课表", "管理课程", "第 1 周周一", "学期总周数", "作息方案", "调休 / 停课", "课前提醒",
                "考试倒计时", "双人共同空闲", "好友课表口令", "复制日程", "本周调整 / 便签",
                "从教务系统导入", "立即更新课表", "每次打开自动更新", "手动配置 cURL / JSON 接口",
                "深浅色", "课表字号", "显示非本周课程", "桌面卡片样式", "卡片字号与边距", "添加到桌面",
                "导出 / 导入数据", "导出为系统日历（.ics）", "防截屏 / 隐藏最近任务预览",
                "隐私与已保存凭据", "检查新版本", "每次打开自动检查更新", "清除全部本地数据"
        };
        for (String entry : requiredEntries) {
            assertTrue("Missing required settings entry: " + entry, src.contains(entry));
        }

        assertTrue("2-tab floating dock should have 2 slots",
                src.contains("new ImageView[2]") && src.contains("ic_settings"));
        String navIconSrc = readSrc("NavIconDrawable.java");
        assertTrue("NavIconDrawable should provide curved Today coil-flip (gradient shadow, midnight sync) & Week squash-stretch hop",
                navIconSrc.contains("TYPE_TODAY") && navIconSrc.contains("TYPE_WEEK")
                        && navIconSrc.contains("DAY_OF_MONTH") && navIconSrc.contains("yestLabel")
                        && navIconSrc.contains("LinearGradient") && navIconSrc.contains("refreshDate")
                        && navIconSrc.contains("areAnimatorsEnabled") && navIconSrc.contains("clipOut")
                        && src.contains("navDrawable") && src.contains("onInterceptTouchEvent"));

        String themeSrc = readSrc("Theme.java");
        assertTrue("Theme and Store should share the same preferences file",
                themeSrc.contains("\"kcb\"") && readSrc("Store.java").contains("\"kcb\""));
        assertTrue("Theme should include Android 12+ dynamic wallpaper accent",
                themeSrc.contains("ACCENT_DYNAMIC") && themeSrc.contains("壁纸取色"));
        assertTrue("ScheduleCodec should exist for offline share codes",
                readSrc("ScheduleCodec.java").contains("LS1:"));
        String bsSrc = readSrc("BottomSheet.java");
        assertTrue("BottomSheet should include scrim linkage and animated SwitchPill",
                bsSrc.contains("scrim") && bsSrc.contains("class SwitchPill"));
        assertTrue("BottomSheet must use non-floating edge-to-edge dialog theme",
                bsSrc.contains("BottomSheetDialogDark") && bsSrc.contains("BottomSheetDialogLight"));
        assertTrue("MainActivity should include sliding day pill and cross-fade theme transition",
                src.contains("stripPill") && src.contains("rebuildShellCrossFade"));
        assertTrue("stripPill must stay at Z=0 so it never covers date text",
                !src.contains("stripPill.setElevation"));
        assertTrue("MainActivity must use BottomSheet everywhere (no native AlertDialog)",
                !src.contains("AlertDialog"));
        assertTrue("Today and Settings ScrollViews should disable viscous stretch overscroll",
                src.contains("OVER_SCROLL_NEVER"));
        assertTrue("MainActivity should support Today swipe, re-tap return, smart refresh, merged header, and launcher shortcuts",
                src.contains("todayRetapAction") && src.contains("weekRetapAction")
                        && src.contains("todayLiveRefreshAction")
                        && src.contains("hPrev") && src.contains("hNext") && src.contains("hBackWeek")
                        && src.contains("ACTION_SHORTCUT_WEEK") && src.contains("ACTION_SHORTCUT_ADD"));
        assertTrue("Missing static launcher shortcuts.xml",
                Files.exists(resolveMainDir().resolve("res/xml/shortcuts.xml")));

        Path resDrawable = resolveMainDir().resolve("res/drawable");
        assertTrue("Missing settings gear icon ic_settings.xml",
                Files.exists(resDrawable.resolve("ic_settings.xml")));
        for (int i = 0; i < 8; i++) {
            assertTrue("Missing dark widget card drawable wg_card_d" + i + ".xml",
                    Files.exists(resDrawable.resolve("wg_card_d" + i + ".xml")));
        }
        Path resLayout = resolveMainDir().resolve("res/layout");
        String[] widgetLayouts = {
                "widget_timeline_tall.xml", "widget_timeline_short.xml",
                "widget_ring_tall.xml", "widget_ring_short.xml",
                "widget_glass_tall.xml", "widget_glass_short.xml",
                "widget_ticket_tall.xml", "widget_ticket_short.xml"
        };
        for (String wl : widgetLayouts) {
            assertTrue("Missing widget layout " + wl, Files.exists(resLayout.resolve(wl)));
        }
        assertTrue("WidgetProvider must never call setGravity via RemoteViews",
                !readSrc("WidgetProvider.java").contains("\"setGravity\""));
    }
}
