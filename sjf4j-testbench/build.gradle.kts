import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask
import org.gradle.api.tasks.testing.Test
import java.io.BufferedInputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("java-library")
    id("jacoco")
    id("me.champeau.jmh") version "0.7.4"
    id("org.graalvm.buildtools.native") version "1.1.12"
}

java {
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

configurations {
    testCompileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}


dependencies {
    // Shared testbench models use Lombok, while ModelState retains JMH's @State.
    compileOnly("org.projectlombok:lombok:1.18.38")
    annotationProcessor("org.projectlombok:lombok:1.18.38")
    compileOnly("org.openjdk.jmh:jmh-core:1.37")

    implementation(project(":sjf4j-core"))
    implementation(project(":sjf4j-asm"))
    implementation(project(":sjf4j-schema"))

    implementation(project(":sjf4j-backend-jackson3"))
    implementation(project(":sjf4j-backend-jackson2"))
    implementation(project(":sjf4j-backend-gson"))
    implementation(project(":sjf4j-backend-fastjson2"))
    implementation(project(":sjf4j-backend-jsonp"))
    implementation(project(":sjf4j-backend-snake"))


    // test
    testAnnotationProcessor(project(":sjf4j-processor"))
    // Processor conformance tests also inspect generated sources directly.
    testImplementation(project(":sjf4j-processor"))
    testImplementation(project(":sjf4j-dynamic-compiler"))
    testCompileOnly("org.projectlombok:lombok:1.18.38")
    testAnnotationProcessor("org.projectlombok:lombok:1.18.38")
    testImplementation("ch.qos.logback:logback-classic:1.6.6")
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.22.3")
    testImplementation("com.h2database:h2:2.5.252")
    // Example third-party regex engine; not a production dependency.
    testImplementation("com.google.re2j:re2j:1.8")
    testImplementation("org.springframework:spring-jdbc:6.2.19")
    // Exercise ICU-backed IDNA/hostname validation in official test suites.
    testRuntimeOnly("com.ibm.icu:icu4j:77.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // jmh
    jmhImplementation(project(":sjf4j-dynamic-compiler"))
    jmhImplementation("org.openjdk.jmh:jmh-core:1.37")
    jmhCompileOnly("org.projectlombok:lombok:1.18.38")
    jmhAnnotationProcessor("org.projectlombok:lombok:1.18.38")
    // Benchmark-only comparisons; none of these libraries is part of a production artifact.
    jmhImplementation("com.h2database:h2:2.5.252")
    jmhImplementation("org.springframework:spring-jdbc:6.2.19")
    jmhImplementation("org.mybatis:mybatis:3.5.19")
    jmhImplementation("org.jdbi:jdbi3-core:3.55.0")
    jmhAnnotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.37")
    jmhAnnotationProcessor(project(":sjf4j-processor"))

    jmhImplementation("org.mapstruct:mapstruct:1.6.3")
    jmhAnnotationProcessor("org.mapstruct:mapstruct-processor:1.6.3")
    jmhImplementation("com.fasterxml.jackson.core:jackson-databind:2.22.4")
    jmhImplementation("com.fasterxml.jackson.module:jackson-module-blackbird:2.22.4")
    jmhImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.22.4")
    jmhImplementation("tools.jackson.core:jackson-databind:3.1.8")
    jmhImplementation("tools.jackson.module:jackson-module-blackbird:3.1.8")
    jmhImplementation("com.google.code.gson:gson:2.13.1")
    jmhImplementation("com.alibaba.fastjson2:fastjson2:2.0.66")
    jmhImplementation("jakarta.json:jakarta.json-api:2.1.3")
    jmhImplementation("org.eclipse.parsson:parsson:1.1.8")
    jmhImplementation("com.jayway.jsonpath:json-path:3.0.0")
    jmhImplementation("io.github.vishwakarma:zjsonpatch:0.6.4")
    // External JSON Schema baseline using Jackson 2 (not a production dependency).
    jmhImplementation("com.networknt:json-schema-validator:2.0.5")
    jmhImplementation("io.github.corvus-dotnet:corvus-json-schema:0.1.6")

}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf(
        "-Xlint:unchecked",
        "-Xlint:deprecation"
    ))
}

