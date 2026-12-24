// In Java and without dependencies, because it is loaded into other people's builds.
plugins { `java-gradle-plugin` }

gradlePlugin {
    plugins.create("glyphkit") {
        id = "com.glyphkit"
        implementationClass = "com.glyphkit.gradle.GlyphKitPlugin"
    }
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:${libs.versions.junit.get()}"))
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.launcher)
}
