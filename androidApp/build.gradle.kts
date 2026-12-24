plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val glyphSdk = file("libs/glyph-matrix-sdk-2.0.aar")

android {
    namespace = "com.glyphkit.android"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.glyphkit.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.compileSdk.get().toInt()
        versionCode = 1
        versionName = version.toString()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The screens in ui/ are compiled into this app and the desktop app alike.
    sourceSets["main"].kotlin.directories.add(rootDir.resolve("ui/src").path)
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    if (!glyphSdk.exists()) throw GradleException("Nothing's Glyph SDK is missing. Run scripts/fetch-glyph-sdk.sh once.")
    implementation(files(glyphSdk))
    implementation(projects.core.device)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}
