plugins {
    java
    id("xyz.jpenilla.run-paper") version "3.0.2"
}

group = "io.github.k3n0su"
version = "1.0.0"
description = "AI server administrator for Paper"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("com.google.code.gson:gson:2.11.0")
    compileOnly("com.github.retrooper:packetevents-spigot:2.13.0")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.0")
    testImplementation("org.mockito:mockito-core:5.13.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

configurations {
    testImplementation { extendsFrom(configurations.compileOnly.get()) }
}

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(21)
        options.compilerArgs.addAll(listOf("-Xlint:deprecation", "-Xlint:unchecked"))
    }

    test {
        useJUnitPlatform()
        jvmArgs("-Xshare:off")
        testLogging {
            events("skipped", "failed")
        }
    }

    processResources {
        val props = mapOf("version" to project.version)
        inputs.properties(props)
        filesMatching("plugin.yml") {
            expand(props)
        }
    }

    jar {
        archiveBaseName.set("AiSMPHelper")
    }

    runServer {
        minecraftVersion("1.21.11")
    }
}
