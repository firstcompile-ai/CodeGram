# CodeGram ProGuard / R8 rules
-keep class com.codegram.android.** { *; }

# Explicit updater data model and HTTP client keep rules for signed release builds
-keep class com.codegram.android.update.** { *; }
-keepclassmembers class com.codegram.android.update.** { *; }
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class okio.** { *; }
-keep class org.json.** { *; }

# Prebuilt whisper.cpp JNI bridge and API keep rules
-keep class dev.ffmpegkit.whisper.WhisperJNI { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep public class dev.ffmpegkit.whisper.Whisper { public *; }
-keep public class dev.ffmpegkit.whisper.WhisperModel { public *; }
-keep public class dev.ffmpegkit.whisper.WhisperConfig { public *; }
-keep public class dev.ffmpegkit.whisper.WhisperResult { public *; }
-keep public class dev.ffmpegkit.whisper.WhisperSegment { public *; }
-keep public class dev.ffmpegkit.whisper.WhisperException { public *; }

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
