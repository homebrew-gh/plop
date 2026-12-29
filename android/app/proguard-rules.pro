# Keep attributes and rules for Kotlin Serialization, Room, WorkManager,
# OkHttp, Google Tink (security-crypto), and whisper.cpp JNI bindings.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Kotlin Serialization
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.plop.app.**$$serializer { *; }
-keepclassmembers class com.plop.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.plop.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Whisper JNI and data models
-keep class com.plop.app.voice.WhisperNative { *; }
-keep class com.plop.app.data.model.** { *; }

# Room
-keep class * extends androidx.room.RoomDatabase
-keepclassmembers class * implements androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.paging.**

# WorkManager
-keep class * extends androidx.work.ListenableWorker { *; }

# OkHttp
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# Google Tink (transitive via androidx.security:security-crypto)
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn com.google.crypto.tink.**
