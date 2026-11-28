plugins { id("com.android.library") }
android {
    namespace = "org.ytm.app.playback"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26 }
}
dependencies {
    implementation(project(":core-bridge"))
    val media3 = "1.11.0"
    api("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
}
