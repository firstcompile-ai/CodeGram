# CodeGram ProGuard / R8 rules
-keep class com.codegram.android.** { *; }

# Explicit updater data model and HTTP client keep rules for signed release builds
-keep class com.codegram.android.update.** { *; }
-keepclassmembers class com.codegram.android.update.** { *; }
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-keep class org.json.** { *; }

-keepclasseswithmembernames class * {
    native <methods>;
}

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
