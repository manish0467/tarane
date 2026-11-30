# Rust and JNA look up generated classes, native entry points, structure fields
# and callback methods by name. Keep the Kotlin callback implementations too.
-keep class uniffi.ytm_ffi.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * implements uniffi.ytm_ffi.** { *; }

# JNA ships a desktop-only AWT window-handle API in the Android AAR.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window

# WorkManager stores worker names in its database and instantiates them reflectively.
-keep class org.ytm.app.core.DownloadWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class org.ytm.app.core.SmartOfflineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class org.ytm.app.core.SpotifyTransferWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Media3, Room and DataStore contribute consumer rules through their AARs.
