plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// The screens in ui/ are compiled into this app and the Android app alike.
sourceSets.main {
    kotlin.srcDir(rootDir.resolve("ui/src"))
    resources.srcDir(rootDir.resolve("androidApp/src/main/res/font"))
}

dependencies {
    implementation(projects.core.engine)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(kotlin("test"))
    testImplementation(compose.desktop.uiTestJUnit4)
}

compose.desktop.application {
    mainClass = "com.glyphkit.window.MainKt"
    nativeDistributions { packageName = "GlyphKit"; packageVersion = "1.0.0" }
}
