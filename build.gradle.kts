import org.gradle.jvm.toolchain.JavaToolchainService
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest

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
    // Пути интеграционных тестов к внешним артефактам передаются через
    // -D<свойство> в командной строке Gradle, но там оно попадает в JVM демона,
    // а не в тестовую JVM. Пробрасываем явно — иначе `-D...` молча игнорируется
    // и тест пропускается вместо запуска (шаг 03-01, задача скачивания модели).
    listOf(
        "remembrancer.test.decision-workspace",
        "remembrancer.test.decision-tokenizer",
        "remembrancer.require-decision-model",
    ).forEach { key ->
        providers.systemProperty(key).orNull?.let { systemProperty(key, it) }
    }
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
// --- GLiNER2.5-Decide: загрузка модели с проверкой sha256 ---

val decisionModelDir = providers.gradleProperty("decisionModelDir")
    .orElse(providers.environmentVariable("HOME").map { "$it/.remembrancer/models/decision" })
    .orElse("models/decision")

val decisionModelFiles = linkedMapOf(
    "model_fp16.onnx" to (
        "onnx/model_fp16.onnx" to
            "5daddfd5d3af5d5c29c8380f1f14522167f45e5a49cd001d0221259e1addf871"),
    "model_fp16.onnx_data" to (
        "onnx/model_fp16.onnx_data" to
            "5a3250320f27f77a07f341432b91db5b185fe2305ed3727bb6d6306904c3f07b"),
    "tokenizer.json" to (
        "tokenizer.json" to
            "3ad87d9ffe669147063e70850927dd2da90249e2acc5c8527f1eb65df467bcc8"),
)

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

tasks.register("downloadDecisionModel") {
    group = "setup"
    description = "Скачивает fp16-модель GLiNER2.5-Decide и tokenizer.json, проверяя sha256."

    doLast {
        val targetDir = file(decisionModelDir.get())
        targetDir.mkdirs()
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

        decisionModelFiles.forEach { (name, spec) ->
            val (remotePath, expectedSha) = spec
            val target = targetDir.resolve(name)
            if (target.isFile && sha256(target) == expectedSha) {
                println("downloadDecisionModel: $name уже загружен (sha256 совпадает)")
                return@forEach
            }
            val url = "https://huggingface.co/onnx-community/GLiNER2.5-Decide-ONNX/resolve/main/$remotePath"
            println("downloadDecisionModel: $url -> $target")
            val request = HttpRequest.newBuilder(URI(url)).GET().build()
            val response = client.send(request,
                HttpResponse.BodyHandlers.ofFile(target.toPath()))
            if (response.statusCode() !in 200..299) {
                throw GradleException("Не удалось скачать $name: HTTP ${response.statusCode()}")
            }
            val actualSha = sha256(target)
            if (actualSha != expectedSha) {
                throw GradleException("sha256 $name не совпадает: ожидался $expectedSha, получен $actualSha")
            }
        }
        println("downloadDecisionModel: готово, каталог $targetDir")
    }
}
