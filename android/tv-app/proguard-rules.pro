-keep class com.nexusremote.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
    @kotlinx.serialization.Serializable <fields>;
}
-keepattributes JavascriptInterface
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.webrtc.**
