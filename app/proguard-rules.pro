-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }

# Optional desktop-JDK classes referenced by Mozilla Rhino (absent on Android runtime).
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# Keep API 34+ / S-ext-7+ HttpEngine wrapper isolated so R8 cannot merge or inline
# android.net.http.HttpEngine references into classes verified on Android 8-13.
-keep class com.mochy.android.playback.PlatformHttpEngineBackend { *; }
