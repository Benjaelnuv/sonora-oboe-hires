# SonoraOboe ProGuard rules (MIT License)
-keep class org.hiresplayer.android.audio.OboeJniBridge { *; }
-keep class org.hiresplayer.core.model.** { *; }
-keepclassmembers class * {
    native <methods>;
}
