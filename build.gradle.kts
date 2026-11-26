// Kotlin plugins come from buildSrc's classpath.

plugins {
    id("com.diffplug.spotless") version "8.9.0"
    id("dev.detekt") version "2.0.0-alpha.6"
}

// ---- Repo rules: `./gradlew check` runs formatting and static analysis; `spotlessApply` fixes
// formatting. Only this repository's own code is covered — never the upstream/ submodule.

// Module code lives in linuxX64Main; other source sets under modules/ only hold replacements of
// upstream files, which are kept as close to upstream as possible and therefore not reformatted.
val ownKotlin =
    listOf("modules/*/src/linuxX64Main/**/*.kt", "samples/**/src/**/*.kt", "buildSrc/src/**/*.kt")

spotless {
    kotlin {
        target(ownKotlin)
        targetExclude("**/build/**")
        ktfmt("0.64").kotlinlangStyle()
    }
    kotlinGradle {
        target(
            "*.gradle.kts",
            "modules/*/*.gradle.kts",
            "samples/*/*.gradle.kts",
            "buildSrc/*.gradle.kts",
        )
        ktfmt("0.64").kotlinlangStyle()
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(file("config/detekt/detekt.yml"))
    source.setFrom(
        fileTree("modules") { include("*/src/linuxX64Main/**/*.kt") },
        fileTree("samples") { include("**/src/**/*.kt") },
        fileTree("buildSrc/src") { include("**/*.kt") },
    )
    parallel = true
}

tasks.named("check") { dependsOn("spotlessCheck", "detekt") }