// Annotation processing reads schemas from the same classpath as the compiled tests.
tasks.named<JavaCompile>("compileTestJava") {
    dependsOn(tasks.named("processTestResources"))
    classpath += files(layout.buildDirectory.dir("resources/test"))
}

// Pin the original OpenAPI benchmark corpus without redistributing its third-party
// documents in this repository. Only JMH resource preparation downloads it.
val openApiBenchmarkRevision = "4e25ddef8a72527defc24eb939af0e2b5f362023"
val openApiBenchmarkDirectory = layout.buildDirectory.dir("generated/openapiBenchmark")
val openApiBenchmarkSourceHashes = mapOf(
    "schema.json" to "0168dd5fdda780daf644145a282bbbc0ce4828aa6060e7a2610dc70e2052fa4e",
    "instances.jsonl" to "9a93367c39914345d43ec142e210a3e447d2e19a4146beb9ff0bcf57ccb833de"
)

// 17 size-stratified representatives, adjusted to cover every observed root
// and components member, in original upstream order (one-based line numbers).
val openApiBenchmarkLines = setOf(1, 2, 6, 9, 13, 14, 15, 17, 25, 35, 36, 57, 69, 70, 74, 76, 83, 92, 101, 103)
val openApiBenchmarkHashes = openApiBenchmarkSourceHashes + (
    "instances.jsonl" to "1f810c42ed0a4b82969b763d28fcdf825403293df2dc2de92fb4f6d2ce637ef4"
)

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use {
        val buffer = ByteArray(8192)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val downloadOpenApiBenchmarkFixtures = tasks.register("downloadOpenApiBenchmarkFixtures") {
    group = "benchmark"
    description = "Downloads, verifies and samples the pinned upstream OpenAPI corpus."
    inputs.property("revision", openApiBenchmarkRevision)
    inputs.property("sourceSha256", openApiBenchmarkSourceHashes)
    inputs.property("sha256", openApiBenchmarkHashes)
    inputs.property("lines", openApiBenchmarkLines.sorted())
    outputs.dir(openApiBenchmarkDirectory)
    val directory = openApiBenchmarkDirectory.map { it.dir("schema/realworld/openapi") }
    outputs.upToDateWhen {
        openApiBenchmarkHashes.all { (name, hash) ->
            val file = directory.get().file(name).asFile
            file.isFile && sha256(file) == hash
        }
    }
    doLast {
        val targetDir = directory.get().asFile
        targetDir.mkdirs()
        for ((name, hash) in openApiBenchmarkHashes) {
            val target = targetDir.resolve(name)
            if (target.isFile && sha256(target) == hash) continue
            val temporary = Files.createTempFile(targetDir.toPath(), name, ".download")
            try {
                val url = "https://raw.githubusercontent.com/sourcemeta-research/jsonschema-benchmark/" +
                    "$openApiBenchmarkRevision/schemas/openapi/$name"
                githubStream(url).use { input ->
                    Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING)
                }
                check(sha256(temporary.toFile()) == openApiBenchmarkSourceHashes.getValue(name)) {
                    "Unexpected upstream OpenAPI benchmark checksum: $name"
                }
                if (name == "instances.jsonl") {
                    val sample = Files.createTempFile(targetDir.toPath(), name, ".sample")
                    try {
                        Files.newBufferedWriter(sample).use { writer ->
                            temporary.toFile().useLines { lines ->
                                lines.forEachIndexed { index, line ->
                                    if (index + 1 in openApiBenchmarkLines) {
                                        writer.write(line)
                                        writer.write("\n")
                                    }
                                }
                            }
                        }
                        check(sha256(sample.toFile()) == hash) {
                            "Unexpected OpenAPI benchmark sample"
                        }
                        Files.move(sample, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } finally {
                        Files.deleteIfExists(sample)
                    }
                } else {
                    Files.move(temporary, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
        check(openApiBenchmarkHashes.keys.sumOf { targetDir.resolve(it).length() } <= 3_000_000) {
            "OpenAPI benchmark fixtures exceed 3 MB"
        }
    }
}

sourceSets.named("jmh") {
    resources.srcDir(openApiBenchmarkDirectory)
}
tasks.named("processJmhResources") {
    dependsOn(downloadOpenApiBenchmarkFixtures)
}

// CompiledValidator's annotation processor reads schemas from jmh resources.
tasks.named<JavaCompile>("compileJmhJava") {
    dependsOn(tasks.named("processJmhResources"))
    classpath += files(layout.buildDirectory.dir("resources/jmh"))
}

tasks.test {
    useJUnitPlatform()
    exclude("**/OfficialRuntimeTest.class",
            "**/OfficialCompiledTest.class", "**/OfficialStreamingTest.class", "**/OfficialAnnotationTest.class")
    // Print the Patch RFC suite summary in CI without enabling all test stdout.
    addTestOutputListener(org.gradle.api.tasks.testing.TestOutputListener { descriptor, event ->
        if (descriptor.className == "org.sjf4j.testbench.patch.PatchRfcTest") {
            logger.lifecycle(event.message.trimEnd())
        }
    })
    jvmArgs(
        "-Xshare:off"
    )
}

/////////////////////
/// Official JSON Schema Test Suite

val officialSchemaSuiteDir = layout.buildDirectory.dir("official-json-schema-tests/suite")

fun githubStream(url: String) = URI(url).toURL().openConnection().apply {
    setRequestProperty("User-Agent", "sjf4j-gradle")
    // GitHub Actions authenticates API requests to avoid anonymous 60/hr rate
    // limits; never forward the token to third-party or archive hosts.
    if (url.startsWith("https://api.github.com/")) {
        System.getenv("GITHUB_TOKEN")?.takeIf { it.isNotBlank() }?.let {
            setRequestProperty("Authorization", "Bearer $it")
        }
    }
    connectTimeout = 30_000
    readTimeout = 120_000
}.getInputStream()

fun jsonSchemaTestSuiteSha(ref: String): String {
    if (Regex("[0-9a-fA-F]{40}").matches(ref)) return ref.lowercase()
    val api = "https://api.github.com/repos/json-schema-org/JSON-Schema-Test-Suite/commits/$ref"
    val json = githubStream(api).bufferedReader(Charsets.UTF_8).use { it.readText() }
    return Regex("\"sha\"\\s*:\\s*\"([0-9a-f]{40})\"")
        .find(json)
        ?.groupValues
        ?.get(1)
        ?: throw GradleException("Failed to resolve JSON-Schema-Test-Suite revision: $ref")
}

// Explicit download/refresh tasks check the upstream revision on every invocation,
// but skip the archive download when the complete local cache is already current.
// Ordinary builds never depend on these network tasks.
fun updateOfficialSuite(ref: String) {
    val sha = jsonSchemaTestSuiteSha(ref)
    val outDir = officialSchemaSuiteDir.get().asFile
    val revisionFile = outDir.resolve("OFFICIAL_TEST_SUITE_REV")
    val validCache = revisionFile.isFile
        && revisionFile.readText().lineSequence().any { it.trim() == "revision: $sha" }
        && outDir.resolve("validation/tests").isDirectory
        && outDir.resolve("validation/validation-test-schema.json").isFile
        && outDir.resolve("annotations/tests/meta-data.json").isFile
        && revisionFile.readText().lineSequence().any { it.trim() == "layout: unified-validation-v1" }
    if (validCache) {
        logger.lifecycle("Official JSON Schema suite already at $sha; reusing local cache")
        return
    }

    val zipUrl = "https://codeload.github.com/json-schema-org/JSON-Schema-Test-Suite/zip/$sha"
    val staging = outDir.parentFile.resolve("suite-downloading")
    delete(staging)
    staging.mkdirs()
    val outRoot = staging.canonicalFile.toPath()
    var copied = 0
    try {
        ZipInputStream(BufferedInputStream(githubStream(zipUrl))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                val rootEnd = name.indexOf('/')
                if (rootEnd < 0) continue
                val relative = name.substring(rootEnd + 1)
                if (!relative.startsWith("validation/") && !relative.startsWith("annotations/")) continue

                val target = staging.resolve(relative)
                val targetPath = target.canonicalFile.toPath()
                if (!targetPath.startsWith(outRoot)) {
                    throw GradleException("Unsafe path in JSON-Schema-Test-Suite zip: $name")
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile.mkdirs()
                    target.outputStream().use { output -> zip.copyTo(output) }
                    copied++
                }
                zip.closeEntry()
            }
        }
        require(staging.resolve("validation/tests").isDirectory
                && staging.resolve("validation/tests").listFiles()?.any { it.isFile && it.extension == "json" } == true
                && staging.resolve("validation/validation-test-schema.json").isFile
                && staging.resolve("annotations/tests/meta-data.json").isFile) {
            "Downloaded suite $sha is missing required validation or annotation fixtures"
        }
        staging.resolve("OFFICIAL_TEST_SUITE_REV").writeText(
            "repo: https://github.com/json-schema-org/JSON-Schema-Test-Suite\n" +
                "ref: $ref\n" +
                "revision: $sha\n" +
                "layout: unified-validation-v1\n"
        )
        // A failed network download leaves the previous complete suite untouched.
        delete(outDir)
        if (!staging.renameTo(outDir)) {
            staging.copyRecursively(outDir, overwrite = true)
            delete(staging)
        }
    } catch (e: Exception) {
        delete(staging)
        throw e
    }
    logger.lifecycle("Downloaded JSON-Schema-Test-Suite $sha ($copied files) to $outDir")
}

val downloadOfficialSchemaTests = tasks.register("downloadOfficialSchemaTests") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Checks the requested upstream revision, downloading only when the cached SHA differs."
    outputs.dir(officialSchemaSuiteDir)
    // Always resolve the remote revision on explicit invocation.
    outputs.upToDateWhen { false }
    doLast {
        updateOfficialSuite(providers.gradleProperty("jsonSchemaSuiteRef").orElse("main").get())
    }
}

val cachedOfficialSuiteExists = {
    officialSchemaSuiteDir.get().asFile.resolve("validation/tests").isDirectory &&
        officialSchemaSuiteDir.get().asFile.resolve("OFFICIAL_TEST_SUITE_REV").isFile
}

val officialRuntimeTest = tasks.register<Test>("officialRuntimeTest") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Runs required and diagnostic optional runtime cases against the cached JSON Schema suite."
    useJUnitPlatform()
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/OfficialRuntimeTest.class")
    testLogging {
        showStandardStreams = true
    }
    systemProperty("sjf4j.schema.officialTestRoot", officialSchemaSuiteDir.get().asFile.absolutePath)
    jvmArgs("-Xshare:off")
    inputs.dir(officialSchemaSuiteDir)
    outputs.upToDateWhen { false }
    onlyIf("local official JSON Schema suite has been downloaded") { cachedOfficialSuiteExists() }
    shouldRunAfter(tasks.test)
}

val cachedOfficialAnnotationsExist = {
    cachedOfficialSuiteExists() &&
        officialSchemaSuiteDir.get().asFile.resolve("annotations/tests/meta-data.json").isFile
}

val officialAnnotationTest = tasks.register<Test>("officialAnnotationTest") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Runs the complete official Annotation Suite across all three drafts."
    useJUnitPlatform()
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/OfficialAnnotationTest.class",
        "**/OfficialAnnotationCompatibilityTest.class",
        "**/OfficialAnnotationSuiteCoverageTest.class")
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    systemProperty("sjf4j.schema.officialTestRoot", officialSchemaSuiteDir.get().asFile.absolutePath)
    jvmArgs("-Xshare:off")
    inputs.dir(officialSchemaSuiteDir)
    outputs.upToDateWhen { false }
    onlyIf("official annotation suite is cached") { cachedOfficialAnnotationsExist() }
    shouldRunAfter(tasks.test)
}
officialAnnotationTest.configure { mustRunAfter(downloadOfficialSchemaTests) }

