# 轻课表（LiteSchedule）

[![Release](https://img.shields.io/github/v/release/jjzz118/LiteSchedule?color=3B82F6&label=Release)](https://github.com/jjzz118/LiteSchedule/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/jjzz118/LiteSchedule/release.yml?label=CI)](https://github.com/jjzz118/LiteSchedule/actions)
[![Android](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![License](https://img.shields.io/github/license/jjzz118/LiteSchedule?color=00AEEC)](LICENSE)

极简、无广告的纯原生 Android 课表应用。基于 Android Framework + Canvas 直接绘制，**零第三方运行时依赖**，正式安装包仅约 **150 KB**，冷启动直达今日课表。

## 为什么做这个项目

日常查课表通常要层层点开校园 App、小程序或教务网页，加载慢、推送多、桌面小组件常常卡在旧时间不刷新。轻课表只保留看课表真正需要的能力：

- **0-Tab 空间画布与双指缩放导航**：彻底取消底部导航栏与冗余双层顶栏，今日页与周课表各自作为独立空间平面呈现；在**今日页双指缩小**整屏平滑拉远呈现高屏占比周课表，在**周课表双指放大（或按返回键）**整屏聚焦回到对应日期的今日视图，右上角同步保留紧凑图标单手直切；支持 5 套精选强调色 + **Android 12+ Material You 壁纸动态取色**，以及可选 **21:00–07:00 夜间自动护眼深色**。
- **情景感知「赶课」状态主卡**：顶部 7 天日期条配合等宽数字（`tnum`）状态主卡——课前 30 分钟内自动切入「赶课模式」特大号突出显示教室与出发倒计时，上课中展示实时进度与下节课预告，课间空档主动告知「接下来有 X 小时 Y 分空闲」。
- **单画布 120Hz 连续长卷周课表**：左侧 1..N 节时间列纹丝不动，右侧 7 天表头与课程块在同一张连续 Canvas 长卷上通过原生 `VelocityTracker + OverScroller` 无缝平推，彻底消除多视图重叠残影与重建顿挫；支持双指放大直达所指日期的今日视图、点击空白格直接加课，以及可选浅灰显示非本周课程。
- **高频校园小功能**：
  - **单节课仅本周临时覆写 & 课程便签**：在周课表或今日页长按任意课程（或点课程详情），可仅针对当前周临时换教室、标记「本周停课 / 请假」（自动从今日倒计时、小组件与提醒中跳过），或挂一条琥珀色作业/带物便签，下周自动复原。
  - **好友课表口令交换 & 双人共同空闲对比**：无需传文件，一键把整张课表压缩成 `LS1:` 短口令发给对象或舍友，对方复制口令即可自动识别并导入为独立对比课表，直接高亮两人共同空闲时段。
  - **灵动胶囊式课前提醒**：零后台常驻，课前 10 / 15 / 30 分钟按需触发锁屏常驻胶囊通知（教室优先展示），下课后自动收起。
  - **轻量考试倒计时**：在今日页顶部轻巧展示近期考试倒计时、考场与座位号，考完自动归档隐藏。
  - **多课表、调休与日历导出**：多课表档案一键切换、节假日停课/按指定星期调休补课、标准 `.ics` 日历导出。
- **多方式课表导入与同步**：
  - 内置 WebView 登录常见教务系统（优先适配正方 `jwglxt` 接口，其他系统自动回退 XHR/Fetch 钩子抓取）。
  - 支持直接粘贴浏览器 `Copy as cURL` 或自定义静态 JSON 接口，并内置常见字段别名映射。
  - 支持开启打开应用静默同步与会话过期后后台自动重登。
- **4 套可切换桌面小组件样式**：内置「全宽今日视觉时间轨 / 瑞士极简圆环 / 半透液态玻璃 / 登机牌票根」4 套原创样式可在设置页一键切换，同时自适应 `4×1` 矮卡与 `4×2` 高卡并跟随深浅色切换；监听系统重启、覆盖升级、时间/时区变更，自动重建刷新闹钟。
- **本地隐私保护**：无统计、无广告、无自建后端；学号、密码与会话 Cookie 全部通过 Android Keystore（AES-256/GCM）加密存放在应用私有目录，禁止系统云备份，支持防截屏与一键清库。
- **应用内更新**：对接 GitHub Releases，优先拉取 `version.json` 并按内置国内加速节点自动故障转移；下载后校验 ZIP 头、SHA-256、包名与签名证书，通过后一键覆盖安装。

## 下载安装

前往 **[Releases](https://github.com/jjzz118/LiteSchedule/releases/latest)** 下载最新 `.apk` 安装包（支持 Android 6.0 / API 23 及以上）。

> 首次在应用内更新时，按系统提示授予「安装未知来源应用」权限即可；后续版本更新保留全部本地课表与设置。

## 技术设计与目录结构

项目刻意不引入 AndroidX / Compose / 第三方网络库，保持代码直接、可读、无冗余依赖：

```text
app/src/main/java/com/liteschedule/app/
├── MainActivity.java       # 0-Tab 全屏壳（今日 / 周课表 / 设置页）与交互
├── WeekView.java           # 单画布 120Hz 连续长卷周课表引擎（OverScroller）
├── Widget.java             # 小组件状态计算与排版参数（纯逻辑）
├── WidgetProvider.java     # RemoteViews 渲染与闹钟调度
├── Store.java              # 本地课表数据模型、多课表、调休覆写、单周临时调整与考试倒计时
├── ScheduleCodec.java      # 纯 Java GZIP + Base64URL 好友课表分享口令编解码（LS1:）
├── ScheduleCompare.java    # 双人课表共同空闲计算引擎
├── SecureStore.java        # Android Keystore AES-256/GCM 加密存储
├── Privacy.java            # 日志/诊断脱敏、WebView 痕迹清理与域名校验
├── PrivacyDialogs.java     # 隐私与无障碍说明弹窗
├── ScheduleDialogs.java    # 多课表 / 调休 / 提醒 / 考试 / 共同空闲 / 更新进度抽屉
├── BottomSheet.java        # 零依赖纯原生底部抽屉组件
├── IcsExporter.java        # RFC 5545 (.ics) 系统日历导出
├── ReminderReceiver.java   # 零常驻后台课前通知提醒
├── NetDiagnostics.java     # 系统 DNS / DoH 诊断报告
├── WebImport.java          # 应用内教务登录与接口抓取
├── AutoLogin.java          # 教务会话过期后的隐藏 WebView 自动重登
├── KcbJson.java            # 多教务系统 JSON 容错解析与周次合并
├── Net.java / Http.java    # HTTP 客户端（系统连接器 + DoH 兜底）
├── Dns.java                # 系统 DNS / DoH 解析封装
├── Updater.java            # GitHub Releases 多线路更新检查、下载与验签
├── ApkProvider.java        # 轻量 ContentProvider（APK 安装与课表图分享）
└── Theme.java / Fx.java    # 深浅色主题系统与动效工具
```

## 从源码构建

### 环境要求
- JDK 17+（CI 使用 JDK 21）
- Android SDK（`compileSdk 37`）
- Gradle 9.9.1

### 本地编译
1. 如需构建正式签名包，参考 `keystore.properties.example` 在根目录创建 `keystore.properties`（已在 `.gitignore` 中忽略），或配置环境变量 `SIGNING_KEYSTORE_PATH` / `SIGNING_STORE_PASSWORD` / `SIGNING_KEY_ALIAS` / `SIGNING_KEY_PASSWORD`。
2. 执行测试与正式包构建：
   ```bash
   gradle testDebugUnitTest assembleRelease
   ```
   Windows 下也可直接运行 `.\build-release.ps1`，产物及对应 `version.json` 会输出到 `releases/` 目录。

## 开源协议

基于 [MIT License](LICENSE) 开源。
