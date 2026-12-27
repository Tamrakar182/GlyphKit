plugins { `java-gradle-plugin` }

gradlePlugin {
    plugins.create("glyphkit") {
        id = "np.com.manjultamrakar.glyphkit"
        implementationClass = "np.com.manjultamrakar.glyphkit.gradle.GlyphKitPlugin"
    }
}

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit)
    testRuntimeOnly(libs.junit.launcher)
}