// When a publication also schedules a download, run it before checking the suite.
// mustRunAfter alone never invokes a network task during an ordinary build.
officialRuntimeTest.configure { mustRunAfter(downloadOfficialSchemaTests) }


// Generate independent validators and schema resources from exact upstream fixtures.
val officialCompiledGeneratedDir = layout.buildDirectory.dir("generated/officialCompiled")
val generateOfficialCompiledCases = tasks.register<JavaExec>("generateOfficialCompiledCases") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Generates compiled validator fixtures for the unified official Validation Suite."
    onlyIf("unified official suite exists locally") { cachedOfficialSuiteExists() }
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("org.sjf4j.testbench.schema.official.OfficialCompiledGenerator")
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
    inputs.dir(officialSchemaSuiteDir)
    outputs.dir(officialCompiledGeneratedDir)
    args(officialSchemaSuiteDir.get().asFile.absolutePath,
        officialCompiledGeneratedDir.get().asFile.absolutePath)
    doFirst {
        delete(officialCompiledGeneratedDir.get().asFile)
    }
}

// Generated bindings must match the latest downloaded suite when publishing.
generateOfficialCompiledCases.configure { mustRunAfter(downloadOfficialSchemaTests) }

val officialCompiledTest = tasks.register<Test>("officialCompiledTest") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Runs required and diagnostic optional compiled JSON Schema cases across all three drafts."
    useJUnitPlatform()
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/OfficialCompiledTest.class")
    testLogging {
        showStandardStreams = true
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    systemProperty("sjf4j.schema.officialTestRoot", officialSchemaSuiteDir.get().asFile.absolutePath)
    systemProperty("sjf4j.schema.officialGeneratedRoot", officialCompiledGeneratedDir.get().asFile.absolutePath)
    jvmArgs("-Xshare:off")
    inputs.dir(officialSchemaSuiteDir)
    outputs.upToDateWhen { false }
    dependsOn(generateOfficialCompiledCases)
    onlyIf("unified official suite exists locally") { cachedOfficialSuiteExists() }
    shouldRunAfter(tasks.test)
}

