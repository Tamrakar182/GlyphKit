plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    applicationName = "glyphkit"
    mainClass = "np.com.manjultamrakar.glyphkit.desktop.MainKt"
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true", "-Xmx256m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED")
}

val generateVersion = tasks.register("generateVersion") {
    val version = project.version.toString()
    val dir = layout.buildDirectory.dir("generated/version")
    inputs.property("version", version)
    outputs.dir(dir)
    doLast {
        dir.get().file("Version.kt").asFile.writeText("package np.com.manjultamrakar.glyphkit.desktop\n\nconst val VERSION = \"$version\"\n")
    }
}

kotlin { sourceSets.main { kotlin.srcDir(generateVersion) } }

dependencies {
    implementation(projects.core.engine)
    implementation(projects.core.device)
    implementation(libs.mcp.server)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.tls.certificates)
    runtimeOnly(libs.slf4j.nop)
    testImplementation(kotlin("test"))
}

val gradlePluginJar = configurations.create("gradlePluginJar") { isCanBeConsumed = false; isTransitive = false }
dependencies { gradlePluginJar(projects.gradlePlugin) }
distributions.main {
    contents {
        from(gradlePluginJar) { into("integrations"); rename { "glyphkit-gradle.jar" } }
        filesMatching("bin/*") { permissions { unix("755") } }
    }
}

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

tasks.distTar {
    compression = Compression.GZIP
    archiveExtension = "tar.gz"
}
