import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val workspaceManifest = rootProject.layout.projectDirectory.file("../Cargo.toml")
val workspacePackage = providers.fileContents(workspaceManifest).asText.get()
    .substringAfter("[workspace.package]", "").substringBefore("\n[")
val releaseVersion = checkNotNull(Regex("""(?m)^version\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"\s*$""")
    .find(workspacePackage)) { "Expected a major.minor.patch workspace version in Cargo.toml" }.groupValues[1]
val (major, minor, patch) = releaseVersion.split('.').map(String::toLong)
require(major in 0..2100 && minor in 0..999 && patch in 0..999)
val releaseCode = major * 1_000_000 + minor * 1_000 + patch
require(releaseCode in 1..2_100_000_000)
val writtenCode = Regex("""(?m)^version-code\s*=\s*([0-9]+)\s*$""").find(
    providers.fileContents(workspaceManifest).asText.get().substringAfter("[workspace.metadata.android]", ""))
    ?.groupValues?.get(1)?.toLong()
require(writtenCode == releaseCode) {
    "Set version-code = $releaseCode under [workspace.metadata.android] in Cargo.toml, for version $releaseVersion"
}

// F-Droid builds the app itself, signs it with its own key and delivers its updates. With
// `-Pfdroid` the build leaves out the self-updater, and the release is one unsigned APK for
// every phone (app-release-unsigned.apk) for F-Droid to sign.
val fdroid = providers.gradleProperty("fdroid").isPresent
val selfUpdate = !fdroid

val localSigning = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}
val signingKeys = listOf("ANDROID_KEYSTORE_PATH", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD")
val signingEnvironment = signingKeys.map { providers.environmentVariable(it).orNull }
val releaseSigning = if (signingEnvironment.any { it != null }) signingEnvironment
    else signingKeys.map(localSigning::getProperty)
val hasReleaseKey = releaseSigning.any { it != null }
if (hasReleaseKey) {
    require(releaseSigning.all { !it.isNullOrBlank() }) { "Set all four Android signing settings or omit them for local debug signing." }
}

/** The Google OAuth client for Drive sync (gradle.properties), and the scheme Google sends its answer back on. */
fun driveClient(property: String): Map<String, String> {
    val id = providers.gradleProperty(property).orNull.orEmpty().trim()
    val scheme = if (id.isEmpty()) "app.tarane.drive-unset"
        else "com.googleusercontent.apps." + id.removeSuffix(".apps.googleusercontent.com")
    return mapOf("driveClientId" to id, "driveScheme" to scheme)
}

android {
    namespace = "org.ytm.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "27.2.12479018"
    defaultConfig {
        applicationId = "app.tarane"
        minSdk = 26
        targetSdk = 35
        versionCode = releaseCode.toInt()
        versionName = releaseVersion
        buildConfigField("boolean", "SELF_UPDATE", selfUpdate.toString())
        manifestPlaceholders += driveClient("tarane.driveClientId")
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (hasReleaseKey) create("distribution") {
            storeFile = rootProject.file(checkNotNull(releaseSigning[0]))
            storePassword = releaseSigning[1]
            keyAlias = releaseSigning[2]
            keyPassword = releaseSigning[3]
        }
    }
    buildTypes {
        // Its own package, so a debug build installs next to the release app (signed with another key) and keeps its data apart.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders += driveClient("tarane.driveClientIdDebug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                hasReleaseKey -> signingConfigs.getByName("distribution")
                fdroid -> null
                else -> signingConfigs.getByName("debug")
            }
        }
    }
    packaging {
        // JNA also ships ABIs for which the Rust bridge has no library.
        jniLibs.excludes.addAll(listOf("lib/armeabi/**", "lib/mips/**", "lib/mips64/**", "lib/x86/**"))
    }
    splits {
        abi {
            isEnable = !fdroid
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        // Debug CI still installs only the two original Rust targets and produces app-debug.apk.
        variant.packaging.jniLibs.excludes.add("lib/armeabi-v7a/**")
        variant.outputs.forEach { output ->
            if (output.filters.isEmpty()) output.outputFileName.set("app-debug.apk")
            else output.enabled.set(false)
        }
    }
}
dependencies {
    implementation(project(":core-bridge"))
    implementation(project(":playback"))
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Already in the app through media3 and Coil; the word lookup uses it directly.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(project(":feature-home"))
    implementation(project(":feature-search"))
    implementation(project(":feature-collection"))
    implementation(project(":feature-account"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.material:material-icons-core-android:1.7.8")
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in JVM tests.
    testImplementation("org.json:json:20240303")
}
