import org.jetbrains.compose.desktop.application.dsl.TargetFormat
plugins {
    kotlin("jvm") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    id("org.jetbrains.compose") version "1.10.3"
}
group = "ru.nodewatch"
version = "0.1.0"
kotlin { jvmToolchain(21) }
dependencies {
    implementation(compose.desktop.currentOs)
    implementation("com.fasterxml.jackson.core:jackson-databind:2.21.4")
    implementation("org.jetbrains.compose.material3:material3:1.8.2")
    testImplementation(kotlin("test-junit5"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.12.2")
}
tasks.test { useJUnitPlatform() }
compose.desktop {
    application {
        mainClass = "ru.nodewatch.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "NodeWatch"
            packageVersion = "0.1.0"
            modules("java.desktop", "java.logging", "java.net.http", "jdk.crypto.ec")
            windows { menuGroup = "NodeWatch"; shortcut = true; perUserInstall = true }
        }
    }
}
