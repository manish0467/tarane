plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.ytm.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "27.2.12479018"
    defaultConfig {
        applicationId = "org.ytm.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
}
dependencies {
    implementation(project(":core-bridge"))
    implementation(project(":playback"))
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation(project(":feature-home"))
    implementation(project(":feature-search"))
    implementation(project(":feature-collection"))
    implementation(project(":feature-account"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.material:material-icons-core-android:1.7.8")
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
    implementation("androidx.navigation:navigation-compose:2.10.2")
}
