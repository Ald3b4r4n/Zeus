import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

val zeusVersion = rootProject.extra["zeusVersion"] as String

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna.platform)
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}

tasks.test {
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// Gera a classe com a versão do app a partir do Gradle.
val generateVersion = tasks.register("generateVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val v = zeusVersion
    inputs.property("version", v)
    outputs.dir(out)
    doLast {
        val f = out.get().file("zeus/desktop/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package zeus.desktop\n\nobject BuildInfo {\n    const val VERSION = \"$v\"\n}\n")
    }
}
sourceSets["main"].kotlin.srcDir(generateVersion)

compose.desktop {
    application {
        mainClass = "zeus.desktop.MainKt"
        jvmArgs += listOf("-Xms64m", "-Xmx512m", "-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8")

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Zeus"
            packageVersion = zeusVersion
            // Só ASCII: o jpackage grava a descrição no .exe sem UTF-8 (aparece no aviso do firewall).
            description = "Zeus"
            vendor = "Zeus"
            copyright = "Copyright 2026 Zeus contributors. MIT License."
            licenseFile.set(rootProject.file("LICENSE"))
            modules("java.naming", "jdk.unsupported")

            windows {
                iconFile.set(rootProject.file("art/zeus.ico"))
                menuGroup = "Zeus"
                menu = true
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Fixo para que novas versões atualizem a instalação existente.
                upgradeUuid = "6f1d9a52-3c7e-4b8e-9d2a-5e0c1f7a2b31"
            }
            linux {
                iconFile.set(rootProject.file("art/zeus.png"))
            }
        }
    }
}

// Teste local do acesso remoto: ./gradlew :desktop:remoteDebug --args="saida.png 5 1920 70"
tasks.register<JavaExec>("remoteDebug") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("zeus.desktop.remote.RemoteDebug")
    jvmArgs("-Dfile.encoding=UTF-8")
}

tasks.register<JavaExec>("remoteDebugUi") {
    group = "verification"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("zeus.desktop.remote.RemoteDebugUi")
    jvmArgs("-Dfile.encoding=UTF-8")
}
