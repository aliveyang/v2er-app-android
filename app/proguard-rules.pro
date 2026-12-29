# V2er v3 R8/ProGuard rules

# OkHttp
-keep class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-dontwarn okio.**

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class me.ghui.v2er.v3.**$$serializer { *; }
-keepclassmembers class me.ghui.v2er.v3.** {
    *** Companion;
}
-keepclasseswithmembers class me.ghui.v2er.v3.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# WebView JavascriptInterface (TopicHtmlWebView V2erBridge)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Navigation Compose Type-Safe routes
-keep class me.ghui.v2er.v3.navigation.V2erRoute** { *; }

# BuildConfig
-keep class me.ghui.v2er.v3.BuildConfig { *; }

# Keep enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
