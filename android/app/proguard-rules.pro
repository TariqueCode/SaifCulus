# Add project specific ProGuard rules here.

# Room: the generated *_Impl classes are found by reflection at runtime.
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Database class *
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
-keep class **_Impl { *; }
-keep class com.saif.hisab.data.** { *; }

# Keep the anti-tamper entry points under stable names.
-keep class com.saif.hisab.ApkSign { *; }
-keep class com.saif.hisab.SignatureGuard { *; }
