// Pure Kotlin. No Android dependency: parsing, merging and matching live here
// so they can be tested in seconds without a phone.
plugins {
    id("org.jetbrains.kotlin.jvm")
}
kotlin {
    jvmToolchain(17)
}
dependencies {
    testImplementation(kotlin("test"))
}
tasks.test {
    useJUnitPlatform()
}
