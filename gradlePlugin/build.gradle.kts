plugins { `java-gradle-plugin` }

gradlePlugin {
    plugins.create("glyphkit") {
        id = "np.com.manjultamrakar.glyphkit"
        implementationClass = "np.com.manjultamrakar.glyphkit.gradle.GlyphKitPlugin"
    }
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:${libs.versions.junit.get()}"))
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.launcher)
}
