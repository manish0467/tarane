plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.ytm.app.search"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 26 }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core-bridge"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
}
