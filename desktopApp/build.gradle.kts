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

val composeDrawables = tasks.register<Sync>("composeDrawables") {
    from("src/main/composeResources")
    from(rootDir.resolve("androidApp/src/main/res/drawable/ic_glyph.xml")) { into("drawable") }
    into(layout.buildDirectory.dir("composeDrawables"))
}

compose.resources {
    packageOfResClass = "np.com.manjultamrakar.glyphkit.window.resources"
    customDirectory("main", layout.dir(composeDrawables.map { it.destinationDir }))
}

dependencies {
    implementation(projects.core.engine)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.resources)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna)
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
}

val onWindows = System.getProperty("os.name").startsWith("Windows")

compose.desktop.application {
    mainClass = "np.com.manjultamrakar.glyphkit.window.MainKt"
    System.getenv("JAVA_HOME")?.let { javaHome = it }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    if (System.getProperty("os.name").startsWith("Mac")) jvmArgs("-Xdock:name=GlyphKit", "-Dapple.awt.application.name=GlyphKit")
    nativeDistributions {
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
        packageName = "GlyphKit"
        packageVersion = version.toString().takeUnless { it.startsWith("0.") } ?: providers.gradleProperty("macVersion").get()
        modules("java.instrument", "java.net.http", "jdk.unsupported")
        if (onWindows) {
            modules("java.management", "java.naming", "java.security.jgss", "java.sql", "jdk.crypto.ec", "jdk.jfr", "jdk.zipfs")
            appResourcesRootDir.set(rootDir.resolve("desktop/build/windows/resources"))
        }
        macOS {
            bundleID = "np.com.manjultamrakar.glyphkit.window"
            iconFile.set(file("icons/glyphkit.icns"))
        }
        windows {
            packageVersion = version.toString()
            iconFile.set(file("icons/glyphkit.ico"))
            vendor = "Manjul Tamrakar"
            description = "GlyphKit"
            menuGroup = "GlyphKit"
            shortcut = true
            perUserInstall = true
            upgradeUuid = "7216255e-52d2-495d-bed3-6f4b866befbf"
        }
    }
}

if (onWindows) tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(":desktop:windowsAgent") }
