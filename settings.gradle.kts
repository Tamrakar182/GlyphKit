pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "GlyphKit"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
include(":core:observability", ":core:glyphscript", ":core:engine", ":core:device", ":desktop")
include(":gradlePlugin", ":desktopApp")
include(":androidApp")
