-keepattributes *Annotation*
-keepattributes Signature
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Shizuku privileged user service: the Shizuku server instantiates
# JarvisPrivilegedService reflectively inside its own process using this
# APK's classes, so its constructors (and the whole AIDL stub surface)
# must survive shrinking/obfuscation untouched.
-keep class com.jarvis.ai.shizuku.JarvisPrivilegedService { <init>(...); }
-keep class com.jarvis.ai.shizuku.IJarvisPrivilegedService { *; }
-keep class com.jarvis.ai.shizuku.IJarvisPrivilegedService$** { *; }
-keep class com.jarvis.ai.data.db.** { *; }
-keep class com.jarvis.ai.gemini.** { *; }
-dontwarn org.jsoup.**
-dontwarn okhttp3.**
-dontwarn okio.**
