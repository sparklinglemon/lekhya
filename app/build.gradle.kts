plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin), so there is no org.jetbrains.kotlin.android plugin.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Release signing. CI decodes the KEYSTORE_BASE64 secret to a temp file and passes it in through these
// environment variables (see .github/workflows/build.yml). Without them a release build is left unsigned,
// never signed with the debug key. -PrequireReleaseKey=true (set by the release job) turns a missing key
// into a build failure, so a tag can never publish an unsigned APK.
val releaseKeystoreFile: String? = System.getenv("RELEASE_KEYSTORE_FILE")?.trim()?.takeIf { it.isNotEmpty() }
val hasReleaseKey = releaseKeystoreFile != null &&
    !System.getenv("RELEASE_KEYSTORE_PASSWORD").isNullOrEmpty() &&
    !System.getenv("RELEASE_KEY_ALIAS").isNullOrEmpty() &&
    !System.getenv("RELEASE_KEY_PASSWORD").isNullOrEmpty()
if (providers.gradleProperty("requireReleaseKey").orNull == "true" && !hasReleaseKey) {
    throw GradleException(
        "requireReleaseKey is set but RELEASE_KEYSTORE_FILE, RELEASE_KEYSTORE_PASSWORD, RELEASE_KEY_ALIAS " +
            "and RELEASE_KEY_PASSWORD are not all set. Refusing to build an unsigned release.",
    )
}

// versionCode is the CI run number (VERSION_CODE), so every CI build and release is strictly newer than
// the one before it and installs as an update. Local builds default to 1 / 0.1.0. A tagged release also
// sets VERSION_NAME (the tag without its leading "v").
val ciVersionCode: Int = System.getenv("VERSION_CODE")?.trim()?.toIntOrNull() ?: 1
val ciVersionName: String? = System.getenv("VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() }

android {
    namespace = "dev.sprklmn.lekhya"
    compileSdk = 37

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseKeystoreFile!!)
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "dev.sprklmn.lekhya"
        minSdk = 26
        targetSdk = 37
        versionCode = ciVersionCode
        versionName = ciVersionName ?: if (ciVersionCode != 1) "0.1.$ciVersionCode" else "0.1.0"
    }

    buildTypes {
        release {
            // R8 drops unused code and resources and optimizes the rest: a quarter of the size, and smoother Compose.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else null
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    // MigrationTestHelper reads the exported schemas as assets. Robolectric unit tests only see the debug
    // variant's merged assets, so the schemas go there; release builds don't carry them.
    sourceSets.getByName("debug").assets.directories.add("$projectDir/schemas")

    testOptions {
        // Robolectric tests (Room in memory) need the merged manifest and resources.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Labeled-set harness inputs, see README "Adding labeled SMS".
            //   -PsmsSamples=/path/outside/repo.csv   also score this file
            //   -PaccuracyReportOnly=true             print the report without failing on the targets
            it.systemProperty("smsSamples", (project.findProperty("smsSamples") ?: "").toString())
            it.systemProperty("accuracyReportOnly", (project.findProperty("accuracyReportOnly") ?: "false").toString())
            it.systemProperty("accuracyReportDir", layout.buildDirectory.dir("reports/sms-accuracy").get().asFile.path)
            it.testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
        }
    }
}

room {
    // Exported schemas are the baseline for future migrations. Commit them.
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
}
