import java.time.Duration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.androidx.baselineprofile)
}

composeCompiler {
    metricsDestination.set(layout.buildDirectory.dir("compose_compiler"))
    reportsDestination.set(layout.buildDirectory.dir("compose_compiler"))
    stabilityConfigurationFile.set(layout.projectDirectory.file("compose_stability.conf"))
}

fun resolveProjectConfigValue(project: Project, keys: List<String>): String {
    for (key in keys) {
        (project.findProperty(key) as? String)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    }
    for (key in keys) {
        System.getenv(key)?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    }

    val envFile = project.rootProject.file(".env")
    if (envFile.exists()) {
        for (rawLine in envFile.readLines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val matchedKey = keys.firstOrNull { line.startsWith("$it=") }
            if (matchedKey != null) {
                val value = line.substringAfter("=").trim().removeSurrounding("\"").removeSurrounding("'")
                if (value.isNotBlank()) return value
            }
        }
    }

    val localPropFile = project.rootProject.file("local.properties")
    if (localPropFile.exists()) {
        val props = Properties()
        localPropFile.inputStream().use { props.load(it) }
        for (key in keys) {
            val propVal = props.getProperty(key)
            if (!propVal.isNullOrBlank()) return propVal.trim()
        }
    }

    return ""
}

fun normalizeMovieBoxUrlForBuildConfig(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return ""
    return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
}

fun resolveMovieBoxApiBaseUrl(project: Project): String =
    normalizeMovieBoxUrlForBuildConfig(
        resolveProjectConfigValue(project, listOf("MOVIEBOX_API_BASE_URL", "moviebox.api.baseUrl"))
    )

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

fun resolveGitCommitSha(project: Project): String {
    System.getenv("GIT_COMMIT_SHA")?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
    return try {
        val process = ProcessBuilder("git", "rev-parse", "--short=7", "HEAD")
            .directory(project.rootDir)
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().readText().trim().takeIf { process.waitFor() == 0 && it.isNotBlank() }
            ?: "local"
    } catch (_: Exception) {
        "local"
    }
}

fun resolveBuildTimestampUtc(): String =
    System.getenv("BUILD_TIMESTAMP_UTC")?.trim()?.takeIf { it.isNotBlank() }
        ?: "local-dev"

