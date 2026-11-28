plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.ytm.app.collection"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
}
dependencies {
    implementation(project(":core-bridge"))
}
