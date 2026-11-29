# Reflection targets: hidden AudioEffect constructor and setParameter, AudioPlaybackConfiguration getters,
# the Shizuku user service and its AIDL stubs.
-keep class android.media.audiofx.** { *; }
-keep class app.spaceeq.shell.** { *; }
-keep class app.spaceeq.core.EffectIo { *; }
-keep class app.spaceeq.service.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn android.media.**
-keepattributes *Annotation*,Signature,InnerClasses
