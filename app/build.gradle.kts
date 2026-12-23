import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Release signing comes from environment variables set by the release workflow
// (.github/workflows/release.yml). Without them, release builds come out unsigned.
val releaseKeystore: String? = System.getenv("EARSHOT_KEYSTORE_PATH")

android {
    namespace = "io.github.varunvf.player"
    // Compose 1.13 needs the Android 17 QPR1 SDK (API 37.1).
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        // Neutral ID on purpose: the app's display name can change without
        // turning it into a different app for Android or the app stores.
        applicationId = "io.github.varunvf.player"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("earshotVersionCode").get().toInt()
        versionName = providers.gradleProperty("earshotVersionName").get()
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("EARSHOT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("EARSHOT_KEY_ALIAS")
                keyPassword = System.getenv("EARSHOT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // Lets a debug build sit next to the release build on the same phone.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // No Google-only dependency metadata blob in the APK (F-Droid requirement).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    androidResources {
        // alphaTab 1.9's own instrument sounds. Earshot has better ones in assets/sounds.
        ignoreAssetsPatterns += listOf("!sonivox.sf2", "!sonivox.sf3")
    }

    testOptions {
        // Robolectric runs the database and screen tests on a plain JVM.
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

kotlin {
    compilerOptions {
        // alphaTab marks everything it has with these.
        optIn.addAll("kotlin.contracts.ExperimentalContracts", "kotlin.ExperimentalUnsignedTypes")
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

// One JSON file per database version. Commit them: later versions need the old
// schemas to migrate people's libraries without losing data.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.extractor)
    implementation(libs.androidx.media3.inspector)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    // Reads, draws and plays tabs and scores. Drawing with Android's own canvas saves shipping a 12 MB one.
    implementation(libs.alphatab) {
        exclude(group = "net.alphatab", module = "alphaSkia")
        exclude(group = "net.alphatab", module = "alphaSkia-android")
    }
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.media3.test.utils)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
}

/**
 * Fails the build if the final merged manifest asks for any network permission,
 * including one added by a library. This is what keeps "offline" verifiable.
 */
abstract class CheckNoNetworkPermissions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun check() {
        val text = mergedManifest.get().asFile.readText()
        val banned = listOf("INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "CHANGE_NETWORK_STATE")
        val found = banned.filter { text.contains("\"android.permission.$it\"") }
        if (found.isNotEmpty()) {
            throw GradleException(
                "Earshot must never use network permissions, but the merged manifest declares: $found. " +
                    "Find the library that adds it and remove it in AndroidManifest.xml with tools:node=\"remove\".",
            )
        }
        logger.lifecycle("No network permissions in ${mergedManifest.get().asFile.name}.")
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<CheckNoNetworkPermissions>("check${name}NoNetworkPermissions") {
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        }
        tasks.named("check").configure { dependsOn(task) }
    }
}
