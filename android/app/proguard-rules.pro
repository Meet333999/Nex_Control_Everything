-keep class com.nexusremote.** { *; }
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-dontwarn org.webrtc.**
