# Media3 Transformer & ExoPlayer rules
-keep class androidx.media3.transformer.** { *; }
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.common.** { *; }

# Keep MediaCodec & OpenGL helpers
-keepattributes *Annotation*
-dontwarn androidx.media3.**

# WhatsApp native (JNI) — keep entry points for R8 prep, not yet enabled
-keep class com.claristatus.spike.** { *; }
-keep class io.github.artcraftandroid.capcraft.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
