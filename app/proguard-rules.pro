# ============================================================
# EduPlayer ProGuard / R8 rules
# ============================================================

# ---------- Annotations & Signatures (required by Gson) ----------
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

# ---------- Gson data models (fields reflected at runtime) ----------
# Public data classes
-keep class com.eduplayer.restricted.data.model.** { *; }
-keep class com.eduplayer.restricted.data.download.StreamFormat { *; }

# Private inner data classes inside VideoDownloader that Gson deserializes
-keep class com.eduplayer.restricted.data.download.VideoDownloader$* { *; }

# Keep any class that has @SerializedName fields (catches nested/inner models)
-keepclasseswithmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Gson internal classes
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**

# ---------- Kotlin coroutines ----------
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.coroutines.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**
-dontwarn kotlin.reflect.**

# ---------- Security & domain classes ----------
-keep class com.eduplayer.restricted.security.** { *; }
-keep class com.eduplayer.restricted.domain.security.** { *; }

# ---------- WebView @JavascriptInterface (if added in future) ----------
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ---------- OkHttp / Coil (suppress missing-class warnings) ----------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn coil.**

# ---------- Suppress Java 9+ invoke warnings from R8 ----------
-dontwarn java.lang.invoke.StringConcatFactory
