import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

sourceSets.main {
    kotlin.srcDir(rootDir.resolve("ui/src"))
    resources.srcDir(rootDir.resolve("androidApp/src/main/res/font"))
}

tasks.processResources { from(rootDir.resolve("androidApp/src/main/res/drawable/ic_glyph.xml")) }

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
    if (System.getProperty("os.name").startsWith("Mac")) jvmArgs("-Xdock:name=GlyphKit", "-Dapple.awt.application.name=GlyphKit")
    nativeDistributions {
        targetFormats(TargetFormat.Dmg)
        packageName = "GlyphKit"
        packageVersion = version.toString().takeUnless { it.startsWith("0.") } ?: "1.0.0"
        modules("java.instrument", "java.net.http", "jdk.unsupported")
        macOS {
            bundleID = "com.glyphkit.window"
            iconFile.set(file("icons/glyphkit.icns"))
        }
    }
}
