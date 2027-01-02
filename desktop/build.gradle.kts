import java.util.jar.JarOutputStream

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

val windowsFolder = layout.buildDirectory.dir("windows")
val windowsLaunchers = tasks.register<Exec>("windowsLaunchers") {
    val into = windowsFolder.map { it.dir("launchers") }
    val scratch = windowsFolder.map { it.dir("launcher-input") }
    val agent = windowsFolder.map { it.file("agent.properties") }
    val icon = rootProject.layout.projectDirectory.file("desktopApp/icons/glyphkit.ico")
    val jdk = File(System.getProperty("java.home"))
    inputs.file(icon)
    inputs.property("version", version.toString())
    outputs.dir(into)
    doFirst {
        into.get().asFile.deleteRecursively()
        scratch.get().asFile.mkdirs()
        scratch.get().file("empty.jar").asFile.outputStream().use { JarOutputStream(it).close() }
        agent.get().asFile.writeText("win-console=false\n")
    }
    commandLine(
        File(jdk, "bin/jpackage"), "--type", "app-image", "--name", "glyphkit", "--dest", into.get().asFile, "--input", scratch.get().asFile,
        "--main-jar", "empty.jar", "--main-class", application.mainClass.get(), "--add-modules", "java.base", "--win-console", "--add-launcher", "glyphkit-agent=${agent.get().asFile}",
        "--icon", icon.asFile, "--app-version", version.toString(), "--vendor", "Manjul Tamrakar", "--description", "GlyphKit",
    )
}

val windowsHook = tasks.register<Exec>("windowsHook") {
    val source = layout.projectDirectory.file("src/windows/GlyphKitHook.cs")
    val program = windowsFolder.map { it.file("hook/glyphkit-hook.exe") }
    inputs.file(source)
    outputs.file(program)
    commandLine("${System.getenv("WINDIR")}/Microsoft.NET/Framework64/v4.0.30319/csc.exe", "/nologo", "/optimize", "/target:winexe", "/out:${program.get().asFile}", source.asFile)
}

val windowsSettings = tasks.register("windowsSettings") {
    val libraries = tasks.jar.get().outputs.files + configurations.runtimeClasspath.get()
    val into = windowsFolder.map { it.dir("settings") }
    val main = application.mainClass.get()
    val options = application.applicationDefaultJvmArgs.toList()
    inputs.files(libraries)
    outputs.dir(into)
    doLast {
        val common = listOf("[Application]", "app.runtime=\$ROOTDIR\\..\\..\\..\\..\\runtime", "app.mainclass=$main", "win.norestart=true") +
            libraries.map { "app.classpath=\$ROOTDIR\\..\\lib\\${it.name}" } + listOf("", "[JavaOptions]") + options.map { "java-options=$it" }
        fun write(name: String, lines: List<String>) = into.get().file("$name.cfg").asFile.writeText(lines.joinToString("\r\n", postfix = "\r\n"))
        write("glyphkit", common)
        write("glyphkit-agent", common + listOf("", "[ArgOptions]", "arguments=daemon"))
    }
}

tasks.register<Sync>("windowsAgent") {
    into(windowsFolder.map { it.dir("resources/windows/agent") })
    from(tasks.installDist) { exclude("bin") }
    from(windowsLaunchers) { include("glyphkit/*.exe"); eachFile { path = "bin/$name" }; includeEmptyDirs = false }
    from(windowsHook) { into("bin") }
    from(windowsSettings) { into("bin/app") }
}
