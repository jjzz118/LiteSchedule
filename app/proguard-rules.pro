# Keep WebView JS bridge methods intact if minification is ever enabled
-keepclassmembers class com.liteschedule.app.** {
    @android.webkit.JavascriptInterface <methods>;
}
