plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    kotlin("plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

repositories {
    mavenCentral()
    google()
}

// The Android brand, button geometry, icons and color scheme are platform-neutral Compose code.
val sharedUi by
    tasks.registering(Sync::class) {
        from("../Android/app/src/main/java/com/gggateway/app") {
            include("BridgeIcons.kt", "BridgeTheme.kt", "GatewayArtwork.kt")
        }
        into(layout.buildDirectory.dir("sharedUi"))
    }

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    sourceSets.main { kotlin.srcDir("../Android/gateway/src/main/kotlin") }
    sourceSets.main { kotlin.srcDir(sharedUi) }
    sourceSets.test { kotlin.srcDir("../Android/gateway/src/test/kotlin") }
}

sourceSets.main { resources.srcDir("../shared") }

sourceSets.main { java.srcDir("../Android/gateway/src/main/java") }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.ktor:ktor-server-cio:3.3.3")
    implementation("io.netty:netty-codec-http2:4.1.141.Final")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation(kotlin("test"))
}

tasks.register<Sync>("stage") {
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("stage"))
}

tasks.test { workingDir = file("../Android/gateway") }
