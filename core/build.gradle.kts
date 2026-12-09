import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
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
    testImplementation(libs.kotlin.test.junit)
}

tasks.test {
    maxHeapSize = "1g"
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// ./gradlew :core:cli --args="send 192.168.0.10 arquivo.zip"
tasks.register<JavaExec>("cli") {
    group = "application"
    description = "Zeus em linha de comando (send/receive)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("zeus.core.Cli")
    jvmArgs("-Dfile.encoding=UTF-8")
    standardInput = System.`in`
}
