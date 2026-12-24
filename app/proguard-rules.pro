# kotlinx.serialization keeps its generated serializers via its own rules; nothing else reflective yet.
# LiteRT & LiteRT-LM JNI bindings & callbacks for opt-in on-device Gemma inference
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**

# Room 2.5.0 (pulled transitively by work-runtime via litert -> play-asset-delivery) omits <init>()
# in its consumer rules, causing R8 full mode to strip WorkDatabase_Impl.<init>() at app startup.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * extends androidx.work.InputMerger {
    <init>();
}

# Strip verbose/debug/info logs from release builds so diagnostics never leak to logcat
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
