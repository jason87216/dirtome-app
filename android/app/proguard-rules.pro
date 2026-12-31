# App-specific R8 keep rules for DirTome Android.
# Room, Lifecycle ViewModel, Jetpack Compose, and kotlinx-serialization-json
# supply their own consumer ProGuard rules automatically via their artifacts.

# Shizuku starts this service by class name in another process, so R8 sees no caller.
-keep class org.dirtome.app.ShizukuDirService { *; }
-keep class org.dirtome.app.IShizukuDirService { *; }
-keep class org.dirtome.app.IShizukuDirService$* { *; }
-keep class rikka.shizuku.** { *; }
