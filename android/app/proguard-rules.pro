-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 2

-keep class com.neroturbo.swap.MainActivity { *; }
-keep class com.neroturbo.swap.engine.NativeEngine { *; }
-keep class com.neroturbo.swap.engine.SecurityGuard { *; }
-keep class com.neroturbo.swap.engine.SwapForegroundService { *; }
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    <methods>;
}
-keep class * implements androidx.startup.Initializer {
    public <init>();
    <methods>;
}
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.android.gms.**
