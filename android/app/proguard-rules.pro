# Keep Room entities, serialization models, and native JNI hooks.
-keepattributes *Annotation*
-keep class com.plop.app.voice.WhisperNative { *; }
-keep class com.plop.app.data.model.** { *; }
-keepclassmembers class * implements androidx.room.RoomDatabase { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
