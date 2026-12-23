plugins {
    id("com.android.library")
    // Live lyrics' floating pill is drawn with Compose.
    id("org.jetbrains.kotlin.plugin.compose")
}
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
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
    // Live lyrics show only while the app itself is out of sight.
    implementation("androidx.lifecycle:lifecycle-process:2.11.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
