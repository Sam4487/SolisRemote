import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Protocol, pairing, TLS, connection logic and storage format: plain Kotlin/JVM with no
// Android dependency, so all of it is unit-tested on the JVM (including real TLS against a
// simulated set-top box).
plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
}

tasks.test {
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
