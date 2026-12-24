plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(projects.core.engine)
    api(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
}
