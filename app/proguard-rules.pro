# ProGuard / R8 keep rules for FluxDrop (yt-dlp, FFmpeg, Jackson JSON mapping, Room)

-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn com.yausername.**

-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
