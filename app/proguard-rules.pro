# ==========================================
# R8 / ProGuard Hardening (Anti-Debug / Anti-Decompile)
# ==========================================

# Strip all Log.* calls in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int d(...);
    public static int e(...);
    public static int println(...);
}

# Flatten package names and obfuscate aggressively
-repackageclasses 'o'
-allowaccessmodification

# Hide original source file names; keep line numbers for Play Console crash mapping
-renamesourcefileattribute 'SourceFile'
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,LineNumberTable

# ==========================================
# Android System Entry Points (Protect from R8 Renaming)
# ==========================================
-keep class com.vineyard.editoraPRO.app.EditoraApp { *; }
-keep class com.vineyard.editoraPRO.app.MainActivity { *; }
-keep class com.vineyard.editoraPRO.app.domain.export.ExportForegroundService { *; }
-keep class androidx.core.content.FileProvider { *; }

# ==========================================
# ML Runtimes & QuickJS Keep Rules
# ==========================================

-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { *; }
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.common.flogger.**

-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

-keep class com.dokar.quickjs.** { *; }
-keepclassmembers class com.dokar.quickjs.** { *; }
-dontwarn com.dokar.quickjs.**

# ==========================================
# ML Kit Barcode Scanning, CameraX & ZXing (AGP 9.x R8 Full-Mode Safe)
# ==========================================

-keep interface com.google.firebase.components.ComponentRegistrar { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
-keep class com.google.mlkit.common.internal.CommonComponentRegistrar { *; }
-keep class com.google.mlkit.vision.common.internal.VisionCommonRegistrar { *; }
-keep class com.google.mlkit.vision.barcode.internal.BarcodeRegistrar { *; }
-keep class com.google.mlkit.common.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-keep class com.google.mlkit.vision.barcode.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_barcode_bundled.** { *; }
-keep class com.google.android.libraries.barhopper.** { *; }
-keep class com.google.android.gms.common.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.android.libraries.barhopper.**

-keep class androidx.camera.** { *; }
-keep class com.google.zxing.** { *; }
-dontwarn androidx.camera.**
-dontwarn com.google.zxing.**

# ==========================================
# Media3 Transformer / ExoPlayer Keep Rules
# ==========================================

-keep class androidx.media3.transformer.** { *; }
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.common.** { *; }

# ==========================================
# OkHttp & Kotlinx Serialization
# ==========================================

-dontwarn okhttp3.**
-dontwarn okio.**
-keepclassmembers,allowobfuscation class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keep,includedescriptorclasses class com.vineyard.editoraPRO.app.data.model.**$$serializer { *; }
-keepclassmembers class com.vineyard.editoraPRO.app.data.model.** {
    *** Companion;
}
-keep,includedescriptorclasses class com.vineyard.editoraPRO.app.domain.share.**$$serializer { *; }
-keepclassmembers class com.vineyard.editoraPRO.app.domain.share.** {
    *** Companion;
}

# ==========================================
# Google Mobile Ads (AdMob) & Rewarded Ads
# ==========================================

-keep class com.google.android.gms.ads.** { *; }
-dontwarn com.google.android.gms.ads.**
-keep class com.google.ads.mediation.** { *; }
-dontwarn com.google.ads.mediation.**
-keep class com.vineyard.editoraPRO.app.ads.** { *; }
-keep class com.vineyard.editoraPRO.app.domain.export.WatermarkOverlayHelper { *; }

# ==========================================
# WorkManager, Room & App Startup (AdMob Transitive Fix for R8 Full Mode)
# ==========================================

-keep class androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room.RoomDatabase { <init>(); *; }
-keep class androidx.work.impl.WorkDatabase { *; }
-keep class androidx.work.impl.WorkDatabase_Impl { <init>(); *; }
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class androidx.startup.** { *; }
-keep class * implements androidx.startup.Initializer { <init>(); }
-dontwarn androidx.work.**
-dontwarn androidx.room.**

# ==========================================
# Security / JNI Guard
# ==========================================

-keep class com.vineyard.editoraPRO.app.security.SecurityGuard { *; }
-keep class com.vineyard.editoraPRO.app.security.NativeBridge { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}