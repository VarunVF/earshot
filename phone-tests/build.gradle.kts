plugins {
    alias(libs.plugins.android.test)
}

// Opens the finished app on an Android phone, real or simulated, and uses it the way a person would. It's a separate
// app that only sees what's on the screen, so it can test the same APK that people install.
// scripts/test-on-phone.sh runs it.
android {
    namespace = "io.github.varunvf.player.phone"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    targetProjectPath = ":app"

    defaultConfig {
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // Goes with the app's release build, the one that people install. It's only ever put on a phone for testing.
        create("release") { signingConfig = signingConfigs.getByName("debug") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Runs outside the app, so that a crash in the app doesn't take the tests with it.
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

androidComponents {
    beforeVariants { it.enable = it.buildType == "release" }
}

dependencies {
    implementation(libs.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.uiautomator)
}
