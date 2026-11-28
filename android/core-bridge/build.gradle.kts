plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.ytm.app.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "27.2.12479018"
    defaultConfig { minSdk = 26 }
    sourceSets["main"].apply {
        kotlin.directories.add(layout.buildDirectory.dir("generated/uniffi").get().asFile.path)
        jniLibs.directories.add(layout.buildDirectory.dir("generated/jniLibs").get().asFile.path)
    }
}

val rustWorkspace = rootProject.projectDir.parentFile
val nativeScript = file("build-rust.sh")
val bindings = layout.buildDirectory.dir("generated/uniffi")
val libraries = layout.buildDirectory.dir("generated/jniLibs")
val ndk = androidComponents.sdkComponents.ndkDirectory
val buildRustBridge = tasks.register<Exec>("buildRustBridge") {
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
            libraries.get().asFile.absolutePath, bindings.get().asFile.absolutePath,
        )
    }
}
tasks.named("preBuild") { dependsOn(buildRustBridge) }

dependencies {
    implementation("androidx.activity:activity:1.12.2")
    api("androidx.core:core:1.19.1")
    implementation("net.java.dev.jna:jna:5.17.0@aar")
    api(platform("androidx.compose:compose-bom:2026.11.01"))
    api("androidx.compose.foundation:foundation")
    api("androidx.compose.material3:material3")
    api("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    api("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
}