val officialStreamingTest = tasks.register<Test>("officialStreamingTest") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Runs required and diagnostic optional compiled streaming JSON Schema cases across all three drafts."
    useJUnitPlatform()
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/OfficialStreamingTest.class")
    testLogging {
        showStandardStreams = true
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    systemProperty("sjf4j.schema.officialTestRoot", officialSchemaSuiteDir.get().asFile.absolutePath)
    systemProperty("sjf4j.schema.officialGeneratedRoot", officialCompiledGeneratedDir.get().asFile.absolutePath)
    jvmArgs("-Xshare:off")
    inputs.dir(officialSchemaSuiteDir)
    outputs.upToDateWhen { false }
    dependsOn(generateOfficialCompiledCases)
    onlyIf("unified official suite exists locally") { cachedOfficialSuiteExists() }
    shouldRunAfter(tasks.test)
}

// Normal build/check: use the suite already cached on disk, never access GitHub.
// First checkout with no cached suite simply SKIPs these tasks. The release gate
// below always refreshes, so no publication can silently omit the official suite.
tasks.named("check") {
    dependsOn(officialRuntimeTest, officialCompiledTest, officialStreamingTest, officialAnnotationTest)
}

// Release gate covers runtime and the full mandatory compiled suites of all three drafts.
// Publication invokes the downloader; normal build/check never invokes it.
val officialPublishGate = tasks.register("officialPublishGate") {
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    description = "Refreshes upstream main and runs required official runtime, compiled, streaming and annotation suites."
    dependsOn(downloadOfficialSchemaTests, officialRuntimeTest, officialCompiledTest, officialStreamingTest, officialAnnotationTest)
    doLast {
        check(cachedOfficialSuiteExists()) { "Official suite missing before publish" }
        // A pinned local SHA may be used for debugging, never for a publication.
        check(providers.gradleProperty("jsonSchemaSuiteRef").orElse("main").get() == "main") {
            "Publication requires latest upstream main; remove -PjsonSchemaSuiteRef"
        }
    }
}
officialCompiledTest.configure { mustRunAfter(downloadOfficialSchemaTests) }
officialStreamingTest.configure { mustRunAfter(downloadOfficialSchemaTests) }

