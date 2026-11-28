# Snap30 ProGuard / R8 Rules
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

# Keep Snap30 components referenced by Manifest / WorkManager
-keep class com.muz.snap30.Snap30App { *; }
-keep class com.muz.snap30.MainActivity { *; }
-keep class com.muz.snap30.worker.** { *; }
-keep class com.muz.snap30.updater.** { *; }
-keep class com.muz.snap30.data.ScanRecord { *; }

# Keep ML Kit & Google Play Services models
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Keep BiometricPrompt
-keep class androidx.biometric.** { *; }
