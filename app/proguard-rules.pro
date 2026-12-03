# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# App POJOs, Room Entities, Models & Presenters (prevents Gson/Room stripping)
-keep class com.fanok.audiobooks.pojo.** { *; }
-keep class com.fanok.audiobooks.room.** { *; }
-keep class com.fanok.audiobooks.model.** { *; }
-keep class com.fanok.audiobooks.presenter.** { *; }
-keep class com.fanok.audiobooks.interface_pacatge.** { *; }
# the last search, read back with Gson
-keep class com.fanok.audiobooks.search.SearchSnapshot { *; }
-keep class com.fanok.audiobooks.search.SearchSnapshot$* { *; }
# the cloud sync file, written and read with Gson; its screen, made by name from preferences.xml
-keep class com.fanok.audiobooks.sync.Snapshot { *; }
-keep class com.fanok.audiobooks.sync.Snapshot$* { *; }
-keep class com.fanok.audiobooks.sync.SyncSettingsFragment { public <init>(); }
# the Yandex LoginSDK ships no rules; minified 3.1 lost its options on Android 13 (its issue #17)
-keep class com.yandex.authsdk.** { *; }
# BouncyCastle (friends network) ships no rules; three of its JCA classes (LDAP cert stores, CrlCache) name
# javax.naming, which Android lacks. The module uses only the lightweight API, never those classes.
-dontwarn javax.naming.**

# Media3 & ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Room Database
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.**

# Gson serialization
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * implements java.io.Serializable { *; }

# Moxy MVP
-keep class com.arellomobile.mvp.** { *; }
-keep class tech.schoolhelper.moxy.** { *; }

# JSoup
-keep class org.jsoup.** { *; }

# Glide (if AppGlideModule is ever added)
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule
-keep class com.bumptech.glide.GeneratedAppGlideModuleImpl { *; }

# Release builds drop debug/verbose logging (search queries, URLs).
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
}
