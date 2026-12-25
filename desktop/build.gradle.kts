plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    applicationName = "glyphkit"
    mainClass = "com.glyphkit.desktop.MainKt"
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true", "-Xmx256m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED")
}

dependencies {
    implementation(projects.core.engine)
    // For `glyphkit simulate`, a phone without the phone.
    implementation(projects.core.device)
    implementation(libs.mcp.server)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    // Only for the phone over a network: CIO can't encrypt.
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.tls.certificates)
    runtimeOnly(libs.slf4j.nop)
    testImplementation(kotlin("test"))
}

// The jar that `glyphkit setup gradle` points builds to.
val gradlePluginJar = configurations.create("gradlePluginJar") { isCanBeConsumed = false; isTransitive = false }
dependencies { gradlePluginJar(projects.gradlePlugin) }
distributions.main {
    contents {
        from(gradlePluginJar) { into("integrations"); rename { "glyphkit-gradle.jar" } }
        // Archives don't keep a file's own permissions.
        filesMatching("bin/*") { permissions { unix("755") } }
    }
}

// Every test has its own daemon, port and folder, and mostly waits, so they can overlap.
tasks.test {
    systemProperty("junit.jupiter.execution.parallel.enabled", "true")
    systemProperty("junit.jupiter.execution.parallel.mode.default", "concurrent")
    systemProperty("junit.jupiter.execution.parallel.config.strategy", "fixed")
    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", "4")
}

val updateDocs = providers.gradleProperty("updateDocs").isPresent
val docs = rootProject.layout.projectDirectory.dir("docs")
tasks.test {
    inputs.dir(docs)
    systemProperty("glyphkit.docs", docs.asFile.path)
    systemProperty("glyphkit.updateDocs", updateDocs)
}

// What Homebrew downloads. See scripts/release.sh.
tasks.distTar {
    compression = Compression.GZIP
    archiveExtension = "tar.gz"
}
