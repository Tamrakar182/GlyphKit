import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val glyphSdk = file("libs/glyph-matrix-sdk-2.0.aar")

val signing = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties")).asText.orNull?.let { load(it.reader()) }
}
fun signing(key: String, variable: String): String? = signing.getProperty(key) ?: providers.environmentVariable(variable).orNull?.ifEmpty { null }
val keystore = signing("storeFile", "GLYPHKIT_KEYSTORE")

android {
    namespace = "np.com.manjultamrakar.glyphkit.android"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = libs.versions.compileSdkMinor.get().toInt() } }
    defaultConfig {
        applicationId = "np.com.manjultamrakar.glyphkit.android"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = version.toString().split(".").fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = version.toString()
    }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = rootProject.file(keystore)
            storePassword = signing("storePassword", "GLYPHKIT_KEYSTORE_PASSWORD")
            keyAlias = signing("keyAlias", "GLYPHKIT_KEY_ALIAS")
            keyPassword = signing("keyPassword", "GLYPHKIT_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    }
    sourceSets["main"].kotlin.directories.add(rootDir.resolve("ui/src").path)
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(files(glyphSdk))
    implementation(projects.core.device)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}

val checkGlyphSdk = tasks.register("checkGlyphSdk") {
    val sdk = glyphSdk
    doLast { if (!sdk.exists()) throw GradleException("Nothing's Glyph SDK is missing. Run scripts/fetch-glyph-sdk.sh once.") }
}
tasks.named("preBuild") { dependsOn(checkGlyphSdk) }

abstract class BundleLicences : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val texts: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val ours: RegularFileProperty
    @get:Input abstract val libraries: SetProperty<String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun bundle() {
        val parts = texts.file("app.txt").get().asFile.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|") }
        val known = parts.flatMap { it[5].split(",") }.map { it.trim() }.filter { it.isNotEmpty() }
        val missing = libraries.get().filter { library -> known.none { if (":" in it) library.startsWith(it) else library.startsWith("$it:") || library.startsWith("$it.") } }
        if (missing.isNotEmpty()) throw GradleException("Add the licence of these libraries to licenses/app.txt: ${missing.sorted().joinToString()}")
        val target = output.dir("licences").get().asFile.apply { deleteRecursively(); mkdirs() }
        for (name in parts.map { it[4] }.toSet() - setOf("", "glyphkit.txt") + "app.txt") texts.file(name).get().asFile.copyTo(target.resolve(name))
        ours.get().asFile.copyTo(target.resolve("glyphkit.txt"))
    }
}

androidComponents.onVariants { variant ->
    val bundle = tasks.register<BundleLicences>("bundle${variant.name.replaceFirstChar(Char::uppercase)}Licences") {
        texts = rootProject.layout.projectDirectory.dir("licenses")
        ours = rootProject.layout.projectDirectory.file("LICENSE")
        libraries = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
            val seen = LinkedHashSet<ResolvedComponentResult>()
            fun visit(component: ResolvedComponentResult) { if (seen.add(component)) component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { visit(it.selected) } }
            visit(root)
            seen.mapNotNull { (it.id as? ModuleComponentIdentifier)?.let { id -> "${id.group}:${id.module}" } }.toSet()
        }
    }
    variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleLicences::output)
}
