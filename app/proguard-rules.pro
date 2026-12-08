# Vigil OS release rules. The modular engine code is plain Kotlin and is
# safe to shrink; keep serialization metadata for the cloud wire models.

-keepattributes Signature, InnerClasses, EnclosingMethod

# kotlinx.serialization
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class dev.vigil.os.cloudai.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class dev.vigil.os.riskengine.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# SQLCipher JNI: net.zetetic.database.sqlcipher.* bridges to libsqlcipher.so
# via JNI. R8 renaming these classes or stripping the native-declared methods
# breaks every database open with UnsatisfiedLinkError.
-keep class net.zetetic.database.** { *; }
-keepclassmembers class net.zetetic.database.sqlcipher.** { *; }
-dontwarn net.zetetic.database.**

# androidx.security (EncryptedSharedPreferences) reads Tink classes
# reflectively; Tink itself is shaded/relocated, keep its registration intact.
-keep class com.google.crypto.tink.** { *; }
# Tink's KeysDownloader references optional integrations that Vigil never
# uses (google-api-client HTTP transport, joda-time); they are not packaged.
-dontwarn com.google.api.client.http.**
-dontwarn org.joda.time.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# ZXing is reflection-free; nothing extra required.
