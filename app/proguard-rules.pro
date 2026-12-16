# Keep WebView JS bridge methods intact
-keepclassmembers class com.liteschedule.app.** {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Android manifest components and custom Views
-keep public class * extends android.app.Activity
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
}

# Keep RemoteViews & resource names used dynamically
-keepclassmembers class com.liteschedule.app.R$* {
    public static <fields>;
}