android {
    namespace = "com.laterbox.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.laterbox.app"
        minSdk = 26
        buildConfigField("boolean", "ENABLE_JANK_STATS", "false")
        targetSdk = 35
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 96
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.96"
        buildConfigField("String", "GIT_COMMIT_SHA", "\"${escapeBuildConfigString(resolveGitCommitSha(project))}\"")
        buildConfigField("String", "BUILD_TIMESTAMP_UTC", "\"${escapeBuildConfigString(resolveBuildTimestampUtc())}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        resourceConfigurations += listOf("en")

        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrEmpty() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
        create("internalRelease") {
            val keystorePath = System.getenv("INTERNAL_KEYSTORE_PATH")
            if (!keystorePath.isNullOrEmpty() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("INTERNAL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("INTERNAL_KEY_ALIAS")
                keyPassword = System.getenv("INTERNAL_KEY_PASSWORD")
            }
        }
    }

    val defaultMovieBoxBaseUrl = "https://api.laterbox.xyz/"
    val configuredMovieBoxUrl = resolveMovieBoxApiBaseUrl(project)

    flavorDimensions += "channel"
    productFlavors {
        create("public") {
            dimension = "channel"
            applicationId = "com.laterbox.app"
            manifestPlaceholders["appLabel"] = "@string/app_name"
            buildConfigField("boolean", "IS_INTERNAL_DEBUG_APP", "false")
            buildConfigField("String", "APP_CHANNEL", "\"public\"")
            buildConfigField("int", "INTERNAL_BUILD_NUMBER", "0")
            buildConfigField("String", "DEFAULT_STAGING_API_BASE_URL", "\"\"")
            buildConfigField("String", "DEBUG_UPDATE_REPO", "\"\"")
            buildConfigField("String", "EXPECTED_INTERNAL_SIGNER_SHA256", "\"\"")
        }
        create("internal") {
            dimension = "channel"
            applicationId = "com.laterbox.app.debug"
            manifestPlaceholders["appLabel"] = "Laterbox Debug"
            val internalBuildNum = System.getenv("INTERNAL_BUILD_NUMBER")?.toIntOrNull()
                ?: (System.getenv("VERSION_CODE")?.toIntOrNull() ?: 96)
            versionCode = internalBuildNum
            val baseVersionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.96"
            val internalVersionName = System.getenv("INTERNAL_VERSION_NAME")?.takeIf { it.isNotBlank() }
                ?: "$baseVersionName-debug.$internalBuildNum"
            versionName = internalVersionName
            buildConfigField("boolean", "IS_INTERNAL_DEBUG_APP", "true")
            buildConfigField("String", "APP_CHANNEL", "\"internal\"")
            buildConfigField("int", "INTERNAL_BUILD_NUMBER", "$internalBuildNum")
            buildConfigField("String", "DEFAULT_STAGING_API_BASE_URL", "\"https://staging-api.laterbox.xyz/\"")
            buildConfigField("String", "DEBUG_UPDATE_REPO", "\"Adetisola/Laterbox-Dist-Staging\"")
            buildConfigField(
                "String",
                "EXPECTED_INTERNAL_SIGNER_SHA256",
                "\"6863568751e20eead8576f692b0b891026581ef7fa59ac588a112f013b136756\""
            )
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            val releaseMovieBoxUrl = if (configuredMovieBoxUrl.startsWith("https://", ignoreCase = true)) {
                configuredMovieBoxUrl
            } else {
                defaultMovieBoxBaseUrl
            }
            buildConfigField("String", "MOVIEBOX_API_BASE_URL", "\"${escapeBuildConfigString(releaseMovieBoxUrl)}\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
            val debugMovieBoxUrl = configuredMovieBoxUrl.ifBlank { defaultMovieBoxBaseUrl }
            buildConfigField("String", "MOVIEBOX_API_BASE_URL", "\"${escapeBuildConfigString(debugMovieBoxUrl)}\"")
        }
        create("benchmark") {
            initWith(buildTypes.getByName("release"))
            buildConfigField("boolean", "ENABLE_JANK_STATS", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            val benchmarkMovieBoxUrl = if (configuredMovieBoxUrl.startsWith("https://", ignoreCase = true)) {
                configuredMovieBoxUrl
            } else {
                defaultMovieBoxBaseUrl
            }
            buildConfigField("String", "MOVIEBOX_API_BASE_URL", "\"${escapeBuildConfigString(benchmarkMovieBoxUrl)}\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                val repoUrl =
                    System.getProperty("robolectric.dependency.repo.url")
                        ?.takeIf { value -> value.isNotBlank() }
                        ?: System.getenv("ROBOLECTRIC_DEPENDENCY_REPO_URL")
                            ?.takeIf { value -> value.isNotBlank() }
                        ?: "https://maven-central.storage-download.googleapis.com/maven2"
                it.systemProperty("robolectric.dependency.repo.url", repoUrl)
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/DEPENDENCIES",
                "/META-INF/*.kotlin_module",
                "/META-INF/*.version",
                "/META-INF/proguard/**",
                "/DebugProbesKt.bin",
                "/kotlin-tooling-metadata.json",
                "/org/apache/commons/codec/language/bm/**"
            )
        }
    }

    lint {
        disable += listOf("ProtectedPermissions", "StartActivityAndCollapseDeprecated")
        abortOnError = true
    }

    sourceSets {
        getByName("debug").assets.srcDirs("$projectDir/schemas")
        getByName("test").assets.srcDirs("$projectDir/schemas")
        getByName("test").resources.srcDirs("$projectDir/src/main/assets")
    }
}

androidComponents {
    onVariants(
        selector()
            .withFlavor("channel" to "internal")
            .withBuildType("release")
    ) { variant ->
        val internalSigning = android.signingConfigs.getByName("internalRelease")
        if (internalSigning.storeFile != null) {
            variant.signingConfig.setConfig(internalSigning)
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

dependencies {
    // AndroidX & Compose
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.tracing)
    baselineProfile(project(":baselineprofile"))
    "benchmarkImplementation"("androidx.metrics:metrics-performance:1.0.0")
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.navigation.compose)
    implementation(libs.haze)

    // Data & Local Persistence
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)

    // Background & Networking
    implementation(libs.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.coil.compose)
    implementation(libs.commons.compress)
    implementation(libs.commonmark)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tables)
    implementation(libs.commonmark.autolink)

    // Media3 Playback
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.ui)
    implementation(libs.media3.common)
    implementation(libs.media3.session)

    // youtubedl-android
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)

    // Firebase Auth & App Check (all Generative AI calls route through Laterbox Backend Model Gateway)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)

    // Unit & Local Testing
    testImplementation(libs.junit)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.room.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockwebserver)
    testImplementation("org.json:json:20240303")
    testImplementation(libs.work.testing)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)

    // Debugging Tools
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Android Instrumentation Testing
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}

tasks.withType<Test> {
    timeout.set(Duration.ofMinutes(10))

    testLogging {
        events("started", "passed", "skipped", "failed", "standardOut", "standardError")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }

    maxHeapSize = "2048m"

    val cacerts = file("/home/antigravity/cacerts")
    if (cacerts.exists()) {
        systemProperty("javax.net.ssl.trustStore", cacerts.absolutePath)
        systemProperty("javax.net.ssl.trustStorePassword", "changeit")
    }
    val httpProxy = System.getenv("http_proxy") ?: System.getenv("HTTP_PROXY")
    if (!httpProxy.isNullOrEmpty()) {
        val port = httpProxy.substringAfterLast(":")
        systemProperty("http.proxyHost", "127.0.0.1")
        systemProperty("http.proxyPort", port)
        systemProperty("https.proxyHost", "127.0.0.1")
        systemProperty("https.proxyPort", port)
    }
}

gradle.taskGraph.whenReady {
    val hasReleaseTask = allTasks.any { task ->
        task.path == ":app:packageRelease" ||
            task.path == ":app:assembleRelease" ||
            task.path == ":app:bundleRelease"
    }
    if (hasReleaseTask) {
        val keystorePath = System.getenv("KEYSTORE_PATH")
        val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
        val keyAlias = System.getenv("KEY_ALIAS")
        val keyPassword = System.getenv("KEY_PASSWORD")
        if (keystorePath.isNullOrBlank() ||
            !file(keystorePath).exists() ||
            keystorePassword.isNullOrBlank() ||
            keyAlias.isNullOrBlank() ||
            keyPassword.isNullOrBlank()
        ) {
            throw GradleException(
                "Release build requires valid KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD. " +
                    "Refusing to fall back to debug signing."
            )
        }
    }
}

tasks.withType<Test>().configureEach {
    val customCacerts = file("/home/antigravity/cacerts")
    if (customCacerts.exists()) {
        jvmArgs(
            "-Djavax.net.ssl.trustStore=${customCacerts.absolutePath}",
            "-Djavax.net.ssl.trustStorePassword=changeit",
            "-Djavax.net.ssl.trustStoreType=PKCS12"
        )
    }
}