tasks.named("build") {
    dependsOn(tasks.named("jmhJar"))
}

//////////////////
// jacoco
val coverageProjects = listOf(":sjf4j-core", ":sjf4j-schema")
evaluationDependsOn(":sjf4j-schema")
val coverageExecFiles = files(
    coverageProjects.map { project(it).layout.buildDirectory.file("jacoco/test.exec") } +
    layout.buildDirectory.file("jacoco/officialRuntimeTest.exec") +
    layout.buildDirectory.file("jacoco/officialAnnotationTest.exec") +
    layout.buildDirectory.file("jacoco/officialCompiledTest.exec") +
    layout.buildDirectory.file("jacoco/officialStreamingTest.exec") +
    layout.buildDirectory.file("jacoco/test.exec")
)

// Coverage tasks run after every official suite; verification follows report generation.
tasks.jacocoTestReport {
    dependsOn(coverageProjects.map { "$it:test" } +
            tasks.test + officialRuntimeTest + officialAnnotationTest + officialCompiledTest + officialStreamingTest)
    executionData(coverageExecFiles)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.jacocoTestReport)
    executionData(coverageExecFiles)
    violationRules {
        rule {
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = BigDecimal("0.75")
            }
        }
    }
}

// build -> check runs the official suites and enforces the CI coverage gate.
tasks.named("check") {
    dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification)
}

