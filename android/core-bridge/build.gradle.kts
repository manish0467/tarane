plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}
android {
    namespace = "org.ytm.app.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "27.2.12479018"
    defaultConfig { minSdk = 26 }

}

val rustWorkspace = rootProject.projectDir.parentFile
val nativeScript = file("build-rust.sh")
for (variant in listOf("debug", "release")) {
    val suffix = variant.replaceFirstChar { it.uppercase() }
    val bindings = layout.buildDirectory.dir("generated/$variant/uniffi")
    val libraries = layout.buildDirectory.dir("generated/$variant/jniLibs")
    val ndk = androidComponents.sdkComponents.ndkDirectory
    val buildRustBridge = tasks.register<Exec>("build${suffix}RustBridge") {
        group = "build"
        description = "Cross-compile ytm-ffi and generate its Kotlin bindings"
        inputs.files(fileTree(rustWorkspace) {
            include("Cargo.toml", "Cargo.lock", "crates/ytm-core/**", "crates/ytm-ffi/**", "assets/ejs/**", "locales/**", "vendor/**")
        }, nativeScript).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("ndkVersion", android.ndkVersion)
        inputs.property("rustToolchain", providers.environmentVariable("RUSTUP_TOOLCHAIN").orElse("default"))
        outputs.dirs(bindings, libraries)
        workingDir(rustWorkspace)
        doFirst {
            commandLine(
                "bash", nativeScript.absolutePath, ndk.get().asFile.absolutePath,
                libraries.get().asFile.absolutePath, bindings.get().asFile.absolutePath, variant,
            )
        }
    }
    android.sourceSets[variant].apply {
        kotlin.directories.add(bindings.get().asFile.path)
        jniLibs.directories.add(libraries.get().asFile.path)
    }
    tasks.matching { it.name == "pre${suffix}Build" }.configureEach { dependsOn(buildRustBridge) }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // The real org.json, for testing Drive sync's file (Android's is only a stub in unit tests).
    testImplementation("org.json:json:20240303")
    implementation("androidx.room:room-runtime:2.7.0")
    // The song cache: what you have played stays on the phone, to play again offline.
    api("androidx.media3:media3-datasource:1.11.0")
    implementation("androidx.media3:media3-database:1.11.0")
    ksp("androidx.room:room-compiler:2.7.0")
    api("androidx.work:work-runtime:2.12.0")
    implementation("androidx.activity:activity:1.12.2")
    // Drive sync's Google sign-in opens in a Custom Tab (the browser, inside the app).
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    api("androidx.core:core:1.19.1")
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    api(platform("androidx.compose:compose-bom:2026.11.01"))
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.material3:material3")
    api("dev.chrisbanes.haze:haze:1.7.2")
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
    api("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    api("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
}
