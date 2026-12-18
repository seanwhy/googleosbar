# kotlinx.serialization keeps its generated serializers via its own consumer rules.
# Keep the accessibility service (referenced from the manifest only). The tile services and the other manifest
# components are kept by the rules AGP generates from the manifest.
-keep class com.meridian11.books.bentobar.bar.BarService { *; }

# MediaPipe Tasks Vision & Core: JNI FindClass / GetMethodID and ProtoUtil reflection require un-obfuscated classes and members.
-keep class com.google.mediapipe.** { *; }
-keep interface com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# Flogger (loaded via Class.forName("...DefaultPlatform") inside MediaPipe tasks-core).
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**

# Protobuf Lite used by MediaPipe option/result schemas.
-keep class com.google.protobuf.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.protobuf.**

# Google DataTransport & Firebase Encoders used by MediaPipe tasks-core runtime.
-keep class com.google.android.datatransport.** { *; }
-keep class com.google.firebase.encoders.** { *; }
-dontwarn com.google.android.datatransport.**
-dontwarn com.google.firebase.encoders.**

# Shizuku AIDL, UserService, and Gesture JNI callbacks
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-keep class moe.shizuku.server.** { *; }
-dontwarn moe.shizuku.server.**
-keep class com.meridian11.books.bentobar.gesture.** { *; }
-keepnames class com.meridian11.books.bentobar.gesture.GestureUserService
-keepclassmembers class com.meridian11.books.bentobar.gesture.GestureUserService {
    <init>(...);
    <methods>;
}
