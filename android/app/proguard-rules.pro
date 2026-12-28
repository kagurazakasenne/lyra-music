# OkHttp / Conscrypt optional platforms are not bundled on Android.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Keep kotlinx.serialization annotations & generated serializers.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.lyra.music.core.**$$serializer { *; }
-keepclassmembers class com.lyra.music.core.** {
    *** Companion;
}
-keepclasseswithmembers class com.lyra.music.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}
