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

- `com.liteschedule.app.MainActivity`: Pure 0-Tab spatial-canvas Edge-to-Edge shell where Today, Week, and Settings each own a compact single-row header inside their own full-screen plane so two-finger spatial pinch zoom (`PinchZoomOutScrollView` pinch-out Today → Week, `WeekView.setZoomTarget` full-plane pinch-in / Back → Today with continuous-momentum `Fx.zoomSwap`) zooms the entire screen seamlessly without double-stacked headers; includes compact one-handed `ic_week` / `‹` toggles, context-aware Hero card, exam countdown strip, 2-step first-run welcome card, and streamlined 4-section Settings (verified by `SettingsStructureTest`).
- `Store`, `ScheduleCodec`, `ScheduleCompare`, `SecureStore`, `Privacy`: Local JSON schedule storage (`SharedPreferences "kcb"`), multi-schedule profiles, holiday/day-swap overrides (`dayOverrides`), per-class single-week temporary overrides & memo notes (`Store.CoursePatch`), pure-Java `LS1:` GZIP+Base64URL friend schedule share codes (`ScheduleCodec`), lightweight auto-archiving exam countdowns (`Store.Exam`), dual-schedule common-free-slot comparison (`ScheduleCompare`), `Store.forWidget(ctx)` fast read-only mode, Keystore AES-256/GCM credential storage (`"kcb_secure"`), sensitive field redaction, and WebView trace cleanup.
- `WeekView`, `Widget`, `WidgetGraphics`, `WidgetProvider`: Single-canvas 120Hz continuous horizontal reel (`OverScroller + VelocityTracker`) with stationary left time column and 3-slice rolling cache (zero ghosting, zero view teardown), two-finger pinch-in zoom to Today (`OnZoomToToday`, anchoring to the pinched day column in the current week), long-press temporary course patch/note dialog, common-free highlight overlay, and 4 switchable AppWidget styles (`时间轨 / 圆环 / 玻璃 / 登机牌`) supporting both `4×2` and `4×1`. Do not use `RemoteViews.setInt(id, "setGravity", ...)` on `TextView` (breaks widget loading on certain ROMs).
- `BottomSheet`, `ScheduleDialogs`, `IcsExporter`, `ReminderReceiver`, `NetDiagnostics`, `PrivacyDialogs`: Zero-dependency native bottom sheet, modular dialogs (themed download progress, multi-schedule manager, holiday swaps, single-week course patch/note editor, friend share-code exchange, pre-class reminder picker, exam countdown manager, dual-schedule common-free compare), RFC 5545 `.ics` export, and Live Activity-style ongoing pre-class notifications that auto-dismiss at class end.
- `Theme`: Unified cool-neutral light (`#F5F6F8` / `#FFFFFF`) and dark (`#0E1013` / `#181B20`) theme system (matching `styles.xml` / `values-night/styles.xml`), 5 curated accents + Android 12+ Material You dynamic wallpaper accent (`ACCENT_DYNAMIC`), and optional 21:00–07:00 auto-night dark mode stored in SharedPreferences `"kcb"`.
- `WebImport`, `AutoLogin`, `KcbJson`, `Net`, `Http`, `Dns`: Edu-system WebView import, background re-login, tolerant JSON parser, and DoH-backed fallback HTTP client.
- `Updater` & `ApkProvider`: Default source `jjzz118/LiteSchedule`. Reads `releases/latest/download/version.json` across built-in China-accessible proxies (`gh-proxy.com`, `hk.gh-proxy.com`, `ghfast.top`) before falling back to direct GitHub and Releases API; validates ZIP header, SHA-256, package name, and signing certificate prior to `content://` install.

## Release Workflow & Security

- **CI Release**: `.github/workflows/release.yml` extracts `versionName` and `versionCode` from `app/build.gradle.kts` on push to `main`/`master`. When tag `v<versionName>` does not yet exist, CI runs unit tests, builds the signed Release APK from repository Secrets, generates `version.json` (`sha256` + `size`), and publishes the GitHub Release.
- **Versioning**: Increment `versionCode` and update `versionName` in `app/build.gradle.kts` for every new release.
- **Secrets Hygiene**: Never commit `keystore/`, `keystore.properties`, `local.properties`, `*.jks`, `*.apk`, or `releases/`.
