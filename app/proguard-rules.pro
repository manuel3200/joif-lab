# JOIF-lab R8 / ProGuard rules

-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Keep libbox JNI/Go mobile bindings and Android PlatformInterface bridge
-keep class io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**

-keep class go.** { *; }
-dontwarn go.**

-keep class * implements io.nekohasekai.libbox.PlatformInterface { *; }
-keep class com.joif.lab.vpn.SingBoxEngine { *; }
-keep class com.joif.lab.vpn.LabVpnService { *; }
-keep class com.joif.lab.vpn.HevTun2Socks { *; }

# Strip debug/verbose Android Log calls in release
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
