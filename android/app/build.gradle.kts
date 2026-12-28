import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
val workspaceManifest = rootProject.layout.projectDirectory.file("../Cargo.toml")
val workspacePackage = providers.fileContents(workspaceManifest).asText.get()
    .substringAfter("[workspace.package]", "").substringBefore("\n[")
val versionMatch = checkNotNull(Regex("""(?m)^version\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)(?:-beta\.([1-9][0-9]?))?"\s*$""")
    .find(workspacePackage)) { "Expected X.Y.Z or X.Y.0-beta.N in Cargo.toml" }
val baseVersion = versionMatch.groupValues[1]
val beta = versionMatch.groupValues[2].toLongOrNull()
val releaseVersion = if (beta == null) baseVersion else "$baseVersion-beta.$beta"
val (major, minor, patch) = baseVersion.split('.').map(String::toLong)
// The last 99 codes before each minor release are reserved for opt-in beta APKs.
require(major in 0..2100 && minor in 0..999 && patch in 0..900 && (beta == null || patch == 0L))
val releaseCode = major * 1_000_000 + minor * 1_000 + patch + (beta?.minus(100L) ?: 0L)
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
require(!fdroid || beta == null) { "F-Droid builds stable releases only" }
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
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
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

tasks.withType<org.gradle.api.tasks.bundling.AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Resolve the actual release graph, including transitive Android libraries.
val releaseComponents = providers.provider {
    configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult.allComponents
        .map { it.id }.filterIsInstance<org.gradle.api.artifacts.component.ModuleComponentIdentifier>()
}
val releaseModules = releaseComponents.map { ids ->
    val poms = project.dependencies.createArtifactResolutionQuery().forComponents(ids)
        .withArtifacts(org.gradle.maven.MavenModule::class.java, org.gradle.maven.MavenPomArtifact::class.java)
        .execute().resolvedComponents.associate { component ->
            val artifact = component.getArtifacts(org.gradle.maven.MavenPomArtifact::class.java)
                .filterIsInstance<org.gradle.api.artifacts.result.ResolvedArtifactResult>().firstOrNull()
            component.id to artifact?.file
        }
    // Keep full coordinates: unrelated groups can both ship annotation-1.10.0.pom.
    ids.map { "${it.group}:${it.module}:${it.version}\t${poms[it]?.absolutePath.orEmpty()}" }.sorted()
}
val inventory = layout.buildDirectory.file("reports/release-modules.txt")
val listReleaseModules = tasks.register("listReleaseModules") {
    inputs.property("modules", releaseModules)
    outputs.file(inventory)
    doLast {
        inventory.get().asFile.writeText(releaseModules.get().joinToString("\n"))
    }
}
val projectRoot = rootProject.projectDir.parentFile
val legalAssets = layout.buildDirectory.dir("generated/legal")
val notices = tasks.register<Exec>("generateReleaseNotices") {
    dependsOn(listReleaseModules)
    inputs.files(inventory, projectRoot.resolve("scripts/notices.py"), projectRoot.resolve("Cargo.lock"),
        projectRoot.resolve("NOTICE"), projectRoot.resolve("LICENSE"), projectRoot.resolve("THIRD_PARTY.md"),
        fileTree(projectRoot.resolve("assets/ejs")), fileTree(projectRoot.resolve("licenses")),
        fileTree(projectRoot.resolve("vendor")) { include("**/LICENSE*", "**/Cargo.toml") })
    outputs.dir(legalAssets)
    workingDir(projectRoot)
    commandLine("python3", "scripts/notices.py", inventory.get().asFile,
        legalAssets.get().asFile.resolve("licenses"))
}
android.sourceSets["release"].assets.directories.add(legalAssets.get().asFile.path)
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(notices) }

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
