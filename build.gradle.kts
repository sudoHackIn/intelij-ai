plugins {
    kotlin("jvm") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.2.1"
}

group = "com.example.ideaai"
version = "0.1.1"
val pluginVersion = version.toString()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation("com.agentclientprotocol:acp-jvm:0.16.5")

    intellijPlatform {
        intellijIdeaCommunity("2025.1.7")
        bundledPlugin("com.intellij.java")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }
}

kotlin {
    jvmToolchain(17)
}

intellijPlatform {
    pluginConfiguration {
        id = "com.example.ideaai"
        name = "Idea AI Helper"
        version = project.version.toString()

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
