# V2er v3 R8/ProGuard rules

# OkHttp
-keep class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-dontwarn okio.**

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keep class * implements kotlinx.serialization.KSerializer { *; }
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
-keep,includedescriptorclasses class me.ghui.v2er.v4.**$$serializer { *; }
-keep,includedescriptorclasses @kotlinx.serialization.Serializable class me.ghui.v2er.v4.** { *; }
-keepclassmembers class me.ghui.v2er.v4.** {
    *** Companion;
}
-keepclasseswithmembers class me.ghui.v2er.v4.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class me.ghui.v2er.v4.core.forum.SiteId { *; }
-keep class me.ghui.v2er.v4.core.forum.PageCursor** { *; }
-keep class me.ghui.v2er.v4.core.forum.ContentBlock** { *; }
-keep class me.ghui.v2er.v4.core.forum.InlineSpan** { *; }

# Navigation Compose Type-Safe routes
-keep class me.ghui.v2er.v3.navigation.V2erRoute** { *; }
-keep class me.ghui.v2er.v4.navigation.V4Route** { *; }

# Discourse 引擎反射桥（:app 通过反射调用用户 API Key 授权与读取站点字段）
-keep class me.ghui.v2er.v4.engine.discourse.DiscourseForumSite { *; }
-keep class me.ghui.v2er.v4.engine.discourse.DiscourseUserApiKeyAuthService { *; }
-keep class me.ghui.v2er.v4.engine.discourse.DiscourseUserApiKeyAuthResult { *; }

# BuildConfig
-keep class me.ghui.v2er.v3.BuildConfig { *; }

# Keep enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
