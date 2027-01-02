# V2er v4 R8/ProGuard rules

# OkHttp PublicSuffixDatabase (kept explicitly for topPrivateDomain() lookups)
-keep class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# kotlinx.serialization (symmetric rules for v3 and v4 packages)
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keep class * implements kotlinx.serialization.KSerializer { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class me.ghui.v2er.v3.**$$serializer { *; }
-keep,includedescriptorclasses @kotlinx.serialization.Serializable class me.ghui.v2er.v3.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class me.ghui.v2er.v3.** {
    *** Companion;
}
-keepclasseswithmembers class me.ghui.v2er.v3.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class me.ghui.v2er.v4.**$$serializer { *; }
-keep,includedescriptorclasses @kotlinx.serialization.Serializable class me.ghui.v2er.v4.** {
    kotlinx.serialization.KSerializer serializer(...);
}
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
-keep class me.ghui.v2er.v4.navigation.V4Route** { *; }

# Keep serializable enums
-keepclassmembers @kotlinx.serialization.Serializable enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
