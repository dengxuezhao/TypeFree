import org.gradle.api.GradleException
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("com.google.code.gson:gson:2.15.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-reflect:2.5.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

val checkCorePurity by tasks.registering {
    group = "verification"
    description = "Enforces pure-JVM, zero-platform, zero-OkHttp, zero-JNI, and clock-SPI purity for :core."
    val sourceDirs = files("src/main/kotlin", "src/main/java")
    inputs.files(sourceDirs)
    doLast {
        val forbiddenImportRegex = Regex("""^\s*import\s+(android|androidx|java\.awt|javax\.swing|okhttp3)\.""")
        val forbiddenNativeRegex = Regex("""\bnative\s+fun\b|System\.loadLibrary\s*\(""")
        val forbiddenClockRegex = Regex("""System\.currentTimeMillis\(""")
        val clockWhitelistFiles = setOf("DefaultSystemClockProvider.kt")
        val violations = mutableListOf<String>()

        sourceDirs.files.filter { it.isDirectory }.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { file ->
                    val relPath = file.relativeTo(projectDir).path
                    file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                        val lineNo = idx + 1
                        if (forbiddenImportRegex.containsMatchIn(line)) {
                            violations += "$relPath:$lineNo: forbidden platform/network import -> ${line.trim()}"
                        }
                        if (forbiddenNativeRegex.containsMatchIn(line)) {
                            violations += "$relPath:$lineNo: forbidden JNI/native declaration -> ${line.trim()}"
                        }
                        if (forbiddenClockRegex.containsMatchIn(line) && file.name !in clockWhitelistFiles) {
                            violations += "$relPath:$lineNo: raw System.currentTimeMillis() forbidden (inject SystemClockProvider) -> ${line.trim()}"
                        }
                    }
                }
        }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "checkCorePurity failed for :${project.name} with ${violations.size} violation(s):\n" +
                    violations.joinToString("\n")
            )
        }
    }
}

val checkOssBoundary by tasks.registering {
    group = "verification"
    description = "Enforces open-core isolation so :core never references Pro/commercial or desktop-shared symbols."
    val sourceDirs = files("src/main/kotlin", "src/main/java")
    inputs.files(sourceDirs)
    doLast {
        val forbiddenBoundaryRegex = Regex(
            """com\.typefree\.core\.(lan|sync|autolearn|lexicon|phonetic|theme)\b|LanDesktop|WebDavSync|tfsync|com\.typefree\.ime\."""
        )
        val violations = mutableListOf<String>()

        sourceDirs.files.filter { it.isDirectory }.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { file ->
                    val relPath = file.relativeTo(projectDir).path
                    file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                        val lineNo = idx + 1
                        if (forbiddenBoundaryRegex.containsMatchIn(line)) {
                            violations += "$relPath:$lineNo: forbidden Pro/commercial boundary reference -> ${line.trim()}"
                        }
                    }
                }
        }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "checkOssBoundary failed for :${project.name} with ${violations.size} violation(s):\n" +
                    violations.joinToString("\n")
            )
        }
    }
}

tasks.named("check") {
    dependsOn(checkCorePurity, checkOssBoundary)
}