gradle.projectsEvaluated {
    val coverageMainSourceSets = coverageProjects.map {
        project(it).extensions.getByType<SourceSetContainer>().named("main")
    }
    tasks.jacocoTestReport {
        classDirectories.setFrom(
            coverageMainSourceSets.map { ss -> ss.map { it.output.classesDirs } }
        )
        sourceDirectories.setFrom(
            coverageMainSourceSets.map { ss -> ss.map { it.allJava.srcDirs } }
        )
    }
    tasks.jacocoTestCoverageVerification {
        classDirectories.setFrom(
            coverageMainSourceSets.map { ss -> ss.map { it.output.classesDirs } }
        )
        sourceDirectories.setFrom(
            coverageMainSourceSets.map { ss -> ss.map { it.allJava.srcDirs } }
        )
    }
}




/////////////////////
/// GraalVM

val graalVmHome = providers.environmentVariable("GRAALVM_HOME")

val jmhJar = tasks.named<Jar>("jmhJar")

jmhJar.configure {
    manifest {
        attributes("Multi-Release" to "true")
    }
}

val jmhAgentOutput =
    layout.buildDirectory.dir("native/agent-output/jmhAgent")

val nativeBenchmark = providers.gradleProperty("nativeBenchmark")
    .orElse(".*(HandWriteBenchmark|HandReadBenchmark).*")

