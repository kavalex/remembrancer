import org.gradle.jvm.toolchain.JavaToolchainService

plugins {
    java
    application
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dep.mgmt)
    alias(libs.plugins.javafx)
}

group = "kavalex.remembrancer"
version = "0.0.1-SNAPSHOT"
description = "Remembrancer — local assistent with long memory"

// Точка входа: ./gradlew run (application-плагин; JavaFX-модули настраивает javafx-плагин)
application {
    mainClass = "kavalex.remembrancer.Launcher"
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(libs.versions.java.get().toInt())
    }
}

repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}

dependencyManagement {
    imports {
        mavenBom(libs.spring.ai.bom.get().toString())
    }
}

javafx {
    version = libs.versions.javafx.get()
    modules = listOf("javafx.controls", "javafx.fxml", "javafx.web")
}

dependencies {
    // --- Spring ---
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.spring.boot.starter.validation)

    // --- Spring AI ---
    implementation(libs.spring.ai.starter.model.ollama)
    implementation(libs.spring.ai.starter.chat.memory.jdbc)
    implementation(libs.spring.ai.starter.tool.search)

    // --- Storage ---
    implementation(libs.sqlite.jdbc)
    implementation(libs.flyway.database.nc.sqlite)
    implementation(libs.hikari)

    // --- ONNX Runtime ---
    implementation(libs.onnxruntime)

    // --- Decision (GLiNER2.5-Decide tokenizer, шаг 03-02) ---
    implementation(libs.djl.tokenizers)

    // --- JavaFX ---
    implementation(libs.javafx.controls)
    implementation(libs.javafx.fxml)
    implementation(libs.javafx.web)

    // --- UI Editor ---
    implementation(libs.richtextfx)
    implementation(libs.commonmark)

    // --- Media ---
    implementation(libs.plantuml)
    implementation(libs.jfreechart)
    implementation(libs.jfreesvg)

    // --- Voice ---
    runtimeOnly(libs.whisper.jni)

    // --- Calendar ---
    implementation(libs.ical4j)

    // --- Lombok ---
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)

    // --- JSON ---
    implementation(libs.jackson.databind)

    // --- Test ---
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.archunit.junit5)
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // *IT — интеграционные тесты (напр. ChatMemoryIT), включаем их в обычную сборку.
    include("**/*Test.class", "**/*Tests.class", "**/*TestCase.class", "**/*IT.class")
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.withType<JavaExec>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest {
        attributes("Enable-Native-Access" to "ALL-UNNAMED")
    }
}

// =========================================================================
// AOT Cache (optional, JDK 24+). Run: ./gradlew buildAotCache
// Phase 0 — AOT cache includes future dependencies (Phase 3, 5, 7, 9, 17, 18)
// =========================================================================

val aotCacheDir = layout.buildDirectory.dir("aot")
val extractedAppDir = aotCacheDir.map { it.dir("app-extracted") }
val aotCacheFile = aotCacheDir.map { it.file("app.aot") }

val javaToolchains = extensions.getByType<JavaToolchainService>()
val aotJavaLauncher = javaToolchains.launcherFor(java.toolchain)

val extractAppJar = tasks.register<Exec>("extractAppJar") {
    group = "aot"
    description = "Extracts the Spring Boot application JAR for AOT cache creation."
    dependsOn(tasks.bootJar)

    inputs.file(tasks.bootJar.flatMap { it.archiveFile })
    outputs.dir(extractedAppDir)

    doFirst {
        val outDir = extractedAppDir.get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()

        workingDir = aotCacheDir.get().asFile
        executable = aotJavaLauncher.get().executablePath.asFile.absolutePath
        args(
            "-Djarmode=tools",
            "-jar",
            tasks.bootJar.get().archiveFile.get().asFile.absolutePath,
            "extract",
            "--destination",
            outDir.absolutePath
        )
    }
}

val createAotCache = tasks.register<Exec>("createAotCache") {
    group = "aot"
    description = "Performs a training run and creates the AOT cache."
    dependsOn(extractAppJar)

    inputs.dir(extractedAppDir)
    outputs.file(aotCacheFile)

    doFirst {
        val extracted = extractedAppDir.get().asFile
        val cache = aotCacheFile.get().asFile
        cache.parentFile.mkdirs()
        if (cache.exists()) cache.delete()

        val mainJar = extracted.resolve(tasks.bootJar.get().archiveFileName.get())
        if (!mainJar.exists()) {
            throw GradleException("Main JAR not found: ${mainJar.absolutePath}")
        }

        workingDir = extracted
        executable = aotJavaLauncher.get().executablePath.asFile.absolutePath
        args(
            "-XX:AOTCacheOutput=${cache.absolutePath}",
            "-Dspring.context.exit=onRefresh",
            "-jar",
            mainJar.absolutePath
        )
    }
}

tasks.register("buildAotCache") {
    group = "aot"
    description = "Full pipeline: extract JAR → training run → AOT cache."
    dependsOn(createAotCache)
}