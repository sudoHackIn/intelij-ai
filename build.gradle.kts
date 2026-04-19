plugins {
    kotlin("jvm") version "2.2.20"
    kotlin("plugin.compose") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.13.1"
}

group = "io.vladislav.acpchat"
version = "0.1.2"
val pluginVersion = version.toString()

repositories {
    google()
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation("com.agentclientprotocol:acp-jvm:0.16.5")
    implementation("org.jetbrains.compose.runtime:runtime:1.8.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.8.0")
    implementation("org.jetbrains.compose.ui:ui:1.8.0")
    implementation("org.jetbrains.compose.ui:ui-text:1.8.0")
    runtimeOnly(composeDesktopRuntimeArtifact())
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    intellijPlatform {
        intellijIdeaUltimate("2025.1.7")
        bundledPlugin("com.intellij.java")
        plugin("com.intellij.ml.llm:261.22158.366")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }
}

kotlin {
    jvmToolchain(21)
}

intellijPlatform {
    pluginConfiguration {
        id = "io.vladislav.acpchat"
        name = "ACP Chat Helper"
        version = project.version.toString()
        description = "ACP-first IntelliJ plugin with chat, consent, and structured tool event timeline."

        ideaVersion {
            sinceBuild = "251"
            untilBuild = "251.*"
        }

        vendor {
            name = "Vladislav"
            email = "vladislav@example.com"
        }
    }
}

tasks {
    patchPluginXml {
        changeNotes = "ACP-only Kotlin skeleton"
    }

    test {
        useJUnitPlatform()
    }

    register<Sync>("buildProdPluginZip") {
        group = "distribution"
        description = "Builds production-ready plugin ZIP and copies it to dist/."
        dependsOn("buildPlugin")

        from(layout.buildDirectory.dir("distributions")) {
            include("idea-ai-plugin-$pluginVersion.zip")
        }
        into(layout.projectDirectory.dir("dist"))
        rename("idea-ai-plugin-$pluginVersion.zip", "idea-ai-helper-$pluginVersion.zip")
    }

    named("buildSearchableOptions") {
        enabled = false
    }
}

fun composeDesktopRuntimeArtifact(): String {
    val osName = System.getProperty("os.name").lowercase()
    val osArch = System.getProperty("os.arch").lowercase()
    val suffix = when {
        osName.contains("mac") && (osArch.contains("aarch64") || osArch.contains("arm64")) -> "macos-arm64"
        osName.contains("mac") -> "macos-x64"
        osName.contains("win") && (osArch.contains("aarch64") || osArch.contains("arm64")) -> "windows-arm64"
        osName.contains("win") -> "windows-x64"
        osName.contains("linux") && (osArch.contains("aarch64") || osArch.contains("arm64")) -> "linux-arm64"
        osName.contains("linux") -> "linux-x64"
        else -> error("Unsupported OS/arch for Compose Desktop runtime: $osName / $osArch")
    }
    return "org.jetbrains.skiko:skiko-awt-runtime-$suffix:0.9.4"
}
