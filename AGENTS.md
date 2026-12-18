# AGENTS.md

Engineering guidelines and repository conventions for **LiteSchedule** (轻课表).

## Build & Tech Stack

- **Language & UI**: Pure Java 11 on Android Framework Views and `Canvas` (zero third-party runtime dependencies; `android.builtInKotlin=false` + R8 shrinking keeps Release APK ~150 KB).
- **Build System**: Gradle `9.9.1`, AGP `9.5.1` (`compileSdk 37`, `minSdk 23`, `targetSdk 34`).
- **Path & CI Settings**:
  - `android.overridePathCheck=true` in `gradle.properties` supports non-ASCII paths on Windows.
  - `settings.gradle.kts` prepends Google's Maven Central mirror when `CI=true` to avoid HTTP 429 rate limits on GitHub Actions.
- **Verification**: Run `gradle testDebugUnitTest assembleRelease` (or `.\build-release.ps1` on Windows) before committing.

## Key Modules

- `com.liteschedule.app.MainActivity`: Edge-to-Edge shell with ultra-clean 2-tab floating pill dock (`今日 | 周课表`) + top-right settings gear icon, context-aware Hero card (departure mode highlighting classroom ≤30 min before class, live focus mode with tabular numerals, free-time gap mode), 1-tap copy day schedule, exam countdown strip, 2-step first-run welcome card, and streamlined top-card + 3-section Settings (verified by `SettingsStructureTest`).
- `Store`, `ScheduleCodec`, `ScheduleCompare`, `SecureStore`, `Privacy`: Local JSON schedule storage (`SharedPreferences "kcb"`), multi-schedule profiles, holiday/day-swap overrides (`dayOverrides`), per-course single-week temporary overrides & memo notes (`CoursePatch`), offline `LS1:` GZIP+Base64URL share-code codec (`ScheduleCodec`), lightweight auto-archiving exam countdowns (`Store.Exam`), dual-schedule common-free-slot comparison (`ScheduleCompare`), `Store.forWidget(ctx)` fast read-only mode, async debounced widget/reminder refresh, Keystore AES-256/GCM credential storage (`"kcb_secure"`), sensitive field redaction, and WebView trace cleanup.
- `WeekView`, `Widget`, `WidgetGraphics`, `WidgetProvider`: Gridless dashed-line Canvas week schedule with live course halo, Skia `Paint.breakText` zero-alloc wrapping, classic drag-to-swipe week feel with hardware layer & `VelocityTracker`, pinch-to-zoom with `OverScroller` pan fling, long-press per-week override/note, common-free highlight overlay, and 4 switchable AppWidget styles (`时间轨 / 圆环 / 玻璃 / 登机牌`) supporting both `4×2` and `4×1`. Do not use `RemoteViews.setInt(id, "setGravity", ...)` on `TextView` (breaks widget loading on certain ROMs).
- `BottomSheet`, `ScheduleDialogs`, `IcsExporter`, `ReminderReceiver`, `NetDiagnostics`, `PrivacyDialogs`: Zero-dependency native bottom sheet, modular dialogs (themed download progress, multi-schedule manager, holiday swaps, per-week course patch/note, friend share-code exchange/import, pre-class reminder picker, exam countdown manager, dual-schedule common-free compare), RFC 5545 `.ics` export, and Live Activity-style ongoing pre-class notifications that auto-dismiss at class end.
- `Theme`: Unified cool-neutral light (`#F5F6F8` / `#FFFFFF`) and dark (`#0E1013` / `#181B20`) theme system (matching `styles.xml` / `values-night/styles.xml`) + 5 curated accent palettes + Android 12+ Material You dynamic wallpaper accent (`ACCENT_DYNAMIC = 5`) stored in SharedPreferences `"kcb"`.
- `WebImport`, `AutoLogin`, `KcbJson`, `Net`, `Http`, `Dns`: Edu-system WebView import, background re-login, tolerant JSON parser, and DoH-backed fallback HTTP client.
- `Updater` & `ApkProvider`: Default source `jjzz118/LiteSchedule`. Reads `releases/latest/download/version.json` across built-in China-accessible proxies (`gh-proxy.com`, `hk.gh-proxy.com`, `ghfast.top`) before falling back to direct GitHub and Releases API; validates ZIP header, SHA-256, package name, and signing certificate prior to `content://` install.

## Release Workflow & Security

- **CI Release**: `.github/workflows/release.yml` extracts `versionName` and `versionCode` from `app/build.gradle.kts` on push to `main`/`master`. When tag `v<versionName>` does not yet exist, CI runs unit tests, builds the signed Release APK from repository Secrets, generates `version.json` (`sha256` + `size`), and publishes the GitHub Release.
- **Versioning**: Increment `versionCode` and update `versionName` in `app/build.gradle.kts` for every new release.
- **Secrets Hygiene**: Never commit `keystore/`, `keystore.properties`, `local.properties`, `*.jks`, `*.apk`, or `releases/`.
