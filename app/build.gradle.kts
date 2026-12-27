import com.android.build.api.variant.FilterConfiguration
import com.android.build.api.variant.impl.VariantOutputImpl
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Signing credentials come from a gitignored keystore.properties beside this
// file's project root, never from literals here. Absent the file the release
// build still assembles, just unsigned — enough to check that R8 has not
// broken anything, not enough to hand to anyone.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.mero"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mero"
        minSdk = 28
        targetSdk = 36
        versionCode = 29
        versionName = "1.17.5"
        // Mero's share site. A debug build can be pointed at a local copy for testing
        // (./gradlew -PmeroSite=http://10.0.2.2:8788 ...); a release build always uses the live one.
        buildConfigField("String", "MERO_SITE", "\"${(project.findProperty("meroSite") as String?) ?: "https://meroapp.pages.dev"}\"")
    }

    // yt-dlp ships a Python runtime and ffmpeg per architecture, so a universal
    // APK lands around 263 MB. Splitting by ABI gets a real phone down to one
    // architecture's worth. arm64-v8a is what every modern handset needs;
    // x86_64 exists for the emulator.
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("release") {
            // The same keystore has to sign every release: a different one makes
            // Android treat the APK as a different app, and the only way out for
            // a friend is uninstalling and losing their library.
            val store = keystoreProperties.getProperty("storeFile")
            if (store != null) {
                storeFile = file(store)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            buildConfigField("String", "MERO_SITE", "\"https://meroapp.pages.dev\"")
            // A private app that is not on the Play Store: with no release keystore the release
            // build is signed with this machine's debug key (the same choice as the Bhagavatam
            // app), so the minified APK installs directly. The same key has to sign every update,
            // so ~/.android/debug.keystore needs a backup; keystore.properties still wins if present.
            signingConfig = signingConfigs.getByName("release")
                .takeIf { keystoreProperties.getProperty("storeFile") != null }
                ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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
        unitTests.isIncludeAndroidResources = true
    }
}

/**
 * Names the APKs after the version inside them.
 *
 * They were all called app-<abi>-debug.apk, so the file in someone's Downloads
 * folder said nothing about which build it was, two releases were
 * indistinguishable once downloaded, and a GitHub release page listed four
 * assets whose names would be identical next time. The version belongs in the
 * filename of anything people keep.
 *
 * The ABI stays in the name and stays spelled the way Build.SUPPORTED_ABIS
 * spells it: UpdateRepository picks the right asset by looking for it.
 */
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters
                .find { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier
            val suffix = if (variant.buildType == "release") "" else "-" + variant.buildType
            (output as? VariantOutputImpl)?.outputFileName?.set(
                listOfNotNull("mero", variant.outputs.first().versionName.orNull, abi)
                    .joinToString("-") + suffix + ".apk",
            )
        }
    }
}

// Room writes each schema version here, so migrations can be tested against it.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":innertube"))
    implementation(libs.ktor.client.okhttp) // already innertube's; named here to reach its settings (AskAgain.kt)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.jtransforms)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.androidx.work.runtime)

    // Escape hatch: innertube's /player is currently rejected by YouTube
    // (missing PO token support, upstream issue z-huang/InnerTune#1748, open
    // since Dec 2024). yt-dlp actively maintains PO token generation, so it's
    // the primary stream-URL source until that's fixed upstream. See
    // .claude/skills/resync-innertube and PRD §9.
    implementation(libs.youtubedl.library)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Drag-to-reorder for the queue. InnerTune uses this same library.
    implementation(libs.reorderable)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.palette)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
}