// Opt-in Binding Native Image training: visit every supported backend/implementation
// and both model shapes so the tracing agent records the required reachability metadata.
val bindingNativeImage = providers.gradleProperty("bindingNativeImage")
    .map { it.toBoolean() }.orElse(false)

val jmhAgent = tasks.register<Exec>("jmhAgent") {
    group = "benchmark"
    description = "Runs JMH with the GraalVM Native Image tracing agent"

    dependsOn(jmhJar)

    doFirst {
        val outputDir = jmhAgentOutput.get().asFile
        delete(outputDir)
        outputDir.mkdirs()

        val jar = jmhJar.get().archiveFile.get().asFile

        executable("${graalVmHome.get()}/bin/java")

        if (bindingNativeImage.get()) {
            // On the JVM Fastjson2 normally uses ASM, while Native Image uses
            // reflection. Train the tracing agent on the reflective path so
            // the native direct-library baseline gets its required metadata.
            args("-Dfastjson2.creator=reflect")
        }

        args(
            "-agentlib:native-image-agent=config-output-dir=${outputDir.absolutePath}",
            "-cp",
            jar.absolutePath,
            "org.openjdk.jmh.Main",

            nativeBenchmark.get(),

            "-f", "0",
            "-wi", "0",
            "-i", "1",
            "-r", "100ms"
        )

        if (bindingNativeImage.get()) {
            args(
                "-p", "backend=jackson2,jackson3,fastjson2,gson",
                "-p", "implementation=native,runtime,compiled",
                "-p", "model=users,clients",
                "-p", "shape=pojo,map",
                // A 1KB Clients fixture may have no Partner entries, so the
                // tracing agent never sees Fastjson2's reflective 'since' field.
                "-p", "sizeKb=100",
                "-p", "seed=12345"
            )
        }
    }
}

graalvmNative {
    toolchainDetection.set(false)

    binaries {
        named("main") {
            imageName.set("sjf4j-benchmark-native")
            mainClass.set("org.openjdk.jmh.Main")
            sharedLibrary.set(false)

            buildArgs.add("-O2")

            if (bindingNativeImage.get()) {
                // Diagnostic only: Fastjson2 upstream issue #2834 suggests
                // build-time initialization of the package to cover objects
                // retained by its eager default providers. Keep its own
                // native-image.properties active; validate with JMH Smoke.
                buildArgs.add("--initialize-at-build-time=com.alibaba.fastjson2")
            }

            buildArgs.add("--install-exit-handlers")

            buildArgs.add(
                "--initialize-at-build-time=" +
                        "org.openjdk.jmh.infra," +
                        "org.openjdk.jmh.util.Utils," +
                        "org.openjdk.jmh.runner.InfraControl," +
                        "org.openjdk.jmh.runner.InfraControlL0," +
                        "org.openjdk.jmh.runner.InfraControlL1," +
                        "org.openjdk.jmh.runner.InfraControlL2," +
                        "org.openjdk.jmh.runner.InfraControlL3," +
                        "org.openjdk.jmh.runner.InfraControlL4"
            )

            buildArgs.add(
                "-H:ConfigurationFileDirectories=" +
                        jmhAgentOutput.get().asFile.absolutePath
            )

            buildArgs.add(
                "-H:IncludeResourceBundles=" +
                        "joptsimple.ExceptionMessages," +
                        "joptsimple.HelpFormatterMessages"
            )
        }
    }
}

/*
 * nativeCompile normally sees the main source set.
 * Replace that classpath with the JMH fat jar.
 */
tasks.named<BuildNativeImageTask>("nativeCompile") {
    dependsOn(jmhAgent)
    // Tracing-agent output is a real Native Image compilation input.
    inputs.dir(jmhAgentOutput)
    inputs.property("bindingNativeImage", bindingNativeImage)

    classpathJar.set(
        jmhJar.flatMap { it.archiveFile }
    )
}
